from __future__ import annotations

import argparse
import os
import sys
from pathlib import Path

# 摄像头探测失败时 OpenCV 会往 stderr 刷后端警告，必须在 import cv2 之前压掉
os.environ.setdefault("OPENCV_LOG_LEVEL", "SILENT")

from PyQt5.QtCore import Qt
from PyQt5.QtGui import QFont
from PyQt5.QtWidgets import QApplication

from app import APP_NAME
from app.config import AppContext
from app.ui.icon import app_icon
from app.ui.theme import FONT_FAMILY


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=f"{APP_NAME} Windows 客户端")
    parser.add_argument("--data-dir", default=None, help="数据目录，默认在 LOCALAPPDATA/WenShu")
    parser.add_argument("--theme", default=None, help="极光主题：aurora/mint/sunset/slate")
    parser.add_argument("--width", type=int, default=None, help="启动窗口宽度")
    parser.add_argument("--height", type=int, default=None, help="启动窗口高度")
    return parser.parse_args(argv)


def create_app(argv: list[str]) -> tuple[QApplication, AppContext, object]:
    args = parse_args(argv[1:])
    QApplication.setAttribute(Qt.AA_EnableHighDpiScaling, True)
    QApplication.setAttribute(Qt.AA_UseHighDpiPixmaps, True)
    app = QApplication(argv)
    app.setApplicationName(APP_NAME)
    app.setApplicationDisplayName(APP_NAME)
    app.setOrganizationName("CQJSZX")
    app.setWindowIcon(app_icon())
    app.setFont(QFont(FONT_FAMILY, 10))
    from app.ui.style import apply_app_style

    apply_app_style(app)

    ctx = AppContext(Path(args.data_dir) if args.data_dir else None)
    if args.theme:
        ctx.settings.theme = args.theme

    from app.ui.main_window import MainWindow

    window = MainWindow(ctx)
    if args.width or args.height:
        window.resize(args.width or 1380, args.height or 880)
    return app, ctx, window


def main(argv: list[str] | None = None) -> int:
    argv = list(argv or sys.argv)
    app, ctx, window = create_app(argv)
    window.show()
    try:
        return app.exec_()
    finally:
        ctx.close()


if __name__ == "__main__":
    raise SystemExit(main())
