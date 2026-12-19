from __future__ import annotations

from pathlib import Path

from PyQt5.QtCore import QPoint, Qt
from PyQt5.QtWidgets import (
    QAbstractItemView,
    QFileDialog,
    QHBoxLayout,
    QHeaderView,
    QTableWidgetItem,
    QWidget,
)

from qfluentwidgets import (
    Action,
    FluentIcon,
    RoundMenu,
    TableWidget,
)

from app.core import importer
from app.core.models import Student
from app.core.textsearch import matches
from app.ui.base import BasePage
from app.ui.dialogs import (
    Field,
    FormDialog,
    ImportPreviewDialog,
    TextAreaDialog,
    confirm,
    show_error,
)
from app.ui.tasks import run_async
from app.ui.theme import TEXT_MUTED, GlassCard
from app.ui.widgets import (
    EmptyState,
    icon_button,
    make_label,
    primary_button,
    search_box,
)


class StudentsPage(BasePage):
    def __init__(self, ctx, window, class_id: int, parent: QWidget | None = None,
                 auto_import: bool = False):
        entity = ctx.repo.get_class(class_id)
        name = entity.name if entity else "班级"
        super().__init__(ctx, window, "学生名单", f"{name} · 花名册", show_back=True, parent=parent)
        self.class_id = class_id
        self.class_name = name
        self.students: list[Student] = []

        self.import_button = icon_button(FluentIcon.CLOUD_DOWNLOAD, "导入名单")
        self.import_button.clicked.connect(self.show_import_menu)
        self.header.add_action(self.import_button)

        search_row = QHBoxLayout()
        search_row.setContentsMargins(2, 0, 2, 0)
        self.search = search_box("搜索姓名或学号（支持拼音）")
        self.search.textChanged.connect(self._on_search_changed)
        search_row.addWidget(self.search, 1)
        self.count_label = make_label("", 9, False, TEXT_MUTED)
        search_row.addWidget(self.count_label)
        self.column.add_layout(search_row)

        self.table = TableWidget()
        self.table.setColumnCount(4)
        self.table.setHorizontalHeaderLabels(["序号", "学号", "姓名", "座位"])
        self.table.verticalHeader().hide()
        self.table.setBorderVisible(True)
        self.table.setBorderRadius(12)
        self.table.setSelectionBehavior(QAbstractItemView.SelectRows)
        self.table.setSelectionMode(QAbstractItemView.SingleSelection)
        self.table.setEditTriggers(QAbstractItemView.NoEditTriggers)
        self.table.setAlternatingRowColors(False)
        header = self.table.horizontalHeader()
        header.setSectionResizeMode(0, QHeaderView.Fixed)
        header.setSectionResizeMode(1, QHeaderView.Fixed)
        header.setSectionResizeMode(2, QHeaderView.Stretch)
        header.setSectionResizeMode(3, QHeaderView.Fixed)
        self.table.setColumnWidth(0, 70)
        self.table.setColumnWidth(1, 150)
        self.table.setColumnWidth(3, 80)
        self.table.doubleClicked.connect(lambda _index: self.edit_student())
        self.table.setContextMenuPolicy(Qt.CustomContextMenu)
        self.table.customContextMenuRequested.connect(self._show_context_menu)
        self.table.setMinimumHeight(300)
        table_card = GlassCard(radius=20, padding=8)
        table_card.layout.addWidget(self.table, 1)
        self.column.add(table_card, 1)

        self.empty = EmptyState("暂无学生", "可以导入 Excel/CSV 名单，或手动添加", FluentIcon.PEOPLE)
        add_button = primary_button("添加学生", FluentIcon.ADD)
        add_button.clicked.connect(self.add_student)
        self.empty.add_button(add_button)
        self.empty.hide()
        self.column.add(self.empty)
        self.column.add_stretch()

        self.show_footer()
        footer_row = QHBoxLayout()
        self.hint_label = make_label("双击一行可以编辑，右键有更多操作", 9, False, TEXT_MUTED)
        footer_row.addWidget(self.hint_label)
        footer_row.addStretch(1)
        self.edit_button = primary_button("添加学生", FluentIcon.ADD)
        self.edit_button.clicked.connect(self.add_student)
        footer_row.addWidget(self.edit_button)
        self.footer_layout.addLayout(footer_row)

        self.refresh()
        if auto_import:
            self.start_import()

    def on_show(self) -> None:
        self.refresh()

    def _on_search_changed(self, _text: str = "") -> None:
        self.render()

    def refresh(self) -> None:
        def work():
            return self.ctx.repo.list_students(self.class_id)

        def done(students):
            self.students = students
            self.render()

        run_async(work, done, lambda error: show_error(self.window_ref, str(error)), self)

    def _filtered(self) -> list[Student]:
        keyword = self.search.text().strip()
        if not keyword:
            return list(self.students)
        return [student for student in self.students
                if matches(student.name, student.student_no, keyword)]

    def render(self) -> None:
        rows = self._filtered()
        self.count_label.setText(f"共 {len(rows)} 人" if rows else "")
        self.table.setRowCount(len(rows))
        for index, student in enumerate(rows):
            self.table.setItem(index, 0, QTableWidgetItem(str(index + 1)))
            self.table.setItem(index, 1, QTableWidgetItem(student.student_no))
            self.table.setItem(index, 2, QTableWidgetItem(student.name))
            self.table.setItem(index, 3, QTableWidgetItem(str(student.seat_no)))
            for column in range(4):
                item = self.table.item(index, column)
                if item is not None:
                    item.setTextAlignment(Qt.AlignCenter if column != 2 else
                                          (Qt.AlignVCenter | Qt.AlignLeft))
        has_any = bool(self.students)
        self.table.setVisible(bool(rows))
        self.empty.setVisible(not rows)
        if not rows:
            self.empty.title_label.setText("没有匹配的学生" if keyword_has(self.search.text(),
                                                                           has_any)
                                          else "暂无学生")
            self.empty.hint_label.setText("换个关键词试试" if keyword_has(self.search.text(),
                                                                     has_any)
                                          else "可以导入 Excel/CSV 名单，或手动添加")
        self.relayout()

    def _selected_student(self) -> Student | None:
        row = self.table.currentRow()
        rows = self._filtered()
        if 0 <= row < len(rows):
            return rows[row]
        return None

    def _show_context_menu(self, position: QPoint) -> None:
        if self._selected_student() is None:
            return
        menu = RoundMenu(parent=self)
        menu.addAction(Action(FluentIcon.EDIT, "编辑学生", triggered=self.edit_student))
        menu.addAction(Action(FluentIcon.DELETE, "删除学生", triggered=self.delete_student))
        menu.exec(self.table.viewport().mapToGlobal(position))

    def show_import_menu(self) -> None:
        menu = RoundMenu(parent=self)
        menu.addAction(Action(FluentIcon.DOCUMENT, "从 Excel / CSV 文件",
                              triggered=self.import_from_file))
        menu.addAction(Action(FluentIcon.LINK, "从链接导入", triggered=self.import_from_url))
        menu.addAction(Action(FluentIcon.PASTE, "粘贴名单文本", triggered=self.import_from_text))
        position = self.import_button.mapToGlobal(
            QPoint(-60, self.import_button.height() + 4))
        menu.exec(position)

    def start_import(self) -> None:
        self.show_import_menu()

    def import_from_file(self) -> None:
        path, _ = QFileDialog.getOpenFileName(
            self.window_ref, "选择学生名单", str(Path.home()),
            "表格文件 (*.xlsx *.xlsm *.csv *.txt);;所有文件 (*.*)")
        if not path:
            return
        self.start_busy("正在解析…")

        def done(parsed):
            self.stop_busy()
            self._preview(parsed)

        def failed(error):
            self.stop_busy()
            self.toast(f"解析失败：{error}", "error")

        run_async(lambda: importer.parse_file(Path(path)), done, failed, self)

    def import_from_url(self) -> None:
        dialog = FormDialog(self.window_ref, "从链接导入", [
            Field("url", "Excel/CSV 下载链接", placeholder="https://example.com/students.xlsx"),
        ], validator=lambda values: None if values["url"].lower().startswith(
            ("http://", "https://")) else "请输入有效的 http/https 链接")
        if not dialog.exec():
            return
        url = dialog.values()["url"]
        self.start_busy("正在下载并解析…")

        def done(parsed):
            self.stop_busy()
            self._preview(parsed)

        def failed(error):
            self.stop_busy()
            self.toast(f"解析失败：{error}", "error")

        run_async(lambda: importer.parse_url(url), done, failed, self)

    def import_from_text(self) -> None:
        dialog = TextAreaDialog(
            self.window_ref, "粘贴名单",
            "从 Excel 或聊天窗口复制的两列文本，第一列学号、第二列姓名；带表头也可以。",
            placeholder="学号\t姓名\n01\t张三\n02\t李四")
        if not dialog.exec():
            return
        try:
            parsed = importer.parse_pasted_text(dialog.text())
        except importer.ImportError_ as error:
            self.toast(str(error), "error")
            return
        self._preview(parsed)

    def _preview(self, parsed: importer.ParsedRoster) -> None:
        dialog = ImportPreviewDialog(self.window_ref, parsed.rows, parsed.note)
        if not dialog.exec():
            return
        try:
            result = self.ctx.repo.import_students(self.class_id, parsed.rows)
        except Exception as error:  # noqa: BLE001 - 导入失败直接提示原因
            show_error(self.window_ref, str(error))
            return
        self.toast(f"已导入 {result.inserted} 名学生（跳过重复 {result.skipped} 条）")
        self.window_ref.request_sync()
        self.refresh()

    def add_student(self) -> None:
        dialog = FormDialog(self.window_ref, "添加学生", [
            Field("student_no", "学号", digit_only=True),
            Field("name", "姓名"),
        ], validator=self._validate_student())
        if not dialog.exec():
            return
        values = dialog.values()
        try:
            self.ctx.repo.add_student(self.class_id, values["student_no"], values["name"])
        except ValueError as error:
            show_error(self.window_ref, str(error))
            return
        self.toast("已保存")
        self.window_ref.request_sync()
        self.refresh()

    def edit_student(self) -> None:
        student = self._selected_student()
        if student is None:
            return
        dialog = FormDialog(self.window_ref, "编辑学生", [
            Field("student_no", "学号", value=student.student_no),
            Field("name", "姓名", value=student.name),
        ], validator=self._validate_student())
        if not dialog.exec():
            return
        values = dialog.values()
        student.student_no = values["student_no"]
        student.name = values["name"]
        try:
            self.ctx.repo.update_student(student)
        except ValueError as error:
            show_error(self.window_ref, str(error))
            return
        self.toast("已保存")
        self.window_ref.request_sync()
        self.refresh()

    def delete_student(self) -> None:
        student = self._selected_student()
        if student is None:
            return
        if not confirm(self.window_ref, "删除", f"确定删除学生“{student.name}”？"):
            return
        self.ctx.repo.delete_student(student.id)
        self.toast("已删除")
        self.window_ref.request_sync()
        self.refresh()

    def _validate_student(self):
        def validator(values):
            if not values["student_no"]:
                return "学号不能为空"
            if not values["name"]:
                return "姓名不能为空"
            return None

        return validator


def keyword_has(keyword: str, has_any: bool) -> bool:
    return bool(keyword.strip()) and has_any
