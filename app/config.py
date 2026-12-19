from __future__ import annotations

import json
import os
import threading
from pathlib import Path
from typing import TYPE_CHECKING, Any

from app.const import DEFAULT_BASE_URL, DEFAULT_ISSUER, DEFAULT_QR_SECRET

if TYPE_CHECKING:
    from app.core.api import WenshuApi
    from app.core.cloudfiles import CloudStorage
    from app.core.presets import PresetStore
    from app.core.sync import SyncEngine


def default_data_dir() -> Path:
    override = os.environ.get("WENSHU_DATA_DIR")
    if override:
        return Path(override).expanduser()
    base = os.environ.get("LOCALAPPDATA") or os.environ.get("APPDATA")
    if base:
        return Path(base) / "WenShu"
    return Path.home() / ".wenshu"


def default_export_dir() -> Path:
    # 不写死 ~/Downloads：用户的「下载」可能被改到 D 盘或 OneDrive，位置存在注册表里
    from app.core.paths import downloads_dir

    return downloads_dir() / "作业统计"


def default_device_name() -> str:
    import socket

    host = socket.gethostname().strip()
    return f"Windows {host}"[:63] if host else "Windows 设备"


def normalize_base_url(url: str | None) -> str:
    value = (url or "").strip()
    if not value:
        return DEFAULT_BASE_URL
    if not value.startswith(("http://", "https://")):
        value = "https://" + value
    return value.rstrip("/")


class Settings:
    """本地设置，落盘为 JSON；读写都加锁，避免同步线程与界面同时改。"""

    _KEYS = (
        "base_url",
        "secret",
        "issuer",
        "device_name",
        "device_id",
        "token",
        "phone",
        "display_name",
        "auto_sync",
        "auto_upload",
        "last_sync_at",
        "theme",
        "export_dir",
        "scan_camera_index",
        "scan_sound",
    )

    def __init__(self, path: Path):
        self.path = path
        self._lock = threading.RLock()
        self._data: dict[str, Any] = {}
        self.load()

    def load(self) -> None:
        with self._lock:
            raw: dict[str, Any] = {}
            if self.path.is_file():
                try:
                    raw = json.loads(self.path.read_text(encoding="utf-8"))
                except (OSError, ValueError):
                    raw = {}
            self._data = raw if isinstance(raw, dict) else {}

    def save(self) -> None:
        with self._lock:
            self.path.parent.mkdir(parents=True, exist_ok=True)
            tmp = self.path.with_suffix(".tmp")
            tmp.write_text(json.dumps(self._data, ensure_ascii=False, indent=2),
                           encoding="utf-8")
            os.replace(tmp, self.path)

    def get(self, key: str, default: Any = None) -> Any:
        with self._lock:
            return self._data.get(key, default)

    def set(self, key: str, value: Any) -> None:
        with self._lock:
            self._data[key] = value
        self.save()

    @property
    def base_url(self) -> str:
        return normalize_base_url(self.get("base_url", DEFAULT_BASE_URL))

    @base_url.setter
    def base_url(self, value: str) -> None:
        self.set("base_url", normalize_base_url(value))

    @property
    def secret(self) -> str:
        return (self.get("secret") or "").strip()

    @secret.setter
    def secret(self, value: str) -> None:
        self.set("secret", (value or "").strip())

    def effective_secret(self) -> str:
        """空口令回退到内置默认值，与 Android 端 QrCrypto 行为一致。"""
        return self.secret or DEFAULT_QR_SECRET

    @property
    def issuer(self) -> str:
        value = (self.get("issuer") or "").strip()
        return value or DEFAULT_ISSUER

    @issuer.setter
    def issuer(self, value: str) -> None:
        self.set("issuer", (value or "").strip() or DEFAULT_ISSUER)

    @property
    def device_name(self) -> str:
        value = (self.get("device_name") or "").strip()
        if not value:
            value = default_device_name()
            self.set("device_name", value)
        return value

    @device_name.setter
    def device_name(self, value: str) -> None:
        self.set("device_name", (value or "").strip() or default_device_name())

    @property
    def device_id(self) -> str:
        with self._lock:
            value = (self.get("device_id") or "").strip()
            if not value:
                from uuid import uuid4

                value = str(uuid4())
                self.set("device_id", value)
            return value

    @property
    def token(self) -> str:
        return self.get("token") or ""

    @token.setter
    def token(self, value: str) -> None:
        self.set("token", value or "")

    @property
    def phone(self) -> str:
        return self.get("phone") or ""

    @phone.setter
    def phone(self, value: str) -> None:
        self.set("phone", (value or "").strip())

    @property
    def display_name(self) -> str:
        return self.get("display_name") or ""

    @display_name.setter
    def display_name(self, value: str) -> None:
        self.set("display_name", value or "")

    @property
    def logged_in(self) -> bool:
        return bool(self.token)

    @property
    def auto_sync(self) -> bool:
        return bool(self.get("auto_sync", True))

    @auto_sync.setter
    def auto_sync(self, value: bool) -> None:
        self.set("auto_sync", bool(value))

    @property
    def auto_upload(self) -> bool:
        return bool(self.get("auto_upload", True))

    @auto_upload.setter
    def auto_upload(self, value: bool) -> None:
        self.set("auto_upload", bool(value))

    @property
    def last_sync_at(self) -> int:
        try:
            return int(self.get("last_sync_at", 0))
        except (TypeError, ValueError):
            return 0

    @last_sync_at.setter
    def last_sync_at(self, value: int) -> None:
        self.set("last_sync_at", int(value))

    @property
    def theme(self) -> str:
        return self.get("theme") or "aurora"

    @theme.setter
    def theme(self, value: str) -> None:
        self.set("theme", value)

    @property
    def export_dir(self) -> Path:
        value = (self.get("export_dir") or "").strip()
        return Path(value) if value else default_export_dir()

    @export_dir.setter
    def export_dir(self, value: str | Path) -> None:
        self.set("export_dir", str(value))

    @property
    def scan_camera_index(self) -> int:
        try:
            return int(self.get("scan_camera_index", 0))
        except (TypeError, ValueError):
            return 0

    @scan_camera_index.setter
    def scan_camera_index(self, value: int) -> None:
        self.set("scan_camera_index", int(value))

    @property
    def scan_sound(self) -> bool:
        # 默认关闭：课堂里连续扫码时提示音很吵，需要时在设置里打开
        return bool(self.get("scan_sound", False))

    @scan_sound.setter
    def scan_sound(self, value: bool) -> None:
        self.set("scan_sound", bool(value))


class AppContext:
    """进程级单例：设置、数据目录、数据库与仓库都由它持有。"""

    _instance: "AppContext | None" = None

    def __init__(self, data_dir: Path | None = None):
        self.data_dir = Path(data_dir) if data_dir else default_data_dir()
        self.data_dir.mkdir(parents=True, exist_ok=True)
        self.settings = Settings(self.data_dir / "settings.json")
        self.db_path = self.data_dir / "wenshu.db"
        self.upload_queue_path = self.data_dir / "upload_queue.jsonl"
        from app.core.store import Database
        from app.core.repo import Repository
        self.db = Database(self.db_path)
        self.repo = Repository(self.db, self.settings)
        # 界面和后台任务可能同时首次用到同一个服务。
        self._service_lock = threading.RLock()
        self._presets: PresetStore | None = None
        self._api: WenshuApi | None = None
        self._sync: SyncEngine | None = None
        self._storage: CloudStorage | None = None

    @property
    def presets(self) -> PresetStore:
        with self._service_lock:
            if self._presets is None:
                from app.core.presets import PresetStore

                presets = PresetStore(self.data_dir / "presets.db")
                try:
                    account = presets.account_key(self.settings.phone, self.settings.device_id)
                    presets.ensure_seeded(account)
                except Exception:
                    presets.close()
                    raise
                self._presets = presets
            return self._presets

    @property
    def api(self) -> WenshuApi:
        with self._service_lock:
            if self._api is None:
                from app.core.api import WenshuApi

                self._api = WenshuApi(self.settings)
            return self._api

    @property
    def sync(self) -> SyncEngine:
        with self._service_lock:
            if self._sync is None:
                from app.core.sync import SyncEngine

                self._sync = SyncEngine(self.repo, self.api, self.settings, self.presets)
            return self._sync

    @property
    def storage(self) -> CloudStorage:
        with self._service_lock:
            if self._storage is None:
                from app.core.cloudfiles import CloudStorage, UploadQueue

                self._storage = CloudStorage(self.repo, self.api, UploadQueue(self.upload_queue_path))
            return self._storage

    @classmethod
    def instance(cls) -> "AppContext":
        if cls._instance is None:
            cls._instance = cls()
        return cls._instance

    def close(self) -> None:
        with self._service_lock:
            self.db.close()
            if self._presets is not None:
                self._presets.close()
