from __future__ import annotations

import os
import tempfile
from pathlib import Path
from typing import Optional


def _line(ok: bool, name: str, detail: str = "") -> str:
    suffix = f"（{detail}）" if detail else ""
    return f"[{'PASS' if ok else 'FAIL'}] {name}{suffix}"


def run_self_test(report_path: Optional[Path] = None) -> int:
    """无界面自检：验证打包后依赖完整、二维码解码与数据库可用。

    打包过的 exe 没有控制台，结果同时写到报告文件，返回值 0/1 便于脚本判断。
    :param report_path: 报告输出路径；默认写到 %TEMP%\\wenshu-lite-selftest.txt。
    :returns: 0 表示全部通过，1 表示有失败项。
    """
    lines: list[str] = []
    failures = 0

    def check(ok: bool, name: str, detail: str = "") -> None:
        nonlocal failures
        failures += 0 if ok else 1
        lines.append(_line(ok, name, detail))

    try:
        import cv2
        import numpy as np

        from app.core.qrdecode import decode_hits

        check(True, "numpy / OpenCV / 解码模块导入",
              f"OpenCV {cv2.__version__}, numpy {np.__version__}")
    except Exception as error:  # noqa: BLE001
        check(False, "numpy / OpenCV / 解码模块导入", str(error))
        return _finish(lines, report_path, failures)

    try:
        blank = np.zeros((480, 640, 3), dtype=np.uint8)
        hits = decode_hits(blank, thorough=False)
        check(hits == [], "空白帧解码不报错")
    except Exception as error:  # noqa: BLE001
        check(False, "空白帧解码不报错", str(error))

    try:
        from pyzbar.pyzbar import decode as zbar_decode

        zbar_decode(np.zeros((32, 32), dtype=np.uint8))
        check(True, "zbar 运行库可加载")
    except Exception as error:  # noqa: BLE001
        check(False, "zbar 运行库可加载", str(error))

    try:
        import qrcode

        from app.const import DEFAULT_QR_SECRET
        from app.core.crypto import QrCrypto

        crypto = QrCrypto(DEFAULT_QR_SECRET, "Wenshu")
        payload = crypto.encrypt("20230001", 1765500000)
        parsed = crypto.decrypt(payload)
        check(parsed.student_no == "20230001", "二维码加解密往返")

        # 直接用模块矩阵拼一张二维码，不依赖 Pillow
        qr = qrcode.QRCode(border=4, box_size=8,
                           error_correction=qrcode.constants.ERROR_CORRECT_M)
        qr.add_data(payload)
        qr.make(fit=True)
        matrix = np.array(qr.get_matrix(), dtype=np.uint8)
        image = np.kron(1 - matrix, np.ones((8, 8), dtype=np.uint8)) * 255
        image = image.astype(np.uint8)
        frame = cv2.cvtColor(image, cv2.COLOR_GRAY2BGR)
        hits = decode_hits(frame, thorough=True)
        check(any(hit.text == payload for hit in hits), "真实二维码识别",
              f"{len(hits)} 个结果")
    except Exception as error:  # noqa: BLE001
        check(False, "二维码识别链路", str(error))

    temp_dir = Path(tempfile.mkdtemp(prefix="wenshu-selftest-"))
    try:
        from app.config import AppContext

        ctx = AppContext(temp_dir)
        try:
            klass = ctx.repo.create_class("自检班")
            student = ctx.repo.add_student(klass.id, "20230001", "自检学生")
            homework = ctx.repo.create_homework(klass.id, "自检作业", "数学")
            created = ctx.repo.mark_submitted(homework.id, student.id, "selftest")
            summary = ctx.repo.homework_summary(homework.id)
            check(created and summary is not None and summary.submitted_count == 1,
                  "数据库读写（建班/建作业/记录收缴）")
            check(ctx.repo.pending_count() >= 1, "离线发件箱入队")
        finally:
            ctx.close()
    except Exception as error:  # noqa: BLE001
        check(False, "数据库读写", str(error))

    try:
        from app.core.camera import open_capture

        capture = open_capture(1, verify=True)
        if capture is None:
            capture = open_capture(0, verify=True)
        available = capture is not None
        if capture is not None:
            capture.release()
        lines.append(_line(True, f"摄像头（{'可用' if available else '未连接，跳过'}）"))
    except Exception as error:  # noqa: BLE001
        lines.append(_line(True, "摄像头（异常，跳过）", str(error)))

    return _finish(lines, report_path, failures, temp_dir)


def _finish(lines: list[str], report_path: Optional[Path], failures: int,
            temp_dir: Optional[Path] = None) -> int:
    if temp_dir is not None:
        import shutil

        shutil.rmtree(temp_dir, ignore_errors=True)
    target = Path(report_path) if report_path else Path(os.environ.get("TEMP", ".")) / \
        "wenshu-lite-selftest.txt"
    summary = f"===== 作业统计 轻量版 自检：{'通过' if failures == 0 else f'{failures} 项失败'} ====="
    text = "\n".join([summary, *lines])
    try:
        target.write_text(text + "\n", encoding="utf-8")
    except OSError:
        pass
    print(text, flush=True)
    return 0 if failures == 0 else 1
