from __future__ import annotations

import argparse
import os
import sys
import threading
from pathlib import Path

# 摄像头探测失败时 OpenCV 会往 stderr 刷后端警告，必须在 import cv2 之前压掉
os.environ.setdefault("OPENCV_LOG_LEVEL", "SILENT")


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="作业统计 轻量版 扫码收缴客户端")
    parser.add_argument("--data-dir", default=None, help="数据目录，默认在 LOCALAPPDATA/WenShuLite")
    parser.add_argument("--windowed", action="store_true", help="窗口模式启动（调试用，不全屏）")
    parser.add_argument("--width", type=int, default=None, help="窗口模式下的宽度")
    parser.add_argument("--height", type=int, default=None, help="窗口模式下的高度")
    parser.add_argument("--camera", type=int, default=None, help="用指定下标（0 起）的摄像头启动")
    parser.add_argument("--capture-height", type=int, default=1080,
                        choices=(720, 1080, 1440),
                        help="采集高度：1080（默认）够用且省 CPU，1440 更能认远处的码")
    parser.add_argument("--self-test", action="store_true", help="无界面自检（打包验证用）")
    parser.add_argument("--report", default=None, help="自检报告输出路径")
    return parser.parse_args(argv)


def _settings_path(data_dir: str | None) -> Path:
    from app.config import default_data_dir

    if data_dir:
        return Path(data_dir) / "settings.json"
    return default_data_dir() / "settings.json"


def _load_camera_hints(settings) -> None:
    from app.core.camera import set_backend_hint

    hints = settings.get("camera_backends") or {}
    if not isinstance(hints, dict):
        return
    for index, backend in hints.items():
        try:
            set_backend_hint(int(index), int(backend))
        except (TypeError, ValueError):
            continue


def _early_camera_preopen(args: argparse.Namespace) -> None:
    """在导入 Qt 之前就把摄像头打开：设备启动 ~0.4 秒，正好被 Qt 与界面构建盖住。

    这里只读 settings.json 拿到下标，完整设置仍由 AppContext 加载。
    """
    try:
        from app.config import Settings
        from app.core.camera import preload_opencv, preopen_camera, set_capture_height

        set_capture_height(args.capture_height)
        preload_opencv()
        path = _settings_path(args.data_dir)
        settings = Settings(path) if path.is_file() else None
        if settings is not None:
            _load_camera_hints(settings)
        index = args.camera if args.camera is not None else (
            settings.scan_camera_index if settings is not None else 1)
        preopen_camera(int(index))
    except Exception:  # noqa: BLE001 - 预打开失败不影响正常启动
        pass


def _warm_network() -> None:
    """requests 首次导入要 800ms 以上，放到后台预热，登录/同步就不用等。"""
    try:
        from app.core.api import preload_http

        preload_http()
    except Exception:  # noqa: BLE001 - 预热失败不影响功能
        pass


def main(argv: list[str] | None = None) -> int:
    argv = list(argv or sys.argv)
    args = parse_args(argv[1:])
    if args.self_test:
        from app import stage_log
        from app.core.selftest import run_self_test

        stage_log("自检开始")
        return run_self_test(Path(args.report) if args.report else None)

    from app import APP_EDITION, APP_NAME, stage_log

    _early_camera_preopen(args)
    stage_log("相机预打开已启动")

    from PyQt5.QtCore import Qt
    from PyQt5.QtGui import QFont
    from PyQt5.QtWidgets import QApplication

    from app.config import AppContext
    from app.ui.icon import app_icon
    from app.ui.style import apply_app_style
    from app.ui.theme import FONT_FAMILY

    QApplication.setAttribute(Qt.AA_EnableHighDpiScaling, True)
    QApplication.setAttribute(Qt.AA_UseHighDpiPixmaps, True)
    app = QApplication(argv)
    app.setApplicationName(f"{APP_NAME} {APP_EDITION}")
    app.setApplicationDisplayName(f"{APP_NAME} {APP_EDITION}")
    app.setOrganizationName("CQJSZX")
    app.setWindowIcon(app_icon())
    app.setFont(QFont(FONT_FAMILY, 10))
    apply_app_style(app)
    stage_log("Qt 与全局样式就绪")

    ctx = AppContext(Path(args.data_dir) if args.data_dir else None)
    if args.camera is not None:
        ctx.settings.scan_camera_index = args.camera
    stage_log("数据与配置就绪")

    # 正常情况下上面已经预打开过；这里补一次，覆盖 settings 里的真实下标
    from app.core.camera import preopen_camera

    _load_camera_hints(ctx.settings)
    preopen_camera(int(ctx.settings.scan_camera_index))
    threading.Thread(target=_warm_network, name="warm-network", daemon=True).start()

    from app.ui.main_window import MainWindow

    window = MainWindow(ctx)
    stage_log("主窗口构建完成")
    if args.windowed:
        window.resize(args.width or 1440, args.height or 900)
        window.show()
    else:
        window.showFullScreen()
    stage_log("窗口已显示")
    try:
        return app.exec_()
    finally:
        ctx.close()


if __name__ == "__main__":
    raise SystemExit(main())
