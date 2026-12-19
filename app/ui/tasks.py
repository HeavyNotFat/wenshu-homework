from __future__ import annotations

import os
import traceback
from typing import Any, Callable, Optional

from PyQt5.QtCore import QObject, QRunnable, QThreadPool, pyqtSignal

try:
    from PyQt5 import sip
except ImportError:  # PyQt 老版本没有 sip 子模块
    import sip  # type: ignore

# 后台任务可能在页面被销毁之后才结束：信号对象与线程池任务由这里持有，
# 避免「往已析构的 QObject 发信号」触发 PyQt 的 fail-fast 崩溃。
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
            if os.environ.get("WENSHU_DEBUG"):
                traceback.print_exc()
            self._emit(self.signals.failed, error)
            return
        self._emit(self.signals.done, result)

    @staticmethod
    def _emit(signal, value) -> None:
        try:
            signal.emit(value)
        except RuntimeError:
            # 信号对象已被回收（极少数情况下页面与任务同时销毁），直接丢弃结果
            return


def run_async(work: Callable[[], Any], on_done: Optional[Callable[[Any], None]] = None,
              on_error: Optional[Callable[[BaseException], None]] = None,
              parent: Optional[QObject] = None) -> _TaskSignals:
    """把阻塞操作丢到线程池，结果回投到界面线程。

    ``parent`` 只是"结果归属"标记：父对象若在任务完成前被销毁，回调会被跳过，
    但信号对象依然存活到任务结束，避免线程里 emit 到已析构对象导致进程崩溃。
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
