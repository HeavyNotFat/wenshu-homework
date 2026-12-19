from __future__ import annotations

import io
import re
from datetime import datetime
from pathlib import Path
from typing import Sequence

from openpyxl import Workbook
from openpyxl.styles import Alignment, Border, Font, PatternFill, Side
from openpyxl.utils import get_column_letter
from openpyxl.worksheet.worksheet import Worksheet

from app.core.daykey import label as day_label
from app.core.models import HomeworkStats, Submission

MARK_ON_TIME = "✓"
MARK_LATE = "补"
MARK_MISSING = "✗"

SHEET_NAME_FALLBACK = "作业统计"
ILLEGAL_FILE_CHARS = re.compile(r'[\\/:*?"<>|]')

_TITLE_FONT = Font(name="等线", size=14, bold=True, color="FF1F3864")
_HEADER_FONT = Font(name="等线", size=12, bold=True, color="FF1F3864")
_BODY_FONT = Font(name="等线", size=11)
_STATUS_FONTS = {
    Submission.STATUS_ON_TIME: Font(name="等线", size=12, bold=True, color="FF1B7F3B"),
    Submission.STATUS_LATE: Font(name="等线", size=12, bold=True, color="FFB26A00"),
}
_MISSING_FONT = Font(name="等线", size=12, bold=True, color="FFC62828")
_TITLE_FILL = PatternFill("solid", fgColor="FFFFF6E0")
_HEADER_FILL = PatternFill("solid", fgColor="FFEAF2FF")
_TITLE_BORDER = Border(bottom=Side(style="thin", color="FFBFD4F5"))
_HEADER_BORDER = Border(bottom=Side(style="thin", color="FFBFD4F5"))
_CENTER = Alignment(horizontal="center", vertical="center")
_HEADER_ALIGN = Alignment(horizontal="center", vertical="center", wrap_text=True)


def mark_of(status: int) -> str:
    if status == Submission.STATUS_LATE:
        return MARK_LATE
    if status == Submission.STATUS_ON_TIME:
        return MARK_ON_TIME
    return MARK_MISSING


def default_file_name(class_name: str, exported_at: int = 0) -> str:
    """``作业统计-<班级>-<yy-MM-dd>``，文件名里不能出现的字符换成下划线。"""
    name = (class_name or "").strip() or "班级"
    stamp = exported_at or int(datetime.now().timestamp() * 1000)
    return ILLEGAL_FILE_CHARS.sub("_", f"作业统计-{name}-{day_label(stamp)}")


def _sheet_name(class_name: str) -> str:
    cleaned = re.sub(r"[\\/:*?\[\]]", "_", (class_name or "").strip())
    return (cleaned or SHEET_NAME_FALLBACK)[:31]


def _title_text(stats: HomeworkStats) -> str:
    """抬头带上首末布置日，同一天布置两次时也能区分。"""
    title = (stats.item_title or "").strip() or "作业"
    first = day_label(stats.days[0].created_at) if stats.days else ""
    last = day_label(stats.days[-1].created_at) if stats.days else ""
    if not first:
        return title
    span = first if len(stats.days) == 1 or first == last else f"{first} ~ {last}"
    return f"{title}（{span}）"


def _write_item(worksheet: Worksheet, stats: HomeworkStats, row: int, max_days: int) -> int:
    span = 3 + max_days
    title_cell = worksheet.cell(row=row, column=1, value=_title_text(stats))
    title_cell.font = _TITLE_FONT
    title_cell.fill = _TITLE_FILL
    title_cell.border = _TITLE_BORDER
    title_cell.alignment = Alignment(horizontal="left", vertical="center")
    if span > 1:
        worksheet.merge_cells(start_row=row, start_column=1, end_row=row, end_column=span)
        # 合并区除左上角外的边框要逐个补，否则 Excel 里只有第一段有下边框
        for column in range(2, span + 1):
            worksheet.cell(row=row, column=column).border = _TITLE_BORDER
    worksheet.row_dimensions[row].height = 28
    row += 1

    headers = ["序号", "学号", "姓名"]
    headers += [day_label(day.created_at) for day in stats.days]
    for column, text in enumerate(headers, start=1):
        cell = worksheet.cell(row=row, column=column, value=text)
        cell.font = _HEADER_FONT
        cell.fill = _HEADER_FILL
        cell.border = _HEADER_BORDER
        cell.alignment = _HEADER_ALIGN
    worksheet.row_dimensions[row].height = 22
    row += 1

    for index, student in enumerate(stats.students):
        line = row + index
        values = [index + 1, student.student_no, student.name]
        for column, value in enumerate(values, start=1):
            cell = worksheet.cell(row=line, column=column, value=value)
            cell.font = _BODY_FONT
        for day in range(len(stats.days)):
            status = stats.status_at(index, day)
            cell = worksheet.cell(row=line, column=4 + day, value=mark_of(status))
            cell.font = _STATUS_FONTS.get(status, _MISSING_FONT)
            cell.alignment = _CENTER
    return row + len(stats.students)


def build_homework_stats(items: Sequence[HomeworkStats],
                         class_name: str = "") -> bytes:
    """生成单表工作簿：每个作业项一段，抬头横向合并，项与项之间留一个空行。

    :param items: 每个作业项一份统计矩阵
    :param class_name: 班级名，用作工作表名
    :returns: xlsx 字节
    :raises ValueError: ``items`` 为空时没有可写的内容
    """
    items = list(items)
    if not items:
        raise ValueError("没有可导出的作业项")
    if not any(item.days for item in items):
        raise ValueError("没有可导出的布置")
    max_days = max(len(item.days) for item in items)
    workbook = Workbook()
    worksheet = workbook.active
    worksheet.title = _sheet_name(class_name)
    widths = [8, 16, 18] + [11] * max_days
    for column, width in enumerate(widths, start=1):
        worksheet.column_dimensions[get_column_letter(column)].width = width

    row = 1
    for index, item in enumerate(items):
        if index:
            row += 1
        if not item.days:
            continue
        row = _write_item(worksheet, item, row, max_days)

    buffer = io.BytesIO()
    workbook.save(buffer)
    return buffer.getvalue()


def write_homework_stats(path: Path, items: Sequence[HomeworkStats],
                         class_name: str = "") -> Path:
    """把统计工作簿写到磁盘。

    :param path: 目标文件路径，父目录不存在时会创建
    :param items: 作业项统计列表
    :param class_name: 班级名
    :returns: 实际写入的路径
    :raises OSError: 磁盘不可写
    """
    target = Path(path)
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(build_homework_stats(items, class_name))
    return target


def unique_path(directory: Path, file_name: str) -> Path:
    """同名文件已存在时追加 ``(2)``、``(3)``，不覆盖老师上一次的导出。"""
    candidate = Path(directory) / file_name
    if not candidate.exists():
        return candidate
    stem = Path(file_name).stem
    suffix = Path(file_name).suffix
    index = 2
    while True:
        candidate = Path(directory) / f"{stem} ({index}){suffix}"
        if not candidate.exists():
            return candidate
        index += 1
