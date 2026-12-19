from __future__ import annotations

import os
import threading
from dataclasses import dataclass

# 常见笔记本/一体机最多两三个摄像头，扫到第 6 个还打不开就认为没有别的了
MAX_PROBE = 6

# 必须在第一次 import cv2 之前设置，否则 OpenCV 仍会往 stderr 打后端探测警告
os.environ.setdefault("OPENCV_LOG_LEVEL", "SILENT")
os.environ.setdefault("OPENCV_VIDEOIO_PRIORITY_MSMF", "1")

_CACHE: list["CameraInfo"] | None = None
_OPEN_LOCK = threading.RLock()
# 哪个后端能打开哪台设备：MSMF 对虚拟摄像头经常失败，记住成功的后端能省一次失败尝试
_BACKEND_BY_INDEX: dict[int, int | None] = {}
_PREOPENED: dict[int, object] = {}
_PREOPENING: dict[int, threading.Thread] = {}
# 采集高度：1080p 读一帧约 0.2 核，1440p 要 0.7 核，默认取前者；远处的码可调高
_CAPTURE_HEIGHT = 1080


def set_capture_height(height: int) -> None:
    """调整采集高度（720/1080/1440）。越高越能认远处的码，但取景和预览更费 CPU。"""
    global _CAPTURE_HEIGHT
    _CAPTURE_HEIGHT = max(480, int(height))


def _capture_size() -> tuple[int, int]:
    height = _CAPTURE_HEIGHT
    return max(640, round(height * 16 / 9)), height


@dataclass(frozen=True)
class CameraInfo:
    index: int
    label: str


def _cv2():
    """按需导入并压低 OpenCV 日志：摄像头探测失败时的 WARN 不该吓到老师。"""
    try:
        import cv2
    except ImportError:
        return None
    try:
        cv2.setLogLevel(0)  # LOG_LEVEL_SILENT
    except Exception:  # noqa: BLE001 - 老版本没有 setLogLevel
        pass
    try:
        cv2.utils.logging.setLogLevel(cv2.utils.logging.LOG_LEVEL_SILENT)
    except Exception:  # noqa: BLE001
        pass
    # 每帧只是把 1440p 缩到 1600 宽，OpenCV 默认按核数开线程反而把 CPU 拉满
    try:
        cv2.setNumThreads(1)
    except Exception:  # noqa: BLE001
        pass
    return cv2


def preload_opencv() -> bool:
    """在主线程先导入 OpenCV：import 锁是全局的，放在预打开线程里会等 Qt 导完才轮到它。"""
    return _cv2() is not None


def _backends(cv2) -> list[int | None]:
    """Windows 上只试 MSMF 与 DSHOW。

    不落回自动探测（None）：自动探测会走 FFMPEG，而 FFMPEG 打不开设备索引，
    只会往 stderr 刷一条「libavdevice」警告，没有任何收益。
    """
    if os.name != "nt":
        return [None]
    return [backend for backend in (getattr(cv2, "CAP_MSMF", None),
                                    getattr(cv2, "CAP_DSHOW", None))
            if backend]


def backend_hint(index: int) -> int | None:
    return _BACKEND_BY_INDEX.get(index)


def set_backend_hint(index: int, backend: int | None) -> None:
    if backend is not None:
        _BACKEND_BY_INDEX[int(index)] = int(backend)


def _ordered_backends(cv2, preferred: int | None) -> list[int | None]:
    backends = _backends(cv2)
    if preferred is not None and preferred in backends:
        backends = [preferred] + [backend for backend in backends if backend != preferred]
    return backends


def _prepare(cv2, capture) -> bool:
    """老版本 OpenCV 不支持「带参数打开」时，用 set 兜底。

    每次 set 高度都会让驱动重建流（实测 ~430ms），所以只在必要时走这条路；
    帧率不设置，交给相机默认值——取景线程会按实测节奏降采样。
    """
    try:
        width, height = _capture_size()
        capture.set(cv2.CAP_PROP_FRAME_WIDTH, width)
        capture.set(cv2.CAP_PROP_FRAME_HEIGHT, height)
        capture.set(cv2.CAP_PROP_BUFFERSIZE, 1)
        actual = int(capture.get(cv2.CAP_PROP_FRAME_WIDTH) or 0)
        if actual and actual < 1000:
            capture.set(cv2.CAP_PROP_FRAME_WIDTH, 1280)
            capture.set(cv2.CAP_PROP_FRAME_HEIGHT, 720)
        return True
    except Exception:  # noqa: BLE001 - 某些后端不支持设置，用默认分辨率也能跑
        return True


def _open_with_params(cv2, index: int, backend: int | None):
    """带分辨率参数直接打开：DSHOW 上比「先打开再 set」快一倍（400ms vs 900ms）。"""
    try:
        width, height = _capture_size()
        params = [cv2.CAP_PROP_FRAME_WIDTH, width,
                  cv2.CAP_PROP_FRAME_HEIGHT, height,
                  cv2.CAP_PROP_BUFFERSIZE, 1]
        capture = cv2.VideoCapture(index, backend, params)
    except Exception:  # noqa: BLE001 - 老版本 OpenCV 没有这个重载
        return None
    if capture.isOpened():
        actual_width = int(capture.get(cv2.CAP_PROP_FRAME_WIDTH) or 0)
        actual_height = int(capture.get(cv2.CAP_PROP_FRAME_HEIGHT) or 0)
        if actual_width >= 1000 or actual_height >= 700:
            return capture
    capture.release()
    return None


def _open_now(index: int, preferred: int | None = None):
    cv2 = _cv2()
    if cv2 is None:
        return None
    for backend in _ordered_backends(cv2, preferred):
        capture = _open_with_params(cv2, index, backend) if backend is not None else None
        if capture is None:
            capture = cv2.VideoCapture(index) if backend is None else cv2.VideoCapture(
                index, backend)
            if not capture.isOpened():
                capture.release()
                continue
            _prepare(cv2, capture)
        _BACKEND_BY_INDEX[int(index)] = backend
        return capture
    return None


def _has_frame(capture) -> bool:
    """个别虚拟摄像头 isOpened 为真但永远读不到帧，探测时要验证。"""
    for _ in range(2):
        try:
            ok, frame = capture.read()
        except Exception:  # noqa: BLE001
            return False
        if ok and frame is not None:
            return True
    return False


def open_capture(index: int, preferred: int | None = None, verify: bool = False):
    """打开指定索引的摄像头，返回可用的 VideoCapture，失败返回 None。

    :param index: OpenCV 设备下标。
    :param preferred: 上次成功的后端，优先尝试，省掉一次失败尝试。
    :param verify: 是否读一帧确认真的出画面（探测用；取景直接交给线程去等）。
    """
    with _OPEN_LOCK:
        thread = _PREOPENING.pop(index, None)
        preopened = _PREOPENED.pop(index, None)
    if thread is not None and thread.is_alive():
        thread.join(timeout=4.0)
        with _OPEN_LOCK:
            preopened = _PREOPENED.pop(index, None) or preopened
    if preopened is not None:
        return preopened
    capture = _open_now(index, preferred or _BACKEND_BY_INDEX.get(int(index)))
    if capture is not None and verify and not _has_frame(capture):
        capture.release()
        return None
    return capture


def preopen_camera(index: int) -> None:
    """后台先把摄像头打开：界面构建那几百毫秒正好盖掉设备启动时间。"""
    index = int(index)
    with _OPEN_LOCK:
        if index in _PREOPENED or index in _PREOPENING:
            return

        def work() -> None:
            capture = None
            try:
                capture = _open_now(index, _BACKEND_BY_INDEX.get(index))
            except Exception:  # noqa: BLE001 - 预打开失败不影响正常流程
                capture = None
            with _OPEN_LOCK:
                _PREOPENING.pop(index, None)
                if capture is not None:
                    _PREOPENED[index] = capture

        thread = threading.Thread(target=work, name=f"camera-preopen-{index}", daemon=True)
        _PREOPENING[index] = thread
    thread.start()


def _system_names() -> list[str]:
    """用 Qt Multimedia 取系统里的摄像头名字，仅用于展示，索引仍以 OpenCV 为准。"""
    try:
        from PyQt5.QtMultimedia import QCameraInfo
    except Exception:  # noqa: BLE001 - 没装 multimedia 就退化为序号
        return []
    try:
        return [camera.description() for camera in QCameraInfo.availableCameras()]
    except Exception:  # noqa: BLE001
        return []


def system_camera_names() -> list[str]:
    """系统枚举到的摄像头名字，不打开设备，毫秒级返回。

    索引仍以 OpenCV 为准：名字只用于展示，数量对得上时按发现顺序配对。
    """
    return _system_names()


def probe_cameras(limit: int = MAX_PROBE, force: bool = False,
                  exclude: set[int] | None = None) -> list[CameraInfo]:
    """探测可用摄像头。

    结果按进程缓存：反复探测会反复占用设备、也拖慢首帧；只有用户点「重新检测」
    时才 ``force=True``。``exclude`` 用于跳过正在出画面的设备（重新探测不能抢它）。

    摄像头索引可能不连续：0 号被别的程序占用或干脆不存在时，真实设备会在 1 号。
    名字数量与设备数量一致时按发现顺序配对，否则退回「摄像头 N」。
    """
    global _CACHE
    skip = set(exclude or ())
    if not skip and not force and _CACHE is not None:
        return list(_CACHE)
    names = _system_names()
    opened: list[int] = []
    for index in range(limit):
        if index in skip:
            continue
        capture = open_capture(index, verify=True)
        if capture is None:
            continue
        capture.release()
        opened.append(index)
    paired = bool(names) and len(names) == len(opened)
    cameras: list[CameraInfo] = []
    for position, index in enumerate(opened):
        if paired:
            label = names[position] or f"摄像头 {index}"
        else:
            label = names[index] if index < len(names) and names[index] else f"摄像头 {index}"
        cameras.append(CameraInfo(index, label))
    if not skip:
        _CACHE = cameras
    return cameras


def clear_cache() -> None:
    global _CACHE
    _CACHE = None
