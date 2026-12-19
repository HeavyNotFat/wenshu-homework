from __future__ import annotations

from typing import Optional

from PyQt5.QtCore import QEasingCurve, QPropertyAnimation, QRectF, QSize, Qt, QTimer, pyqtSignal
from PyQt5.QtGui import (
    QColor,
    QFont,
    QFontMetrics,
    QIcon,
    QLinearGradient,
    QPainter,
    QPainterPath,
    QPen,
    QPixmap,
)
from PyQt5.QtWidgets import (
    QComboBox,
    QGraphicsOpacityEffect,
    QLabel,
    QLineEdit,
    QPushButton,
    QSizePolicy,
    QWidget,
)

from app.ui.style import (
    BTN_DANGER,
    BTN_GHOST,
    BTN_ICON,
    BTN_PRIMARY,
    BTN_QUIET,
    COMBO_QSS,
    CONTROL_HEIGHT,
    LINE_EDIT_QSS,
    placeholder_color,
)
from app.ui.theme import (
    ACCENT,
    DANGER,
    SUCCESS,
    TEXT_MUTED,
    TEXT_PRIMARY,
    TEXT_SECONDARY,
    WARNING,
    app_font,
    paint_frosted,
    with_alpha,
)

# 用 Windows 自带图标字体，避免往仓库里塞一堆 png，也能跟着 DPI 清晰缩放
ICON_FAMILY = "Segoe MDL2 Assets"

GLYPH_CLOSE = 0xE711
GLYPH_PLUS = 0xE710
GLYPH_CHECK_CIRCLE = 0xE930
GLYPH_REFRESH = 0xE72C
GLYPH_SYNC = 0xE895
GLYPH_DOWNLOAD = 0xE896
GLYPH_UPLOAD = 0xE898
GLYPH_UNDO = 0xE7A7
GLYPH_FOLDER = 0xE8B7
GLYPH_INFO = 0xE946
GLYPH_WARNING = 0xE7BA
GLYPH_SPEAKER = 0xE767
GLYPH_MUTE = 0xE74F
GLYPH_PERSON = 0xE77B
GLYPH_POWER = 0xE7E8
GLYPH_CAMERA = 0xE722
GLYPH_DOCUMENT = 0xE8A5
GLYPH_IMAGE = 0xE9D9
GLYPH_CLOUD = 0xE753
GLYPH_BACK = 0xE72B
GLYPH_MORE = 0xE712
GLYPH_KEYBOARD = 0xE765


def glyph_pixmap(code: int, color: QColor, size: int = 18) -> QPixmap:
    pixmap = QPixmap(size, size)
    pixmap.fill(Qt.transparent)
    painter = QPainter(pixmap)
    painter.setRenderHint(QPainter.Antialiasing, True)
    painter.setRenderHint(QPainter.TextAntialiasing, True)
    font = QFont(ICON_FAMILY)
    font.setPixelSize(max(10, int(size * 0.82)))
    painter.setFont(font)
    painter.setPen(color)
    painter.drawText(pixmap.rect(), Qt.AlignCenter, chr(code))
    painter.end()
    return pixmap


def glyph_icon(code: int, color: QColor, size: int = 18) -> QIcon:
    return QIcon(glyph_pixmap(code, color, size))


def make_label(text: str = "", size: int = 10, bold: bool = False,
               color: QColor = TEXT_PRIMARY, parent: QWidget | None = None) -> QLabel:
    label = QLabel(text, parent)
    label.setFont(app_font(size, bold))
    label.setStyleSheet(f"color: {color.name()}; background: transparent;")
    return label


def set_label_color(label: QLabel, color: QColor) -> None:
    label.setStyleSheet(f"color: {color.name()}; background: transparent;")


def push_button(text: str, kind: str = "ghost", icon_code: Optional[int] = None,
                height: int = CONTROL_HEIGHT, min_width: int = 0,
                parent: QWidget | None = None) -> QPushButton:
    button = QPushButton(text, parent)
    qss = {"primary": BTN_PRIMARY, "danger": BTN_DANGER, "quiet": BTN_QUIET}.get(kind, BTN_GHOST)
    button.setStyleSheet(qss)
    button.setFont(app_font(10, kind == "primary"))
    button.setCursor(Qt.PointingHandCursor)
    button.setFixedHeight(height)
    button.setMinimumWidth(min_width)
    if icon_code is not None:
        color = TEXT_SECONDARY if kind == "ghost" else QColor("#FFFFFF")
        button.setIcon(glyph_icon(icon_code, color, 15))
        button.setIconSize(QSize(15, 15))
    return button


def icon_button(code: int, tooltip: str = "", size: int = 32,
                parent: QWidget | None = None) -> QPushButton:
    button = QPushButton(parent)
    button.setStyleSheet(BTN_ICON)
    button.setCursor(Qt.PointingHandCursor)
    button.setFixedSize(size, size)
    icon_size = max(12, int(size * 0.52))
    button.setIcon(glyph_icon(code, TEXT_SECONDARY, icon_size))
    button.setIconSize(QSize(icon_size, icon_size))
    if tooltip:
        button.setToolTip(tooltip)
    return button


def line_edit(placeholder: str = "", height: int = CONTROL_HEIGHT,
              parent: QWidget | None = None) -> QLineEdit:
    edit = QLineEdit(parent)
    edit.setPlaceholderText(placeholder)
    edit.setFont(app_font(10))
    edit.setFixedHeight(height)
    edit.setStyleSheet(LINE_EDIT_QSS)
    placeholder_color(edit)
    return edit


class Select(QComboBox):
    """深色下拉框：系统的下拉箭头在深色底上看不见，这里自绘一个。"""

    def __init__(self, parent: QWidget | None = None, height: int = CONTROL_HEIGHT):
        super().__init__(parent)
        self.setFont(app_font(9))
        self.setFixedHeight(height)
        self.setCursor(Qt.PointingHandCursor)
        self.setStyleSheet(COMBO_QSS)
        self.setIconSize(QSize(15, 15))

    def paintEvent(self, event) -> None:  # noqa: N802
        super().paintEvent(event)
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        color = TEXT_SECONDARY if self.isEnabled() else with_alpha(TEXT_MUTED, 120)
        painter.setPen(QPen(color, 1.6, Qt.SolidLine, Qt.RoundCap, Qt.RoundJoin))
        center_x = self.width() - 16
        center_y = self.height() / 2
        painter.drawLine(int(center_x - 4), int(center_y - 2), int(center_x), int(center_y + 2))
        painter.drawLine(int(center_x), int(center_y + 2), int(center_x + 4), int(center_y - 2))


class ElidedLabel(QLabel):
    """单行省略标签：云文件名可能很长，不能把面板撑宽。"""

    def __init__(self, text: str = "", size: int = 10, bold: bool = False,
                 color: QColor = TEXT_PRIMARY, parent: QWidget | None = None):
        super().__init__(parent)
        self.setFont(app_font(size, bold))
        self._full_text = text
        self._color = color
        self.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Preferred)
        self.setMinimumWidth(0)
        self.setToolTip(text)
        self.setStyleSheet("background: transparent;")

    def setText(self, text: str) -> None:  # noqa: N802
        self._full_text = text or ""
        self.setToolTip(self._full_text)
        self.update()

    def text(self) -> str:
        return self._full_text

    def sizeHint(self) -> QSize:  # noqa: N802
        metrics = self.fontMetrics()
        return QSize(metrics.horizontalAdvance(self._full_text[:10]) + 20, metrics.height() + 2)

    def minimumSizeHint(self) -> QSize:  # noqa: N802
        return QSize(24, self.fontMetrics().height() + 2)

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setFont(self.font())
        painter.setPen(self._color)
        metrics = painter.fontMetrics()
        text = metrics.elidedText(self._full_text, Qt.ElideMiddle, max(0, self.width()))
        painter.drawText(self.rect(), int(Qt.AlignLeft | Qt.AlignVCenter), text)


class ClickLabel(QLabel):
    """可点击的文字标签：底部状态行用它打开作业切换菜单，不额外占一块按钮。"""

    clicked = pyqtSignal()

    def __init__(self, text: str = "", size: int = 9, bold: bool = False,
                 color: QColor = TEXT_SECONDARY, parent: QWidget | None = None):
        super().__init__(text, parent)
        self.setFont(app_font(size, bold))
        self.setStyleSheet(f"color: {color.name()}; background: transparent;")
        self.setCursor(Qt.PointingHandCursor)

    def mouseReleaseEvent(self, event) -> None:  # noqa: N802
        if event.button() == Qt.LeftButton:
            self.clicked.emit()
        super().mouseReleaseEvent(event)


class AppMark(QWidget):
    """品牌角标：渐变圆角方块 + 相机图标，比纯文字更像一个应用。"""

    def __init__(self, parent: QWidget | None = None, side: int = 28):
        super().__init__(parent)
        self._side = side
        self.setFixedSize(side, side)

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        rect = QRectF(0, 0, self._side, self._side)
        path = QPainterPath()
        path.addRoundedRect(rect, self._side * 0.30, self._side * 0.30)
        gradient = QLinearGradient(rect.topLeft(), rect.bottomRight())
        gradient.setColorAt(0.0, QColor("#6AA5FF"))
        gradient.setColorAt(1.0, QColor("#2F6BFF"))
        painter.fillPath(path, gradient)
        painter.setPen(QPen(QColor(255, 255, 255, 60), 1))
        painter.drawPath(path)
        font = QFont(ICON_FAMILY)
        font.setPixelSize(round(self._side * 0.46))
        painter.setFont(font)
        painter.setPen(QColor("#FFFFFF"))
        painter.drawText(self.rect(), Qt.AlignCenter, chr(GLYPH_CAMERA))


class Toast(QWidget):
    """底部一行结果提示：磨砂小条，宽度跟着文字走，压着画面也读得清。"""

    shown = pyqtSignal()
    DURATION_MS = 2000
    HEIGHT = 42

    def __init__(self, parent: QWidget | None = None, glass_source: QWidget | None = None):
        super().__init__(parent)
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.setFixedHeight(self.HEIGHT)
        self.glass_source = glass_source
        self._title = ""
        self._subtitle = ""
        self._accent = SUCCESS
        self._icon = GLYPH_CHECK_CIRCLE
        self._effect = QGraphicsOpacityEffect(self)
        self._effect.setOpacity(0.0)
        self.setGraphicsEffect(self._effect)
        self._fade = QPropertyAnimation(self._effect, b"opacity", self)
        self._fade.setDuration(160)
        self._fade.setEasingCurve(QEasingCurve.OutCubic)
        self._fade.finished.connect(self._on_fade_finished)
        self._hide_timer = QTimer(self)
        self._hide_timer.setSingleShot(True)
        self._hide_timer.timeout.connect(self._fade_out)
        self._hiding = False
        self.hide()

    def show_result(self, title: str, subtitle: str = "", kind: str = "success",
                    icon_code: Optional[int] = None) -> None:
        colors = {"success": SUCCESS, "duplicate": WARNING, "warning": WARNING,
                  "error": DANGER, "info": ACCENT}
        self._accent = colors.get(kind, SUCCESS)
        self._icon = icon_code if icon_code is not None else {
            "success": GLYPH_CHECK_CIRCLE, "duplicate": GLYPH_INFO, "info": GLYPH_INFO,
            "warning": GLYPH_WARNING, "error": GLYPH_WARNING}.get(kind, GLYPH_CHECK_CIRCLE)
        self._title = title or ""
        self._subtitle = subtitle or ""
        self._resize_to_content()
        self._hiding = False
        self.update()
        self.raise_()
        self.show()
        self._fade.stop()
        self._fade.setStartValue(self._effect.opacity())
        self._fade.setEndValue(1.0)
        self._fade.start()
        self._hide_timer.start(self.DURATION_MS)
        self.shown.emit()

    def _resize_to_content(self) -> None:
        title_width = QFontMetrics(app_font(9, True)).horizontalAdvance(self._title)
        subtitle_width = QFontMetrics(app_font(8)).horizontalAdvance(self._subtitle) \
            if self._subtitle else 0
        width = 14 + 24 + 10 + title_width + 16
        if subtitle_width:
            width += 12 + subtitle_width
        parent = self.parentWidget()
        limit = (parent.width() - 80) if parent is not None else 560
        self.setFixedWidth(int(min(max(180, width), min(560, limit))))

    def _fade_out(self) -> None:
        self._hiding = True
        self._fade.stop()
        self._fade.setStartValue(self._effect.opacity())
        self._fade.setEndValue(0.0)
        self._fade.start()

    def _on_fade_finished(self) -> None:
        if self._hiding:
            self._hiding = False
            self.hide()

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        painter.setRenderHint(QPainter.SmoothPixmapTransform, True)
        rect = QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5)
        paint_frosted(painter, rect, rect.height() / 2, self.glass_source,
                      QColor(24, 30, 39, 170), QColor(12, 16, 22, 205),
                      with_alpha(self._accent, 90))

        badge = QRectF(rect.left() + 14, rect.center().y() - 12, 24, 24)
        painter.setPen(Qt.NoPen)
        painter.setBrush(with_alpha(self._accent, 46))
        painter.drawEllipse(badge)
        painter.setBrush(Qt.NoBrush)
        painter.setFont(QFont(ICON_FAMILY, 9))
        painter.setPen(self._accent)
        painter.drawText(badge, Qt.AlignCenter, chr(self._icon))

        text_left = badge.right() + 10
        painter.setFont(app_font(9, True))
        painter.setPen(TEXT_PRIMARY)
        title_metrics = painter.fontMetrics()
        title_width = title_metrics.horizontalAdvance(self._title)
        painter.drawText(QRectF(text_left, rect.top(), title_width + 2, rect.height()),
                         int(Qt.AlignLeft | Qt.AlignVCenter), self._title)
        remaining = rect.right() - 14 - (text_left + title_width + 12)
        if self._subtitle and remaining > 24:
            painter.setFont(app_font(8))
            painter.setPen(TEXT_SECONDARY)
            subtitle = painter.fontMetrics().elidedText(self._subtitle, Qt.ElideRight,
                                                        int(remaining))
            painter.drawText(QRectF(text_left + title_width + 12, rect.top(), remaining,
                                    rect.height()),
                             int(Qt.AlignLeft | Qt.AlignVCenter), subtitle)
