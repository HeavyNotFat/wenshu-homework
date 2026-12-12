package cn.cqjszx.wenshu.util;

import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

/** 三条执行通道：串行的数据库写、并行的轻量计算、主线程回投。 */
public final class AppExecutors {

    private final ExecutorService disk = Executors.newSingleThreadExecutor(named("wenshu-disk"));
    private final ExecutorService light = Executors.newFixedThreadPool(2, named("wenshu-light"));
    private final Handler main = new Handler(Looper.getMainLooper());

    public void disk(Runnable task) {
        disk.execute(task);
    }

    public void light(Runnable task) {
        light.execute(task);
    }

    public void main(Runnable task) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            task.run();
        } else {
            main.post(task);
        }
    }

    public boolean isMainThread() {
        return Looper.myLooper() == Looper.getMainLooper();
    }

    private static ThreadFactory named(String prefix) {
        AtomicInteger counter = new AtomicInteger();
        return runnable -> {
            Thread thread = new Thread(runnable, prefix + "-" + counter.incrementAndGet());
            thread.setDaemon(false);
            return thread;
        };
    }
}
