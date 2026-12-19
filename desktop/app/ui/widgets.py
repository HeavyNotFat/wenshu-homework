from __future__ import annotations

from typing import Optional

from PyQt5.QtCore import QEasingCurve, QPropertyAnimation, QRectF, QSize, Qt, pyqtSignal
from PyQt5.QtGui import QColor, QFont, QPainter, QPainterPath, QPen
from PyQt5.QtWidgets import (
    QFrame,
    QHBoxLayout,
    QLabel,
    QSizePolicy,
    QVBoxLayout,
    QWidget,
)

from qfluentwidgets import (
    FluentIcon,
    PrimaryPushButton,
    PushButton,
    SearchLineEdit,
    TransparentPushButton,
    TransparentToolButton,
)

from app.ui.theme import (
    ACCENT,
    TEXT_MUTED,
    TEXT_PRIMARY,
    TEXT_SECONDARY,
    GlassCard,
    app_font,
    title_font,
)

ICON_SIZE = QSize(18, 18)


def make_label(text: str, size: int = 10, bold: bool = False,
               color: QColor | None = None, parent: QWidget | None = None) -> QLabel:
    label = QLabel(text, parent)
    label.setFont(app_font(size, bold))
    if color is not None:
        label.setStyleSheet(f"color: {color.name()}; background: transparent;")
    else:
        label.setStyleSheet("background: transparent;")
    return label


def set_color(label: QLabel, color: QColor) -> None:
    label.setStyleSheet(f"color: {color.name()}; background: transparent;")


class ElidedLabel(QLabel):
    """单行文本按控件宽度省略，长路径/长地址不再把卡片撑宽。

    QLabel 默认按整段文字算最小宽度，窗口一窄就顶破卡片；这里让宽度跟随布局，
    文字中间省略，鼠标悬停看完整内容。
    """

    def __init__(self, text: str = "", size: int = 9, bold: bool = False,
                 color: QColor | None = None, parent: QWidget | None = None):
        super().__init__(parent)
        self.setFont(app_font(size, bold))
        self._full_text = text
        self._color = color or TEXT_MUTED
        self.setSizePolicy(QSizePolicy.Ignored, QSizePolicy.Preferred)
        self.setMinimumWidth(0)
        self.setToolTip(text)
        self.setStyleSheet("background: transparent;")

    def setText(self, text: str) -> None:  # noqa: N802 - Qt 命名
        self._full_text = text or ""
        self.setToolTip(self._full_text)
        self.update()

    def text(self) -> str:
        return self._full_text

    def sizeHint(self) -> QSize:  # noqa: N802
        metrics = self.fontMetrics()
        return QSize(metrics.horizontalAdvance(self._full_text[:12]) + 24,
                     metrics.height() + 2)

    def minimumSizeHint(self) -> QSize:  # noqa: N802
        metrics = self.fontMetrics()
        return QSize(24, metrics.height() + 2)

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setFont(self.font())
        painter.setPen(self._color)
        metrics = painter.fontMetrics()
        text = metrics.elidedText(self._full_text, Qt.ElideMiddle, max(0, self.width()))
        painter.drawText(self.rect(), int(Qt.AlignLeft | Qt.AlignVCenter), text)



def icon_button(icon: FluentIcon, tooltip: str = "", parent: QWidget | None = None
                ) -> TransparentToolButton:
    button = TransparentToolButton(parent)
    button.setIcon(icon)
    button.setFixedSize(34, 34)
    button.setIconSize(ICON_SIZE)
    if tooltip:
        button.setToolTip(tooltip)
    return button


def primary_button(text: str, icon: FluentIcon | None = None,
                   parent: QWidget | None = None) -> PrimaryPushButton:
    button = PrimaryPushButton(parent)
    button.setText(text)
    button.setFont(app_font(10, True))
    button.setMinimumHeight(36)
    button.setMinimumWidth(112)
    if icon is not None:
        button.setIcon(icon)
        button.setIconSize(ICON_SIZE)
    return button


def outline_button(text: str, icon: FluentIcon | None = None,
                   parent: QWidget | None = None) -> PushButton:
    button = PushButton(parent)
    button.setText(text)
    button.setFont(app_font(10))
    button.setMinimumHeight(36)
    button.setMinimumWidth(104)
    if icon is not None:
        button.setIcon(icon)
        button.setIconSize(ICON_SIZE)
    return button


def link_button(text: str, icon: FluentIcon | None = None,
                parent: QWidget | None = None) -> TransparentPushButton:
    button = TransparentPushButton(parent)
    button.setText(text)
    button.setFont(app_font(10))
    button.setMinimumHeight(32)
    if icon is not None:
        button.setIcon(icon)
        button.setIconSize(ICON_SIZE)
    return button


def search_box(placeholder: str = "搜索") -> SearchLineEdit:
    box = SearchLineEdit()
    box.setPlaceholderText(placeholder)
    box.setFont(app_font(10))
    box.setFixedHeight(36)
    box.setMinimumWidth(220)
    box.setClearButtonEnabled(True)
    return box


class PageHeader(QWidget):
    """页面顶部：返回、标题、副标题与右侧操作区。"""

    back_clicked = pyqtSignal()

    def __init__(self, title: str = "", subtitle: str = "", show_back: bool = False,
                 parent: QWidget | None = None):
        super().__init__(parent)
        self.setAttribute(Qt.WA_StyledBackground, False)
        layout = QHBoxLayout(self)
        layout.setContentsMargins(0, 4, 0, 4)
        layout.setSpacing(10)
        self.back_button = icon_button(FluentIcon.RETURN, "返回")
        self.back_button.clicked.connect(self.back_clicked.emit)
        self.back_button.setVisible(show_back)
        layout.addWidget(self.back_button)
        text_layout = QVBoxLayout()
        text_layout.setContentsMargins(0, 0, 0, 0)
        text_layout.setSpacing(2)
        self.title_label = make_label(title, 17, True, TEXT_PRIMARY)
        self.title_label.setFont(title_font(18))
        self.subtitle_label = make_label(subtitle, 9, False, TEXT_SECONDARY)
        text_layout.addWidget(self.title_label)
        text_layout.addWidget(self.subtitle_label)
        layout.addLayout(text_layout)
        layout.addStretch(1)
        self.actions = QHBoxLayout()
        self.actions.setSpacing(8)
        layout.addLayout(self.actions)

    def set_title(self, title: str) -> None:
        self.title_label.setText(title)

    def set_subtitle(self, subtitle: str) -> None:
        self.subtitle_label.setText(subtitle)
        self.subtitle_label.setVisible(bool(subtitle))

    def add_action(self, widget: QWidget) -> None:
        self.actions.addWidget(widget)

    def add_stretch_action(self) -> None:
        self.actions.addStretch(1)


class AvatarBadge(QWidget):
    """圆角方块头像：班级序号或姓名首字。"""

    def __init__(self, text: str = "", size: int = 46, parent: QWidget | None = None):
        super().__init__(parent)
        self.text = text
        self._side = size
        self.setFixedSize(size, size)

    def set_text(self, text: str) -> None:
        self.text = text
        self.update()

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        rect = QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5)
        path = QPainterPath()
        path.addRoundedRect(rect, self._side * 0.32, self._side * 0.32)
        painter.fillPath(path, ACCENT)
        painter.setPen(QColor("#FFFFFF"))
        font = app_font(round(self._side * 0.36), True)
        painter.setFont(font)
        painter.drawText(self.rect(), Qt.AlignCenter, self.text)


class MetricTile(QWidget):
    def __init__(self, value: str, label: str, parent: QWidget | None = None):
        super().__init__(parent)
        self.setAttribute(Qt.WA_StyledBackground, False)
        layout = QVBoxLayout(self)
        layout.setContentsMargins(0, 0, 0, 0)
        layout.setSpacing(2)
        self.value_label = make_label(value, 20, True, TEXT_PRIMARY)
        self.value_label.setFont(title_font(22))
        self.caption_label = make_label(label, 9, False, TEXT_SECONDARY)
        layout.addWidget(self.value_label)
        layout.addWidget(self.caption_label)
        self.setMinimumWidth(96)

    def set_value(self, value: str) -> None:
        self.value_label.setText(value)


class StatsStrip(GlassCard):
    """首页/班级页顶部的统计三连。"""

    def __init__(self, labels: tuple[str, str, str] = ("班级", "学生", "待同步"),
                 parent: QWidget | None = None):
        super().__init__(parent, radius=18, padding=18)
        layout = QHBoxLayout()
        layout.setContentsMargins(0, 0, 0, 0)
        layout.setSpacing(12)
        self.tiles = [MetricTile("0", labels[0]), MetricTile("0", labels[1]),
                      MetricTile("0", labels[2])]
        for index, tile in enumerate(self.tiles):
            layout.addWidget(tile, 1)
            if index < len(self.tiles) - 1:
                separator = QFrame()
                separator.setFixedWidth(1)
                separator.setStyleSheet("background-color: rgba(20,26,33,0.08);")
                layout.addWidget(separator)
        self.layout.addLayout(layout)

    def set_values(self, first, second, third) -> None:
        for tile, value in zip(self.tiles, (first, second, third)):
            tile.set_value(str(value))


class ProgressLine(QWidget):
    def __init__(self, parent: QWidget | None = None):
        super().__init__(parent)
        self._ratio = 0.0
        self.setFixedHeight(6)
        self.setMinimumWidth(60)

    def set_ratio(self, ratio: float) -> None:
        self._ratio = max(0.0, min(1.0, ratio))
        self.update()

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        rect = QRectF(self.rect())
        radius = rect.height() / 2
        track = QPainterPath()
        track.addRoundedRect(rect, radius, radius)
        painter.fillPath(track, QColor(47, 107, 255, 30))
        if self._ratio > 0:
            filled = QRectF(rect.left(), rect.top(), max(rect.height(), rect.width() * self._ratio),
                            rect.height())
            bar = QPainterPath()
            bar.addRoundedRect(filled, radius, radius)
            painter.fillPath(bar, ACCENT)


class ClickableCard(GlassCard):
    clicked = pyqtSignal()

    def __init__(self, parent: QWidget | None = None, radius: int = 18, padding: int = 16):
        super().__init__(parent, radius=radius, padding=padding)
        self._hover = False
        self._animation = QPropertyAnimation(self, b"windowOpacity", self)
        self._animation.setDuration(120)
        self._animation.setEasingCurve(QEasingCurve.OutCubic)
        self.setCursor(Qt.PointingHandCursor)

    def enterEvent(self, event) -> None:  # noqa: N802
        self._hover = True
        self.update()
        super().enterEvent(event)

    def leaveEvent(self, event) -> None:  # noqa: N802
        self._hover = False
        self.update()
        super().leaveEvent(event)

    def mouseReleaseEvent(self, event) -> None:  # noqa: N802
        if event.button() == Qt.LeftButton and self.rect().contains(event.pos()):
            self.clicked.emit()
        super().mouseReleaseEvent(event)

    def paintEvent(self, event) -> None:  # noqa: N802
        from PyQt5.QtWidgets import QGraphicsDropShadowEffect

        if self._hover:
            effect = self.graphicsEffect()
            if isinstance(effect, QGraphicsDropShadowEffect):
                effect.setBlurRadius(36)
                effect.setColor(QColor(72, 96, 150, 58))
        else:
            effect = self.graphicsEffect()
            if isinstance(effect, QGraphicsDropShadowEffect):
                effect.setBlurRadius(28)
                effect.setColor(QColor(72, 96, 150, 38))
        super().paintEvent(event)


class EmptyState(QWidget):
    def __init__(self, title: str, hint: str = "", icon: Optional[FluentIcon] = None,
                 parent: QWidget | None = None):
        super().__init__(parent)
        self.setAttribute(Qt.WA_StyledBackground, False)
        layout = QVBoxLayout(self)
        layout.setContentsMargins(0, 28, 0, 28)
        layout.setSpacing(6)
        layout.setAlignment(Qt.AlignCenter)
        if icon is not None:
            from qfluentwidgets import IconWidget
            from PyQt5.QtWidgets import QGraphicsOpacityEffect

            widget = IconWidget(icon)
            widget.setFixedSize(38, 38)
            effect = QGraphicsOpacityEffect(widget)
            effect.setOpacity(0.35)
            widget.setGraphicsEffect(effect)
            layout.addWidget(widget, 0, Qt.AlignHCenter)
        self.title_label = make_label(title, 12, True, TEXT_SECONDARY)
        self.title_label.setAlignment(Qt.AlignCenter)
        self.hint_label = make_label(hint, 9, False, TEXT_MUTED)
        self.hint_label.setAlignment(Qt.AlignCenter)
        self.hint_label.setWordWrap(True)
        layout.addWidget(self.title_label)
        layout.addWidget(self.hint_label)
        self.button_layout = QHBoxLayout()
        self.button_layout.setAlignment(Qt.AlignCenter)
        layout.addLayout(self.button_layout)

    def add_button(self, button: QWidget) -> None:
        button.setParent(self)
        self.button_layout.addWidget(button)


class ScrollColumn(QWidget):
    """透明背景的纵向滚动容器，页面内容统一放这里。"""

    def __init__(self, parent: QWidget | None = None, spacing: int = 14,
                 margins: tuple[int, int, int, int] = (28, 18, 28, 26)):
        super().__init__(parent)
        self.column = QVBoxLayout(self)
        self.column.setContentsMargins(*margins)
        self.column.setSpacing(spacing)
        self.column.setAlignment(Qt.AlignTop)

    def add(self, widget: QWidget, stretch: int = 0) -> None:
        self.column.addWidget(widget, stretch)

    def add_layout(self, layout) -> None:
        self.column.addLayout(layout)

    def add_stretch(self) -> None:
        self.column.addStretch(1)


class FieldRow(QWidget):
    """设置项：左标题副标题，右控件。"""

    def __init__(self, title: str, hint: str = "", control: QWidget | None = None,
                 parent: QWidget | None = None):
        super().__init__(parent)
        self.setAttribute(Qt.WA_StyledBackground, False)
        layout = QHBoxLayout(self)
        layout.setContentsMargins(0, 8, 0, 8)
        layout.setSpacing(16)
        text_layout = QVBoxLayout()
        text_layout.setContentsMargins(0, 0, 0, 0)
        text_layout.setSpacing(2)
        self.title_label = make_label(title, 10, True, TEXT_PRIMARY)
        self.hint_label = make_label(hint, 9, False, TEXT_MUTED)
        self.hint_label.setWordWrap(True)
        text_layout.addWidget(self.title_label)
        if hint:
            text_layout.addWidget(self.hint_label)
        layout.addLayout(text_layout, 1)
        if control is not None:
            control.setParent(self)
            layout.addWidget(control, 0, Qt.AlignVCenter)


class TagChip(QWidget):
    """轻量状态标签，比 Pill 更适合列表行内。"""

    def __init__(self, text: str, color: QColor = ACCENT, parent: QWidget | None = None):
        super().__init__(parent)
        self.text = text
        self.color = color
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.setFixedHeight(20)
        metrics = self.fontMetrics()
        self.setFixedWidth(metrics.horizontalAdvance(text) + 14)

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        path = QPainterPath()
        path.addRoundedRect(QRectF(self.rect()).adjusted(0.5, 0.5, -0.5, -0.5), 10, 10)
        fill = QColor(self.color)
        fill.setAlpha(28)
        painter.fillPath(path, fill)
        painter.setPen(QPen(QColor(self.color.red(), self.color.green(), self.color.blue(), 60), 1))
        painter.drawPath(path)
        painter.setPen(self.color)
        font: QFont = app_font(8, True)
        painter.setFont(font)
        painter.drawText(self.rect(), Qt.AlignCenter, self.text)
