from __future__ import annotations

from PyQt5.QtCore import QEasingCurve, QRectF, QSize, Qt, QVariantAnimation
from PyQt5.QtGui import (
    QColor,
    QImage,
    QLinearGradient,
    QPainter,
    QPainterPath,
    QPen,
)
from PyQt5.QtWidgets import QSizePolicy, QWidget

from app.ui.theme import TEXT_MUTED

PLACEHOLDER = "正在生成…"


class PaperPreview(QWidget):
    """A4 纸预览：按比例把整页画进控件，带纸张投影、翻页滑动与入场动画。

    纸张始终完整可见（fit page），窗口变大时纸张跟着变大；衬底用淡蓝渐变，
    周围空白看起来是预览垫，而不是没铺满的卡片。
    """

    FLIP_MS = 300
    APPEAR_MS = 340
    HOVER_MS = 180

    def __init__(self, parent: QWidget | None = None):
        super().__init__(parent)
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.setSizePolicy(QSizePolicy.Expanding, QSizePolicy.Expanding)
        self.setMinimumSize(180, 200)
        self.setMouseTracking(True)
        self._current: QImage | None = None
        self._previous: QImage | None = None
        self._flip = 1.0
        self._flip_dir = 1
        self._appear = 0.0
        self._hover = 0.0

        self._flip_anim = QVariantAnimation(self)
        self._flip_anim.setDuration(self.FLIP_MS)
        self._flip_anim.setEasingCurve(QEasingCurve.OutCubic)
        self._flip_anim.valueChanged.connect(self._set_flip)
        self._appear_anim = QVariantAnimation(self)
        self._appear_anim.setDuration(self.APPEAR_MS)
        self._appear_anim.setEasingCurve(QEasingCurve.OutCubic)
        self._appear_anim.valueChanged.connect(self._set_appear)
        self._hover_anim = QVariantAnimation(self)
        self._hover_anim.setDuration(self.HOVER_MS)
        self._hover_anim.setEasingCurve(QEasingCurve.OutCubic)
        self._hover_anim.valueChanged.connect(self._set_hover)

    def sizeHint(self) -> QSize:  # noqa: N802
        return QSize(480, 620)

    def set_image(self, image: QImage | None, direction: int = 0,
                  animate: bool = True) -> None:
        """换一页。direction > 0 新页从右侧滑入，< 0 从左侧，0 只做交叉淡入。"""
        if image is None:
            self._current = None
            self._previous = None
            self.update()
            return
        if self._current is None or not animate:
            self._current = image
            self._previous = None
            self._flip_anim.stop()
            self._flip = 1.0
            if animate:
                self._play_appear()
            else:
                self._appear_anim.stop()
                self._appear = 1.0
            self.update()
            return
        self._previous = self._current
        self._current = image
        self._flip_dir = direction
        self._flip = 0.0
        self._flip_anim.stop()
        self._flip_anim.setStartValue(0.0)
        self._flip_anim.setEndValue(1.0)
        self._flip_anim.start()

    def _play_appear(self) -> None:
        self._appear = 0.0
        self._appear_anim.stop()
        self._appear_anim.setStartValue(0.0)
        self._appear_anim.setEndValue(1.0)
        self._appear_anim.start()

    def _set_flip(self, value) -> None:
        self._flip = float(value)
        if self._flip >= 1.0:
            self._previous = None
        self.update()

    def _set_appear(self, value) -> None:
        self._appear = float(value)
        self.update()

    def _set_hover(self, value) -> None:
        self._hover = float(value)
        self.update()

    def enterEvent(self, event) -> None:  # noqa: N802
        self._animate_hover(1.0)
        super().enterEvent(event)

    def leaveEvent(self, event) -> None:  # noqa: N802
        self._animate_hover(0.0)
        super().leaveEvent(event)

    def _animate_hover(self, target: float) -> None:
        self._hover_anim.stop()
        self._hover_anim.setStartValue(self._hover)
        self._hover_anim.setEndValue(target)
        self._hover_anim.start()

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        painter.setRenderHint(QPainter.SmoothPixmapTransform, True)
        outer = QRectF(self.rect()).adjusted(2, 2, -2, -2)
        if outer.width() < 8 or outer.height() < 8:
            return

        backdrop = QPainterPath()
        backdrop.addRoundedRect(outer, 16, 16)
        gradient = QLinearGradient(outer.topLeft(), outer.bottomRight())
        gradient.setColorAt(0.0, QColor("#F2F6FE"))
        gradient.setColorAt(1.0, QColor("#E8EFFA"))
        painter.fillPath(backdrop, gradient)

        if self._current is None:
            painter.setPen(TEXT_MUTED)
            painter.setFont(self.font())
            painter.drawText(self.rect(), Qt.AlignCenter, PLACEHOLDER)
            return

        paper = self._fit_rect(outer.adjusted(18, 18, -18, -18), self._current.size())
        if paper.width() < 10 or paper.height() < 10:
            return

        appear = self._appear if self._previous is None else 1.0
        paper = self._scaled_around_center(paper, 0.965 + 0.035 * appear)
        lift = 1.0 + 0.35 * self._hover

        if self._previous is not None and self._flip < 1.0:
            progress = self._flip
            direction = 1.0 if self._flip_dir > 0 else (-1.0 if self._flip_dir < 0 else 0.0)
            shift = paper.width() * 0.07 * direction
            old_rect = paper.translated(-shift * progress, 0)
            new_rect = paper.translated(shift * (1.0 - progress), 0)
            self._paint_paper(painter, old_rect, self._previous, (1.0 - progress) * 0.9, lift)
            self._paint_paper(painter, new_rect, self._current, progress, lift)
        else:
            self._paint_paper(painter, paper, self._current, appear, lift)

    def _paint_paper(self, painter: QPainter, rect: QRectF, image: QImage,
                     alpha: float, lift: float) -> None:
        if alpha <= 0.01:
            return
        painter.save()
        painter.setOpacity(alpha)
        # 投影：多层低透明圆角矩形叠出柔边，避免给每个控件挂效果器
        painter.setPen(Qt.NoPen)
        shadow_alpha = int(4 * lift)
        for step in range(10, 0, -1):
            painter.setBrush(QColor(56, 80, 128, shadow_alpha))
            painter.drawRoundedRect(rect.adjusted(-step, -step * 0.4, step, step * 1.3),
                                    7 + step, 7 + step)
        painter.setBrush(QColor("#FFFFFF"))
        painter.setPen(QPen(QColor(20, 26, 33, 26), 1))
        painter.drawRoundedRect(rect, 6, 6)

        painter.save()
        clip = QPainterPath()
        clip.addRoundedRect(rect.adjusted(0.5, 0.5, -0.5, -0.5), 6, 6)
        painter.setClipPath(clip)
        painter.drawImage(rect, image)
        painter.restore()

        # 入场时一道很淡的光扫过纸面
        if self._previous is None and self._appear < 1.0:
            sweep_x = rect.left() + rect.width() * (self._appear * 1.6 - 0.3)
            band = QRectF(sweep_x, rect.top(), rect.width() * 0.22, rect.height())
            shine = QLinearGradient(band.topLeft(), band.topRight())
            shine.setColorAt(0.0, QColor(255, 255, 255, 0))
            shine.setColorAt(0.5, QColor(255, 255, 255, 90))
            shine.setColorAt(1.0, QColor(255, 255, 255, 0))
            painter.setPen(Qt.NoPen)
            painter.setBrush(shine)
            painter.drawRect(band)
        painter.restore()

    @staticmethod
    def _fit_rect(avail: QRectF, size: QSize) -> QRectF:
        if size.width() <= 0 or size.height() <= 0:
            return QRectF()
        scale = min(avail.width() / size.width(), avail.height() / size.height())
        width = size.width() * scale
        height = size.height() * scale
        left = avail.left() + (avail.width() - width) / 2
        top = avail.top() + (avail.height() - height) / 2
        return QRectF(left, top, width, height)

    @staticmethod
    def _scaled_around_center(rect: QRectF, scale: float) -> QRectF:
        center = rect.center()
        width = rect.width() * scale
        height = rect.height() * scale
        return QRectF(center.x() - width / 2, center.y() - height / 2, width, height)
