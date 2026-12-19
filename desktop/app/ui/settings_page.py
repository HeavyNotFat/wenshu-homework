from __future__ import annotations

from pathlib import Path

from PyQt5.QtCore import Qt, QUrl
from PyQt5.QtGui import QDesktopServices
from PyQt5.QtWidgets import QFileDialog, QHBoxLayout, QLabel, QVBoxLayout, QWidget

from qfluentwidgets import (
    ComboBox,
    FluentIcon,
    LineEdit,
    SwitchButton,
)

from app import APP_VERSION
from app.const import DEFAULT_QR_SECRET
from app.core.export import format_datetime
from app.ui.base import BasePage
from app.ui.dialogs import confirm, show_error
from app.ui.login_dialog import mask_phone
from app.ui.tasks import run_async
from app.ui.theme import THEME_LABELS, TEXT_MUTED, TEXT_PRIMARY, TEXT_SECONDARY, GlassCard, app_font
from app.ui.widgets import ElidedLabel, make_label, outline_button, primary_button


class SettingsPage(BasePage):
    THEMES = THEME_LABELS

    def __init__(self, ctx, window, parent: QWidget | None = None):
        super().__init__(ctx, window, "设置", f"版本 {APP_VERSION}", parent=parent)
        self.saved_label = make_label("", 9, False, TEXT_MUTED)
        self.column.add(self._section_title("云账号"))
        self.account_card = GlassCard(radius=20, padding=18)
        self.account_label = make_label("未登录", 12, True, TEXT_PRIMARY)
        self.account_hint = make_label("登录后可同步班级与作业，并使用云存储空间", 9, False,
                                       TEXT_SECONDARY)
        self.account_card.layout.addWidget(self.account_label)
        self.account_card.layout.addWidget(self.account_hint)
        buttons = QHBoxLayout()
        self.login_button = primary_button("手机号登录", FluentIcon.PEOPLE)
        self.login_button.clicked.connect(self.show_login)
        buttons.addWidget(self.login_button)
        self.logout_button = outline_button("退出登录", FluentIcon.CLOSE)
        self.logout_button.clicked.connect(self.logout)
        buttons.addWidget(self.logout_button)
        buttons.addStretch(1)
        self.account_card.layout.addLayout(buttons)
        self.column.add(self.account_card)

        self.column.add(self._section_title("云端与同步"))
        sync_card = GlassCard(radius=20, padding=18)
        self.base_url_edit = LineEdit()
        self.base_url_edit.setFont(app_font(10))
        self.base_url_edit.setFixedHeight(36)
        self.base_url_edit.setPlaceholderText("https://wenshu.cqjszx.cn")
        self.base_url_edit.editingFinished.connect(self.save_base_url)
        sync_card.layout.addWidget(self._row("云端地址",
                                             "同步与云存储都走这个地址", self.base_url_edit))
        test_row = QHBoxLayout()
        test_row.addStretch(1)
        self.test_button = outline_button("检测连接", FluentIcon.CONNECT)
        self.test_button.clicked.connect(self.test_connection)
        test_row.addWidget(self.test_button)
        sync_card.layout.addLayout(test_row)
        self.auto_sync_switch = SwitchButton()
        self.auto_sync_switch.setOnText("开")
        self.auto_sync_switch.setOffText("关")
        self.auto_sync_switch.checkedChanged.connect(self.toggle_auto_sync)
        sync_card.layout.addWidget(self._row("自动同步（推荐）",
                                             "修改后延迟 1.5 秒自动推送，失败静默重试",
                                             self.auto_sync_switch))
        self.auto_upload_switch = SwitchButton()
        self.auto_upload_switch.setOnText("开")
        self.auto_upload_switch.setOffText("关")
        self.auto_upload_switch.checkedChanged.connect(self.toggle_auto_upload)
        sync_card.layout.addWidget(self._row("导出后自动上传云存储",
                                             "手机端导出的文件也会出现在云存储空间",
                                             self.auto_upload_switch))
        self.sync_status = make_label("尚未同步", 9, False, TEXT_MUTED)
        sync_card.layout.addWidget(self.sync_status)
        sync_row = QHBoxLayout()
        sync_row.addStretch(1)
        self.sync_button = outline_button("立即同步", FluentIcon.SYNC)
        self.sync_button.clicked.connect(self.sync_now)
        sync_row.addWidget(self.sync_button)
        sync_card.layout.addLayout(sync_row)
        self.column.add(sync_card)

        self.column.add(self._section_title("扫码与安全"))
        security_card = GlassCard(radius=20, padding=18)
        self.scan_sound_switch = SwitchButton()
        self.scan_sound_switch.setOnText("开")
        self.scan_sound_switch.setOffText("关")
        self.scan_sound_switch.checkedChanged.connect(self.toggle_scan_sound)
        security_card.layout.addWidget(self._row(
            "扫码成功提示音", "默认关闭；连续扫码时不会有提示音", self.scan_sound_switch))
        self.secret_edit = LineEdit()
        self.secret_edit.setFont(app_font(10))
        self.secret_edit.setFixedHeight(36)
        self.secret_edit.setEchoMode(LineEdit.Password)
        self.secret_edit.setPlaceholderText("留空使用默认口令")
        self.secret_edit.editingFinished.connect(self.save_secret)
        security_card.layout.addWidget(self._row(
            "二维码密钥", "与手机端保持一致才能互扫；留空使用默认口令", self.secret_edit))
        reset_row = QHBoxLayout()
        reset_row.addStretch(1)
        self.reset_secret_button = outline_button("恢复默认口令", FluentIcon.SYNC)
        self.reset_secret_button.clicked.connect(self.reset_secret)
        reset_row.addWidget(self.reset_secret_button)
        security_card.layout.addLayout(reset_row)
        self.issuer_edit = LineEdit()
        self.issuer_edit.setFont(app_font(10))
        self.issuer_edit.setFixedHeight(36)
        self.issuer_edit.editingFinished.connect(self.save_issuer)
        security_card.layout.addWidget(self._row("机构标识", "写入二维码，防止跨校混用",
                                                 self.issuer_edit))
        self.device_edit = LineEdit()
        self.device_edit.setFont(app_font(10))
        self.device_edit.setFixedHeight(36)
        self.device_edit.editingFinished.connect(self.save_device_name)
        security_card.layout.addWidget(self._row("设备名称", "同步记录里显示来源设备",
                                                 self.device_edit))
        self.column.add(security_card)

        self.column.add(self._section_title("导出与显示"))
        display_card = GlassCard(radius=20, padding=18)
        export_row = QWidget()
        export_layout = QHBoxLayout(export_row)
        export_layout.setContentsMargins(0, 0, 0, 0)
        export_layout.setSpacing(8)
        self.export_dir_label = ElidedLabel("", 9, False, TEXT_MUTED)
        export_layout.addWidget(self.export_dir_label, 1)
        pick_button = outline_button("选择", FluentIcon.FOLDER)
        pick_button.clicked.connect(self.choose_export_dir)
        export_layout.addWidget(pick_button)
        open_button = outline_button("打开", FluentIcon.FOLDER)
        open_button.clicked.connect(self.open_export_dir)
        export_layout.addWidget(open_button)
        default_button = outline_button("默认", FluentIcon.SYNC)
        default_button.setToolTip("恢复为系统「下载」目录（位置从注册表读取）")
        default_button.clicked.connect(self.reset_export_dir)
        export_layout.addWidget(default_button)
        display_card.layout.addWidget(self._row(
            "导出目录", "默认跟随系统「下载」目录（位置从注册表读取，可被改到其他盘）",
            export_row))
        self.theme_combo = ComboBox()
        self.theme_combo.setFont(app_font(10))
        self.theme_combo.setFixedHeight(34)
        self.theme_combo.setMinimumWidth(140)
        self.theme_combo.addItems([label for _key, label in self.THEMES])
        self.theme_combo.currentIndexChanged.connect(self.change_theme)
        display_card.layout.addWidget(self._row("主题", "极光渐变底色在浅色/深色下的表现",
                                                self.theme_combo))
        self.column.add(display_card)

        self.column.add(self._section_title("关于"))
        about_card = GlassCard(radius=20, padding=18)
        about_card.layout.addWidget(make_label(f"作业统计 Windows 客户端 v{APP_VERSION}", 10, True,
                                               TEXT_PRIMARY))
        about_label = make_label(
            f"数据目录：{ctx.data_dir}\n与 Android 端共用同一套接口与二维码格式。",
            9, False, TEXT_SECONDARY)
        about_label.setWordWrap(True)
        about_card.layout.addWidget(about_label)
        docs_row = QHBoxLayout()
        docs_row.addStretch(1)
        self.docs_button = outline_button("服务端文档", FluentIcon.DOCUMENT)
        self.docs_button.clicked.connect(self.open_docs)
        docs_row.addWidget(self.docs_button)
        self.health_button = outline_button("检测服务状态", FluentIcon.HEART)
        self.health_button.clicked.connect(self.open_health)
        docs_row.addWidget(self.health_button)
        about_card.layout.addLayout(docs_row)
        self.column.add(about_card)
        self.column.add(self.saved_label)
        self.column.add_stretch()

    def _section_title(self, text: str) -> QLabel:
        label = make_label(text, 11, True, TEXT_PRIMARY)
        label.setContentsMargins(4, 8, 0, 0)
        return label

    def _row(self, title: str, hint: str, control: QWidget) -> QWidget:
        row = QWidget()
        row.setAttribute(Qt.WA_StyledBackground, False)
        layout = QHBoxLayout(row)
        layout.setContentsMargins(0, 6, 0, 6)
        layout.setSpacing(16)
        text_layout = QVBoxLayout()
        text_layout.setSpacing(2)
        text_layout.addWidget(make_label(title, 10, True, TEXT_PRIMARY))
        hint_label = make_label(hint, 9, False, TEXT_MUTED)
        hint_label.setWordWrap(True)
        text_layout.addWidget(hint_label)
        layout.addLayout(text_layout, 1)
        control.setParent(row)
        if isinstance(control, LineEdit):
            control.setMinimumWidth(280)
        layout.addWidget(control, 0, Qt.AlignVCenter)
        return row

    def on_show(self) -> None:
        self.load_values()

    def load_values(self) -> None:
        settings = self.ctx.settings
        if settings.logged_in:
            name = settings.display_name or "老师"
            self.account_label.setText(f"{name} · {mask_phone(settings.phone)}")
            self.account_hint.setText("已登录，班级与云存储已开启跨设备同步")
            self.login_button.setText("切换账号")
            self.logout_button.setEnabled(True)
        else:
            self.account_label.setText("未登录")
            self.account_hint.setText("登录后可同步班级与作业，并使用云存储空间")
            self.login_button.setText("手机号登录")
            self.logout_button.setEnabled(False)
        self.base_url_edit.setText(settings.base_url)
        for switch, enabled in ((self.auto_sync_switch, settings.auto_sync),
                                (self.auto_upload_switch, settings.auto_upload),
                                (self.scan_sound_switch, settings.scan_sound)):
            was_blocked = switch.blockSignals(True)
            switch.setChecked(enabled)
            switch.blockSignals(was_blocked)
        self.secret_edit.setText(settings.secret)
        self.issuer_edit.setText(settings.issuer)
        self.device_edit.setText(settings.device_name)
        self.export_dir_label.setText(str(settings.export_dir))
        theme_index = next((index for index, (key, _label) in enumerate(self.THEMES)
                            if key == settings.theme), 0)
        self.theme_combo.blockSignals(True)
        self.theme_combo.setCurrentIndex(theme_index)
        self.theme_combo.blockSignals(False)
        self.update_sync_status()

    def update_sync_status(self, pending: int | None = None) -> None:
        settings = self.ctx.settings
        if pending is None:
            pending = self.ctx.repo.pending_count()
        last = settings.last_sync_at
        text = "尚未同步" if not last else f"上次同步：{format_datetime(last)}"
        self.sync_status.setText(f"{text} · 待同步 {pending} 条")
        self.sync_button.setEnabled(settings.logged_in)

    def _saved(self, text: str = "已保存") -> None:
        self.saved_label.setText(text)
        self.schedule(2200, lambda: self.saved_label.setText(""))

    def save_base_url(self) -> None:
        self.ctx.settings.base_url = self.base_url_edit.text()
        self._saved("云端地址已保存")

    def save_secret(self) -> None:
        self.ctx.settings.secret = self.secret_edit.text()
        self._saved("二维码密钥已保存")

    def save_issuer(self) -> None:
        self.ctx.settings.issuer = self.issuer_edit.text()
        self._saved("机构标识已保存")

    def save_device_name(self) -> None:
        self.ctx.settings.device_name = self.device_edit.text()
        self.device_edit.setText(self.ctx.settings.device_name)
        self._saved("设备名称已保存")

    def reset_secret(self) -> None:
        self.secret_edit.setText("")
        self.ctx.settings.secret = ""
        self._saved("已恢复默认口令")
        self.toast("二维码密钥已恢复为默认口令")

    def toggle_auto_sync(self, checked: bool) -> None:
        self.ctx.settings.auto_sync = bool(checked)

    def toggle_auto_upload(self, checked: bool) -> None:
        self.ctx.settings.auto_upload = bool(checked)

    def toggle_scan_sound(self, checked: bool) -> None:
        self.ctx.settings.scan_sound = bool(checked)

    def change_theme(self, index: int) -> None:
        key = self.THEMES[index][0]
        self.ctx.settings.theme = key
        self.window_ref.apply_theme(key)

    def choose_export_dir(self) -> None:
        directory = QFileDialog.getExistingDirectory(self.window_ref, "选择导出目录",
                                                    str(self.ctx.settings.export_dir))
        if not directory:
            return
        self.ctx.settings.export_dir = directory
        self.export_dir_label.setText(directory)
        self._saved("导出目录已保存")

    def open_export_dir(self) -> None:
        path = Path(self.ctx.settings.export_dir)
        path.mkdir(parents=True, exist_ok=True)
        QDesktopServices.openUrl(QUrl.fromLocalFile(str(path)))

    def reset_export_dir(self) -> None:
        """清掉自定义路径，回到系统「下载」目录（每次读取注册表，跟随用户重定向）。"""
        self.ctx.settings.set("export_dir", "")
        self.export_dir_label.setText(str(self.ctx.settings.export_dir))
        self._saved("已恢复默认下载目录")

    def show_login(self) -> None:
        self.window_ref.show_login()

    def logout(self) -> None:
        if not confirm(self.window_ref, "退出登录",
                       "退出后需要重新登录才能同步，本机数据不会删除。"):
            return
        self.ctx.sync.logout()
        self.window_ref.refresh_account_status()
        self.toast("已退出登录")

    def test_connection(self) -> None:
        self.test_button.setEnabled(False)
        self.test_button.setText("检测中…")

        def work():
            return self.ctx.api.health()

        def done(result):
            self.test_button.setEnabled(True)
            self.test_button.setText("检测连接")
            if result.get("ok"):
                self.toast("连接正常")
            else:
                self.toast("服务器返回异常状态", "warning")

        def failed(error):
            self.test_button.setEnabled(True)
            self.test_button.setText("检测连接")
            show_error(self.window_ref, str(error))

        run_async(work, done, failed, self)

    def sync_now(self) -> None:
        if not self.ctx.settings.logged_in:
            self.toast("请先登录云账号", "warning")
            return
        self.start_busy("正在同步…")

        def done(result):
            self.stop_busy()
            self.toast(f"同步完成：上传 {result.uploaded} 条，下载 {result.downloaded} 条")
            self.update_sync_status()

        def failed(error):
            self.stop_busy()
            self.toast(f"同步失败：{error}", "error")
            self.update_sync_status()

        run_async(lambda: self.ctx.sync.sync(), done, failed, self)

    def open_docs(self) -> None:
        """本地离线文档，避免点了只跳健康检查接口。"""
        from app.core.paths import resource_path

        doc = resource_path("docs", "server-docs.html")
        if not doc.is_file():
            self.toast("未找到本地文档 docs/server-docs.html", "warning")
            return
        if not QDesktopServices.openUrl(QUrl.fromLocalFile(str(doc))):
            self.toast("系统没有可用的浏览器打开文档", "warning")

    def open_health(self) -> None:
        from qfluentwidgets import MessageBox

        self.start_busy("正在检查服务状态…")

        def done(result):
            self.stop_busy()
            ok = bool(result.get("ok"))
            lines = [
                f"接口地址：{self.ctx.settings.base_url}",
                f"数据库：{'正常' if result.get('db') else '异常'}",
                f"Redis：{'正常' if result.get('redis') else '未连接'}",
                f"短信登录：{'已配置' if result.get('smsConfigured') else '未配置'}",
                f"号码认证：{'已配置' if result.get('pnvsConfigured') else '未配置'}",
            ]
            if result.get("ts"):
                lines.append(f"服务器时间戳：{result['ts']}")
            box = MessageBox("服务状态" if ok else "服务状态异常", "\n".join(lines),
                             self.window_ref)
            box.yesButton.setText("关闭")
            box.cancelButton.hide()
            box.exec()

        def failed(error):
            self.stop_busy()
            show_error(self.window_ref, str(error))

        run_async(lambda: self.ctx.api.health(), done, failed, self)


def default_secret() -> str:
    return DEFAULT_QR_SECRET
