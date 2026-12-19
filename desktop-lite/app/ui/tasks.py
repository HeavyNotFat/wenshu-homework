from __future__ import annotations

import os
import traceback
from typing import Any, Callable, Optional

from PyQt5.QtCore import QObject, QRunnable, QThreadPool, pyqtSignal

try:
    from PyQt5 import sip
except ImportError:  # PyQt 旧版本没有 sip 子模块
    import sip  # type: ignore

# 后台任务可能在窗口关闭之后才结束：信号对象与任务由这里持有到底，
# 避免往已析构的 QObject 发信号触发 PyQt 的 fail-fast 崩溃
_ACTIVE: set["_TaskSignals"] = set()


class _TaskSignals(QObject):
    done = pyqtSignal(object)
    failed = pyqtSignal(object)


class _Task(QRunnable):
    def __init__(self, work: Callable[[], Any], signals: _TaskSignals):
        super().__init__()
        self.work = work
        self.signals = signals
        self.setAutoDelete(True)

    def run(self) -> None:
        try:
            result = self.work()
        except Exception as error:  # noqa: BLE001 - 后台线程要把所有异常回投界面
            if os.environ.get("WENSHU_LITE_DEBUG"):
                traceback.print_exc()
            self._notify(False, error)
            return
        self._notify(True, result)

    def _notify(self, ok: bool, value) -> None:
        # 程序退出时信号对象可能先被销毁：取值和发射都要包在 try 里
        try:
            signal = self.signals.done if ok else self.signals.failed
            signal.emit(value)
        except RuntimeError:
            return


def run_async(work: Callable[[], Any], on_done: Optional[Callable[[Any], None]] = None,
              on_error: Optional[Callable[[BaseException], None]] = None,
              parent: Optional[QObject] = None) -> _TaskSignals:
    """把阻塞操作丢到线程池，结果回投界面线程。

    :param work: 在后台线程执行的函数。
    :param on_done: 成功回调，在界面线程执行。
    :param on_error: 失败回调，收到原始异常。
    :param parent: 结果归属控件；它已被销毁时回调会被跳过。
    :returns: 信号对象，调用方一般不需要持有。
    """
    signals = _TaskSignals()
    _ACTIVE.add(signals)

    def guard(callback: Optional[Callable[[Any], None]]):
        if callback is None:
            return None

        def invoke(value) -> None:
            if parent is not None and sip.isdeleted(parent):
                return
            try:
                callback(value)
            except Exception:  # noqa: BLE001 - 界面回调失败不能拖垮进程
                traceback.print_exc()

        return invoke

    guarded_done = guard(on_done)
    guarded_failed = guard(on_error)
    if guarded_done is not None:
        signals.done.connect(guarded_done)
    if guarded_failed is not None:
        signals.failed.connect(guarded_failed)
    signals.done.connect(lambda _value: _ACTIVE.discard(signals))
    signals.failed.connect(lambda _value: _ACTIVE.discard(signals))

    QThreadPool.globalInstance().start(_Task(work, signals))
    return signals
