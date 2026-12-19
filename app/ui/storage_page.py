from __future__ import annotations

from pathlib import Path

from PyQt5.QtCore import QSize, Qt
from PyQt5.QtGui import QDesktopServices, QDragEnterEvent, QDropEvent
from PyQt5.QtCore import QUrl
from PyQt5.QtWidgets import (
    QAbstractItemView,
    QFileDialog,
    QHBoxLayout,
    QHeaderView,
    QTableWidgetItem,
    QWidget,
)

from qfluentwidgets import (
    FluentIcon,
    ProgressBar,
    PushButton,
    SegmentedWidget,
    TableWidget,
)

from app.const import CLOUD_CATEGORY_LABELS
from app.core.export import format_datetime
from app.core.models import CloudFile, StorageStats
from app.ui.base import BasePage
from app.ui.dialogs import show_error
from app.ui.tasks import run_async
from app.ui.theme import TEXT_MUTED, TEXT_PRIMARY, TEXT_SECONDARY, GlassCard
from app.ui.widgets import (
    EmptyState,
    icon_button,
    make_label,
    outline_button,
    primary_button,
    search_box,
)


class StoragePage(BasePage):
    CATEGORIES = (("", "全部"), ("excel", "表格"), ("pdf", "PDF"), ("image", "图片"),
                  ("other", "其他"))

    def __init__(self, ctx, window, parent: QWidget | None = None):
        super().__init__(ctx, window, "云存储空间", "导出的报表、二维码和文件都在这里",
                         parent=parent)
        self.category = ""
        self.files: list[CloudFile] = []
        self.setAcceptDrops(True)

        refresh_button = icon_button(FluentIcon.SYNC, "刷新")
        refresh_button.clicked.connect(self.refresh)
        self.header.add_action(refresh_button)

        quota_card = GlassCard(radius=20, padding=18)
        top = QHBoxLayout()
        top.addWidget(make_label("存储用量", 10, True, TEXT_PRIMARY))
        top.addStretch(1)
        self.quota_label = make_label("—", 10, True, TEXT_SECONDARY)
        top.addWidget(self.quota_label)
        quota_card.layout.addLayout(top)
        self.progress = ProgressBar(self)
        self.progress.setFixedHeight(10)
        quota_card.layout.addWidget(self.progress)
        bottom = QHBoxLayout()
        self.usage_label = make_label("登录后可查看云存储用量", 9, False, TEXT_MUTED)
        bottom.addWidget(self.usage_label, 1)
        self.pending_label = make_label("", 9, False, TEXT_MUTED)
        bottom.addWidget(self.pending_label)
        self.retry_button = PushButton(self)
        self.retry_button.setText("重试上传")
        self.retry_button.setIcon(FluentIcon.UPDATE)
        self.retry_button.setVisible(False)
        self.retry_button.clicked.connect(self.retry_pending)
        bottom.addWidget(self.retry_button)
        quota_card.layout.addLayout(bottom)
        self.column.add(quota_card)

        toolbar = QHBoxLayout()
        toolbar.setSpacing(10)
        self.search = search_box("搜索文件名 / 班级 / 作业")
        self.search.textChanged.connect(self._on_search_changed)
        toolbar.addWidget(self.search, 1)
        self.segments = SegmentedWidget(self)
        for key, label in self.CATEGORIES:
            self.segments.addItem(key or "all", label,
                                  onClick=lambda k=key: self.switch_category(k))
        self.segments.setCurrentItem("all")
        toolbar.addWidget(self.segments)
        self.upload_button = primary_button("上传文件", FluentIcon.CLOUD)
        self.upload_button.clicked.connect(self.upload_dialog)
        toolbar.addWidget(self.upload_button)
        self.column.add_layout(toolbar)

        self.table_card = GlassCard(radius=20, padding=10)
        self.table = TableWidget(self)
        self.table.setColumnCount(6)
        self.table.setHorizontalHeaderLabels(["文件", "类型", "大小", "来源", "上传时间", "操作"])
        self.table.verticalHeader().hide()
        self.table.setBorderVisible(False)
        self.table.setSelectionBehavior(QAbstractItemView.SelectRows)
        self.table.setSelectionMode(QAbstractItemView.SingleSelection)
        self.table.setEditTriggers(QAbstractItemView.NoEditTriggers)
        header = self.table.horizontalHeader()
        header.setSectionResizeMode(0, QHeaderView.Stretch)
        for column in range(1, 6):
            header.setSectionResizeMode(column, QHeaderView.Fixed)
        self.table.setColumnWidth(1, 80)
        self.table.setColumnWidth(2, 92)
        self.table.setColumnWidth(3, 196)
        self.table.setColumnWidth(4, 140)
        self.table.setColumnWidth(5, 100)
        self.table.setWordWrap(False)
        self.table.setMinimumHeight(280)
        self.table.doubleClicked.connect(lambda _index: self.download_selected())
        self.table_card.layout.addWidget(self.table)
        self.column.add(self.table_card, 1)

        self.empty = EmptyState("还没有云端文件", "导出的报表会自动出现在这里，也可以直接上传本地文件",
                                FluentIcon.CLOUD)
        upload_button = outline_button("上传文件", FluentIcon.CLOUD)
        upload_button.clicked.connect(self.upload_dialog)
        self.empty.add_button(upload_button)
        login_button = outline_button("登录云账号", FluentIcon.PEOPLE)
        login_button.clicked.connect(lambda: self.window_ref.show_login())
        self.empty.add_button(login_button)
        self.empty.hide()
        self.column.add(self.empty)
        self.column.add_stretch()

        self.hint = make_label("可以把文件拖到本页直接上传；双击一行可下载", 9, False, TEXT_MUTED)
        self.show_footer()
        self.footer_layout.addWidget(self.hint)

        self._search_timer = None

    def on_show(self) -> None:
        self.refresh()

    def _on_search_changed(self, _text: str = "") -> None:
        from PyQt5.QtCore import QTimer

        if self._search_timer is not None:
            self._search_timer.stop()
        self._search_timer = QTimer(self)
        self._search_timer.setSingleShot(True)
        self._search_timer.timeout.connect(self.refresh)
        self._search_timer.start(320)

    def switch_category(self, category: str) -> None:
        self.category = category
        self.refresh()

    def refresh(self) -> None:
        if not self.ctx.settings.logged_in:
            self.files = []
            self.render()
            self.quota_label.setText("未登录")
            self.usage_label.setText("登录后可以和手机端共用同一个云存储空间")
            self.progress.setValue(0)
            return
        category = self.category
        keyword = self.search.text().strip()

        def work():
            return self.ctx.storage.refresh(category=category, query=keyword)

        def done(result):
            files, stats = result
            self.files = files
            self.update_quota(stats)
            self.render()

        def failed(error):
            self.files = self.ctx.storage.cached()
            self.render()
            self.usage_label.setText(f"云端暂不可用，显示本地缓存：{error}")
            self.update_pending()

        run_async(work, done, failed, self)

    def update_quota(self, stats: StorageStats) -> None:
        self.quota_label.setText(f"{stats.used_text} / {stats.quota_text}")
        self.progress.setVisible(stats.quota_bytes > 0)
        self.progress.setValue(int(stats.percent))
        self.usage_label.setText(f"共 {stats.file_count} 个文件 · 单账号上限 {stats.quota_text}")
        self.update_pending()

    def update_pending(self) -> None:
        pending = self.ctx.storage.queue.size()
        self.retry_button.setVisible(pending > 0)
        self.pending_label.setText(f"待上传 {pending} 个文件" if pending else "")

    def render(self) -> None:
        self.table.setRowCount(len(self.files))
        for index, file in enumerate(self.files):
            title = file.display_name
            subtitle = " · ".join(part for part in (file.class_name, file.title) if part)
            widget = QWidget()
            widget.setAttribute(Qt.WA_StyledBackground, False)
            layout = QHBoxLayout(widget)
            layout.setContentsMargins(8, 6, 8, 6)
            layout.setSpacing(10)
            icon = icon_button(FluentIcon.DOCUMENT, "", widget)
            icon.setEnabled(False)
            layout.addWidget(icon)
            texts = QHBoxLayout()
            texts.setSpacing(12)
            from PyQt5.QtWidgets import QVBoxLayout

            column = QVBoxLayout()
            column.setSpacing(2)
            column.addWidget(make_label(title, 10, True, TEXT_PRIMARY))
            column.addWidget(make_label(subtitle, 8, False, TEXT_MUTED))
            texts.addLayout(column)
            texts.addStretch(1)
            layout.addLayout(texts, 1)
            self.table.setCellWidget(index, 0, widget)
            self.table.setItem(index, 1, self._center_item(
                CLOUD_CATEGORY_LABELS.get(file.category, "其他")))
            self.table.setItem(index, 2, self._center_item(file.size_text))
            source = f"{self._source_label(file.source)} · {self._short_device(file.device_name)}"
            self.table.setItem(index, 3, self._center_item(source))
            self.table.setItem(index, 4, self._center_item(format_datetime(file.created_at)))
            actions = QWidget()
            actions.setAttribute(Qt.WA_StyledBackground, False)
            action_layout = QHBoxLayout(actions)
            action_layout.setContentsMargins(4, 2, 4, 2)
            action_layout.setSpacing(2)
            download = icon_button(FluentIcon.DOWNLOAD, "下载", actions)
            download.setFixedSize(QSize(28, 28))
            download.clicked.connect(lambda _=False, f=file: self.download(f))
            delete = icon_button(FluentIcon.DELETE, "删除", actions)
            delete.setFixedSize(QSize(28, 28))
            delete.clicked.connect(lambda _=False, f=file: self.delete(f))
            action_layout.addWidget(download)
            action_layout.addWidget(delete)
            action_layout.addStretch(1)
            self.table.setCellWidget(index, 5, actions)
            self.table.setRowHeight(index, 54)
        has_rows = bool(self.files)
        self.table_card.setVisible(has_rows)
        self.empty.setVisible(not has_rows)
        if not has_rows:
            if not self.ctx.settings.logged_in:
                self.empty.title_label.setText("登录后使用云存储")
                self.empty.hint_label.setText("登录同一个手机号，手机端导出的文件会自动出现在这里")
            else:
                self.empty.title_label.setText("还没有云端文件")
                self.empty.hint_label.setText("导出的报表会自动出现在这里，也可以直接上传本地文件")
        self.update_pending()
        self.relayout()

    @staticmethod
    def _center_item(text: str) -> QTableWidgetItem:
        item = QTableWidgetItem(text)
        item.setTextAlignment(Qt.AlignCenter)
        return item

    @staticmethod
    def _source_label(source: str) -> str:
        return {"windows": "Windows", "android": "手机"}.get(source, "未知")

    @staticmethod
    def _short_device(name: str) -> str:
        name = (name or "").strip()
        if not name:
            return "未知设备"
        return name if len(name) <= 10 else name[:9] + "…"

    def selected_file(self) -> CloudFile | None:
        row = self.table.currentRow()
        if 0 <= row < len(self.files):
            return self.files[row]
        return None

    def download_selected(self) -> None:
        file = self.selected_file()
        if file is not None:
            self.download(file)

    def download(self, file: CloudFile) -> None:
        target_dir = self.ctx.settings.export_dir
        target_dir.mkdir(parents=True, exist_ok=True)
        default = target_dir / (file.display_name or "云端文件")
        path, _ = QFileDialog.getSaveFileName(self.window_ref, "保存云端文件", str(default))
        if not path:
            return
        target = Path(path)
        self.start_busy("正在下载…")

        def work():
            return self.ctx.storage.download(file.remote_id, target)

        def done(result):
            self.stop_busy()
            self.toast(f"已保存到：{result}")
            self.window_ref.remember_export(result)
            QDesktopServices.openUrl(QUrl.fromLocalFile(str(result.parent)))

        def failed(error):
            self.stop_busy()
            show_error(self.window_ref, str(error))

        run_async(work, done, failed, self)

    def delete(self, file: CloudFile) -> None:
        from app.ui.dialogs import confirm

        if not confirm(self.window_ref, "删除", f"删除云端文件“{file.display_name}”？"):
            return

        def work():
            self.ctx.storage.delete(file.remote_id)

        def done(_result):
            self.toast("已删除")
            self.refresh()

        run_async(work, done, lambda error: show_error(self.window_ref, str(error)), self)

    def upload_dialog(self) -> None:
        if not self.ctx.settings.logged_in:
            self.toast("请先登录云账号", "warning")
            self.window_ref.show_login()
            return
        paths, _ = QFileDialog.getOpenFileNames(self.window_ref, "选择要上传的文件",
                                                str(Path.home()))
        if not paths:
            return
        for path in paths:
            self.upload_path(Path(path))

    def upload_path(self, path: Path) -> None:
        if not self.ctx.settings.logged_in:
            self.toast("请先登录云账号", "warning")
            return
        self.start_busy(f"正在上传 {path.name}…")

        def work():
            return self.ctx.storage.upload_path(path)

        def done(file):
            self.stop_busy()
            self.toast(f"已上传：{file.display_name}")
            self.refresh()

        def failed(error):
            self.stop_busy()
            queued = self.ctx.storage.queue_upload(path, path.name)
            self.toast(f"上传失败，已加入待上传队列（{queued} 个）：{error}", "warning")
            self.update_pending()

        run_async(work, done, failed, self)

    def retry_pending(self) -> None:
        self.start_busy("正在重试上传…")

        def work():
            return self.ctx.storage.flush_queue()

        def done(result):
            self.stop_busy()
            succeeded, remaining = result
            self.toast(f"重试完成：成功 {succeeded} 个，剩余 {remaining} 个")
            self.refresh()

        def failed(error):
            self.stop_busy()
            show_error(self.window_ref, str(error))

        run_async(work, done, failed, self)

    def dragEnterEvent(self, event: QDragEnterEvent) -> None:  # noqa: N802
        if event.mimeData().hasUrls():
            event.acceptProposedAction()

    def dropEvent(self, event: QDropEvent) -> None:  # noqa: N802
        for url in event.mimeData().urls():
            if url.isLocalFile():
                self.upload_path(Path(url.toLocalFile()))
        event.acceptProposedAction()
