package cn.cqjszx.wenshu.util;

/** 轻量回调，避免为一次性异步任务引入整套 ViewModel/LiveData 依赖。 */
public interface Callback<T> {

    void onSuccess(T value);

    void onError(Throwable error);

    default void onEmpty() {
    }
}
