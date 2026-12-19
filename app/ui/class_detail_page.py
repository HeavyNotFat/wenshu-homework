from __future__ import annotations

from PyQt5.QtCore import QPoint, Qt
from PyQt5.QtWidgets import QHBoxLayout, QVBoxLayout, QWidget

from qfluentwidgets import Action, FluentIcon, RoundMenu, TransparentPushButton

from app.core.daykey import label as day_label
from app.core.models import HomeworkItem
from app.ui.base import BasePage
from app.ui.dialogs import ChoiceDialog, Field, FormDialog, confirm, show_error
from app.ui.tasks import run_async
from app.ui.theme import DANGER, SUCCESS, TEXT_PRIMARY, TEXT_SECONDARY, GlassCard
from app.ui.widgets import (
    ClickableCard,
    EmptyState,
    ProgressLine,
    TagChip,
    icon_button,
    make_label,
    outline_button,
    primary_button,
)


class HomeworkItemCard(ClickableCard):
    """作业项卡片：抬头、已排的日期列、最近一列的完成度。

    日期只放胶囊不铺整张表，表格在作业统计页里，列表才不会因为列多被挤死。
    """

    MAX_CHIPS = 6

    def __init__(self, item: HomeworkItem, parent: QWidget | None = None):
        super().__init__(parent, radius=20, padding=14)
        self.item = item
        title_row = QHBoxLayout()
        title_row.setContentsMargins(2, 0, 2, 0)
        self.title_label = make_label(item.title, 13, True, TEXT_PRIMARY)
        title_row.addWidget(self.title_label, 1)
        self.layout.addLayout(title_row)

        meta_parts = []
        subject = (item.subject or "").strip()
        if subject:
            meta_parts.append(subject)
        meta_parts.append(f"{item.day_count()} 次布置")
        latest = day_label(item.latest_created_at)
        if latest:
            meta_parts.append(f"最近 {latest}")
        self.meta_label = make_label(" · ".join(meta_parts), 9, False, TEXT_SECONDARY)
        self.layout.addWidget(self.meta_label)

        chips = QHBoxLayout()
        chips.setContentsMargins(2, 0, 2, 0)
        chips.setSpacing(6)
        for day in item.days[:self.MAX_CHIPS]:
            chips.addWidget(TagChip(day_label(day.created_at), TEXT_SECONDARY))
        rest = item.day_count() - self.MAX_CHIPS
        if rest > 0:
            chips.addWidget(TagChip(f"+{rest}", TEXT_SECONDARY))
        chips.addStretch(1)
        self.layout.addLayout(chips)

        self.progress = ProgressLine()
        self.layout.addWidget(self.progress)
        total = max(0, item.total_students)
        submitted = max(0, item.latest_submitted)
        self.progress.set_ratio(submitted / total if total else 0.0)
        done = submitted >= total and total > 0
        done_color = SUCCESS if done else TEXT_SECONDARY
        self.count_label = make_label(f"已交 {submitted} / {total}", 9, False, done_color)
        self.layout.addWidget(self.count_label)

        actions = QHBoxLayout()
        actions.setContentsMargins(0, 0, 0, 0)
        actions.setSpacing(6)
        self.scan_button = self._text_action("扫码", FluentIcon.CAMERA)
        self.stats_button = self._text_action("统计", FluentIcon.DOCUMENT)
        self.delete_button = self._text_action("删除", FluentIcon.DELETE, DANGER)
        actions.addWidget(self.scan_button)
        actions.addWidget(self.stats_button)
        actions.addStretch(1)
        actions.addWidget(self.delete_button)
        self.layout.addLayout(actions)

    def _text_action(self, text: str, icon: FluentIcon, color=None) -> TransparentPushButton:
        button = TransparentPushButton(self)
        button.setText(text)
        button.setIcon(icon)
        button.setFont(self.font())
        button.setMinimumHeight(30)
        button.setMinimumWidth(88)
        if color is not None:
            # 追加而不是覆盖：覆盖会丢掉 Fluent 的 padding，文字会被挤成竖排
            button.setStyleSheet(
                button.styleSheet() + f"\nTransparentPushButton {{ color: {color.name()}; }}")
        return button


class ClassDetailPage(BasePage):
    def __init__(self, ctx, window, class_id: int, parent: QWidget | None = None):
        entity = ctx.repo.get_class(class_id)
        name = entity.name if entity else "班级"
        super().__init__(ctx, window, name, "作业收缴", show_back=True, parent=parent)
        self.class_id = class_id
        self.class_name = name
        self.items: list[HomeworkItem] = []
        self.more_button = icon_button(FluentIcon.MORE, "更多")
        self.more_button.clicked.connect(self._show_menu)
        self.header.add_action(self.more_button)

        actions_card = GlassCard(radius=20, padding=16)
        row = QHBoxLayout()
        row.setSpacing(10)
        self.qr_button = outline_button("二维码打印", FluentIcon.QRCODE)
        self.qr_button.clicked.connect(self.open_qr_sheet)
        self.students_button = outline_button("学生名单", FluentIcon.PEOPLE)
        self.students_button.clicked.connect(self.open_students)
        row.addWidget(self.qr_button, 1)
        row.addWidget(self.students_button, 1)
        actions_card.layout.addLayout(row)
        self.scan_button = primary_button("开始扫码", FluentIcon.CAMERA)
        self.scan_button.clicked.connect(self.start_scan_any)
        actions_card.layout.addWidget(self.scan_button)
        export_row = QHBoxLayout()
        export_row.setSpacing(10)
        self.subject_button = outline_button("导出科目统计", FluentIcon.EDUCATION)
        self.subject_button.clicked.connect(self.open_subject_export)
        self.stats_button = outline_button("导出作业统计", FluentIcon.SAVE_AS)
        self.stats_button.clicked.connect(self.export_stats)
        export_row.addWidget(self.subject_button, 1)
        export_row.addWidget(self.stats_button, 1)
        actions_card.layout.addLayout(export_row)
        self.meta_label = make_label("", 9, False, TEXT_SECONDARY)
        self.meta_label.setAlignment(Qt.AlignCenter)
        actions_card.layout.addWidget(self.meta_label)
        self.column.add(actions_card)

        self.list_layout = QVBoxLayout()
        self.list_layout.setContentsMargins(0, 0, 0, 0)
        self.list_layout.setSpacing(10)
        self.column.add_layout(self.list_layout)

        self.empty = EmptyState("还没有作业项", "新建一个作业项后即可开始扫码收缴",
                                FluentIcon.DOCUMENT)
        create_button = outline_button("新建作业项", FluentIcon.ADD)
        create_button.clicked.connect(self.create_homework_item)
        self.empty.add_button(create_button)
        self.empty.hide()
        self.column.add(self.empty)
        self.column.add_stretch()

        self.show_footer()
        footer_row = QHBoxLayout()
        footer_row.addStretch(1)
        self.add_button = primary_button("新建作业项", FluentIcon.ADD)
        self.add_button.clicked.connect(self.create_homework_item)
        footer_row.addWidget(self.add_button)
        self.footer_layout.addLayout(footer_row)

        self.refresh()

    def on_show(self) -> None:
        self.refresh()

    def refresh(self) -> None:
        def work():
            entity = self.ctx.repo.get_class(self.class_id)
            students = self.ctx.repo.list_students(self.class_id)
            items = self.ctx.repo.homework_items(self.class_id)
            return entity, len(students), items

        def done(result):
            entity, student_count, items = result
            if entity is None:
                self.go_back()
                return
            self.class_name = entity.name
            self.header.set_title(entity.name)
            self.meta_label.setText(f"{student_count} 人 · {len(items)} 个作业项")
            self.render_items(items)

        run_async(work, done, lambda error: show_error(self.window_ref, str(error)), self)

    def render_items(self, items: list[HomeworkItem]) -> None:
        self.items = list(items)
        while self.list_layout.count():
            item = self.list_layout.takeAt(0)
            widget = item.widget()
            if widget is not None:
                widget.deleteLater()
        for entity in items:
            card = HomeworkItemCard(entity)
            card.clicked.connect(lambda e=entity: self.open_stats(e))
            card.scan_button.clicked.connect(lambda _=False, e=entity: self.scan_today(e))
            card.stats_button.clicked.connect(lambda _=False, e=entity: self.open_stats(e))
            card.delete_button.clicked.connect(lambda _=False, e=entity: self.delete_item(e))
            self.add_card(self.list_layout, card)
        self.empty.setVisible(not items)
        self.relayout()

    def _show_menu(self) -> None:
        menu = RoundMenu(parent=self)
        menu.addAction(Action(FluentIcon.CLOUD_DOWNLOAD, "导入学生", triggered=self.open_students))
        menu.addAction(Action(FluentIcon.EDIT, "编辑班级", triggered=self.edit_class))
        menu.addAction(Action(FluentIcon.DELETE, "删除班级", triggered=self.delete_class))
        position = self.more_button.mapToGlobal(QPoint(-120, self.more_button.height() + 4))
        menu.exec(position)

    def create_homework_item(self) -> None:
        account = self.ctx.presets.account_key(self.ctx.settings.phone,
                                               self.ctx.settings.device_id)
        subjects = self.ctx.presets.subjects(account) or ["数学"]
        names = self.ctx.presets.homework_names(account)
        default_subject = "数学" if "数学" in subjects else subjects[0]
        dialog = FormDialog(self.window_ref, "新建作业项", [
            Field("title", "作业项名称", placeholder="如：数学大本", options=names or [""],
                  editable=True),
            Field("subject", "学科（可选）", options=[""] + subjects, value=default_subject,
                  editable=True),
            Field("note", "本次内容（可选）", placeholder="如：P110"),
        ], validator=lambda values: None if values["title"] else "作业名称不能为空")
        if not dialog.exec():
            return
        values = dialog.values()
        try:
            self.ctx.repo.create_homework_item(self.class_id, values["title"],
                                               values["subject"], values["note"])
        except ValueError as error:
            show_error(self.window_ref, str(error))
            return
        if values["subject"]:
            self.ctx.presets.add(account, "subject", values["subject"])
        self.ctx.presets.add(account, "homework", values["title"])
        self.toast("已保存")
        self.window_ref.request_sync()
        self.refresh()

    def edit_class(self) -> None:
        entity = self.ctx.repo.get_class(self.class_id)
        if entity is None:
            return
        dialog = FormDialog(self.window_ref, "编辑班级", [
            Field("name", "班级名称", value=entity.name),
            Field("grade", "年级（可选）", value=entity.grade or ""),
        ], validator=lambda values: None if values["name"] else "班级名称不能为空")
        if not dialog.exec():
            return
        values = dialog.values()
        entity.name = values["name"]
        entity.grade = values["grade"] or None
        try:
            self.ctx.repo.update_class(entity)
        except ValueError as error:
            show_error(self.window_ref, str(error))
            return
        self.toast("已保存")
        self.window_ref.request_sync()
        self.refresh()

    def delete_class(self) -> None:
        entity = self.ctx.repo.get_class(self.class_id)
        if entity is None:
            return
        if not confirm(self.window_ref, "删除",
                       f"删除班级“{entity.name}”及其学生与作业记录？"):
            return
        self.ctx.repo.delete_class(self.class_id)
        self.toast("已删除")
        self.window_ref.request_sync()
        self.go_back()

    def delete_item(self, item: HomeworkItem) -> None:
        if not confirm(self.window_ref, "删除",
                       f"删除「{item.title}」的全部 {item.day_count()} 次布置及收缴记录？"):
            return
        self.ctx.repo.delete_homework_item(self.class_id, item.title)
        self.toast("已删除")
        self.window_ref.request_sync()
        self.refresh()

    def start_scan_any(self) -> None:
        items = self.ctx.repo.homework_items(self.class_id)
        if not items:
            self.toast("请先新建一个作业项", "warning")
            self.create_homework_item()
            return
        if len(items) == 1:
            self.scan_today(items[0])
            return
        labels = [f"{item.title}（{item.day_count()} 次布置）" for item in items]
        dialog = ChoiceDialog(self.window_ref, "扫码收缴", labels)
        if not dialog.exec():
            return
        index = labels.index(dialog.choice) if dialog.choice in labels else 0
        self.scan_today(items[index])

    def scan_today(self, item: HomeworkItem) -> None:
        """扫码总是扫「今天」这一列：没有就新建，有了直接复用。"""
        day_id = self.ctx.repo.add_homework_day(self.class_id, item.title, item.subject, "")
        self.open_scan(day_id)

    def open_scan(self, homework_id: int) -> None:
        from app.ui.scan_page import ScanPage

        page = ScanPage(self.ctx, self.window_ref, homework_id, self.class_id, self.class_name)
        self.window_ref.home_stack.push(page)

    def open_stats(self, item: HomeworkItem) -> None:
        from app.ui.homework_stats_page import HomeworkStatsPage

        page = HomeworkStatsPage(self.ctx, self.window_ref, self.class_id, self.class_name,
                                 item.title)
        self.window_ref.home_stack.push(page)

    def export_stats(self) -> None:
        from app.ui.homework_stats_page import export_homework_stats

        def work():
            return self.ctx.repo.all_homework_stats(self.class_id)

        def done(items):
            export_homework_stats(self.window_ref, self.ctx, items, self.class_name)

        run_async(work, done, lambda error: show_error(self.window_ref, str(error)), self)

    def open_students(self) -> None:
        from app.ui.students_page import StudentsPage

        self.window_ref.home_stack.push(
            StudentsPage(self.ctx, self.window_ref, self.class_id))

    def open_qr_sheet(self) -> None:
        from app.ui.qr_sheet_page import QrSheetPage

        entity = self.ctx.repo.get_class(self.class_id)
        page = QrSheetPage(self.ctx, self.window_ref, self.class_id,
                           entity.name if entity else "")
        self.window_ref.home_stack.push(page)

    def open_subject_export(self) -> None:
        from app.ui.subject_export_page import SubjectExportPage

        entity = self.ctx.repo.get_class(self.class_id)
        page = SubjectExportPage(self.ctx, self.window_ref, self.class_id,
                                 entity.name if entity else "")
        self.window_ref.home_stack.push(page)
