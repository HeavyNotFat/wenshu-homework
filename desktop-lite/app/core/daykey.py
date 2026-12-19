from __future__ import annotations

from datetime import datetime

from app.core.models import now_ms as _now_ms


def _stamp(epoch_ms: int) -> int:
    try:
        return int(epoch_ms or 0)
    except (TypeError, ValueError):
        return 0


def day_key(epoch_ms: int) -> int:
    """把时间戳折成本地日键（yyyyMMdd），便于直接比大小。

    :param epoch_ms: 毫秒时间戳
    :returns: 本地日键；时间无效时为 0
    """
    stamp = _stamp(epoch_ms)
    if stamp <= 0:
        return 0
    moment = datetime.fromtimestamp(stamp / 1000)
    return moment.year * 10000 + moment.month * 100 + moment.day


def today() -> int:
    return day_key(_now_ms())


def label(epoch_ms: int) -> str:
    """列头用的短日期，如 ``26-12-13``。

    :param epoch_ms: 毫秒时间戳
    :returns: 无效时间给空串，界面据此跳过这一列
    """
    stamp = _stamp(epoch_ms)
    if stamp <= 0:
        return ""
    return datetime.fromtimestamp(stamp / 1000).strftime("%y-%m-%d")


def is_late(day_ms: int, now_ms: int = 0) -> bool:
    """录入日比布置日晚，就算补交。

    布置时间缺失时一律按按时交处理：宁可漏标一条补交，也不要凭空把当天记录标成迟交。

    :param day_ms: 布置日时间戳
    :param now_ms: 录入时间戳，0 表示当前时间
    :returns: True 表示补交
    """
    day = day_key(day_ms)
    current = day_key(now_ms or _now_ms())
    return day > 0 and current > day
