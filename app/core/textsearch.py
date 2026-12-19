from __future__ import annotations

import re
import unicodedata
from functools import lru_cache

try:
    from pypinyin import Style, lazy_pinyin
except ImportError:
    # 没装 pypinyin 时仍能按原文、学号命中，只是少了全拼/首字母这一层
    lazy_pinyin = None
    Style = None


def _normalize(text: str) -> str:
    decomposed = unicodedata.normalize("NFD", text or "")
    stripped = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    return re.sub(r"[^a-z0-9]", "", stripped.lower())


@lru_cache(maxsize=2048)
def full_pinyin(name: str) -> str:
    """整名全拼，如「张三」→ ``zhangsan``；生僻字失败时退回空串。"""
    if lazy_pinyin is None or not name:
        return ""
    try:
        return _normalize("".join(lazy_pinyin(name)))
    except Exception:  # noqa: BLE001 - 拼音表对个别字符可能抛错，不能因此进不了搜索
        return ""


@lru_cache(maxsize=2048)
def initials(name: str) -> str:
    """姓名首字母，如「张三」→ ``zs``。"""
    if lazy_pinyin is None or not name:
        return ""
    try:
        return _normalize("".join(lazy_pinyin(name, style=Style.FIRST_LETTER)))
    except Exception:  # noqa: BLE001 - 与 full_pinyin 同样的容错
        return ""


def rank(name: str, student_no: str, query: str) -> int:
    """匹配强度，0 表示不匹配，数值越大越靠前。

    分数档位与 Android ``PinyinUtils.rank`` 完全一致：三端同一个老师输入同一个词，
    候选顺序不能因为平台不同而变。

    :param name: 学生姓名
    :param student_no: 学号
    :param query: 关键词，可以是中文、全拼、首字母或学号片段
    :returns: 0 ~ 100 的分数
    """
    raw = (query or "").strip()
    if not raw:
        return 1
    keyword = _normalize(raw)
    display = (name or "").strip()
    number = (student_no or "").strip()
    lower_raw = raw.lower()
    lower_name = display.lower()
    lower_no = number.lower()

    if number:
        if number == raw:
            return 100
        if lower_no == lower_raw:
            return 98
    if display and display == raw:
        return 96
    if number and lower_no.startswith(lower_raw):
        return 84
    if lower_name and lower_name.startswith(lower_raw):
        return 82
    # 原文包含必须排在拼音判定之前：单个汉字归一化后是空串，先做拼音就把「三」这类查询判死了
    if lower_name and lower_raw in lower_name:
        return 60
    if lower_no and lower_raw in lower_no:
        return 56
    if not keyword:
        return 0

    full = full_pinyin(display)
    head = initials(display)
    if full and full == keyword:
        return 78
    if head and head == keyword:
        return 76
    if full and full.startswith(keyword):
        return 68
    if head and head.startswith(keyword):
        return 66
    if full and keyword in full:
        return 48
    if head and keyword in head:
        return 40
    return 0


def matches(name: str, student_no: str, query: str) -> bool:
    return rank(name, student_no, query) > 0
