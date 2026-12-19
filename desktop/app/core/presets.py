from __future__ import annotations

import json
import threading
from pathlib import Path
from typing import Iterable

from app.const import DEFAULT_SUBJECTS

SUBJECTS_SQL = """CREATE TABLE IF NOT EXISTS presets (
    account TEXT NOT NULL,
    kind TEXT NOT NULL,
    name TEXT NOT NULL,
    updated_at INTEGER NOT NULL,
    PRIMARY KEY (account, kind, name)
)"""


class PresetStore:
    """学科与作业名称预设，按登录手机号隔离，便于和云端合并。"""

    KIND_SUBJECT = "subject"
    KIND_HOMEWORK = "homework"

    def __init__(self, path: Path):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        import sqlite3

        self._conn = sqlite3.connect(str(self.path), check_same_thread=False)
        self._conn.row_factory = sqlite3.Row
        with self._lock:
            self._conn.execute(SUBJECTS_SQL)
            self._conn.commit()

    def account_key(self, phone: str, device_id: str) -> str:
        return (phone or "").strip() or f"device:{device_id}"

    def ensure_seeded(self, account: str) -> None:
        import time

        with self._lock:
            if self.count(account, self.KIND_SUBJECT) > 0:
                return
            # 保留原先由新到旧的显示顺序；整组默认值只提交一次。
            end = time.time_ns() // 1_000_000
            entries = [(account, self.KIND_SUBJECT, name, end - i)
                       for i, name in enumerate(reversed(DEFAULT_SUBJECTS))]
            with self._conn:
                self._conn.executemany(
                    "INSERT OR IGNORE INTO presets(account, kind, name, updated_at) "
                    "VALUES(?,?,?,?)", entries)

    def count(self, account: str, kind: str) -> int:
        with self._lock:
            row = self._conn.execute(
                "SELECT COUNT(*) AS c FROM presets WHERE account = ? AND kind = ?",
                (account, kind)).fetchone()
        return int(row["c"]) if row else 0

    def list(self, account: str, kind: str) -> list[str]:
        with self._lock:
            rows = self._conn.execute(
                "SELECT name FROM presets WHERE account = ? AND kind = ? "
                "ORDER BY updated_at DESC", (account, kind)).fetchall()
        return [row["name"] for row in rows]

    def subjects(self, account: str) -> list[str]:
        return self.list(account, self.KIND_SUBJECT)

    def homework_names(self, account: str) -> list[str]:
        return self.list(account, self.KIND_HOMEWORK)

    def add(self, account: str, kind: str, name: str) -> None:
        value = (name or "").strip()
        if not value:
            return
        import time

        with self._lock:
            self._conn.execute(
                "INSERT INTO presets(account, kind, name, updated_at) VALUES(?,?,?,?) "
                "ON CONFLICT(account, kind, name) DO UPDATE SET updated_at = excluded.updated_at",
                (account, kind, value, int(time.time() * 1000)))
            self._conn.commit()

    def add_many(self, account: str, kind: str, names: Iterable[str]) -> None:
        for name in names:
            self.add(account, kind, name)

    def remove(self, account: str, kind: str, name: str) -> None:
        with self._lock:
            self._conn.execute(
                "DELETE FROM presets WHERE account = ? AND kind = ? AND name = ?",
                (account, kind, name))
            self._conn.commit()

    def export_json(self, account: str) -> str:
        return json.dumps({
            "subjects": self.subjects(account),
            "homeworkNames": self.homework_names(account),
        }, ensure_ascii=False, indent=2)

    def close(self) -> None:
        with self._lock:
            self._conn.close()
