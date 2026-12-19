from __future__ import annotations

import time
from collections import OrderedDict
from pathlib import Path

from PyQt5.QtCore import QThread, Qt, pyqtSignal
from PyQt5.QtGui import QImage, QPixmap
from PyQt5.QtWidgets import (
    QHBoxLayout,
    QLabel,
    QLineEdit,
    QSizePolicy,
    QVBoxLayout,
    QWidget,
)

from qfluentwidgets import ComboBox, FluentIcon

from app.core.camera import CameraInfo, open_capture, probe_cameras
from app.core.crypto import InvalidQrError, QrCrypto
from app.core.daykey import label as day_label
from app.core.export import format_time
from app.core.models import Student
from app.ui.base import BasePage
from app.ui.dialogs import Field, FormDialog, StudentSearchDialog
from app.ui.tasks import run_async
from app.ui.theme import DANGER, SUCCESS, TEXT_MUTED, TEXT_PRIMARY, TEXT_SECONDARY, GlassCard
from app.ui.widgets import icon_button, link_button, make_label, outline_button, primary_button

# 摄像头线程不挂在页面上：页面被销毁时线程可能还在读帧，等它自己结束更安全
_LIVE_WORKERS: set["CameraWorker"] = set()


class CameraWorker(QThread):
    frame_ready = pyqtSignal(QImage)
    codes_ready = pyqtSignal(list)
    failed = pyqtSignal(str)

    def __init__(self, index: int = 0):
        super().__init__()
        self.index = index
        self._running = True

    def stop(self) -> None:
        self._running = False

    def run(self) -> None:
        try:
            import cv2
        except ImportError:
            self.failed.emit("未安装 opencv-python，无法使用摄像头")
            return
        from app.core.qrdecode import decode_array

        capture = open_capture(self.index)
        if capture is None:
            self.failed.emit("无法打开该摄像头")
            return
        try:
            frame_index = 0
            last_thorough = 0.0
            while self._running:
                ok, frame = capture.read()
                if not ok:
                    time.sleep(0.05)
                    continue
                frame_index += 1
                rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
                height, width, channels = rgb.shape
                image = QImage(rgb.data, width, height, channels * width,
                               QImage.Format_RGB888).copy()
                self.frame_ready.emit(image)
                # 首帧就解码，之后隔帧解码；分块找小码较慢，最多每 2 秒做一次
                if frame_index % 2 == 1:
                    now = time.time()
                    thorough = (now - last_thorough) >= 2.0
                    codes = decode_array(frame, thorough=thorough)
                    if thorough:
                        last_thorough = now
                    if codes:
                        self.codes_ready.emit(codes)
        finally:
            capture.release()


class ScanPage(BasePage):
    DEDUP_WINDOW_MS = 3000

    def __init__(self, ctx, window, homework_id: int, class_id: int, class_name: str,
                 parent: QWidget | None = None):
        summary = ctx.repo.homework_summary(homework_id)
        title = summary.title if summary else "扫码收缴"
        day_text = day_label(summary.created_at) if summary else ""
        subtitle = " · ".join(part for part in (class_name, day_text, "扫码收缴") if part)
        super().__init__(ctx, window, title, subtitle, show_back=True, parent=parent)
        self.homework_id = homework_id
        self.class_id = class_id
        self.class_name = class_name
        self.day_text = day_text
        self.crypto = QrCrypto(ctx.settings.effective_secret(), ctx.settings.issuer)
        self._seen: OrderedDict[str, int] = OrderedDict()
        self._worker: CameraWorker | None = None
        self._cameras: list[CameraInfo] = []

        self.camera_button = icon_button(FluentIcon.CAMERA, "打开/关闭摄像头")
        self.camera_button.clicked.connect(self.toggle_camera)
        self.image_button = icon_button(FluentIcon.IMAGE_EXPORT, "从图片识别")
        self.image_button.clicked.connect(self.scan_image)
        self.refresh_button = icon_button(FluentIcon.SYNC, "重新检测摄像头")
        self.refresh_button.clicked.connect(
            lambda: self.refresh_cameras(quiet=False, force=True))
        self.search_button = link_button("手输", FluentIcon.EDIT)
        self.search_button.setToolTip("二维码丢了时，用学号/姓名/拼音搜索录入")
        self.search_button.clicked.connect(self.open_search_entry)
        self.header.add_action(self.search_button)
        self.header.add_action(self.image_button)
        self.header.add_action(self.refresh_button)
        self.header.add_action(self.camera_button)

        body = QHBoxLayout()
        body.setContentsMargins(0, 0, 0, 0)
        body.setSpacing(16)

        self.preview_card = GlassCard(radius=22, padding=10)
        self.preview = QLabel("等待识别…")
        self.preview.setAlignment(Qt.AlignCenter)
        self.preview.setMinimumSize(420, 280)
        self.preview.setSizePolicy(QSizePolicy.Expanding, QSizePolicy.Expanding)
        self.preview.setStyleSheet(
            "background: #0E1319; border-radius: 14px; color: #C9D4E3; font-size: 15px;")
        self.preview_card.layout.addWidget(self.preview, 1)

        camera_row = QHBoxLayout()
        camera_row.setContentsMargins(4, 2, 4, 2)
        camera_row.setSpacing(8)
        self.camera_hint = make_label("摄像头可同时识别多个二维码；也可用扫码枪 / 手动录入", 9,
                                      False, TEXT_MUTED)
        camera_row.addWidget(self.camera_hint, 1)
        self.camera_combo = ComboBox(self)
        self.camera_combo.setFixedHeight(32)
        self.camera_combo.setMinimumWidth(176)
        self.camera_combo.currentIndexChanged.connect(self._on_camera_selected)
        camera_row.addWidget(self.camera_combo)
        self.preview_card.layout.addLayout(camera_row)
        body.addWidget(self.preview_card, 3)

        side = QVBoxLayout()
        side.setSpacing(12)
        stat_card = GlassCard(radius=22, padding=18)
        self.name_label = make_label("等待识别…", 20, True, TEXT_PRIMARY)
        self.message_label = make_label("", 10, False, TEXT_SECONDARY)
        self.name_label.setWordWrap(True)
        self.message_label.setWordWrap(True)
        stat_card.layout.addWidget(self.name_label)
        stat_card.layout.addWidget(self.message_label)
        self.summary_label = make_label("已交 0 · 未交 0", 11, True, TEXT_SECONDARY)
        stat_card.layout.addWidget(self.summary_label)
        side.addWidget(stat_card)

        recent_card = GlassCard(radius=22, padding=16)
        recent_header = QHBoxLayout()
        recent_header.addWidget(make_label("最近识别", 11, True, TEXT_PRIMARY))
        recent_header.addStretch(1)
        self.recent_container = QVBoxLayout()
        self.recent_container.setSpacing(6)
        self.recent_container.setAlignment(Qt.AlignTop)
        recent_card.layout.addLayout(recent_header)
        recent_card.layout.addLayout(self.recent_container)
        self.recent_empty = make_label("还没有识别记录", 9, False, TEXT_MUTED)
        recent_card.layout.addWidget(self.recent_empty)
        side.addWidget(recent_card, 1)
        body.addLayout(side, 2)
        self.column.add_layout(body)

        bottom = GlassCard(radius=20, padding=14)
        keyboard_row = QHBoxLayout()
        keyboard_row.setSpacing(10)
        self.wedge_input = QLineEdit()
        self.wedge_input.setPlaceholderText("扫码枪/USB 扫码器直接扫描，回车提交；也可粘贴二维码原文")
        self.wedge_input.setFont(self.font())
        self.wedge_input.setMinimumHeight(38)
        self.wedge_input.returnPressed.connect(self._on_wedge_submit)
        keyboard_row.addWidget(self.wedge_input, 1)
        self.manual_button = outline_button("手动录入", FluentIcon.EDIT)
        self.manual_button.clicked.connect(self.manual_entry)
        keyboard_row.addWidget(self.manual_button)
        bottom.layout.addLayout(keyboard_row)
        self.column.add(bottom)

        self.show_footer()
        footer = QHBoxLayout()
        footer.addStretch(1)
        self.finish_button = primary_button("结束收缴", FluentIcon.CHECKBOX)
        self.finish_button.clicked.connect(self.finish_scanning)
        footer.addWidget(self.finish_button)
        self.footer_layout.addLayout(footer)

        self.camera_combo.addItem(f"摄像头 {self.ctx.settings.scan_camera_index + 1}", userData=
                                  self.ctx.settings.scan_camera_index)
        self.refresh_counts()
        self.wedge_input.setFocus()
        self.schedule(120, self.start_camera)
        self.schedule(400, lambda: self.refresh_cameras(quiet=True))

    def on_show(self) -> None:
        self.refresh_counts()
        self.wedge_input.setFocus()

    def on_hide(self) -> None:
        self.stop_camera()

    def _accept(self, raw: str) -> bool:
        now = int(time.time() * 1000)
        last = self._seen.get(raw)
        for key in [key for key, stamp in self._seen.items()
                    if now - stamp > self.DEDUP_WINDOW_MS * 4]:
            self._seen.pop(key, None)
        if last is not None and now - last < self.DEDUP_WINDOW_MS:
            return False
        self._seen[raw] = now
        return True

    def _on_wedge_submit(self) -> None:
        text = self.wedge_input.text().strip()
        self.wedge_input.clear()
        if text:
            self.handle_payload(text)

    def handle_payload(self, raw: str) -> None:
        self.handle_codes([raw])

    def _process(self, raw: str) -> tuple[str, Student | None, str]:
        """解析并落库一条二维码，返回 (状态, 学生, 提示文案)。"""
        payload = QrCrypto.normalize(raw)
        if not payload:
            return "ignored", None, ""
        if not self._accept(payload):
            return "ignored", None, ""
        try:
            parsed = self.crypto.decrypt(payload)
        except InvalidQrError as error:
            return "invalid", None, str(error)
        student = self.ctx.repo.student_by_no(self.class_id, parsed.student_no)
        if student is None:
            return "unknown", None, f"未找到学号 {parsed.student_no} 的学生"
        created = self.ctx.repo.mark_submitted(self.homework_id, student.id, payload)
        return ("success" if created else "duplicate"), student, ""

    def handle_codes(self, codes: list[str]) -> None:
        """同一帧里可能有多张二维码：一起处理，界面只汇总一次。"""
        results = [self._process(code) for code in codes]
        results = [item for item in results if item[0] != "ignored"]
        if not results:
            return
        successes = [item for item in results if item[0] == "success"]
        duplicates = [item for item in results if item[0] == "duplicate"]
        unknown = [item for item in results if item[0] == "unknown"]
        invalid = [item for item in results if item[0] == "invalid"]

        if len(successes) > 1:
            names = "、".join(item[1].name for item in successes if item[1])
            self.show_result(f"{len(successes)} 人已交", names, True)
        elif successes:
            student = successes[0][1]
            self.show_result(f"{student.name} 已交", f"学号 {student.student_no}", True)
        elif duplicates:
            student = duplicates[0][1]
            self.show_result(student.name, f"{student.name} 已记录过", False)
        elif unknown:
            self.show_result(unknown[0][2], "", False)
        elif invalid:
            self.show_result("无效二维码（非本系统生成）", invalid[0][2], False)

        if successes:
            self.window_ref.request_sync()
        self.refresh_counts()

    def show_result(self, name: str, message: str, success: bool) -> None:
        color = SUCCESS if success else DANGER
        self.name_label.setText(name)
        self.name_label.setStyleSheet(f"color: {color.name()}; background: transparent;")
        self.message_label.setText(message)
        # 提示音默认关闭：课堂上连续扫码时每响一下都很吵，需要时在设置里打开
        if success and self.ctx.settings.scan_sound:
            try:
                from PyQt5.QtWidgets import QApplication

                QApplication.beep()
            except Exception:  # noqa: BLE001 - 提示音失败不影响业务
                pass

    def refresh_counts(self) -> None:
        summary = self.ctx.repo.homework_summary(self.homework_id)
        total = summary.total_students if summary else 0
        submitted = summary.submitted_count if summary else 0
        unsubmitted = max(0, total - submitted)
        self.summary_label.setText(f"已交 {submitted} · 未交 {unsubmitted}")
        self.header.set_subtitle(
            " · ".join(part for part in (self.class_name, self.day_text,
                                         f"已交 {submitted} / {total}") if part))
        if submitted >= total and total > 0:
            self.message_label.setText("全员已交，收工！")
        self.render_recent()

    def render_recent(self) -> None:
        while self.recent_container.count():
            item = self.recent_container.takeAt(0)
            widget = item.widget()
            if widget is not None:
                widget.deleteLater()
        rows = self.ctx.repo.recent_submissions(self.homework_id, limit=6)
        self.recent_empty.setVisible(not rows)
        for student, submission in rows:
            row = QWidget()
            row.setAttribute(Qt.WA_StyledBackground, False)
            layout = QHBoxLayout(row)
            layout.setContentsMargins(2, 2, 2, 2)
            layout.setSpacing(8)
            layout.addWidget(make_label(student.name, 10, True, TEXT_PRIMARY), 1)
            layout.addWidget(make_label(format_time(submission.scanned_at), 9, False,
                                        TEXT_MUTED))
            undo = icon_button(FluentIcon.CANCEL, "撤销这条记录")
            undo.setFixedSize(26, 26)
            undo.clicked.connect(lambda _=False, s=student: self.undo_submission(s))
            layout.addWidget(undo)
            self.add_card(self.recent_container, row)
        self.recent_empty.setVisible(not rows)
        self.relayout()

    def undo_submission(self, student: Student) -> None:
        self.ctx.repo.undo_submission(self.homework_id, student.id)
        self.toast(f"已撤销 {student.name} 的记录")
        self.window_ref.request_sync()
        self.refresh_counts()

    def open_search_entry(self) -> None:
        students = self.ctx.repo.list_students(self.class_id)
        if not students:
            self.toast("这个班还没有学生，请先导入名单", "warning")
            return
        submitted = {student.id for student in
                     self.ctx.repo.list_submitted(self.homework_id, self.class_id)}
        dialog = StudentSearchDialog(self.window_ref, students, self.record_from_search,
                                     submitted=submitted)
        dialog.exec()
        dialog.deleteLater()
        self.refresh_counts()

    def record_from_search(self, student: Student) -> str:
        """手输选中一人即算交；状态按「今天 vs 该列日期」自动判定补交。"""
        try:
            created = self.ctx.repo.mark_submitted(self.homework_id, student.id, "manual")
        except Exception as error:  # noqa: BLE001 - 写库失败要提示，不能打断连续补录
            self.toast(f"记录失败：{error}", "error")
            return f"记录失败：{error}"
        self.window_ref.request_sync()
        self.refresh_counts()
        if created:
            self.show_result(f"{student.name} 已交", f"学号 {student.student_no}（手输）", True)
            return f"{student.name} 已记录"
        self.show_result(student.name, f"{student.name} 本次已记录", False)
        return f"{student.name} 本次已记录"

    def manual_entry(self) -> None:
        dialog = FormDialog(self.window_ref, "手动录入", [
            Field("student_no", "学号", placeholder="输入已交学生的学号"),
        ], validator=lambda values: None if values["student_no"] else "学号不能为空")
        if not dialog.exec():
            return
        values = dialog.values()
        student = self.ctx.repo.student_by_no(self.class_id, values["student_no"].strip())
        if student is None:
            self.toast(f"未找到学号 {values['student_no']} 的学生", "warning")
            return
        created = self.ctx.repo.mark_submitted(self.homework_id, student.id, "manual")
        if created:
            self.show_result(f"{student.name} 已交", f"学号 {student.student_no}（手动录入）", True)
            self.window_ref.request_sync()
        else:
            self.show_result(student.name, f"{student.name} 已记录过", False)
        self.refresh_counts()

    def scan_image(self) -> None:
        from PyQt5.QtWidgets import QFileDialog

        from app.core.qrdecode import decode_file, unique

        path, _ = QFileDialog.getOpenFileName(
            self.window_ref, "选择二维码图片", str(Path.home()),
            "图片 (*.png *.jpg *.jpeg *.bmp *.webp);;所有文件 (*.*)")
        if not path:
            return
        codes = unique(decode_file(Path(path)))
        if not codes:
            self.toast("图片里没有识别到二维码", "warning")
            return
        for code in codes:
            self._seen.pop(QrCrypto.normalize(code), None)
        self.handle_codes(codes)

    def refresh_cameras(self, quiet: bool = False, force: bool = False) -> None:
        if not quiet:
            self.toast("正在检测摄像头…")
        # 探测会独占设备，先停掉正在用的摄像头，探测完再按新选择打开
        had_camera = self._worker is not None
        if had_camera:
            self.stop_camera()

        def done(cameras: list[CameraInfo]) -> None:
            self._cameras = cameras
            self.camera_combo.blockSignals(True)
            self.camera_combo.clear()
            if not cameras:
                self.camera_combo.addItem("未检测到摄像头", userData=-1)
                self.camera_combo.blockSignals(False)
                if not quiet:
                    self.toast("没有检测到可用摄像头", "warning")
                if had_camera:
                    self.start_camera()
                return
            for camera in cameras:
                self.camera_combo.addItem(camera.label, userData=camera.index)
            current = self.ctx.settings.scan_camera_index
            index = next((pos for pos, camera in enumerate(cameras)
                          if camera.index == current), 0)
            self.camera_combo.setCurrentIndex(index)
            self.camera_combo.blockSignals(False)
            self.ctx.settings.scan_camera_index = cameras[index].index
            if not quiet:
                self.toast(f"检测到 {len(cameras)} 个摄像头")
            if had_camera:
                self.start_camera()

        run_async(lambda: probe_cameras(force=force), done, None, self)

    def selected_camera(self) -> int:
        data = self.camera_combo.currentData()
        if data is not None and int(data) >= 0:
            return int(data)
        return self.ctx.settings.scan_camera_index

    def _on_camera_selected(self, _index: int) -> None:
        data = self.camera_combo.currentData()
        if data is None or int(data) < 0:
            return
        index = int(data)
        if index == self.ctx.settings.scan_camera_index and self._worker is not None:
            return
        self.ctx.settings.scan_camera_index = index
        label = self.camera_combo.currentText()
        if self._worker is not None:
            self.stop_camera()
            self.start_camera()
            self.camera_hint.setText(f"已切换到 {label}")
        else:
            self.camera_hint.setText(f"下次打开将使用 {label}")

    def toggle_camera(self) -> None:
        if self._worker is not None:
            self.stop_camera()
            self.camera_hint.setText("摄像头已关闭，可点击右上角相机图标重新打开")
        else:
            self.start_camera()

    def start_camera(self) -> None:
        if self._worker is not None:
            return
        index = self.selected_camera()
        worker = CameraWorker(index)
        worker.frame_ready.connect(self._on_frame)
        worker.codes_ready.connect(self._on_codes)
        worker.failed.connect(self._on_camera_failed)
        worker.finished.connect(lambda w=worker: self._worker_finished(w))
        _LIVE_WORKERS.add(worker)
        self._worker = worker
        self.camera_hint.setText("正在打开摄像头…")
        worker.start()

    def _worker_finished(self, worker: CameraWorker) -> None:
        _LIVE_WORKERS.discard(worker)
        worker.deleteLater()
        if self._worker is worker:
            self._worker = None

    def stop_camera(self) -> None:
        worker = self._worker
        self._worker = None
        if worker is None:
            return
        worker.stop()
        # 读帧可能阻塞在驱动里，等不到就让它自己结束；线程没有父对象，不会随页面销毁
        worker.wait(2000)

    def _on_camera_failed(self, message: str) -> None:
        self._worker = None
        if len(self._cameras) > 1:
            message = f"{message}，可以在下方切换其他摄像头"
        self.camera_hint.setText(f"{message}；也可用扫码枪或手动录入")

    def _on_frame(self, image: QImage) -> None:
        if self.camera_hint.text().startswith(("正在打开摄像头", "无法打开", "未检测到")):
            self.camera_hint.setText("摄像头已打开，等待识别…")
        pixmap = QPixmap.fromImage(image)
        self.preview.setPixmap(pixmap.scaled(self.preview.size(), Qt.KeepAspectRatio,
                                             Qt.SmoothTransformation))

    def _on_codes(self, codes: list) -> None:
        self.handle_codes(codes)

    def finish_scanning(self) -> None:
        summary = self.ctx.repo.homework_summary(self.homework_id)
        total = summary.total_students if summary else 0
        submitted = summary.submitted_count if summary else 0
        from app.ui.dialogs import ChoiceDialog

        dialog = ChoiceDialog(self.window_ref, "收缴结束", ["返回班级", "查看未交名单"],
                              description=f"已交 {submitted} · 未交 {max(0, total - submitted)}",
                              yes_text="确定")
        if not dialog.exec():
            # 取消就是继续扫码，不离开当前页面
            self.wedge_input.setFocus()
            return
        self.stop_camera()
        if dialog.choice == "查看未交名单":
            from app.ui.report_page import ReportPage

            page = ReportPage(self.ctx, self.window_ref, self.homework_id, self.class_id,
                              self.class_name)
            self.window_ref.home_stack.replace(page)
            return
        self.go_back()
