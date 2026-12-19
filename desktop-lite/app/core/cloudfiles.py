from __future__ import annotations

from pathlib import Path
from typing import Optional

from app.core.api import ApiError, WenshuApi
from app.core.models import CloudFile, StorageStats
from app.core.repo import Repository


class CloudStorage:
    """云存储空间的客户端：上传、列表、下载、删除，并维护本地索引用于离线展示。"""

    def __init__(self, repo: Repository, api: WenshuApi):
        self.repo = repo
        self.api = api

    def refresh(self, category: str = "", query: str = "", limit: int = 200
                ) -> tuple[list[CloudFile], StorageStats]:
        response = self.api.list_files(limit=limit, category=category, query=query)
        files = [self._from_json(item) for item in (response.get("files") or [])]
        # 只有完整列表才覆盖本地索引，否则搜索一次就把别的文件从离线列表里抹掉了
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
