from __future__ import annotations

from typing import Optional

from PyQt5.QtCore import QTimer, Qt, pyqtSignal
from PyQt5.QtWidgets import QFrame, QScrollArea, QVBoxLayout, QWidget

from app.ui.dialogs import BusyOverlay, show_error, toast
from app.ui.widgets import PageHeader, ScrollColumn


class BasePage(QWidget):
    """页面骨架：顶栏 + 可滚动内容 + 可选底栏，附带忙碌与提示能力。"""

    changed = pyqtSignal()

    def __init__(self, ctx, window, title: str = "", subtitle: str = "",
                 show_back: bool = False, parent: Optional[QWidget] = None):
        super().__init__(parent)
        self.ctx = ctx
        self.window_ref = window
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.setObjectName(f"page-{id(self)}")
        self._root = QVBoxLayout(self)
        self._root.setContentsMargins(0, 0, 0, 0)
        self._root.setSpacing(0)

        header_wrap = QWidget()
        header_wrap.setAttribute(Qt.WA_StyledBackground, False)
        header_layout = QVBoxLayout(header_wrap)
        header_layout.setContentsMargins(28, 14, 28, 6)
        header_layout.setSpacing(0)
        self.header = PageHeader(title, subtitle, show_back)
        if show_back:
            self.header.back_clicked.connect(self.go_back)
        header_layout.addWidget(self.header)
        self._root.addWidget(header_wrap)

        self.scroll = QScrollArea()
        self.scroll.setWidgetResizable(True)
        self.scroll.setFrameShape(QFrame.NoFrame)
        self.scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.scroll.setStyleSheet("background: transparent; border: none;")
        self.scroll.viewport().setStyleSheet("background: transparent;")
        self.column = ScrollColumn()
        self.column.setStyleSheet("background: transparent;")
        self.scroll.setWidget(self.column)
        self._root.addWidget(self.scroll, 1)

        self.footer = QWidget()
        self.footer.setAttribute(Qt.WA_StyledBackground, False)
        self.footer_layout = QVBoxLayout(self.footer)
        self.footer_layout.setContentsMargins(28, 6, 28, 18)
        self.footer_layout.setSpacing(8)
        self.footer.hide()
        self._root.addWidget(self.footer)

        self.busy_overlay = BusyOverlay(self)
        self.busy_overlay.hide()
        self._controls_styled = False

    def show_footer(self) -> None:
        self.footer.show()

    def go_back(self) -> None:
        self.window_ref.go_back()

    def toast(self, message: str, kind: str = "success") -> None:
        toast(self.window_ref, message, kind)

    def show_error(self, error) -> None:
        show_error(self.window_ref, str(getattr(error, "args", [error])[0]
                                        if getattr(error, "args", None) else error))

    def start_busy(self, text: str = "加载中…") -> None:
        self.busy_overlay.setGeometry(self.rect())
        self.busy_overlay.start(text)

    def stop_busy(self) -> None:
        self.busy_overlay.stop()

    def relayout(self) -> None:
        """重建滚动区布局。

        刚创建的子卡片尚未 polish，尺寸提示可能算成 0，所以立即做一次之外还要在
        事件循环转一圈后再做一次，否则容器高度会停在 0。
        """
        self._relayout_pass()
        self.schedule(0, self._relayout_pass)
        self.schedule(40, self._relayout_pass)

    def schedule(self, ms: int, callback) -> None:
        """挂在页面上的单次定时器：页面销毁时随之取消，避免回调打到已析构控件上。"""
        timer = QTimer(self)
        timer.setSingleShot(True)
        timer.timeout.connect(callback)
        timer.timeout.connect(timer.deleteLater)
        timer.start(ms)

    def add_card(self, layout, widget: QWidget) -> None:
        """往布局里补动态卡片；父页面已可见时新控件默认是隐藏的，必须显式 show。"""
        layout.addWidget(widget)
        if self.isVisible():
            widget.show()

    def _relayout_pass(self) -> None:
        if not self._controls_styled and self.isVisible():
            from app.ui.style import soften_controls

            soften_controls(self)
            self._controls_styled = True
        for widget in self.findChildren(QWidget):
            # GlassCard 用 self.layout 存布局对象，这里必须走 QWidget 的方法拿真正的布局
            layout = QWidget.layout(widget)
            if layout is not None:
                layout.invalidate()
        self.column.column.invalidate()
        self.column.updateGeometry()
        self.column.column.activate()
        self.column.adjustSize()
        self.column.updateGeometry()

    def resizeEvent(self, event) -> None:  # noqa: N802
        super().resizeEvent(event)
        if self.busy_overlay.isVisible():
            self.busy_overlay.setGeometry(self.rect())

    def on_show(self) -> None:
        """页面显示时刷新数据；子类覆盖。"""

    def on_hide(self) -> None:
        """页面离开时释放资源；子类覆盖。"""
