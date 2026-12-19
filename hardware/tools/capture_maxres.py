import argparse
import re
import struct
import sys
import time
from io import BytesIO
from pathlib import Path

import serial

DEFAULT_OUTPUT = Path(__file__).resolve().parents[1] / "diagnostics" / "max_resolution.jpg"


def read_exact(port: serial.Serial, size: int, timeout: float) -> bytes:
    """读取固定长度的串口数据。

    :param port: 已打开的串口。
    :param size: 需要读取的字节数。
    :param timeout: 等待超时秒数。
    :returns: 读取到的字节。
    :raises TimeoutError: 超时仍未读满。
    """
    data = bytearray()
    deadline = time.time() + timeout
    while len(data) < size:
        if time.time() > deadline:
            raise TimeoutError(f"串口读取超时，已收到 {len(data)}/{size} 字节")
        chunk = port.read(size - len(data))
        if chunk:
            data.extend(chunk)
    return bytes(data)


def wait_for_line(
    port: serial.Serial,
    markers: tuple[bytes, ...],
    timeout: float,
    echo: bool = True,
) -> bytes:
    """等待串口输出包含任一标记的行。

    :param port: 已打开的串口。
    :param markers: 任一标记出现即返回。
    :param timeout: 等待超时秒数。
    :param echo: 是否把等待期间的输出打印到终端。
    :returns: 命中标记的那一行。
    :raises TimeoutError: 超时没有命中。
    """
    deadline = time.time() + timeout
    while time.time() < deadline:
        line = port.readline()
        if not line:
            continue
        if echo:
            sys.stdout.write(line.decode("utf-8", errors="replace"))
            sys.stdout.flush()
        if any(marker in line for marker in markers):
            return line
    raise TimeoutError(f"等待超时：{b', '.join(markers)!r}")


def reset_board(port: serial.Serial) -> None:
    """通过 RTS 复位 ESP32。

    :param port: 已打开的串口。
    """
    port.setDTR(False)
    port.setRTS(True)
    time.sleep(0.15)
    port.setRTS(False)
    time.sleep(0.05)


def capture_frame(port: serial.Serial, ready_timeout: float) -> tuple[bytes, str]:
    """等待抓拍固件就绪并取回一帧 JPEG。

    :param port: 已打开的串口。
    :param ready_timeout: 等待固件探测分辨率的超时秒数。
    :returns: JPEG 字节和选中的分辨率描述。
    :raises RuntimeError: 固件状态或抓拍结果不符合预期。
    """
    reset_board(port)
    ready_line = wait_for_line(
        port,
        (b"MAX_CAPTURE_READY", b"MAX_CAPTURE_INIT_FAILED", b"Camera web UI:"),
        ready_timeout,
    )
    if b"MAX_CAPTURE_READY" not in ready_line:
        raise RuntimeError("抓拍固件未就绪，请先运行 flash.cmd esp32cam_max")

    match = re.search(rb"resolution=(\d+)x(\d+)", ready_line)
    resolution = f"{match.group(1).decode()}x{match.group(2).decode()}" if match else "未知"

    time.sleep(0.2)
    port.reset_input_buffer()
    port.write(b"c")

    start_line = wait_for_line(port, (b"JPEG_BEGIN", b"CAPTURE_FAILED"), 120.0)
    if b"JPEG_BEGIN" not in start_line:
        raise RuntimeError("摄像头没有完成抓拍")

    jpeg = bytearray()
    while True:
        header = read_exact(port, 4, 120.0)
        length = struct.unpack("<I", header)[0]
        if length == 0:
            break
        jpeg.extend(read_exact(port, length, 60.0))

    result_line = wait_for_line(port, (b"JPEG_RESULT",), 10.0)
    if b"failed" in result_line:
        raise RuntimeError("JPEG 编码失败")
    finish_line = wait_for_line(port, (b"CAPTURE_DONE",), 10.0)
    if b"CAPTURE_DONE" not in finish_line:
        raise RuntimeError("抓拍流程未正常结束")
    return bytes(jpeg), resolution


def save_jpeg(data: bytes, output: Path) -> tuple[int, int]:
    """校验 JPEG 并写入文件。

    :param data: JPEG 字节。
    :param output: 输出文件路径。
    :returns: 图片宽度和高度。
    :raises RuntimeError: 数据不是完整 JPEG 或无法解码。
    """
    if not data.startswith(b"\xff\xd8") or not data.endswith(b"\xff\xd9"):
        raise RuntimeError("串口回传的数据不是完整 JPEG")

    dimensions = None
    try:
        from PIL import Image
    except ImportError:
        Image = None
    if Image is not None:
        with Image.open(BytesIO(data)) as image:
            image.load()
            dimensions = image.size

    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_bytes(data)
    if dimensions is None:
        raise RuntimeError("已保存文件，但缺少 Pillow，无法验证图片可解码")
    return dimensions


def main() -> int:
    """解析参数、抓拍图片并保存。"""
    parser = argparse.ArgumentParser(description="接收 ESP32-CAM 最大分辨率抓拍固件输出的一帧 JPEG")
    parser.add_argument("--port", default="COM3", help="串口号，默认 COM3")
    parser.add_argument("--baud", type=int, default=115200, help="串口波特率，默认 115200")
    parser.add_argument("--output", type=Path, default=DEFAULT_OUTPUT, help="JPEG 输出路径")
    parser.add_argument("--ready-timeout", type=float, default=180.0, help="等待抓拍固件就绪的秒数")
    args = parser.parse_args()

    with serial.Serial(args.port, args.baud, timeout=1) as port:
        data, resolution = capture_frame(port, args.ready_timeout)

    width, height = save_jpeg(data, args.output)
    print(f"抓拍完成：{resolution}，JPEG {width}x{height}，{len(data)} 字节")
    print(f"已保存：{args.output}")
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (serial.SerialException, TimeoutError, RuntimeError) as exc:
        print(f"失败：{exc}", file=sys.stderr)
        sys.exit(1)
