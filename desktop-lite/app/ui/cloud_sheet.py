from __future__ import annotations

from pathlib import Path

from PyQt5.QtCore import QPoint, QPropertyAnimation, QRect, Qt, QTimer, QUrl, pyqtSignal
from PyQt5.QtGui import QColor, QDesktopServices, QLinearGradient, QPainter
from PyQt5.QtWidgets import (
    QFileDialog,
    QFrame,
    QHBoxLayout,
    QLabel,
    QScrollArea,
    QVBoxLayout,
    QWidget,
)

from app.core.format import format_datetime, mask_phone
from app.core.models import CloudFile, StorageStats
from app.ui.style import BTN_QUIET
from app.ui.theme import (
    DANGER,
    SUCCESS,
    TEXT_MUTED,
    TEXT_PRIMARY,
    TEXT_SECONDARY,
    WARNING,
    Divider,
    FrostedPanel,
    ProgressLine,
    Spinner,
    app_font,
)
from app.ui.widgets import (
    GLYPH_CLOSE,
    GLYPH_DOCUMENT,
    GLYPH_DOWNLOAD,
    GLYPH_FOLDER,
    GLYPH_IMAGE,
    GLYPH_REFRESH,
    GLYPH_SYNC,
    GLYPH_UPLOAD,
    ElidedLabel,
    icon_button,
    make_label,
    push_button,
    set_label_color,
)

SHEET_MARGIN = 20
LEFT_COLUMN_WIDTH = 288
CATEGORY_GLYPHS = {
    "excel": GLYPH_DOCUMENT,
    "pdf": GLYPH_DOCUMENT,
    "image": GLYPH_IMAGE,
    "text": GLYPH_DOCUMENT,
    "other": GLYPH_FOLDER,
}


class Avatar(QWidget):
    """账号首字头像：没有头像上传功能，首字比默认图标更有人味。"""

    def __init__(self, text: str = "文", parent: QWidget | None = None, side: int = 36):
        super().__init__(parent)
        self._text = text or "文"
        self._side = side
        self.setFixedSize(side, side)

    def set_text(self, text: str) -> None:
        self._text = (text or "文")[:1]
        self.update()

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        gradient = QLinearGradient(0, 0, self._side, self._side)
        gradient.setColorAt(0.0, QColor("#5C9AFF"))
        gradient.setColorAt(1.0, QColor("#2F6BFF"))
        painter.setPen(Qt.NoPen)
        painter.setBrush(gradient)
        painter.drawEllipse(0, 0, self._side, self._side)
        painter.setPen(QColor("#FFFFFF"))
        painter.setFont(app_font(round(self._side * 0.40), True))
        painter.drawText(self.rect(), Qt.AlignCenter, self._text)


class FileRow(QWidget):
    download_requested = pyqtSignal(object)

    def __init__(self, file: CloudFile, parent: QWidget | None = None):
        super().__init__(parent)
        self.file = file
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.setFixedHeight(44)
        layout = QHBoxLayout(self)
        layout.setContentsMargins(8, 2, 2, 2)
        layout.setSpacing(10)

        badge = QLabel(self)
        badge.setFixedSize(28, 28)
        badge.setAlignment(Qt.AlignCenter)
        badge.setStyleSheet(
            f"background: rgba(76, 141, 255, 0.16); border-radius: 8px;"
            f" color: {TEXT_SECONDARY.name()}; font-family: 'Segoe MDL2 Assets';"
            f" font-size: 13px;")
        badge.setText(chr(CATEGORY_GLYPHS.get(file.category, GLYPH_FOLDER)))
        layout.addWidget(badge)

        texts = QVBoxLayout()
        texts.setContentsMargins(0, 0, 0, 0)
        texts.setSpacing(1)
        self.name_label = ElidedLabel(file.display_name or "云端文件", 9, True, TEXT_PRIMARY)
        self.name_label.setMinimumWidth(40)
        texts.addWidget(self.name_label)
        meta = " · ".join(part for part in (
            self._source_label(file.source), file.size_text,
            format_datetime(file.created_at)) if part)
        texts.addWidget(make_label(meta, 8, False, TEXT_MUTED))
        layout.addLayout(texts, 1)

        download = icon_button(GLYPH_DOWNLOAD, "下载到本机", 28, self)
        download.clicked.connect(lambda: self.download_requested.emit(self.file))
        layout.addWidget(download)

    @staticmethod
    def _source_label(source: str) -> str:
        return {"windows": "电脑", "android": "手机"}.get(source, "云端")

    def enterEvent(self, event) -> None:  # noqa: N802
        self.setAttribute(Qt.WA_StyledBackground, True)
        self.setStyleSheet("background: rgba(255, 255, 255, 14); border-radius: 9px;")

    def leaveEvent(self, event) -> None:  # noqa: N802
        self.setStyleSheet("background: transparent;")
        self.setAttribute(Qt.WA_StyledBackground, False)


class CloudSheet(FrostedPanel):
    """从屏幕底部升起的云空间面板：账号、同步、配额与云端文件都在这一块。"""

    login_requested = pyqtSignal()
    logout_requested = pyqtSignal()
    sync_requested = pyqtSignal()
    files_changed = pyqtSignal()
    closed = pyqtSignal()

    def __init__(self, parent: QWidget, ctx):
        super().__init__(parent, radius=22,
                         tint_top=QColor(21, 27, 35, 240),
                         tint_bottom=QColor(9, 13, 19, 250),
                         border=QColor(255, 255, 255, 40),
                         padding=18, spacing=10)
        self.ctx = ctx
        self.files: list[CloudFile] = []
        self._busy = False
        self._refreshing = False
        self._anim = QPropertyAnimation(self, b"pos", self)
        self._anim.setDuration(220)
        self._note_timer = QTimer(self)
        self._note_timer.setSingleShot(True)
        self._note_timer.timeout.connect(lambda: self._set_note(""))

        header = QHBoxLayout()
        header.setContentsMargins(0, 0, 0, 0)
        header.setSpacing(8)
        header.addWidget(make_label("云空间", 12, True, TEXT_PRIMARY))
        self.header_hint = make_label("和手机端共用同一个空间", 8, False, TEXT_MUTED)
        header.addWidget(self.header_hint)
        header.addStretch(1)
        close = icon_button(GLYPH_CLOSE, "收起云空间", 28, self)
        close.clicked.connect(self.request_close)
        header.addWidget(close)
        self.body.addLayout(header)
        self.body.addWidget(Divider(self))

        columns = QHBoxLayout()
        columns.setContentsMargins(0, 0, 0, 0)
        columns.setSpacing(24)
        columns.addWidget(self._build_left_column())
        columns.addWidget(self._build_files_column(), 1)
        self.body.addLayout(columns, 1)

        self.note = make_label("", 8, False, SUCCESS)
        self.note.setWordWrap(True)
        self.body.addWidget(self.note)
        self.update_state(0)

    def _build_left_column(self) -> QWidget:
        column = QWidget(self)
        column.setFixedWidth(LEFT_COLUMN_WIDTH)
        layout = QVBoxLayout(column)
        layout.setContentsMargins(0, 4, 0, 0)
        layout.setSpacing(8)

        account = QHBoxLayout()
        account.setContentsMargins(0, 0, 0, 0)
        account.setSpacing(10)
        self.avatar = Avatar("文", column, 36)
        account.addWidget(self.avatar)
        texts = QVBoxLayout()
        texts.setContentsMargins(0, 0, 0, 0)
        texts.setSpacing(2)
        self.account_label = make_label("未登录", 10, True, TEXT_PRIMARY)
        self.account_hint = make_label("登录后与手机端共用云空间", 8, False, TEXT_MUTED)
        texts.addWidget(self.account_label)
        texts.addWidget(self.account_hint)
        account.addLayout(texts, 1)
        self.account_button = push_button("登录", "ghost", height=28, min_width=60,
                                          parent=column)
        self.account_button.setStyleSheet(BTN_QUIET)
        self.account_button.clicked.connect(self._on_account_button)
        account.addWidget(self.account_button)
        layout.addLayout(account)

        layout.addWidget(Divider(column))
        sync_head = QHBoxLayout()
        sync_head.setContentsMargins(0, 0, 0, 0)
        sync_head.addWidget(make_label("数据同步", 9, True, TEXT_SECONDARY))
        sync_head.addStretch(1)
        self.sync_state = make_label("未登录", 8, False, TEXT_MUTED)
        sync_head.addWidget(self.sync_state)
        layout.addLayout(sync_head)
        self.sync_hint = make_label("登录后会把扫码记录同步到云端", 8, False, TEXT_MUTED)
        self.sync_hint.setWordWrap(True)
        layout.addWidget(self.sync_hint)
        self.sync_button = push_button("立即同步", "primary", GLYPH_SYNC, height=32,
                                       parent=column)
        self.sync_button.clicked.connect(self._on_sync_button)
        layout.addWidget(self.sync_button)

        layout.addWidget(Divider(column))
        quota_head = QHBoxLayout()
        quota_head.setContentsMargins(0, 0, 0, 0)
        quota_head.addWidget(make_label("云空间用量", 9, True, TEXT_SECONDARY))
        quota_head.addStretch(1)
        self.quota_value = make_label("—", 8, False, TEXT_MUTED)
        quota_head.addWidget(self.quota_value)
        layout.addLayout(quota_head)
        self.quota_bar = ProgressLine(column)
        layout.addWidget(self.quota_bar)
        self.quota_hint = make_label("登录后可查看云端文件", 8, False, TEXT_MUTED)
        layout.addWidget(self.quota_hint)
        layout.addStretch(1)
        return column

    def _build_files_column(self) -> QWidget:
        column = QWidget(self)
        layout = QVBoxLayout(column)
        layout.setContentsMargins(0, 4, 0, 0)
        layout.setSpacing(6)

        head = QHBoxLayout()
        head.setContentsMargins(0, 0, 0, 0)
        head.setSpacing(4)
        head.addWidget(make_label("云端文件", 9, True, TEXT_SECONDARY))
        self.files_count = make_label("", 8, False, TEXT_MUTED)
        head.addWidget(self.files_count)
        head.addStretch(1)
        self.spinner = Spinner(self, 14)
        head.addWidget(self.spinner)
        refresh = icon_button(GLYPH_REFRESH, "刷新列表", 28, column)
        refresh.clicked.connect(lambda: self.refresh(force=True))
        head.addWidget(refresh)
        upload = icon_button(GLYPH_UPLOAD, "上传本机文件", 28, column)
        upload.clicked.connect(self.upload_files)
        head.addWidget(upload)
        layout.addLayout(head)

        self.scroll = QScrollArea(column)
        self.scroll.setWidgetResizable(True)
        self.scroll.setFrameShape(QFrame.NoFrame)
        self.scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.scroll.setStyleSheet("background: transparent; border: none;")
        self.scroll.viewport().setStyleSheet("background: transparent;")
        self.list_host = QWidget()
        self.list_host.setStyleSheet("background: transparent;")
        self.list_layout = QVBoxLayout(self.list_host)
        self.list_layout.setContentsMargins(0, 0, 4, 0)
        self.list_layout.setSpacing(1)
        self.list_layout.setAlignment(Qt.AlignTop)
        self.scroll.setWidget(self.list_host)
        layout.addWidget(self.scroll, 1)

        self.empty_label = make_label("还没有云端文件", 9, False, TEXT_MUTED)
        self.empty_label.setAlignment(Qt.AlignCenter)
        self.empty_label.setWordWrap(True)
        layout.addWidget(self.empty_label)
        return column

    def target_rect(self) -> QRect:
        parent = self.parentWidget()
        if parent is None:
            return QRect(0, 0, 800, 460)
        width = min(parent.width() - 2 * SHEET_MARGIN, 1080)
        height = min(410, max(320, parent.height() - 168))
        return QRect((parent.width() - width) // 2,
                     parent.height() - SHEET_MARGIN - height, width, height)

    def open_sheet(self) -> None:
        target = self.target_rect()
        self.setGeometry(QRect(target.x(), self.parentWidget().height(),
                               target.width(), target.height()))
        self.show()
        self.raise_()
        self._animate_to(target.topLeft())
        self.refresh()
        self.update_state(self.ctx.repo.pending_count())

    def close_sheet(self, animated: bool = True) -> None:
        if not self.isVisible():
            return
        if not animated:
            self.hide()
            self.closed.emit()
            return
        parent = self.parentWidget()
        self._animate_to(QPoint(self.x(), parent.height() if parent else self.y() + 400),
                         hide_after=True)

    def request_close(self) -> None:
        self.close_sheet()

    def _animate_to(self, point: QPoint, hide_after: bool = False) -> None:
        self._anim.stop()
        try:
            self._anim.finished.disconnect()
        except TypeError:
            pass
        if hide_after:
            self._anim.finished.connect(self._on_hidden)
        self._anim.setStartValue(self.pos())
        self._anim.setEndValue(point)
        self._anim.start()

    def _on_hidden(self) -> None:
        self.hide()
        self.closed.emit()

    def relayout_sheet(self) -> None:
        target = self.target_rect()
        self.resize(target.size())
        if not self.animating():
            self.move(target.topLeft())

    def animating(self) -> bool:
        return self._anim.state() == QPropertyAnimation.Running

    def _set_note(self, text: str, color: QColor = SUCCESS) -> None:
        self.note.setText(text)
        set_label_color(self.note, color)
        if text:
            self._note_timer.start(5000)

    def set_note(self, text: str, kind: str = "success") -> None:
        colors = {"success": SUCCESS, "warning": WARNING, "error": DANGER,
                  "info": TEXT_SECONDARY}
        self._set_note(text, colors.get(kind, SUCCESS))

    def _on_account_button(self) -> None:
        if self.ctx.settings.logged_in:
            self.logout_requested.emit()
        else:
            self.login_requested.emit()

    def _on_sync_button(self) -> None:
        if not self.ctx.settings.logged_in:
            self.login_requested.emit()
            return
        if self._busy:
            return
        self.sync_requested.emit()

    def update_state(self, pending: int) -> None:
        settings = self.ctx.settings
        logged_in = settings.logged_in
        if logged_in:
            phone = mask_phone(settings.phone)
            self.account_label.setText(settings.display_name or phone or "已登录")
            self.account_hint.setText(phone if settings.display_name else "已登录")
            self.avatar.set_text((settings.display_name or phone or "文")[:1])
            self.account_button.setText("退出")
            self.sync_state.setText(f"待同步 {pending} 条" if pending else "已是最新")
            set_label_color(self.sync_state, WARNING if pending else SUCCESS)
            last = settings.last_sync_at
            self.sync_hint.setText(
                f"上次同步 {format_datetime(last)}" if last else "还没同步过，点下方按钮开始")
            self.sync_button.setEnabled(not self._busy)
        else:
            self.account_label.setText("未登录")
            self.account_hint.setText("登录后与手机端共用云空间")
            self.avatar.set_text("文")
            self.account_button.setText("登录")
            self.sync_state.setText("未登录")
            set_label_color(self.sync_state, TEXT_MUTED)
            self.sync_hint.setText("登录后会把扫码记录同步到云端")
            self.sync_button.setEnabled(False)

    def set_syncing(self, busy: bool) -> None:
        self._busy = busy
        self.sync_button.setEnabled(not busy and self.ctx.settings.logged_in)
        self.sync_button.setText("正在同步…" if busy else "立即同步")
        if busy:
            self.spinner.start()
        else:
            self.spinner.stop()

    def refresh(self, force: bool = False) -> None:
        if not self.ctx.settings.logged_in:
            self.files = []
            self.render_files()
            self.quota_value.setText("—")
            self.quota_bar.set_ratio(0.0)
            self.quota_hint.setText("登录后可查看云端文件")
            return
        if self._refreshing:
            return
        self._refreshing = True
        self.spinner.start()
        from app.ui.tasks import run_async

        def done(result):
            self._refreshing = False
            self.spinner.stop()
            files, stats = result
            self.files = files
            self.update_quota(stats)
            self.render_files()

        def failed(error):
            self._refreshing = False
            self.spinner.stop()
            self.files = self.ctx.storage.cached()
            self.render_files()
            self._set_note(f"云端暂不可用：{error}", WARNING)

        run_async(self.ctx.storage.refresh, done, failed, self)

    def update_quota(self, stats: StorageStats) -> None:
        self.quota_value.setText(f"{stats.used_text} / {stats.quota_text}")
        self.quota_bar.set_ratio(stats.percent / 100.0)
        self.quota_hint.setText(f"共 {stats.file_count} 个文件 · 单账号上限 {stats.quota_text}")

    def render_files(self) -> None:
        while self.list_layout.count():
            item = self.list_layout.takeAt(0)
            widget = item.widget()
            if widget is not None:
                widget.deleteLater()
        for file in self.files:
            row = FileRow(file)
            row.download_requested.connect(self.download)
            row.setParent(self.list_host)
            row.show()
            self.list_layout.addWidget(row)
        has_files = bool(self.files)
        self.files_count.setText(f"{len(self.files)} 个" if has_files else "")
        self.empty_label.setVisible(not has_files)
        self.scroll.setVisible(has_files)
        if not has_files:
            self.empty_label.setText(
                "登录后可以看到手机端导出的文件" if not self.ctx.settings.logged_in
                else "还没有云端文件，点右上角上传本机文件")

    def download(self, file: CloudFile) -> None:
        target_dir = self.ctx.settings.export_dir
        target_dir.mkdir(parents=True, exist_ok=True)
        default = target_dir / (file.display_name or "云端文件")
        path, _ = QFileDialog.getSaveFileName(self, "保存云端文件", str(default))
        if not path:
            return
        self._set_note("正在下载…", TEXT_SECONDARY)
        from app.ui.tasks import run_async

        def done(result):
            self._set_note(f"已保存到 {result}", SUCCESS)
            QDesktopServices.openUrl(QUrl.fromLocalFile(str(Path(result).parent)))

        def failed(error):
            self._set_note(f"下载失败：{error}", DANGER)

        run_async(lambda: self.ctx.storage.download(file.remote_id, Path(path)),
                  done, failed, self)

    def upload_files(self) -> None:
        if not self.ctx.settings.logged_in:
            self.login_requested.emit()
            return
        paths, _ = QFileDialog.getOpenFileNames(self, "选择要上传的文件", str(Path.home()))
        if not paths:
            return
        self._set_note("正在上传…", TEXT_SECONDARY)
        from app.ui.tasks import run_async

        def done(files):
            self._set_note(f"已上传 {len(files)} 个文件", SUCCESS)
            self.refresh(force=True)
            self.files_changed.emit()

        def failed(error):
            self._set_note(f"上传失败：{error}", DANGER)

        run_async(lambda: [self.ctx.storage.upload_path(Path(path)) for path in paths],
                  done, failed, self)
