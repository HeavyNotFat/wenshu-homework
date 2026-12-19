from __future__ import annotations

from PyQt5.QtCore import QSize, Qt
from PyQt5.QtGui import QIcon, QPainter, QPixmap

from app.core.paths import resource_path
from app.ui.theme import ACCENT, title_font

ASSETS = resource_path("assets")
ICON_PNG = ASSETS / "wenshu.png"
ICON_ICO = ASSETS / "wenshu.ico"


def app_icon() -> QIcon:
    """优先用和 Android 端同一张自适应图标；资源缺失时退回绘制版本。"""
    for path in (ICON_ICO, ICON_PNG):
        if path.is_file():
            icon = QIcon(str(path))
            if not icon.isNull():
                return icon
    return _fallback_icon()


def _fallback_icon() -> QIcon:
    pixmap = QPixmap(QSize(128, 128))
    pixmap.fill(Qt.transparent)
    painter = QPainter(pixmap)
    painter.setRenderHint(QPainter.Antialiasing, True)
    painter.setBrush(ACCENT)
    painter.setPen(Qt.NoPen)
    painter.drawRoundedRect(0, 0, 128, 128, 30, 30)
    painter.setPen(Qt.white)
    painter.setFont(title_font(64))
    painter.drawText(pixmap.rect(), Qt.AlignCenter, "文")
    painter.end()
    return QIcon(pixmap)
