# -*- mode: python ; coding: utf-8 -*-
from PyInstaller.utils.hooks import collect_all

# pyzbar 需要随包带上 zbar 的 DLL；qrcode 是自检里画二维码用的纯 Python 包
datas, binaries, hiddenimports = [], [], []
for package in ("pyzbar", "qrcode"):
    package_datas, package_binaries, package_hidden = collect_all(package)
    datas += package_datas
    binaries += package_binaries
    hiddenimports += package_hidden

a = Analysis(
    ["main.py"],
    pathex=[],
    binaries=binaries,
    datas=datas,
    hiddenimports=hiddenimports,
    hookspath=[],
    hooksconfig={},
    runtime_hooks=[],
    excludes=[
        # 不用的第三方包：PyAV / imageio / PIL 是被 qrcode 的图片后端顺带拉进来的
        "av",
        "imageio",
        "imageio_ffmpeg",
        "PIL",
        "lxml",
        "Cython",
        "psutil",
        "yaml",
        "simplejson",
        "h2",
        "hpack",
        "hyperframe",
        "pandas",
        "matplotlib",
        "IPython",
        "pytest",
        "PyQt6",
        "PySide2",
        "PySide6",
        "tkinter",
    ],
    noarchive=False,
)

# Qt 的软件 OpenGL 兜底与翻译文件用不上，留着白占 25MB
a.binaries = [entry for entry in a.binaries
              if not entry[0].replace("\\", "/").lower().endswith("opengl32sw.dll")
              and "/qt5/translations/" not in entry[0].replace("\\", "/").lower()]

pyz = PYZ(a.pure)

exe = EXE(
    pyz,
    a.scripts,
    [],
    exclude_binaries=True,
    name="作业统计Lite",
    debug=False,
    bootloader_ignore_signals=False,
    strip=False,
    upx=False,
    console=False,
    disable_windowed_traceback=False,
    icon="assets/wenshu-lite.ico",
    version="assets/version_info.txt",
)
coll = COLLECT(
    exe,
    a.binaries,
    a.datas,
    strip=False,
    upx=False,
    name="作业统计Lite",
)
