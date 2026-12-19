from __future__ import annotations

from pathlib import Path

from PyQt5.QtCore import QEvent, QPoint, Qt, pyqtSignal
from PyQt5.QtGui import QBrush, QCursor
from PyQt5.QtWidgets import (
    QAbstractItemView,
    QFrame,
    QHBoxLayout,
    QHeaderView,
    QScrollBar,
    QTableWidgetItem,
    QVBoxLayout,
    QWidget,
)

from qfluentwidgets import Action, FluentIcon, RoundMenu, TableWidget

from app.core.daykey import label as day_label
from app.core.export import build_homework_stats, homework_stats_file_name
from app.core.models import HomeworkStats, Submission, now_ms
from app.ui.base import BasePage
from app.ui.dialogs import Field, FormDialog, confirm, show_error, toast
from app.ui.tasks import run_async
from app.ui.theme import (
    DANGER,
    SUCCESS,
    TEXT_MUTED,
    TEXT_PRIMARY,
    WARNING,
    GlassCard,
    app_font,
)
from app.ui.widgets import EmptyState, icon_button, make_label, outline_button

INDEX_WIDTH, NO_WIDTH, NAME_WIDTH, DAY_WIDTH = 46, 84, 92, 64
ROW_HEIGHT = 36
HEADER_HEIGHT = 46


def export_homework_stats(window, ctx, items, class_name: str) -> None:
    """导出作业统计表，并按设置自动上云。

    单次作业与整班导出都走这里，避免两处各写一遍文件名与上传失败排队。

    :param window: 主窗口，用于提示与导出历史
    :param ctx: 应用上下文，提供设置与云存储
    :param items: 作业项统计列表，顺序即导出顺序
    :param class_name: 班级名，进文件名与工作表名
    """
    items = [item for item in items if not item.is_empty()]
    if not items:
        toast(window, "还没有布置，先加一天吧", "warning")
        return
    target_dir = ctx.settings.export_dir
    target_dir.mkdir(parents=True, exist_ok=True)
    name = homework_stats_file_name(class_name, now_ms())
    path = target_dir / f"{name}.xlsx"
    class_name = (class_name or "").strip()

    def work():
        path.write_bytes(build_homework_stats(items, class_name))
        return path

    def done(result):
        toast(window, f"已导出 {result.name}")
        window.remember_export(result)
        if ctx.settings.auto_upload:
            _upload_quietly(window, ctx, Path(result), class_name)

    run_async(work, done, lambda error: show_error(window, str(error)))


def _upload_quietly(window, ctx, path: Path, class_name: str) -> None:
    """后台把导出文件传到云存储；离线时进待上传队列，不打断当前操作。"""

    def work():
        return ctx.storage.upload_path(path, class_name=class_name, title="作业统计")

    def done(_file):
        window.notify_cloud_changed()

    def failed(error):
        ctx.storage.queue_upload(path, path.name, class_name=class_name, title="作业统计")
        toast(window, f"上传失败，已加入待上传队列：{error}", "warning")

    run_async(work, done, failed)


class FrozenTable(QWidget):
    """横向滚动时左侧三列不动，右侧按布置日排开。

    Qt 没有冻结列，这里用两张同步的表格拼出来。滚动条外置是必要的：
    内部滚动条会把右侧视口压矮一截，滚到底部时左右两半会错开几像素。
    """

    cell_clicked = pyqtSignal(int, int)
    day_clicked = pyqtSignal(int)

    def __init__(self, parent: QWidget | None = None):
        super().__init__(parent)
        self.left = self._make_table()
        self.right = self._make_table()
        self.left.setFixedWidth(INDEX_WIDTH + NO_WIDTH + NAME_WIDTH)
        self.left.setColumnCount(3)
        self.left.setHorizontalHeaderLabels(["序号", "学号", "姓名"])
        for column, width in enumerate((INDEX_WIDTH, NO_WIDTH, NAME_WIDTH)):
            self.left.setColumnWidth(column, width)

        self.vbar = QScrollBar(Qt.Vertical, self)
        self.hbar = QScrollBar(Qt.Horizontal, self)
        self.hbar.setMinimum(0)

        tables = QHBoxLayout()
        tables.setContentsMargins(0, 0, 0, 0)
        tables.setSpacing(0)
        tables.addWidget(self.left)
        tables.addWidget(self.right, 1)
        tables.addWidget(self.vbar)

        bars = QHBoxLayout()
        bars.setContentsMargins(0, 0, 0, 0)
        bars.setSpacing(0)
        bars.addSpacing(INDEX_WIDTH + NO_WIDTH + NAME_WIDTH)
        bars.addWidget(self.hbar, 1)
        bars.addSpacing(self.vbar.sizeHint().width())

        layout = QVBoxLayout(self)
        layout.setContentsMargins(0, 0, 0, 0)
        layout.setSpacing(0)
        layout.addLayout(tables, 1)
        layout.addLayout(bars)

        self._mirror(self.right.verticalScrollBar(), self.vbar)
        self._mirror(self.right.horizontalScrollBar(), self.hbar)
        self.vbar.valueChanged.connect(self.left.verticalScrollBar().setValue)
        self.right.cellClicked.connect(self.cell_clicked.emit)
        self.right.horizontalHeader().sectionClicked.connect(self.day_clicked.emit)

    def _make_table(self) -> TableWidget:
        table = TableWidget(self)
        table.setBorderVisible(False)
        table.setBorderRadius(0)
        table.setFrameShape(QFrame.NoFrame)
        table.verticalHeader().hide()
        table.verticalHeader().setDefaultSectionSize(ROW_HEIGHT)
        table.horizontalHeader().setFixedHeight(HEADER_HEIGHT)
        table.horizontalHeader().setDefaultAlignment(Qt.AlignCenter)
        table.horizontalHeader().setHighlightSections(False)
        table.horizontalHeader().setSectionResizeMode(QHeaderView.Fixed)
        table.horizontalHeader().setStretchLastSection(False)
        table.setEditTriggers(QAbstractItemView.NoEditTriggers)
        table.setSelectionMode(QAbstractItemView.NoSelection)
        table.setFocusPolicy(Qt.NoFocus)
        table.setShowGrid(False)
        table.setWordWrap(True)
        table.setVerticalScrollMode(QAbstractItemView.ScrollPerPixel)
        table.setHorizontalScrollMode(QAbstractItemView.ScrollPerPixel)
        table.setVerticalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        table.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        for target in (table, table.viewport(), table.horizontalHeader()):
            target.installEventFilter(self)
        return table

    @staticmethod
    def _mirror(source: QScrollBar, target: QScrollBar) -> None:
        target.setRange(source.minimum(), source.maximum())
        target.setPageStep(source.pageStep())
        target.setSingleStep(source.singleStep())
        source.rangeChanged.connect(
            lambda low, high, bar=target: bar.setRange(low, high))
        source.valueChanged.connect(target.setValue)
        target.valueChanged.connect(source.setValue)

    def eventFilter(self, obj, event) -> bool:  # noqa: N802 - Qt 命名
        if event.type() == QEvent.Wheel:
            delta = event.angleDelta()
            if event.modifiers() & Qt.ShiftModifier:
                bar, step = self.hbar, delta.y() or delta.x()
            elif delta.x() and not delta.y():
                bar, step = self.hbar, delta.x()
            else:
                bar, step = self.vbar, delta.y()
            bar.setValue(bar.value() - step)
            return True
        return super().eventFilter(obj, event)

    def resizeEvent(self, event) -> None:  # noqa: N802 - Qt 命名
        super().resizeEvent(event)
        self.sync_bars()

    def set_stats(self, stats: HomeworkStats) -> None:
        rows = len(stats.students)
        self.left.setRowCount(rows)
        self.right.setRowCount(rows)
        self.right.setColumnCount(len(stats.days))
        headers = []
        for day in stats.days:
            text = day_label(day.created_at)
            note = (day.note or "").strip()
            headers.append(f"{text}\n{note}" if note else text)
        self.right.setHorizontalHeaderLabels(headers)
        for column in range(len(stats.days)):
            self.right.setColumnWidth(column, DAY_WIDTH)
        for row, student in enumerate(stats.students):
            self.left.setItem(row, 0, self._text_item(str(row + 1)))
            self.left.setItem(row, 1, self._text_item(student.student_no or ""))
            self.left.setItem(row, 2, self._text_item(student.name or ""))
            for column in range(len(stats.days)):
                self.right.setItem(row, column,
                                   self._status_item(stats.status_at(row, column)))
        self.sync_bars()

    def sync_bars(self) -> None:
        """行数或列宽变化后刷新外置滚动条的范围与页步长。"""
        for source, target in ((self.right.verticalScrollBar(), self.vbar),
                               (self.right.horizontalScrollBar(), self.hbar)):
            target.setRange(source.minimum(), source.maximum())
            target.setPageStep(source.pageStep())
            target.setSingleStep(source.singleStep())
            target.setValue(source.value())

    @staticmethod
    def _text_item(text: str) -> QTableWidgetItem:
        item = QTableWidgetItem(text)
        item.setTextAlignment(Qt.AlignCenter)
        item.setFont(app_font(10))
        item.setForeground(QBrush(TEXT_PRIMARY))
        return item

    @staticmethod
    def _status_item(status: int) -> QTableWidgetItem:
        if status == Submission.STATUS_LATE:
            text, color = "补", WARNING
        elif status == Submission.STATUS_ON_TIME:
            text, color = "✓", SUCCESS
        else:
            text, color = "✗", DANGER
        item = QTableWidgetItem(text)
        item.setTextAlignment(Qt.AlignCenter)
        item.setFont(app_font(12, True))
        item.setForeground(QBrush(color))
        return item


class HomeworkStatsPage(BasePage):
    """一个作业项的统计表：行是学生，列是每次布置的日期。"""

    def __init__(self, ctx, window, class_id: int, class_name: str, item_title: str,
                 parent: QWidget | None = None):
        super().__init__(ctx, window, item_title, class_name, show_back=True, parent=parent)
        self.class_id = class_id
        self.class_name = class_name
        self.item_title = item_title
        self.stats: HomeworkStats | None = None

        self.more_button = icon_button(FluentIcon.MORE, "更多")
        self.more_button.clicked.connect(self.show_menu)
        self.header.add_action(self.more_button)

        self.table = FrozenTable(self)
        self.table.cell_clicked.connect(self.show_cell_actions)
        self.table.day_clicked.connect(self.show_day_actions)
        self.table_card = GlassCard(radius=20, padding=8)
        self.table_card.layout.addWidget(self.table)

        self.empty = EmptyState("还没有布置", "加一天就能开始收缴", FluentIcon.CALENDAR)
        add_button = outline_button("加一天", FluentIcon.ADD)
        add_button.clicked.connect(self.add_day)
        self.empty.add_button(add_button)

        self.meta_label = make_label("", 9, False, TEXT_MUTED)
        table_footer = QHBoxLayout()
        table_footer.setContentsMargins(6, 0, 6, 0)
        table_footer.addWidget(self.meta_label)
        table_footer.addStretch(1)
        self.table_card.layout.addLayout(table_footer)

        # 表格自己滚动，页面不再套一层滚动区，否则滚轮会被里外两层抢
        self.scroll.hide()
        anchor = self._root.indexOf(self.footer)
        self._root.insertWidget(anchor, self.table_card, 1)
        self._root.insertWidget(anchor + 1, self.empty, 1)

        self.refresh()

    def on_show(self) -> None:
        self.refresh()

    def refresh(self) -> None:
        def work():
            return self.ctx.repo.homework_stats(self.class_id, self.item_title)

        def done(stats):
            self.stats = stats
            self.render(stats)

        run_async(work, done, lambda error: show_error(self.window_ref, str(error)), self)

    def render(self, stats: HomeworkStats) -> None:
        empty = stats.is_empty()
        self.table_card.setVisible(not empty)
        self.empty.setVisible(empty)
        self.header.set_title(self.item_title)
        self.header.set_subtitle(
            f"{self.class_name} · {len(stats.students)} 名学生 · {len(stats.days)} 次布置")
        self.table.set_stats(stats)
        if empty:
            self.meta_label.setText("还没有布置，先加一天吧")
            return
        latest = stats.submitted_in(len(stats.days) - 1)
        self.meta_label.setText(
            f"{len(stats.students)} 名学生 · {len(stats.days)} 次布置 · "
            f"最近已交 {latest}/{len(stats.students)}")
        self.table.set_stats(stats)

    def show_menu(self) -> None:
        menu = RoundMenu(parent=self)
        menu.addAction(Action(FluentIcon.ADD, "加一天", triggered=self.add_day))
        menu.addAction(Action(FluentIcon.SAVE_AS, "导出作业统计", triggered=self.export_stats))
        menu.addSeparator()
        menu.addAction(Action(FluentIcon.EDIT, "重命名作业项", triggered=self.rename_item))
        menu.addAction(Action(FluentIcon.DELETE, "删除", triggered=self.delete_item))
        position = self.more_button.mapToGlobal(QPoint(-140, self.more_button.height() + 4))
        menu.exec(position)

    def show_cell_actions(self, row: int, column: int) -> None:
        stats = self.stats
        if stats is None or row >= len(stats.students) or column >= len(stats.days):
            return
        student = stats.students[row]
        day = stats.days[column]
        status = stats.status_at(row, column)
        menu = RoundMenu(parent=self)
        heading = Action(f"{student.name} · {day_label(day.created_at)}")
        heading.setEnabled(False)
        menu.addAction(heading)
        if status == HomeworkStats.MISSING:
            menu.addAction(Action(FluentIcon.ACCEPT, "标记为按时交",
                                  triggered=lambda: self.save_status(
                                      row, column, Submission.STATUS_ON_TIME)))
            menu.addAction(Action(FluentIcon.HISTORY, "标记为补交",
                                  triggered=lambda: self.save_status(
                                      row, column, Submission.STATUS_LATE)))
        elif status == Submission.STATUS_LATE:
            menu.addAction(Action(FluentIcon.ACCEPT, "改为按时交",
                                  triggered=lambda: self.save_status(
                                      row, column, Submission.STATUS_ON_TIME)))
            menu.addAction(Action(FluentIcon.CANCEL, "取消记录",
                                  triggered=lambda: self.clear_status(row, column)))
        else:
            menu.addAction(Action(FluentIcon.HISTORY, "改为补交",
                                  triggered=lambda: self.save_status(
                                      row, column, Submission.STATUS_LATE)))
            menu.addAction(Action(FluentIcon.CANCEL, "取消记录",
                                  triggered=lambda: self.clear_status(row, column)))
        menu.exec(QCursor.pos())

    def show_day_actions(self, column: int) -> None:
        stats = self.stats
        if stats is None or column >= len(stats.days):
            return
        day = stats.days[column]
        label = day_label(day.created_at)
        menu = RoundMenu(parent=self)
        heading = Action(f"{label} · 已交 {stats.submitted_in(column)}/{len(stats.students)}")
        heading.setEnabled(False)
        menu.addAction(heading)
        menu.addAction(Action(FluentIcon.EDIT, "设置本次内容",
                              triggered=lambda: self.edit_note(column)))
        menu.addAction(Action(FluentIcon.CAMERA, "去扫码", triggered=lambda: self.open_scan(column)))
        menu.addAction(Action(FluentIcon.DOCUMENT, "未交名单",
                              triggered=lambda: self.open_report(column)))
        menu.addSeparator()
        menu.addAction(Action(FluentIcon.DELETE, "删除这一列",
                              triggered=lambda: self.delete_day(column)))
        menu.exec(QCursor.pos())

    def save_status(self, row: int, column: int, status: int) -> None:
        stats = self.stats
        if stats is None:
            return
        try:
            self.ctx.repo.record_submission(stats.days[column].id, stats.students[row].id, status)
        except Exception as error:  # noqa: BLE001 - 写库失败要提示，不能静默
            show_error(self.window_ref, str(error))
            return
        self.toast("已保存")
        self.window_ref.request_sync()
        self.refresh()

    def clear_status(self, row: int, column: int) -> None:
        stats = self.stats
        if stats is None:
            return
        self.ctx.repo.undo_submission(stats.days[column].id, stats.students[row].id)
        self.toast("已保存")
        self.window_ref.request_sync()
        self.refresh()

    def edit_note(self, column: int) -> None:
        stats = self.stats
        if stats is None:
            return
        day = stats.days[column]
        dialog = FormDialog(self.window_ref, "设置本次内容", [
            Field("note", "本次内容（可选）", value=day.note or "", placeholder="如 P110"),
        ])
        if not dialog.exec():
            return
        self.ctx.repo.update_homework_note(day.id, dialog.values()["note"])
        self.toast("已保存")
        self.refresh()

    def add_day(self) -> None:
        dialog = FormDialog(self.window_ref, "加一天", [
            Field("note", "本次内容（可选）", placeholder="如 P110"),
        ], yes_text="添加")
        if not dialog.exec():
            return
        try:
            self.ctx.repo.add_homework_day(self.class_id, self.item_title, None,
                                           dialog.values()["note"])
        except ValueError as error:
            show_error(self.window_ref, str(error))
            return
        self.toast("已加上今天这一列")
        self.window_ref.request_sync()
        self.refresh()

    def rename_item(self) -> None:
        dialog = FormDialog(self.window_ref, "重命名作业项", [
            Field("title", "作业项名称", value=self.item_title, placeholder="如：数学大本"),
        ], validator=lambda values: None if values["title"] else "作业名称不能为空")
        if not dialog.exec():
            return
        title = dialog.values()["title"]
        try:
            self.ctx.repo.rename_homework_item(self.class_id, self.item_title, title)
        except ValueError as error:
            show_error(self.window_ref, str(error))
            return
        self.item_title = title
        self.header.set_title(title)
        self.toast("已保存")
        self.window_ref.request_sync()
        self.refresh()

    def delete_item(self) -> None:
        count = len(self.stats.days) if self.stats else 0
        if not confirm(self.window_ref, "删除",
                       f"删除「{self.item_title}」的全部 {count} 次布置及收缴记录？"):
            return
        self.ctx.repo.delete_homework_item(self.class_id, self.item_title)
        self.toast("已删除")
        self.window_ref.request_sync()
        self.go_back()

    def delete_day(self, column: int) -> None:
        stats = self.stats
        if stats is None:
            return
        label = day_label(stats.days[column].created_at)
        if not confirm(self.window_ref, "删除", f"删除 {label} 这一列及当天的收缴记录？"):
            return
        self.ctx.repo.delete_homework(stats.days[column].id)
        self.toast("已删除")
        self.window_ref.request_sync()
        self.refresh()

    def open_scan(self, column: int) -> None:
        from app.ui.scan_page import ScanPage

        stats = self.stats
        if stats is None:
            return
        page = ScanPage(self.ctx, self.window_ref, stats.days[column].id, self.class_id,
                        self.class_name)
        self.window_ref.home_stack.push(page)

    def open_report(self, column: int) -> None:
        from app.ui.report_page import ReportPage

        stats = self.stats
        if stats is None:
            return
        page = ReportPage(self.ctx, self.window_ref, stats.days[column].id, self.class_id,
                          self.class_name)
        self.window_ref.home_stack.push(page)

    def export_stats(self) -> None:
        stats = self.stats
        if stats is None or stats.is_empty():
            self.toast("还没有布置，先加一天吧", "warning")
            return
        export_homework_stats(self.window_ref, self.ctx, [stats], self.class_name)
