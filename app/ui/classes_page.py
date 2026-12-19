from __future__ import annotations

from datetime import datetime

from PyQt5.QtCore import QPoint, QTimer, Qt
from PyQt5.QtWidgets import QHBoxLayout, QVBoxLayout, QWidget

from qfluentwidgets import (
    Action,
    FluentIcon,
    RoundMenu,
)

from app.core.models import ClassSummary
from app.ui.base import BasePage
from app.ui.dialogs import ChoiceDialog, Field, FormDialog, confirm, show_error
from app.ui.tasks import run_async
from app.ui.theme import TEXT_MUTED, TEXT_PRIMARY, TEXT_SECONDARY
from app.ui.widgets import (
    AvatarBadge,
    ClickableCard,
    EmptyState,
    StatsStrip,
    icon_button,
    make_label,
    outline_button,
    primary_button,
    search_box,
)


class ClassCard(ClickableCard):
    def __init__(self, summary: ClassSummary, parent: QWidget | None = None):
        super().__init__(parent, radius=20, padding=14)
        self.summary = summary
        row = QHBoxLayout()
        row.setContentsMargins(2, 0, 2, 0)
        row.setSpacing(14)
        self.avatar = AvatarBadge((summary.name or "班")[:1])
        row.addWidget(self.avatar)

        texts = QVBoxLayout()
        texts.setSpacing(4)
        self.name_label = make_label(summary.name, 13, True, TEXT_PRIMARY)
        meta = f"{summary.student_count} 人 · {summary.homework_count} 次作业"
        self.meta_label = make_label(meta, 9, False, TEXT_SECONDARY)
        texts.addWidget(self.name_label)
        texts.addWidget(self.meta_label)
        row.addLayout(texts, 1)

        self.import_button = icon_button(FluentIcon.CLOUD_DOWNLOAD, "导入学生")
        self.more_button = icon_button(FluentIcon.MORE, "更多")
        row.addWidget(self.import_button)
        row.addWidget(self.more_button)
        self.layout.addLayout(row)
        self.setMinimumHeight(84)


class ClassesPage(BasePage):
    def __init__(self, ctx, window, parent: QWidget | None = None):
        super().__init__(ctx, window, "作业统计", "班级作业收缴", parent=parent)
        self.sync_button = icon_button(FluentIcon.SYNC, "同步")
        self.sync_button.clicked.connect(self.sync_now)
        self.import_button = icon_button(FluentIcon.CLOUD_DOWNLOAD, "导入名单")
        self.import_button.clicked.connect(self.import_roster)
        self.more_button = icon_button(FluentIcon.MORE, "更多")
        self.more_button.clicked.connect(self._show_more_menu)
        self.header.add_action(self.sync_button)
        self.header.add_action(self.import_button)
        self.header.add_action(self.more_button)

        self.stats = StatsStrip()
        self.column.add(self.stats)

        search_row = QHBoxLayout()
        search_row.setContentsMargins(2, 0, 2, 0)
        self.search = search_box("搜索班级")
        self.search.textChanged.connect(self._on_search_changed)
        search_row.addWidget(self.search)
        search_row.addStretch(1)
        self.count_label = make_label("", 9, False, TEXT_MUTED)
        search_row.addWidget(self.count_label)
        self.column.add_layout(search_row)

        self.list_container = QWidget()
        self.list_container.setAttribute(Qt.WA_StyledBackground, False)
        self.list_layout = QVBoxLayout(self.list_container)
        self.list_layout.setContentsMargins(0, 0, 0, 0)
        self.list_layout.setSpacing(10)
        self.column.add(self.list_container)

        self.empty = EmptyState("还没有班级", "新建班级后可以导入学生名单并打印二维码",
                                FluentIcon.PEOPLE)
        create_button = outline_button("新建班级", FluentIcon.ADD)
        create_button.clicked.connect(self.create_class)
        self.empty.add_button(create_button)
        self.empty.hide()
        self.column.add(self.empty)
        self.column.add_stretch()

        self.show_footer()
        self.status_label = make_label("", 9, False, TEXT_MUTED)
        self.footer_layout.addWidget(self.status_label)
        footer_row = QHBoxLayout()
        footer_row.addStretch(1)
        self.create_button = primary_button("新建班级", FluentIcon.ADD)
        self.create_button.clicked.connect(self.create_class)
        footer_row.addWidget(self.create_button)
        self.footer_layout.addLayout(footer_row)

        self.summaries: list[ClassSummary] = []
        self._visible_classes: list[ClassSummary] | None = None
        self._cards_timer = QTimer(self)
        self._cards_timer.setSingleShot(True)
        self._cards_timer.setInterval(16)
        self._cards_timer.timeout.connect(self._append_class_cards)
        self.refresh()

    def on_show(self) -> None:
        self.refresh()

    def _on_search_changed(self, _text: str = "") -> None:
        self.render_classes()

    def refresh(self) -> None:
        def work():
            return self.ctx.repo.class_summaries(), self.ctx.repo.pending_count()

        def done(result):
            summaries, pending = result
            self.summaries = summaries
            self.stats.set_values(len(summaries), sum(item.student_count for item in summaries),
                                  pending)
            self.update_status(pending)
            self.render_classes()

        run_async(work, done, lambda error: show_error(self.window_ref, str(error)), self)

    def update_status(self, pending: int) -> None:
        settings = self.ctx.settings
        if settings.logged_in:
            phone = settings.phone
            masked = f"{phone[:3]}****{phone[-4:]}" if len(phone) == 11 else phone
            text = f"已登录：{masked} · 待同步 {pending} 条"
            last_sync = settings.last_sync_at
            if last_sync:
                time = datetime.fromtimestamp(last_sync / 1000).strftime("%m-%d %H:%M")
                text += f" · 上次同步 {time}"
        else:
            text = f"未登录 · 待同步 {pending} 条，登录后可跨设备同步"
        self.status_label.setText(text)

    def render_classes(self) -> None:
        keyword = self.search.text().strip().lower()
        visible = [item for item in self.summaries
                   if not keyword or keyword in item.name.lower()
                   or keyword in (item.grade or "").lower()]
        self.count_label.setText(f"共 {len(visible)} 个班级" if visible else "")
        self.empty.setVisible(not visible)
        if not visible:
            self.empty.title_label.setText("没有匹配的班级" if keyword and self.summaries
                                          else "还没有班级")
            self.empty.hint_label.setText("换个关键词试试" if keyword and self.summaries
                                          else "新建班级后可以导入学生名单并打印二维码")
        if visible == self._visible_classes:
            return
        self._cards_timer.stop()
        self._visible_classes = visible
        while self.list_layout.count():
            widget = self.list_layout.takeAt(0).widget()
            widget.hide()
            widget.deleteLater()
        self._append_class_cards()
        self.relayout()

    def _append_class_cards(self) -> None:
        visible = self._visible_classes or []
        start = self.list_layout.count()
        # 先填满首屏，其余卡片分批挂载，让绘制和输入有机会及时处理。
        for summary in visible[start:start + 8]:
            card = ClassCard(summary, self.list_container)
            card.clicked.connect(lambda s=summary: self.open_class(s))
            card.import_button.clicked.connect(lambda _=False, s=summary: self.open_import(s))
            card.more_button.clicked.connect(
                lambda _=False, s=summary, w=card: self._show_class_menu(s, w))
            self.add_card(self.list_layout, card)
        if self.list_layout.count() < len(visible):
            self._cards_timer.start()

    def _show_more_menu(self) -> None:
        menu = RoundMenu(parent=self)
        menu.addAction(Action(FluentIcon.EDUCATION, "导出科目统计", triggered=self.export_subjects))
        menu.addAction(Action(FluentIcon.CLOUD_DOWNLOAD, "导入名单", triggered=self.import_roster))
        menu.addSeparator()
        menu.addAction(Action(FluentIcon.SYNC, "立即同步", triggered=self.sync_now))
        menu.addAction(Action(FluentIcon.SETTING, "设置", triggered=self.open_settings))
        position = self.more_button.mapToGlobal(QPoint(0, self.more_button.height() + 4))
        menu.exec(position)

    def _show_class_menu(self, summary: ClassSummary, anchor: QWidget) -> None:
        menu = RoundMenu(parent=self)
        menu.addAction(Action(FluentIcon.EDIT, "编辑班级",
                              triggered=lambda: self.edit_class(summary)))
        menu.addAction(Action(FluentIcon.DELETE, "删除班级",
                              triggered=lambda: self.delete_class(summary)))
        position = anchor.mapToGlobal(QPoint(-120, anchor.height()))
        menu.exec(position)

    def create_class(self) -> None:
        dialog = FormDialog(self.window_ref, "新建班级", [
            Field("name", "班级名称", placeholder="如：初二(12)班"),
            Field("grade", "年级（可选）", placeholder="如：初二"),
        ], validator=lambda values: None if values["name"] else "班级名称不能为空")
        if not dialog.exec():
            return
        values = dialog.values()
        try:
            self.ctx.repo.create_class(values["name"], values["grade"])
        except ValueError as error:
            show_error(self.window_ref, str(error))
            return
        self.toast("已保存")
        self.window_ref.request_sync()
        self.refresh()

    def edit_class(self, summary: ClassSummary) -> None:
        entity = self.ctx.repo.get_class(summary.id)
        if entity is None:
            return
        dialog = FormDialog(self.window_ref, "编辑班级", [
            Field("name", "班级名称", value=entity.name, placeholder="如：初二(12)班"),
            Field("grade", "年级（可选）", value=entity.grade or "", placeholder="如：初二"),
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

    def delete_class(self, summary: ClassSummary) -> None:
        if not confirm(self.window_ref, "删除",
                       f"删除班级“{summary.name}”及其学生与作业记录？"):
            return
        self.ctx.repo.delete_class(summary.id)
        self.toast("已删除")
        self.window_ref.request_sync()
        self.refresh()

    def import_roster(self) -> None:
        if not self.summaries:
            self.toast("请先新建班级，再导入学生名单", "warning")
            self.create_class()
            return
        if len(self.summaries) == 1:
            self.open_import(self.summaries[0])
            return
        dialog = ChoiceDialog(self.window_ref, "导入到班级",
                              [item.name for item in self.summaries])
        if not dialog.exec():
            return
        target = next((item for item in self.summaries if item.name == dialog.choice), None)
        if target is not None:
            self.open_import(target)

    def open_class(self, summary: ClassSummary) -> None:
        from app.ui.class_detail_page import ClassDetailPage

        self.window_ref.home_stack.push(ClassDetailPage(self.ctx, self.window_ref, summary.id))

    def open_import(self, summary: ClassSummary) -> None:
        from app.ui.students_page import StudentsPage

        page = StudentsPage(self.ctx, self.window_ref, summary.id)
        self.window_ref.home_stack.push(page)
        page.start_import()

    def export_subjects(self) -> None:
        from app.ui.subject_export_page import SubjectExportPage

        self.window_ref.home_stack.push(
            SubjectExportPage(self.ctx, self.window_ref, class_id=0, class_name=""))

    def open_settings(self) -> None:
        self.window_ref.switch_to_settings()

    def sync_now(self) -> None:
        if not self.ctx.settings.logged_in:
            self.toast("请先在设置中登录", "warning")
            self.window_ref.switch_to_settings()
            return
        self.start_busy("正在同步…")

        def done(result):
            self.stop_busy()
            self.toast(f"同步完成：上传 {result.uploaded} 条，下载 {result.downloaded} 条")
            self.refresh()

        def failed(error):
            self.stop_busy()
            self.toast(f"同步失败：{error}", "error")
            self.refresh()

        run_async(lambda: self.ctx.sync.sync(), done, failed, self)
