from __future__ import annotations

import time
from dataclasses import dataclass
from typing import Iterable, Sequence

from app.core.crypto import QrCrypto
from app.core.models import Student
from app.core.qrlayout import QrMatrix, SheetLayout, build_matrix


@dataclass
class QrEntry:
    student_no: str
    name: str
    matrix: QrMatrix


def build_entries(students: Iterable[Student], crypto: QrCrypto,
                  issued_at: int | None = None) -> list[QrEntry]:
    """按座位顺序生成二维码条目；学号去重，重复的跳过避免打印出两张一样的码。"""
    stamp = issued_at or int(time.time())
    entries: list[QrEntry] = []
    seen: set[str] = set()
    for student in students:
        student_no = (student.student_no or "").strip()
        if not student_no or student_no in seen:
            continue
        seen.add(student_no)
        payload = crypto.encrypt(student_no, stamp)
        entries.append(QrEntry(student_no, student.name or student_no, build_matrix(payload)))
    return entries


def slice_page(entries: Sequence[QrEntry], layout: SheetLayout,
               page_index: int) -> list[QrEntry]:
    capacity = layout.page_capacity
    start = page_index * capacity
    if start >= len(entries):
        return []
    return list(entries[start:start + capacity])


def sheet_file_name(class_name: str) -> str:
    from app.core.export import safe_file_name

    return safe_file_name(f"作业统计-{(class_name or '').strip() or '班级'}-二维码")
