from __future__ import annotations

from PyQt5.QtCore import QTimer, Qt, pyqtSignal
from PyQt5.QtGui import QColor
from PyQt5.QtWidgets import (
    QFrame,
    QHBoxLayout,
    QScrollArea,
    QVBoxLayout,
    QWidget,
)

from app import APP_EDITION, APP_VERSION
from app.config import AppContext
from app.core.daykey import label as day_label
from app.core.models import HomeworkItem
from app.ui.dialogs import ConfirmDialog, NewHomeworkItemDialog
from app.ui.theme import (
    SUCCESS,
    TEXT_MUTED,
    TEXT_PRIMARY,
    TEXT_SECONDARY,
    Chip,
    FrostedPanel,
    ProgressLine,
    app_font,
    title_font,
)
from app.ui.widgets import (
    GLYPH_CLOSE,
    GLYPH_DOCUMENT,
    GLYPH_PLUS,
    Select,
    icon_button,
    make_label,
    push_button,
)

CARD_QSS = """
#HomeworkCard {
    background: rgba(255, 255, 255, 0.055);
    border: 1px solid rgba(255, 255, 255, 0.12);
    border-radius: 16px;
}
#HomeworkCard:hover {
    background: rgba(255, 255, 255, 0.085);
    border-color: rgba(255, 255, 255, 0.20);
}
"""

CARD_MAX_WIDTH = 1120
CHIP_LIMIT = 6


class HomeworkItemCard(QWidget):
    """作业项卡片：抬头、布置日胶囊、最近一列进度与三个入口。"""

    scan_clicked = pyqtSignal()
    stats_clicked = pyqtSignal()
    delete_clicked = pyqtSignal()

    def __init__(self, item: HomeworkItem, parent: QWidget | None = None):
        super().__init__(parent)
        self.item = item
        self.setObjectName("HomeworkCard")
        self.setAttribute(Qt.WA_StyledBackground, True)
        self.setStyleSheet(CARD_QSS)

        row = QHBoxLayout(self)
        row.setContentsMargins(18, 14, 16, 14)
        row.setSpacing(16)
        row.addLayout(self._build_body(), 1)
        row.addLayout(self._build_actions())

    def _build_body(self) -> QVBoxLayout:
        body = QVBoxLayout()
        body.setContentsMargins(0, 0, 0, 0)
        body.setSpacing(7)
        body.addWidget(make_label(self.item.title, 12, True, TEXT_PRIMARY))

        latest = self.item.days[-1]
        parts = [self.item.subject, f"{self.item.day_count()} 次布置",
                 f"最近 {day_label(self.item.latest_created_at)}"]
        subtitle = " · ".join(part for part in parts if part)
        body.addWidget(make_label(subtitle, 9, False, TEXT_SECONDARY))

        chips = QHBoxLayout()
        chips.setContentsMargins(0, 1, 0, 1)
        chips.setSpacing(6)
        for day in self.item.days[:CHIP_LIMIT]:
            chip = Chip(day_label(day.created_at), dot=None, parent=self, height=22)
            chip.setFont(app_font(8))
            chips.addWidget(chip)
        hidden = self.item.day_count() - CHIP_LIMIT
        if hidden > 0:
            more = Chip(f"+{hidden}", dot=None, parent=self, height=22)
            more.setFont(app_font(8))
            more.set_colors(TEXT_MUTED, QColor(255, 255, 255, 14), QColor(255, 255, 255, 20))
            chips.addWidget(more)
        chips.addStretch(1)
        body.addLayout(chips)

        progress = QHBoxLayout()
        progress.setContentsMargins(0, 0, 0, 0)
        progress.setSpacing(10)
        bar = ProgressLine(self, height=6)
        total = latest.total_students
        bar.set_ratio(latest.submitted_count / total if total > 0 else 0.0)
        progress.addWidget(bar, 1)
        done = total > 0 and latest.submitted_count >= total
        progress.addWidget(make_label(f"已交 {latest.submitted_count} / {total}", 9, False,
                                      SUCCESS if done else TEXT_SECONDARY))
        body.addLayout(progress)
        return body

    def _build_actions(self) -> QVBoxLayout:
        actions = QVBoxLayout()
        actions.setContentsMargins(0, 0, 0, 0)
        actions.setSpacing(6)
        scan = push_button("扫码", "primary", height=30, min_width=76, parent=self)
        scan.setFont(app_font(9, True))
        scan.clicked.connect(self.scan_clicked.emit)
        actions.addWidget(scan)
        stats = push_button("统计", "ghost", height=30, min_width=76, parent=self)
        stats.setFont(app_font(9))
        stats.clicked.connect(self.stats_clicked.emit)
        actions.addWidget(stats)
        remove = push_button("删除", "danger", height=30, min_width=76, parent=self)
        remove.setFont(app_font(9))
        remove.clicked.connect(self.delete_clicked.emit)
        actions.addWidget(remove)
        return actions


class HomeworkSheet(FrostedPanel):
    """班级页：以作业项为单位列出卡片，扫码 / 统计 / 删除都在卡片上。"""

    closed = pyqtSignal()
    changed = pyqtSignal()
    scan_requested = pyqtSignal(int, int)
    stats_requested = pyqtSignal(int, str)
    export_requested = pyqtSignal(int, str)
    notify = pyqtSignal(str, str, str)

    def __init__(self, parent: QWidget, ctx: AppContext):
        super().__init__(parent, radius=22,
                         tint_top=QColor(20, 26, 35, 240),
                         tint_bottom=QColor(8, 12, 18, 250),
                         border=QColor(255, 255, 255, 40),
                         padding=18, spacing=10)
        self.ctx = ctx
        self.class_id = 0
        self._items: list[HomeworkItem] = []

        self.body.addLayout(self._build_header())
        self.body.addWidget(self._build_subtitle_row())
        self.body.addWidget(self._build_cards_area(), 1)

    def _build_header(self) -> QHBoxLayout:
        header = QHBoxLayout()
        header.setContentsMargins(0, 0, 0, 0)
        header.setSpacing(10)
        title = make_label("作业统计", 16, True, TEXT_PRIMARY)
        title.setFont(title_font(17))
        header.addWidget(title)
        caption = QWidget(self)
        caption_layout = QVBoxLayout(caption)
        caption_layout.setContentsMargins(0, 0, 0, 0)
        caption_layout.setSpacing(0)
        caption_layout.addStretch(1)
        caption_layout.addWidget(make_label(f"{APP_EDITION} v{APP_VERSION}", 8, False,
                                            TEXT_MUTED))
        caption_layout.addSpacing(4)
        header.addWidget(caption)

        self.class_select = Select(self, height=32)
        self.class_select.setFixedWidth(180)
        self.class_select.currentIndexChanged.connect(self._on_class_changed)
        header.addWidget(self.class_select)
        header.addStretch(1)

        create = push_button("新建作业项", "primary", GLYPH_PLUS, height=34, min_width=128,
                             parent=self)
        create.setFont(app_font(9, True))
        create.clicked.connect(self.create_item)
        header.addWidget(create)
        export = push_button("导出作业统计", "ghost", GLYPH_DOCUMENT, height=34, min_width=132,
                             parent=self)
        export.setFont(app_font(9))
        export.clicked.connect(lambda: self.export_requested.emit(self.class_id, ""))
        header.addWidget(export)
        close = icon_button(GLYPH_CLOSE, "收起作业统计", 30, self)
        close.clicked.connect(self.request_close)
        header.addWidget(close)
        return header

    def _build_subtitle_row(self) -> QWidget:
        row = QWidget(self)
        layout = QHBoxLayout(row)
        layout.setContentsMargins(0, 0, 0, 0)
        layout.setSpacing(8)
        self.subtitle = make_label("", 9, False, TEXT_SECONDARY)
        layout.addWidget(self.subtitle)
        self.hint = make_label("", 8, False, TEXT_MUTED)
        layout.addWidget(self.hint)
        layout.addStretch(1)
        return row

    def _build_cards_area(self) -> QWidget:
        self.scroll = QScrollArea(self)
        self.scroll.setWidgetResizable(True)
        self.scroll.setFrameShape(QFrame.NoFrame)
        self.scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.scroll.setStyleSheet("background: transparent; border: none;")
        self.scroll.viewport().setStyleSheet("background: transparent;")

        host = QWidget()
        host.setStyleSheet("background: transparent;")
        outer = QHBoxLayout(host)
        outer.setContentsMargins(0, 0, 6, 0)
        outer.setSpacing(0)
        outer.addStretch(1)
        self.cards_column = QWidget(host)
        self.cards_column.setMaximumWidth(CARD_MAX_WIDTH)
        self.cards_column.setStyleSheet("background: transparent;")
        self.cards_layout = QVBoxLayout(self.cards_column)
        self.cards_layout.setContentsMargins(0, 0, 0, 0)
        self.cards_layout.setSpacing(10)
        self.cards_layout.setAlignment(Qt.AlignTop)
        outer.addWidget(self.cards_column, 8)
        outer.addStretch(1)
        self.scroll.setWidget(host)

        self.empty_label = make_label("", 10, False, TEXT_MUTED)
        self.empty_label.setAlignment(Qt.AlignCenter)
        self.empty_label.setWordWrap(True)

        wrapper = QWidget(self)
        layout = QVBoxLayout(wrapper)
        layout.setContentsMargins(0, 0, 0, 0)
        layout.setSpacing(8)
        layout.addWidget(self.scroll, 1)
        layout.addWidget(self.empty_label)
        self.scroll.hide()
        return wrapper

    def open_sheet(self, create: bool = False) -> None:
        self._reload_classes()
        self.refresh()
        self.show()
        self.raise_()
        if create:
            QTimer.singleShot(0, self.create_item)

    def request_close(self) -> None:
        self.close_sheet()

    def close_sheet(self) -> None:
        if not self.isVisible():
            return
        self.hide()
        self.closed.emit()

    def _reload_classes(self) -> None:
        summaries = self.ctx.repo.class_summaries()
        preferred = int(self.ctx.settings.active_class_id or 0)
        if not preferred:
            summary = self.ctx.repo.homework_summary(
                int(self.ctx.settings.active_homework_id or 0))
            preferred = summary.class_id if summary is not None else 0
        self.class_select.blockSignals(True)
        self.class_select.clear()
        for row in summaries:
            self.class_select.addItem(row.name, row.id)
        index = self.class_select.findData(preferred)
        if index < 0 and self.class_select.count():
            index = 0
        self.class_select.setCurrentIndex(index)
        self.class_select.blockSignals(False)
        self.class_id = int(self.class_select.currentData() or 0)

    def _on_class_changed(self, _index: int) -> None:
        self.class_id = int(self.class_select.currentData() or 0)
        self.ctx.settings.active_class_id = self.class_id
        self.refresh()

    def _clear_cards(self) -> None:
        while self.cards_layout.count():
            item = self.cards_layout.takeAt(0)
            widget = item.widget()
            if widget is not None:
                widget.deleteLater()

    def refresh(self) -> None:
        self.class_id = int(self.class_select.currentData() or 0)
        self._items = self.ctx.repo.homework_items(self.class_id) if self.class_id else []
        self._clear_cards()
        for item in self._items:
            card = HomeworkItemCard(item, self.cards_column)
            card.scan_clicked.connect(lambda it=item: self._scan_item(it))
            card.stats_clicked.connect(lambda it=item: self.stats_requested.emit(self.class_id,
                                                                                 it.title))
            card.delete_clicked.connect(lambda it=item: self._delete_item(it))
            self.cards_layout.addWidget(card)

        school_class = self.ctx.repo.get_class(self.class_id) if self.class_id else None
        students = len(self.ctx.repo.list_students(self.class_id)) if self.class_id else 0
        if school_class is not None:
            self.subtitle.setText(f"{school_class.name} · {students} 名学生 · "
                                  f"{len(self._items)} 个作业项")
        else:
            self.subtitle.setText("还没有班级")
        self.hint.setText("" if self._items else "每次布置占一列，同名作业项会自动归到一起")

        has_items = bool(self._items)
        self.scroll.setVisible(has_items)
        self.empty_label.setVisible(not has_items)
        if not has_items:
            self.empty_label.setText(
                "还没有作业项\n点右上角「新建作业项」开始，名字可以复用（如「数学大本」）"
                if school_class is not None
                else "还没有班级\n新建作业项时可以直接输入新的班级名称")

    def _current_class_name(self) -> str:
        school_class = self.ctx.repo.get_class(self.class_id) if self.class_id else None
        return school_class.name if school_class else ""

    def create_item(self) -> None:
        dialog = NewHomeworkItemDialog(self.window(), self.ctx,
                                       default_class=self._current_class_name())
        if not dialog.exec():
            return
        values = dialog.values()
        try:
            school_class = self.ctx.repo.class_by_name(values["class_name"])
            if school_class is None:
                school_class = self.ctx.repo.create_class(values["class_name"])
            day_id = self.ctx.repo.create_homework_item(school_class.id, values["title"],
                                                        values["subject"], values["note"])
        except ValueError as error:
            self.notify.emit("新建作业项失败", str(error), "error")
            return
        self.ctx.settings.active_class_id = school_class.id
        self._reload_classes()
        self.refresh()
        self.changed.emit()
        self.notify.emit("作业项已创建", f"{school_class.name} · {values['title']}", "success")
        self.scan_requested.emit(day_id, school_class.id)

    def _scan_item(self, item: HomeworkItem) -> None:
        try:
            day_id = self.ctx.repo.add_homework_day(self.class_id, item.title, item.subject, None)
        except ValueError as error:
            self.notify.emit("打不开今天的布置", str(error), "error")
            return
        self.scan_requested.emit(day_id, self.class_id)

    def _delete_item(self, item: HomeworkItem) -> None:
        dialog = ConfirmDialog(self.window(), "删除作业项",
                               f"删除「{item.title}」的全部 {item.day_count()} 次布置及收缴记录？",
                               "删除", "取消", danger=True)
        if not dialog.exec():
            return
        self.ctx.repo.delete_homework_item(self.class_id, item.title)
        self.refresh()
        self.changed.emit()
        self.notify.emit("已删除作业项", item.title, "warning")
