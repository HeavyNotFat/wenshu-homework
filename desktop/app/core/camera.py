from __future__ import annotations

import os
from dataclasses import dataclass

# 常见笔记本/一体机最多两三个摄像头，扫到第 6 个还打不开就认为没有别的了
MAX_PROBE = 6

# 必须在第一次 import cv2 之前设置，否则 OpenCV 仍会往 stderr 打后端探测警告
os.environ.setdefault("OPENCV_LOG_LEVEL", "SILENT")
os.environ.setdefault("OPENCV_VIDEOIO_PRIORITY_MSMF", "1")

_CACHE: list["CameraInfo"] | None = None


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
    return cv2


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


def open_capture(index: int):
    """打开指定索引的摄像头，返回可用的 VideoCapture，失败返回 None。"""
    cv2 = _cv2()
    if cv2 is None:
        return None
    for backend in _backends(cv2):
        capture = cv2.VideoCapture(index) if backend is None else cv2.VideoCapture(
            index, backend)
        if not capture.isOpened():
            capture.release()
            continue
        capture = _negotiate_resolution(cv2, capture) or capture
        ok, frame = capture.read()
        if ok and frame is not None:
            return capture
        # 个别虚拟摄像头 isOpened 为真但首帧读不到，再试一次
        ok, frame = capture.read()
        if ok and frame is not None:
            return capture
        capture.release()
    return None


def _negotiate_resolution(cv2, capture):
    """尽量要到 1440p：默认 640×480 下，五米外的二维码只有几十像素。

    先请求 2560×1440，多数摄像头会自己降到支持的上限；不足 1600 宽再退 1920×1080。
    """
    try:
        capture.set(cv2.CAP_PROP_FRAME_WIDTH, 2560)
        capture.set(cv2.CAP_PROP_FRAME_HEIGHT, 1440)
        capture.set(cv2.CAP_PROP_FPS, 30)
        capture.set(cv2.CAP_PROP_BUFFERSIZE, 1)
        ok, frame = capture.read()
        if ok and frame is not None and frame.shape[1] >= 1600:
            return capture
        capture.set(cv2.CAP_PROP_FRAME_WIDTH, 1920)
        capture.set(cv2.CAP_PROP_FRAME_HEIGHT, 1080)
        capture.set(cv2.CAP_PROP_BUFFERSIZE, 1)
        return capture
    except Exception:  # noqa: BLE001 - 某些后端不支持设置，用默认分辨率也能跑
        return capture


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


def probe_cameras(limit: int = MAX_PROBE, force: bool = False) -> list[CameraInfo]:
    """探测可用摄像头。

    结果按进程缓存：扫码页每次进来都重新探测会反复占用设备、也拖慢首帧；
    只有用户点「重新检测」时才 ``force=True``。
    """
    global _CACHE
    if not force and _CACHE is not None:
        return list(_CACHE)
    names = _system_names()
    cameras: list[CameraInfo] = []
    for index in range(limit):
        capture = open_capture(index)
        if capture is None:
            continue
        capture.release()
        label = names[index] if index < len(names) and names[index] else f"摄像头 {index + 1}"
        cameras.append(CameraInfo(index, label))
    _CACHE = cameras
    return list(cameras)


def clear_cache() -> None:
    global _CACHE
    _CACHE = None
