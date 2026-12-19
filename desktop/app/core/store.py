from __future__ import annotations

import sqlite3
import threading
from contextlib import contextmanager
from pathlib import Path
from typing import Iterator, Sequence

SCHEMA = [
    """CREATE TABLE IF NOT EXISTS classes (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        name TEXT NOT NULL,
        grade TEXT,
        remote_id TEXT UNIQUE,
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        deleted INTEGER NOT NULL DEFAULT 0,
        synced_at INTEGER NOT NULL DEFAULT 0
    )""",
    """CREATE TABLE IF NOT EXISTS students (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        class_id INTEGER NOT NULL,
        student_no TEXT NOT NULL,
        name TEXT NOT NULL,
        seat_no INTEGER NOT NULL DEFAULT 0,
        remote_id TEXT UNIQUE,
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        deleted INTEGER NOT NULL DEFAULT 0,
        synced_at INTEGER NOT NULL DEFAULT 0,
        UNIQUE (class_id, student_no)
    )""",
    """CREATE TABLE IF NOT EXISTS homeworks (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        class_id INTEGER NOT NULL,
        title TEXT NOT NULL,
        subject TEXT,
        note TEXT,
        pages INTEGER NOT NULL DEFAULT 1,
        due_at INTEGER NOT NULL DEFAULT 0,
        remote_id TEXT UNIQUE,
        created_at INTEGER NOT NULL,
        updated_at INTEGER NOT NULL,
        deleted INTEGER NOT NULL DEFAULT 0,
        synced_at INTEGER NOT NULL DEFAULT 0
    )""",
    """CREATE TABLE IF NOT EXISTS submissions (
        homework_id INTEGER NOT NULL,
        student_id INTEGER NOT NULL,
        scanned_at INTEGER NOT NULL,
        status INTEGER NOT NULL DEFAULT 0,
        qr_payload TEXT,
        device_name TEXT,
        synced INTEGER NOT NULL DEFAULT 0,
        PRIMARY KEY (homework_id, student_id)
    )""",
    """CREATE TABLE IF NOT EXISTS sync_outbox (
        id INTEGER PRIMARY KEY AUTOINCREMENT,
        entity_type TEXT NOT NULL,
        local_id INTEGER NOT NULL,
        op TEXT NOT NULL,
        payload TEXT,
        created_at INTEGER NOT NULL,
        retry_count INTEGER NOT NULL DEFAULT 0,
        last_error TEXT,
        UNIQUE (entity_type, local_id)
    )""",
    """CREATE TABLE IF NOT EXISTS cloud_files (
        remote_id TEXT PRIMARY KEY,
        display_name TEXT NOT NULL,
        size_bytes INTEGER NOT NULL DEFAULT 0,
        mime TEXT,
        category TEXT,
        sha256 TEXT,
        created_at INTEGER NOT NULL DEFAULT 0,
        device_name TEXT,
        source TEXT,
        class_name TEXT,
        title TEXT,
        download_count INTEGER NOT NULL DEFAULT 0,
        share_token TEXT,
        local_path TEXT
    )""",
    "CREATE INDEX IF NOT EXISTS idx_students_class ON students(class_id)",
    "CREATE INDEX IF NOT EXISTS idx_homeworks_class ON homeworks(class_id)",
    "CREATE INDEX IF NOT EXISTS idx_outbox_created ON sync_outbox(created_at)",
    "CREATE INDEX IF NOT EXISTS idx_cloud_created ON cloud_files(created_at)",
]

# 1.9 新增的本地列：老库靠这段幂等迁移补齐，新库由 SCHEMA 直接建好。
COLUMNS = {
    "homeworks": {"note": "TEXT"},
    "submissions": {"status": "INTEGER NOT NULL DEFAULT 0"},
}


def migrate(conn: sqlite3.Connection) -> None:
    """给老库补列；已有列时什么也不做。

    :param conn: 已进入事务的连接
    """
    for table, columns in COLUMNS.items():
        existing = {row["name"] for row in conn.execute(f"PRAGMA table_info({table})")}
        for name, ddl in columns.items():
            if name not in existing:
                conn.execute(f"ALTER TABLE {table} ADD COLUMN {name} {ddl}")


class Database:
    """单文件 SQLite 存储；由锁串行化写入，界面线程与后台同步共用一条连接。"""

    def __init__(self, path: Path):
        self.path = Path(path)
        self.path.parent.mkdir(parents=True, exist_ok=True)
        self._lock = threading.RLock()
        self._conn = sqlite3.connect(str(self.path), check_same_thread=False,
                                     isolation_level=None)
        self._conn.row_factory = sqlite3.Row
        with self._lock:
            self._conn.execute("PRAGMA journal_mode=WAL")
            self._conn.execute("PRAGMA foreign_keys=ON")
            self._conn.execute("PRAGMA synchronous=NORMAL")
            with self.transaction() as conn:
                for statement in SCHEMA:
                    conn.execute(statement)
                migrate(conn)

    @property
    def lock(self) -> threading.RLock:
        return self._lock

    def execute(self, sql: str, params: Sequence = ()) -> sqlite3.Cursor:
        with self._lock:
            return self._conn.execute(sql, params)

    def executemany(self, sql: str, rows: Sequence[Sequence]) -> sqlite3.Cursor:
        with self._lock:
            return self._conn.executemany(sql, rows)

    def query(self, sql: str, params: Sequence = ()) -> list[sqlite3.Row]:
        with self._lock:
            return self._conn.execute(sql, params).fetchall()

    def query_one(self, sql: str, params: Sequence = ()) -> sqlite3.Row | None:
        with self._lock:
            return self._conn.execute(sql, params).fetchone()

    @contextmanager
    def transaction(self) -> Iterator[sqlite3.Connection]:
        with self._lock:
            self._conn.execute("BEGIN")
            try:
                yield self._conn
            except Exception:
                self._conn.execute("ROLLBACK")
                raise
            else:
                self._conn.execute("COMMIT")

    def close(self) -> None:
        with self._lock:
            self._conn.close()
