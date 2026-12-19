from __future__ import annotations

from PyQt5.QtCore import QPointF, QRectF, Qt, QTimer, pyqtSignal
from PyQt5.QtGui import (
    QColor,
    QFont,
    QLinearGradient,
    QPainter,
    QPainterPath,
    QPen,
    QRadialGradient,
)
from PyQt5.QtWidgets import QFrame, QWidget

BG_DEEP = QColor("#05080C")
BG_MID = QColor("#0B1017")
TEXT_PRIMARY = QColor("#F2F6FB")
TEXT_SECONDARY = QColor("#A9B4C4")
TEXT_MUTED = QColor("#788393")
ACCENT = QColor("#4C8DFF")
ACCENT_DEEP = QColor("#2F6BFF")
SUCCESS = QColor("#3DD68C")
WARNING = QColor("#FFB454")
DANGER = QColor("#FF6B6B")

# 面板压在高帧率视频上：半透明但不能太透，否则白纸背景会吃掉文字对比度

FONT_FAMILY = "Microsoft YaHei UI"


def app_font(size: int = 10, bold: bool = False) -> QFont:
    font = QFont(FONT_FAMILY, size)
    font.setBold(bold)
    font.setStyleStrategy(QFont.PreferAntialias)
    return font


def title_font(size: int = 20) -> QFont:
    font = app_font(size, True)
    font.setLetterSpacing(QFont.PercentageSpacing, 100)
    return font


def with_alpha(color: QColor, alpha: int) -> QColor:
    copy = QColor(color)
    copy.setAlpha(alpha)
    return copy


def paint_backdrop(painter: QPainter, rect) -> None:
    """没有画面时的深色底：中心略亮的径向渐变，避免整屏死黑。"""
    painter.fillRect(rect, BG_MID)
    center = QPointF(rect.center())
    gradient = QRadialGradient(center, max(rect.width(), rect.height()) * 0.62)
    gradient.setColorAt(0.0, QColor("#152031"))
    gradient.setColorAt(0.55, QColor("#0C131C"))
    gradient.setColorAt(1.0, BG_DEEP)
    painter.fillRect(rect, gradient)


def paint_frosted(painter: QPainter, rect: QRectF, radius: float, source,
                  tint_top: QColor, tint_bottom: QColor, border: QColor) -> None:
    """毛玻璃底：把取景画面的一张极小模糊图取样进来，再压一层色调。

    画面本身是 240px 的小图，放大到面板尺寸后自然就是磨砂质感，不需要真的做高斯模糊。
    """
    path = QPainterPath()
    path.addRoundedRect(rect, radius, radius)
    painter.save()
    painter.setClipPath(path)
    image = source.frosted() if source is not None else None
    if image is not None and not image.isNull():
        frame = source.frame_rect()
        if frame.width() > 0 and frame.height() > 0 and frame.intersects(rect):
            scale_x = image.width() / frame.width()
            scale_y = image.height() / frame.height()
            source_rect = QRectF((rect.left() - frame.left()) * scale_x,
                                 (rect.top() - frame.top()) * scale_y,
                                 rect.width() * scale_x, rect.height() * scale_y)
            painter.setRenderHint(QPainter.SmoothPixmapTransform, True)
            painter.drawImage(rect, image, source_rect)
    gradient = QLinearGradient(rect.topLeft(), rect.bottomLeft())
    gradient.setColorAt(0.0, tint_top)
    gradient.setColorAt(1.0, tint_bottom)
    painter.fillPath(path, gradient)
    # 顶部一条极淡的高光，玻璃的边缘才立得起来
    highlight = QLinearGradient(rect.topLeft(),
                                QPointF(rect.left(), rect.top() + rect.height() * 0.48))
    highlight.setColorAt(0.0, QColor(255, 255, 255, 24))
    highlight.setColorAt(1.0, QColor(255, 255, 255, 0))
    painter.fillPath(path, highlight)
    painter.restore()
    painter.setBrush(Qt.NoBrush)
    painter.setPen(QPen(border, 1))
    painter.drawPath(path)


class FrostedPanel(QWidget):
    """贴着屏幕底部的毛玻璃面板：自己不含圆角阴影，视觉全部由 paint_frosted 完成。"""

    def __init__(self, parent: QWidget | None = None, radius: int = 20,
                 tint_top: QColor | None = None, tint_bottom: QColor | None = None,
                 border: QColor | None = None, padding: int = 0, spacing: int = 10):
        super().__init__(parent)
        from PyQt5.QtWidgets import QVBoxLayout

        self.radius = radius
        self.tint_top = tint_top or QColor(20, 26, 34, 136)
        self.tint_bottom = tint_bottom or QColor(9, 13, 19, 172)
        self.border = border or QColor(255, 255, 255, 48)
        self.glass_source: QWidget | None = None
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.body = QVBoxLayout(self)
        self.body.setContentsMargins(padding, padding, padding, padding)
        self.body.setSpacing(spacing)

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        rect = QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5)
        paint_frosted(painter, rect, self.radius, self.glass_source,
                      self.tint_top, self.tint_bottom, self.border)


class Chip(QFrame):
    """胶囊状状态标签：可选状态点 + 文本，宽度跟着文字走。

    传 ``clickable=True`` 后表现得像按钮（手型光标、悬停变亮、点击发 ``clicked``）。
    """

    clicked = pyqtSignal()

    def __init__(self, text: str = "", dot: QColor | None = None,
                 parent: QWidget | None = None, height: int = 28,
                 clickable: bool = False):
        super().__init__(parent)
        self._text = text
        self._dot = dot
        self._fg = TEXT_SECONDARY
        self._bg = QColor(255, 255, 255, 22)
        self._border = QColor(255, 255, 255, 28)
        self._height = height
        self._clickable = clickable
        self._hover = False
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.setFont(app_font(9))
        self.setFixedHeight(height)
        if clickable:
            self.setCursor(Qt.PointingHandCursor)
        self._resize_to_text()

    def _resize_to_text(self) -> None:
        width = self.fontMetrics().horizontalAdvance(self._text) + 26
        if self._dot is not None:
            width += 14
        self.setFixedWidth(max(48, width))

    def set_text(self, text: str) -> None:
        if text == self._text:
            return
        self._text = text
        self._resize_to_text()
        self.update()

    def text(self) -> str:
        return self._text

    def set_dot(self, color: QColor | None) -> None:
        self._dot = color
        self._resize_to_text()
        self.update()

    def set_colors(self, fg: QColor, bg: QColor, border: QColor) -> None:
        self._fg = fg
        self._bg = bg
        self._border = border
        self.update()

    def enterEvent(self, event) -> None:  # noqa: N802
        if self._clickable:
            self._hover = True
            self.update()

    def leaveEvent(self, event) -> None:  # noqa: N802
        if self._clickable:
            self._hover = False
            self.update()

    def mouseReleaseEvent(self, event) -> None:  # noqa: N802
        if self._clickable and event.button() == Qt.LeftButton:
            self.clicked.emit()
        super().mouseReleaseEvent(event)

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        rect = QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5)
        radius = rect.height() / 2
        path = QPainterPath()
        path.addRoundedRect(rect, radius, radius)
        background = QColor(self._bg)
        if self._hover:
            background.setAlpha(min(255, background.alpha() + 30))
        painter.fillPath(path, background)
        painter.setPen(QPen(self._border, 1))
        painter.drawPath(path)
        text_rect = QRectF(rect)
        if self._dot is not None:
            diameter = 6.0
            painter.setPen(Qt.NoPen)
            painter.setBrush(self._dot)
            painter.drawEllipse(QPointF(rect.left() + 13, rect.center().y()),
                                diameter / 2, diameter / 2)
            painter.setBrush(Qt.NoBrush)
            text_rect.setLeft(rect.left() + 22)
        painter.setPen(self._fg)
        painter.setFont(self.font())
        painter.drawText(text_rect, Qt.AlignCenter, self._text)


class Spinner(QWidget):
    """自绘旋转弧：qfluentwidgets 的环形进度在深色面板上太抢眼。"""

    def __init__(self, parent: QWidget | None = None, diameter: int = 18,
                 color: QColor = ACCENT, thickness: float = 2.0):
        super().__init__(parent)
        self._angle = 0
        self._color = color
        self._thickness = thickness
        self.setFixedSize(diameter, diameter)
        self._timer = QTimer(self)
        self._timer.setInterval(40)
        self._timer.timeout.connect(self._tick)

    def start(self) -> None:
        if not self._timer.isActive():
            self._timer.start()

    def stop(self) -> None:
        self._timer.stop()
        self.update()

    def _tick(self) -> None:
        self._angle = (self._angle + 24) % 360
        self.update()

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        rect = QRectF(self.rect()).adjusted(2, 2, -2, -2)
        painter.setPen(QPen(QColor(255, 255, 255, 26), self._thickness))
        painter.drawEllipse(rect)
        pen = QPen(self._color, self._thickness)
        pen.setCapStyle(Qt.RoundCap)
        painter.setPen(pen)
        painter.drawArc(rect, int((90 - self._angle) * 16), int(110 * 16))


class ProgressLine(QWidget):
    """细进度条：左圆头、右圆头，不使用系统样式。"""

    def __init__(self, parent: QWidget | None = None, height: int = 6):
        super().__init__(parent)
        self._ratio = 0.0
        self.setFixedHeight(height)
        self.setMinimumWidth(80)

    def set_ratio(self, ratio: float) -> None:
        self._ratio = max(0.0, min(1.0, float(ratio)))
        self.update()

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        rect = QRectF(self.rect())
        radius = rect.height() / 2
        track = QPainterPath()
        track.addRoundedRect(rect, radius, radius)
        painter.fillPath(track, QColor(255, 255, 255, 30))
        if self._ratio <= 0:
            return
        width = max(rect.height(), rect.width() * self._ratio)
        filled = QRectF(rect.left(), rect.top(), width, rect.height())
        bar = QPainterPath()
        bar.addRoundedRect(filled, radius, radius)
        gradient = QLinearGradient(filled.topLeft(), filled.topRight())
        gradient.setColorAt(0.0, ACCENT)
        gradient.setColorAt(1.0, ACCENT_DEEP)
        painter.fillPath(bar, gradient)


class Divider(QFrame):
    def __init__(self, parent: QWidget | None = None):
        super().__init__(parent)
        self.setFixedHeight(1)
        self.setStyleSheet("background: rgba(255, 255, 255, 20); border: none;")
