from __future__ import annotations

from typing import Optional

from PyQt5.QtCore import QPoint, QRectF, Qt, pyqtSignal
from PyQt5.QtGui import QColor, QCursor, QPainter, QPen
from PyQt5.QtWidgets import (
    QApplication,
    QFrame,
    QHBoxLayout,
    QMenu,
    QScrollArea,
    QScrollBar,
    QSizePolicy,
    QVBoxLayout,
    QWidget,
)

from app.config import AppContext
from app.core.daykey import label as day_label
from app.core.models import HomeworkStats, Submission
from app.ui.dialogs import ConfirmDialog, TextPromptDialog
from app.ui.style import MENU_QSS
from app.ui.theme import (
    DANGER,
    SUCCESS,
    TEXT_MUTED,
    TEXT_PRIMARY,
    TEXT_SECONDARY,
    WARNING,
    FrostedPanel,
    app_font,
    title_font,
)
from app.ui.widgets import (
    GLYPH_BACK,
    GLYPH_DOCUMENT,
    GLYPH_MORE,
    GLYPH_PLUS,
    icon_button,
    make_label,
    push_button,
)

CELL_HEIGHT = 42
HEADER_HEIGHT = 56
INDEX_WIDTH = 52
NUMBER_WIDTH = 96
NAME_WIDTH = 112
LEFT_WIDTH = INDEX_WIDTH + NUMBER_WIDTH + NAME_WIDTH
DAY_WIDTH = 92
MARK_GLYPHS = {
    Submission.STATUS_ON_TIME: "✓",
    Submission.STATUS_LATE: "补",
    HomeworkStats.MISSING: "✗",
}
MARK_COLORS = {
    Submission.STATUS_ON_TIME: SUCCESS,
    Submission.STATUS_LATE: WARNING,
    HomeworkStats.MISSING: DANGER,
}


def mark_of(status: int) -> str:
    return MARK_GLYPHS.get(status, MARK_GLYPHS[HomeworkStats.MISSING])


def color_of(status: int) -> QColor:
    return MARK_COLORS.get(status, MARK_COLORS[HomeworkStats.MISSING])


def _text(painter: QPainter, rect: QRectF, text: str, color: QColor,
          align: int = Qt.AlignLeft | Qt.AlignVCenter) -> None:
    painter.setPen(color)
    painter.drawText(rect, int(align), text)


class StatsHeader(QWidget):
    """固定列头：左三列表头不动，日期列跟着横向偏移走。"""

    day_clicked = pyqtSignal(int)
    scroll_by = pyqtSignal(int)

    def __init__(self, parent: QWidget | None = None):
        super().__init__(parent)
        self._stats: Optional[HomeworkStats] = None
        self._offset = 0
        self._hover = -1
        self.setFixedHeight(HEADER_HEIGHT)
        self.setMouseTracking(True)

    def set_stats(self, stats: Optional[HomeworkStats]) -> None:
        self._stats = stats
        self._hover = -1
        self.update()

    def set_offset(self, offset: int) -> None:
        if offset == self._offset:
            return
        self._offset = offset
        self.update()

    def content_width(self) -> int:
        days = len(self._stats.days) if self._stats is not None else 0
        return LEFT_WIDTH + days * DAY_WIDTH

    def _column_at(self, x: float) -> int:
        if self._stats is None or x < LEFT_WIDTH:
            return -1
        column = int((x - LEFT_WIDTH + self._offset) // DAY_WIDTH)
        return column if 0 <= column < len(self._stats.days) else -1

    def mousePressEvent(self, event) -> None:  # noqa: N802
        if event.button() == Qt.LeftButton:
            column = self._column_at(event.x())
            if column >= 0:
                self.day_clicked.emit(column)
                return
        super().mousePressEvent(event)

    def mouseMoveEvent(self, event) -> None:  # noqa: N802
        column = self._column_at(event.x())
        if column != self._hover:
            self._hover = column
            self.setCursor(Qt.PointingHandCursor if column >= 0 else Qt.ArrowCursor)
            self.update()
        super().mouseMoveEvent(event)

    def leaveEvent(self, event) -> None:  # noqa: N802
        self._hover = -1
        self.update()
        super().leaveEvent(event)

    def wheelEvent(self, event) -> None:  # noqa: N802
        delta = event.angleDelta()
        if delta.x() or event.modifiers() & Qt.ShiftModifier:
            self.scroll_by.emit(delta.x() or delta.y())
            event.accept()
            return
        event.ignore()

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        painter.fillRect(self.rect(), QColor(255, 255, 255, 10))
        painter.setPen(QPen(QColor(255, 255, 255, 34), 1))
        painter.drawLine(0, HEADER_HEIGHT - 1, self.width(), HEADER_HEIGHT - 1)
        self._paint_fixed(painter)
        self._paint_days(painter)
        painter.setPen(QPen(QColor(255, 255, 255, 30), 1))
        painter.drawLine(LEFT_WIDTH - 1, 6, LEFT_WIDTH - 1, HEADER_HEIGHT - 6)

    def _paint_fixed(self, painter: QPainter) -> None:
        painter.setFont(app_font(9, True))
        rect = QRectF(0, 0, INDEX_WIDTH, HEADER_HEIGHT)
        _text(painter, rect, "序号", TEXT_SECONDARY, Qt.AlignCenter)
        rect = QRectF(INDEX_WIDTH, 0, NUMBER_WIDTH, HEADER_HEIGHT)
        _text(painter, rect, "学号", TEXT_SECONDARY, Qt.AlignCenter)
        rect = QRectF(INDEX_WIDTH + NUMBER_WIDTH + 12, 0, NAME_WIDTH - 12, HEADER_HEIGHT)
        _text(painter, rect, "姓名", TEXT_SECONDARY, Qt.AlignLeft | Qt.AlignVCenter)

    def _paint_days(self, painter: QPainter) -> None:
        if self._stats is None:
            return
        painter.save()
        # 日期列要压在左三列下面滚动，超出固定列区域的部分必须裁掉，否则会盖住姓名
        painter.setClipRect(LEFT_WIDTH, 0, max(0, self.width() - LEFT_WIDTH), HEADER_HEIGHT)
        for index, day in enumerate(self._stats.days):
            left = LEFT_WIDTH + index * DAY_WIDTH - self._offset
            if left + DAY_WIDTH <= LEFT_WIDTH or left > self.width():
                continue
            if index == self._hover:
                painter.setPen(Qt.NoPen)
                painter.setBrush(QColor(255, 255, 255, 20))
                painter.drawRoundedRect(QRectF(left + 2, 4, DAY_WIDTH - 4, HEADER_HEIGHT - 10),
                                        8, 8)
                painter.setBrush(Qt.NoBrush)
            # 只露出小半截的列不画文字，否则会在固定列边缘和右边界留下半截日期
            visible_left = max(left, LEFT_WIDTH)
            visible_right = min(left + DAY_WIDTH, self.width())
            if visible_right - visible_left < 48:
                continue
            date_rect = QRectF(left, 9, DAY_WIDTH, 20)
            note = (day.note or "").strip()
            if not note:
                date_rect = QRectF(left, 0, DAY_WIDTH, HEADER_HEIGHT)
            painter.setFont(app_font(9, True))
            _text(painter, date_rect, day_label(day.created_at), TEXT_SECONDARY, Qt.AlignCenter)
            if note:
                painter.setFont(app_font(8))
                _text(painter, QRectF(left, 29, DAY_WIDTH, 18), note, TEXT_MUTED, Qt.AlignCenter)
        painter.restore()


class StatsGrid(QWidget):
    """统计表主体：左三列固定，日期列按 offset 平移，格子用色块表示状态。"""

    cell_clicked = pyqtSignal(int, int)
    scroll_by = pyqtSignal(int)

    def __init__(self, parent: QWidget | None = None):
        super().__init__(parent)
        self._stats: Optional[HomeworkStats] = None
        self._offset = 0
        self._hover = (-1, -1)
        self.setMouseTracking(True)
        self.setSizePolicy(QSizePolicy.Expanding, QSizePolicy.Fixed)
        self.setMinimumWidth(0)

    def set_stats(self, stats: Optional[HomeworkStats]) -> None:
        self._stats = stats
        self._hover = (-1, -1)
        rows = len(stats.students) if stats is not None else 0
        self.setFixedHeight(max(CELL_HEIGHT, rows * CELL_HEIGHT))
        self.update()

    def set_offset(self, offset: int) -> None:
        if offset == self._offset:
            return
        self._offset = offset
        self.update()

    def content_width(self) -> int:
        days = len(self._stats.days) if self._stats is not None else 0
        return LEFT_WIDTH + days * DAY_WIDTH

    def _column_at(self, x: float) -> int:
        if self._stats is None or x < LEFT_WIDTH:
            return -1
        column = int((x - LEFT_WIDTH + self._offset) // DAY_WIDTH)
        return column if 0 <= column < len(self._stats.days) else -1

    def _row_at(self, y: float) -> int:
        if self._stats is None:
            return -1
        row = int(y // CELL_HEIGHT)
        return row if 0 <= row < len(self._stats.students) else -1

    def mousePressEvent(self, event) -> None:  # noqa: N802
        if event.button() == Qt.LeftButton:
            column = self._column_at(event.x())
            row = self._row_at(event.y())
            if column >= 0 and row >= 0:
                self.cell_clicked.emit(row, column)
                return
        super().mousePressEvent(event)

    def mouseMoveEvent(self, event) -> None:  # noqa: N802
        cell = (self._row_at(event.y()), self._column_at(event.x()))
        if cell[0] < 0:
            cell = (-1, -1)
        if cell != self._hover:
            self._hover = cell
            self.setCursor(Qt.PointingHandCursor if cell[1] >= 0 else Qt.ArrowCursor)
            self.update()
        super().mouseMoveEvent(event)

    def leaveEvent(self, event) -> None:  # noqa: N802
        self._hover = (-1, -1)
        self.update()
        super().leaveEvent(event)

    def wheelEvent(self, event) -> None:  # noqa: N802
        delta = event.angleDelta()
        if delta.x() or event.modifiers() & Qt.ShiftModifier:
            self.scroll_by.emit(delta.x() or delta.y())
            event.accept()
            return
        # 纵向滚动交给外层 QScrollArea，表格本身不截获
        event.ignore()

    def paintEvent(self, event) -> None:  # noqa: N802
        if self._stats is None:
            return
        painter = QPainter(self)
        painter.setRenderHint(QPainter.Antialiasing, True)
        rows = len(self._stats.students)
        clip = event.rect()
        first = max(0, clip.top() // CELL_HEIGHT)
        last = min(rows - 1, clip.bottom() // CELL_HEIGHT)
        for row in range(first, last + 1):
            self._paint_row(painter, row)
        self._paint_columns(painter, first, last)
        painter.setPen(QPen(QColor(255, 255, 255, 30), 1))
        painter.drawLine(LEFT_WIDTH - 1, 6, LEFT_WIDTH - 1, self.height() - 6)

    def _paint_row(self, painter: QPainter, row: int) -> None:
        stats = self._stats
        top = row * CELL_HEIGHT
        if row % 2 == 1:
            painter.fillRect(0, top, self.width(), CELL_HEIGHT, QColor(255, 255, 255, 6))
        if self._hover[0] == row:
            painter.fillRect(0, top, self.width(), CELL_HEIGHT, QColor(255, 255, 255, 9))
        painter.setPen(QPen(QColor(255, 255, 255, 10), 1))
        painter.drawLine(0, top + CELL_HEIGHT - 1, self.width(), top + CELL_HEIGHT - 1)

        student = stats.students[row]
        painter.setFont(app_font(9))
        _text(painter, QRectF(0, top, INDEX_WIDTH, CELL_HEIGHT), str(row + 1), TEXT_MUTED,
              Qt.AlignCenter)
        _text(painter, QRectF(INDEX_WIDTH, top, NUMBER_WIDTH, CELL_HEIGHT), student.student_no,
              TEXT_SECONDARY, Qt.AlignCenter)
        _text(painter, QRectF(INDEX_WIDTH + NUMBER_WIDTH + 12, top, NAME_WIDTH - 12, CELL_HEIGHT),
              student.name, TEXT_PRIMARY, Qt.AlignLeft | Qt.AlignVCenter)

    def _paint_columns(self, painter: QPainter, first: int, last: int) -> None:
        stats = self._stats
        clip = self.rect()
        painter.save()
        painter.setClipRect(LEFT_WIDTH, 0, max(0, self.width() - LEFT_WIDTH), self.height())
        for column, day in enumerate(stats.days):
            left = LEFT_WIDTH + column * DAY_WIDTH - self._offset
            if left + DAY_WIDTH <= LEFT_WIDTH or left > clip.right():
                continue
            if column == self._hover[1]:
                painter.fillRect(int(left), first * CELL_HEIGHT, DAY_WIDTH,
                                 (last - first + 1) * CELL_HEIGHT, QColor(255, 255, 255, 14))
            for row in range(first, last + 1):
                status = stats.status_at(row, column)
                top = row * CELL_HEIGHT
                painter.setFont(app_font(12, True))
                _text(painter, QRectF(left, top, DAY_WIDTH, CELL_HEIGHT), mark_of(status),
                      color_of(status), Qt.AlignCenter)
        painter.restore()


class StatsSheet(FrostedPanel):
    """作业统计表页：行是学生，列是每次布置；格子和列头都点得开菜单。"""

    closed = pyqtSignal()
    changed = pyqtSignal()
    scan_requested = pyqtSignal(int, int)
    export_requested = pyqtSignal(int, str)
    notify = pyqtSignal(str, str, str)

    def __init__(self, parent: QWidget, ctx: AppContext):
        super().__init__(parent, radius=22,
                         tint_top=QColor(19, 25, 34, 242),
                         tint_bottom=QColor(8, 12, 18, 250),
                         border=QColor(255, 255, 255, 40),
                         padding=18, spacing=10)
        self.ctx = ctx
        self.class_id = 0
        self.item_title = ""
        self.stats: Optional[HomeworkStats] = None
        self._offset = 0

        self.body.addLayout(self._build_header())
        self.body.addWidget(self._build_subtitle())
        self.body.addLayout(self._build_table(), 1)

    def _build_header(self) -> QHBoxLayout:
        header = QHBoxLayout()
        header.setContentsMargins(0, 0, 0, 0)
        header.setSpacing(10)
        back = push_button("返回", "quiet", GLYPH_BACK, height=30, min_width=62, parent=self)
        back.setFont(app_font(9))
        back.clicked.connect(self.request_close)
        header.addWidget(back)
        self.title_label = make_label("", 16, True, TEXT_PRIMARY)
        self.title_label.setFont(title_font(17))
        header.addWidget(self.title_label)
        header.addStretch(1)
        add_day = push_button("加一天", "ghost", GLYPH_PLUS, height=34, min_width=94, parent=self)
        add_day.setFont(app_font(9))
        add_day.clicked.connect(self._add_day)
        header.addWidget(add_day)
        export = push_button("导出 Excel", "ghost", GLYPH_DOCUMENT, height=34, min_width=112,
                             parent=self)
        export.setFont(app_font(9))
        export.clicked.connect(lambda: self.export_requested.emit(self.class_id, self.item_title))
        header.addWidget(export)
        self.more_button = icon_button(GLYPH_MORE, "更多操作", 34, self)
        self.more_button.clicked.connect(self._open_menu)
        header.addWidget(self.more_button)
        return header

    def _build_subtitle(self) -> QWidget:
        row = QWidget(self)
        layout = QHBoxLayout(row)
        layout.setContentsMargins(0, 0, 0, 0)
        layout.setSpacing(8)
        self.subtitle = make_label("", 9, False, TEXT_SECONDARY)
        layout.addWidget(self.subtitle)
        layout.addStretch(1)
        self.hint = make_label("点格子改状态 · 点日期列头设置内容", 8, False, TEXT_MUTED)
        layout.addWidget(self.hint)
        return row

    def _build_table(self) -> QVBoxLayout:
        layout = QVBoxLayout()
        layout.setContentsMargins(0, 0, 0, 0)
        layout.setSpacing(0)
        self.header = StatsHeader(self)
        self.header.day_clicked.connect(self._open_day_menu)
        self.header.scroll_by.connect(self._nudge)
        layout.addWidget(self.header)

        self.scroll = QScrollArea(self)
        self.scroll.setWidgetResizable(True)
        self.scroll.setFrameShape(QFrame.NoFrame)
        self.scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarAlwaysOff)
        self.scroll.setVerticalScrollBarPolicy(Qt.ScrollBarAsNeeded)
        self.scroll.setStyleSheet("background: transparent; border: none;")
        self.scroll.viewport().setStyleSheet("background: transparent;")
        self.grid = StatsGrid()
        self.grid.cell_clicked.connect(self._open_cell_menu)
        self.grid.scroll_by.connect(self._nudge)
        self.scroll.setWidget(self.grid)
        layout.addWidget(self.scroll, 1)

        self.hbar = QScrollBar(Qt.Horizontal, self)
        self.hbar.valueChanged.connect(self._on_offset)
        self.hbar.hide()
        layout.addWidget(self.hbar)

        self.empty_label = make_label("", 10, False, TEXT_MUTED)
        self.empty_label.setAlignment(Qt.AlignCenter)
        self.empty_label.setWordWrap(True)
        self.empty_label.hide()
        layout.addWidget(self.empty_label)
        return layout

    def open_sheet(self, class_id: int, item_title: str) -> None:
        self.class_id = int(class_id or 0)
        self.item_title = item_title
        self._offset = 0
        self.hbar.setValue(0)
        self.reload()
        self.show()
        self.raise_()
        self._update_range()

    def request_close(self) -> None:
        self.close_sheet()

    def close_sheet(self) -> None:
        if not self.isVisible():
            return
        self.hide()
        self.closed.emit()

    def reload(self) -> None:
        self.stats = (self.ctx.repo.homework_stats(self.class_id, self.item_title)
                      if self.class_id else None)
        self.title_label.setText(self.item_title or "作业统计")
        stats = self.stats
        if stats is None:
            return
        latest = stats.days[-1] if stats.days else None
        parts = [stats.class_name, f"{len(stats.students)} 名学生",
                 f"{len(stats.days)} 次布置"]
        if latest is not None:
            parts.append(f"最近 {day_label(latest.created_at)} 已交 "
                         f"{stats.submitted_in(len(stats.days) - 1)} / {len(stats.students)}")
            if latest.late_count:
                parts.append(f"补交 {latest.late_count}")
        self.subtitle.setText(" · ".join(part for part in parts if part))

        self.header.set_stats(stats)
        self.grid.set_stats(stats)
        self.grid.set_offset(self._offset)
        empty = stats.is_empty()
        self.header.setVisible(not empty)
        self.scroll.setVisible(not empty)
        self.empty_label.setVisible(empty)
        if empty:
            self.empty_label.setText("这个班还没有学生名单\n扫码补录或从手机端同步后，这里会出现名单"
                                     if not stats.students
                                     else "这个作业项还没有布置日\n点「加一天」开一列")
        self._update_range()

    def resizeEvent(self, event) -> None:  # noqa: N802
        super().resizeEvent(event)
        self._update_range()

    def _update_range(self) -> None:
        stats = self.stats
        if stats is None:
            self.hbar.hide()
            return
        viewport = self.scroll.viewport().width()
        content = LEFT_WIDTH + len(stats.days) * DAY_WIDTH
        maximum = max(0, content - viewport)
        self.hbar.setRange(0, maximum)
        self.hbar.setPageStep(max(1, viewport))
        self.hbar.setVisible(maximum > 0)
        if self._offset > maximum:
            self._offset = maximum
            self.hbar.setValue(maximum)
        self.grid.set_offset(self._offset)
        self.header.set_offset(self._offset)

    def _nudge(self, step: int) -> None:
        self.hbar.setValue(self.hbar.value() - step)

    def _on_offset(self, value: int) -> None:
        self._offset = int(value)
        self.grid.set_offset(self._offset)
        self.header.set_offset(self._offset)

    def _open_menu(self) -> None:
        menu = QMenu(self)
        menu.setStyleSheet(MENU_QSS)
        add_day = menu.addAction("加一天")
        add_day.triggered.connect(self._add_day)
        export = menu.addAction("导出作业统计")
        export.triggered.connect(lambda: self.export_requested.emit(self.class_id,
                                                                   self.item_title))
        rename = menu.addAction("重命名作业项")
        rename.triggered.connect(self._rename_item)
        menu.addSeparator()
        remove = menu.addAction("删除作业项")
        remove.triggered.connect(self._delete_item)
        menu.exec(self.more_button.mapToGlobal(
            QPoint(0, -menu.sizeHint().height() - 8)))

    def _open_cell_menu(self, row: int, column: int) -> None:
        stats = self.stats
        if stats is None:
            return
        student = stats.students[row]
        day = stats.days[column]
        status = stats.status_at(row, column)
        menu = QMenu(self)
        menu.setStyleSheet(MENU_QSS)
        head = menu.addAction(f"{student.name} · {day_label(day.created_at)}")
        head.setEnabled(False)
        menu.addSeparator()
        if status == HomeworkStats.MISSING:
            on_time = menu.addAction("标记为按时交")
            on_time.triggered.connect(
                lambda: self._save(row, column, Submission.STATUS_ON_TIME))
            late = menu.addAction("标记为补交")
            late.triggered.connect(lambda: self._save(row, column, Submission.STATUS_LATE))
        else:
            flip = Submission.STATUS_LATE if status == Submission.STATUS_ON_TIME \
                else Submission.STATUS_ON_TIME
            flip_text = "改为补交" if flip == Submission.STATUS_LATE else "改为按时交"
            change = menu.addAction(flip_text)
            change.triggered.connect(lambda: self._save(row, column, flip))
            clear = menu.addAction("取消记录")
            clear.triggered.connect(lambda: self._clear(row, column))
        menu.exec(QCursor.pos())

    def _save(self, row: int, column: int, status: int) -> None:
        stats = self.stats
        if stats is None:
            return
        student = stats.students[row]
        day = stats.days[column]
        self.ctx.repo.record_submission(day.id, student.id, status)
        self.reload()
        self.changed.emit()
        status_text = "补交" if status == Submission.STATUS_LATE else "按时交"
        self.notify.emit(f"{student.name} 已记录",
                         f"{day_label(day.created_at)} · {status_text}", "success")

    def _clear(self, row: int, column: int) -> None:
        stats = self.stats
        if stats is None:
            return
        student = stats.students[row]
        day = stats.days[column]
        self.ctx.repo.undo_submission(day.id, student.id)
        self.reload()
        self.changed.emit()
        self.notify.emit("已取消记录", f"{student.name} · {day_label(day.created_at)}", "warning")

    def _open_day_menu(self, column: int) -> None:
        stats = self.stats
        if stats is None:
            return
        day = stats.days[column]
        menu = QMenu(self)
        menu.setStyleSheet(MENU_QSS)
        head = menu.addAction(f"{day_label(day.created_at)} · 已交 "
                              f"{stats.submitted_in(column)} / {len(stats.students)}")
        head.setEnabled(False)
        menu.addSeparator()
        note = menu.addAction("设置本次内容")
        note.triggered.connect(lambda: self._edit_note(day))
        scan = menu.addAction("去扫码")
        scan.triggered.connect(lambda: self.scan_requested.emit(day.id, self.class_id))
        missing = menu.addAction("未交名单")
        missing.triggered.connect(lambda: self._copy_unsubmitted(day))
        menu.addSeparator()
        remove = menu.addAction("删除这一列")
        remove.triggered.connect(lambda: self._delete_day(day))
        menu.exec(QCursor.pos())

    def _edit_note(self, day) -> None:
        dialog = TextPromptDialog(self.window(), "设置本次内容",
                                  "只在本机显示，比如「P110」", day.note or "", "如：P110")
        if not dialog.exec():
            return
        self.ctx.repo.update_homework_note(day.id, dialog.value)
        self.reload()
        self.changed.emit()

    def _copy_unsubmitted(self, day) -> None:
        students = self.ctx.repo.list_unsubmitted(day.id, self.class_id)
        if not students:
            self.notify.emit("全部已交", day_label(day.created_at), "success")
            return
        head = f"{self.stats.class_name} · {self.item_title} · {day_label(day.created_at)}"
        names = "、".join(student.name for student in students)
        QApplication.clipboard().setText(f"{head}\n未交 {len(students)} 人：{names}")
        self.notify.emit("未交名单已复制", f"{len(students)} 人", "success")

    def _delete_day(self, day) -> None:
        dialog = ConfirmDialog(self.window(), "删除这一列",
                               f"删除 {day_label(day.created_at)} 这一列？"
                               f"该次收缴记录会一起删除。", "删除", "取消", danger=True)
        if not dialog.exec():
            return
        self.ctx.repo.delete_homework(day.id)
        self.reload()
        self.changed.emit()
        self.notify.emit("已删除这一列", day_label(day.created_at), "warning")

    def _add_day(self) -> None:
        dialog = TextPromptDialog(self.window(), "加一天",
                                  "今天这一列布置了什么？可留空", "", "如：P110")
        if not dialog.exec():
            return
        before = len(self.stats.days) if self.stats is not None else 0
        day_id = self.ctx.repo.add_homework_day(self.class_id, self.item_title, None,
                                                dialog.value)
        self.reload()
        self.changed.emit()
        day = self.ctx.repo.get_homework(day_id)
        added = len(self.stats.days) > before
        self.notify.emit("已加一天" if added else "今天已经有一列了",
                         day_label(day.created_at) if day is not None else "",
                         "success" if added else "warning")

    def _rename_item(self) -> None:
        dialog = TextPromptDialog(self.window(), "重命名作业项", "", self.item_title,
                                  "作业项名称", required=True)
        if not dialog.exec():
            return
        try:
            self.ctx.repo.rename_homework_item(self.class_id, self.item_title, dialog.value)
        except ValueError as error:
            self.notify.emit("重命名失败", str(error), "error")
            return
        self.item_title = dialog.value
        self.reload()
        self.changed.emit()
        self.notify.emit("已重命名", self.item_title, "success")

    def _delete_item(self) -> None:
        stats = self.stats
        if stats is None:
            return
        dialog = ConfirmDialog(self.window(), "删除作业项",
                               f"删除「{self.item_title}」的全部 {len(stats.days)} 次布置及收缴记录？",
                               "删除", "取消", danger=True)
        if not dialog.exec():
            return
        self.ctx.repo.delete_homework_item(self.class_id, self.item_title)
        self.changed.emit()
        self.notify.emit("已删除作业项", self.item_title, "warning")
        self.close_sheet()
