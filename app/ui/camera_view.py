from __future__ import annotations

import time
from dataclasses import dataclass

from PyQt5.QtCore import QPointF, QRectF, Qt, QTimer
from PyQt5.QtGui import (
    QColor,
    QImage,
    QLinearGradient,
    QPainter,
    QPainterPath,
    QPen,
    QPolygonF,
)
from PyQt5.QtWidgets import QWidget

from app.ui.theme import app_font, paint_backdrop, with_alpha

# 识别成功后框住二维码的停留时间：够看清是谁，又不会挡住下一张
MARK_TTL = 2.2


@dataclass
class CodeMark:
    """界面上给二维码画的框：四角是相对坐标（0~1），跟着显示区域缩放。"""

    points: tuple[tuple[float, float], ...]
    label: str
    color: QColor
    born: float


class CameraView(QWidget):
    """全屏取景：画面等比铺满，识别到的码直接框出来。"""

    def __init__(self, parent: QWidget | None = None):
        super().__init__(parent)
        self._frame: QImage | None = None
        self._frosted: QImage | None = None
        self._marks: list[CodeMark] = []
        self._status = "正在打开摄像头…"
        self._bottom_reserved = 132
        self._frozen = False
        self.setAttribute(Qt.WA_OpaquePaintEvent, False)
        self._fade_timer = QTimer(self)
        self._fade_timer.setInterval(40)
        self._fade_timer.timeout.connect(self._tick)

    def set_frame(self, image: QImage) -> None:
        if self._frozen:
            return
        self._frame = image
        self.update()

    def set_frozen(self, frozen: bool) -> None:
        """底部面板升起时冻结画面：面板不透明，背后继续 30fps 重绘纯属浪费。"""
        self._frozen = frozen
        if not frozen:
            self.update()

    def clear_frame(self) -> None:
        self._frame = None
        self._frosted = None
        self._marks = []
        self.update()

    def set_frosted(self, image: QImage) -> None:
        """小尺寸模糊帧，供底部毛玻璃面板取样，不触发重绘。"""
        self._frosted = image

    def frosted(self) -> QImage | None:
        return self._frosted

    def set_status(self, text: str) -> None:
        self._status = text
        self.update()

    def set_bottom_reserved(self, height: int) -> None:
        self._bottom_reserved = max(0, height)

    def frame_rect(self) -> QRectF:
        frame = self._frame
        if frame is None or frame.isNull():
            return QRectF()
        scale = min(self.width() / frame.width(), self.height() / frame.height())
        width, height = frame.width() * scale, frame.height() * scale
        return QRectF((self.width() - width) / 2, (self.height() - height) / 2, width, height)

    def add_marks(self, marks: list[CodeMark]) -> None:
        now = time.time()
        self._marks = [mark for mark in self._marks if now - mark.born < MARK_TTL]
        self._marks.extend(marks)
        if self._marks and not self._fade_timer.isActive():
            self._fade_timer.start()
        self.update()

    def clear_marks(self) -> None:
        self._marks = []
        self._fade_timer.stop()
        self.update()

    def _tick(self) -> None:
        now = time.time()
        self._marks = [mark for mark in self._marks if now - mark.born < MARK_TTL]
        if not self._marks:
            self._fade_timer.stop()
        self.update()

    def _guide_rect(self) -> QRectF:
        usable = max(240, self.height() - self._bottom_reserved)
        side = min(self.width() * 0.30, usable * 0.52, 380.0)
        side = max(160.0, side)
        return QRectF((self.width() - side) / 2, (usable - side) / 2, side, side)

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        frame = self._frame
        if frame is not None and not frame.isNull():
            target = self.frame_rect()
            if abs(target.width() - frame.width()) > 1 or \
                    abs(target.height() - frame.height()) > 1:
                painter.setRenderHint(QPainter.SmoothPixmapTransform, True)
            painter.drawImage(target, frame)
            self._paint_vignette(painter)
            if not self._marks:
                self._paint_guide(painter)
            self._paint_marks(painter)
            return

        paint_backdrop(painter, self.rect())
        painter.setPen(with_alpha(QColor("#8E99A8"), 210))
        painter.setFont(app_font(10))
        painter.drawText(self.rect(), Qt.AlignCenter, self._status)

    def _paint_vignette(self, painter: QPainter) -> None:
        """底部压暗，保证悬浮面板上的白字在浅色画面里也够对比度。"""
        height = self.height()
        bottom = QLinearGradient(0, height * 0.66, 0, height)
        bottom.setColorAt(0.0, QColor(0, 0, 0, 0))
        bottom.setColorAt(1.0, QColor(0, 0, 0, 168))
        painter.fillRect(QRectF(0, height * 0.66, self.width(), height * 0.34), bottom)
        top = QLinearGradient(0, 0, 0, height * 0.18)
        top.setColorAt(0.0, QColor(0, 0, 0, 96))
        top.setColorAt(1.0, QColor(0, 0, 0, 0))
        painter.fillRect(QRectF(0, 0, self.width(), height * 0.18), top)

    def _paint_guide(self, painter: QPainter) -> None:
        rect = self._guide_rect()
        arm = min(26.0, rect.width() * 0.14)
        corners = (
            (rect.left(), rect.top(), 1, 1),
            (rect.right(), rect.top(), -1, 1),
            (rect.left(), rect.bottom(), 1, -1),
            (rect.right(), rect.bottom(), -1, -1),
        )
        for width, color in ((4.0, QColor(0, 0, 0, 70)), (1.4, QColor(255, 255, 255, 120))):
            pen = QPen(color, width)
            pen.setCapStyle(Qt.RoundCap)
            painter.setPen(pen)
            for x, y, dx, dy in corners:
                painter.drawLine(QPointF(x, y), QPointF(x + arm * dx, y))
                painter.drawLine(QPointF(x, y), QPointF(x, y + arm * dy))

    def _paint_marks(self, painter: QPainter) -> None:
        now = time.time()
        target = self.frame_rect()
        if target.isEmpty():
            return
        for mark in self._marks:
            if not mark.points:
                continue
            age = now - mark.born
            fade = 1.0 if age < MARK_TTL - 0.45 else max(0.0, (MARK_TTL - age) / 0.45)
            points = [QPointF(target.left() + x * target.width(),
                              target.top() + y * target.height())
                      for x, y in mark.points]
            box = QPolygonF(points).boundingRect().adjusted(-7, -7, 7, 7)
            color = mark.color
            self._paint_mark(painter, box, color, fade)
            if mark.label:
                self._paint_mark_label(painter, box, color, fade, mark.label)

    @staticmethod
    def _paint_mark(painter: QPainter, box: QRectF, color: QColor, fade: float) -> None:
        path = QPainterPath()
        path.addRoundedRect(box, 10, 10)
        painter.setBrush(Qt.NoBrush)
        painter.setPen(QPen(with_alpha(color, int(90 * fade)), 5.0))
        painter.drawPath(path)
        painter.setPen(QPen(with_alpha(color, int(235 * fade)), 2.0))
        painter.drawPath(path)

    @staticmethod
    def _paint_mark_label(painter: QPainter, box: QRectF, color: QColor, fade: float,
                          label: str) -> None:
        font = app_font(8, True)
        painter.setFont(font)
        metrics = painter.fontMetrics()
        width = metrics.horizontalAdvance(label) + 16
        height = 20.0
        top = box.top() - height - 6 if box.top() > height + 8 else box.top() + 6
        pill = QRectF(box.left(), top, width, height)
        path = QPainterPath()
        path.addRoundedRect(pill, height / 2, height / 2)
        painter.setPen(Qt.NoPen)
        painter.setBrush(with_alpha(color, int(232 * fade)))
        painter.drawPath(path)
        painter.setBrush(Qt.NoBrush)
        painter.setPen(with_alpha(QColor("#0A1017"), int(235 * fade)))
        painter.drawText(pill, Qt.AlignCenter, label)
