from pathlib import Path

from PyInstaller.utils.hooks import collect_data_files, collect_dynamic_libs, copy_metadata

root = Path(SPECPATH)
datas = [(str(root / folder), folder) for folder in ("assets", "docs")]
datas += collect_data_files("pyzbar", includes=["zbar-LICENSE.txt"])
datas += copy_metadata("pyzbar")

# Fluent 的图标、样式已由包入口导入 _rc.resource；不额外枚举可选播放器。
# zbar 按 __file__ 找 DLL，保留 wheel 的 pyzbar 子目录；不需要附带 CLI 和测试。
a = Analysis(
    [str(root / "main.py")],
    binaries=collect_dynamic_libs("pyzbar"),
    datas=datas,
    hiddenimports=["cv2", "pyzbar.pyzbar", "openpyxl"],
    # 作业统计不使用 Fluent 的亚克力图片控件；走库原有的回退路径，避免首屏导入 NumPy。
    excludes=["PyQt6", "PySide2", "PySide6", "tkinter", "qfluentwidgets.common.image_utils"],
    optimize=0,
)
pyz = PYZ(a.pure)

exe = EXE(
    pyz,
    a.scripts,
    [],
    exclude_binaries=True,
    name=specnm,
    console=False,
    contents_directory="_internal",
    icon=str(root / "assets" / "wenshu.ico"),
    version=str(root / "assets" / "version_info.txt"),
    strip=False,
    upx=False,
)
coll = COLLECT(exe, a.binaries, a.datas, name=specnm, strip=False, upx=False)
