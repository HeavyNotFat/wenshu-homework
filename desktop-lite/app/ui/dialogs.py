from __future__ import annotations

import re
from typing import Callable, Optional

from PyQt5.QtCore import QPoint, QRectF, QSize, Qt, QTimer
from PyQt5.QtGui import QColor, QLinearGradient, QPainter, QPainterPath, QPen
from PyQt5.QtWidgets import (
    QDialog,
    QHBoxLayout,
    QLabel,
    QListWidget,
    QListWidgetItem,
    QPushButton,
    QSizePolicy,
    QVBoxLayout,
    QWidget,
)

from app.const import DEFAULT_SUBJECTS
from app.core import textsearch
from app.core.api import ApiError
from app.core.models import Student
from app.ui.style import CONTROL_HEIGHT, STUDENT_LIST_QSS, placeholder_color
from app.ui.widgets import (
    GLYPH_CLOSE,
    GLYPH_PERSON,
    Select,
    glyph_icon,
    icon_button,
    line_edit,
    make_label,
    push_button,
    set_label_color,
)
from app.ui.theme import (
    ACCENT,
    DANGER,
    TEXT_MUTED,
    TEXT_PRIMARY,
    TEXT_SECONDARY,
    WARNING,
    title_font,
    with_alpha,
)

PHONE_PATTERN = r"^1[3-9]\d{9}$"
DIALOG_WIDTH = 468


class GlassDialog(QDialog):
    """深色玻璃对话框：无边框、可拖动、Esc 关闭，与全屏悬浮层同一套视觉。"""

    def __init__(self, parent: QWidget | None = None, width: int = DIALOG_WIDTH,
                 closable: bool = True):
        super().__init__(parent)
        self.setWindowFlags(Qt.Dialog | Qt.FramelessWindowHint)
        self.setAttribute(Qt.WA_TranslucentBackground, True)
        self.setModal(True)
        self._drag_origin: Optional[QPoint] = None
        self._closable = closable
        self.body = QVBoxLayout(self)
        self.body.setContentsMargins(26, 22, 26, 20)
        self.body.setSpacing(12)
        self.setMinimumWidth(width)
        self.setMaximumWidth(width)

    def add_title(self, title: str, subtitle: str = "") -> None:
        row = QHBoxLayout()
        row.setContentsMargins(0, 0, 0, 0)
        row.setSpacing(10)
        text = QVBoxLayout()
        text.setContentsMargins(0, 0, 0, 0)
        text.setSpacing(4)
        title_label = make_label(title, 15, True, TEXT_PRIMARY)
        title_label.setFont(title_font(16))
        text.addWidget(title_label)
        if subtitle:
            hint = make_label(subtitle, 9, False, TEXT_SECONDARY)
            hint.setWordWrap(True)
            text.addWidget(hint)
        row.addLayout(text, 1)
        if self._closable:
            close = icon_button(GLYPH_CLOSE, "关闭", 30, self)
            close.clicked.connect(self.reject)
            row.addWidget(close, 0, Qt.AlignTop)
        self.body.addLayout(row)

    def add_field(self, label: str, control: QWidget) -> None:
        wrapper = QVBoxLayout()
        wrapper.setContentsMargins(0, 0, 0, 0)
        wrapper.setSpacing(6)
        caption = make_label(label, 9, True, TEXT_SECONDARY)
        wrapper.addWidget(caption)
        wrapper.addWidget(control)
        self.body.addLayout(wrapper)

    def add_note(self, text: str = "", color: QColor = TEXT_MUTED) -> QLabel:
        label = make_label(text, 9, False, color)
        label.setWordWrap(True)
        label.setSizePolicy(QSizePolicy.Preferred, QSizePolicy.Fixed)
        label.setVisible(bool(text))
        self.body.addWidget(label)
        return label

    def add_buttons(self, primary_text: str, on_primary: Callable[[], None],
                    cancel_text: str = "取消", danger: bool = False) -> QPushButton:
        row = QHBoxLayout()
        row.setContentsMargins(0, 4, 0, 0)
        row.setSpacing(10)
        row.addStretch(1)
        cancel = push_button(cancel_text, "ghost", height=CONTROL_HEIGHT + 2, parent=self)
        cancel.clicked.connect(self.reject)
        row.addWidget(cancel)
        primary = push_button(primary_text, "danger" if danger else "primary",
                             height=CONTROL_HEIGHT + 2, min_width=132, parent=self)
        primary.clicked.connect(on_primary)
        primary.setDefault(True)
        row.addWidget(primary)
        self.body.addLayout(row)
        return primary

    def set_busy(self, button: QPushButton, busy: bool, text: str = "",
                 idle_text: str = "") -> None:
        button.setEnabled(not busy)
        if busy:
            button.setText(text)
        elif idle_text:
            button.setText(idle_text)

    def showEvent(self, event) -> None:  # noqa: N802
        super().showEvent(event)
        self.adjustSize()
        parent = self.parentWidget()
        anchor = parent.frameGeometry() if parent is not None else None
        screen = self.screen()
        if anchor is not None and anchor.isValid():
            center = anchor.center()
        elif screen is not None:
            center = screen.availableGeometry().center()
        else:
            return
        geometry = self.frameGeometry()
        geometry.moveCenter(center)
        self.move(geometry.topLeft())

    def mousePressEvent(self, event) -> None:  # noqa: N802
        if event.button() == Qt.LeftButton:
            self._drag_origin = event.globalPos() - self.frameGeometry().topLeft()
        super().mousePressEvent(event)

    def mouseMoveEvent(self, event) -> None:  # noqa: N802
        if self._drag_origin is not None and event.buttons() & Qt.LeftButton:
            self.move(event.globalPos() - self._drag_origin)
        super().mouseMoveEvent(event)

    def mouseReleaseEvent(self, event) -> None:  # noqa: N802
        self._drag_origin = None
        super().mouseReleaseEvent(event)

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        rect = QRectF(self.rect()).adjusted(1, 1, -1, -1)
        path = QPainterPath()
        path.addRoundedRect(rect, 22, 22)
        gradient = QLinearGradient(rect.topLeft(), rect.bottomLeft())
        gradient.setColorAt(0.0, QColor(30, 38, 50, 248))
        gradient.setColorAt(1.0, QColor(14, 19, 26, 250))
        painter.fillPath(path, gradient)
        painter.setPen(QPen(QColor(255, 255, 255, 42), 1.2))
        painter.drawPath(path)


class LoginDialog(GlassDialog):
    """手机号 + 短信验证码；验证码发送后按服务端冷却时间倒计时。"""

    def __init__(self, parent: QWidget, ctx):
        super().__init__(parent)
        self.ctx = ctx
        self._countdown = 0
        self._timer = QTimer(self)
        self._timer.setInterval(1000)
        self._timer.timeout.connect(self._tick)
        self.add_title("登录文枢账号", "登录后可以和手机端共用班级名单与云空间。")
        self.phone_edit = line_edit("手机号", parent=self)
        # 留长一点：从通讯录粘贴来的号码常带空格、短横线或 +86，提交前统一抽数字
        self.phone_edit.setMaxLength(18)
        self.phone_edit.setInputMethodHints(Qt.ImhDigitsOnly)
        self.add_field("手机号", self.phone_edit)

        code_row = QHBoxLayout()
        code_row.setContentsMargins(0, 0, 0, 0)
        code_row.setSpacing(10)
        self.code_edit = line_edit("6 位验证码", parent=self)
        self.code_edit.setMaxLength(6)
        self.code_edit.setInputMethodHints(Qt.ImhDigitsOnly)
        code_row.addWidget(self.code_edit, 1)
        self.send_button = push_button("获取验证码", "ghost", height=CONTROL_HEIGHT,
                                       min_width=124, parent=self)
        self.send_button.clicked.connect(self.send_code)
        code_row.addWidget(self.send_button)
        wrapper = QWidget(self)
        wrapper.setLayout(code_row)
        self.add_field("验证码", wrapper)

        self.message = self.add_note("", TEXT_MUTED)
        self.primary = self.add_buttons("登录 / 注册", self.submit)
        self.primary.setIcon(glyph_icon(GLYPH_PERSON, QColor("#FFFFFF"), 17))
        self.primary.setIconSize(QSize(17, 17))
        self.phone_edit.returnPressed.connect(lambda: self.code_edit.setFocus())
        self.code_edit.returnPressed.connect(self.submit)
        settings = ctx.settings
        if settings.phone:
            self.phone_edit.setText(settings.phone)
        if self.phone_edit.text():
            self.code_edit.setFocus()
        else:
            self.phone_edit.setFocus()

    def _phone(self) -> str:
        digits = re.sub(r"[^0-9]", "", self.phone_edit.text())
        if digits.startswith("86") and len(digits) == 13:
            digits = digits[2:]
        return digits

    def _set_message(self, text: str, color: QColor = TEXT_MUTED) -> None:
        self.message.setText(text)
        self.message.setVisible(bool(text))
        set_label_color(self.message, color)

    def send_code(self) -> None:
        phone = self._phone()
        if re.match(PHONE_PATTERN, phone) is None:
            self._set_message("请输入正确的手机号", DANGER)
            return
        if self._countdown > 0:
            return
        self.send_button.setEnabled(False)
        self.send_button.setText("发送中…")
        from app.ui.tasks import run_async

        def done(response):
            cooldown = max(30, int((response or {}).get("cooldown") or 60))
            self._countdown = cooldown
            self.send_button.setText(f"{cooldown} 秒后重发")
            self._timer.start()
            self._set_message("验证码已发送", TEXT_SECONDARY)
            self.code_edit.setFocus()

        def failed(error):
            self.send_button.setEnabled(True)
            self.send_button.setText("获取验证码")
            self._set_message(str(error), DANGER)

        run_async(lambda: self.ctx.api.sms_send(phone), done, failed, self)

    def _tick(self) -> None:
        self._countdown -= 1
        if self._countdown <= 0:
            self._timer.stop()
            self.send_button.setEnabled(True)
            self.send_button.setText("获取验证码")
            return
        self.send_button.setText(f"{self._countdown} 秒后重发")

    def submit(self) -> None:
        phone = self._phone()
        if re.match(PHONE_PATTERN, phone) is None:
            self._set_message("请输入正确的手机号", DANGER)
            return
        code = re.sub(r"[^0-9]", "", self.code_edit.text())
        if len(code) != 6:
            self._set_message("请输入 6 位验证码", DANGER)
            return
        self.set_busy(self.primary, True, "正在登录…")
        self._set_message("正在验证…", TEXT_SECONDARY)
        from app.ui.tasks import run_async

        def done(name):
            self._timer.stop()
            self._display_name = name or ""
            self.accept()

        def failed(error):
            self.primary.setEnabled(True)
            self.primary.setText("登录 / 注册")
            message = str(error) if isinstance(error, ApiError) else "网络异常，请稍后重试"
            self._set_message(message, DANGER)

        run_async(lambda: self.ctx.sync.login(phone, code), done, failed, self)

    @property
    def display_name(self) -> str:
        return getattr(self, "_display_name", "")


class NewHomeworkItemDialog(GlassDialog):
    """新建作业项：名字会复用成一项，本次内容只描述今天布置了什么。"""

    def __init__(self, parent: QWidget, ctx, default_class: str = ""):
        super().__init__(parent)
        self.ctx = ctx
        self.class_rows = ctx.repo.class_summaries()
        self.add_title("新建作业项", "同名作业项会归到一项下，每次布置占统计表一列。")

        self.class_select = Select(self)
        self.class_select.setEditable(True)
        self.class_select.setInsertPolicy(Select.NoInsert)
        for row in self.class_rows:
            self.class_select.addItem(row.name, row.student_count)
        self.class_select.setCurrentIndex(-1)
        self.class_select.lineEdit().setPlaceholderText("选择班级，或输入新班级名称")
        self.class_select.lineEdit().setStyleSheet("background: transparent; border: none;")
        placeholder_color(self.class_select.lineEdit())
        self.class_select.currentIndexChanged.connect(self._on_class_changed)
        self.class_select.editTextChanged.connect(lambda _text: self._refresh_roster_hint())
        self.add_field("班级", self.class_select)

        self.title_edit = line_edit("如：数学大本", parent=self)
        self.add_field("作业项名称", self.title_edit)

        self.subject_select = Select(self)
        self.subject_select.setEditable(True)
        self.subject_select.setInsertPolicy(Select.NoInsert)
        self.subject_select.addItems(DEFAULT_SUBJECTS)
        self.subject_select.setCurrentText(DEFAULT_SUBJECTS[0])
        self.subject_select.lineEdit().setStyleSheet("background: transparent; border: none;")
        self.add_field("学科（可选）", self.subject_select)

        self.note_edit = line_edit("本次内容（可留空），如 P110", parent=self)
        self.add_field("本次内容", self.note_edit)

        self.roster_hint = self.add_note("", TEXT_MUTED)
        self.primary = self.add_buttons("创建并开始扫码", self.submit, danger=False)
        if default_class:
            self.class_select.setCurrentText(default_class)
        self._refresh_roster_hint()
        self.title_edit.setFocus()

    def _on_class_changed(self, _index: int) -> None:
        self._refresh_roster_hint()

    def _refresh_roster_hint(self) -> None:
        name = self.class_select.currentText().strip()
        row = next((item for item in self.class_rows if item.name == name), None)
        if row is None:
            self.roster_hint.setText("新班级会先建好，名单可以稍后从手机端同步，"
                                     "扫码时也能直接补录。")
            set_label_color(self.roster_hint, TEXT_MUTED)
            return
        if row.student_count:
            self.roster_hint.setText(f"{row.name} 已有 {row.student_count} 名学生，"
                                     f"{row.homework_count} 次历史布置。")
            set_label_color(self.roster_hint, TEXT_MUTED)
            return
        self.roster_hint.setText(f"{row.name} 还没有学生名单，扫码遇到新学号会提示补录姓名。")
        set_label_color(self.roster_hint, with_alpha(ACCENT, 220))

    def values(self) -> dict:
        return {
            "class_name": self.class_select.currentText().strip(),
            "title": self.title_edit.text().strip(),
            "subject": self.subject_select.currentText().strip(),
            "note": self.note_edit.text().strip(),
        }

    def submit(self) -> None:
        values = self.values()
        if not values["class_name"]:
            self.roster_hint.setText("请选择或输入班级名称")
            set_label_color(self.roster_hint, DANGER)
            self.class_select.setFocus()
            return
        if not values["title"]:
            self.roster_hint.setText("请填写作业项名称")
            set_label_color(self.roster_hint, DANGER)
            self.title_edit.setFocus()
            return
        self.accept()


class TextPromptDialog(GlassDialog):
    """单行输入：本次内容、加一天、重命名共用这一个框。"""

    def __init__(self, parent: QWidget, title: str, subtitle: str = "", value: str = "",
                 placeholder: str = "", required: bool = False,
                 confirm_text: str = "保存"):
        super().__init__(parent, width=420)
        self._required = required
        self.add_title(title, subtitle)
        self.edit = line_edit(placeholder, parent=self)
        self.edit.setText(value)
        self.body.addWidget(self.edit)
        self.message = self.add_note("", TEXT_MUTED)
        self.primary = self.add_buttons(confirm_text, self.submit)
        self.edit.returnPressed.connect(self.submit)
        self.edit.setFocus()
        self.edit.selectAll()

    @property
    def value(self) -> str:
        return self.edit.text().strip()

    def submit(self) -> None:
        if self._required and not self.value:
            self._set_message("不能为空", DANGER)
            self.edit.setFocus()
            return
        self.accept()

    def _set_message(self, text: str, color: QColor = TEXT_MUTED) -> None:
        self.message.setText(text)
        self.message.setVisible(bool(text))
        set_label_color(self.message, color)


class ScanInputDialog(GlassDialog):
    """二维码丢了时的手输通道：学号、姓名、全拼、首字母都能命中。"""

    LIST_HEIGHT = 264
    ENTER_THRESHOLD = 76

    def __init__(self, parent: QWidget, students: list[Student],
                 on_record: Callable[[Student], tuple[bool, str]],
                 submitted_ids: Optional[set[int]] = None, target_text: str = ""):
        super().__init__(parent, width=520)
        self._students = list(students)
        self._on_record = on_record
        self._submitted = set(submitted_ids or ())
        self._picked = 0
        self.add_title("手输记录", target_text or "输入学号、姓名、全拼或首字母，回车记最高分那位。")

        self.search = line_edit("学号 / 姓名 / 全拼 / 首字母", parent=self)
        self.body.addWidget(self.search)

        self.result_list = QListWidget(self)
        self.result_list.setStyleSheet(STUDENT_LIST_QSS)
        self.result_list.setFixedHeight(self.LIST_HEIGHT)
        self.result_list.setFocusPolicy(Qt.NoFocus)
        self.body.addWidget(self.result_list)

        self.message = self.add_note("", TEXT_MUTED)
        footer = QHBoxLayout()
        footer.setContentsMargins(0, 2, 0, 0)
        footer.setSpacing(10)
        self.counter = make_label("", 9, False, TEXT_MUTED)
        footer.addWidget(self.counter)
        footer.addStretch(1)
        done = push_button("完成", "primary", height=CONTROL_HEIGHT, min_width=96, parent=self)
        done.clicked.connect(self.accept)
        footer.addWidget(done)
        self.body.addLayout(footer)

        self.search.textChanged.connect(lambda _text: self._refresh())
        self.search.returnPressed.connect(self._pick_top)
        self.result_list.itemClicked.connect(self._record_item)
        self.result_list.itemActivated.connect(self._record_item)
        self._refresh()
        self.search.setFocus()

    def _refresh(self) -> None:
        query = self.search.text()
        ranked = [(textsearch.rank(student.name, student.student_no, query), student)
                  for student in self._students]
        ranked = [(score, student) for score, student in ranked if score > 0]
        ranked.sort(key=lambda pair: (-pair[0], pair[1].seat_no, pair[1].student_no))
        self.result_list.clear()
        for score, student in ranked:
            suffix = "　已交" if student.id in self._submitted else ""
            entry = QListWidgetItem(f"{student.name}　{student.student_no}{suffix}")
            entry.setData(Qt.UserRole, (student, score))
            entry.setSizeHint(QSize(0, 34))
            if student.id in self._submitted:
                entry.setForeground(QColor(TEXT_MUTED))
            self.result_list.addItem(entry)
        self.counter.setText(f"本次已记 {self._picked} 人" if self._picked else "本次还没记录")
        if ranked:
            self._set_message(f"{len(ranked)} 个候选 · 回车记最高分，或点一行", TEXT_MUTED)
        else:
            self._set_message("没有匹配的学生", with_alpha(DANGER, 220))

    def _set_message(self, text: str, color: QColor = TEXT_MUTED) -> None:
        self.message.setText(text)
        self.message.setVisible(bool(text))
        set_label_color(self.message, color)

    def _pick_top(self) -> None:
        query = self.search.text().strip()
        if not query:
            self._set_message("先输入学号、姓名或拼音", with_alpha(DANGER, 220))
            return
        if not self.result_list.count():
            return
        entry = self.result_list.item(0)
        student, score = entry.data(Qt.UserRole)
        if score < self.ENTER_THRESHOLD and self.result_list.count() > 1:
            self._set_message("匹配不够准，点一行确认", with_alpha(ACCENT, 220))
            return
        self._record(student)

    def _record_item(self, entry: QListWidgetItem) -> None:
        student, _score = entry.data(Qt.UserRole)
        self._record(student)

    def _record(self, student: Student) -> None:
        recorded, message = self._on_record(student)
        if recorded:
            self._submitted.add(student.id)
            self._picked += 1
            self._set_message(f"{message} · 继续输入下一位", ACCENT)
            self.search.clear()
            self.search.setFocus()
            return
        self._set_message(message, with_alpha(WARNING, 230))


class AddStudentDialog(GlassDialog):
    """扫到本班还不存在的学号时补录姓名，避免名单没同步就扫不了。"""

    def __init__(self, parent: QWidget, student_no: str, class_name: str):
        super().__init__(parent)
        self.add_title("补录学生", f"学号 {student_no} 还不在「{class_name}」的名单里。")
        number_label = make_label(student_no, 18, True, TEXT_PRIMARY)
        self.add_field("学号", number_label)
        self.name_edit = line_edit("学生姓名", parent=self)
        self.add_field("姓名", self.name_edit)
        self.message = self.add_note("补录后会把这次扫码记为已交。", TEXT_MUTED)
        self.primary = self.add_buttons("补录并记为已交", self.submit)
        self.name_edit.returnPressed.connect(self.submit)
        self.name_edit.setFocus()

    def submit(self) -> None:
        if not self.name_edit.text().strip():
            self.message.setText("请填写学生姓名")
            set_label_color(self.message, DANGER)
            self.name_edit.setFocus()
            return
        self.accept()

    @property
    def name(self) -> str:
        return self.name_edit.text().strip()


class ConfirmDialog(GlassDialog):
    def __init__(self, parent: QWidget, title: str, message: str,
                 confirm_text: str = "确定", cancel_text: str = "取消",
                 danger: bool = False):
        super().__init__(parent, width=420)
        self.add_title(title)
        hint = make_label(message, 9, False, TEXT_SECONDARY)
        hint.setWordWrap(True)
        self.body.addWidget(hint)
        self.primary = self.add_buttons(confirm_text, self.accept, cancel_text, danger=danger)
