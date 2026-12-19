from __future__ import annotations

from pathlib import Path

from PyQt5.QtCore import Qt
from PyQt5.QtWidgets import QHBoxLayout, QWidget

from qfluentwidgets import ComboBox, FluentIcon, PushButton

from app.core.qrlayout import (
    DEFAULT_DPI,
    MAX_GRID_SIDE,
    MIN_BLOCK_MM,
    PRESETS,
    SheetLayout,
    block_mm_for,
)
from app.core.qrsheet import QrEntry, build_entries, sheet_file_name
from app.ui.base import BasePage
from app.ui.dialogs import Field, FormDialog, show_error
from app.ui.preview import PaperPreview
from app.ui.qrsheet_render import export_pdf, export_png, print_sheet, render_page_image
from app.ui.tasks import run_async
from app.ui.theme import TEXT_MUTED, TEXT_PRIMARY, TEXT_SECONDARY, GlassCard
from app.ui.widgets import (
    icon_button,
    make_label,
    outline_button,
)


class QrSheetPage(BasePage):
    # 预览位图固定按 120DPI 出图，控件按比例平滑缩放：拉窗口时不用重画，翻页也快
    PREVIEW_DPI = 120

    def __init__(self, ctx, window, class_id: int, class_name: str,
                 parent: QWidget | None = None):
        super().__init__(ctx, window, "二维码打印", f"{class_name} · A4 排版", show_back=True,
                         parent=parent)
        self.class_id = class_id
        self.class_name = class_name
        self.entries: list[QrEntry] = []
        self.page_index = 0
        self.layout_preset = "LARGE"
        self.fixed_grid: tuple[int, int] | None = None
        self.last_export: Path | None = None

        self.layout = self._build_layout()
        self.page_count = 0

        toolbar = GlassCard(radius=20, padding=12)
        row = QHBoxLayout()
        row.setSpacing(10)
        row.addWidget(make_label("排版", 10, True, TEXT_PRIMARY))
        self.preset_combo = ComboBox()
        self.preset_combo.setFont(self.font())
        self.preset_combo.addItems([preset.label for preset in PRESETS] + ["自定义行列"])
        self.preset_combo.setFixedHeight(34)
        self.preset_combo.setMinimumWidth(150)
        self.preset_combo.currentIndexChanged.connect(self._on_preset_changed)
        row.addWidget(self.preset_combo)
        row.addStretch(1)
        self.prev_button = outline_button("上一页", FluentIcon.PAGE_LEFT)
        self.prev_button.clicked.connect(lambda: self.turn_page(-1))
        self.page_label = make_label("第 1 / 1 页", 10, True, TEXT_SECONDARY)
        self.page_label.setAlignment(Qt.AlignCenter)
        self.page_label.setMinimumWidth(110)
        self.next_button = outline_button("下一页", FluentIcon.PAGE_RIGHT)
        self.next_button.clicked.connect(lambda: self.turn_page(1))
        row.addWidget(self.prev_button)
        row.addWidget(self.page_label)
        row.addWidget(self.next_button)
        toolbar.layout.addLayout(row)

        info_row = QHBoxLayout()
        self.info_label = make_label("", 9, False, TEXT_MUTED)
        info_row.addWidget(self.info_label)
        info_row.addStretch(1)
        self.print_button = icon_button(FluentIcon.PRINT, "打印")
        self.print_button.clicked.connect(self.print_now)
        self.pdf_button = icon_button(FluentIcon.SAVE_AS, "导出 PDF")
        self.pdf_button.clicked.connect(lambda: self.export("pdf"))
        self.png_button = icon_button(FluentIcon.IMAGE_EXPORT, "导出图片（当前页）")
        self.png_button.clicked.connect(lambda: self.export("png"))
        info_row.addWidget(self.print_button)
        info_row.addWidget(self.pdf_button)
        info_row.addWidget(self.png_button)
        toolbar.layout.addLayout(info_row)
        self.column.add(toolbar)

        preview_card = GlassCard(radius=20, padding=10)
        self.preview = PaperPreview()
        self.column.add(preview_card, 1)
        preview_card.layout.addWidget(self.preview, 1)

        # 底栏只在导出之后出现（上传按钮 + 保存路径），平时把高度留给预览
        footer = QHBoxLayout()
        self.export_label = make_label("", 9, False, TEXT_MUTED)
        footer.addWidget(self.export_label, 1)
        self.upload_button = PushButton(self)
        self.upload_button.setText("上传到云存储")
        self.upload_button.setIcon(FluentIcon.CLOUD)
        self.upload_button.setVisible(False)
        self.upload_button.clicked.connect(self.upload_last_export)
        footer.addWidget(self.upload_button)
        self.footer_layout.addLayout(footer)

        self.load_entries()

    def _build_layout(self, dpi: int = DEFAULT_DPI) -> SheetLayout:
        if self.fixed_grid:
            return SheetLayout.for_fixed_grid(self.fixed_grid[0], self.fixed_grid[1], dpi)
        return SheetLayout.for_preset(self.layout_preset, dpi)

    def load_entries(self) -> None:
        self.start_busy("正在生成二维码…")

        def work():
            students = self.ctx.repo.list_students(self.class_id)
            from app.core.crypto import QrCrypto

            crypto = QrCrypto(self.ctx.settings.effective_secret(), self.ctx.settings.issuer)
            return build_entries(students, crypto)

        def done(entries):
            self.stop_busy()
            self.entries = entries
            if not entries:
                self.toast("该班级暂无学生", "warning")
                self.go_back()
                return
            self.page_index = 0
            self.refresh_layout()

        def failed(error):
            self.stop_busy()
            show_error(self.window_ref, str(error))

        run_async(work, done, failed, self)

    def refresh_layout(self) -> None:
        self.layout = self._build_layout()
        self.page_count = self.layout.page_count(len(self.entries))
        self.page_count = max(1, self.page_count)
        self.page_index = max(0, min(self.page_index, self.page_count - 1))
        largest = max((entry.matrix.size for entry in self.entries), default=21)
        actual_mm = self.layout.actual_mm(largest)
        self.info_label.setText(
            f"{self.page_count} 页 · {self.layout.columns}×{self.layout.rows} · "
            f"{self.layout.page_capacity}/页 · 码 {actual_mm / 10:.1f}cm · "
            f"共 {len(self.entries)} 人")
        self.prev_button.setEnabled(self.page_index > 0)
        self.next_button.setEnabled(self.page_index < self.page_count - 1)
        self.page_label.setText(f"第 {self.page_index + 1} / {self.page_count} 页")
        self.render_preview()

    def render_preview(self, direction: int = 0) -> None:
        from app.core.qrsheet import slice_page

        # 预览只换 DPI，行列与 300DPI 版面一致（尺寸按毫米推导）
        layout = self.layout.with_dpi(self.PREVIEW_DPI)
        page_entries = slice_page(self.entries, self.layout, self.page_index)
        image = render_page_image(layout, page_entries)
        self.preview.set_image(image, direction=direction, animate=True)

    def turn_page(self, delta: int) -> None:
        target = self.page_index + delta
        if 0 <= target < self.page_count:
            self.page_index = target
            self.page_label.setText(f"第 {self.page_index + 1} / {self.page_count} 页")
            self.prev_button.setEnabled(self.page_index > 0)
            self.next_button.setEnabled(self.page_index < self.page_count - 1)
            self.render_preview(direction=delta)

    def _on_preset_changed(self, index: int) -> None:
        if index >= len(PRESETS):
            dialog = FormDialog(self.window_ref, "自定义行列", [
                Field("columns", "列数", value="4"),
                Field("rows", "行数", value="6"),
            ], validator=self._validate_grid)
            if not dialog.exec():
                self.preset_combo.setCurrentIndex(
                    [preset.name for preset in PRESETS].index(self.layout_preset))
                return
            values = dialog.values()
            self.fixed_grid = (int(values["columns"]), int(values["rows"]))
            self.preset_combo.setCurrentIndex(len(PRESETS))
        else:
            self.layout_preset = PRESETS[index].name
            self.fixed_grid = None
        self.page_index = 0
        self.refresh_layout()

    @staticmethod
    def _validate_grid(values: dict) -> str | None:
        try:
            columns = int(values["columns"])
            rows = int(values["rows"])
        except ValueError:
            return "请输入整数行列数"
        if not (1 <= columns <= MAX_GRID_SIDE and 1 <= rows <= MAX_GRID_SIDE):
            return f"行列数需在 1-{MAX_GRID_SIDE} 之间"
        block = block_mm_for(columns, rows)
        if block < MIN_BLOCK_MM:
            return (f"这个行列太密，二维码只剩 {block / 10:.1f}cm；"
                    f"至少要 {MIN_BLOCK_MM / 10:.1f}cm 才扫得动")
        return None

    def _export_dir(self) -> Path:
        base = self.ctx.settings.export_dir
        base.mkdir(parents=True, exist_ok=True)
        return base

    def export(self, kind: str) -> None:
        if not self.entries:
            self.toast("该班级暂无学生", "warning")
            return
        target_dir = self._export_dir()
        base_name = sheet_file_name(self.class_name)
        target = target_dir / (base_name + (".pdf" if kind == "pdf" else ".png"))
        layout = self._build_layout()
        self.start_busy("正在生成…")

        def work():
            if kind == "pdf":
                pages = export_pdf(target, self.entries, layout)
                return pages, target
            page_entries = self.entries[self.page_index * self.layout.page_capacity:]
            current = page_entries[:self.layout.page_capacity]
            if self.page_count == 1:
                pages = export_png(target, current, layout)
                return pages, target
            single = target.with_name(f"{target.stem}-第{self.page_index + 1}页{target.suffix}")
            pages = export_png(single, current, layout)
            return pages, single

        def done(result):
            self.stop_busy()
            pages, path = result
            self.last_export = path
            self.export_label.setText(f"已保存到：{path}")
            self.upload_button.setVisible(True)
            self.show_footer()
            self.toast(f"已导出 {pages} 页到 {path.name}")
            self.window_ref.remember_export(path)

        def failed(error):
            self.stop_busy()
            self.toast(f"导出失败：{error}", "error")

        run_async(work, done, failed, self)

    def print_now(self) -> None:
        if not self.entries:
            return
        try:
            print_sheet(self.entries, self._build_layout(), self.window_ref)
        except Exception as error:  # noqa: BLE001 - 打印失败直接提示
            self.toast(f"打印失败：{error}", "error")

    def upload_last_export(self) -> None:
        path = self.last_export
        if path is None or not Path(path).is_file():
            self.toast("请先导出文件", "warning")
            return
        self.upload_button.setEnabled(False)

        def work():
            return self.ctx.storage.upload_path(Path(path), class_name=self.class_name,
                                                title=f"{self.class_name} 学生二维码")

        def done(file):
            self.upload_button.setEnabled(True)
            self.toast(f"已上传到云存储：{file.display_name}")
            self.window_ref.notify_cloud_changed()

        def failed(error):
            self.upload_button.setEnabled(True)
            self.toast(f"上传失败：{error}", "error")

        run_async(work, done, failed, self)
