from __future__ import annotations

from dataclasses import dataclass
from typing import Callable, Iterable, Optional, Sequence

from PyQt5.QtCore import QEasingCurve, QPropertyAnimation, QRectF, Qt
from PyQt5.QtGui import QBrush, QColor, QPainter, QPainterPath
from PyQt5.QtWidgets import (
    QCheckBox,
    QComboBox,
    QGraphicsOpacityEffect,
    QHeaderView,
    QLabel,
    QLineEdit,
    QTableWidgetItem,
    QVBoxLayout,
    QWidget,
)

from qfluentwidgets import (
    IndeterminateProgressRing,
    InfoBar,
    InfoBarPosition,
    LineEdit,
    MessageBox,
    MessageBoxBase,
    TableWidget,
)

from app.core.models import Student
from app.core.textsearch import rank
from app.ui.theme import SUCCESS, TEXT_MUTED, TEXT_PRIMARY, TEXT_SECONDARY, app_font


def toast(window: QWidget, message: str, kind: str = "success") -> None:
    """右上角短提示；文案与 Android 端保持一致。"""
    if not message:
        return
    parent = window
    kwargs = dict(content=message, title="", orient=Qt.Horizontal, isClosable=True,
                  duration=2600, position=InfoBarPosition.TOP_RIGHT, parent=parent)
    method = {"success": InfoBar.success, "warning": InfoBar.warning,
              "error": InfoBar.error, "info": InfoBar.info}.get(kind, InfoBar.info)
    method(**kwargs)


def show_error(window: QWidget, message: str) -> None:
    message = str(message or "未知错误")
    toast(window, message, "error")


def confirm(window: QWidget, title: str, content: str, yes: str = "确定",
            cancel: str = "取消") -> bool:
    box = MessageBox(title, content, window)
    box.yesButton.setText(yes)
    box.cancelButton.setText(cancel)
    return bool(box.exec())


@dataclass
class Field:
    key: str
    label: str
    value: str = ""
    placeholder: str = ""
    password: bool = False
    options: Optional[Sequence[str]] = None
    editable: bool = False
    readonly: bool = False
    digit_only: bool = False


class FormDialog(MessageBoxBase):
    """通用表单对话框；校验失败时保持打开并显示原因。"""

    def __init__(self, parent: QWidget, title: str, fields: Sequence[Field],
                 description: str = "", yes_text: str = "保存",
                 validator: Optional[Callable[[dict], Optional[str]]] = None):
        super().__init__(parent)
        self.fields = list(fields)
        self.controls: dict[str, QWidget] = {}
        self.validator = validator
        self.yesButton.setText(yes_text)
        self.cancelButton.setText("取消")
        self._build(title, description)

    def _build(self, title: str, description: str) -> None:
        title_label = QLabel(title)
        title_label.setFont(app_font(13, True))
        title_label.setStyleSheet(f"color: {TEXT_PRIMARY.name()}; background: transparent;")
        self.viewLayout.addWidget(title_label)
        if description:
            desc = QLabel(description)
            desc.setFont(app_font(9))
            desc.setWordWrap(True)
            desc.setStyleSheet(f"color: {TEXT_SECONDARY.name()}; background: transparent;")
            self.viewLayout.addWidget(desc)
        for field in self.fields:
            wrapper = QWidget()
            layout = QVBoxLayout(wrapper)
            layout.setContentsMargins(0, 0, 0, 0)
            layout.setSpacing(6)
            label = QLabel(field.label)
            label.setFont(app_font(9, True))
            label.setStyleSheet(f"color: {TEXT_SECONDARY.name()}; background: transparent;")
            layout.addWidget(label)
            if field.options is not None:
                control = QComboBox()
                control.setEditable(field.editable)
                control.addItems(list(field.options))
                control.setFont(app_font(10))
                control.setFixedHeight(36)
                if field.value:
                    control.setCurrentText(field.value)
                elif field.options:
                    control.setCurrentIndex(0)
            else:
                control = LineEdit()
                control.setFont(app_font(10))
                control.setPlaceholderText(field.placeholder)
                control.setText(field.value)
                control.setClearButtonEnabled(True)
                control.setFixedHeight(36)
                control.setReadOnly(field.readonly)
                if field.password:
                    control.setEchoMode(QLineEdit.Password)
                if field.digit_only:
                    control.setInputMethodHints(Qt.ImhDigitsOnly)
            layout.addWidget(control)
            self.controls[field.key] = control
            self.viewLayout.addWidget(wrapper)
        self.error_label = QLabel("")
        self.error_label.setFont(app_font(9))
        self.error_label.setWordWrap(True)
        self.error_label.setStyleSheet("color: #C62828; background: transparent;")
        self.error_label.hide()
        self.viewLayout.addWidget(self.error_label)
        self.viewLayout.addStretch(1)
        self.widget.setMinimumWidth(420)
        first = next(iter(self.controls.values()), None)
        if isinstance(first, QLineEdit):
            first.setFocus()

    def values(self) -> dict:
        result = {}
        for field in self.fields:
            control = self.controls[field.key]
            if isinstance(control, QComboBox):
                result[field.key] = control.currentText().strip()
            else:
                result[field.key] = control.text().strip()
        return result

    def set_error(self, message: str) -> None:
        if message:
            self.error_label.setText(message)
            self.error_label.show()
        else:
            self.error_label.hide()

    def validate(self) -> bool:  # noqa: N802 (qfluentwidgets 钩子)
        if self.validator is not None:
            error = self.validator(self.values())
            if error:
                self.set_error(error)
                return False
        self.set_error("")
        return True


class ChoiceDialog(MessageBoxBase):
    def __init__(self, parent: QWidget, title: str, options: Sequence[str],
                 description: str = "", yes_text: str = "确定"):
        super().__init__(parent)
        self.choice = options[0] if options else ""
        self.yesButton.setText(yes_text)
        self.cancelButton.setText("取消")
        label = QLabel(title)
        label.setFont(app_font(13, True))
        label.setStyleSheet(f"color: {TEXT_PRIMARY.name()}; background: transparent;")
        self.viewLayout.addWidget(label)
        if description:
            hint = QLabel(description)
            hint.setFont(app_font(9))
            hint.setWordWrap(True)
            hint.setStyleSheet(f"color: {TEXT_SECONDARY.name()}; background: transparent;")
            self.viewLayout.addWidget(hint)
        self.combo = QComboBox()
        self.combo.setFont(app_font(10))
        self.combo.setFixedHeight(38)
        self.combo.addItems(list(options))
        self.viewLayout.addWidget(self.combo)
        self.viewLayout.addStretch(1)
        self.widget.setMinimumWidth(420)

    def validate(self) -> bool:  # noqa: N802
        self.choice = self.combo.currentText()
        return True


class CheckListDialog(MessageBoxBase):
    """多选列表，用于导入前的勾选或批量操作。"""

    def __init__(self, parent: QWidget, title: str, options: Sequence[str],
                 description: str = "", yes_text: str = "确定"):
        super().__init__(parent)
        self.yesButton.setText(yes_text)
        self.cancelButton.setText("取消")
        self.checkboxes: list[QCheckBox] = []
        label = QLabel(title)
        label.setFont(app_font(13, True))
        label.setStyleSheet(f"color: {TEXT_PRIMARY.name()}; background: transparent;")
        self.viewLayout.addWidget(label)
        if description:
            hint = QLabel(description)
            hint.setFont(app_font(9))
            hint.setWordWrap(True)
            hint.setStyleSheet(f"color: {TEXT_SECONDARY.name()}; background: transparent;")
            self.viewLayout.addWidget(hint)
        for text in options:
            box = QCheckBox(text)
            box.setFont(app_font(10))
            box.setChecked(True)
            self.checkboxes.append(box)
            self.viewLayout.addWidget(box)
        self.viewLayout.addStretch(1)
        self.widget.setMinimumWidth(460)

    def selected(self) -> list[str]:
        return [box.text() for box in self.checkboxes if box.isChecked()]


class ImportPreviewDialog(MessageBoxBase):
    """导入前预览：学号 / 姓名，最多展示 300 行，避免大名单卡住界面。"""

    MAX_ROWS = 300

    def __init__(self, parent: QWidget, rows: Iterable, note: str = "",
                 yes_text: str = "导入"):
        super().__init__(parent)
        self.rows = list(rows)
        self.yesButton.setText(yes_text)
        self.cancelButton.setText("取消")
        rows = self.rows
        title = QLabel(f"导入预览（{len(rows)} 名学生）")
        title.setFont(app_font(13, True))
        title.setStyleSheet(f"color: {TEXT_PRIMARY.name()}; background: transparent;")
        self.viewLayout.addWidget(title)
        if note:
            hint = QLabel(note)
            hint.setFont(app_font(9))
            hint.setStyleSheet(f"color: {TEXT_MUTED.name()}; background: transparent;")
            self.viewLayout.addWidget(hint)
        table = TableWidget()
        table.setFont(app_font(9))
        table.setColumnCount(3)
        table.setHorizontalHeaderLabels(["序号", "学号", "姓名"])
        table.verticalHeader().hide()
        table.setBorderVisible(True)
        table.setBorderRadius(8)
        table.setEditTriggers(TableWidget.NoEditTriggers)
        table.setRowCount(min(self.MAX_ROWS, len(rows)))
        table.horizontalHeader().setSectionResizeMode(QHeaderView.Stretch)
        for index, row in enumerate(rows[:self.MAX_ROWS]):
            table.setItem(index, 0, QTableWidgetItem(str(index + 1)))
            table.setItem(index, 1, QTableWidgetItem(row.student_no))
            table.setItem(index, 2, QTableWidgetItem(row.name))
        table.setFixedHeight(320)
        self.viewLayout.addWidget(table)
        if len(rows) > self.MAX_ROWS:
            more = QLabel(f"…… 仅展示前 {self.MAX_ROWS} 行，其余同样会导入")
            more.setFont(app_font(9))
            more.setStyleSheet(f"color: {TEXT_MUTED.name()}; background: transparent;")
            self.viewLayout.addWidget(more)
        self.widget.setMinimumWidth(520)


class TextAreaDialog(MessageBoxBase):
    """多行文本输入，用于粘贴表格内容。"""

    def __init__(self, parent: QWidget, title: str, description: str = "",
                 placeholder: str = "", value: str = "", yes_text: str = "解析"):
        super().__init__(parent)
        from qfluentwidgets import TextEdit

        self.yesButton.setText(yes_text)
        self.cancelButton.setText("取消")
        label = QLabel(title)
        label.setFont(app_font(13, True))
        label.setStyleSheet(f"color: {TEXT_PRIMARY.name()}; background: transparent;")
        self.viewLayout.addWidget(label)
        if description:
            hint = QLabel(description)
            hint.setFont(app_font(9))
            hint.setWordWrap(True)
            hint.setStyleSheet(f"color: {TEXT_SECONDARY.name()}; background: transparent;")
            self.viewLayout.addWidget(hint)
        self.edit = TextEdit()
        self.edit.setPlaceholderText(placeholder)
        self.edit.setPlainText(value)
        self.edit.setFont(app_font(10))
        self.edit.setFixedHeight(220)
        self.viewLayout.addWidget(self.edit)
        self.widget.setMinimumWidth(560)

    def text(self) -> str:
        return self.edit.toPlainText()


class StudentSearchDialog(MessageBoxBase):
    """二维码丢了也能录入：按学号、姓名、全拼或首字母挑人。

    老师补录时多半只知道名字，所以这里不要求完整学号：匹配强度最高的那位回车
    即记，记完清空输入，方便一个接一个补录。

    :param students: 候选学生（整班名单）
    :param on_pick: 选中某位学生时调用，返回要展示的提示文案
    :param submitted: 已交学生主键，用于在列表里标出状态
    """

    CONFIRM_SCORE = 76
    MAX_ROWS = 300

    def __init__(self, parent: QWidget, students: Sequence[Student], on_pick,
                 submitted: Iterable[int] = (), title: str = "手输"):
        super().__init__(parent)
        self.students = list(students)
        self.on_pick = on_pick
        self.submitted = set(submitted)
        self.ranked: list[Student] = []
        self.yesButton.setText("完成")
        self.cancelButton.setText("取消")

        heading = QLabel(title)
        heading.setFont(app_font(13, True))
        heading.setStyleSheet(f"color: {TEXT_PRIMARY.name()}; background: transparent;")
        self.viewLayout.addWidget(heading)
        hint = QLabel("输入学号、姓名、全拼或首字母；回车直接记最匹配的那位")
        hint.setFont(app_font(9))
        hint.setWordWrap(True)
        hint.setStyleSheet(f"color: {TEXT_SECONDARY.name()}; background: transparent;")
        self.viewLayout.addWidget(hint)

        self.search = LineEdit()
        self.search.setFont(app_font(10))
        self.search.setPlaceholderText("如：张三 / zhangsan / zs / 01")
        self.search.setClearButtonEnabled(True)
        self.search.setFixedHeight(38)
        self.search.textChanged.connect(self.apply_filter)
        self.search.returnPressed.connect(self.confirm_top)
        self.viewLayout.addWidget(self.search)

        self.feedback_label = QLabel("")
        self.feedback_label.setFont(app_font(9))
        self.feedback_label.setStyleSheet(f"color: {TEXT_SECONDARY.name()};"
                                          " background: transparent;")
        self.viewLayout.addWidget(self.feedback_label)

        self.table = TableWidget()
        self.table.setFont(app_font(10))
        self.table.setColumnCount(3)
        self.table.setHorizontalHeaderLabels(["姓名", "学号", "状态"])
        self.table.verticalHeader().hide()
        self.table.setBorderVisible(True)
        self.table.setBorderRadius(8)
        self.table.setEditTriggers(TableWidget.NoEditTriggers)
        self.table.setSelectionBehavior(TableWidget.SelectRows)
        self.table.setFocusPolicy(Qt.NoFocus)
        self.table.horizontalHeader().setSectionResizeMode(QHeaderView.Stretch)
        self.table.cellClicked.connect(self.on_row_clicked)
        self.table.setFixedHeight(300)
        self.viewLayout.addWidget(self.table)

        self.no_match = QLabel("没有匹配的学生")
        self.no_match.setFont(app_font(9))
        self.no_match.setStyleSheet(f"color: {TEXT_MUTED.name()}; background: transparent;")
        self.no_match.hide()
        self.viewLayout.addWidget(self.no_match)
        self.viewLayout.addStretch(1)
        self.widget.setMinimumWidth(520)

        self.apply_filter("")
        self.search.setFocus()

    def apply_filter(self, text: str = "") -> None:
        query = (text or "").strip()
        scored = [(rank(student.name, student.student_no, query), student)
                  for student in self.students]
        # 同分时按座位号保持名单顺序
        scored = sorted((item for item in scored if item[0] > 0),
                        key=lambda item: (-item[0], item[1].seat_no, item[1].student_no))
        self.ranked = [student for _score, student in scored]
        self.render()

    def render(self) -> None:
        rows = self.ranked[:self.MAX_ROWS]
        self.table.setRowCount(len(rows))
        for row, student in enumerate(rows):
            self.table.setItem(row, 0, self._text(student.name or ""))
            self.table.setItem(row, 1, self._text(student.student_no or ""))
            done = student.id in self.submitted
            state = self._text("已交" if done else "未交", 9, True,
                               SUCCESS if done else TEXT_MUTED)
            self.table.setItem(row, 2, state)
        empty = not rows
        self.table.setVisible(not empty)
        self.no_match.setVisible(empty)
        self.feedback_label.setText(self.summary())

    def summary(self) -> str:
        return f"已交 {len(self.submitted)} / {len(self.students)} 人"

    @staticmethod
    def _text(text: str, size: int = 10, bold: bool = False,
              color: QColor = TEXT_PRIMARY) -> QTableWidgetItem:
        item = QTableWidgetItem(text)
        item.setFont(app_font(size, bold))
        item.setForeground(QBrush(color))
        item.setTextAlignment(Qt.AlignCenter)
        return item

    def on_row_clicked(self, row: int, _column: int) -> None:
        if 0 <= row < len(self.ranked):
            self.pick(self.ranked[row])

    def confirm_top(self) -> None:
        if not self.ranked:
            return
        top = self.ranked[0]
        score = rank(top.name, top.student_no, self.search.text())
        if len(self.ranked) == 1 or score >= self.CONFIRM_SCORE:
            self.pick(top)

    def pick(self, student: Student) -> None:
        message = self.on_pick(student)
        self.submitted.add(student.id)
        self.search.blockSignals(True)
        self.search.clear()
        self.search.blockSignals(False)
        self.apply_filter("")
        self.feedback_label.setText(f"{message} · {self.summary()}" if message else
                                    self.summary())


class BusyOverlay(QWidget):
    """页面内的忙碌提示：半透明遮罩 + 环形进度 + 文案，不阻塞事件循环。"""

    def __init__(self, parent: QWidget):
        super().__init__(parent)
        self.setAttribute(Qt.WA_TransparentForMouseEvents, False)
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.ring = IndeterminateProgressRing(self)
        self.ring.setFixedSize(34, 34)
        self.label = QLabel("加载中…", self)
        self.label.setFont(app_font(10, True))
        self.label.setAlignment(Qt.AlignCenter)
        self.label.setStyleSheet(f"color: {TEXT_PRIMARY.name()}; background: transparent;")
        self._effect = QGraphicsOpacityEffect(self)
        self._effect.setOpacity(0.0)
        self.setGraphicsEffect(self._effect)
        self._fade = QPropertyAnimation(self._effect, b"opacity", self)
        self._fade.setDuration(150)
        self._fade.setEasingCurve(QEasingCurve.OutCubic)
        self._fade.finished.connect(self._on_fade_finished)
        self._hiding = False
        self.hide()

    def start(self, text: str = "加载中…") -> None:
        self._hiding = False
        self.label.setText(text)
        self.raise_()
        self.show()
        self.ring.start()
        self._reposition()
        self._fade.stop()
        self._fade.setStartValue(self._effect.opacity())
        self._fade.setEndValue(1.0)
        self._fade.start()

    def stop(self) -> None:
        if not self.isVisible():
            self.ring.stop()
            return
        self._hiding = True
        self._fade.stop()
        self._fade.setStartValue(self._effect.opacity())
        self._fade.setEndValue(0.0)
        self._fade.start()

    def _on_fade_finished(self) -> None:
        if self._hiding:
            self._hiding = False
            self.ring.stop()
            self.hide()

    def _reposition(self) -> None:
        parent = self.parentWidget()
        if parent is None:
            return
        self.setGeometry(parent.rect())
        card_width = 220
        card_height = 120
        left = (self.width() - card_width) // 2
        top = (self.height() - card_height) // 2
        self.ring.move(left + (card_width - 34) // 2, top + 18)
        self.label.setGeometry(left, top + 62, card_width, 24)

    def resizeEvent(self, event) -> None:  # noqa: N802
        super().resizeEvent(event)
        self._reposition()

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        painter.fillRect(self.rect(), QColor(246, 248, 254, 140))
        card_width = 220
        card_height = 120
        rect = QRectF((self.width() - card_width) / 2, (self.height() - card_height) / 2,
                      card_width, card_height)
        path = QPainterPath()
        path.addRoundedRect(rect, 18, 18)
        painter.fillPath(path, QColor(255, 255, 255, 240))
        painter.setPen(QColor(47, 107, 255, 40))
        painter.drawPath(path)
