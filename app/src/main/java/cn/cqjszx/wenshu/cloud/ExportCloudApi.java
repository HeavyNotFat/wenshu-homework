package cn.cqjszx.wenshu.cloud;

import java.util.List;

import cn.cqjszx.wenshu.util.Callback;

/**
 * 导出文件上云的接口。
 *
 * <p>线上实现见 {@link HttpExportCloudApi}：登录后直接上传到 {@code POST /api/v1/files}，
 * 失败时退回本地待上传队列；导出完成页与各导出入口都只依赖本接口。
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
