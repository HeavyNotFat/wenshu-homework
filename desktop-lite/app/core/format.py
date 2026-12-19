from __future__ import annotations

from datetime import datetime


def format_time(epoch_ms: int) -> str:
    if not epoch_ms:
        return ""
    return datetime.fromtimestamp(epoch_ms / 1000).strftime("%m-%d %H:%M")


def format_datetime(epoch_ms: int) -> str:
    if not epoch_ms:
        return ""
    return datetime.fromtimestamp(epoch_ms / 1000).strftime("%Y-%m-%d %H:%M")


def format_clock(epoch_ms: int) -> str:
    """只保留时刻，供扫码记录这类窄栏位使用。"""
    if not epoch_ms:
        return ""
    return datetime.fromtimestamp(epoch_ms / 1000).strftime("%H:%M")


def mask_phone(phone: str) -> str:
    value = (phone or "").strip()
    if len(value) == 11:
        return f"{value[:3]}****{value[-4:]}"
    return value


def short_device(name: str) -> str:
    """设备名在表格里要留白，过长就截断，空值给个可读的占位。"""
    name = (name or "").strip()
    if not name:
        return "未知设备"
    return name if len(name) <= 10 else name[:9] + "…"
