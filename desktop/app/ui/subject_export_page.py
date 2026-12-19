from __future__ import annotations

from datetime import datetime
from pathlib import Path

from PyQt5.QtCore import QDate, Qt
from PyQt5.QtWidgets import QHBoxLayout, QHeaderView, QTableWidgetItem, QWidget

from qfluentwidgets import ComboBox, DateEdit, FluentIcon, PushButton, TableWidget

from app.core.export import build_subject_xlsx, format_month_day, subject_file_name
from app.core.models import SubjectCell
from app.ui.base import BasePage
from app.ui.dialogs import show_error
from app.ui.tasks import run_async
from app.ui.theme import TEXT_MUTED, TEXT_PRIMARY, TEXT_SECONDARY, GlassCard
from app.ui.widgets import make_label, outline_button, primary_button


class SubjectExportPage(BasePage):
    PREVIEW_LIMIT = 200

    def __init__(self, ctx, window, class_id: int, class_name: str,
                 parent: QWidget | None = None):
        subtitle = f"{class_name} · 按学科导出名单矩阵" if class_name else "按学科导出名单矩阵"
        super().__init__(ctx, window, "导出科目统计", subtitle, show_back=True, parent=parent)
        self.class_id = class_id
        self.class_name = class_name
        self.cells: list[SubjectCell] = []
        self.last_export: Path | None = None
        self.range_start = 0
        self.range_end = 0

        filters = GlassCard(radius=20, padding=16)
        row = QHBoxLayout()
        row.setSpacing(10)
        row.addWidget(make_label("学科", 10, True, TEXT_PRIMARY))
        self.subject_combo = ComboBox(self)
        self.subject_combo.setFixedHeight(34)
        self.subject_combo.setMinimumWidth(140)
        self.subject_combo.currentIndexChanged.connect(lambda _index: self.refresh())
        row.addWidget(self.subject_combo)

        row.addSpacing(8)
        row.addWidget(make_label("班级", 10, True, TEXT_PRIMARY))
        self.class_combo = ComboBox(self)
        self.class_combo.setFixedHeight(34)
        self.class_combo.setMinimumWidth(150)
        self.class_combo.currentIndexChanged.connect(lambda _index: self.on_class_changed())
        row.addWidget(self.class_combo)
        row.addStretch(1)
        filters.layout.addLayout(row)

        date_row = QHBoxLayout()
        date_row.setSpacing(10)
        date_row.addWidget(make_label("开始日期", 10, True, TEXT_PRIMARY))
        self.start_edit = DateEdit(self)
        self.start_edit.setDate(QDate.currentDate().addMonths(-1))
        self.start_edit.setCalendarPopup(True)
        self.start_edit.setDisplayFormat("yyyy-MM-dd")
        self.start_edit.setFixedHeight(34)
        self.start_edit.setMinimumWidth(158)
        self.start_edit.dateChanged.connect(self.on_date_changed)
        date_row.addWidget(self.start_edit)
        date_row.addWidget(make_label("结束日期", 10, True, TEXT_PRIMARY))
        self.end_edit = DateEdit(self)
        self.end_edit.setDate(QDate.currentDate())
        self.end_edit.setCalendarPopup(True)
        self.end_edit.setDisplayFormat("yyyy-MM-dd")
        self.end_edit.setFixedHeight(34)
        self.end_edit.setMinimumWidth(158)
        self.end_edit.dateChanged.connect(self.on_date_changed)
        date_row.addWidget(self.end_edit)
        self.all_time_button = outline_button("全部时间", FluentIcon.HISTORY)
        self.all_time_button.clicked.connect(self.use_all_time)
        date_row.addWidget(self.all_time_button)
        date_row.addStretch(1)
        self.status_label = make_label("正在加载…", 9, False, TEXT_MUTED)
        date_row.addWidget(self.status_label)
        filters.layout.addLayout(date_row)
        self.column.add(filters)

        self.table_card = GlassCard(radius=20, padding=10)
        self.table = TableWidget(self)
        self.table.verticalHeader().hide()
        self.table.setBorderVisible(False)
        self.table.setEditTriggers(TableWidget.NoEditTriggers)
        self.table.setMinimumHeight(260)
        self.table.horizontalHeader().setSectionResizeMode(QHeaderView.Stretch)
        self.table_card.layout.addWidget(self.table)
        self.table_card.setMinimumHeight(280)
        self.column.add(self.table_card, 1)

        self.empty = make_label("该范围内没有可导出的作业", 11, True, TEXT_SECONDARY)
        self.empty.setAlignment(Qt.AlignCenter)
        self.empty.setMinimumHeight(160)
        self.empty.hide()
        self.column.add(self.empty)
        self.column.add_stretch()

        self.show_footer()
        footer = QHBoxLayout()
        self.export_label = make_label("", 9, False, TEXT_MUTED)
        footer.addWidget(self.export_label, 1)
        self.upload_button = PushButton(self)
        self.upload_button.setText("上传到云存储")
        self.upload_button.setIcon(FluentIcon.CLOUD)
        self.upload_button.setEnabled(False)
        self.upload_button.clicked.connect(self.upload_export)
        footer.addWidget(self.upload_button)
        self.excel_button = primary_button("导出 Excel", FluentIcon.SAVE_AS)
        self.excel_button.clicked.connect(self.export_excel)
        footer.addWidget(self.excel_button)
        self.footer_layout.addLayout(footer)

        self.load_classes()

    def on_show(self) -> None:
        self.refresh()

    def load_classes(self) -> None:
        classes = self.ctx.repo.class_summaries()
        self.class_combo.blockSignals(True)
        self.class_combo.clear()
        self.class_combo.addItem("全部班级")
        for item in classes:
            self.class_combo.addItem(item.name)
        if self.class_id > 0:
            current = next((item for item in classes if item.id == self.class_id), None)
            if current is not None:
                self.class_combo.setCurrentText(current.name)
        self.class_combo.blockSignals(False)
        self.on_class_changed()

    def selected_class_id(self) -> int:
        name = self.class_combo.currentText()
        if not name or name == "全部班级":
            return 0
        entity = self.ctx.repo.class_by_name(name)
        return entity.id if entity else 0

    def on_class_changed(self) -> None:
        class_id = self.selected_class_id()
        subjects = self.ctx.repo.list_subjects(class_id)
        self.subject_combo.blockSignals(True)
        current = self.subject_combo.currentText()
        self.subject_combo.clear()
        self.subject_combo.addItems(subjects)
        if current in subjects:
            self.subject_combo.setCurrentText(current)
        self.subject_combo.blockSignals(False)
        self.refresh()

    def on_date_changed(self, _date=None) -> None:
        self.range_start = 0
        self.range_end = 0
        self.refresh()

    def use_all_time(self) -> None:
        self.range_start = 0
        self.range_end = 0
        self.refresh()

    def _range(self) -> tuple[int, int]:
        if self.range_start or self.range_end:
            return self.range_start, self.range_end
        start = self.start_edit.date()
        end = self.end_edit.date()
        if start > end:
            start, end = end, start
        start_dt = datetime(start.year(), start.month(), start.day(), 0, 0, 0)
        end_dt = datetime(end.year(), end.month(), end.day(), 23, 59, 59)
        return int(start_dt.timestamp() * 1000), int(end_dt.timestamp() * 1000)

    def refresh(self) -> None:
        subject = self.subject_combo.currentText().strip()
        if not subject:
            self.cells = []
            self.render_preview()
            self.status_label.setText("该范围内没有可导出的作业")
            return
        class_id = self.selected_class_id()
        start, end = self._range()

        def work():
            return self.ctx.repo.list_subject_cells(subject, class_id, start, end)

        def done(cells):
            self.cells = cells
            self.render_preview()

        run_async(work, done, lambda error: show_error(self.window_ref, str(error)), self)

    def render_preview(self) -> None:
        columns: list[tuple[int, str, int]] = []
        rows: dict[tuple[int, str], dict] = {}
        for cell in self.cells:
            if all(item[0] != cell.homework_id for item in columns):
                columns.append((cell.homework_id, cell.homework_title, cell.homework_created_at))
            key = (cell.class_id, cell.student_no)
            row = rows.get(key)
            if row is None:
                row = {"class": cell.class_name, "no": cell.student_no,
                       "name": cell.student_name, "cells": {}}
                rows[key] = row
            row["cells"][cell.homework_id] = cell.submitted
        columns.sort(key=lambda item: (item[2], item[0]))
        show_class = len({row["class"] for row in rows.values()}) > 1
        headers = ["序号"]
        if show_class:
            headers.append("班级")
        headers += ["学号", "姓名"]
        for _homework_id, title, created in columns:
            date = format_month_day(created)
            headers.append(f"{(title or '作业').strip()}({date})" if date else (title or "作业"))

        self.table.clear()
        self.table.setColumnCount(len(headers))
        self.table.setHorizontalHeaderLabels(headers)
        visible_rows = list(rows.values())[:self.PREVIEW_LIMIT]
        self.table.setRowCount(len(visible_rows))
        for index, row in enumerate(visible_rows, start=1):
            cells = [str(index)]
            if show_class:
                cells.append(row["class"])
            cells += [row["no"], row["name"]]
            for homework_id, _title, _created in columns:
                cells.append("✓" if row["cells"].get(homework_id) else "✗")
            for column, text in enumerate(cells):
                item = QTableWidgetItem(text)
                item.setTextAlignment(Qt.AlignCenter if column != 2 else
                                      (Qt.AlignVCenter | Qt.AlignLeft))
                self.table.setItem(index - 1, column, item)
        has_data = bool(self.cells)
        self.table_card.setVisible(has_data)
        self.empty.setVisible(not has_data)
        self.excel_button.setEnabled(has_data)
        if has_data:
            suffix = (f" · 仅预览前 {self.PREVIEW_LIMIT} 行"
                      if len(rows) > self.PREVIEW_LIMIT else "")
            self.status_label.setText(f"{len(rows)} 名学生 · {len(columns)} 次作业{suffix}")
        else:
            self.status_label.setText("该范围内没有可导出的作业")
        self.relayout()

    def export_excel(self) -> None:
        subject = self.subject_combo.currentText().strip()
        if not subject or not self.cells:
            self.toast("该范围内没有可导出的作业", "warning")
            return
        class_id = self.selected_class_id()
        class_name = self.class_combo.currentText() if class_id else ""
        start, end = self._range()
        target_dir = self.ctx.settings.export_dir
        target_dir.mkdir(parents=True, exist_ok=True)
        name = subject_file_name(class_name, subject, start, end)
        path = target_dir / f"{name}.xlsx"
        cells = list(self.cells)
        self.start_busy("正在生成 Excel…")

        def work():
            path.write_bytes(build_subject_xlsx(subject, cells))
            return path

        def done(result):
            self.stop_busy()
            self.last_export = result
            self.export_label.setText(f"已导出：{result.name}")
            self.upload_button.setEnabled(True)
            self.toast(f"已导出：{result.name}")
            self.window_ref.remember_export(result)
            if self.ctx.settings.auto_upload:
                self.upload_export(silent=True)

        def failed(error):
            self.stop_busy()
            self.toast(f"导出失败：{error}", "error")

        run_async(work, done, failed, self)

    def upload_export(self, silent: bool = False) -> None:
        path = self.last_export
        if path is None or not Path(path).is_file():
            if not silent:
                self.toast("请先导出 Excel", "warning")
            return
        self.upload_button.setEnabled(False)
        subject = self.subject_combo.currentText().strip()

        def work():
            return self.ctx.storage.upload_path(Path(path), class_name=self.class_name,
                                                title=f"{subject} 科目统计")

        def done(file):
            self.upload_button.setEnabled(True)
            self.toast(f"已上传到云存储：{file.display_name}")
            self.window_ref.notify_cloud_changed()

        def failed(error):
            self.upload_button.setEnabled(True)
            if silent:
                self.ctx.storage.queue_upload(Path(path), Path(path).name,
                                              class_name=self.class_name,
                                              title=f"{subject} 科目统计")
            self.toast(f"上传失败：{error}", "error")

        run_async(work, done, failed, self)
