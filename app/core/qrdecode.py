from __future__ import annotations

from dataclasses import dataclass
from pathlib import Path
from typing import Iterable

import numpy as np

MAX_DECODE_SIDE = 1920
UPSCALE_FACTOR = 2.0
TILE_GRID = 2
TILE_OVERLAP = 0.18


@dataclass(frozen=True)
class QrHit:
    """一次识别结果。

    ``points`` 是二维码四角在原帧里的相对坐标（0~1）：界面按当前显示区域缩放，
    不关心摄像头输出的是 720p 还是 1440p。只有快速通道能给出坐标，增强/分块识别
    命中的码只带文本，界面上不画框。
    """

    text: str
    points: tuple[tuple[float, float], ...] = ()


def unique(items: Iterable[str]) -> list[str]:
    """去重并按首次出现顺序返回，空串直接丢掉。"""
    seen: set[str] = set()
    result: list[str] = []
    for item in items:
        if item and item not in seen:
            seen.add(item)
            result.append(item)
    return result


def _rect_points(rect) -> tuple[tuple[float, float], ...]:
    if rect is None:
        return ()
    left, top = float(rect.left), float(rect.top)
    return ((left, top), (left + rect.width, top),
            (left + rect.width, top + rect.height), (left, top + rect.height))


def _pyzbar_hits(image) -> list[QrHit]:
    try:
        from pyzbar.pyzbar import decode as zbar_decode
    except Exception:  # noqa: BLE001 - 缺少 zbar 时只用 OpenCV
        return []
    try:
        results = zbar_decode(image)
    except Exception:  # noqa: BLE001
        return []
    hits = []
    for item in results:
        try:
            text = item.data.decode("utf-8")
        except UnicodeDecodeError:
            continue
        points = tuple((float(point.x), float(point.y)) for point in (item.polygon or ()))
        hits.append(QrHit(text, points or _rect_points(item.rect)))
    return hits


def _opencv_hits(image) -> list[QrHit]:
    try:
        import cv2
    except ImportError:
        return []
    detector = cv2.QRCodeDetector()
    array = image if isinstance(image, np.ndarray) else np.array(image)
    if array.ndim == 3 and array.shape[2] == 4:
        array = cv2.cvtColor(array, cv2.COLOR_BGRA2BGR)
    try:
        found, decoded, points, _ = detector.detectAndDecodeMulti(array)
    except Exception:  # noqa: BLE001 - 某些帧会让解码器抛错
        return []
    if not found or points is None:
        return []
    hits = []
    for text, quad in zip(decoded, points):
        if not text:
            continue
        hits.append(QrHit(text, tuple((float(x), float(y)) for x, y in quad)))
    return hits


def _decode_pass(image) -> list[str]:
    """同一张图上跑两个解码器取并集：单靠一个很容易只认出最清楚的那张。"""
    return unique(hit.text for hit in _pyzbar_hits(image) + _opencv_hits(image))


def _limit_side(array: np.ndarray) -> np.ndarray:
    """过大的取景帧先等比缩到 1920 以内；小图不放大，交给后面的增强步骤。"""
    height, width = array.shape[:2]
    longest = max(height, width)
    if longest <= MAX_DECODE_SIDE:
        return array
    try:
        import cv2
    except ImportError:
        return array
    scale = MAX_DECODE_SIDE / float(longest)
    return cv2.resize(array, (int(width * scale), int(height * scale)),
                      interpolation=cv2.INTER_AREA)


def _prepare_gray(array: np.ndarray) -> np.ndarray:
    """转灰度并做一次自适应对比度增强，投影/反光的二维码也能二值化出来。"""
    try:
        import cv2
    except ImportError:
        return array
    if array.ndim == 3:
        gray = cv2.cvtColor(array, cv2.COLOR_BGR2GRAY)
    else:
        gray = array
    try:
        clahe = cv2.createCLAHE(clipLimit=2.0, tileGridSize=(8, 8))
        return clahe.apply(gray)
    except Exception:  # noqa: BLE001
        return gray


def _scale(array: np.ndarray, factor: float) -> np.ndarray:
    try:
        import cv2
    except ImportError:
        return array
    return cv2.resize(array, None, fx=factor, fy=factor, interpolation=cv2.INTER_CUBIC)


def _tiles(array: np.ndarray, grid: int = TILE_GRID,
           overlap: float = TILE_OVERLAP) -> list[np.ndarray]:
    """把远景画面切成互相重叠的小块，之后逐块放大解码，专门救「码太小」的情况。"""
    height, width = array.shape[:2]
    tile_h, tile_w = height // grid, width // grid
    margin_y, margin_x = int(tile_h * overlap), int(tile_w * overlap)
    tiles = []
    for row in range(grid):
        for column in range(grid):
            y0 = max(0, row * tile_h - margin_y)
            y1 = min(height, (row + 1) * tile_h + margin_y)
            x0 = max(0, column * tile_w - margin_x)
            x1 = min(width, (column + 1) * tile_w + margin_x)
            tiles.append(array[y0:y1, x0:x1])
    return tiles


def _thorough_hits(native: np.ndarray) -> list[QrHit]:
    """快速通道没结果时的补救：灰度增强放大 2 倍，再按原生分辨率分块。

    整帧放大 2 倍后的坐标除以放大后的尺寸就是相对坐标，还能画框；
    分块识别的坐标要回算偏移与缩放，容易错位，只回文本。
    """
    upscaled = _scale(_prepare_gray(native), UPSCALE_FACTOR)
    found = _dedupe(_pyzbar_hits(upscaled) + _opencv_hits(upscaled))
    hits = _normalized(found, upscaled.shape[1], upscaled.shape[0])
    texts = {hit.text for hit in hits}
    if not hits or (len(hits) == 1 and native.shape[1] >= 1280):
        for tile in _tiles(native):
            for text in _decode_pass(_scale(_prepare_gray(tile), UPSCALE_FACTOR)):
                if text not in texts:
                    texts.add(text)
                    hits.append(QrHit(text))
    return hits


def _dedupe(hits: Iterable[QrHit]) -> list[QrHit]:
    seen: set[str] = set()
    result: list[QrHit] = []
    for hit in hits:
        if not hit.text or hit.text in seen:
            continue
        seen.add(hit.text)
        result.append(hit)
    return result


def _normalized(hits: Iterable[QrHit], width: int, height: int) -> list[QrHit]:
    if width <= 0 or height <= 0:
        return [QrHit(hit.text) for hit in hits]
    return [QrHit(hit.text, tuple((x / width, y / height) for x, y in hit.points))
            if hit.points else QrHit(hit.text) for hit in hits]


def decode_hits(array: np.ndarray, thorough: bool = True) -> list[QrHit]:
    """识别一帧里的所有二维码，同时给出位置。

    二维码在画面里至少要占到约 100~120 像素（每模块 3 像素）才解得开，
    所以能力范围内尽量放大可用像素，必要时按原生分辨率分块。整帧放大后命中的码
    坐标可以按同一比例换算回来；分块识别的坐标要回算偏移与缩放、容易错位，只回文本。

    :param array: BGR 取景帧。
    :param thorough: 是否允许做较慢的增强与分块补救。
    :returns: 去重后的识别结果，快速通道与整帧增强命中带四角相对坐标。
    """
    height, width = array.shape[:2]
    native = _limit_side(array)
    found = _dedupe(_pyzbar_hits(native) + _opencv_hits(native))
    hits = _normalized(found, native.shape[1], native.shape[0])
    texts = {hit.text for hit in hits}

    if max(width, height) > MAX_DECODE_SIDE:
        if thorough:
            grid = 3 if max(width, height) >= 2500 else 2
            for tile in _tiles(array, grid):
                for text in _decode_pass(tile):
                    if text not in texts:
                        texts.add(text)
                        hits.append(QrHit(text))
        return hits

    if not thorough:
        return hits
    if not hits or (len(hits) == 1 and width >= 1280):
        for hit in _thorough_hits(native):
            if hit.text not in texts:
                texts.add(hit.text)
                hits.append(hit)
    return hits


def decode_array(array: np.ndarray, thorough: bool = True) -> list[str]:
    """只要文本的便捷入口。"""
    return [hit.text for hit in decode_hits(array, thorough=thorough)]


def decode_file(path: Path) -> list[str]:
    """图片文件同样分档识别，一张图里塞了多张码也能全部取到。"""
    try:
        import cv2
    except ImportError:
        return []
    array = cv2.imread(str(path))
    if array is None:
        return []
    return decode_array(array)
