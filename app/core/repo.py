from __future__ import annotations

import sqlite3
from typing import Iterable, Optional

from app.core.daykey import day_key, is_late
from app.core.models import (
    ClassSummary,
    Homework,
    HomeworkItem,
    HomeworkStats,
    HomeworkSummary,
    ImportResult,
    ImportRow,
    OutboxEntry,
    SchoolClass,
    Student,
    Submission,
    SubjectCell,
    now_ms,
)
from app.core.store import Database

# 布置日（一列）的公共投影：卡片、统计表、扫码页都从这里取，避免各写一份计数子查询
_SUMMARY_COLUMNS = (
    "h.id, h.class_id, h.title, h.subject, h.note, h.due_at, h.created_at, h.pages, "
    "(SELECT COUNT(*) FROM submissions sub WHERE sub.homework_id = h.id) AS submitted_count, "
    "(SELECT COUNT(*) FROM students s WHERE s.class_id = h.class_id AND s.deleted = 0) "
    "AS total_students "
)


class Repository:
    """业务数据入口，写操作同步维护发件箱，保证离线操作可重放。"""

    def __init__(self, db: Database, settings):
        self.db = db
        self.settings = settings

    def _enqueue(self, entity_type: str, local_id: int, op: str,
                 payload: Optional[str] = None) -> None:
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

    def outbox_delete(self, entry_id: int) -> None:
        self.db.execute("DELETE FROM sync_outbox WHERE id = ?", (entry_id,))

    def outbox_delete_entity(self, entity_type: str, local_id: int) -> None:
        self.db.execute(
            "DELETE FROM sync_outbox WHERE entity_type = ? AND local_id = ?",
            (entity_type, local_id))

    def outbox_counts(self) -> dict[str, int]:
        rows = self.db.query(
            "SELECT entity_type, COUNT(*) AS c FROM sync_outbox GROUP BY entity_type")
        return {row["entity_type"]: int(row["c"]) for row in rows}

    # ------------------------------------------------------------------ 班级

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

    def class_by_remote_id(self, remote_id: str) -> Optional[SchoolClass]:
        row = self.db.query_one("SELECT * FROM classes WHERE remote_id = ?", (remote_id,))
        return self._class_from_row(row) if row else None

    def class_by_name(self, name: str) -> Optional[SchoolClass]:
        row = self.db.query_one(
            "SELECT * FROM classes WHERE name = ? AND deleted = 0 ORDER BY id LIMIT 1", (name,))
        return self._class_from_row(row) if row else None

    def find_unsynced_class_by_name(self, name: str) -> Optional[SchoolClass]:
        row = self.db.query_one(
            "SELECT * FROM classes WHERE name = ? AND remote_id IS NULL AND deleted = 0 "
            "LIMIT 1", (name,))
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

    def update_class(self, entity: SchoolClass) -> None:
        name = (entity.name or "").strip()
        if not name:
            raise ValueError("班级名称不能为空")
        other = self.class_by_name(name)
        if other and other.id != entity.id:
            raise ValueError(f"班级「{name}」已存在")
        entity.name = name
        entity.updated_at = now_ms()
        with self.db.transaction() as conn:
            conn.execute("UPDATE classes SET name = ?, grade = ?, updated_at = ? WHERE id = ?",
                         (entity.name, entity.grade, entity.updated_at, entity.id))
            self._enqueue(OutboxEntry.TYPE_CLASS, entity.id, "upsert")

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

    # ------------------------------------------------------------------ 学生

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

    def update_student(self, entity: Student) -> None:
        student_no = (entity.student_no or "").strip()
        name = (entity.name or "").strip()
        if not student_no or not name:
            raise ValueError("学号与姓名不能为空")
        other = self.student_by_no(entity.class_id, student_no)
        if other and other.id != entity.id:
            raise ValueError(f"学号 {student_no} 已被占用")
        entity.student_no = student_no
        entity.name = name
        entity.updated_at = now_ms()
        try:
            with self.db.transaction() as conn:
                conn.execute(
                    "UPDATE students SET student_no = ?, name = ?, seat_no = ?, updated_at = ? "
                    "WHERE id = ?",
                    (student_no, name, entity.seat_no, entity.updated_at, entity.id))
                self._enqueue(OutboxEntry.TYPE_STUDENT, entity.id, "upsert")
        except sqlite3.IntegrityError:
            raise ValueError(f"学号 {student_no} 已被占用") from None

    def delete_student(self, student_id: int) -> None:
        stamp = now_ms()
        with self.db.transaction() as conn:
            conn.execute("UPDATE students SET deleted = 1, updated_at = ? WHERE id = ?",
                         (stamp, student_id))
            conn.execute("DELETE FROM submissions WHERE student_id = ?", (student_id,))
            self._enqueue(OutboxEntry.TYPE_STUDENT, student_id, "delete")

    def import_students(self, class_id: int, rows: Iterable[ImportRow]) -> ImportResult:
        result = ImportResult()
        seat = self._next_seat_no(class_id)
        with self.db.transaction() as conn:
            for row in rows:
                student_no = (row.student_no or "").strip()
                name = (row.name or "").strip()
                if not student_no or not name:
                    result.skipped += 1
                    continue
                existing = conn.execute(
                    "SELECT 1 FROM students WHERE class_id = ? AND student_no = ? AND deleted = 0",
                    (class_id, student_no)).fetchone()
                if existing:
                    result.skipped += 1
                    result.duplicates.append(student_no)
                    continue
                stamp = now_ms()
                cursor = conn.execute(
                    "INSERT INTO students(class_id, student_no, name, seat_no, created_at, "
                    "updated_at) VALUES(?,?,?,?,?,?)",
                    (class_id, student_no, name, seat, stamp, stamp))
                self._enqueue(OutboxEntry.TYPE_STUDENT, int(cursor.lastrowid), "upsert")
                seat += 1
                result.inserted += 1
        return result

    def _next_seat_no(self, class_id: int) -> int:
        row = self.db.query_one(
            "SELECT COALESCE(MAX(seat_no), 0) AS m FROM students WHERE class_id = ?", (class_id,))
        return int(row["m"]) + 1 if row else 1

    def _student_from_row(self, row: sqlite3.Row) -> Student:
        return Student(id=row["id"], class_id=row["class_id"], student_no=row["student_no"],
                       name=row["name"], seat_no=row["seat_no"], remote_id=row["remote_id"],
                       created_at=row["created_at"], updated_at=row["updated_at"],
                       deleted=bool(row["deleted"]), synced_at=row["synced_at"])

    # ------------------------------------------------------------------ 作业

    def homework_summary(self, homework_id: int) -> Optional[HomeworkSummary]:
        row = self.db.query_one(
            "SELECT " + _SUMMARY_COLUMNS + "FROM homeworks h WHERE h.id = ?", (homework_id,))
        return self._summary_from_row(row) if row else None

    def _homework_days(self, class_id: int, item_title: str) -> list[HomeworkSummary]:
        rows = self.db.query(
            "SELECT " + _SUMMARY_COLUMNS + "FROM homeworks h WHERE h.class_id = ? "
            "AND h.deleted = 0 AND h.title = ? ORDER BY h.created_at, h.id",
            (class_id, item_title))
        return [self._summary_from_row(row) for row in rows]

    def _summary_from_row(self, row: sqlite3.Row) -> HomeworkSummary:
        return HomeworkSummary(id=row["id"], class_id=row["class_id"], title=row["title"],
                               subject=row["subject"], note=row["note"],
                               due_at=row["due_at"], created_at=row["created_at"],
                               submitted_count=row["submitted_count"],
                               total_students=row["total_students"], pages=row["pages"])

    def homework_items(self, class_id: int) -> list[HomeworkItem]:
        """作业项列表：同名 homeworks 行合并成一项，项内按日期升序排成列。

        :param class_id: 班级主键
        :returns: 按最近布置时间倒序的作业项
        """
        rows = self.db.query(
            "SELECT " + _SUMMARY_COLUMNS + "FROM homeworks h WHERE h.class_id = ? "
            "AND h.deleted = 0 ORDER BY h.title, h.created_at, h.id", (class_id,))
        items: list[HomeworkItem] = []
        current: Optional[HomeworkItem] = None
        for row in rows:
            summary = self._summary_from_row(row)
            if current is None or summary.title != current.title:
                current = HomeworkItem(title=summary.title)
                items.append(current)
            current.days.append(summary)
        for item in items:
            latest = item.days[-1]
            item.total_students = latest.total_students
            item.latest_submitted = latest.submitted_count
            item.latest_created_at = latest.created_at
            item.latest_note = latest.note
            item.subject = next((day.subject for day in item.days
                                 if (day.subject or "").strip()), None)
        # 最近布置过的作业项排在最前面
        items.sort(key=lambda item: item.latest_created_at, reverse=True)
        return items

    def homework_stats(self, class_id: int, item_title: str) -> HomeworkStats:
        entity = self.get_class(class_id)
        stats = HomeworkStats(class_name=entity.name if entity else "",
                              item_title=item_title)
        stats.days = self._homework_days(class_id, item_title)
        stats.students = self.list_students(class_id)
        stats.init_grid()
        day_index = {day.id: index for index, day in enumerate(stats.days)}
        student_index = {student.id: index for index, student in enumerate(stats.students)}
        rows = self.db.query(
            "SELECT sub.homework_id AS day_id, sub.student_id, sub.status FROM submissions sub "
            "INNER JOIN homeworks h ON h.id = sub.homework_id "
            "WHERE h.class_id = ? AND h.title = ? AND h.deleted = 0",
            (class_id, item_title))
        for row in rows:
            day = day_index.get(int(row["day_id"]))
            student = student_index.get(int(row["student_id"]))
            if day is None or student is None:
                continue
            stats.set_status(student, day, int(row["status"]))
        return stats

    def all_homework_stats(self, class_id: int) -> list[HomeworkStats]:
        return [self.homework_stats(class_id, item.title)
                for item in self.homework_items(class_id)]

    def get_homework(self, homework_id: int) -> Optional[Homework]:
        row = self.db.query_one("SELECT * FROM homeworks WHERE id = ?", (homework_id,))
        return self._homework_from_row(row) if row else None

    def create_homework_item(self, class_id: int, title: str, subject: Optional[str] = None,
                             note: str = "") -> int:
        """新建作业项，同时开出今天这一列，避免出现「有项没列」的空状态。

        :param class_id: 班级主键
        :param title: 作业项名称，同一班级内不能重复
        :param subject: 学科，可为空
        :param note: 本次内容，可为空
        :returns: 今天这一列的主键
        :raises ValueError: 名称为空或已存在同名作业项
        """
        title = (title or "").strip()
        if not title:
            raise ValueError("作业名称不能为空")
        self._require_title_free(class_id, title, None)
        return self._insert_homework_day(class_id, title, subject, note)

    def add_homework_day(self, class_id: int, item_title: str, subject: Optional[str] = None,
                         note: str = "") -> int:
        """给已有作业项加一列；今天已经有这一列时直接返回它。

        :param class_id: 班级主键
        :param item_title: 作业项名称
        :param subject: 学科，可为空
        :param note: 本次内容，可为空
        :returns: 这一列的主键
        """
        title = (item_title or "").strip()
        if not title:
            raise ValueError("作业名称不能为空")
        current = day_key(now_ms())
        for summary in self._homework_days(class_id, title):
            if day_key(summary.created_at) == current:
                return summary.id
        return self._insert_homework_day(class_id, title, subject, note)

    def _insert_homework_day(self, class_id: int, title: str, subject: Optional[str],
                             note: str) -> int:
        stamp = now_ms()
        entity = Homework.create(class_id, title, subject, 1, 0, stamp)
        entity.note = (note or "").strip() or None
        with self.db.transaction() as conn:
            cursor = conn.execute(
                "INSERT INTO homeworks(class_id, title, subject, pages, due_at, note, created_at, "
                "updated_at) VALUES(?,?,?,?,?,?,?,?)",
                (class_id, title, subject, 1, 0, entity.note, entity.created_at,
                 entity.updated_at))
            entity.id = int(cursor.lastrowid)
            self._enqueue(OutboxEntry.TYPE_HOMEWORK, entity.id, "upsert")
        return entity.id

    def _require_title_free(self, class_id: int, title: str, allowed: Optional[str]) -> None:
        for item in self.homework_items(class_id):
            if item.title == title and item.title != (allowed or ""):
                raise ValueError(f"已经有一个叫「{title}」的作业项")

    def rename_homework_item(self, class_id: int, old_title: str, new_title: str) -> None:
        """改作业项名称：该项下所有列一起改，云端按 remoteId 更新，不会拆成两项。"""
        old = (old_title or "").strip()
        new = (new_title or "").strip()
        if not new:
            raise ValueError("作业名称不能为空")
        if new == old:
            return
        self._require_title_free(class_id, new, old)
        stamp = now_ms()
        with self.db.transaction() as conn:
            rows = conn.execute(
                "SELECT id FROM homeworks WHERE class_id = ? AND title = ? AND deleted = 0",
                (class_id, old)).fetchall()
            conn.execute(
                "UPDATE homeworks SET title = ?, updated_at = ? WHERE class_id = ? "
                "AND title = ? AND deleted = 0", (new, stamp, class_id, old))
            for row in rows:
                self._enqueue(OutboxEntry.TYPE_HOMEWORK, int(row["id"]), "upsert")

    def update_homework_note(self, day_id: int, note: str) -> None:
        # note 只在本机使用，同步协议里没有这个字段，所以不写发件箱
        self.db.execute("UPDATE homeworks SET note = ?, updated_at = ? WHERE id = ?",
                        ((note or "").strip() or None, now_ms(), day_id))

    def delete_homework(self, homework_id: int) -> None:
        stamp = now_ms()
        with self.db.transaction() as conn:
            conn.execute("UPDATE homeworks SET deleted = 1, updated_at = ? WHERE id = ?",
                         (stamp, homework_id))
            conn.execute("DELETE FROM submissions WHERE homework_id = ?", (homework_id,))
            self._enqueue(OutboxEntry.TYPE_HOMEWORK, homework_id, "delete")

    def delete_homework_item(self, class_id: int, item_title: str) -> None:
        """删除整个作业项：所有列软删除，远端逐条 delete。"""
        title = (item_title or "").strip()
        stamp = now_ms()
        with self.db.transaction() as conn:
            rows = conn.execute(
                "SELECT id FROM homeworks WHERE class_id = ? AND title = ? AND deleted = 0",
                (class_id, title)).fetchall()
            for row in rows:
                homework_id = int(row["id"])
                conn.execute("UPDATE homeworks SET deleted = 1, updated_at = ? WHERE id = ?",
                             (stamp, homework_id))
                conn.execute("DELETE FROM submissions WHERE homework_id = ?", (homework_id,))
                self._enqueue(OutboxEntry.TYPE_HOMEWORK, homework_id, "delete")

    def _homework_from_row(self, row: sqlite3.Row) -> Homework:
        return Homework(id=row["id"], class_id=row["class_id"], title=row["title"],
                        subject=row["subject"], note=row["note"], pages=row["pages"],
                        due_at=row["due_at"], remote_id=row["remote_id"],
                        created_at=row["created_at"], updated_at=row["updated_at"],
                        deleted=bool(row["deleted"]), synced_at=row["synced_at"])

    # ------------------------------------------------------------------ 收缴

    def mark_submitted(self, homework_id: int, student_id: int, payload: str) -> bool:
        """记录一次收缴，状态按「录入日 vs 布置日」自动判定补交。

        :param homework_id: 布置日（一列）的主键
        :param student_id: 学生主键
        :param payload: 二维码原文或 ``manual``
        :returns: True 表示本次确实新增了一条记录
        """
        homework = self.get_homework(homework_id)
        late = homework is not None and is_late(homework.created_at)
        status = Submission.STATUS_LATE if late else Submission.STATUS_ON_TIME
        return self.record_submission(homework_id, student_id, status, payload)

    def record_submission(self, homework_id: int, student_id: int, status: int,
                          payload: str = "manual") -> bool:
        """写入或改写一条收缴记录。

        已有记录且状态不同时只改状态并重新入发件箱，方便统计表里把「按时交」
        改成「补交」；状态相同时什么也不做，重复扫码不会重复计数。

        :param homework_id: 布置日（一列）的主键
        :param student_id: 学生主键
        :param status: ``Submission.STATUS_ON_TIME`` 或 ``Submission.STATUS_LATE``
        :param payload: 二维码原文或 ``manual``
        :returns: True 表示本次是新增，False 表示已有记录
        """
        key = homework_id * 1_000_003 + student_id
        existing = self.db.query_one(
            "SELECT status FROM submissions WHERE homework_id = ? AND student_id = ?",
            (homework_id, student_id))
        if existing is not None:
            if int(existing["status"]) != int(status):
                with self.db.transaction() as conn:
                    conn.execute(
                        "UPDATE submissions SET status = ? WHERE homework_id = ? "
                        "AND student_id = ?", (int(status), homework_id, student_id))
                    self._enqueue(OutboxEntry.TYPE_SUBMISSION, key, "upsert",
                                  f"{homework_id}:{student_id}")
            return False
        stamp = now_ms()
        with self.db.transaction() as conn:
            conn.execute(
                "INSERT INTO submissions(homework_id, student_id, scanned_at, status, qr_payload, "
                "device_name, synced) VALUES(?,?,?,?,?,?,0)",
                (homework_id, student_id, stamp, int(status), payload,
                 self.settings.device_name))
            self._enqueue(OutboxEntry.TYPE_SUBMISSION, key, "upsert",
                          f"{homework_id}:{student_id}")
        return True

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

    def recent_submissions(self, homework_id: int, limit: int = 30) -> list[tuple[Student, Submission]]:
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

    def has_submission(self, homework_id: int, student_id: int) -> bool:
        return self.db.query_one(
            "SELECT 1 FROM submissions WHERE homework_id = ? AND student_id = ?",
            (homework_id, student_id)) is not None

    def list_subjects(self, class_id: int = 0) -> list[str]:
        rows = self.db.query(
            "SELECT DISTINCT subject FROM homeworks WHERE subject IS NOT NULL "
            "AND subject <> '' AND deleted = 0 AND (? <= 0 OR class_id = ?) ORDER BY subject",
            (class_id, class_id))
        return [row["subject"] for row in rows]

    def list_subject_cells(self, subject: str, class_id: int, start: int, end: int) -> list[SubjectCell]:
        rows = self.db.query(
            "SELECT c.id AS class_id, c.name AS class_name, s.student_no, s.name AS student_name, "
            "h.id AS homework_id, h.title AS homework_title, h.created_at AS homework_created_at, "
            "CASE WHEN sub.student_id IS NULL THEN 0 ELSE 1 END AS submitted "
            "FROM homeworks h "
            "INNER JOIN classes c ON c.id = h.class_id "
            "INNER JOIN students s ON s.class_id = h.class_id AND s.deleted = 0 "
            "LEFT JOIN submissions sub ON sub.homework_id = h.id AND sub.student_id = s.id "
            "WHERE h.deleted = 0 AND c.deleted = 0 AND h.subject = ? "
            "AND (? <= 0 OR h.class_id = ?) AND h.created_at >= ? AND h.created_at <= ? "
            "ORDER BY c.name, s.seat_no, s.student_no, h.created_at, h.id",
            (subject, class_id, class_id, start, end))
        return [SubjectCell(class_id=row["class_id"], class_name=row["class_name"],
                            student_no=row["student_no"], student_name=row["student_name"],
                            homework_id=row["homework_id"], homework_title=row["homework_title"],
                            homework_created_at=row["homework_created_at"],
                            submitted=bool(row["submitted"])) for row in rows]

    # ------------------------------------------------------------------ 同步合并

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
            # title 不再唯一（同名多行是同一天的不同列），只能按 remoteId 认领本机行
            row = conn.execute("SELECT * FROM homeworks WHERE remote_id = ?",
                               (remote_id,)).fetchone()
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
                "INSERT OR REPLACE INTO submissions(homework_id, student_id, scanned_at, status, "
                "qr_payload, device_name, synced) VALUES(?,?,?,0,?,?,1)",
                (int(homework["id"]), int(student["id"]),
                 int(item.get("scannedAt") or now_ms()), item.get("qrPayload") or "",
                 item.get("deviceName") or ""))
            count += 1
        return count
