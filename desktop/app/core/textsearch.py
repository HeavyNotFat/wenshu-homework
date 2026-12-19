from __future__ import annotations

import re
import unicodedata

_RANGE = re.compile(r"(?i)(?:p|第)?\s*(\d{1,3})\s*(?:-|~|—|至|到)\s*(\d{1,3})\s*页?")
_SINGLE = re.compile(r"(?i)(?:p|第)?\s*(\d{1,3})\s*页")
_TRAILING = re.compile(r"[\s,，、;；:：\-—_]+$")

try:
    from pypinyin import Style, lazy_pinyin
except ImportError:
    lazy_pinyin = None
    Style = None


def parse_homework_title(raw: str) -> tuple[str, int]:
    """从作业名里剥离页数写法，返回 (标题, 页数)。"""
    title = (raw or "").strip()
    if not title:
        return "", 1
    pages = 1
    cleaned = title
    found = _RANGE.search(title)
    if found:
        start, end = int(found.group(1)), int(found.group(2))
        count = abs(end - start) + 1
        if 0 < count <= 200:
            pages = count
            cleaned = (title[:found.start()] + " " + title[found.end():]).strip()
            cleaned = re.sub(r"\s+", " ", cleaned)
    else:
        single = _SINGLE.search(title)
        if single:
            cleaned = (title[:single.start()] + " " + title[single.end():]).strip()
            cleaned = re.sub(r"\s+", " ", cleaned)
    cleaned = _TRAILING.sub("", cleaned).strip()
    return (cleaned or title), pages


def _normalize(text: str) -> str:
    decomposed = unicodedata.normalize("NFD", text or "")
    stripped = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    return re.sub(r"[^a-z0-9]", "", stripped.lower())


def _full_pinyin(name: str) -> str:
    if not lazy_pinyin or not name:
        return ""
    try:
        return _normalize("".join(lazy_pinyin(name)))
    except Exception:
        return ""


def _initials(name: str) -> str:
    if not lazy_pinyin or not name:
        return ""
    try:
        return _normalize("".join(lazy_pinyin(name, style=Style.FIRST_LETTER)))
    except Exception:
        return ""


def rank(name: str, student_no: str, query: str) -> int:
    """匹配强度，0 表示不匹配，数值越大越靠前。

    补录时「张三」「zhangsan」「zs」都该命中，且精确命中排在最前，所以除了
    「匹配吗」还要回答「有多像」。分数档与 Android 端 ``PinyinUtils.rank`` 一致。

    :param name: 学生姓名
    :param student_no: 学号
    :param query: 关键词，可以是中文、全拼、首字母或学号片段
    :returns: 0 ~ 100 的分数；空关键词返回 1
    """
    raw = (query or "").strip()
    if not raw:
        return 1
    keyword = _normalize(raw)
    display = (name or "").strip()
    number = (student_no or "").strip()
    lower_raw = raw.lower()
    lower_name = display.lower()
    lower_number = number.lower()

    if number:
        if number == raw:
            return 100
        if lower_number == lower_raw:
            return 98
    if display and display == raw:
        return 96
    if number and lower_number.startswith(lower_raw):
        return 84
    if lower_name and lower_name.startswith(lower_raw):
        return 82
    # 原文包含必须排在拼音判定之前：单个汉字归一化后是空串，先做拼音就把「三」这类查询判死了
    if lower_name and lower_raw in lower_name:
        return 60
    if lower_number and lower_raw in lower_number:
        return 56
    if not keyword:
        return 0

    full = _full_pinyin(display)
    initials = _initials(display)
    if full and full == keyword:
        return 78
    if initials and initials == keyword:
        return 76
    if full and full.startswith(keyword):
        return 68
    if initials and initials.startswith(keyword):
        return 66
    if full and keyword in full:
        return 48
    if initials and keyword in initials:
        return 40
    return 0


def matches(name: str, student_no: str, query: str) -> bool:
    """是否命中关键词；等价于 ``rank(...) > 0``。"""
    return rank(name, student_no, query) > 0
