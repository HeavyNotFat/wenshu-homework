package cn.cqjszx.wenshu.cloud;

import java.util.List;

import cn.cqjszx.wenshu.util.Callback;

/**
 * 导出文件上云的接口。
 *
 * <p>真实后端接入前由 {@link PendingExportCloudApi} 实现：把请求写入本地队列，
 * 页面提示「待上传」。接入时新增一个实现（走 {@code POST /api/v1/exports}），
 * 再把 {@code WenShuApp.exportCloudApi()} 换掉即可，页面与调用方无需改动。
 */
public interface ExportCloudApi {

    /** 上传结果回调，均在主线程触发。 */
    interface UploadCallback {
        /** 已进入待上传队列（接口未接入时的行为）。 */
        void onQueued(int pendingCount);

        /** 已成功上传。 */
        void onUploaded();

        /** 上传失败。 */
        void onError(Throwable error);
    }

    void upload(ExportRecord record, UploadCallback callback);

    /** 当前待上传数量，用于页面展示。 */
    void pendingCount(Callback<Integer> callback);

    /** 清空待上传队列（调试/管理员用）。 */
    void clearPending();
}
