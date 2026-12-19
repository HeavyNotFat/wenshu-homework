from __future__ import annotations

from pathlib import Path

from PyQt5.QtCore import Qt
from PyQt5.QtWidgets import QApplication, QHBoxLayout, QVBoxLayout, QWidget

from qfluentwidgets import FluentIcon, PushButton, SegmentedWidget

from app.core.export import (
    build_csv,
    build_report_xlsx,
    build_submitted_text,
    build_unsubmitted_text,
    report_file_name,
)
from app.core.models import Student
from app.ui.base import BasePage
from app.ui.dialogs import show_error
from app.ui.tasks import run_async
from app.ui.theme import DANGER, SUCCESS, TEXT_MUTED, TEXT_PRIMARY, TEXT_SECONDARY, GlassCard
from app.ui.widgets import make_label, outline_button, primary_button


class ReportRow(QWidget):
    def __init__(self, index: int, student: Student, submitted: bool,
                 parent: QWidget | None = None):
        super().__init__(parent)
        self.setAttribute(Qt.WA_StyledBackground, False)
        layout = QHBoxLayout(self)
        layout.setContentsMargins(6, 6, 6, 6)
        layout.setSpacing(12)
        index_label = make_label(str(index), 9, False, TEXT_MUTED)
        index_label.setAlignment(Qt.AlignCenter)
        index_label.setFixedWidth(32)
        layout.addWidget(index_label)
        name_layout = QVBoxLayout()
        name_layout.setSpacing(1)
        name_layout.addWidget(make_label(student.name, 11, True, TEXT_PRIMARY))
        name_layout.addWidget(make_label(f"学号 {student.student_no}", 9, False, TEXT_SECONDARY))
        layout.addLayout(name_layout, 1)
        status = make_label("✓ 已交" if submitted else "✗ 未交", 10, True,
                            SUCCESS if submitted else DANGER)
        layout.addWidget(status)


class ReportPage(BasePage):
    def __init__(self, ctx, window, homework_id: int, class_id: int, class_name: str,
                 parent: QWidget | None = None):
        summary = ctx.repo.homework_summary(homework_id)
        title = summary.title if summary else "作业"
        self.subject = (summary.subject if summary else "") or ""
        super().__init__(ctx, window, f"未交名单 · {title}", f"{class_name} · 收缴统计",
                         show_back=True, parent=parent)
        self.homework_id = homework_id
        self.class_id = class_id
        self.class_name = class_name
        self.homework_title = title
        self.submitted: list[Student] = []
        self.unsubmitted: list[Student] = []
        self.show_submitted = False
        self.last_export: Path | None = None

        toggle_row = QHBoxLayout()
        self.segments = SegmentedWidget(self)
        self.segments.addItem("unsubmitted", "未交 0", onClick=lambda: self.switch_tab(False))
        self.segments.addItem("submitted", "已交 0", onClick=lambda: self.switch_tab(True))
        self.segments.setCurrentItem("unsubmitted")
        toggle_row.addWidget(self.segments)
        toggle_row.addStretch(1)
        self.summary_label = make_label("", 9, False, TEXT_SECONDARY)
        toggle_row.addWidget(self.summary_label)
        self.column.add_layout(toggle_row)

        self.list_card = GlassCard(radius=20, padding=10)
        self.list_layout = QVBoxLayout()
        self.list_layout.setSpacing(2)
        self.list_card.layout.addLayout(self.list_layout)
        self.column.add(self.list_card)

        self.empty = make_label("太棒了，全班都交了", 12, True, TEXT_SECONDARY)
        self.empty.setAlignment(Qt.AlignCenter)
        self.empty.setMinimumHeight(160)
        self.empty.hide()
        self.column.add(self.empty)
        self.column.add_stretch()

        self.show_footer()
        footer = QHBoxLayout()
        self.copy_button = outline_button("复制名单", FluentIcon.COPY)
        self.copy_button.clicked.connect(self.copy_list)
        footer.addWidget(self.copy_button)
        self.csv_button = outline_button("导出 CSV", FluentIcon.DOCUMENT)
        self.csv_button.clicked.connect(self.export_csv)
        footer.addWidget(self.csv_button)
        self.upload_button = PushButton(self)
        self.upload_button.setText("上传到云存储")
        self.upload_button.setIcon(FluentIcon.CLOUD)
        self.upload_button.setEnabled(False)
        self.upload_button.clicked.connect(self.upload_export)
        footer.addWidget(self.upload_button)
        footer.addStretch(1)
        self.export_label = make_label("", 9, False, TEXT_MUTED)
        footer.addWidget(self.export_label)
        self.excel_button = primary_button("导出 Excel", FluentIcon.SAVE_AS)
        self.excel_button.clicked.connect(self.export_excel)
        footer.addWidget(self.excel_button)
        self.footer_layout.addLayout(footer)

        self.refresh()

    def on_show(self) -> None:
        self.refresh()

    def refresh(self) -> None:
        def work():
            return (self.ctx.repo.list_unsubmitted(self.homework_id, self.class_id),
                    self.ctx.repo.list_submitted(self.homework_id, self.class_id))

        def done(result):
            self.unsubmitted, self.submitted = result
            self.render()

        run_async(work, done, lambda error: show_error(self.window_ref, str(error)), self)

    def switch_tab(self, submitted: bool) -> None:
        self.show_submitted = submitted
        self.render()

    def render(self) -> None:
        self.segments.setItemText("unsubmitted", f"未交 {len(self.unsubmitted)}")
        self.segments.setItemText("submitted", f"已交 {len(self.submitted)}")
        self.summary_label.setText(
            f"已交 {len(self.submitted)} · 未交 {len(self.unsubmitted)}")
        while self.list_layout.count():
            item = self.list_layout.takeAt(0)
            widget = item.widget()
            if widget is not None:
                widget.deleteLater()
        rows = self.submitted if self.show_submitted else self.unsubmitted
        for index, student in enumerate(rows, start=1):
            self.add_card(self.list_layout, ReportRow(index, student, self.show_submitted))
        self.list_card.setVisible(bool(rows))
        self.empty.setVisible(not rows)
        self.empty.setText("还没有已交记录" if self.show_submitted else "太棒了，全班都交了")
        self.copy_button.setEnabled(bool(rows))
        self.csv_button.setEnabled(bool(rows))
        self.excel_button.setEnabled(bool(self.submitted or self.unsubmitted))
        self.relayout()

    def current_text(self) -> str:
        if self.show_submitted:
            return build_submitted_text(self.class_name, self.homework_title, self.submitted)
        return build_unsubmitted_text(self.class_name, self.homework_title, self.unsubmitted)

    def copy_list(self) -> None:
        QApplication.clipboard().setText(self.current_text())
        self.toast("已复制到剪贴板")

    def export_csv(self) -> None:
        rows = self.submitted if self.show_submitted else self.unsubmitted
        target_dir = self.ctx.settings.export_dir
        target_dir.mkdir(parents=True, exist_ok=True)
        suffix = "已交名单" if self.show_submitted else "未交名单"
        path = target_dir / f"{report_file_name(self.class_name, self.homework_title)}-{suffix}.csv"
        path.write_text(build_csv(rows), encoding="utf-8")
        self.toast(f"已导出：{path.name}")
        self.window_ref.remember_export(path)

    def export_excel(self) -> None:
        if not (self.submitted or self.unsubmitted):
            return
        target_dir = self.ctx.settings.export_dir
        target_dir.mkdir(parents=True, exist_ok=True)
        path = target_dir / f"{report_file_name(self.class_name, self.homework_title)}.xlsx"
        data = build_report_xlsx
        from app.core.export import ReportData

        report = ReportData(class_name=self.class_name, homework_title=self.homework_title,
                            subject=self.subject, submitted=list(self.submitted),
                            unsubmitted=list(self.unsubmitted))
        self.start_busy("正在生成 Excel…")

        def work():
            content = data(report)
            path.write_bytes(content)
            return path

        def done(result):
            self.stop_busy()
            self.last_export = result
            self.export_label.setText(f"已保存到：{result.name}")
            self.upload_button.setEnabled(True)
            self.toast(f"已导出 {result.name}")
            self.window_ref.remember_export(result)
            if self.ctx.settings.auto_upload:
                self.upload_export(silent=True)

        def failed(error):
            self.stop_busy()
            self.toast(f"操作失败：{error}", "error")

        run_async(work, done, failed, self)

    def upload_export(self, silent: bool = False) -> None:
        path = self.last_export
        if path is None or not Path(path).is_file():
            if not silent:
                self.toast("请先导出 Excel", "warning")
            return
        self.upload_button.setEnabled(False)

        def work():
            return self.ctx.storage.upload_path(Path(path), class_name=self.class_name,
                                                title=self.homework_title)

        def done(file):
            self.upload_button.setEnabled(True)
            self.toast(f"已上传到云存储：{file.display_name}")
            self.window_ref.notify_cloud_changed()

        def failed(error):
            self.upload_button.setEnabled(True)
            if silent:
                self.ctx.storage.queue_upload(Path(path), Path(path).name,
                                              class_name=self.class_name,
                                              title=self.homework_title)
            self.toast(f"上传失败：{error}", "error")

        run_async(work, done, failed, self)
