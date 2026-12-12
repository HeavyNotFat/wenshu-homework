package cn.cqjszx.wenshu.cloud;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.util.List;

import cn.cqjszx.wenshu.data.db.AppDatabase;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.net.SyncException;
import cn.cqjszx.wenshu.util.AppExecutors;
import cn.cqjszx.wenshu.util.Callback;

/**
 * 导出文件上传云存储的真实实现。
 *
 * <p>登录后直接走 {@code POST /api/v1/files}（AES-256-GCM 信封）；未登录或网络失败时
 * 回落到本地待上传队列，等下次同步/联网时重试，页面提示“已加入待上传队列”。
 */
public final class HttpExportCloudApi implements ExportCloudApi {

    private static final String TAG = "WenShuUpload";

    private final Context context;
    private final AppPrefs prefs;
    private final AppExecutors executors;
    private final CloudFilesClient client;
    private final ExportUploadQueue queue;
    private final Handler main = new Handler(Looper.getMainLooper());

    private volatile boolean retrying;

    public HttpExportCloudApi(Context context, AppPrefs prefs, AppExecutors executors,
                              File queueFile) {
        this.context = context.getApplicationContext();
        this.prefs = prefs;
        this.executors = executors;
        this.client = new CloudFilesClient(prefs);
        this.queue = new ExportUploadQueue(queueFile);
    }

    public ExportUploadQueue queue() {
        return queue;
    }

    @Override
    public void upload(ExportRecord record, UploadCallback callback) {
        if (record == null) {
            main.post(() -> callback.onError(new IllegalArgumentException("缺少导出文件")));
            return;
        }
        executors.disk(() -> {
            if (!prefs.isLoggedIn()) {
                int pending = queue.enqueue(record);
                main.post(() -> callback.onQueued(pending));
                return;
            }
            try {
                uploadBlocking(record);
                queue.remove(record.id);
                main.post(callback::onUploaded);
            } catch (Throwable error) {
                queue.enqueue(record);
                Log.w(TAG, "upload failed: " + error.getMessage());
                if (error instanceof SyncException
                        && ((SyncException) error).isAuthFailure()) {
                    main.post(() -> callback.onError(error));
                } else {
                    int pending = queue.size();
                    main.post(() -> callback.onQueued(pending));
                }
            }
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

    /** 重试队列里的文件；登录失效时直接停下，避免反复 401。 */
    public void retryPending() {
        if (retrying || !prefs.isLoggedIn()) {
            return;
        }
        retrying = true;
        executors.disk(() -> {
            try {
                List<ExportRecord> records = queue.list();
                for (ExportRecord record : records) {
                    try {
                        uploadBlocking(record);
                        queue.remove(record.id);
                    } catch (SyncException error) {
                        if (error.isAuthFailure()) {
                            break;
                        }
                    } catch (Throwable error) {
                        Log.w(TAG, "retry failed: " + error.getMessage());
                    }
                }
            } finally {
                retrying = false;
            }
        });
    }

    private void uploadBlocking(ExportRecord record) throws Exception {
        Uri uri = Uri.parse(record.uri);
        String className = resolveClassName(record.classId);
        client.upload(context, uri, record.displayName,
                CloudFilesClient.categoryOf(record.displayName), className,
                record.title == null ? "" : record.title);
    }

    private String resolveClassName(long classId) {
        if (classId <= 0) {
            return "";
        }
        try {
            AppDatabase database = AppDatabase.get(context);
            SchoolClass schoolClass = database.classDao().byId(classId);
            return schoolClass == null || schoolClass.name == null ? "" : schoolClass.name;
        } catch (Throwable error) {
            return "";
        }
    }
}
