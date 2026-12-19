from __future__ import annotations

from dataclasses import dataclass
from typing import Iterable

import qrcode
from qrcode.constants import ERROR_CORRECT_M


@dataclass(frozen=True)
class Preset:
    name: str
    qr_size_mm: float
    label: str


PRESETS = (
    Preset("LARGE", 35.0, "大码 3.5cm"),
    Preset("MEDIUM", 30.0, "中码 3.0cm"),
    Preset("COMPACT", 25.0, "小码 2.5cm"),
)

PRESET_BY_NAME = {preset.name: preset for preset in PRESETS}

A4_WIDTH_MM = 210.0
A4_HEIGHT_MM = 297.0
DEFAULT_DPI = 300

# 打印机边距：多数激光/喷墨机边 4~6mm 打不出来，留 5mm 刚好不裁到内容
MIN_MARGIN_MM = 5.0
# 每格底部姓名 + 学号那一行的高度
LABEL_HEIGHT_MM = 6.5
QUIET_ZONE_MODULES = 2
# 典型载荷（82 字符 AES-GCM）编出来是 37 模块，版面按它预留静区
NOMINAL_MODULES = 37
MAX_GRID_SIDE = 12
MIN_BLOCK_MM = 15.0


def mm_to_px(mm: float, dpi: int) -> float:
    return mm / 25.4 * dpi


def block_mm_for(qr_size_mm: float) -> float:
    """含静区的二维码方块：码越大，两模块静区也按比例变宽。"""
    return qr_size_mm * (NOMINAL_MODULES + QUIET_ZONE_MODULES * 2) / NOMINAL_MODULES


class SheetLayout:
    """A4 纵向版面：码尺寸固定，四边只留打印边距，其余全是紧贴的身份框。"""

    def __init__(self, dpi: int, qr_size_mm: float, block_mm: float, columns: int, rows: int,
                 content_left_px: int, content_top_px: int):
        self.dpi = dpi
        self.qr_size_mm = qr_size_mm
        self.block_mm = block_mm
        self.columns = columns
        self.rows = rows
        self.page_width_px = round(mm_to_px(A4_WIDTH_MM, dpi))
        self.page_height_px = round(mm_to_px(A4_HEIGHT_MM, dpi))
        self.tile_width_px = round(mm_to_px(block_mm, dpi))
        self.tile_height_px = round(mm_to_px(block_mm + LABEL_HEIGHT_MM, dpi))
        self.label_height_px = round(mm_to_px(LABEL_HEIGHT_MM, dpi))
        self.content_left_px = content_left_px
        self.content_top_px = content_top_px

    @classmethod
    def for_preset(cls, name: str, dpi: int = DEFAULT_DPI) -> "SheetLayout":
        preset = PRESET_BY_NAME.get(name) or PRESET_BY_NAME["LARGE"]
        page_width = round(mm_to_px(A4_WIDTH_MM, dpi))
        page_height = round(mm_to_px(A4_HEIGHT_MM, dpi))
        margin_px = round(mm_to_px(MIN_MARGIN_MM, dpi))
        block = block_mm_for(preset.qr_size_mm)
        tile_width = round(mm_to_px(block, dpi))
        tile_height = round(mm_to_px(block + LABEL_HEIGHT_MM, dpi))
        columns = max(1, (page_width - margin_px * 2) // tile_width)
        rows = max(1, (page_height - margin_px * 2) // tile_height)
        return cls(dpi, preset.qr_size_mm, block, columns, rows,
                   (page_width - columns * tile_width) // 2,
                   (page_height - rows * tile_height) // 2)

    @classmethod
    def for_fixed_grid(cls, columns: int, rows: int, dpi: int = DEFAULT_DPI) -> "SheetLayout":
        page_width = round(mm_to_px(A4_WIDTH_MM, dpi))
        page_height = round(mm_to_px(A4_HEIGHT_MM, dpi))
        margin_px = round(mm_to_px(MIN_MARGIN_MM, dpi))
        safe_columns = max(1, min(MAX_GRID_SIDE, columns))
        safe_rows = max(1, min(MAX_GRID_SIDE, rows))
        tile_width = (page_width - margin_px * 2) // safe_columns
        tile_height = (page_height - margin_px * 2) // safe_rows
        label_height = round(mm_to_px(LABEL_HEIGHT_MM, dpi))
        block_mm = min(tile_width, tile_height - label_height) / mm_to_px(1.0, dpi)
        qr_size_mm = block_mm * NOMINAL_MODULES / (NOMINAL_MODULES + QUIET_ZONE_MODULES * 2)
        return cls(dpi, qr_size_mm, block_mm, safe_columns, safe_rows,
                   margin_px + (page_width - margin_px * 2 - safe_columns * tile_width) // 2,
                   margin_px + (page_height - margin_px * 2 - safe_rows * tile_height) // 2)

    def with_dpi(self, dpi: int) -> "SheetLayout":
        """同一组行列换一个渲染 DPI：预览按屏幕像素直接绘制，缩放时不出摩尔纹。"""
        if dpi == self.dpi:
            return self
        page_width = round(mm_to_px(A4_WIDTH_MM, dpi))
        page_height = round(mm_to_px(A4_HEIGHT_MM, dpi))
        tile_width = round(mm_to_px(self.block_mm, dpi))
        tile_height = round(mm_to_px(self.block_mm + LABEL_HEIGHT_MM, dpi))
        return SheetLayout(dpi, self.qr_size_mm, self.block_mm, self.columns, self.rows,
                           (page_width - self.columns * tile_width) // 2,
                           (page_height - self.rows * tile_height) // 2)

    @property
    def page_capacity(self) -> int:
        return self.columns * self.rows

    def page_count(self, total: int) -> int:
        if total <= 0:
            return 0
        return (total + self.page_capacity - 1) // self.page_capacity

    def column_left(self, column: int) -> int:
        """第 column 条裁剪竖线的 x 坐标；0 是左边框，columns 是右边框。"""
        return self.content_left_px + column * self.tile_width_px

    def row_top(self, row: int) -> int:
        """第 row 条裁剪横线的 y 坐标；0 是上边框，rows 是下边框。"""
        return self.content_top_px + row * self.tile_height_px

    def tile_left(self, index_in_page: int) -> int:
        return self.column_left(index_in_page % self.columns)

    def tile_top(self, index_in_page: int) -> int:
        return self.row_top(index_in_page // self.columns)

    def actual_mm(self, modules: int) -> float:
        """按实际模块数绘制后的码宽，用于界面提示。"""
        module_px = min(mm_to_px(self.qr_size_mm, self.dpi) / max(1, modules),
                        self.tile_width_px / (modules + QUIET_ZONE_MODULES * 2))
        return module_px * modules / mm_to_px(1.0, self.dpi)


class QrMatrix:
    def __init__(self, cells: list[list[bool]]):
        self.cells = cells
        self.size = len(cells)

    def is_dark(self, x: int, y: int) -> bool:
        return 0 <= x < self.size and 0 <= y < self.size and self.cells[y][x]

    def dark_count(self) -> int:
        return sum(1 for row in self.cells for cell in row if cell)


def build_matrix(content: str) -> QrMatrix:
    code = qrcode.QRCode(error_correction=ERROR_CORRECT_M, border=0)
    code.add_data(content, optimize=0)
    code.make(fit=True)
    return QrMatrix([[bool(cell) for cell in row] for row in code.get_matrix()])


def iter_dark_cells(matrix: QrMatrix) -> Iterable[tuple[int, int]]:
    for y, row in enumerate(matrix.cells):
        for x, cell in enumerate(row):
            if cell:
                yield x, y
