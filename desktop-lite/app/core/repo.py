from __future__ import annotations

import sqlite3
from typing import Optional

from app.core.daykey import day_key, is_late, today
from app.core.models import (
    ClassSummary,
    Homework,
    HomeworkItem,
    HomeworkStats,
    HomeworkSummary,
    OutboxEntry,
    SchoolClass,
    Student,
    Submission,
    now_ms,
)
from app.core.store import Database


class Repository:
    """业务数据入口，写操作同步维护发件箱，保证离线操作可重放。"""

    def __init__(self, db: Database, settings):
        self.db = db
        self.settings = settings

    def _enqueue(self, entity_type: str, local_id: int, op: str,
                 payload: Optional[str] = None) -> None:
        # 同一实体只留一条：删除优先于更新，否则重放时会复活已删数据
        self.db.execute(
            "INSERT INTO sync_outbox(entity_type, local_id, op, payload, created_at) "
            "VALUES(?,?,?,?,?) "
            "ON CONFLICT(entity_type, local_id) DO UPDATE SET "
            "op = CASE WHEN excluded.op = 'delete' THEN 'delete' ELSE sync_outbox.op END, "
            "payload = excluded.payload, created_at = excluded.created_at",
            (entity_type, local_id, op, payload, now_ms()))

    def pending_count(self) -> int:
        row = self.db.query_one("SELECT COUNT(*) AS c FROM sync_outbox")
        return int(row["c"]) if row else 0

    def outbox_head(self, limit: int = 300) -> list[OutboxEntry]:
        rows = self.db.query(
            "SELECT * FROM sync_outbox ORDER BY created_at, id LIMIT ?", (limit,))
        return [OutboxEntry(id=row["id"], entity_type=row["entity_type"],
                            local_id=row["local_id"], op=row["op"],
                            payload=row["payload"], created_at=row["created_at"],
                            retry_count=row["retry_count"], last_error=row["last_error"])
                for row in rows]

    def class_summaries(self) -> list[ClassSummary]:
        rows = self.db.query(
            "SELECT c.id, c.name, c.grade, c.updated_at, "
            "(SELECT COUNT(*) FROM students s WHERE s.class_id = c.id AND s.deleted = 0) "
            "AS student_count, "
            "(SELECT COUNT(*) FROM homeworks h WHERE h.class_id = c.id AND h.deleted = 0) "
            "AS homework_count "
            "FROM classes c WHERE c.deleted = 0 ORDER BY c.created_at DESC")
        return [ClassSummary(id=row["id"], name=row["name"], grade=row["grade"],
                             updated_at=row["updated_at"], student_count=row["student_count"],
                             homework_count=row["homework_count"]) for row in rows]

    def get_class(self, class_id: int) -> Optional[SchoolClass]:
        row = self.db.query_one("SELECT * FROM classes WHERE id = ?", (class_id,))
        return self._class_from_row(row) if row else None

    def class_by_name(self, name: str) -> Optional[SchoolClass]:
        row = self.db.query_one(
            "SELECT * FROM classes WHERE name = ? AND deleted = 0 ORDER BY id LIMIT 1", (name,))
        return self._class_from_row(row) if row else None

    def create_class(self, name: str, grade: Optional[str] = None) -> SchoolClass:
        name = (name or "").strip()
        if not name:
            raise ValueError("班级名称不能为空")
        if self.class_by_name(name):
            raise ValueError(f"班级「{name}」已存在")
        entity = SchoolClass.create(name, (grade or "").strip() or None)
        with self.db.transaction() as conn:
            cursor = conn.execute(
                "INSERT INTO classes(name, grade, created_at, updated_at) VALUES(?,?,?,?)",
                (entity.name, entity.grade, entity.created_at, entity.updated_at))
            entity.id = int(cursor.lastrowid)
            self._enqueue(OutboxEntry.TYPE_CLASS, entity.id, "upsert")
        return entity

    def delete_class(self, class_id: int) -> None:
        stamp = now_ms()
        with self.db.transaction() as conn:
            conn.execute("UPDATE classes SET deleted = 1, updated_at = ? WHERE id = ?",
                         (stamp, class_id))
            conn.execute("UPDATE students SET deleted = 1, updated_at = ? WHERE class_id = ?",
                         (stamp, class_id))
            conn.execute("UPDATE homeworks SET deleted = 1, updated_at = ? WHERE class_id = ?",
                         (stamp, class_id))
            self._enqueue(OutboxEntry.TYPE_CLASS, class_id, "delete")

    def _class_from_row(self, row: sqlite3.Row) -> SchoolClass:
        return SchoolClass(id=row["id"], name=row["name"], grade=row["grade"],
                           remote_id=row["remote_id"], created_at=row["created_at"],
                           updated_at=row["updated_at"], deleted=bool(row["deleted"]),
                           synced_at=row["synced_at"])

    def list_students(self, class_id: int, query: str = "") -> list[Student]:
        query = (query or "").strip()
        if query:
            rows = self.db.query(
                "SELECT * FROM students WHERE class_id = ? AND deleted = 0 AND "
                "(name LIKE ? OR student_no LIKE ?) ORDER BY seat_no, student_no",
                (class_id, f"%{query}%", f"%{query}%"))
        else:
            rows = self.db.query(
                "SELECT * FROM students WHERE class_id = ? AND deleted = 0 "
                "ORDER BY seat_no, student_no", (class_id,))
        return [self._student_from_row(row) for row in rows]

    def student_by_no(self, class_id: int, student_no: str) -> Optional[Student]:
        row = self.db.query_one(
            "SELECT * FROM students WHERE class_id = ? AND student_no = ? AND deleted = 0 "
            "LIMIT 1", (class_id, student_no))
        return self._student_from_row(row) if row else None

    def student_by_id(self, student_id: int) -> Optional[Student]:
        row = self.db.query_one("SELECT * FROM students WHERE id = ?", (student_id,))
        return self._student_from_row(row) if row else None

    def add_student(self, class_id: int, student_no: str, name: str) -> Student:
        student_no = (student_no or "").strip()
        name = (name or "").strip()
        if not student_no:
            raise ValueError("学号不能为空")
        if not name:
            raise ValueError("姓名不能为空")
        exists = self.student_by_no(class_id, student_no)
        if exists:
            raise ValueError(f"学号 {student_no} 已存在（{exists.name}）")
        seat = self._next_seat_no(class_id)
        entity = Student.create(class_id, student_no, name, seat)
        try:
            with self.db.transaction() as conn:
                cursor = conn.execute(
                    "INSERT INTO students(class_id, student_no, name, seat_no, created_at, "
                    "updated_at) VALUES(?,?,?,?,?,?)",
                    (class_id, student_no, name, seat, entity.created_at, entity.updated_at))
                entity.id = int(cursor.lastrowid)
                self._enqueue(OutboxEntry.TYPE_STUDENT, entity.id, "upsert")
        except sqlite3.IntegrityError:
            raise ValueError(f"学号 {student_no} 已存在") from None
        return entity

    def delete_student(self, student_id: int) -> None:
        stamp = now_ms()
        with self.db.transaction() as conn:
            conn.execute("UPDATE students SET deleted = 1, updated_at = ? WHERE id = ?",
                         (stamp, student_id))
            conn.execute("DELETE FROM submissions WHERE student_id = ?", (student_id,))
            self._enqueue(OutboxEntry.TYPE_STUDENT, student_id, "delete")

    def _next_seat_no(self, class_id: int) -> int:
        row = self.db.query_one(
            "SELECT COALESCE(MAX(seat_no), 0) AS m FROM students WHERE class_id = ?", (class_id,))
        return int(row["m"]) + 1 if row else 1

    def _student_from_row(self, row: sqlite3.Row) -> Student:
        return Student(id=row["id"], class_id=row["class_id"], student_no=row["student_no"],
                       name=row["name"], seat_no=row["seat_no"], remote_id=row["remote_id"],
                       created_at=row["created_at"], updated_at=row["updated_at"],
                       deleted=bool(row["deleted"]), synced_at=row["synced_at"])

    def homework_summaries(self, class_id: int) -> list[HomeworkSummary]:
        rows = self.db.query(
            "SELECT h.id, h.class_id, h.title, h.subject, h.due_at, h.created_at, h.pages, "
            "h.note, "
            "(SELECT COUNT(*) FROM submissions sub WHERE sub.homework_id = h.id) "
            "AS submitted_count, "
            "(SELECT COUNT(*) FROM submissions sub WHERE sub.homework_id = h.id "
            "AND sub.status = 1) AS late_count, "
            "(SELECT COUNT(*) FROM students s WHERE s.class_id = h.class_id AND s.deleted = 0) "
            "AS total_students "
            "FROM homeworks h WHERE h.class_id = ? AND h.deleted = 0 "
            "ORDER BY h.created_at DESC, h.id DESC", (class_id,))
        return [HomeworkSummary(id=row["id"], class_id=row["class_id"], title=row["title"],
                                subject=row["subject"], due_at=row["due_at"],
                                created_at=row["created_at"],
                                submitted_count=row["submitted_count"],
                                total_students=row["total_students"], pages=row["pages"],
                                note=row["note"], late_count=row["late_count"])
                for row in rows]

    def homework_summary(self, homework_id: int) -> Optional[HomeworkSummary]:
        row = self.db.query_one(
            "SELECT h.id, h.class_id, h.title, h.subject, h.due_at, h.created_at, h.pages, "
            "h.note, "
            "(SELECT COUNT(*) FROM submissions sub WHERE sub.homework_id = h.id) "
            "AS submitted_count, "
            "(SELECT COUNT(*) FROM submissions sub WHERE sub.homework_id = h.id "
            "AND sub.status = 1) AS late_count, "
            "(SELECT COUNT(*) FROM students s WHERE s.class_id = h.class_id AND s.deleted = 0) "
            "AS total_students FROM homeworks h WHERE h.id = ?", (homework_id,))
        if not row:
            return None
        return HomeworkSummary(id=row["id"], class_id=row["class_id"], title=row["title"],
                               subject=row["subject"], due_at=row["due_at"],
                               created_at=row["created_at"],
                               submitted_count=row["submitted_count"],
                               total_students=row["total_students"], pages=row["pages"],
                               note=row["note"], late_count=row["late_count"])

    def get_homework(self, homework_id: int) -> Optional[Homework]:
        row = self.db.query_one("SELECT * FROM homeworks WHERE id = ?", (homework_id,))
        return self._homework_from_row(row) if row else None

    def create_homework(self, class_id: int, title: str, subject: Optional[str],
                        pages: int = 1, due_at: int = 0,
                        note: Optional[str] = None) -> Homework:
        title = (title or "").strip()
        if not title:
            raise ValueError("作业名称不能为空")
        subject = (subject or "").strip() or None
        note = (note or "").strip() or None
        entity = Homework.create(class_id, title, subject, pages, due_at, note=note)
        with self.db.transaction() as conn:
            cursor = conn.execute(
                "INSERT INTO homeworks(class_id, title, subject, pages, due_at, note, created_at, "
                "updated_at) VALUES(?,?,?,?,?,?,?,?)",
                (class_id, title, subject, max(1, pages), due_at, note, entity.created_at,
                 entity.updated_at))
            entity.id = int(cursor.lastrowid)
            self._enqueue(OutboxEntry.TYPE_HOMEWORK, entity.id, "upsert")
        return entity

    def delete_homework(self, homework_id: int) -> None:
        stamp = now_ms()
        with self.db.transaction() as conn:
            conn.execute("UPDATE homeworks SET deleted = 1, updated_at = ? WHERE id = ?",
                         (stamp, homework_id))
            conn.execute("DELETE FROM submissions WHERE homework_id = ?", (homework_id,))
            self._enqueue(OutboxEntry.TYPE_HOMEWORK, homework_id, "delete")

    def _homework_from_row(self, row: sqlite3.Row) -> Homework:
        return Homework(id=row["id"], class_id=row["class_id"], title=row["title"],
                        subject=row["subject"], pages=row["pages"], due_at=row["due_at"],
                        note=row["note"], remote_id=row["remote_id"],
                        created_at=row["created_at"], updated_at=row["updated_at"],
                        deleted=bool(row["deleted"]), synced_at=row["synced_at"])

    def homework_days(self, class_id: int, item_title: str) -> list[Homework]:
        """某个作业项名下的全部列，按布置时间升序（越往右越新）。"""
        rows = self.db.query(
            "SELECT * FROM homeworks WHERE class_id = ? AND title = ? AND deleted = 0 "
            "ORDER BY created_at, id", (class_id, item_title))
        return [self._homework_from_row(row) for row in rows]

    def _item_titles(self, class_id: int) -> list[str]:
        rows = self.db.query(
            "SELECT title FROM homeworks WHERE class_id = ? AND deleted = 0 "
            "GROUP BY title ORDER BY MAX(created_at) DESC", (class_id,))
        return [row["title"] for row in rows]

    def _require_title_free(self, class_id: int, title: str, allow: Optional[str] = None) -> None:
        for existing in self._item_titles(class_id):
            if existing == title and existing != allow:
                raise ValueError(f"已经有一个叫「{title}」的作业项")

    def _insert_day(self, class_id: int, title: str, subject: Optional[str],
                    note: Optional[str]) -> int:
        entity = self.create_homework(class_id, title, subject, note=note)
        return entity.id

    def create_homework_item(self, class_id: int, title: str, subject: Optional[str],
                             note: Optional[str]) -> int:
        """新建作业项并同时开出今天这一列，避免出现「有项没列」的空状态。

        :returns: 今天这一列（``homeworks.id``）
        """
        name = (title or "").strip()
        if not name:
            raise ValueError("作业项名称不能为空")
        self._require_title_free(class_id, name)
        return self._insert_day(class_id, name, (subject or "").strip() or None,
                                (note or "").strip() or None)

    def add_homework_day(self, class_id: int, item_title: str, subject: Optional[str],
                         note: Optional[str]) -> int:
        """给已有作业项加一列；同一天重复添加时直接返回已有那一列。

        :returns: 今天这一列（``homeworks.id``）
        """
        current = today()
        for day in self.homework_days(class_id, item_title):
            if day_key(day.created_at) == current:
                return day.id
        return self._insert_day(class_id, item_title, (subject or "").strip() or None,
                                (note or "").strip() or None)

    def rename_homework_item(self, class_id: int, old_title: str, new_title: str) -> None:
        """改名会落到该项下所有列，云端按 remote_id 更新，不会拆成两个作业项。"""
        name = (new_title or "").strip()
        if not name:
            raise ValueError("作业项名称不能为空")
        if name == old_title:
            return
        self._require_title_free(class_id, name, allow=old_title)
        stamp = now_ms()
        with self.db.transaction() as conn:
            conn.execute(
                "UPDATE homeworks SET title = ?, updated_at = ? WHERE class_id = ? AND title = ?",
                (name, stamp, class_id, old_title))
            for day in self.homework_days(class_id, name):
                self._enqueue(OutboxEntry.TYPE_HOMEWORK, day.id, "upsert")

    def update_homework_note(self, day_id: int, note: Optional[str]) -> None:
        """本次内容只在本机使用，所以不写发件箱，也不动 updated_at。"""
        value = (note or "").strip() or None
        self.db.execute("UPDATE homeworks SET note = ? WHERE id = ?", (value, day_id))

    def delete_homework_item(self, class_id: int, item_title: str) -> None:
        for day in self.homework_days(class_id, item_title):
            self.delete_homework(day.id)

    def homework_items(self, class_id: int) -> list[HomeworkItem]:
        """按 title 分组；组内按布置时间升序，组间按最近一次布置倒序。"""
        items: list[HomeworkItem] = []
        by_title: dict[str, HomeworkItem] = {}
        for summary in self.homework_summaries(class_id):
            item = by_title.get(summary.title)
            if item is None:
                item = HomeworkItem(title=summary.title)
                by_title[summary.title] = item
                items.append(item)
            item.days.append(summary)
        for item in items:
            item.days.sort(key=lambda day: (day.created_at, day.id))
            latest = item.days[-1]
            item.total_students = latest.total_students
            item.latest_submitted = latest.submitted_count
            item.latest_created_at = latest.created_at
            item.latest_note = latest.note
            item.subject = next((day.subject for day in item.days if day.subject), None)
        items.sort(key=lambda item: item.latest_created_at, reverse=True)
        return items

    def homework_stats(self, class_id: int, item_title: str) -> HomeworkStats:
        school_class = self.get_class(class_id)
        stats = HomeworkStats(class_name=school_class.name if school_class else "",
                              item_title=item_title)
        stats.days = [day for day in self.homework_summaries(class_id)
                      if day.title == item_title]
        stats.days.sort(key=lambda day: (day.created_at, day.id))
        stats.students = self.list_students(class_id)
        stats.init_grid()
        day_index = {day.id: index for index, day in enumerate(stats.days)}
        student_index = {student.id: index for index, student in enumerate(stats.students)}
        # 一次查完整个作业项的矩阵，避免按学生逐个查导致课堂数据量大时卡顿
        rows = self.db.query(
            "SELECT sub.homework_id, sub.student_id, sub.status FROM submissions sub "
            "INNER JOIN homeworks h ON h.id = sub.homework_id "
            "WHERE h.class_id = ? AND h.title = ? AND h.deleted = 0",
            (class_id, item_title))
        for row in rows:
            column = day_index.get(row["homework_id"])
            line = student_index.get(row["student_id"])
            if column is None or line is None:
                continue
            stats.set_status(line, column, row["status"] or Submission.STATUS_ON_TIME)
        return stats

    def all_homework_stats(self, class_id: int) -> list[HomeworkStats]:
        """导出整班用：顺序与卡片列表一致。"""
        return [self.homework_stats(class_id, item.title)
                for item in self.homework_items(class_id)]

    def record_submission(self, homework_id: int, student_id: int, status: int,
                          payload: str = "manual") -> bool:
        """手动录入或表格里改状态：没有记录就补一条，已有记录就改状态。

        :returns: True 表示新增，False 表示更新了已有记录
        """
        existing = self.db.query_one(
            "SELECT status FROM submissions WHERE homework_id = ? AND student_id = ?",
            (homework_id, student_id))
        key = homework_id * 1_000_003 + student_id
        if existing is not None:
            if int(existing["status"] or 0) == status:
                return False
            with self.db.transaction() as conn:
                conn.execute(
                    "UPDATE submissions SET status = ? WHERE homework_id = ? AND student_id = ?",
                    (status, homework_id, student_id))
                # 状态不上行，但要重新入队，让云端补一条缺失的收缴记录
                self._enqueue(OutboxEntry.TYPE_SUBMISSION, key, "upsert",
                              f"{homework_id}:{student_id}")
            return False
        with self.db.transaction() as conn:
            conn.execute(
                "INSERT INTO submissions(homework_id, student_id, scanned_at, qr_payload, "
                "device_name, status, synced) VALUES(?,?,?,?,?,?,0)",
                (homework_id, student_id, now_ms(), payload, self.settings.device_name, status))
            self._enqueue(OutboxEntry.TYPE_SUBMISSION, key, "upsert",
                          f"{homework_id}:{student_id}")
        return True

    def mark_submitted(self, homework_id: int, student_id: int, payload: str) -> bool:
        """记录一次收缴，补交与否按「录入日 vs 布置日」自动判定。

        :returns: True 表示本次确实新增，False 表示此前已记录（状态可能已被改写）。
        """
        homework = self.get_homework(homework_id)
        status = Submission.STATUS_LATE if homework is not None and is_late(homework.created_at) \
            else Submission.STATUS_ON_TIME
        return self.record_submission(homework_id, student_id, status, payload)

    def undo_submission(self, homework_id: int, student_id: int) -> None:
        with self.db.transaction() as conn:
            conn.execute("DELETE FROM submissions WHERE homework_id = ? AND student_id = ?",
                         (homework_id, student_id))
            self.db.execute(
                "DELETE FROM sync_outbox WHERE entity_type = ? AND local_id = ?",
                (OutboxEntry.TYPE_SUBMISSION, homework_id * 1_000_003 + student_id))

    def list_unsubmitted(self, homework_id: int, class_id: int) -> list[Student]:
        rows = self.db.query(
            "SELECT s.* FROM students s LEFT JOIN submissions sub "
            "ON sub.student_id = s.id AND sub.homework_id = ? "
            "WHERE s.class_id = ? AND s.deleted = 0 AND sub.student_id IS NULL "
            "ORDER BY s.seat_no, s.student_no", (homework_id, class_id))
        return [self._student_from_row(row) for row in rows]

    def list_submitted(self, homework_id: int, class_id: int) -> list[Student]:
        rows = self.db.query(
            "SELECT s.* FROM students s INNER JOIN submissions sub "
            "ON sub.student_id = s.id AND sub.homework_id = ? "
            "WHERE s.class_id = ? AND s.deleted = 0 ORDER BY sub.scanned_at DESC",
            (homework_id, class_id))
        return [self._student_from_row(row) for row in rows]

    def recent_submissions(self, homework_id: int,
                           limit: int = 30) -> list[tuple[Student, Submission]]:
        rows = self.db.query(
            "SELECT s.*, sub.scanned_at AS scan_at, sub.qr_payload AS scan_payload, "
            "sub.device_name AS scan_device FROM students s INNER JOIN submissions sub "
            "ON sub.student_id = s.id WHERE sub.homework_id = ? "
            "ORDER BY sub.scanned_at DESC LIMIT ?", (homework_id, limit))
        result = []
        for row in rows:
            student = self._student_from_row(row)
            result.append((student, Submission(homework_id=homework_id, student_id=student.id,
                                               scanned_at=row["scan_at"],
                                               qr_payload=row["scan_payload"] or "",
                                               device_name=row["scan_device"] or "")))
        return result

    def submission_count(self, homework_id: int) -> int:
        row = self.db.query_one(
            "SELECT COUNT(*) AS c FROM submissions WHERE homework_id = ?", (homework_id,))
        return int(row["c"]) if row else 0

    def repair_outbox(self) -> None:
        for row in self.db.query("SELECT id FROM classes WHERE remote_id IS NULL AND deleted = 0"):
            self._enqueue(OutboxEntry.TYPE_CLASS, int(row["id"]), "upsert")
        for row in self.db.query(
                "SELECT id, class_id FROM students WHERE remote_id IS NULL AND deleted = 0"):
            self._enqueue(OutboxEntry.TYPE_STUDENT, int(row["id"]), "upsert")
        for row in self.db.query(
                "SELECT id, class_id FROM homeworks WHERE remote_id IS NULL AND deleted = 0"):
            self._enqueue(OutboxEntry.TYPE_HOMEWORK, int(row["id"]), "upsert")
        for row in self.db.query(
                "SELECT homework_id, student_id FROM submissions WHERE synced = 0"):
            self._enqueue(OutboxEntry.TYPE_SUBMISSION,
                          int(row["homework_id"]) * 1_000_003 + int(row["student_id"]),
                          "upsert", f"{row['homework_id']}:{row['student_id']}")

    def set_remote_id(self, table: str, local_id: int, remote_id: str) -> None:
        if table not in ("classes", "students", "homeworks"):
            raise ValueError("未知的表")
        self.db.execute(f"UPDATE {table} SET remote_id = ?, synced_at = ? WHERE id = ?",
                        (remote_id, now_ms(), local_id))

    def mark_synced(self, entity_type: str, local_id: int,
                    payload: Optional[str] = None) -> None:
        stamp = now_ms()
        if entity_type == OutboxEntry.TYPE_SUBMISSION:
            # 发件箱主键是混算出来的，真正的两个 ID 存在 payload 里
            text = payload or ""
            left, _, right = text.partition(":")
            try:
                homework_id, student_id = int(left), int(right)
            except ValueError:
                return
            self.db.execute(
                "UPDATE submissions SET synced = 1 WHERE homework_id = ? AND student_id = ?",
                (homework_id, student_id))
            return
        table = {OutboxEntry.TYPE_CLASS: "classes",
                 OutboxEntry.TYPE_STUDENT: "students",
                 OutboxEntry.TYPE_HOMEWORK: "homeworks"}.get(entity_type)
        if table:
            self.db.execute(f"UPDATE {table} SET synced_at = ? WHERE id = ?", (stamp, local_id))

    def merge_pulled(self, payload: dict) -> int:
        """把 pull 到的远端增量并入本地。

        :param payload: 云端返回的 ``classes``/``students``/``homeworks``/``submissions``。
        :returns: 实际落库的条目数。
        """
        applied = 0
        with self.db.transaction() as conn:
            applied += self._merge_classes(conn, payload.get("classes") or [])
            applied += self._merge_students(conn, payload.get("students") or [])
            applied += self._merge_homeworks(conn, payload.get("homeworks") or [])
            applied += self._merge_submissions(conn, payload.get("submissions") or [])
        return applied

    def _merge_classes(self, conn, items) -> int:
        count = 0
        stamp = now_ms()
        for item in items:
            remote_id = (item.get("remoteId") or "").strip()
            name = (item.get("name") or "").strip()
            if not remote_id or not name:
                continue
            row = conn.execute("SELECT * FROM classes WHERE remote_id = ?",
                               (remote_id,)).fetchone()
            if row is None:
                # 本地刚建、还没同步的班级同名时复用，避免拉取后出现两份
                row = conn.execute(
                    "SELECT * FROM classes WHERE name = ? AND remote_id IS NULL AND deleted = 0 "
                    "LIMIT 1", (name,)).fetchone()
            deleted = 1 if item.get("deleted") else 0
            updated_at = int(item.get("updatedAt") or stamp)
            if row is None:
                conn.execute(
                    "INSERT INTO classes(name, grade, remote_id, created_at, updated_at, deleted, "
                    "synced_at) VALUES(?,?,?,?,?,?,?)",
                    (name, item.get("grade"), remote_id, updated_at, updated_at, deleted, stamp))
            else:
                conn.execute(
                    "UPDATE classes SET remote_id = ?, name = ?, grade = ?, deleted = ?, "
                    "updated_at = ?, synced_at = ? WHERE id = ?",
                    (remote_id, name, item.get("grade", row["grade"]), deleted, updated_at,
                     stamp, row["id"]))
            count += 1
        return count

    def _merge_students(self, conn, items) -> int:
        count = 0
        stamp = now_ms()
        for item in items:
            remote_id = (item.get("remoteId") or "").strip()
            class_remote = (item.get("classRemoteId") or "").strip()
            student_no = (item.get("studentNo") or "").strip()
            name = (item.get("name") or "").strip()
            if not remote_id or not class_remote or not student_no:
                continue
            class_row = conn.execute("SELECT id FROM classes WHERE remote_id = ?",
                                     (class_remote,)).fetchone()
            if class_row is None:
                continue
            class_id = int(class_row["id"])
            row = conn.execute("SELECT * FROM students WHERE remote_id = ?",
                               (remote_id,)).fetchone()
            if row is None:
                row = conn.execute(
                    "SELECT * FROM students WHERE class_id = ? AND student_no = ?",
                    (class_id, student_no)).fetchone()
            deleted = 1 if item.get("deleted") else 0
            updated_at = int(item.get("updatedAt") or stamp)
            if row is None:
                conn.execute(
                    "INSERT OR IGNORE INTO students(class_id, student_no, name, seat_no, remote_id,"
                    " created_at, updated_at, deleted, synced_at) VALUES(?,?,?,?,?,?,?,?,?)",
                    (class_id, student_no, name or student_no, int(item.get("seatNo") or 0),
                     remote_id, stamp, updated_at, deleted, stamp))
            else:
                conn.execute(
                    "UPDATE students SET remote_id = ?, student_no = ?, name = ?, deleted = ?, "
                    "updated_at = ?, synced_at = ? WHERE id = ?",
                    (remote_id, student_no, name or row["name"], deleted, updated_at, stamp,
                     row["id"]))
            count += 1
        return count

    def _merge_homeworks(self, conn, items) -> int:
        count = 0
        stamp = now_ms()
        for item in items:
            remote_id = (item.get("remoteId") or "").strip()
            class_remote = (item.get("classRemoteId") or "").strip()
            title = (item.get("title") or "").strip()
            if not remote_id or not class_remote or not title:
                continue
            class_row = conn.execute("SELECT id FROM classes WHERE remote_id = ?",
                                     (class_remote,)).fetchone()
            if class_row is None:
                continue
            class_id = int(class_row["id"])
            row = conn.execute("SELECT * FROM homeworks WHERE remote_id = ?",
                               (remote_id,)).fetchone()
            # title 不再是唯一键（同名多行=同一作业项的多次布置），只能按 remote_id 对齐，
            # 否则会把不同日子串成同一条远端记录
            deleted = 1 if item.get("deleted") else 0
            updated_at = int(item.get("updatedAt") or stamp)
            if row is None:
                conn.execute(
                    "INSERT INTO homeworks(class_id, title, subject, pages, due_at, remote_id, "
                    "created_at, updated_at, deleted, synced_at) VALUES(?,?,?,?,?,?,?,?,?,?)",
                    (class_id, title, item.get("subject"), 1, int(item.get("dueAt") or 0),
                     remote_id, stamp, updated_at, deleted, stamp))
            else:
                conn.execute(
                    "UPDATE homeworks SET remote_id = ?, title = ?, subject = ?, due_at = ?, "
                    "deleted = ?, updated_at = ?, synced_at = ? WHERE id = ?",
                    (remote_id, title, item.get("subject", row["subject"]),
                     int(item.get("dueAt") or row["due_at"]), deleted, updated_at, stamp,
                     row["id"]))
            count += 1
        return count

    def _merge_submissions(self, conn, items) -> int:
        count = 0
        for item in items:
            homework_remote = (item.get("homeworkRemoteId") or "").strip()
            student_remote = (item.get("studentRemoteId") or "").strip()
            if not homework_remote or not student_remote:
                continue
            homework = conn.execute("SELECT id FROM homeworks WHERE remote_id = ?",
                                    (homework_remote,)).fetchone()
            student = conn.execute("SELECT id FROM students WHERE remote_id = ?",
                                   (student_remote,)).fetchone()
            if homework is None or student is None:
                continue
            conn.execute(
                "INSERT OR REPLACE INTO submissions(homework_id, student_id, scanned_at, "
                "qr_payload, device_name, status, synced) VALUES(?,?,?,?,?,0,1)",
                (int(homework["id"]), int(student["id"]),
                 int(item.get("scannedAt") or now_ms()), item.get("qrPayload") or "",
                 item.get("deviceName") or ""))
            count += 1
        return count
