from __future__ import annotations

from pathlib import Path
from typing import Iterable, Sequence

import numpy as np

MAX_DECODE_SIDE = 1920
UPSCALE_FACTOR = 2.0
TILE_GRID = 2
TILE_OVERLAP = 0.18


def _pyzbar_decode(image) -> list[str]:
    try:
        from pyzbar.pyzbar import decode as zbar_decode
    except Exception:  # noqa: BLE001 - 缺少 zbar 时只用 OpenCV
        return []
    try:
        results = zbar_decode(image)
    except Exception:  # noqa: BLE001
        return []
    texts = []
    for item in results:
        try:
            texts.append(item.data.decode("utf-8"))
        except UnicodeDecodeError:
            continue
    return texts


def _opencv_decode(image) -> list[str]:
    try:
        import cv2
    except ImportError:
        return []
    detector = cv2.QRCodeDetector()
    array = image if isinstance(image, np.ndarray) else np.array(image)
    if array.ndim == 3 and array.shape[2] == 4:
        array = cv2.cvtColor(array, cv2.COLOR_BGRA2BGR)
    try:
        found, decoded, _, _ = detector.detectAndDecodeMulti(array)
    except Exception:  # noqa: BLE001 - 某些帧会让解码器抛错
        return []
    if not found:
        return []
    return [text for text in decoded if text]


def _merge(groups: Iterable[Sequence[str]]) -> list[str]:
    seen: set[str] = set()
    merged: list[str] = []
    for group in groups:
        for text in group:
            if text and text not in seen:
                seen.add(text)
                merged.append(text)
    return merged


def _decode_pass(image) -> list[str]:
    """同一张图上跑两个解码器取并集：单靠一个很容易只认出最清楚的那张。"""
    return _merge([_pyzbar_decode(image), _opencv_decode(image)])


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


def decode_array(array: np.ndarray, thorough: bool = True) -> list[str]:
    """从一帧画面里识别所有二维码。

    二维码在画面里至少要占到约 100~120 像素（每模块 3 像素）才解得开，
    所以这里做两件事：能力范围内尽量放大可用像素，必要时分块按原生分辨率识别。

    - 帧本身不超过 1920：直接解，失败再灰度增强放大 2 倍，再失败切 2×2 重叠块；
    - 更大的帧（1440p/4K）：先在缩放图上快速找近处码，``thorough`` 时再按原生分辨率
      切块找远处的小码——缩小图会把小码糊掉。

    ``thorough=False`` 只做快速通道，供高帧率场景隔帧调用。
    """
    height, width = array.shape[:2]
    native = _limit_side(array)
    results = _decode_pass(native)

    if max(width, height) > MAX_DECODE_SIDE:
        if not thorough:
            return results
        grid = 3 if max(width, height) >= 2500 else 2
        for tile in _tiles(array, grid):
            results = _merge([results, _decode_pass(tile)])
        return results

    if not thorough:
        return results
    if not results:
        results = _decode_pass(_scale(_prepare_gray(native), UPSCALE_FACTOR))
    if not results or (len(results) == 1 and width >= 1280):
        for tile in _tiles(native):
            results = _merge([results, _decode_pass(
                _scale(_prepare_gray(tile), UPSCALE_FACTOR))])
    return results


def decode_file(path: Path) -> list[str]:
    """图片文件同样分档识别，一张图里塞了多张码也能全部取到。"""
    path = Path(path)
    results: list[str] = []
    try:
        from PIL import Image
    except ImportError:
        Image = None
    if Image is not None:
        try:
            with Image.open(path) as image:
                results = _pyzbar_decode(image.convert("L"))
        except Exception:  # noqa: BLE001 - 坏图交给 OpenCV
            results = []
    try:
        import cv2
    except ImportError:
        return results
    array = cv2.imread(str(path))
    if array is None:
        return results
    return _merge([results, decode_array(array)])
