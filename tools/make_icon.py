from __future__ import annotations

import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]

SIZE = 1024
BASE = "#1F6FEB"
BAND = "#2A7BFF"
INK = "#FFFFFF"
ACCENT = "#9EF0D8"


def draw_background(painter, size: int) -> None:
    from PyQt5.QtCore import QRectF
    from PyQt5.QtGui import QColor, QPainterPath

    clip = QPainterPath()
    clip.addRoundedRect(QRectF(0, 0, size, size), size * 0.22, size * 0.22)
    painter.setClipPath(clip)
    painter.fillPath(clip, QColor(BASE))
    scale = size / 108.0
    band = QPainterPath()
    band.moveTo(0, 64 * scale)
    band.lineTo(108 * scale, 20 * scale)
    band.lineTo(108 * scale, 108 * scale)
    band.lineTo(0, 108 * scale)
    band.closeSubpath()
    painter.fillPath(band, QColor(BAND))


def draw_full(painter, size: int) -> None:
    """标准版：与 Android 自适应图标一致的三个定位框 + 三个方块 + 对勾。"""
    from PyQt5.QtCore import QRectF, Qt
    from PyQt5.QtGui import QColor, QPainterPath, QPen

    scale = size / 108.0
    draw_background(painter, size)

    outline = QPen(QColor(INK), 4 * scale)
    outline.setJoinStyle(Qt.RoundJoin)
    outline.setCapStyle(Qt.RoundCap)
    painter.setPen(outline)
    painter.setBrush(Qt.NoBrush)
    for x, y in ((33, 33), (61, 33), (33, 61)):
        painter.drawRect(QRectF(x * scale, y * scale, 14 * scale, 14 * scale))

    painter.setPen(Qt.NoPen)
    painter.setBrush(QColor(INK))
    for x, y in ((37.5, 37.5), (65.5, 37.5), (37.5, 65.5)):
        painter.drawRect(QRectF(x * scale, y * scale, 5 * scale, 5 * scale))

    check = QPen(QColor(ACCENT), 4.4 * scale)
    check.setCapStyle(Qt.RoundCap)
    check.setJoinStyle(Qt.RoundJoin)
    painter.setPen(check)
    path = QPainterPath()
    path.moveTo(56 * scale, 64 * scale)
    path.lineTo(62 * scale, 70 * scale)
    path.lineTo(73 * scale, 57 * scale)
    painter.drawPath(path)


def draw_compact(painter, size: int, show_box: bool = True) -> None:
    """小尺寸版：24–32px 保留一个定位框 + 对勾，16px 只留对勾，避免缩成一团糊。"""
    from PyQt5.QtCore import QRectF, Qt
    from PyQt5.QtGui import QColor, QPainterPath, QPen

    scale = size / 108.0
    draw_background(painter, size)

    if show_box:
        outline = QPen(QColor(INK), 9 * scale)
        outline.setJoinStyle(Qt.RoundJoin)
        painter.setPen(outline)
        painter.setBrush(Qt.NoBrush)
        painter.drawRect(QRectF(26 * scale, 26 * scale, 30 * scale, 30 * scale))

    check = QPen(QColor(ACCENT), (10 if show_box else 15) * scale)
    check.setCapStyle(Qt.RoundCap)
    check.setJoinStyle(Qt.RoundJoin)
    painter.setPen(check)
    path = QPainterPath()
    if show_box:
        path.moveTo(28 * scale, 66 * scale)
        path.lineTo(54 * scale, 88 * scale)
        path.lineTo(86 * scale, 40 * scale)
    else:
        path.moveTo(20 * scale, 58 * scale)
        path.lineTo(46 * scale, 84 * scale)
        path.lineTo(90 * scale, 28 * scale)
    painter.drawPath(path)


def render(size: int, compact: bool, show_box: bool = True):
    from PyQt5.QtCore import Qt
    from PyQt5.QtGui import QImage, QPainter

    image = QImage(size, size, QImage.Format_ARGB32)
    image.fill(Qt.transparent)
    painter = QPainter(image)
    painter.setRenderHint(QPainter.Antialiasing, True)
    if compact:
        draw_compact(painter, size, show_box)
    else:
        draw_full(painter, size)
    painter.end()
    return image


def main() -> int:
    from PyQt5.QtWidgets import QApplication

    app = QApplication.instance() or QApplication(sys.argv[:1])
    del app

    assets = ROOT / "assets"
    assets.mkdir(parents=True, exist_ok=True)
    png = assets / "wenshu.png"
    if not render(SIZE, False).save(str(png), "PNG"):
        raise SystemExit("PNG 写入失败")

    from PIL import Image

    frames = []
    for size in (16, 24, 32):
        temp = assets / f".frame-{size}.png"
        render(size * 4, True, show_box=size > 16).save(str(temp), "PNG")
        frames.append(Image.open(temp).convert("RGBA").resize((size, size), Image.LANCZOS))
        temp.unlink()
    for size in (48, 64, 128, 256):
        temp = assets / f".frame-{size}.png"
        render(size, False).save(str(temp), "PNG")
        frames.append(Image.open(temp).convert("RGBA"))
        temp.unlink()

    ico = assets / "wenshu.ico"
    # Pillow 的 sizes 只做等比缩放，小尺寸要靠 append_images 提供单独绘制的帧
    frames[-1].save(ico, format="ICO", sizes=[frame.size for frame in frames],
                    append_images=frames[:-1])
    print(f"written {png} and {ico}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
