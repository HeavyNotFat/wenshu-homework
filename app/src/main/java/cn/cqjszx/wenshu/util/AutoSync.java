package cn.cqjszx.wenshu.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.net.SyncEngine;

/**
 * 自动同步：页面回到前台、扫码/导入后延迟合并触发，另每 5 分钟兜底一次。
 *
 * <p>老师不需要理解「同步」概念，失败也保持静默；登录失效由 SyncEngine 清 token，
 * 下次进入登录页再处理。
 */
public final class AutoSync {

    private static final String TAG = "AutoSync";
    private static final long DEBOUNCE_MS = 1_500L;
    private static final long PERIOD_MS = 5 * 60 * 1_000L;

    private static final Handler HANDLER = new Handler(Looper.getMainLooper());

    private static final Runnable SYNC_TASK = AutoSync::syncSilently;

    private static final Runnable PERIODIC_TASK = new Runnable() {
        @Override
        public void run() {
            syncSilently();
            HANDLER.postDelayed(this, PERIOD_MS);
        }
    };

    private AutoSync() {
    }

    public static void request() {
        HANDLER.removeCallbacks(SYNC_TASK);
        HANDLER.postDelayed(SYNC_TASK, DEBOUNCE_MS);
    }

    public static void startPeriodic() {
        HANDLER.removeCallbacks(PERIODIC_TASK);
        HANDLER.postDelayed(PERIODIC_TASK, PERIOD_MS);
    }

    private static void syncSilently() {
        WenShuApp app = WenShuApp.get();
        if (app == null) {
            return;
        }
        AppPrefs prefs = app.prefs();
        if (!prefs.isAutoSync() || !prefs.isLoggedIn()) {
            return;
        }
        if (prefs.isWifiOnlySync() && !isWifiConnected(app)) {
            return;
        }
        SyncEngine engine = app.syncEngine();
        if (engine.isRunning()) {
            return;
        }
        cn.cqjszx.wenshu.net.PresetSync.sync(() -> startDataSync(engine));
    }

    private static boolean isWifiConnected(Context context) {
        ConnectivityManager manager = (ConnectivityManager) context.getSystemService(
                Context.CONNECTIVITY_SERVICE);
        if (manager == null) {
            return false;
        }
        Network network = manager.getActiveNetwork();
        if (network == null) {
            return false;
        }
        NetworkCapabilities capabilities = manager.getNetworkCapabilities(network);
        return capabilities != null
                && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
    }

    private static void startDataSync(SyncEngine engine) {
        if (engine.isRunning()) {
            return;
        }
        engine.sync(new Callback<SyncEngine.SyncResult>() {
            @Override
            public void onSuccess(SyncEngine.SyncResult value) {
                // 自动同步不打扰用户，首页/设置页刷新时自然看到结果
                WenShuApp windowApp = WenShuApp.get();
                if (windowApp != null) {
                    windowApp.retryPendingUploads();
                }
            }

            @Override
            public void onError(Throwable error) {
                Log.w(TAG, "auto sync failed: " + (error == null ? "unknown" : error.getMessage()));
            }
        });
    }
}
