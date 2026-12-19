import os
from pathlib import Path

DEFAULT_BASE_URL = "https://wenshu.cqjszx.cn"
DEFAULT_ISSUER = "Wenshu"

# 公共仓库只放占位口令；正式密钥通过环境变量或本机配置提供，不能提交。
DEFAULT_QR_SECRET = os.environ.get("WENSHU_QR_SECRET", "FILL_ME")

CLIENT_VERSION = "wenshu-windows/1.0"
SYNC_KEY_ID = "cqjszx-1"

QR_KDF_SALT_PREFIX = "wenshu.qr.v1."
SYNC_KDF_SALT_PREFIX = "wenshu.cloud.v1."
KDF_ITERATIONS = 60000
KDF_KEY_BITS = 256

QR_FORMAT_VERSION = 1
QR_KEY_ID = 1
SYNC_ENVELOPE_VERSION = 1

DEFAULT_SUBJECTS = ["数学", "语文", "英语", "物理", "化学", "生物", "历史", "政治", "地理"]

CLOUD_CATEGORY_LABELS = {
    "excel": "表格",
    "pdf": "PDF",
    "image": "图片",
    "text": "文本",
    "other": "其他",
}

MIME_BY_SUFFIX = {
    ".xlsx": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    ".xls": "application/vnd.ms-excel",
    ".csv": "text/csv",
    ".pdf": "application/pdf",
    ".png": "image/png",
    ".jpg": "image/jpeg",
    ".jpeg": "image/jpeg",
    ".webp": "image/webp",
    ".txt": "text/plain",
    ".json": "application/json",
    ".zip": "application/zip",
}


def mime_for_name(name: str) -> str:
    return MIME_BY_SUFFIX.get(Path(name).suffix.lower(), "application/octet-stream")


def category_for_name(name: str) -> str:
    suffix = Path(name).suffix.lower()
    if suffix in (".xlsx", ".xls", ".csv"):
        return "excel"
    if suffix == ".pdf":
        return "pdf"
    if suffix in (".png", ".jpg", ".jpeg", ".webp", ".bmp", ".gif"):
        return "image"
    if suffix in (".txt", ".md", ".json"):
        return "text"
    return "other"
