package cn.cqjszx.wenshu.cloud;

import android.net.Uri;
import android.widget.Toast;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.util.Callback;

/**
 * 导出完成后的自动上传入口。
 *
 * <p>只有登录且开启「导出后自动上传」时才发起；结果用一句话回给调用页面，
 * 页面把它贴在导出状态里，不额外弹窗打断老师的操作。
 */
public final class ExportUploader {

    private ExportUploader() {
    }

    /**
     * @param uri         导出文件的 content:// Uri
     * @param displayName 云端显示的文件名（含扩展名）
     * @param title       业务标题，通常是作业名，可为空
     * @param callback    主线程回调：成功时返回结果文案，未登录/已关闭自动上传时返回 null
     */
    public static void uploadAfterExport(Uri uri, String displayName, String title,
                                         Callback<String> callback) {
        WenShuApp app = WenShuApp.get();
        if (app == null || uri == null) {
            deliver(callback, null);
            return;
        }
        if (!app.prefs().isAutoUpload() || !app.prefs().isLoggedIn()) {
            deliver(callback, null);
            return;
        }
        ExportRecord record = ExportRecord.create(uri.toString(), displayName, 0L, -1L, -1L,
                title == null ? "" : title);
        app.exportCloudApi().upload(record, new ExportCloudApi.UploadCallback() {
            @Override
            public void onQueued(int pendingCount) {
                deliver(callback, app.getString(R.string.export_sync_queued, pendingCount));
            }

            @Override
            public void onUploaded() {
                deliver(callback, app.getString(R.string.export_sync_done));
            }

            @Override
            public void onError(Throwable error) {
                String message = error == null || error.getMessage() == null
                        ? "未知错误" : error.getMessage();
                if (callback != null) {
                    callback.onError(new IllegalStateException(
                            app.getString(R.string.export_sync_failed, message)));
                }
            }
        });
    }

    private static void deliver(Callback<String> callback, String message) {
        if (callback != null) {
            callback.onSuccess(message);
        }
    }

    public static void toastQuietly(String message) {
        WenShuApp app = WenShuApp.get();
        if (app == null || message == null || message.isEmpty()) {
            return;
        }
        Toast.makeText(app, message, Toast.LENGTH_SHORT).show();
    }
}
