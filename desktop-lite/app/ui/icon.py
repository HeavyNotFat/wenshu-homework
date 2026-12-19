from __future__ import annotations

from PyQt5.QtCore import QRectF, Qt
from PyQt5.QtGui import QColor, QFont, QIcon, QLinearGradient, QPainter, QPainterPath, QPen, QPixmap

_CACHE: dict[int, QPixmap] = {}
_GLYPH_FONT = "Segoe MDL2 Assets"
_CAMERA_GLYPH = 0xE722


def _render(size: int) -> QPixmap:
    pixmap = QPixmap(size, size)
    pixmap.fill(Qt.transparent)
    painter = QPainter(pixmap)
    painter.setRenderHint(QPainter.Antialiasing, True)
    rect = QRectF(0, 0, size, size)
    path = QPainterPath()
    path.addRoundedRect(rect, size * 0.28, size * 0.28)
    gradient = QLinearGradient(rect.topLeft(), rect.bottomRight())
    gradient.setColorAt(0.0, QColor("#6AA5FF"))
    gradient.setColorAt(1.0, QColor("#2F6BFF"))
    painter.fillPath(path, gradient)
    painter.setPen(QPen(QColor(255, 255, 255, 52), max(1.0, size / 96.0)))
    painter.drawPath(path)
    font = QFont(_GLYPH_FONT)
    font.setPixelSize(round(size * 0.50))
    painter.setFont(font)
    painter.setPen(QColor("#FFFFFF"))
    painter.drawText(pixmap.rect(), Qt.AlignCenter, chr(_CAMERA_GLYPH))
    painter.end()
    return pixmap


def app_icon() -> QIcon:
    """图标用矢量重绘，避免仓库里塞多尺寸位图；任务栏与 Alt+Tab 都能拿到清晰尺寸。"""
    icon = QIcon()
    for size in (16, 24, 32, 48, 64, 128, 256):
        if size not in _CACHE:
            _CACHE[size] = _render(size)
        icon.addPixmap(_CACHE[size])
    return icon
