from __future__ import annotations

from PyQt5.QtCore import QTimer
from PyQt5.QtWidgets import QHBoxLayout, QLabel, QWidget

from qfluentwidgets import LineEdit, MessageBoxBase, PushButton

from app.core.api import ApiError
from app.ui.tasks import run_async
from app.ui.theme import DANGER, TEXT_MUTED, TEXT_PRIMARY, TEXT_SECONDARY, app_font

PHONE_PATTERN = r"^1[3-9]\d{9}$"


def mask_phone(phone: str) -> str:
    value = (phone or "").strip()
    if len(value) == 11:
        return f"{value[:3]}****{value[-4:]}"
    return value


class LoginDialog(MessageBoxBase):
    """手机号 + 短信验证码登录；验证码发送后开始 60 秒倒计时。"""

    def __init__(self, parent: QWidget, ctx):
        super().__init__(parent)
        self.ctx = ctx
        self.yesButton.setText("登录 / 注册")
        self.cancelButton.setText("取消")
        self._countdown = 0
        self._timer = QTimer(self)
        self._timer.setInterval(1000)
        self._timer.timeout.connect(self._tick)

        title = QLabel("手机号登录")
        title.setFont(app_font(15, True))
        title.setStyleSheet(f"color: {TEXT_PRIMARY.name()}; background: transparent;")
        self.viewLayout.addWidget(title)
        hint = QLabel("登录后可同步班级与作业，并与手机端共用云存储空间。")
        hint.setFont(app_font(9))
        hint.setWordWrap(True)
        hint.setStyleSheet(f"color: {TEXT_SECONDARY.name()}; background: transparent;")
        self.viewLayout.addWidget(hint)

        self.phone_edit = LineEdit()
        self.phone_edit.setPlaceholderText("手机号")
        self.phone_edit.setMaxLength(11)
        self.phone_edit.setFont(app_font(11))
        self.phone_edit.setFixedHeight(38)
        self.viewLayout.addWidget(self.phone_edit)

        code_row = QHBoxLayout()
        code_row.setSpacing(10)
        self.code_edit = LineEdit()
        self.code_edit.setPlaceholderText("6 位验证码")
        self.code_edit.setMaxLength(6)
        self.code_edit.setFont(app_font(11))
        self.code_edit.setFixedHeight(38)
        code_row.addWidget(self.code_edit, 1)
        self.send_button = PushButton(self)
        self.send_button.setText("获取验证码")
        self.send_button.setMinimumWidth(130)
        self.send_button.setFixedHeight(38)
        self.send_button.clicked.connect(self.send_code)
        code_row.addWidget(self.send_button)
        self.viewLayout.addLayout(code_row)

        self.message = QLabel("")
        self.message.setFont(app_font(9))
        self.message.setWordWrap(True)
        self.message.setStyleSheet(f"color: {TEXT_SECONDARY.name()}; background: transparent;")
        self.viewLayout.addWidget(self.message)
        self.viewLayout.addStretch(1)
        self.widget.setMinimumWidth(440)

        settings = ctx.settings
        if settings.logged_in and settings.phone:
            self.phone_edit.setText(settings.phone)
            self.message.setText(f"已登录：{mask_phone(settings.phone)}，重新验证会切换账号")
            self.message.setStyleSheet(f"color: {TEXT_MUTED.name()}; background: transparent;")
        self.code_edit.setFocus()

    def set_message(self, text: str, error: bool = False) -> None:
        self.message.setText(text)
        color = DANGER if error else TEXT_SECONDARY
        self.message.setStyleSheet(f"color: {color.name()}; background: transparent;")

    def _phone(self) -> str:
        return self.phone_edit.text().strip().replace(" ", "").replace("-", "")

    def send_code(self) -> None:
        import re

        phone = self._phone()
        if re.match(PHONE_PATTERN, phone) is None:
            self.set_message("请输入正确的手机号", True)
            return
        if self._countdown > 0:
            return
        self.send_button.setEnabled(False)
        self.send_button.setText("发送中…")

        def done(_response):
            self.set_message("验证码已发送")
            self._countdown = max(30, int((_response or {}).get("cooldown") or 60))
            self.send_button.setText(f"{self._countdown} 秒后重发")
            self._timer.start()

        def failed(error):
            self.send_button.setEnabled(True)
            self.send_button.setText("获取验证码")
            self.set_message(str(error), True)

        run_async(lambda: self.ctx.api.sms_send(phone), done, failed, self)

    def _tick(self) -> None:
        self._countdown -= 1
        if self._countdown <= 0:
            self._timer.stop()
            self.send_button.setEnabled(True)
            self.send_button.setText("获取验证码")
            return
        self.send_button.setText(f"{self._countdown} 秒后重发")

    def validate(self) -> bool:  # noqa: N802
        import re

        phone = self._phone()
        if re.match(PHONE_PATTERN, phone) is None:
            self.set_message("请输入正确的手机号", True)
            return False
        code = self.code_edit.text().strip()
        if len(code) != 6:
            self.set_message("请输入 6 位验证码", True)
            return False
        self.yesButton.setEnabled(False)
        self.set_message("正在登录…")

        def done(name):
            self._timer.stop()
            self.set_message(f"已登录：{mask_phone(phone)}")
            self._name = name
            self.accept()

        def failed(error):
            self.yesButton.setEnabled(True)
            message = str(error) if isinstance(error, ApiError) else "网络异常，请稍后重试"
            self.set_message(message, True)

        run_async(lambda: self.ctx.sync.login(phone, code), done, failed, self)
        return False

    @property
    def display_name(self) -> str:
        return getattr(self, "_name", "")
