from __future__ import annotations

from typing import TYPE_CHECKING, Optional

from PyQt5.QtCore import Qt, QTimer
from PyQt5.QtGui import QCursor, QPainter
from PyQt5.QtWidgets import QApplication, QStackedWidget, QVBoxLayout, QWidget

from qfluentwidgets import (
    FluentIcon,
    FluentWindow,
    NavigationItemPosition,
    setTheme,
    setThemeColor,
    Theme,
)

from app import APP_NAME
from app.ui.base import BasePage
from app.ui.classes_page import ClassesPage
from app.ui.icon import app_icon
from app.ui.tasks import run_async
from app.ui.theme import paint_aurora

if TYPE_CHECKING:
    from app.ui.settings_page import SettingsPage
    from app.ui.storage_page import StoragePage


class HomeStack(QStackedWidget):
    """首页分区内的页面栈：class 列表 → 班级详情 → 扫码/打印/报表。"""

    def __init__(self, window, root: BasePage, parent: Optional[QWidget] = None):
        super().__init__(parent)
        self.window_ref = window
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.addWidget(root)

    @property
    def current_page(self) -> BasePage:
        return self.currentWidget()

    def push(self, page: BasePage) -> None:
        current = self.currentWidget()
        if isinstance(current, BasePage):
            current.on_hide()
        self.addWidget(page)
        self.setCurrentWidget(page)
        page.on_show()

    def pop(self) -> None:
        if self.count() <= 1:
            return
        current = self.currentWidget()
        if isinstance(current, BasePage):
            current.on_hide()
        self.removeWidget(current)
        current.deleteLater()
        previous = self.currentWidget()
        if isinstance(previous, BasePage):
            previous.on_show()

    def replace(self, page: BasePage) -> None:
        """用新页面顶替当前页（结束收缴 → 未交名单），返回时回到栈里的上一页。"""
        current = self.currentWidget()
        if self.count() <= 1:
            self.push(page)
            return
        index = self.currentIndex()
        if isinstance(current, BasePage):
            current.on_hide()
        self.removeWidget(current)
        current.deleteLater()
        self.insertWidget(index, page)
        self.setCurrentWidget(page)
        page.on_show()

    def reset(self) -> None:
        while self.count() > 1:
            widget = self.widget(self.count() - 1)
            self.removeWidget(widget)
            widget.deleteLater()
        current = self.currentWidget()
        if isinstance(current, BasePage):
            current.on_show()


class MainWindow(FluentWindow):
    SYNC_DEBOUNCE_MS = 1500
    SYNC_PERIOD_MS = 5 * 60 * 1000

    def __init__(self, ctx):
        super().__init__()
        self.ctx = ctx
        setTheme(Theme.LIGHT)
        setThemeColor("#2F6BFF")
        self.setMicaEffectEnabled(False)
        self.setWindowTitle(f"{APP_NAME} · 班级作业收缴")
        self.setWindowIcon(app_icon())
        width, height = self._initial_size()
        self.resize(width, height)
        self.setMinimumSize(1000, 640)
        self._centered = False

        self.classes_page = ClassesPage(ctx, self)
        self.home_stack = HomeStack(self, self.classes_page)
        self.home_stack.setObjectName("homeStack")
        self.storage_page: StoragePage | None = None
        self.settings_page: SettingsPage | None = None
        self._storage_section = self._section_placeholder("storagePage")
        self._settings_section = self._section_placeholder("settingsPage")

        self.addSubInterface(self.home_stack, FluentIcon.HOME, "首页")
        self.addSubInterface(self._storage_section, FluentIcon.CLOUD, "云存储")
        self.addSubInterface(self._settings_section, FluentIcon.SETTING, "设置",
                             NavigationItemPosition.BOTTOM)
        self.navigationInterface.setExpandWidth(232)
        self.navigationInterface.setMinimumExpandWidth(1000)
        self.stackedWidget.setStyleSheet("background: transparent;")
        self.navigationInterface.setStyleSheet(
            "NavigationPanel{background: rgba(255, 255, 255, 0.52);"
            "border-right: 1px solid rgba(255,255,255,0.55);}")
        # 标题栏与导航一起铺在同一张极光底上，避免顶部白条和内容区对不上
        self.titleBar.setStyleSheet("TitleBar{background: transparent;}")
        self.setAttribute(Qt.WA_StyledBackground, False)

        self._sync_timer = QTimer(self)
        self._sync_timer.setSingleShot(True)
        self._sync_timer.setInterval(self.SYNC_DEBOUNCE_MS)
        self._sync_timer.timeout.connect(self.run_silent_sync)
        self._periodic_timer = QTimer(self)
        self._periodic_timer.setInterval(self.SYNC_PERIOD_MS)
        self._periodic_timer.timeout.connect(self.run_silent_sync)
        self._periodic_timer.start()
        self._syncing = False
        self._navigation_expanded = False
        self.recent_exports: list[str] = []

        self.stackedWidget.currentChanged.connect(self._on_section_changed)
        self._startup_timer = QTimer(self)
        self._startup_timer.setSingleShot(True)
        self._startup_timer.timeout.connect(self.request_sync)
        self._startup_timer.start(600)

    def _active_screen(self):
        screen = QApplication.screenAt(QCursor.pos())
        return screen or QApplication.primaryScreen()

    def _initial_size(self) -> tuple[int, int]:
        """按当前屏幕可用区域取一个不占满屏的默认尺寸，避免一打开就压满桌面。"""
        screen = self._active_screen()
        if screen is None:
            return 1160, 760
        available = screen.availableGeometry()
        width = min(1160, max(1000, int(available.width() * 0.72)))
        height = min(760, max(640, int(available.height() * 0.80)))
        return width, height

    def _center_on_screen(self) -> None:
        screen = self._active_screen()
        if screen is None:
            return
        available = screen.availableGeometry()
        frame = self.frameGeometry()
        frame.moveCenter(available.center())
        self.move(frame.topLeft())

    def showEvent(self, event) -> None:  # noqa: N802
        super().showEvent(event)
        if not self._navigation_expanded:
            self._navigation_expanded = True
            self.navigationInterface.expand(useAni=False)
        if not self._centered:
            self._centered = True
            self._center_on_screen()

    @staticmethod
    def _section_placeholder(name: str) -> QWidget:
        # Fluent 导航和返回历史使用这个固定的路由控件，实际页面首次进入才挂载。
        section = QWidget()
        section.setObjectName(name)
        section.setAttribute(Qt.WA_StyledBackground, False)
        QVBoxLayout(section).setContentsMargins(0, 0, 0, 0)
        return section

    def _on_section_changed(self, index: int) -> None:
        section = self.stackedWidget.widget(index)
        if section is self._storage_section:
            if self.storage_page is None:
                from app.ui.storage_page import StoragePage

                self.storage_page = StoragePage(self.ctx, self, section)
                section.layout().addWidget(self.storage_page)
            self.storage_page.on_show()
        elif section is self._settings_section:
            if self.settings_page is None:
                from app.ui.settings_page import SettingsPage

                self.settings_page = SettingsPage(self.ctx, self, section)
                section.layout().addWidget(self.settings_page)
            self.settings_page.on_show()

    def paintEvent(self, event) -> None:  # noqa: N802
        """整窗一层极光底：标题栏、导航、内容区连续，不再有白色顶部条。"""
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        paint_aurora(painter, self.rect(), self.ctx.settings.theme)

    def go_back(self) -> None:
        self.home_stack.pop()

    def switch_to_settings(self) -> None:
        self.switchTo(self._settings_section)

    def switch_to_home(self) -> None:
        self.switchTo(self.home_stack)

    def show_login(self) -> None:
        from app.ui.login_dialog import LoginDialog, mask_phone

        dialog = LoginDialog(self, self.ctx)
        accepted = dialog.exec()
        dialog.deleteLater()
        if accepted:
            self.refresh_account_status()
            self.classes_page.toast(f"已登录：{mask_phone(self.ctx.settings.phone)}")
            self.request_sync()

    def refresh_account_status(self) -> None:
        self.classes_page.update_status(self.ctx.repo.pending_count())
        if self.settings_page is not None:
            self.settings_page.load_values()
        self.notify_cloud_changed()

    def apply_theme(self, key: str) -> None:
        self.update()
        for page in self._all_pages():
            page.update()

    def _all_pages(self):
        pages = [page for page in (self.storage_page, self.settings_page) if page is not None]
        for index in range(self.home_stack.count()):
            widget = self.home_stack.widget(index)
            if isinstance(widget, BasePage):
                pages.append(widget)
        return pages

    def remember_export(self, path) -> None:
        text = str(path)
        if text not in self.recent_exports:
            self.recent_exports.insert(0, text)
            del self.recent_exports[12:]

    def notify_cloud_changed(self) -> None:
        if self.storage_page is not None:
            self.storage_page.refresh()

    def request_sync(self) -> None:
        settings = self.ctx.settings
        if not settings.auto_sync or not settings.logged_in:
            return
        self._sync_timer.start()

    def run(self) -> "MainWindow":
        return self

    def run_silent_sync(self) -> None:
        settings = self.ctx.settings
        if self._syncing or not settings.logged_in or not settings.auto_sync:
            return
        self._syncing = True

        def finished(_result):
            self._syncing = False
            pending = self.ctx.repo.pending_count()
            self.classes_page.update_status(pending)
            if self.settings_page is not None:
                self.settings_page.update_sync_status(pending)

        run_async(lambda: self.ctx.sync.sync(), finished, finished, self)

