from __future__ import annotations

import time
from dataclasses import dataclass, field
from typing import Optional


def now_ms() -> int:
    return int(time.time() * 1000)


@dataclass
class SchoolClass:
    id: int = 0
    name: str = ""
    grade: Optional[str] = None
    remote_id: Optional[str] = None
    created_at: int = 0
    updated_at: int = 0
    deleted: bool = False
    synced_at: int = 0

    @classmethod
    def create(cls, name: str, grade: Optional[str], now: int | None = None) -> "SchoolClass":
        stamp = now or now_ms()
        return cls(name=name, grade=grade, created_at=stamp, updated_at=stamp)


@dataclass
class Student:
    id: int = 0
    class_id: int = 0
    student_no: str = ""
    name: str = ""
    seat_no: int = 0
    remote_id: Optional[str] = None
    created_at: int = 0
    updated_at: int = 0
    deleted: bool = False
    synced_at: int = 0

    @classmethod
    def create(cls, class_id: int, student_no: str, name: str, seat_no: int,
               now: int | None = None) -> "Student":
        stamp = now or now_ms()
        return cls(class_id=class_id, student_no=student_no, name=name, seat_no=seat_no,
                   created_at=stamp, updated_at=stamp)


@dataclass
class Homework:
    id: int = 0
    class_id: int = 0
    title: str = ""
    subject: Optional[str] = None
    note: Optional[str] = None
    pages: int = 1
    due_at: int = 0
    remote_id: Optional[str] = None
    created_at: int = 0
    updated_at: int = 0
    deleted: bool = False
    synced_at: int = 0

    @classmethod
    def create(cls, class_id: int, title: str, subject: Optional[str], pages: int,
               due_at: int, now: int | None = None) -> "Homework":
        stamp = now or now_ms()
        return cls(class_id=class_id, title=title, subject=subject, pages=max(1, pages),
                   due_at=due_at, created_at=stamp, updated_at=stamp)


@dataclass
class Submission:
    homework_id: int = 0
    student_id: int = 0
    scanned_at: int = 0
    status: int = 0
    qr_payload: str = ""
    device_name: str = ""
    synced: bool = False

    # 状态只在本机使用，同步协议里没有这个字段：按时交与补交都不上行。
    STATUS_ON_TIME = 0
    STATUS_LATE = 1


@dataclass
class OutboxEntry:
    id: int = 0
    entity_type: str = ""
    local_id: int = 0
    op: str = "upsert"
    payload: Optional[str] = None
    created_at: int = 0
    retry_count: int = 0
    last_error: Optional[str] = None

    TYPE_CLASS = "class"
    TYPE_STUDENT = "student"
    TYPE_HOMEWORK = "homework"
    TYPE_SUBMISSION = "submission"


@dataclass
class ClassSummary:
    id: int = 0
    name: str = ""
    grade: Optional[str] = None
    updated_at: int = 0
    student_count: int = 0
    homework_count: int = 0


@dataclass
class HomeworkSummary:
    id: int = 0
    class_id: int = 0
    title: str = ""
    subject: Optional[str] = None
    note: Optional[str] = None
    due_at: int = 0
    created_at: int = 0
    submitted_count: int = 0
    total_students: int = 0
    pages: int = 1


@dataclass
class HomeworkItem:
    """作业项（如「数学大本」）与它名下的若干布置日。

    作业项不单独建表：同一班级里 ``title`` 相同的一批 homeworks 行就是同一项，
    每行是该项的一天（统计表里的一列）。这样同步协议不需要新增实体。
    """

    title: str = ""
    subject: Optional[str] = None
    days: list[HomeworkSummary] = field(default_factory=list)
    total_students: int = 0
    latest_submitted: int = 0
    latest_created_at: int = 0
    latest_note: Optional[str] = None

    def day_count(self) -> int:
        return len(self.days)

    def best_submitted(self) -> int:
        """所有列里最好的完成度。"""
        return max((day.submitted_count for day in self.days), default=0)


@dataclass
class HomeworkStats:
    """一个作业项的统计表：学生为行，布置日为列。

    界面与导出共用这份结构，避免两边各自拼矩阵时行列错位。
    """

    class_name: str = ""
    item_title: str = ""
    days: list[HomeworkSummary] = field(default_factory=list)
    students: list[Student] = field(default_factory=list)
    grid: list[list[int]] = field(default_factory=list)

    # 未交；与 Android 端 HomeworkStats.MISSING 一致。
    MISSING = -1

    def init_grid(self) -> None:
        self.grid = [[self.MISSING] * len(self.days) for _ in self.students]

    def status_at(self, row: int, column: int) -> int:
        if row < 0 or row >= len(self.grid):
            return self.MISSING
        line = self.grid[row]
        if column < 0 or column >= len(line):
            return self.MISSING
        return line[column]

    def set_status(self, row: int, column: int, status: int) -> None:
        if row < 0 or row >= len(self.grid):
            return
        line = self.grid[row]
        if column < 0 or column >= len(line):
            return
        line[column] = status

    def submitted_in(self, column: int) -> int:
        """某一列已交人数（含补交）。"""
        return sum(1 for line in self.grid
                   if 0 <= column < len(line) and line[column] != self.MISSING)

    def is_empty(self) -> bool:
        return not self.students or not self.days


@dataclass
class SubjectCell:
    class_id: int = 0
    class_name: str = ""
    student_no: str = ""
    student_name: str = ""
    homework_id: int = 0
    homework_title: str = ""
    homework_created_at: int = 0
    submitted: bool = False


@dataclass
class ImportRow:
    student_no: str = ""
    name: str = ""


@dataclass
class ImportResult:
    inserted: int = 0
    skipped: int = 0
    duplicates: list[str] = field(default_factory=list)


@dataclass
class CloudFile:
    remote_id: str = ""
    display_name: str = ""
    size_bytes: int = 0
    mime: str = ""
    category: str = "other"
    sha256: str = ""
    created_at: int = 0
    device_name: str = ""
    source: str = ""
    class_name: str = ""
    title: str = ""
    download_count: int = 0
    share_token: str = ""

    @property
    def size_text(self) -> str:
        size = float(self.size_bytes or 0)
        if size >= 1024 * 1024 * 1024:
            return f"{size / 1024 / 1024 / 1024:.2f} GB"
        if size >= 1024 * 1024:
            return f"{size / 1024 / 1024:.1f} MB"
        if size >= 1024:
            return f"{size / 1024:.0f} KB"
        return f"{int(size)} B"


@dataclass
class StorageStats:
    used_bytes: int = 0
    quota_bytes: int = 0
    file_count: int = 0

    @property
    def used_text(self) -> str:
        return CloudFile(size_bytes=self.used_bytes).size_text

    @property
    def quota_text(self) -> str:
        return CloudFile(size_bytes=self.quota_bytes).size_text

    @property
    def percent(self) -> float:
        if self.quota_bytes <= 0:
            return 0.0
        return min(100.0, self.used_bytes * 100.0 / self.quota_bytes)
