from __future__ import annotations

import csv
import io
import re
from dataclasses import dataclass, field
from datetime import datetime
from typing import Iterable, Sequence

from app.core.daykey import label as day_label
from app.core.models import HomeworkStats, Student, Submission, SubjectCell, now_ms
from app.core.xlsx import (
    HEADER,
    STATUS_BAD,
    STATUS_LATE as LATE_STYLE,
    STATUS_OK,
    Cell,
    Sheet,
    build_workbook,
)

STATUS_DONE = "✓"
STATUS_LATE = "补"
STATUS_MISSING = "✗"
INVALID_NAME = re.compile(r'[\\/:*?"<>|]')


def format_time(epoch_ms: int) -> str:
    if not epoch_ms:
        return ""
    return datetime.fromtimestamp(epoch_ms / 1000).strftime("%m-%d %H:%M")


def format_datetime(epoch_ms: int) -> str:
    if not epoch_ms:
        return ""
    return datetime.fromtimestamp(epoch_ms / 1000).strftime("%Y-%m-%d %H:%M")


def format_month_day(epoch_ms: int) -> str:
    if not epoch_ms:
        return ""
    return datetime.fromtimestamp(epoch_ms / 1000).strftime("%m-%d")


def format_date(epoch_ms: int) -> str:
    if not epoch_ms:
        return "全部"
    return datetime.fromtimestamp(epoch_ms / 1000).strftime("%Y%m%d")


def safe_file_name(name: str) -> str:
    return INVALID_NAME.sub("_", name)


def _student_no_value(student: Student) -> float:
    text = (student.student_no or "").strip()
    try:
        return float(text)
    except ValueError:
        return float("inf")


def build_unsubmitted_text(class_name: str, homework_title: str,
                           unsubmitted: Sequence[Student]) -> str:
    title = (homework_title or "").strip() or "本次作业"
    lines = [f"【{class_name}】{title} 未交名单（共 {len(unsubmitted)} 人）"]
    if not unsubmitted:
        lines.append("全员已交，感谢配合！")
        return "\n".join(lines)
    for index, student in enumerate(unsubmitted, start=1):
        lines.append(f"{index}. {student.name}（{student.student_no}）")
    return "\n".join(lines)


def build_submitted_text(class_name: str, homework_title: str,
                         submitted: Sequence[Student]) -> str:
    title = (homework_title or "").strip() or "本次作业"
    lines = [f"【{class_name}】{title} 已交名单（共 {len(submitted)} 人）"]
    for student in submitted:
        lines.append(f"{student.name}（{student.student_no}）")
    return "\n".join(lines)


def build_csv(students: Sequence[Student]) -> str:
    buffer = io.StringIO()
    writer = csv.writer(buffer, lineterminator="\n")
    writer.writerow(["序号", "学号", "姓名"])
    for index, student in enumerate(students, start=1):
        writer.writerow([index, student.student_no, student.name])
    return "\ufeff" + buffer.getvalue()


def report_file_name(class_name: str, homework_title: str) -> str:
    name = f"作业统计-{(class_name or '').strip() or '班级'}-{(homework_title or '').strip() or '作业'}-收缴统计"
    return safe_file_name(name)


@dataclass
class ReportData:
    class_name: str = ""
    homework_title: str = ""
    subject: str = ""
    submitted: list[Student] = field(default_factory=list)
    unsubmitted: list[Student] = field(default_factory=list)


def build_report_xlsx(data: ReportData) -> bytes:
    submitted_ids = {student.id for student in data.submitted}
    rows: list[tuple[Student, bool]] = [(student, True) for student in data.submitted]
    rows += [(student, student.id in submitted_ids) for student in data.unsubmitted]
    rows.sort(key=lambda item: (_student_no_value(item[0]), item[0].name or ""))

    roster = Sheet("全部名单").set_widths(8, 16, 18, 8)
    roster.add_row([Cell(text, HEADER) for text in ("序号", "学号", "姓名", "状态")])
    for index, (student, done) in enumerate(rows, start=1):
        roster.add_row([
            Cell(str(index)),
            Cell(student.student_no or ""),
            Cell(student.name or ""),
            Cell(STATUS_DONE if done else STATUS_MISSING, STATUS_OK if done else STATUS_BAD),
        ])
    if rows:
        roster.freeze_header = True
        roster.auto_filter = True

    unsubmitted_sheet = _name_sheet("未交名单", data.unsubmitted)
    submitted_sheet = _name_sheet("已交名单", data.submitted)
    return build_workbook([roster, unsubmitted_sheet, submitted_sheet])


def _name_sheet(title: str, students: Sequence[Student]) -> Sheet:
    sheet = Sheet(title).set_widths(8, 16, 18)
    sheet.add_row([Cell(text, HEADER) for text in ("序号", "学号", "姓名")])
    ordered = sorted(students, key=lambda item: (_student_no_value(item), item.name or ""))
    for index, student in enumerate(ordered, start=1):
        sheet.add_row([Cell(str(index)), Cell(student.student_no or ""), Cell(student.name or "")])
    if students:
        sheet.freeze_header = True
        sheet.auto_filter = True
    return sheet


@dataclass
class _SubjectColumn:
    homework_id: int
    title: str
    created_at: int


@dataclass
class _SubjectRow:
    class_name: str
    student_no: str
    student_name: str
    submitted: dict[int, bool] = field(default_factory=dict)


def build_subject_xlsx(subject: str, cells: Iterable[SubjectCell]) -> bytes:
    cells = list(cells)
    columns = _subject_columns(cells)
    rows = _subject_rows(cells)
    show_class = len({row.class_name for row in rows}) > 1

    sheet = Sheet((subject or "").strip() or "科目统计")
    widths = [8]
    if show_class:
        widths.append(14)
    widths += [16, 18] + [12] * len(columns)
    sheet.set_widths(*widths)

    header = ["序号"]
    if show_class:
        header.append("班级")
    header += ["学号", "姓名"]
    for column in columns:
        date = format_month_day(column.created_at)
        title = (column.title or "").strip() or "作业"
        header.append(f"{title}({date})" if date else title)
    sheet.add_row([Cell(text, HEADER) for text in header])

    for index, row in enumerate(rows, start=1):
        line = [Cell(str(index))]
        if show_class:
            line.append(Cell(row.class_name or ""))
        line += [Cell(row.student_no or ""), Cell(row.student_name or "")]
        for column in columns:
            done = bool(row.submitted.get(column.homework_id))
            line.append(Cell(STATUS_DONE if done else STATUS_MISSING,
                             STATUS_OK if done else STATUS_BAD))
        sheet.add_row(line)
    if rows:
        sheet.freeze_header = True
        sheet.auto_filter = True
    return build_workbook([sheet])


def _subject_columns(cells: Sequence[SubjectCell]) -> list[_SubjectColumn]:
    seen: dict[int, _SubjectColumn] = {}
    for cell in cells:
        if cell.homework_id not in seen:
            seen[cell.homework_id] = _SubjectColumn(cell.homework_id, cell.homework_title,
                                                    cell.homework_created_at)
    return sorted(seen.values(), key=lambda column: (column.created_at, column.homework_id))


def _subject_rows(cells: Sequence[SubjectCell]) -> list[_SubjectRow]:
    rows: dict[tuple[int, str], _SubjectRow] = {}
    for cell in cells:
        key = (cell.class_id, cell.student_no or "")
        row = rows.get(key)
        if row is None:
            row = _SubjectRow(cell.class_name, cell.student_no, cell.student_name)
            rows[key] = row
        row.submitted[cell.homework_id] = cell.submitted
    return list(rows.values())


def subject_file_name(class_name: str, subject: str, start: int, end: int) -> str:
    prefix = f"{(class_name or '').strip()}-" if (class_name or "").strip() else ""
    name = (f"作业统计-{prefix}{(subject or '').strip() or '全部学科'}-科目统计-"
            f"{format_date(start)}_{format_date(end)}")
    return safe_file_name(name)


def homework_stats_file_name(class_name: str, exported_at: int = 0) -> str:
    """作业统计文件名：``作业统计-<班级>-<yy-MM-dd>``。

    :param class_name: 班级名
    :param exported_at: 导出时刻，0 表示取当前时间
    :returns: 已替换非法字符的文件名，不含扩展名
    """
    stamp = exported_at or now_ms()
    name = f"作业统计-{(class_name or '').strip() or '班级'}-{day_label(stamp)}"
    return safe_file_name(name)


def build_homework_stats(items: Sequence[HomeworkStats], class_name: str = "") -> bytes:
    """作业统计导出：单表、按作业项分段竖排。

    每段是「独占抬头 + 序号/学号/姓名 + 每个布置日一列」，段间空一行。

    :param items: 每个作业项一份矩阵，顺序即表中自上而下的顺序
    :param class_name: 班级名，用作工作表名；为空时取第一份矩阵里的名字
    :returns: xlsx 字节
    """
    items = list(items)
    name = (class_name or "").strip() or (items[0].class_name if items else "")
    sheet = Sheet(name or "作业统计")
    # 抬头合并到整张表的宽度：各项列数不同时也要对齐，所以按最多的那一项算
    max_days = max((len(item.days) for item in items), default=0)
    sheet.set_widths(8, 16, 18, *([11] * max_days))
    for index, item in enumerate(items):
        if index:
            sheet.add_row([])
        sheet.title(_stats_title(item), 3 + max_days)
        header = [Cell("序号", HEADER), Cell("学号", HEADER), Cell("姓名", HEADER)]
        header += [Cell(day_label(day.created_at), HEADER) for day in item.days]
        sheet.add_row(header)
        for row_index, student in enumerate(item.students):
            line = [Cell(str(row_index + 1)), Cell(student.student_no or ""),
                    Cell(student.name or "")]
            line += [_status_cell(item.status_at(row_index, column))
                     for column in range(len(item.days))]
            sheet.add_row(line)
    return build_workbook([sheet])


def _status_cell(status: int) -> Cell:
    if status == Submission.STATUS_LATE:
        return Cell(STATUS_LATE, LATE_STYLE)
    if status == Submission.STATUS_ON_TIME:
        return Cell(STATUS_DONE, STATUS_OK)
    return Cell(STATUS_MISSING, STATUS_BAD)


def _stats_title(item: HomeworkStats) -> str:
    """抬头带上首列与末列布置日，同一天布置两次时也能区分。"""
    title = (item.item_title or "").strip() or "作业"
    if not item.days:
        return title
    first = day_label(item.days[0].created_at)
    last = day_label(item.days[-1].created_at)
    if not first:
        return title
    span = first if len(item.days) == 1 or first == last else f"{first} ~ {last}"
    return f"{title}（{span}）"
