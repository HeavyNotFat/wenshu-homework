from __future__ import annotations

import os
import sys
from pathlib import Path

# Windows「下载」已知文件夹 GUID，用户改过下载位置后值会跟着变
DOWNLOADS_GUID = "{374DE290-123F-4565-9164-39C4925E467B}"

_USER_SHELL_FOLDERS = r"Software\Microsoft\Windows\CurrentVersion\Explorer\User Shell Folders"
_SHELL_FOLDERS = r"Software\Microsoft\Windows\CurrentVersion\Explorer\Shell Folders"


def _expand(path: str) -> Path | None:
    value = os.path.expandvars(str(path or "").strip().strip('"'))
    if not value:
        return None
    candidate = Path(value)
    return candidate if candidate.is_dir() else None


def _from_registry() -> Path | None:
    """优先读注册表：用户把「下载」改到 D 盘或 OneDrive 时这里才是真实位置。"""
    if sys.platform != "win32":
        return None
    try:
        import winreg
    except ImportError:
        return None
    for hive, sub_key in ((winreg.HKEY_CURRENT_USER, _USER_SHELL_FOLDERS),
                          (winreg.HKEY_CURRENT_USER, _SHELL_FOLDERS)):
        try:
            with winreg.OpenKey(hive, sub_key) as key:
                value, _kind = winreg.QueryValueEx(key, DOWNLOADS_GUID)
        except OSError:
            continue
        resolved = _expand(value)
        if resolved is not None:
            return resolved
    return None


def _from_known_folder() -> Path | None:
    """注册表读不到时退回系统 API，两者在正常情况下返回同一目录。"""
    if sys.platform != "win32":
        return None
    try:
        import ctypes
        import uuid
        from ctypes import wintypes
    except ImportError:
        return None

    class GUID(ctypes.Structure):
        _fields_ = [("Data1", wintypes.DWORD), ("Data2", wintypes.WORD),
                    ("Data3", wintypes.WORD), ("Data4", ctypes.c_ubyte * 8)]

    folder_id = uuid.UUID(DOWNLOADS_GUID)
    guid = GUID(folder_id.time_low, folder_id.time_mid, folder_id.time_hi_version,
                (ctypes.c_ubyte * 8)(*folder_id.bytes[8:]))
    pointer = ctypes.c_wchar_p()
    try:
        result = ctypes.windll.shell32.SHGetKnownFolderPath(
            ctypes.byref(guid), 0, None, ctypes.byref(pointer))
    except Exception:  # noqa: BLE001 - 老系统/受限环境取不到就继续回退
        return None
    if result != 0 or not pointer.value:
        return None
    try:
        return _expand(pointer.value)
    finally:
        try:
            ctypes.windll.ole32.CoTaskMemFree(pointer)
        except Exception:  # noqa: BLE001
            pass


def downloads_dir() -> Path:
    """当前登录用户的「下载」目录。

    顺序：注册表（User Shell Folders → Shell Folders）→ Known Folder API →
    ``~/Downloads`` → 用户主目录。路径不存在时按同名目录兜底，调用方负责创建子目录。
    """
    for resolver in (_from_registry, _from_known_folder):
        resolved = resolver()
        if resolved is not None:
            return resolved
    fallback = Path.home() / "Downloads"
    return fallback if fallback.is_dir() else Path.home()


def bundle_root() -> Path:
    """程序资源根目录：源码运行是仓库根，PyInstaller 打包后是 _MEIPASS。"""
    frozen = getattr(sys, "_MEIPASS", None)
    if frozen:
        return Path(frozen)
    return Path(__file__).resolve().parents[2]


def resource_path(*parts: str) -> Path:
    return bundle_root().joinpath(*parts)


def ensure_dir(path: Path) -> Path:
    path = Path(path)
    path.mkdir(parents=True, exist_ok=True)
    return path
