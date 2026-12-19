from __future__ import annotations

import json
import threading
from dataclasses import asdict, dataclass
from pathlib import Path
from typing import Optional

from app.core.api import ApiError, WenshuApi
from app.core.models import CloudFile, StorageStats, now_ms
from app.core.repo import Repository


@dataclass
class UploadTask:
    """待上传的导出文件；离线时落盘，恢复网络后重试。"""

    path: str
    display_name: str
    category: str = "excel"
    class_name: str = ""
    title: str = ""
    class_remote_id: str = ""
    homework_remote_id: str = ""
    source: str = "windows"
    created_at: int = 0


class UploadQueue:
    def __init__(self, path: Path):
        self.path = Path(path)
        self._lock = threading.RLock()

    def _read(self) -> list[UploadTask]:
        if not self.path.is_file():
            return []
        tasks: list[UploadTask] = []
        try:
            for line in self.path.read_text(encoding="utf-8").splitlines():
                line = line.strip()
                if not line:
                    continue
                try:
                    data = json.loads(line)
                except ValueError:
                    continue
                try:
                    tasks.append(UploadTask(**data))
                except TypeError:
                    continue
        except OSError:
            return []
        return tasks

    def _write(self, tasks: list[UploadTask]) -> None:
        self.path.parent.mkdir(parents=True, exist_ok=True)
        text = "\n".join(json.dumps(asdict(task), ensure_ascii=False) for task in tasks)
        self.path.write_text(text + ("\n" if text else ""), encoding="utf-8")

    def all(self) -> list[UploadTask]:
        with self._lock:
            return self._read()

    def size(self) -> int:
        return len(self.all())

    def enqueue(self, task: UploadTask) -> int:
        with self._lock:
            tasks = self._read()
            for existing in tasks:
                if existing.path == task.path and existing.display_name == task.display_name:
                    return len(tasks)
            task.created_at = task.created_at or now_ms()
            tasks.append(task)
            self._write(tasks)
            return len(tasks)

    def remove(self, path: str, display_name: str) -> None:
        with self._lock:
            tasks = [task for task in self._read()
                     if not (task.path == path and task.display_name == display_name)]
            self._write(tasks)

    def clear(self) -> None:
        with self._lock:
            self._write([])


class CloudStorage:
    """云存储空间的客户端：上传、列表、下载、删除，并维护本地索引用于离线展示。"""

    def __init__(self, repo: Repository, api: WenshuApi, queue: UploadQueue):
        self.repo = repo
        self.api = api
        self.queue = queue

    def refresh(self, category: str = "", query: str = "", limit: int = 200
                ) -> tuple[list[CloudFile], StorageStats]:
        response = self.api.list_files(limit=limit, category=category, query=query)
        files = [self._from_json(item) for item in (response.get("files") or [])]
        if not category and not query:
            self._write_cache(files)
        stats_json = response.get("storage") or {}
        stats = StorageStats(used_bytes=int(stats_json.get("usedBytes") or 0),
                             quota_bytes=int(stats_json.get("quotaBytes") or 0),
                             file_count=int(stats_json.get("fileCount") or len(files)))
        return files, stats

    def cached(self) -> list[CloudFile]:
        rows = self.repo.db.query("SELECT * FROM cloud_files ORDER BY created_at DESC")
        return [CloudFile(remote_id=row["remote_id"], display_name=row["display_name"],
                          size_bytes=row["size_bytes"], mime=row["mime"] or "",
                          category=row["category"] or "other", sha256=row["sha256"] or "",
                          created_at=row["created_at"], device_name=row["device_name"] or "",
                          source=row["source"] or "", class_name=row["class_name"] or "",
                          title=row["title"] or "",
                          download_count=row["download_count"] or 0,
                          share_token=row["share_token"] or "") for row in rows]

    def upload_path(self, path: Path, class_name: str = "", title: str = "",
                    category: str = "") -> CloudFile:
        path = Path(path)
        if not path.is_file():
            raise ApiError("文件不存在，可能已被移动或删除")
        response = self.api.upload_bytes(path, display_name=path.name, category=category,
                                         class_name=class_name, title=title)
        return self._remember(response, path)

    def upload_bytes(self, data: bytes, display_name: str, category: str = "",
                     class_name: str = "", title: str = "",
                     class_remote_id: str = "", homework_remote_id: str = "") -> CloudFile:
        response = self.api.upload_export(data, display_name, category=category,
                                          class_remote_id=class_remote_id,
                                          homework_remote_id=homework_remote_id,
                                          title=title)
        return self._remember(response, None)

    def queue_upload(self, file_path: Path, display_name: str, category: str = "excel",
                     class_name: str = "", title: str = "", source: str = "windows") -> int:
        return self.queue.enqueue(UploadTask(path=str(file_path), display_name=display_name,
                                             category=category, class_name=class_name,
                                             title=title, source=source))

    def flush_queue(self) -> tuple[int, int]:
        """重试待上传队列，返回 (成功数, 剩余数)。"""
        succeeded = 0
        for task in self.queue.all():
            path = Path(task.path)
            if not path.is_file():
                self.queue.remove(task.path, task.display_name)
                continue
            try:
                self.upload_path(path, class_name=task.class_name, title=task.title,
                                 category=task.category)
            except ApiError:
                continue
            self.queue.remove(task.path, task.display_name)
            succeeded += 1
        return succeeded, self.queue.size()

    def download(self, remote_id: str, target: Path) -> Path:
        data = self.api.download_file(remote_id)
        target = Path(target)
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(data)
        return target

    def delete(self, remote_id: str) -> None:
        self.api.delete_file(remote_id)
        self.repo.db.execute("DELETE FROM cloud_files WHERE remote_id = ?", (remote_id,))

    def _remember(self, response: dict, local_path: Optional[Path]) -> CloudFile:
        item = response.get("file") if isinstance(response.get("file"), dict) else response
        file = self._from_json(item or {})
        self._write_cache([file], replace_single=True)
        if local_path:
            self.repo.db.execute(
                "UPDATE cloud_files SET local_path = ? WHERE remote_id = ?",
                (str(local_path), file.remote_id))
        return file

    def _write_cache(self, files: list[CloudFile], replace_single: bool = False) -> None:
        if not files:
            return
        with self.repo.db.transaction() as conn:
            if not replace_single:
                conn.execute("DELETE FROM cloud_files")
            for file in files:
                if not file.remote_id:
                    continue
                conn.execute(
                    "INSERT INTO cloud_files(remote_id, display_name, size_bytes, mime, category, "
                    "sha256, created_at, device_name, source, class_name, title, download_count, "
                    "share_token) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?) "
                    "ON CONFLICT(remote_id) DO UPDATE SET display_name = excluded.display_name, "
                    "size_bytes = excluded.size_bytes, mime = excluded.mime, "
                    "category = excluded.category, download_count = excluded.download_count",
                    (file.remote_id, file.display_name, file.size_bytes, file.mime,
                     file.category, file.sha256, file.created_at, file.device_name,
                     file.source, file.class_name, file.title, file.download_count,
                     file.share_token))

    @staticmethod
    def _from_json(item: dict) -> CloudFile:
        return CloudFile(
            remote_id=str(item.get("remoteId") or item.get("id") or ""),
            display_name=str(item.get("displayName") or ""),
            size_bytes=int(item.get("sizeBytes") or 0),
            mime=str(item.get("mime") or ""),
            category=str(item.get("category") or "other"),
            sha256=str(item.get("contentSha256") or item.get("sha256") or ""),
            created_at=int(item.get("createdAt") or 0),
            device_name=str(item.get("deviceName") or ""),
            source=str(item.get("source") or ""),
            class_name=str(item.get("className") or ""),
            title=str(item.get("title") or ""),
            download_count=int(item.get("downloadCount") or 0),
            share_token=str(item.get("shareToken") or ""),
        )
