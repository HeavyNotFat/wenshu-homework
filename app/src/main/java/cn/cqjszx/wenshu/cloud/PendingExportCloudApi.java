package cn.cqjszx.wenshu.cloud;

import java.io.File;

import cn.cqjszx.wenshu.util.AppExecutors;
import cn.cqjszx.wenshu.util.Callback;

/**
 * 云端上传接口的占位实现：只把报表加入本地待上传队列。
 *
 * <p>接入真实接口时新增一个实现类，例如：
 * <pre>
 * class HttpExportCloudApi implements ExportCloudApi {
 *     public void upload(ExportRecord record, UploadCallback callback) {
 *         // POST /api/v1/exports（加密信封），成功后 queue.remove(record)
 *     }
 * }
 * </pre>
 * 然后替换 {@code WenShuApp} 里的实例即可，导出页无需改动。
 */
public final class PendingExportCloudApi implements ExportCloudApi {

    private final ExportUploadQueue queue;
    private final AppExecutors executors;

    public PendingExportCloudApi(File queueFile, AppExecutors executors) {
        this.queue = new ExportUploadQueue(queueFile);
        this.executors = executors;
    }

    @Override
    public void upload(ExportRecord record, UploadCallback callback) {
        executors.disk(() -> {
            int pending = queue.enqueue(record);
            executors.main(() -> callback.onQueued(pending));
        });
    }

    @Override
    public void pendingCount(Callback<Integer> callback) {
        executors.disk(() -> {
            int pending = queue.size();
            executors.main(() -> callback.onSuccess(pending));
        });
    }

    @Override
    public void clearPending() {
        executors.disk(queue::clear);
    }

    public ExportUploadQueue queue() {
        return queue;
    }
}
