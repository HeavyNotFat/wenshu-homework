from __future__ import annotations

from pathlib import Path
from typing import Sequence

from PyQt5.QtCore import QPointF, QRectF, Qt
from PyQt5.QtGui import QColor, QFont, QImage, QPainter, QPen
from PyQt5.QtPrintSupport import QPrinter, QPrinterInfo

from app.core.qrlayout import (
    QUIET_ZONE_MODULES,
    SheetLayout,
    mm_to_px,
)
from app.core.qrsheet import QrEntry, slice_page

GUIDE_COLOR = QColor(0x96, 0x96, 0x96)
GUIDE_WIDTH_MM = 0.2
GUIDE_DASH_MM = 2.4
GUIDE_GAP_MM = 1.6


def _font(size_mm: float, dpi: int, bold: bool = False) -> QFont:
    font = QFont("Microsoft YaHei UI")
    font.setPixelSize(max(1, round(mm_to_px(size_mm, dpi))))
    font.setBold(bold)
    font.setStyleStrategy(QFont.PreferAntialias)
    return font


def _dashed_line(painter: QPainter, dpi: int, x1: float, y1: float,
                 x2: float, y2: float) -> None:
    """按毫米画虚线：QPen 的 dashPattern 以线宽为单位，直接算线段更可控。"""
    dash = max(1.0, mm_to_px(GUIDE_DASH_MM, dpi))
    gap = max(1.0, mm_to_px(GUIDE_GAP_MM, dpi))
    length = ((x2 - x1) ** 2 + (y2 - y1) ** 2) ** 0.5
    if length <= 0:
        return
    step_x = (x2 - x1) / length
    step_y = (y2 - y1) / length
    offset = 0.0
    while offset < length:
        end = min(offset + dash, length)
        painter.drawLine(QPointF(x1 + step_x * offset, y1 + step_y * offset),
                         QPointF(x1 + step_x * end, y1 + step_y * end))
        offset += dash + gap


def _draw_guides(painter: QPainter, layout: SheetLayout) -> None:
    pen = QPen(GUIDE_COLOR)
    pen.setWidthF(max(1.0, mm_to_px(GUIDE_WIDTH_MM, layout.dpi)))
    pen.setCapStyle(Qt.FlatCap)
    painter.setPen(pen)
    painter.setBrush(Qt.NoBrush)
    for column in range(layout.columns + 1):
        x = layout.column_left(column)
        _dashed_line(painter, layout.dpi, x, 0.0, x, layout.page_height_px)
    for row in range(layout.rows + 1):
        y = layout.row_top(row)
        _dashed_line(painter, layout.dpi, 0.0, y, layout.page_width_px, y)


def _draw_label(painter: QPainter, layout: SheetLayout, entry: QrEntry, left: float,
                label_top: float) -> None:
    """姓名 + 学号：放得下就一行，放不下拆两行，仍然横向居中在卡片里。"""
    dpi = layout.dpi
    tile_width = layout.tile_width_px
    name_font = _font(3.0, dpi, bold=True)
    number_font = _font(2.3, dpi)
    name = entry.name or entry.student_no
    number = f"学号 {entry.student_no}"
    max_width = tile_width - mm_to_px(2.0, dpi)
    gap = mm_to_px(1.2, dpi)
    center_x = left + tile_width / 2.0

    painter.setFont(name_font)
    name_width = painter.fontMetrics().horizontalAdvance(name)
    painter.setFont(number_font)
    number_width = painter.fontMetrics().horizontalAdvance(number)

    if name_width + gap + number_width <= max_width:
        start = center_x - (name_width + gap + number_width) / 2.0
        baseline = label_top + layout.label_height_px * 0.72
        painter.setFont(name_font)
        painter.setPen(QColor("#111111"))
        painter.drawText(QPointF(start, baseline), name)
        painter.setFont(number_font)
        painter.setPen(QColor("#555555"))
        painter.drawText(QPointF(start + name_width + gap, baseline), number)
        return

    if name_width > max_width:
        scaled = QFont(name_font)
        scaled.setPixelSize(max(1, round(name_font.pixelSize() * max_width / name_width)))
        name_font = scaled
        painter.setFont(name_font)
        name_width = painter.fontMetrics().horizontalAdvance(name)
    painter.setPen(QColor("#111111"))
    painter.drawText(QPointF(center_x - name_width / 2.0, label_top + mm_to_px(3.0, dpi)), name)
    painter.setFont(number_font)
    painter.setPen(QColor("#555555"))
    painter.drawText(QPointF(center_x - number_width / 2.0, label_top + mm_to_px(6.0, dpi)),
                     number)


def render_page_image(layout: SheetLayout, entries: Sequence[QrEntry]) -> QImage:
    """渲染整页位图；打印与预览共用同一套绘制逻辑，只是 DPI 不同。"""
    dpi = layout.dpi
    image = QImage(layout.page_width_px, layout.page_height_px, QImage.Format_RGB32)
    image.fill(QColor("#FFFFFF"))
    painter = QPainter(image)
    painter.setRenderHint(QPainter.Antialiasing, True)

    _draw_guides(painter, layout)

    quiet = QUIET_ZONE_MODULES
    for index, entry in enumerate(entries):
        left = layout.tile_left(index)
        top = layout.tile_top(index)
        modules = entry.matrix.size
        # 码本身按固定毫米画；模块可以带小数，绘制时关闭抗锯齿，边缘吸附到整像素
        module_px = min(mm_to_px(layout.qr_size_mm, dpi) / modules,
                        layout.tile_width_px / (modules + quiet * 2))
        block_px = (modules + quiet * 2) * module_px
        qr_left = left + (layout.tile_width_px - block_px) / 2.0
        qr_top = top + (layout.tile_height_px - block_px - layout.label_height_px) / 2.0

        painter.save()
        painter.setRenderHint(QPainter.Antialiasing, False)
        painter.setPen(Qt.NoPen)
        painter.setBrush(QColor("#000000"))
        for x, y in _dark_cells(entry):
            painter.drawRect(QRectF(qr_left + (x + quiet) * module_px,
                                    qr_top + (y + quiet) * module_px,
                                    module_px, module_px))
        painter.restore()

        _draw_label(painter, layout, entry, left, qr_top + block_px)

    painter.end()
    return image


def _dark_cells(entry: QrEntry):
    for y, row in enumerate(entry.matrix.cells):
        for x, cell in enumerate(row):
            if cell:
                yield x, y


def _paint_page(painter: QPainter, printer: QPrinter, image: QImage) -> None:
    """把 300DPI 位图铺满整张纸：打印机的实际分辨率可能不是 300，必须按纸张矩形缩放。"""
    rect = printer.pageRect(QPrinter.DevicePixel)
    painter.save()
    painter.setRenderHint(QPainter.SmoothPixmapTransform, True)
    painter.translate(rect.x(), rect.y())
    painter.scale(rect.width() / image.width(), rect.height() / image.height())
    painter.drawImage(QPointF(0, 0), image)
    painter.restore()


def export_pdf(path: Path, entries: Sequence[QrEntry], layout: SheetLayout) -> int:
    """写出 A4 PDF，一页一张纸；返回页数。"""
    page_count = layout.page_count(len(entries))
    if page_count <= 0:
        raise ValueError("没有可导出的学生")
    printer = QPrinter(QPrinterInfo.defaultPrinter(), QPrinter.HighResolution)
    printer.setOutputFormat(QPrinter.PdfFormat)
    printer.setOutputFileName(str(path))
    printer.setPageSize(QPrinter.A4)
    printer.setPageMargins(0, 0, 0, 0, QPrinter.Millimeter)
    printer.setFullPage(True)
    printer.setResolution(layout.dpi)
    painter = QPainter(printer)
    if not painter.isActive():
        raise OSError("无法写入 PDF 文件")
    for page in range(page_count):
        if page > 0:
            printer.newPage()
        image = render_page_image(layout, slice_page(entries, layout, page))
        _paint_page(painter, printer, image)
    painter.end()
    return page_count


def export_png(path: Path, entries: Sequence[QrEntry], layout: SheetLayout) -> int:
    page_count = layout.page_count(len(entries))
    if page_count <= 0:
        raise ValueError("没有可导出的学生")
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    for page in range(page_count):
        image = render_page_image(layout, slice_page(entries, layout, page))
        # 写入 DPI，否则看图软件按 96DPI 打印会把整页缩成一小块
        dots_per_meter = round(layout.dpi / 0.0254)
        image.setDotsPerMeterX(dots_per_meter)
        image.setDotsPerMeterY(dots_per_meter)
        target = path if page_count == 1 else path.with_name(
            f"{path.stem}-{page + 1}{path.suffix}")
        if not image.save(str(target), "PNG"):
            raise OSError("PNG 保存失败")
    return page_count


def print_sheet(entries: Sequence[QrEntry], layout: SheetLayout, parent=None) -> bool:
    from PyQt5.QtPrintSupport import QPrintDialog

    printer = QPrinter(QPrinterInfo.defaultPrinter(), QPrinter.HighResolution)
    printer.setPageSize(QPrinter.A4)
    printer.setPageMargins(0, 0, 0, 0, QPrinter.Millimeter)
    printer.setFullPage(True)
    dialog = QPrintDialog(printer, parent)
    dialog.setWindowTitle("打印学生二维码")
    if dialog.exec_() != QPrintDialog.Accepted:
        return False
    page_count = layout.page_count(len(entries))
    painter = QPainter(printer)
    for page in range(page_count):
        if page > 0:
            printer.newPage()
        image = render_page_image(layout, slice_page(entries, layout, page))
        _paint_page(painter, printer, image)
    painter.end()
    return True
