from __future__ import annotations

from datetime import datetime

from app.core.models import now_ms as epoch_now


def day_key(epoch_ms: int) -> int:
    """把时间戳折算成本地日键，便于直接比大小。

    :param epoch_ms: 毫秒时间戳
    :returns: ``yyyyMMdd`` 形式的整数；时间无效时返回 0
    """
    if not epoch_ms or epoch_ms <= 0:
        return 0
    stamp = datetime.fromtimestamp(epoch_ms / 1000)
    return stamp.year * 10000 + stamp.month * 100 + stamp.day


def today() -> int:
    """当前本地日键。"""
    return day_key(epoch_now())


def label(epoch_ms: int) -> str:
    """列头日期，如 ``26-12-13``。

    :param epoch_ms: 该列的布置时间
    :returns: 空串表示时间无效
    """
    if not epoch_ms or epoch_ms <= 0:
        return ""
    return datetime.fromtimestamp(epoch_ms / 1000).strftime("%y-%m-%d")


def is_late(day_ms: int, now_ms: int = 0) -> bool:
    """判断这次记录是否算补交：录入日晚于布置日即为补交。

    :param day_ms: 布置日时间戳
    :param now_ms: 本次录入时间，0 表示取当前时间
    :returns: True 表示补交
    """
    day = day_key(day_ms)
    current = day_key(now_ms) if now_ms > 0 else today()
    return day > 0 and current > day
