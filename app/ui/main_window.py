from __future__ import annotations

import time
from collections import OrderedDict
from pathlib import Path
from typing import Callable, Optional, TYPE_CHECKING

from PyQt5.QtCore import QPoint, QTimer, Qt, QUrl, pyqtSignal
from PyQt5.QtGui import QColor, QDesktopServices, QPainter
from PyQt5.QtWidgets import (
    QApplication,
    QFileDialog,
    QGraphicsDropShadowEffect,
    QHBoxLayout,
    QMenu,
    QWidget,
)

from app import APP_EDITION, APP_NAME, stage_log as _stage_log
from app.config import AppContext
from app.core.camera import (
    MAX_PROBE,
    CameraInfo,
    backend_hint,
    probe_cameras,
    system_camera_names,
)
from app.core.crypto import InvalidQrError, QrCrypto
from app.core.daykey import is_late, label as day_label
from app.core.export import default_file_name, unique_path, write_homework_stats
from app.core.format import mask_phone
from app.core.models import Student
from app.ui.camera_view import CameraView, CodeMark
from app.ui.camera_worker import CameraWorker, DecodeWorker
from app.ui.cloud_sheet import CloudSheet
from app.ui.dialogs import (
    AddStudentDialog,
    ConfirmDialog,
    LoginDialog,
    ScanInputDialog,
)
from app.ui.homework_sheet import HomeworkSheet
from app.ui.icon import app_icon
from app.ui.stats_sheet import StatsSheet
from app.ui.style import MENU_QSS
from app.ui.tasks import run_async
from app.ui.theme import (
    ACCENT,
    DANGER,
    SUCCESS,
    TEXT_MUTED,
    TEXT_PRIMARY,
    TEXT_SECONDARY,
    WARNING,
    Chip,
    FrostedPanel,
    app_font,
    with_alpha,
)
from app.ui.widgets import (
    AppMark,
    ClickLabel,
    GLYPH_CAMERA,
    GLYPH_CLOUD,
    GLYPH_DOCUMENT,
    GLYPH_KEYBOARD,
    GLYPH_MUTE,
    GLYPH_PERSON,
    GLYPH_POWER,
    GLYPH_SPEAKER,
    Toast,
    glyph_icon,
    icon_button,
    push_button,
)

if TYPE_CHECKING:
    from app.core.qrdecode import QrHit


class ClickScrim(QWidget):
    """底部面板升起时铺满整窗的遮罩：点一下就收起。"""

    clicked = pyqtSignal()

    def __init__(self, parent: QWidget | None = None):
        super().__init__(parent)
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.setCursor(Qt.PointingHandCursor)

    def paintEvent(self, event) -> None:  # noqa: N802
        painter = QPainter(self)
        painter.fillRect(self.rect(), QColor(0, 0, 0, 132))

    def mousePressEvent(self, event) -> None:  # noqa: N802
        self.clicked.emit()


class MainWindow(QWidget):
    """全屏扫码窗口：画面铺满，所有操作都收在底部一条磨砂船坞里。"""

    MARGIN = 20
    DOCK_HEIGHT = 62
    SYNC_DEBOUNCE_MS = 1200
    SYNC_PERIOD_MS = 5 * 60 * 1000
    DEDUP_WINDOW_MS = 3000

    def __init__(self, ctx: AppContext):
        super().__init__()
        self.ctx = ctx
        self.settings = ctx.settings
        self.setWindowTitle(f"{APP_NAME} {APP_EDITION}")
        self.setWindowIcon(app_icon())
        self.setWindowFlags(Qt.Window | Qt.FramelessWindowHint)
        self.setAttribute(Qt.WA_StyledBackground, False)
        self.setMinimumSize(1000, 560)

        self._worker: Optional[CameraWorker] = None
        self._decoder: Optional[DecodeWorker] = None
        self._cameras: list[CameraInfo] = []
        self._camera_index = int(self.settings.scan_camera_index)
        self._camera_error = ""
        self._probe_running = False
        self._tried: set[int] = set()
        self._seen: OrderedDict[str, int] = OrderedDict()
        self._paused = False
        self._closing = False
        self._syncing = False
        self._sync_error = ""
        self._has_homework = False
        self._homework_title = ""
        self._first_frame_seen = False
        self._last_submission: Optional[tuple[int, int, str]] = None
        self._status_action: Optional[Callable[[], None]] = None
        self._frozen_sources: set[str] = set()
        self._manual_recorded = 0
        self._suppress_stats_return = False
        self.current_homework_id = int(self.settings.active_homework_id or 0)
        self.crypto = QrCrypto(self.settings.effective_secret(), self.settings.issuer)

        self.camera_view = CameraView(self)
        self.dock = FrostedPanel(self, radius=20)
        self.dock.glass_source = self.camera_view
        self._build_dock()

        self.status_row = QWidget(self)
        self.status_row.setAttribute(Qt.WA_StyledBackground, False)
        status_layout = QHBoxLayout(self.status_row)
        status_layout.setContentsMargins(0, 0, 0, 0)
        status_layout.setSpacing(8)
        status_layout.addStretch(1)
        self.status_label = ClickLabel("", 9, False, TEXT_SECONDARY, self.status_row)
        self.status_label.setToolTip("点击切换要扫码的那一次布置")
        self.status_label.clicked.connect(self.open_homework_menu)
        status_layout.addWidget(self.status_label)
        self.status_link = push_button("", "quiet", height=22, parent=self.status_row)
        self.status_link.setFont(app_font(8, True))
        self.status_link.clicked.connect(self._run_status_action)
        self.status_link.hide()
        status_layout.addWidget(self.status_link)
        status_layout.addStretch(1)
        for widget in (self.status_label, self.status_link):
            shadow = QGraphicsDropShadowEffect(widget)
            shadow.setBlurRadius(12)
            shadow.setOffset(0, 1)
            shadow.setColor(QColor(0, 0, 0, 205))
            widget.setGraphicsEffect(shadow)

        self.toast = Toast(self, glass_source=self.camera_view)
        self.toast.shown.connect(self._place_toast)
        self.scrim = ClickScrim(self)
        self.scrim.hide()
        self.scrim.clicked.connect(self.close_cloud_sheet)
        self.cloud_sheet = CloudSheet(self, ctx)
        self.cloud_sheet.glass_source = self.camera_view
        self.cloud_sheet.hide()
        self.cloud_sheet.login_requested.connect(self.open_login)
        self.cloud_sheet.logout_requested.connect(self.logout)
        self.cloud_sheet.sync_requested.connect(lambda: self.sync_now(manual=True))
        self.cloud_sheet.closed.connect(self._on_sheet_closed)
        self.cloud_sheet.files_changed.connect(lambda: self._update_pending_ui())

        self.homework_sheet = HomeworkSheet(self, ctx)
        self.homework_sheet.glass_source = self.camera_view
        self.homework_sheet.hide()
        self.homework_sheet.closed.connect(self._on_homework_sheet_closed)
        self.homework_sheet.changed.connect(self._on_work_changed)
        self.homework_sheet.scan_requested.connect(self._start_scan_day)
        self.homework_sheet.stats_requested.connect(self.open_stats_sheet)
        self.homework_sheet.export_requested.connect(self._export_stats)
        self.homework_sheet.notify.connect(self._show_toast)

        self.stats_sheet = StatsSheet(self, ctx)
        self.stats_sheet.glass_source = self.camera_view
        self.stats_sheet.hide()
        self.stats_sheet.closed.connect(self._on_stats_closed)
        self.stats_sheet.changed.connect(self._on_work_changed)
        self.stats_sheet.scan_requested.connect(self._start_scan_day)
        self.stats_sheet.export_requested.connect(self._export_stats)
        self.stats_sheet.notify.connect(self._show_toast)

        self._sync_timer = QTimer(self)
        self._sync_timer.setSingleShot(True)
        self._sync_timer.setInterval(self.SYNC_DEBOUNCE_MS)
        self._sync_timer.timeout.connect(self.run_silent_sync)
        self._periodic_timer = QTimer(self)
        self._periodic_timer.setInterval(self.SYNC_PERIOD_MS)
        self._periodic_timer.timeout.connect(self.run_silent_sync)
        self._periodic_timer.start()
        self._probe_timer = QTimer(self)
        self._probe_timer.setSingleShot(True)
        self._probe_timer.timeout.connect(self._background_probe)

        self._update_account_ui()
        self._refresh_summary()
        self._update_pending_ui()
        self._layout_overlays()
        # 直接开相机，不再等定时器：设备在后台线程里打开，和窗口显示并行
        self._startup()

    def _build_dock(self) -> None:
        row = QHBoxLayout()
        row.setContentsMargins(12, 10, 12, 10)
        row.setSpacing(0)
        self.dock.body.addLayout(row)

        left = QWidget(self.dock)
        left_layout = QHBoxLayout(left)
        left_layout.setContentsMargins(0, 0, 0, 0)
        left_layout.setSpacing(8)
        left_layout.addWidget(AppMark(left, 26))
        self.exit_button = push_button("退出", "ghost", GLYPH_POWER, height=36,
                                       min_width=70, parent=left)
        self.exit_button.setFont(app_font(9))
        self.exit_button.clicked.connect(self.exit_app)
        left_layout.addWidget(self.exit_button)
        self.login_button = push_button("登录", "ghost", GLYPH_PERSON, height=36,
                                        min_width=140, parent=left)
        self.login_button.setFont(app_font(9))
        self.login_button.clicked.connect(self._on_login_button)
        left_layout.addWidget(self.login_button)
        self.count_chip = Chip("0 / 0", dot=None, height=26)
        left_layout.addWidget(self.count_chip)
        left_layout.addStretch(1)

        center = QWidget(self.dock)
        center_layout = QHBoxLayout(center)
        center_layout.setContentsMargins(0, 0, 0, 0)
        center_layout.setSpacing(10)
        self.scan_input_button = push_button("手输", "ghost", GLYPH_KEYBOARD, height=40,
                                             min_width=86, parent=center)
        self.scan_input_button.setFont(app_font(10))
        self.scan_input_button.setToolTip("二维码丢了时手输学号或姓名")
        self.scan_input_button.clicked.connect(self.open_manual_input)
        center_layout.addWidget(self.scan_input_button)
        self.items_button = push_button("作业统计", "primary", GLYPH_DOCUMENT, height=40,
                                        min_width=148, parent=center)
        self.items_button.setFont(app_font(10, True))
        self.items_button.clicked.connect(self.open_homework_sheet)
        center_layout.addWidget(self.items_button)

        right = QWidget(self.dock)
        right_layout = QHBoxLayout(right)
        right_layout.setContentsMargins(0, 0, 0, 0)
        right_layout.setSpacing(6)
        right_layout.addStretch(1)
        self.sync_chip = Chip("未登录", dot=None, height=26, clickable=True)
        self.sync_chip.clicked.connect(lambda: self.sync_now(manual=True))
        right_layout.addWidget(self.sync_chip)
        self.camera_button = push_button(f"#{self._camera_index}", "ghost", GLYPH_CAMERA,
                                         height=34, min_width=64, parent=right)
        self.camera_button.setFont(app_font(9))
        self.camera_button.setToolTip("切换摄像头")
        self.camera_button.clicked.connect(self.open_camera_menu)
        right_layout.addWidget(self.camera_button)
        self.sound_button = icon_button(GLYPH_MUTE, "扫码提示音", 34, right)
        self.sound_button.clicked.connect(self.toggle_sound)
        right_layout.addWidget(self.sound_button)
        self.cloud_button = push_button("云空间", "ghost", GLYPH_CLOUD, height=34,
                                        min_width=86, parent=right)
        self.cloud_button.setFont(app_font(9))
        self.cloud_button.clicked.connect(self.toggle_cloud_sheet)
        right_layout.addWidget(self.cloud_button)

        side_width = max(300, max(left.sizeHint().width(), right.sizeHint().width()) + 10)
        left.setFixedWidth(side_width)
        right.setFixedWidth(side_width)
        row.addWidget(left)
        row.addStretch(1)
        row.addWidget(center, 0, Qt.AlignCenter)
        row.addStretch(1)
        row.addWidget(right)

    def _layout_overlays(self) -> None:
        width, height = self.width(), self.height()
        margin = self.MARGIN
        self.camera_view.setGeometry(0, 0, width, height)
        self.dock.setGeometry(margin, height - margin - self.DOCK_HEIGHT,
                              width - 2 * margin, self.DOCK_HEIGHT)
        self.status_row.adjustSize()
        status_width = min(self.status_row.width(), width - 2 * margin)
        status_y = self.dock.y() - 34
        self.status_row.setGeometry((width - status_width) // 2, status_y, status_width, 22)
        page_bottom = self.dock.y() - 46
        page = (margin, margin, width - 2 * margin, max(360, page_bottom - margin))
        for sheet in (self.homework_sheet, self.stats_sheet):
            sheet.setGeometry(*page)
        self._place_toast()
        self.scrim.setGeometry(0, 0, width, height)
        self.camera_view.set_bottom_reserved(margin + self.DOCK_HEIGHT + 52)
        self.cloud_sheet.relayout_sheet()
        self._raise_overlays()

    def _place_toast(self) -> None:
        if not self.toast.isVisible():
            return
        width = self.toast.width()
        self.toast.setGeometry((self.width() - width) // 2,
                               self.status_row.y() - Toast.HEIGHT - 10,
                               width, Toast.HEIGHT)

    def _raise_overlays(self) -> None:
        self.camera_view.lower()
        self.homework_sheet.raise_()
        self.stats_sheet.raise_()
        self.dock.raise_()
        self.status_row.raise_()
        self.toast.raise_()
        self.scrim.raise_()
        self.cloud_sheet.raise_()

    def resizeEvent(self, event) -> None:  # noqa: N802
        super().resizeEvent(event)
        self._layout_overlays()

    def showEvent(self, event) -> None:  # noqa: N802
        super().showEvent(event)
        self._layout_overlays()

    def keyPressEvent(self, event) -> None:  # noqa: N802
        if event.key() == Qt.Key_Escape:
            if self.cloud_sheet.isVisible():
                self.close_cloud_sheet()
                return
            if self.stats_sheet.isVisible():
                self.stats_sheet.close_sheet()
                return
            if self.homework_sheet.isVisible():
                self.homework_sheet.close_sheet()
                return
        super().keyPressEvent(event)

    def closeEvent(self, event) -> None:  # noqa: N802
        self._closing = True
        self._probe_timer.stop()
        self._sync_timer.stop()
        self._periodic_timer.stop()
        self.stop_camera()
        super().closeEvent(event)

    # ------------------------------------------------------------------ 摄像头

    def _startup(self) -> None:
        self._load_camera_cache()
        self.start_camera(int(self.settings.scan_camera_index))
        self._probe_timer.start(2500)
        self.request_sync()

    def _load_camera_cache(self) -> None:
        cached = self.settings.get("camera_list") or []
        cameras: list[CameraInfo] = []
        for item in cached:
            try:
                index, label = int(item[0]), str(item[1])
            except (TypeError, ValueError, IndexError):
                continue
            cameras.append(CameraInfo(index, label))
        current = int(self.settings.scan_camera_index)
        if all(camera.index != current for camera in cameras):
            cameras.append(CameraInfo(current, f"摄像头 {current}"))
        cameras.sort(key=lambda camera: camera.index)
        self._cameras = cameras
        self._update_camera_button()

    def _persist_cameras(self, cameras: list[CameraInfo]) -> None:
        self.settings.set("camera_list", [[camera.index, camera.label] for camera in cameras])

    def _update_camera_button(self) -> None:
        self.camera_button.setText(f"#{self._camera_index}")
        label = next((camera.label for camera in self._cameras
                      if camera.index == self._camera_index), "")
        self.camera_button.setToolTip(f"摄像头 #{self._camera_index} {label}".strip())

    def refresh_cameras(self) -> None:
        """重新检测：先松开设备才能看到全部摄像头。"""
        if self._probe_running:
            return
        self._probe_running = True
        self._tried.clear()
        self.stop_camera()
        self.camera_view.clear_frame()
        self.camera_view.set_status("正在检测摄像头…")
        self._run_probe(set(), self._on_full_probe_done)

    def _background_probe(self) -> None:
        """出画面之后补一次探测：跳过正在用的设备，不能把画面抢掉。"""
        if self._probe_running or self._closing:
            return
        self._probe_running = True
        current = self._camera_index if self._worker is not None else None
        exclude = {current} if current is not None else set()
        self._run_probe(exclude,
                        lambda cameras: self._on_merged_probe_done(cameras, current))

    def _run_probe(self, exclude: set[int], on_done) -> None:
        def done(cameras: list[CameraInfo]) -> None:
            self._probe_running = False
            on_done(cameras)

        def failed(error) -> None:
            self._probe_running = False
            if self._worker is None:
                self._show_camera_error(f"检测失败：{error}")

        run_async(lambda: probe_cameras(limit=MAX_PROBE, force=True, exclude=exclude),
                  done, failed, self)

    def _on_full_probe_done(self, cameras: list[CameraInfo]) -> None:
        self._cameras = cameras
        self._persist_cameras(cameras)
        if not cameras:
            self._update_camera_button()
            self._show_camera_error("没有检测到可用的摄像头")
            return
        index = int(self.settings.scan_camera_index)
        if all(camera.index != index for camera in cameras):
            index = cameras[0].index
        self.start_camera(index)

    def _on_merged_probe_done(self, cameras: list[CameraInfo], current: int | None) -> None:
        merged = {camera.index: camera for camera in cameras}
        if current is not None:
            label = next((camera.label for camera in self._cameras
                          if camera.index == current), f"摄像头 {current}")
            merged[current] = CameraInfo(current, label)
        ordered = sorted(merged.values(), key=lambda camera: camera.index)
        names = system_camera_names()
        ordered = [self._label_from_system(camera, names) for camera in ordered]
        self._cameras = ordered
        self._persist_cameras(ordered)
        self._update_camera_button()
        if not ordered and self._worker is None:
            self._show_camera_error("没有检测到可用的摄像头")

    @staticmethod
    def _label_from_system(camera: CameraInfo, names: list[str]) -> CameraInfo:
        if not camera.label.startswith("摄像头"):
            return camera
        if camera.index < len(names) and names[camera.index].strip():
            return CameraInfo(camera.index, names[camera.index].strip())
        return camera

    def start_camera(self, index: int) -> None:
        if self._worker is not None:
            return
        worker = CameraWorker(index)
        decoder = DecodeWorker(worker)
        worker.frame_ready.connect(self.camera_view.set_frame)
        worker.frame_ready.connect(self._on_first_frame)
        worker.frost_ready.connect(self.camera_view.set_frosted)
        worker.opened.connect(self._on_camera_opened)
        worker.failed.connect(lambda message, w=worker: self._on_camera_failed(w, message))
        worker.finished.connect(lambda w=worker: self._on_camera_finished(w))
        decoder.hits_ready.connect(self._handle_hits)
        self._worker = worker
        self._decoder = decoder
        self._camera_index = index
        self._update_camera_button()
        self.camera_view.set_status("正在打开摄像头…")
        worker.start()
        decoder.start()

    def stop_camera(self) -> None:
        worker, decoder = self._worker, self._decoder
        self._worker = None
        self._decoder = None
        if worker is not None:
            worker.stop()
        if decoder is not None:
            decoder.stop()
        # 读帧可能卡在驱动里、解码可能正在跑分块识别，等不到就让线程自己结束
        if worker is not None:
            worker.wait(1500)
        if decoder is not None:
            decoder.wait(2500)

    def _on_camera_opened(self, index: int) -> None:
        self._camera_error = ""
        self._tried.clear()
        self.settings.scan_camera_index = index
        self._remember_backend(index)
        self.camera_view.set_status("")
        self.camera_view.clear_marks()
        self._update_camera_button()
        self._update_status_line()
        _stage_log("摄像头已打开")

    def _remember_backend(self, index: int) -> None:
        """记住这台设备成功的后端，下次启动不用再试一遍失败的那个。"""
        backend = backend_hint(index)
        if backend is None:
            return
        hints = dict(self.settings.get("camera_backends") or {})
        if hints.get(str(index)) == int(backend):
            return
        hints[str(index)] = int(backend)
        self.settings.set("camera_backends", hints)

    def _on_first_frame(self, _image) -> None:
        if not self._first_frame_seen:
            self._first_frame_seen = True
            _stage_log("首帧已显示")

    def _on_camera_finished(self, worker: CameraWorker) -> None:
        if self._worker is worker:
            self._worker = None
        worker.deleteLater()

    def _on_camera_failed(self, worker: CameraWorker, message: str) -> None:
        if self._worker is not worker:
            return
        self._worker = None
        decoder = self._decoder
        self._decoder = None
        if decoder is not None:
            decoder.stop()
            decoder.wait(2000)
        self.camera_view.clear_frame()
        # 默认 1 号打不开就按候选顺序往下试：不少机器 0 号是红外相机或干脆不存在
        self._tried.add(self._camera_index)
        for camera in self._cameras:
            if camera.index not in self._tried:
                self.start_camera(camera.index)
                return
        self._show_camera_error(message)

    def _show_camera_error(self, message: str) -> None:
        self._camera_error = message
        self.camera_view.set_status(message)
        self._update_status_line()

    def _select_camera(self, index: int) -> None:
        if index == self._camera_index and self._worker is not None:
            return
        self.settings.scan_camera_index = index
        self._tried.clear()
        self.stop_camera()
        self.camera_view.clear_frame()
        self.start_camera(index)

    def open_camera_menu(self) -> None:
        menu = QMenu(self)
        menu.setStyleSheet(MENU_QSS)
        if not self._cameras:
            action = menu.addAction("还没有检测到摄像头")
            action.setEnabled(False)
        for camera in self._cameras:
            action = menu.addAction(f"#{camera.index}  {camera.label}")
            action.setCheckable(True)
            action.setChecked(camera.index == self._camera_index)
            action.triggered.connect(lambda _checked=False, i=camera.index: self._select_camera(i))
        menu.addSeparator()
        refresh_action = menu.addAction("重新检测摄像头")
        refresh_action.triggered.connect(self.refresh_cameras)
        position = self.camera_button.mapToGlobal(
            QPoint(0, -menu.sizeHint().height() - 8))
        menu.exec(position)

    def toggle_sound(self) -> None:
        enabled = not self.settings.scan_sound
        self.settings.scan_sound = enabled
        self._update_sound_icon()
        self.toast.show_result("提示音已打开" if enabled else "提示音已关闭",
                               "扫到新记录时响一声" if enabled else "只剩画面反馈", "success")

    def _update_sound_icon(self) -> None:
        enabled = self.settings.scan_sound
        self.sound_button.setIcon(glyph_icon(GLYPH_SPEAKER if enabled else GLYPH_MUTE,
                                             TEXT_SECONDARY, 17))
        self.sound_button.setToolTip("扫码提示音：开" if enabled else "扫码提示音：关")

    # ------------------------------------------------------------------ 扫码

    def _handle_hits(self, hits: "list[QrHit]") -> None:
        if self._paused or self._closing:
            return
        summary = self._active_summary()
        if summary is None:
            self.toast.show_result("先选一次布置", "打开作业统计新建作业项后扫码才会记录名单", "warning")
            return
        class_id = summary.class_id
        created: list[Student] = []
        duplicates: list[Student] = []
        unknown: list[tuple[str, tuple]] = []
        invalid = ""
        marks: list[CodeMark] = []
        for hit in hits:
            payload = QrCrypto.normalize(getattr(hit, "text", hit))
            if not payload or not self._accept(payload):
                continue
            points = getattr(hit, "points", ())
            try:
                parsed = self.crypto.decrypt(payload)
            except InvalidQrError as error:
                invalid = str(error)
                marks.extend(self._mark(points, DANGER, "无效码"))
                continue
            student = self.ctx.repo.student_by_no(class_id, parsed.student_no)
            if student is None:
                unknown.append((parsed.student_no, points))
                marks.extend(self._mark(points, WARNING, "未登记"))
                continue
            if self.ctx.repo.mark_submitted(self.current_homework_id, student.id, payload):
                created.append(student)
                marks.extend(self._mark(points, SUCCESS, f"{student.name} 已交"))
            else:
                duplicates.append(student)
                marks.extend(self._mark(points, WARNING, f"{student.name} 已记录"))

        if marks:
            self.camera_view.add_marks(marks)
        if created or duplicates:
            if created:
                self._last_submission = (self.current_homework_id, created[-1].id,
                                         created[-1].name)
            self._announce(created, duplicates)
            self.request_sync()
        elif unknown:
            self._prompt_add_student(unknown[0][0], summary, unknown[0][1])
        elif invalid:
            self.toast.show_result("不是文枢二维码", invalid, "error")
        if created or duplicates or unknown or invalid:
            self._refresh_summary()

    @staticmethod
    def _mark(points, color: QColor, label: str) -> list[CodeMark]:
        if not points:
            return []
        return [CodeMark(tuple(points), label, color, time.time())]

    def _announce(self, created: list[Student], duplicates: list[Student]) -> None:
        summary = self.ctx.repo.homework_summary(self.current_homework_id)
        total = summary.total_students if summary else 0
        submitted = summary.submitted_count if summary else 0
        late = summary is not None and is_late(summary.created_at)
        if len(created) > 1:
            names = "、".join(student.name for student in created)
            if len(names) > 32:
                names = names[:31] + "…"
            self.toast.show_result(f"{len(created)} 人已交", names, "success")
        elif created:
            student = created[0]
            subtitle = f"学号 {student.student_no} · 已交 {submitted}/{total}"
            if total and submitted >= total:
                subtitle = f"全员已交 {submitted}/{total}，收工！"
            if late:
                subtitle = f"{subtitle} · 补交"
            self.toast.show_result(f"{student.name} 已交", subtitle, "success")
        else:
            student = duplicates[0]
            self.toast.show_result(f"{student.name} 已记录过",
                                   f"一次布置只记一条 · 已交 {submitted}/{total}", "duplicate")
        if created and self.settings.scan_sound:
            try:
                QApplication.beep()
            except Exception:  # noqa: BLE001 - 提示音失败不影响业务
                pass

    def _prompt_add_student(self, student_no: str, summary, points=()) -> None:
        if self._paused:
            return
        school_class = self.ctx.repo.get_class(summary.class_id)
        class_name = school_class.name if school_class else "本班"
        dialog = AddStudentDialog(self, student_no, class_name)
        self._paused = True
        accepted = bool(dialog.exec())
        self._paused = False
        if not accepted:
            return
        try:
            student = self.ctx.repo.add_student(summary.class_id, student_no, dialog.name)
        except ValueError as error:
            self.toast.show_result("补录失败", str(error), "error")
            return
        self.ctx.repo.mark_submitted(summary.id, student.id, "manual")
        self._last_submission = (summary.id, student.id, student.name)
        self.camera_view.add_marks(self._mark(points, SUCCESS, f"{student.name} 已交"))
        self._refresh_summary()
        self.toast.show_result(f"{student.name} 已交", f"新补录学号 {student_no}", "success")
        self.request_sync()

    def _undo_last(self) -> None:
        if self._last_submission is None:
            return
        homework_id, student_id, name = self._last_submission
        self.ctx.repo.undo_submission(homework_id, student_id)
        self._last_submission = None
        self._refresh_summary()
        self.toast.show_result("已撤销", f"{name} 的这次扫码", "warning")
        self.request_sync()

    def _accept(self, payload: str) -> bool:
        """同一张码会在连续帧里反复出现，3 秒内只处理一次。"""
        now = int(time.time() * 1000)
        last = self._seen.get(payload)
        for key in [key for key, stamp in self._seen.items()
                    if now - stamp > self.DEDUP_WINDOW_MS * 4]:
            self._seen.pop(key, None)
        if last is not None and now - last < self.DEDUP_WINDOW_MS:
            return False
        self._seen[payload] = now
        return True

    # ------------------------------------------------------------------ 作业与状态

    def _active_summary(self):
        if not self.current_homework_id:
            return None
        summary = self.ctx.repo.homework_summary(self.current_homework_id)
        if summary is None:
            self.current_homework_id = 0
            self.settings.active_homework_id = 0
        return summary

    def _refresh_summary(self) -> None:
        summary = self._active_summary()
        if summary is None:
            self._has_homework = False
            self._homework_title = ""
            self._last_submission = None
            self.count_chip.set_text("未开始")
            self.count_chip.set_dot(None)
            self.count_chip.set_colors(TEXT_MUTED, QColor(255, 255, 255, 16),
                                       QColor(255, 255, 255, 24))
            self._update_status_line()
            self._layout_overlays()
            return
        self._has_homework = True
        school_class = self.ctx.repo.get_class(summary.class_id)
        class_name = school_class.name if school_class else "班级"
        self._homework_title = (f"{class_name} · {summary.title} · "
                                f"{day_label(summary.created_at)}")
        total = summary.total_students
        submitted = summary.submitted_count
        done = total > 0 and submitted >= total
        self.count_chip.set_text(f"已交 {submitted} / {total}")
        self.count_chip.set_dot(SUCCESS if done else with_alpha(WARNING, 220))
        self.count_chip.set_colors(SUCCESS if done else TEXT_SECONDARY,
                                   QColor(255, 255, 255, 22), QColor(255, 255, 255, 30))
        if self._last_submission is not None and self._last_submission[0] != summary.id:
            self._last_submission = None
        self._update_status_line()
        self._layout_overlays()

    def _update_status_line(self) -> None:
        if self._camera_error:
            self.status_label.setText(f"摄像头没打开 · {self._camera_error}")
            self.status_label.setStyleSheet(
                f"color: {DANGER.name()}; background: transparent;")
            self._set_status_action("重试", self.refresh_cameras)
            self._layout_overlays()
            return
        if not self._has_homework:
            self.status_label.setText("还没有要扫的布置 · 点下方「作业统计」新建作业项")
            self.status_label.setStyleSheet(
                f"color: {TEXT_MUTED.name()}; background: transparent;")
            self._set_status_action(None, None)
            self._layout_overlays()
            return
        self.status_label.setText(self._homework_title)
        self.status_label.setStyleSheet(
            f"color: {TEXT_SECONDARY.name()}; background: transparent;")
        if self._last_submission is not None:
            self._set_status_action("撤销上一条", self._undo_last)
        else:
            self._set_status_action(None, None)
        self._layout_overlays()

    def _set_status_action(self, text: Optional[str], action) -> None:
        self._status_action = action
        if text:
            self.status_link.setText(text)
            self.status_link.show()
        else:
            self.status_link.hide()

    def _run_status_action(self) -> None:
        if self._status_action is not None:
            self._status_action()

    def open_homework_menu(self) -> None:
        """状态行上的切换菜单：列出最近布置过的列，直接换一次布置扫码。"""
        menu = QMenu(self)
        menu.setStyleSheet(MENU_QSS)
        days = []
        for class_summary in self.ctx.repo.class_summaries():
            for summary in self.ctx.repo.homework_summaries(class_summary.id):
                days.append((summary, class_summary.name))
        days.sort(key=lambda item: (item[0].created_at, item[0].id), reverse=True)
        if not days:
            action = menu.addAction("还没有布置，先去作业统计新建作业项")
            action.setEnabled(False)
        for summary, class_name in days[:10]:
            text = (f"{class_name} · {summary.title} · {day_label(summary.created_at)}　"
                    f"{summary.submitted_count}/{summary.total_students}")
            action = menu.addAction(text)
            action.setCheckable(True)
            action.setChecked(summary.id == self.current_homework_id)
            action.triggered.connect(lambda _checked=False, day=summary: self._switch_to_day(
                day.id, day.class_id))
        menu.addSeparator()
        open_action = menu.addAction("打开作业统计")
        open_action.triggered.connect(lambda: self.open_homework_sheet())
        create_action = menu.addAction("＋ 新建作业项")
        create_action.triggered.connect(lambda: self.open_homework_sheet(create=True))
        position = self.status_label.mapToGlobal(
            QPoint(0, -menu.sizeHint().height() - 6)) if self.status_label.text() else \
            self.dock.mapToGlobal(QPoint(0, -menu.sizeHint().height() - 8))
        menu.exec(position)

    def _switch_to_day(self, homework_id: int, class_id: int = 0) -> None:
        self.current_homework_id = homework_id
        self.settings.active_homework_id = homework_id
        if class_id:
            self.settings.active_class_id = class_id
        self._last_submission = None
        self.camera_view.clear_marks()
        self._refresh_summary()
        summary = self.ctx.repo.homework_summary(homework_id)
        if summary is not None:
            late = " · 补交" if is_late(summary.created_at) else ""
            self.toast.show_result(f"已切换到 {day_label(summary.created_at)}",
                                   f"{summary.title} · 已交 {summary.submitted_count}/"
                                   f"{summary.total_students}{late}", "success")

    def _set_frozen(self, source: str, frozen: bool) -> None:
        """多个面板可能同时要求冻结画面，按来源计数，全部收起才恢复取景。"""
        if frozen:
            self._frozen_sources.add(source)
        else:
            self._frozen_sources.discard(source)
        self.camera_view.set_frozen(bool(self._frozen_sources))

    def _close_stats_silently(self) -> None:
        """收起统计页但不要自动回到作业项列表；调用方自己决定接下来去哪。"""
        self._suppress_stats_return = True
        try:
            self.stats_sheet.close_sheet()
        finally:
            self._suppress_stats_return = False

    def open_homework_sheet(self, create: bool = False) -> None:
        if self._paused:
            return
        self.close_cloud_sheet()
        self._close_stats_silently()
        self._layout_overlays()
        self.homework_sheet.open_sheet(create=create)
        self._set_frozen("homework", True)
        self._raise_overlays()

    def _on_homework_sheet_closed(self) -> None:
        self._set_frozen("homework", False)
        self._raise_overlays()

    def open_stats_sheet(self, class_id: int, item_title: str) -> None:
        if not class_id or not item_title:
            return
        self.homework_sheet.close_sheet()
        self._layout_overlays()
        self.stats_sheet.open_sheet(class_id, item_title)
        self._set_frozen("stats", True)
        self._raise_overlays()

    def _on_stats_closed(self) -> None:
        self._set_frozen("stats", False)
        if self._suppress_stats_return:
            return
        self.open_homework_sheet()

    def _start_scan_day(self, day_id: int, class_id: int) -> None:
        self._close_stats_silently()
        self.homework_sheet.close_sheet()
        self.close_cloud_sheet()
        self._switch_to_day(day_id, class_id)

    def _on_work_changed(self) -> None:
        self._refresh_summary()
        self.request_sync()

    def _show_toast(self, title: str, subtitle: str, kind: str) -> None:
        self.toast.show_result(title, subtitle, kind or "success")

    def _export_stats(self, class_id: int, item_title: str) -> None:
        if not class_id:
            self.toast.show_result("还没有可导出的班级", "", "warning")
            return
        if item_title:
            items = [self.ctx.repo.homework_stats(class_id, item_title)]
        else:
            items = self.ctx.repo.all_homework_stats(class_id)
        if not any(item.days for item in items):
            self.toast.show_result("还没有可导出的布置", "先给作业项加一天再导出", "warning")
            return
        school_class = self.ctx.repo.get_class(class_id)
        class_name = school_class.name if school_class else ""
        target = unique_path(self.settings.export_dir, default_file_name(class_name))
        path, _ = QFileDialog.getSaveFileName(self, "导出作业统计", str(target),
                                             "Excel 工作簿 (*.xlsx)")
        if not path:
            return
        self.toast.show_result("正在导出", Path(path).name, "info")

        def done(saved) -> None:
            self.toast.show_result("已导出", Path(saved).name, "success")
            QDesktopServices.openUrl(QUrl.fromLocalFile(str(Path(saved).parent)))

        def failed(error) -> None:
            self.toast.show_result("导出失败", str(error)[:60], "error")

        run_async(lambda: write_homework_stats(Path(path), items, class_name),
                  done, failed, self)

    # 手输录入

    def open_manual_input(self) -> None:
        if self._paused:
            return
        summary = self._active_summary()
        if summary is None:
            self.toast.show_result("先选一次布置", "手输也要有一个正在收的布置日", "warning")
            self.open_homework_sheet()
            return
        students = self.ctx.repo.list_students(summary.class_id)
        if not students:
            self.toast.show_result("这个班还没有名单", "扫码遇到新学号可以直接补录", "warning")
            return
        recorded = {student.id for student in self.ctx.repo.list_submitted(
            summary.id, summary.class_id)}
        target = f"{summary.title} · {day_label(summary.created_at)}"
        self._manual_recorded = 0
        dialog = ScanInputDialog(self, students, lambda student: self._record_manual(student,
                                                                                    summary),
                                 submitted_ids=recorded, target_text=target)
        self._paused = True
        dialog.exec()
        self._paused = False
        if self._manual_recorded:
            self.toast.show_result("手输完成", f"本次记了 {self._manual_recorded} 人", "success")

    def _record_manual(self, student: Student, summary) -> tuple[bool, str]:
        created = self.ctx.repo.mark_submitted(self.current_homework_id, student.id, "manual")
        if not created:
            return False, f"{student.name} 这一列已经记过了"
        self._manual_recorded += 1
        self._last_submission = (self.current_homework_id, student.id, student.name)
        self._refresh_summary()
        self.request_sync()
        late = is_late(summary.created_at)
        return True, f"{student.name} 已交" + ("（补交）" if late else "")

    # ------------------------------------------------------------------ 账号与同步

    def _on_login_button(self) -> None:
        if not self.settings.logged_in:
            self.open_login()
            return
        menu = QMenu(self)
        menu.setStyleSheet(MENU_QSS)
        header = menu.addAction(f"已登录：{mask_phone(self.settings.phone)}")
        header.setEnabled(False)
        menu.addSeparator()
        sync_action = menu.addAction("立即同步")
        sync_action.triggered.connect(lambda: self.sync_now(manual=True))
        logout_action = menu.addAction("退出登录")
        logout_action.triggered.connect(self.logout)
        position = self.login_button.mapToGlobal(
            QPoint(0, -menu.sizeHint().height() - 8))
        menu.exec(position)

    def open_login(self) -> None:
        if self._paused:
            return
        dialog = LoginDialog(self, self.ctx)
        self._paused = True
        accepted = bool(dialog.exec())
        self._paused = False
        if not accepted:
            return
        self._update_account_ui()
        self._update_pending_ui()
        self.cloud_sheet.update_state(self.ctx.repo.pending_count())
        self.cloud_sheet.refresh()
        self.toast.show_result("已登录", f"{mask_phone(self.settings.phone)} · 正在同步名单…",
                               "success")
        self.request_sync()

    def logout(self) -> None:
        dialog = ConfirmDialog(self, "退出登录",
                               "退出后扫码记录只保存在本机，下次登录会自动补传。",
                               "退出登录", "取消", danger=True)
        self._paused = True
        accepted = bool(dialog.exec())
        self._paused = False
        if not accepted:
            return
        self.ctx.sync.logout()
        self._sync_error = ""
        self._update_account_ui()
        self._update_pending_ui()
        self.cloud_sheet.files = []
        self.cloud_sheet.render_files()
        self.cloud_sheet.update_state(self.ctx.repo.pending_count())
        self.toast.show_result("已退出登录", "数据仍保存在本机", "warning")

    def _update_account_ui(self) -> None:
        logged_in = self.settings.logged_in
        if logged_in:
            phone = mask_phone(self.settings.phone) or "账号"
            self.login_button.setText(phone)
            self.login_button.setToolTip("账号与同步")
            self.login_button.setIcon(glyph_icon(GLYPH_PERSON, ACCENT, 14))
        else:
            self.login_button.setText("登录")
            self.login_button.setToolTip("登录文枢账号")
            self.login_button.setIcon(glyph_icon(GLYPH_PERSON, TEXT_SECONDARY, 14))
        self._update_sound_icon()

    def _update_pending_ui(self) -> None:
        pending = self.ctx.repo.pending_count()
        logged_in = self.settings.logged_in
        self.cloud_sheet.update_state(pending)
        if not logged_in:
            self.sync_chip.set_text(f"待同步 {pending}" if pending else "未登录")
            self.sync_chip.set_dot(WARNING if pending else None)
            self.sync_chip.set_colors(TEXT_SECONDARY, QColor(255, 255, 255, 16),
                                      QColor(255, 255, 255, 24))
            self.sync_chip.setToolTip("登录后才会同步到云端")
            return
        if self._syncing:
            self.sync_chip.set_text("同步中")
            self.sync_chip.set_dot(ACCENT)
            self.sync_chip.set_colors(TEXT_PRIMARY, with_alpha(ACCENT, 42),
                                      with_alpha(ACCENT, 110))
            self.sync_chip.setToolTip("正在和云端交换数据")
            return
        if self._sync_error:
            self.sync_chip.set_text("同步失败")
            self.sync_chip.set_dot(DANGER)
            self.sync_chip.set_colors(DANGER, with_alpha(DANGER, 34), with_alpha(DANGER, 96))
            self.sync_chip.setToolTip(f"上次同步失败：{self._sync_error}（点击重试）")
            return
        if pending:
            self.sync_chip.set_text(f"待同步 {pending}")
            self.sync_chip.set_dot(WARNING)
            self.sync_chip.set_colors(WARNING, QColor(255, 255, 255, 18),
                                      with_alpha(WARNING, 70))
            self.sync_chip.setToolTip("点击立即同步")
            return
        self.sync_chip.set_text("已同步")
        self.sync_chip.set_dot(SUCCESS)
        self.sync_chip.set_colors(SUCCESS, QColor(255, 255, 255, 16),
                                  with_alpha(SUCCESS, 60))
        self.sync_chip.setToolTip("数据已与云端一致")

    def request_sync(self) -> None:
        if not self.settings.auto_sync or not self.settings.logged_in or self._closing:
            return
        self._sync_timer.start()

    def sync_now(self, manual: bool = False) -> None:
        if self._syncing:
            return
        if not self.settings.logged_in:
            self.open_login()
            return
        self._syncing = True
        self._sync_error = ""
        self.cloud_sheet.set_syncing(True)
        self._update_pending_ui()

        def done(result) -> None:
            self._finish_sync()
            self._update_pending_ui()
            self._refresh_summary()
            self.cloud_sheet.set_syncing(False)
            if manual:
                summary = f"上传 {result.uploaded} 条 · 下载 {result.downloaded} 条"
                self.toast.show_result("同步完成", summary, "success")
                self.cloud_sheet.set_note(f"同步完成：{summary}")
                self.cloud_sheet.refresh()

        def failed(error) -> None:
            self._finish_sync()
            self._sync_error = str(error)
            self._update_account_ui()
            self._update_pending_ui()
            self.cloud_sheet.set_syncing(False)
            if manual:
                self.toast.show_result("同步失败", str(error)[:48], "error")
                self.cloud_sheet.set_note(f"同步失败：{error}", "error")

        run_async(self.ctx.sync.sync, done, failed, self)

    def run_silent_sync(self) -> None:
        if self._syncing or not self.settings.logged_in or not self.settings.auto_sync \
                or self._closing:
            return
        self._syncing = True
        self._update_pending_ui()
        self.cloud_sheet.set_syncing(True)

        def done(_result) -> None:
            self._finish_sync()
            self._update_pending_ui()
            self._refresh_summary()
            self.cloud_sheet.set_syncing(False)

        def failed(error) -> None:
            self._finish_sync()
            self._sync_error = str(error)
            self._update_account_ui()
            self._update_pending_ui()
            self.cloud_sheet.set_syncing(False)

        run_async(self.ctx.sync.sync, done, failed, self)

    def _finish_sync(self) -> None:
        self._syncing = False
        if self.settings.logged_in:
            self.cloud_sheet.update_state(self.ctx.repo.pending_count())

    # ------------------------------------------------------------------ 云空间面板

    def toggle_cloud_sheet(self) -> None:
        if self.cloud_sheet.isVisible():
            self.close_cloud_sheet()
            return
        self.open_cloud_sheet()

    def open_cloud_sheet(self) -> None:
        if self.cloud_sheet.isVisible():
            return
        self._layout_overlays()
        self.scrim.setGeometry(self.rect())
        self.scrim.show()
        self._set_frozen("cloud", True)
        self.cloud_sheet.open_sheet()
        self._raise_overlays()

    def close_cloud_sheet(self) -> None:
        if not self.cloud_sheet.isVisible():
            return
        self.cloud_sheet.close_sheet()
        self.scrim.hide()

    def _on_sheet_closed(self) -> None:
        self.scrim.hide()
        self._set_frozen("cloud", False)

    # ------------------------------------------------------------------ 退出

    def exit_app(self) -> None:
        pending = self.ctx.repo.pending_count()
        if pending and self.settings.logged_in:
            message = f"还有 {pending} 条记录没同步，退出后下次启动会自动补传。确定退出？"
        elif pending:
            message = f"还有 {pending} 条记录没同步，登录后才会传上云端。确定退出？"
        else:
            message = f"确定退出 {APP_NAME} {APP_EDITION} 吗？"
        dialog = ConfirmDialog(self, "退出", message, "退出", "继续扫码", danger=True)
        self._paused = True
        accepted = bool(dialog.exec())
        self._paused = False
        if accepted:
            self.close()
