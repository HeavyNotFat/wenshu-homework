from __future__ import annotations

from PyQt5.QtCore import QPointF, QRectF, Qt
from PyQt5.QtGui import QBrush, QColor, QFont, QPainter, QPainterPath, QPen, QRadialGradient
from PyQt5.QtWidgets import QFrame, QGraphicsDropShadowEffect, QVBoxLayout, QWidget

ACCENT = QColor("#2F6BFF")
ACCENT_DARK = QColor("#1E4FD8")
ACCENT_SOFT = QColor("#EAF1FF")
TEXT_PRIMARY = QColor("#141A21")
TEXT_SECONDARY = QColor("#5B6373")
TEXT_MUTED = QColor("#8A93A5")
SUCCESS = QColor("#1B7F3B")
DANGER = QColor("#C62828")
WARNING = QColor("#B26A00")
CARD_BORDER = QColor(255, 255, 255, 168)
CARD_FILL = QColor(255, 255, 255, 208)

FONT_FAMILY = "Microsoft YaHei UI"


def app_font(size: int = 10, bold: bool = False) -> QFont:
    font = QFont(FONT_FAMILY, size)
    font.setBold(bold)
    font.setStyleStrategy(QFont.PreferAntialias)
    return font


def title_font(size: int = 20) -> QFont:
    font = app_font(size, True)
    font.setLetterSpacing(QFont.PercentageSpacing, 101)
    return font


PALETTES = {
    "aurora": {
        "base": "#F6F8FE",
        "blobs": (
            (0.02, 0.00, 0.62, "#9FC2FF", 205),
            (-0.05, 0.32, 0.52, "#C9B6FF", 170),
            (0.06, 0.90, 0.50, "#FFC6DC", 150),
            (0.58, 0.96, 0.66, "#B9F4E8", 185),
            (0.92, 0.06, 0.50, "#BEDDFF", 165),
            (0.46, 0.42, 0.70, "#F2F6FF", 120),
        ),
    },
    "mint": {
        "base": "#F4FBF8",
        "blobs": (
            (0.04, 0.02, 0.60, "#9FE8D2", 190),
            (-0.04, 0.36, 0.50, "#BDEBFF", 160),
            (0.08, 0.92, 0.52, "#D6F5C9", 140),
            (0.62, 0.98, 0.62, "#A9E7F5", 170),
            (0.94, 0.04, 0.48, "#CFF3E4", 160),
        ),
    },
    "sunset": {
        "base": "#FFF8F3",
        "blobs": (
            (0.04, 0.00, 0.62, "#FFD3A8", 195),
            (-0.05, 0.34, 0.52, "#FFC0B6", 160),
            (0.08, 0.92, 0.52, "#FFE1A8", 150),
            (0.60, 0.98, 0.64, "#FFC9DA", 170),
            (0.93, 0.05, 0.48, "#FFE7C7", 160),
        ),
    },
    "slate": {
        "base": "#F4F6FA",
        "blobs": (
            (0.03, 0.01, 0.60, "#C6D2E4", 185),
            (-0.05, 0.34, 0.52, "#CBD5E6", 150),
            (0.07, 0.92, 0.50, "#DCE4F1", 140),
            (0.60, 0.98, 0.62, "#C9D7E9", 160),
            (0.93, 0.05, 0.48, "#D7E0EE", 150),
        ),
    },
}

THEME_LABELS = (("aurora", "极光"), ("mint", "薄荷"), ("sunset", "日落"), ("slate", "石墨"))


def paint_aurora(painter: QPainter, rect, theme: str = "aurora") -> None:
    palette = PALETTES.get(theme) or PALETTES["aurora"]
    painter.fillRect(rect, QColor(palette["base"]))
    size = max(rect.width(), rect.height())
    for fx, fy, fr, color, alpha in palette["blobs"]:
        center = QPointF(rect.width() * fx, rect.height() * fy)
        gradient = QRadialGradient(center, size * fr)
        start = QColor(color)
        start.setAlpha(alpha)
        end = QColor(color)
        end.setAlpha(0)
        gradient.setColorAt(0.0, start)
        gradient.setColorAt(1.0, end)
        painter.fillRect(rect, QBrush(gradient))


class AuroraBackground(QWidget):
    """极光渐变底：色块位置用比例表示，窗口缩放时保持同样的构图。"""

    def __init__(self, parent: QWidget | None = None, theme: str = "aurora"):
        super().__init__(parent)
        self.theme = theme
        self.setAttribute(Qt.WA_StyledBackground, False)

    def paintEvent(self, event) -> None:  # noqa: N802 (Qt 命名)
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        paint_aurora(painter, self.rect(), self.theme)


class GlassCard(QFrame):
    """半透明圆角卡片，对应 Android 端的 GlassCardView。"""

    def __init__(self, parent: QWidget | None = None, radius: int = 18,
                 fill: QColor | None = None, border: QColor | None = None,
                 shadow: bool = True, padding: int = 16):
        super().__init__(parent)
        self.radius = radius
        self.fill = fill or CARD_FILL
        self.border = border or CARD_BORDER
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.layout = QVBoxLayout(self)
        self.layout.setContentsMargins(padding, padding, padding, padding)
        self.layout.setSpacing(10)
        if shadow:
            effect = QGraphicsDropShadowEffect(self)
            effect.setBlurRadius(28)
            effect.setOffset(0, 8)
            effect.setColor(QColor(72, 96, 150, 38))
            self.setGraphicsEffect(effect)

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        rect = QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5)
        path = QPainterPath()
        path.addRoundedRect(rect, self.radius, self.radius)
        painter.fillPath(path, self.fill)
        painter.setPen(QPen(self.border, 1))
        painter.drawPath(path)


class Pill(QFrame):
    """圆角胶囊标签，用于状态与分类。"""

    def __init__(self, text: str = "", color: QColor | None = None,
                 background: QColor | None = None, parent: QWidget | None = None):
        super().__init__(parent)
        self._text = text
        self._color = color or ACCENT
        self._background = background or QColor(47, 107, 255, 26)
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.setFixedHeight(24)
        self._apply_padding()

    def _apply_padding(self) -> None:
        metrics = self.fontMetrics()
        self.setFixedWidth(metrics.horizontalAdvance(self._text) + 22)

    def set_text(self, text: str) -> None:
        self._text = text
        self._apply_padding()
        self.update()

    def set_colors(self, color: QColor, background: QColor) -> None:
        self._color = color
        self._background = background
        self.update()

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        path = QPainterPath()
        path.addRoundedRect(QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5), 12, 12)
        painter.fillPath(path, self._background)
        painter.setPen(self._color)
        font = self.font()
        font.setPointSize(9)
        font.setBold(True)
        painter.setFont(font)
        painter.drawText(self.rect(), Qt.AlignCenter, self._text)


class HLine(QFrame):
    def __init__(self, parent: QWidget | None = None, color: str = "rgba(20,26,33,0.08)"):
        super().__init__(parent)
        self.setFixedHeight(1)
        self.setStyleSheet(f"background-color: {color}; border: none;")
