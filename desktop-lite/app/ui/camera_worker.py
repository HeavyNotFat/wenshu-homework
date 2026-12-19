from __future__ import annotations

import threading
import time
from collections import deque

from PyQt5.QtCore import QThread, Qt, pyqtSignal
from PyQt5.QtGui import QImage

from app.core.camera import backend_hint, open_capture

# 取景只需要屏幕级别的像素，1440p 原帧直接送界面会白烧一半 CPU
DISPLAY_MAX_SIDE = 1600
# 毛玻璃只取一张很小的模糊图，面板放大后自然就是「磨砂」效果
FROST_MAX_SIDE = 240
# 目标是 30fps。摄像头多数是 30 或 60fps，用时间阈值判断会随读帧抖动忽快忽慢；
# 这里按实测出帧间隔决定「每几帧取一帧」，节奏才是均匀的
TARGET_INTERVAL = 1.0 / 30.0
# 分块搜远距离小码很慢，只在画面里没扫到东西时每 2 秒补一次
THOROUGH_INTERVAL = 2.0
RECENT_HIT_WINDOW = 3.0
DECODE_IDLE_SLEEP = 0.01
# 解码本身就要几十毫秒，连续满载会和界面线程抢 GIL，把预览压到 20fps 以下
DECODE_MIN_INTERVAL = 0.08
# 画面几乎没变时跳过解码：课堂里大多数时间是举着码在等，没必要一直满负荷识别
STATIC_CHANGE = 1.5
STATIC_REFRESH = 0.8


class CameraWorker(QThread):
    """读帧线程：只负责取景，识别交给 DecodeWorker，预览不会被解码拖慢。"""

    frame_ready = pyqtSignal(QImage)
    frost_ready = pyqtSignal(QImage)
    failed = pyqtSignal(str)
    opened = pyqtSignal(int)

    def __init__(self, index: int):
        super().__init__()
        self.index = index
        self._running = True
        self._lock = threading.Lock()
        self._latest = None
        self._sequence = 0
        self._taken = 0
        self._gaps: deque[float] = deque(maxlen=15)

    def stop(self) -> None:
        self._running = False

    def take_frame(self):
        """交出最新一帧给解码线程；没有新帧时返回 None。"""
        with self._lock:
            if self._latest is None or self._sequence == self._taken:
                return None
            self._taken = self._sequence
            return self._latest

    def run(self) -> None:
        try:
            import cv2
        except ImportError:
            self.failed.emit("未安装 opencv-python，无法使用摄像头")
            return
        capture = open_capture(self.index, preferred=backend_hint(self.index))
        if capture is None:
            self.failed.emit("无法打开摄像头")
            return
        try:
            self.opened.emit(self.index)
            last_read = 0.0
            since_emit = 0
            failures = 0
            while self._running:
                ok, frame = capture.read()
                if not ok or frame is None:
                    failures += 1
                    if failures > 40:
                        self.failed.emit("摄像头已断开，请重新连接或切换设备")
                        return
                    time.sleep(0.03)
                    continue
                failures = 0
                now = time.perf_counter()
                if last_read:
                    gap = now - last_read
                    if 0.002 <= gap <= 0.5:
                        self._gaps.append(gap)
                last_read = now
                with self._lock:
                    self._latest = frame
                    self._sequence += 1
                since_emit += 1
                if since_emit < self._stride():
                    continue
                since_emit = 0
                image = self._to_image(cv2, frame)
                self.frame_ready.emit(image)
                self.frost_ready.emit(
                    image.scaled(FROST_MAX_SIDE, FROST_MAX_SIDE,
                                 Qt.KeepAspectRatio, Qt.SmoothTransformation))
        finally:
            capture.release()

    def _stride(self) -> int:
        """按最近读帧间隔的中位数决定「每几帧取一帧」。

        用中位数而不是平均值：偶尔一次系统卡顿不能把节奏带偏；也不能用固定时间阈值，
        否则 60fps 的摄像头会被抖动的阈值压成忽快忽慢的 15~20fps。
        """
        if not self._gaps:
            return 1
        ordered = sorted(self._gaps)
        median = ordered[len(ordered) // 2]
        if median <= 0 or median >= TARGET_INTERVAL * 0.9:
            return 1
        # 上限 4：再快的摄像头也没必要为了压到 30fps 跳更多帧，跳太多反而显得卡
        return min(4, max(1, round(TARGET_INTERVAL / median)))

    @staticmethod
    def _to_image(cv2, frame) -> QImage:
        height, width = frame.shape[:2]
        longest = max(height, width)
        if longest > DISPLAY_MAX_SIDE:
            scale = DISPLAY_MAX_SIDE / float(longest)
            frame = cv2.resize(frame, (int(width * scale), int(height * scale)),
                               interpolation=cv2.INTER_AREA)
        rgb = cv2.cvtColor(frame, cv2.COLOR_BGR2RGB)
        height, width, channels = rgb.shape
        return QImage(rgb.data, width, height, channels * width, QImage.Format_RGB888).copy()


class DecodeWorker(QThread):
    """解码线程：始终解码最新一帧，识别慢一点也不会让画面掉帧。"""

    hits_ready = pyqtSignal(list)

    def __init__(self, camera: CameraWorker):
        super().__init__()
        self.camera = camera
        self._running = True

    def stop(self) -> None:
        self._running = False

    def run(self) -> None:
        # 解码依赖 numpy / OpenCV：放到解码线程里导入，界面启动不用等它
        import numpy as np

        from app.core.qrdecode import decode_hits

        last_thorough = 0.0
        last_hit = 0.0
        last_decode = 0.0
        signature = None
        while self._running:
            frame = self.camera.take_frame()
            if frame is None:
                time.sleep(DECODE_IDLE_SLEEP)
                continue
            now = time.time()
            if now - last_decode < DECODE_MIN_INTERVAL:
                time.sleep(DECODE_IDLE_SLEEP)
                continue
            current = frame[::24, ::24].astype(np.int16)
            if signature is not None and signature.shape == current.shape \
                    and now - last_decode < STATIC_REFRESH:
                change = float(np.abs(current - signature).mean())
                if change < STATIC_CHANGE:
                    time.sleep(DECODE_IDLE_SLEEP)
                    continue
            signature = current
            last_decode = now
            thorough = ((now - last_thorough) >= THOROUGH_INTERVAL
                        and (now - last_hit) >= RECENT_HIT_WINDOW)
            hits = decode_hits(frame, thorough=thorough)
            if thorough:
                last_thorough = now
            if hits:
                last_hit = time.time()
                self.hits_ready.emit(hits)
