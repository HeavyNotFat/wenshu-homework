from __future__ import annotations

from PyQt5.QtGui import QPalette
from PyQt5.QtWidgets import QLineEdit

# 悬浮层的控件统一 12px 圆角、40px 高，和 22px 圆角的面板拉开层次又保持同一套骨架
CONTROL_HEIGHT = 40
CONTROL_RADIUS = 12

BTN_GHOST = f"""
QPushButton {{
    color: #DDE5F0;
    background: rgba(255, 255, 255, 0.09);
    border: 1px solid rgba(255, 255, 255, 0.16);
    border-radius: {CONTROL_RADIUS}px;
    padding: 0 18px;
    font-size: 14px;
}}
QPushButton:hover {{ background: rgba(255, 255, 255, 0.16); }}
QPushButton:pressed {{ background: rgba(255, 255, 255, 0.24); }}
QPushButton:disabled {{ color: rgba(221, 229, 240, 0.34); background: rgba(255, 255, 255, 0.05);
    border-color: rgba(255, 255, 255, 0.08); }}
QPushButton:focus {{ outline: none; }}
"""

BTN_PRIMARY = f"""
QPushButton {{
    color: #FFFFFF;
    background: qlineargradient(x1:0, y1:0, x2:1, y2:1, stop:0 #4C8DFF, stop:1 #2F6BFF);
    border: 1px solid rgba(255, 255, 255, 0.20);
    border-radius: {CONTROL_RADIUS}px;
    padding: 0 22px;
    font-size: 14px;
    font-weight: 600;
}}
QPushButton:hover {{
    background: qlineargradient(x1:0, y1:0, x2:1, y2:1, stop:0 #62A0FF, stop:1 #3D7BFF);
}}
QPushButton:pressed {{
    background: qlineargradient(x1:0, y1:0, x2:1, y2:1, stop:0 #3D7BFF, stop:1 #2359E0);
}}
QPushButton:disabled {{ color: rgba(255, 255, 255, 0.55);
    background: rgba(76, 141, 255, 0.38); border-color: transparent; }}
QPushButton:focus {{ outline: none; }}
"""

BTN_DANGER = f"""
QPushButton {{
    color: #FF8A8A;
    background: rgba(255, 107, 107, 0.12);
    border: 1px solid rgba(255, 107, 107, 0.32);
    border-radius: {CONTROL_RADIUS}px;
    padding: 0 18px;
    font-size: 14px;
}}
QPushButton:hover {{ color: #FFFFFF; background: rgba(255, 107, 107, 0.34); }}
QPushButton:pressed {{ background: rgba(255, 107, 107, 0.48); }}
QPushButton:focus {{ outline: none; }}
"""

BTN_QUIET = """
QPushButton {
    color: #A9B4C4;
    background: transparent;
    border: none;
    border-radius: 8px;
    padding: 0 8px;
    font-size: 12px;
}
QPushButton:hover { color: #F2F6FB; background: rgba(255, 255, 255, 0.08); }
QPushButton:pressed { background: rgba(255, 255, 255, 0.14); }
QPushButton:focus { outline: none; }
"""

BTN_ICON = """
QPushButton {
    color: #C3CEDD;
    background: transparent;
    border: none;
    border-radius: 9px;
    font-size: 15px;
}
QPushButton:hover { color: #FFFFFF; background: rgba(255, 255, 255, 0.12); }
QPushButton:pressed { background: rgba(255, 255, 255, 0.20); }
QPushButton:focus { outline: none; }
"""

LINE_EDIT_QSS = f"""
QLineEdit {{
    color: #F2F6FB;
    background: rgba(255, 255, 255, 0.06);
    border: 1px solid rgba(255, 255, 255, 0.14);
    border-radius: {CONTROL_RADIUS}px;
    padding: 0 14px;
    font-size: 14px;
    selection-background-color: rgba(76, 141, 255, 0.55);
}}
QLineEdit:hover {{ background: rgba(255, 255, 255, 0.09); }}
QLineEdit:focus {{
    border: 1px solid rgba(76, 141, 255, 0.75);
    background: rgba(76, 141, 255, 0.10);
}}
QLineEdit:disabled {{ color: rgba(242, 246, 251, 0.38); }}
"""

COMBO_QSS = f"""
QComboBox {{
    color: #E9EEF7;
    background: rgba(255, 255, 255, 0.08);
    border: 1px solid rgba(255, 255, 255, 0.15);
    border-radius: {CONTROL_RADIUS}px;
    padding: 0 34px 0 14px;
    font-size: 13px;
}}
QComboBox:hover {{ background: rgba(255, 255, 255, 0.13); }}
QComboBox:focus {{ border: 1px solid rgba(76, 141, 255, 0.7); }}
QComboBox::drop-down {{ border: none; width: 30px; }}
QComboBox::down-arrow {{ width: 0; height: 0; }}
QComboBox QAbstractItemView {{
    color: #E9EEF7;
    background: #151C26;
    border: 1px solid rgba(255, 255, 255, 0.16);
    border-radius: 10px;
    padding: 6px;
    outline: none;
    selection-background-color: rgba(76, 141, 255, 0.55);
}}
QComboBox QAbstractItemView::item {{
    min-height: 32px;
    padding: 0 10px;
    border-radius: 8px;
}}
"""

MENU_QSS = """
QMenu {
    color: #E9EEF7;
    background: #151C26;
    border: 1px solid rgba(255, 255, 255, 0.16);
    border-radius: 12px;
    padding: 6px;
    font-size: 13px;
}
QMenu::item {
    padding: 8px 18px;
    border-radius: 8px;
    margin: 1px 2px;
}
QMenu::item:selected { background: rgba(76, 141, 255, 0.34); }
QMenu::item:disabled { color: rgba(233, 238, 247, 0.42); }
QMenu::separator {
    height: 1px;
    background: rgba(255, 255, 255, 0.10);
    margin: 6px 10px;
}
QMenu::indicator { width: 12px; }
"""

STUDENT_LIST_QSS = """
QListWidget {
    color: #E9EEF7;
    background: rgba(255, 255, 255, 0.04);
    border: 1px solid rgba(255, 255, 255, 0.10);
    border-radius: 12px;
    padding: 6px;
    outline: none;
}
QListWidget::item {
    border-radius: 8px;
    padding: 6px 10px;
    margin: 1px 2px;
}
QListWidget::item:hover { background: rgba(255, 255, 255, 0.10); }
QListWidget::item:selected { background: rgba(76, 141, 255, 0.45); color: #FFFFFF; }
"""

APP_QSS = """
QToolTip {
    color: #E9EEF7;
    background: #151C26;
    border: 1px solid rgba(255, 255, 255, 0.16);
    border-radius: 8px;
    padding: 6px 10px;
    font-size: 12px;
}
QScrollBar:vertical {
    background: transparent;
    width: 8px;
    margin: 2px 2px 2px 0;
}
QScrollBar::handle:vertical {
    background: rgba(255, 255, 255, 0.18);
    border-radius: 4px;
    min-height: 32px;
}
QScrollBar::handle:vertical:hover { background: rgba(255, 255, 255, 0.30); }
QScrollBar::add-line:vertical, QScrollBar::sub-line:vertical,
QScrollBar::add-page:vertical, QScrollBar::sub-page:vertical {
    background: transparent;
    height: 0;
}
QScrollBar:horizontal {
    background: transparent;
    height: 8px;
    margin: 0 2px 2px 2px;
}
QScrollBar::handle:horizontal {
    background: rgba(255, 255, 255, 0.18);
    border-radius: 4px;
    min-width: 32px;
}
QScrollBar::add-line:horizontal, QScrollBar::sub-line:horizontal,
QScrollBar::add-page:horizontal, QScrollBar::sub-page:horizontal {
    background: transparent;
    width: 0;
}
QScrollArea { background: transparent; border: none; }
"""


def apply_app_style(app) -> None:
    """全局只处理滚动条、提示框这类原生绘制；控件样式由各自 QSS 决定。"""
    app.setStyleSheet(APP_QSS)


def placeholder_color(edit: QLineEdit) -> None:
    """Qt 的 QSS 不支持 placeholder 颜色，只能改调色板。"""
    palette = edit.palette()
    palette.setColor(QPalette.PlaceholderText, placeholder_text())
    edit.setPalette(palette)


def placeholder_text():
    from PyQt5.QtGui import QColor

    return QColor(255, 255, 255, 118)
