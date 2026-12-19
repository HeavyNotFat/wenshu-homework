from __future__ import annotations

import time
from dataclasses import dataclass

from app.core.api import ApiError, WenshuApi
from app.core.models import OutboxEntry
from app.core.presets import PresetStore
from app.core.repo import Repository


@dataclass
class SyncResult:
    uploaded: int = 0
    downloaded: int = 0


class SyncEngine:
    """离线优先同步：先拉远端增量合并，再按 班级→学生→作业→收缴 的依赖顺序推发件箱。"""

    PUSH_BATCH = 300
    MAX_ROUNDS = 5

    def __init__(self, repo: Repository, api: WenshuApi, settings, presets: PresetStore):
        self.repo = repo
        self.api = api
        self.settings = settings
        self.presets = presets

    def account(self) -> str:
        return self.presets.account_key(self.settings.phone, self.settings.device_id)

    def login(self, phone: str, code: str) -> str:
        response = self.api.sms_verify(phone, code, self.settings.device_name)
        token = str(response.get("token") or "")
        if not token:
            raise ApiError("服务器未返回登录令牌")
        self.settings.token = token
        self.settings.phone = str(response.get("phone") or phone)
        self.settings.display_name = str(response.get("displayName") or "")
        self.presets.ensure_seeded(self.account())
        return self.settings.display_name

    def logout(self) -> None:
        self.settings.token = ""
        self.settings.phone = ""
        self.settings.display_name = ""
        self.settings.last_sync_at = 0

    def sync(self) -> SyncResult:
        if not self.settings.logged_in:
            raise ApiError("请先登录云账号", 401)
        result = SyncResult()
        try:
            response = self.api.pull(self.settings.last_sync_at) or {}
            result.downloaded = self.repo.merge_pulled(response)
            cursor = int(response.get("cursor") or 0)
            result.uploaded = self._push_pending()
        except ApiError as error:
            if error.is_auth_failure:
                self.settings.token = ""
            raise
        self.settings.last_sync_at = cursor if cursor > 0 else int(time.time() * 1000)
        return result

    def _push_pending(self) -> int:
        self.repo.repair_outbox()
        total = 0
        for _ in range(self.MAX_ROUNDS):
            entries = self.repo.outbox_head(self.PUSH_BATCH)
            if not entries:
                break
            grouped: dict[str, list[OutboxEntry]] = {}
            for entry in entries:
                grouped.setdefault(entry.entity_type, []).append(entry)
            changes: dict[str, list] = {}
            sent: list[OutboxEntry] = []
            self._build_classes(changes, grouped.get(OutboxEntry.TYPE_CLASS), sent)
            self._build_students(changes, grouped.get(OutboxEntry.TYPE_STUDENT), sent)
            self._build_homeworks(changes, grouped.get(OutboxEntry.TYPE_HOMEWORK), sent)
            self._build_submissions(changes, grouped.get(OutboxEntry.TYPE_SUBMISSION), sent)
            if not sent:
                break
            response = self.api.push(changes or {})
            self._apply_remote_ids(response.get("ids") or {})
            with self.repo.db.transaction() as conn:
                for entry in sent:
                    conn.execute("DELETE FROM sync_outbox WHERE id = ?", (entry.id,))
            for entry in sent:
                self.repo.mark_synced(entry.entity_type, entry.local_id, entry.payload)
            total += len(sent)
            # 有父级尚未拿到 remoteId 的条目时，下一轮补推
            if len(sent) < len(entries):
                continue
            if self.repo.pending_count() == 0:
                break
        self.sync_presets()
        return total

    def _client_id(self, local_id: int) -> str:
        return f"{self.settings.device_id}:{local_id}"

    @staticmethod
    def _local_id(client_id: str) -> int:
        _, _, tail = str(client_id).rpartition(":")
        try:
            return int(tail)
        except ValueError:
            return -1

    def _build_classes(self, changes, entries, sent) -> None:
        if not entries:
            return
        items = []
        for entry in entries:
            entity = self.repo.get_class(entry.local_id)
            if entity is None:
                sent.append(entry)
                continue
            item = {
                "clientId": self._client_id(entry.local_id),
                "name": entity.name,
                "deleted": bool(entity.deleted or entry.op == "delete"),
                "updatedAt": entity.updated_at,
            }
            if entity.remote_id:
                item["remoteId"] = entity.remote_id
            if entity.grade:
                item["grade"] = entity.grade
            items.append(item)
            sent.append(entry)
        if items:
            changes["classes"] = items

    def _build_students(self, changes, entries, sent) -> None:
        if not entries:
            return
        items = []
        for entry in entries:
            student = self.repo.student_by_id(entry.local_id)
            if student is None:
                sent.append(entry)
                continue
            school_class = self.repo.get_class(student.class_id)
            if school_class is None or not school_class.remote_id:
                continue
            item = {
                "clientId": self._client_id(entry.local_id),
                "classRemoteId": school_class.remote_id,
                "studentNo": student.student_no,
                "name": student.name,
                "seatNo": student.seat_no,
                "deleted": bool(student.deleted or entry.op == "delete"),
                "updatedAt": student.updated_at,
            }
            if student.remote_id:
                item["remoteId"] = student.remote_id
            items.append(item)
            sent.append(entry)
        if items:
            changes["students"] = items

    def _build_homeworks(self, changes, entries, sent) -> None:
        if not entries:
            return
        items = []
        for entry in entries:
            homework = self.repo.get_homework(entry.local_id)
            if homework is None:
                sent.append(entry)
                continue
            school_class = self.repo.get_class(homework.class_id)
            if school_class is None or not school_class.remote_id:
                continue
            item = {
                "clientId": self._client_id(entry.local_id),
                "classRemoteId": school_class.remote_id,
                "title": homework.title,
                "dueAt": homework.due_at,
                "deleted": bool(homework.deleted or entry.op == "delete"),
                "updatedAt": homework.updated_at,
            }
            if homework.remote_id:
                item["remoteId"] = homework.remote_id
            if homework.subject:
                item["subject"] = homework.subject
            items.append(item)
            sent.append(entry)
        if items:
            changes["homeworks"] = items

    def _build_submissions(self, changes, entries, sent) -> None:
        if not entries:
            return
        items = []
        for entry in entries:
            homework_id, _, student_id = (entry.payload or "").partition(":")
            try:
                homework = self.repo.get_homework(int(homework_id))
                student = self.repo.student_by_id(int(student_id))
            except ValueError:
                sent.append(entry)
                continue
            if homework is None or student is None:
                sent.append(entry)
                continue
            school_class = self.repo.get_class(homework.class_id)
            if not homework.remote_id or not student.remote_id or not school_class \
                    or not school_class.remote_id:
                continue
            row = self.repo.db.query_one(
                "SELECT * FROM submissions WHERE homework_id = ? AND student_id = ?",
                (homework.id, student.id))
            if row is None:
                sent.append(entry)
                continue
            items.append({
                "clientId": self._client_id(student.id),
                "homeworkRemoteId": homework.remote_id,
                "studentRemoteId": student.remote_id,
                "classRemoteId": school_class.remote_id,
                "scannedAt": row["scanned_at"],
                "qrPayload": row["qr_payload"] or "",
                "deviceName": row["device_name"] or "",
            })
            sent.append(entry)
        if items:
            changes["submissions"] = items

    def _apply_remote_ids(self, ids: dict) -> None:
        for key, table in (("classes", "classes"), ("students", "students"),
                           ("homeworks", "homeworks")):
            for client_id, remote_id in (ids.get(key) or {}).items():
                local_id = self._local_id(client_id)
                if local_id > 0 and remote_id:
                    self.repo.set_remote_id(table, local_id, str(remote_id))

    def sync_presets(self) -> None:
        """预设先拉后推；失败不能影响业务数据同步。"""
        try:
            remote = self.api.presets_get()
            account = self.account()
            self.presets.add_many(account, PresetStore.KIND_SUBJECT,
                                  remote.get("subjects") or [])
            self.presets.add_many(account, PresetStore.KIND_HOMEWORK,
                                  remote.get("homeworkNames") or [])
            self.api.presets_post(self.presets.subjects(account),
                                  self.presets.homework_names(account))
        except ApiError:
            return
