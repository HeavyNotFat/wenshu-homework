from __future__ import annotations

import io
import re
import zipfile
from dataclasses import dataclass, field
from typing import Iterable, Sequence
from xml.sax.saxutils import escape

STYLES_XML = (
    '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
    '<styleSheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">'
    '<fonts count="6">'
    '<font><sz val="11"/><name val="等线"/></font>'
    '<font><b/><sz val="11"/><name val="等线"/></font>'
    '<font><b/><sz val="12"/><color rgb="FF1B7F3B"/><name val="等线"/></font>'
    '<font><b/><sz val="12"/><color rgb="FFC62828"/><name val="等线"/></font>'
    '<font><b/><sz val="14"/><color rgb="FF1F3A5F"/><name val="等线"/></font>'
    '<font><b/><sz val="12"/><color rgb="FFB26A00"/><name val="等线"/></font>'
    '</fonts>'
    '<fills count="4">'
    '<fill><patternFill patternType="none"/></fill>'
    '<fill><patternFill patternType="gray125"/></fill>'
    '<fill><patternFill patternType="solid"><fgColor rgb="FFEAF2FF"/>'
    '<bgColor indexed="64"/></patternFill></fill>'
    '<fill><patternFill patternType="solid"><fgColor rgb="FFFFF6E0"/>'
    '<bgColor indexed="64"/></patternFill></fill>'
    '</fills>'
    '<borders count="2">'
    '<border><left/><right/><top/><bottom/><diagonal/></border>'
    '<border><left/><right/><top/><bottom style="thin"><color rgb="FFBFD4F5"/></bottom>'
    '<diagonal/></border>'
    '</borders>'
    '<cellStyleXfs count="1"><xf numFmtId="0" fontId="0" fillId="0" borderId="0"/></cellStyleXfs>'
    '<cellXfs count="7">'
    '<xf numFmtId="0" fontId="0" fillId="0" borderId="0" xfId="0"/>'
    '<xf numFmtId="0" fontId="1" fillId="0" borderId="0" xfId="0" applyFont="1"/>'
    '<xf numFmtId="0" fontId="1" fillId="2" borderId="1" xfId="0" applyFont="1" '
    'applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center"/></xf>'
    '<xf numFmtId="0" fontId="2" fillId="0" borderId="0" xfId="0" applyFont="1" '
    'applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>'
    '<xf numFmtId="0" fontId="3" fillId="0" borderId="0" xfId="0" applyFont="1" '
    'applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>'
    '<xf numFmtId="0" fontId="4" fillId="3" borderId="1" xfId="0" applyFont="1" '
    'applyFill="1" applyBorder="1" applyAlignment="1"><alignment vertical="center"/></xf>'
    '<xf numFmtId="0" fontId="5" fillId="0" borderId="0" xfId="0" applyFont="1" '
    'applyAlignment="1"><alignment horizontal="center" vertical="center"/></xf>'
    '</cellXfs>'
    '<cellStyles count="1"><cellStyle name="Normal" xfId="0" builtinId="0"/></cellStyles>'
    '</styleSheet>'
)

NORMAL, BOLD, HEADER, STATUS_OK, STATUS_BAD, TITLE, STATUS_LATE = 0, 1, 2, 3, 4, 5, 6


@dataclass
class Cell:
    text: str = ""
    style: int = NORMAL


def header_row(*texts: str) -> list[Cell]:
    return [Cell(text, HEADER) for text in texts]


@dataclass
class Sheet:
    name: str
    rows: list[list[Cell]] = field(default_factory=list)
    widths: list[int] = field(default_factory=list)
    merges: list[tuple[int, int, int]] = field(default_factory=list)
    freeze_header: bool = False
    auto_filter: bool = False

    def __init__(self, name: str):
        self.name = _sanitize_sheet_name(name)
        self.rows = []
        self.widths = []
        self.merges = []
        self.freeze_header = False
        self.auto_filter = False

    def add_row(self, cells: Sequence[Cell]) -> "Sheet":
        self.rows.append(list(cells))
        return self

    def title(self, text: str, span: int = 0) -> "Sheet":
        """追加一行只含一个抬头单元格，并按 ``span`` 记录横向合并区。

        :param text: 抬头文字
        :param span: 合并的列数，不足 2 时不合并
        :returns: 便于链式调用的自身
        """
        self.rows.append([Cell(text, TITLE)])
        if span > 1:
            self.merges.append((len(self.rows) - 1, 0, span - 1))
        return self

    def set_widths(self, *widths: int) -> "Sheet":
        self.widths = list(widths)
        return self

    def column_count(self) -> int:
        count = max((len(row) for row in self.rows), default=0)
        for _row, start, end in self.merges:
            count = max(count, end + 1)
        return count


def _sanitize_sheet_name(name: str) -> str:
    cleaned = re.sub(r"[\\/:*?\[\]]", "_", name or "").strip() or "Sheet"
    return cleaned[:31]


def _column_letter(index: int) -> str:
    letters = ""
    value = index + 1
    while value > 0:
        value, remainder = divmod(value - 1, 26)
        letters = chr(ord("A") + remainder) + letters
    return letters


def _escape_text(text: str) -> str:
    return escape("".join(ch for ch in text if ch >= " " or ch in "\t\n\r"))


def _escape_attr(text: str) -> str:
    return _escape_text(text).replace('"', "&quot;")


def _worksheet_xml(sheet: Sheet) -> str:
    row_count = max(1, len(sheet.rows))
    column_count = max(1, sheet.column_count())
    parts = ['<?xml version="1.0" encoding="UTF-8" standalone="yes"?>',
             '<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main">',
             f'<dimension ref="A1:{_column_letter(column_count - 1)}{row_count}"/>',
             '<sheetViews><sheetView tabSelected="1" workbookViewId="0">']
    if sheet.freeze_header:
        parts.append('<pane ySplit="1" topLeftCell="A2" activePane="bottomLeft" state="frozen"/>')
        parts.append('<selection pane="bottomLeft" activeCell="A2" sqref="A2"/>')
    parts.append('</sheetView></sheetViews><sheetFormatPr defaultRowHeight="16"/>')
    if sheet.widths:
        parts.append("<cols>")
        for index, width in enumerate(sheet.widths, start=1):
            parts.append(f'<col min="{index}" max="{index}" width="{width}" customWidth="1"/>')
        parts.append("</cols>")
    parts.append("<sheetData>")
    for row_index, row in enumerate(sheet.rows):
        is_header = row_index == 0 and any(cell.style == HEADER for cell in row)
        is_title = any(cell.style == TITLE for cell in row)
        if is_title:
            height = ' ht="26" customHeight="1"'
        elif is_header:
            height = ' ht="22" customHeight="1"'
        else:
            height = ""
        parts.append(f'<row r="{row_index + 1}"{height}>')
        for column_index, cell in enumerate(row):
            ref = f"{_column_letter(column_index)}{row_index + 1}"
            if not cell.text:
                parts.append(f'<c r="{ref}"/>')
                continue
            parts.append(f'<c r="{ref}" t="inlineStr" s="{cell.style}"><is>'
                         f'<t xml:space="preserve">{_escape_text(cell.text)}</t></is></c>')
        parts.append("</row>")
    parts.append("</sheetData>")
    if sheet.merges:
        parts.append(f'<mergeCells count="{len(sheet.merges)}">')
        for row_index, start, end in sheet.merges:
            parts.append(f'<mergeCell ref="{_column_letter(start)}{row_index + 1}:'
                         f'{_column_letter(end)}{row_index + 1}"/>')
        parts.append("</mergeCells>")
    if sheet.auto_filter and row_count > 1:
        parts.append(f'<autoFilter ref="A1:{_column_letter(column_count - 1)}{row_count}"/>')
    parts.append("</worksheet>")
    return "".join(parts)


def build_workbook(sheets: Iterable[Sheet]) -> bytes:
    sheets = list(sheets)
    if not sheets:
        raise ValueError("至少需要一个工作表")
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w", zipfile.ZIP_DEFLATED) as archive:
        overrides = "".join(
            f'<Override PartName="/xl/worksheets/sheet{index + 1}.xml" ContentType="application/'
            'vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/>'
            for index in range(len(sheets)))
        archive.writestr("[Content_Types].xml",
                         '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                         '<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">'
                         '<Default Extension="rels" ContentType="application/vnd.openxmlformats-'
                         'package.relationships+xml"/><Default Extension="xml" '
                         'ContentType="application/xml"/>'
                         '<Override PartName="/xl/workbook.xml" ContentType="application/vnd.'
                         'openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/>'
                         '<Override PartName="/xl/styles.xml" ContentType="application/vnd.'
                         'openxmlformats-officedocument.spreadsheetml.styles+xml"/>'
                         f'{overrides}</Types>')
        archive.writestr("_rels/.rels",
                         '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                         '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/'
                         'relationships"><Relationship Id="rId1" Type="http://schemas.'
                         'openxmlformats.org/officeDocument/2006/relationships/officeDocument" '
                         'Target="xl/workbook.xml"/></Relationships>')
        sheet_tags = "".join(
            f'<sheet name="{_escape_attr(sheet.name)}" sheetId="{index + 1}" '
            f'r:id="rId{index + 1}"/>' for index, sheet in enumerate(sheets))
        archive.writestr("xl/workbook.xml",
                         '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                         '<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/'
                         'main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/'
                         'relationships"><bookViews><workbookView activeTab="0"/></bookViews>'
                         f"<sheets>{sheet_tags}</sheets></workbook>")
        rels = "".join(
            f'<Relationship Id="rId{index + 1}" Type="http://schemas.openxmlformats.org/'
            f'officeDocument/2006/relationships/worksheet" Target="worksheets/sheet{index + 1}.xml"/>'
            for index in range(len(sheets)))
        archive.writestr("xl/_rels/workbook.xml.rels",
                         '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>'
                         '<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/'
                         f'relationships">{rels}<Relationship Id="rId{len(sheets) + 1}" '
                         'Type="http://schemas.openxmlformats.org/officeDocument/2006/'
                         'relationships/styles" Target="styles.xml"/></Relationships>')
        archive.writestr("xl/styles.xml", STYLES_XML)
        for index, sheet in enumerate(sheets):
            archive.writestr(f"xl/worksheets/sheet{index + 1}.xml", _worksheet_xml(sheet))
    return buffer.getvalue()
