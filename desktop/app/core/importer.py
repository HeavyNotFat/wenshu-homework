from __future__ import annotations

import csv
import io
import urllib.request
from dataclasses import dataclass
from pathlib import Path
from typing import Iterable, Sequence

from app.core.models import ImportRow

NO_ALIASES = ("学号", "编号", "考号", "学籍号", "no", "id")
NAME_ALIASES = ("姓名", "名字", "学生姓名", "name")
MAX_DOWNLOAD_BYTES = 12 * 1024 * 1024


class ImportError_(Exception):
    """名单解析失败，消息直接展示给用户。"""


@dataclass
class ParsedRoster:
    rows: list[ImportRow]
    note: str
    sheet_name: str = ""


def clean_cell(value: object) -> str:
    if value is None:
        return ""
    text = str(value).replace("\u00a0", " ").replace("\ufeff", "").strip()
    # Excel 里学号常被存成 1.0 这种浮点
    if text.endswith(".0") and text[:-2].isdigit():
        text = text[:-2]
    return text


def _find_column(header: Sequence[str], aliases: Iterable[str]) -> int:
    for index, cell in enumerate(header):
        value = (cell or "").strip().lower()
        if not value:
            continue
        for alias in aliases:
            if value == alias or alias in value:
                return index
    return -1


def convert_rows(rows: Sequence[Sequence[str]], source: str, sheet_name: str = "") -> ParsedRoster:
    if not rows:
        raise ImportError_("表格为空")
    header = [clean_cell(cell) for cell in rows[0]]
    no_index = _find_column(header, NO_ALIASES)
    name_index = _find_column(header, NAME_ALIASES)
    if no_index < 0 or name_index < 0:
        if len(header) < 2:
            raise ImportError_("未找到「学号」「姓名」列")
        no_index, name_index = 0, 1
        note = "未识别到表头，按前两列（学号, 姓名）解析"
    else:
        note = "按表头识别列"

    result: list[ImportRow] = []
    for row in rows[1:]:
        student_no = clean_cell(row[no_index]) if no_index < len(row) else ""
        name = clean_cell(row[name_index]) if name_index < len(row) else ""
        if not student_no and not name:
            continue
        result.append(ImportRow(student_no, name))
    if not result:
        raise ImportError_(f"「{sheet_name}」没有数据行" if sheet_name else "表格里没有可导入的学生")
    return ParsedRoster(result, f"{source} · {note}", sheet_name)


def parse_csv_text(text: str) -> list[list[str]]:
    stripped = text.lstrip("\ufeff")
    sample = stripped[:4096]
    delimiter = ","
    try:
        dialect = csv.Sniffer().sniff(sample, delimiters=",;\t")
        delimiter = dialect.delimiter
    except csv.Error:
        for candidate in ("\t", ";", ","):
            if candidate in sample:
                delimiter = candidate
                break
    rows = []
    for line in csv.reader(io.StringIO(stripped), delimiter=delimiter):
        if not any(cell.strip() for cell in line):
            continue
        rows.append([cell for cell in line])
    return rows


def parse_file(path: Path) -> ParsedRoster:
    path = Path(path)
    suffix = path.suffix.lower()
    if suffix in (".csv", ".txt", ""):
        text = _read_text(path)
        return convert_rows(parse_csv_text(text), "CSV 文件")
    if suffix in (".xlsx", ".xlsm"):
        return _parse_xlsx(path)
    if suffix == ".xls":
        raise ImportError_("暂不支持旧版 .xls，请另存为 .xlsx 后再导入")
    raise ImportError_(f"不支持的文件类型：{suffix or '未知'}")


def parse_bytes(data: bytes, display_name: str) -> ParsedRoster:
    if not data:
        raise ImportError_("文件为空")
    if data[:4] == b"PK\x03\x04":
        return _parse_xlsx_bytes(data, display_name)
    text = _decode(data)
    return convert_rows(parse_csv_text(text), "CSV 内容")


def parse_pasted_text(text: str) -> ParsedRoster:
    """支持直接从 Excel/微信复制出来的制表符文本。"""
    if not (text or "").strip():
        raise ImportError_("没有可解析的内容")
    return convert_rows(parse_csv_text(text), "粘贴文本")


def parse_url(url: str) -> ParsedRoster:
    value = (url or "").strip()
    if not value.lower().startswith(("http://", "https://")):
        raise ImportError_("只支持 http/https 链接")
    request = urllib.request.Request(value, headers={"User-Agent": "WenShu/1.0"})
    try:
        with urllib.request.urlopen(request, timeout=20) as response:
            data = response.read(MAX_DOWNLOAD_BYTES + 1)
    except Exception as error:
        raise ImportError_(f"下载失败：{error}") from None
    if len(data) > MAX_DOWNLOAD_BYTES:
        raise ImportError_("文件超过 12MB")
    name = Path(value.split("?")[0]).name or "students.xlsx"
    return parse_bytes(data, name)


def _parse_xlsx(path: Path) -> ParsedRoster:
    return _parse_xlsx_bytes(path.read_bytes(), path.name)


def _parse_xlsx_bytes(data: bytes, display_name: str) -> ParsedRoster:
    try:
        from openpyxl import load_workbook
    except ImportError:
        raise ImportError_("缺少 openpyxl，无法读取 Excel；请先 pip install openpyxl") from None
    try:
        workbook = load_workbook(io.BytesIO(data), read_only=True, data_only=True)
    except Exception as error:
        raise ImportError_(f"无法读取 Excel：{error}") from None
    try:
        last_error: Exception | None = None
        for sheet in workbook.worksheets:
            try:
                rows = [[clean_cell(cell.value) for cell in row]
                        for row in sheet.iter_rows()]
                return convert_rows(rows, "xlsx", sheet.title)
            except ImportError_ as error:
                last_error = error
                continue
        if last_error:
            raise last_error
        raise ImportError_("所有工作表都没有可导入的数据")
    finally:
        workbook.close()


def _read_text(path: Path) -> str:
    return _decode(path.read_bytes())


def _decode(data: bytes) -> str:
    for encoding in ("utf-8-sig", "utf-8", "gb18030"):
        try:
            return data.decode(encoding)
        except UnicodeDecodeError:
            continue
    return data.decode("utf-8", "replace")
