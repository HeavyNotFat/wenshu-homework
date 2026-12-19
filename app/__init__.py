import os
import time

APP_NAME = "作业统计"
APP_EDITION = "轻量版"
APP_VERSION = "1.9.0"
# 供启动耗时日志使用：从进程导入 app 包的那一刻开始算
STARTED_AT = time.perf_counter()


def stage_log(label: str) -> None:
    """WENSHU_LITE_DEBUG=1 时打印启动各阶段耗时，定位慢在哪。"""
    if os.environ.get("WENSHU_LITE_DEBUG"):
        elapsed = (time.perf_counter() - STARTED_AT) * 1000
        print(f"[startup] {label}: {elapsed:.0f} ms", flush=True)
