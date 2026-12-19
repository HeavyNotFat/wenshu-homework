from __future__ import annotations

import struct
from pathlib import Path

from PyQt5.QtCore import QBuffer, QIODevice, QRectF, Qt
from PyQt5.QtGui import QColor, QFont, QImage, QLinearGradient, QPainter, QPainterPath, QPen
from PyQt5.QtWidgets import QApplication

ROOT = Path(__file__).resolve().parents[1]
ASSETS = ROOT / "assets"
GLYPH_FONT = "Segoe MDL2 Assets"
CAMERA_GLYPH = 0xE722
SIZES = (16, 24, 32, 48, 64, 128, 256)


def render(size: int) -> QImage:
    image = QImage(size, size, QImage.Format_ARGB32)
    image.fill(Qt.transparent)
    painter = QPainter(image)
    painter.setRenderHint(QPainter.Antialiasing, True)
    rect = QRectF(0, 0, size, size)
    path = QPainterPath()
    path.addRoundedRect(rect, size * 0.28, size * 0.28)
    gradient = QLinearGradient(rect.topLeft(), rect.bottomRight())
    gradient.setColorAt(0.0, QColor("#6AA5FF"))
    gradient.setColorAt(1.0, QColor("#2F6BFF"))
    painter.fillPath(path, gradient)
    painter.setPen(QPen(QColor(255, 255, 255, 52), max(1.0, size / 96.0)))
    painter.drawPath(path)
    font = QFont(GLYPH_FONT)
    font.setPixelSize(round(size * 0.50))
    painter.setFont(font)
    painter.setPen(QColor("#FFFFFF"))
    painter.drawText(image.rect(), Qt.AlignCenter, chr(CAMERA_GLYPH))
    painter.end()
    return image


def png_bytes(image: QImage) -> bytes:
    buffer = QBuffer()
    buffer.open(QIODevice.WriteOnly)
    image.save(buffer, "PNG")
    return bytes(buffer.data())


def write_ico(target: Path, images: list[QImage]) -> None:
    """手写 ICO 容器：Windows Vista 之后可以直接把 PNG 塞进 ICO。"""
    encoded = [png_bytes(image) for image in images]
    header = struct.pack("<HHH", 0, 1, len(encoded))
    entries = b""
    offset = 6 + 16 * len(encoded)
    for image, data in zip(images, encoded):
        side = 0 if image.width() >= 256 else image.width()
        entries += struct.pack("<BBBBHHII", side, side, 0, 0, 1, 32,
                               len(data), offset)
        offset += len(data)
    target.write_bytes(header + entries + b"".join(encoded))


def main() -> int:
    app = QApplication([])
    ASSETS.mkdir(parents=True, exist_ok=True)
    images = [render(size) for size in SIZES]
    write_ico(ASSETS / "wenshu-lite.ico", images)
    images[-1].save(str(ASSETS / "wenshu-lite.png"), "PNG")
    print("wrote", ASSETS / "wenshu-lite.ico", "and", ASSETS / "wenshu-lite.png")
    del app
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
