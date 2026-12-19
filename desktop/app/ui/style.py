from __future__ import annotations

from PyQt5.QtWidgets import QWidget

from qfluentwidgets import (
    ComboBox,
    LineEdit,
    PrimaryPushButton,
    PushButton,
    SearchLineEdit,
    SegmentedWidget,
    TableWidget,
)

# 卡片圆角 18~22，里面的控件统一 10，避免「大圆角卡片 + 小方角控件」的割裂感
CONTROL_RADIUS = 10
TABLE_RADIUS = 12

APP_QSS = """
QScrollBar:vertical {
    background: transparent;
    width: 10px;
    margin: 2px 2px 2px 0;
}
QScrollBar::handle:vertical {
    background: rgba(20, 26, 33, 0.18);
    border-radius: 4px;
    min-height: 36px;
}
QScrollBar::handle:vertical:hover {
    background: rgba(20, 26, 33, 0.30);
}
QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical,
QScrollBar::add-page:vertical, QScrollBar::sub-page:vertical {
    background: transparent;
    height: 0;
}
QScrollBar:horizontal {
    background: transparent;
    height: 10px;
    margin: 0 2px 2px 2px;
}
QScrollBar::handle:horizontal {
    background: rgba(20, 26, 33, 0.18);
    border-radius: 4px;
    min-width: 36px;
}
QScrollBar::add-line:horizontal, QScrollBar::sub-line:horizontal,
QScrollBar::add-page:horizontal, QScrollBar::sub-page:horizontal {
    background: transparent;
    width: 0;
}
QToolTip {
    background: #FFFFFF;
    color: #141A21;
    border: 1px solid rgba(20, 26, 33, 0.10);
    border-radius: 8px;
    padding: 6px 10px;
}
"""

# 可见的输入框其实是 LineEdit 内部的 QLineEdit 子控件，圆角与描边要打在它身上
LINE_EDIT_QSS = (
    f"QLineEdit {{ border: 1px solid rgba(20, 26, 33, 0.10);"
    f" border-bottom: 1px solid rgba(20, 26, 33, 0.14);"
    f" border-radius: {CONTROL_RADIUS}px; }}"
)
COMBO_QSS = f"ComboBox {{ border-radius: {CONTROL_RADIUS}px; }}"
BUTTON_QSS = f"PushButton, PrimaryPushButton {{ border-radius: {CONTROL_RADIUS}px; }}"
SEGMENT_QSS = (
    "SegmentedItem { border-radius: 9px; }"
    "SegmentedWidget { border-radius: 11px; }"
)
TABLE_QSS = (
    "TableWidget { border: none; background: transparent; }"
    "QHeaderView::section { background: transparent; border: none;"
    " border-bottom: 1px solid rgba(20, 26, 33, 0.08); color: #5B6373; }"
    "TableWidget::item { border: none; }"
)

_MARK = "/* wenshu-style */"


def apply_app_style(app) -> None:
    """原生控件（滚动条、工具提示）用全局样式；Fluent 控件各自套 QSS。"""
    app.setStyleSheet(APP_QSS)


def _soften(widget: QWidget, qss: str) -> None:
    # qfluentwidgets 的控件自带一份 QSS，这里把自定义规则追加在末尾，同名选择器后写者生效
    base = widget.styleSheet()
    if _MARK in base:
        base = base.split(_MARK)[0].rstrip()
    widget.setStyleSheet(f"{base}\n{_MARK}\n{qss}")


def soften_controls(root: QWidget) -> None:
    """给页面内的输入框、下拉框、按钮、表格统一圆角，和玻璃卡片对齐。"""
    for widget in root.findChildren(QWidget):
        try:
            if isinstance(widget, (LineEdit, SearchLineEdit)):
                _soften(widget, LINE_EDIT_QSS)
            elif isinstance(widget, ComboBox):
                _soften(widget, COMBO_QSS)
            elif isinstance(widget, (PushButton, PrimaryPushButton)):
                _soften(widget, BUTTON_QSS)
            elif isinstance(widget, SegmentedWidget):
                _soften(widget, SEGMENT_QSS)
            elif isinstance(widget, TableWidget):
                widget.setBorderVisible(False)
                widget.setBorderRadius(TABLE_RADIUS)
                _soften(widget, TABLE_QSS)
        except Exception:  # noqa: BLE001 - 个别控件不接受自定义样式，保持原样即可
            continue
