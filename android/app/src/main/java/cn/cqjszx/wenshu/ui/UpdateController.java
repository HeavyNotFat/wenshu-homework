package cn.cqjszx.wenshu.ui;

import android.app.Activity;
import android.text.format.Formatter;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;

import cn.cqjszx.wenshu.BuildConfig;
import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.net.AppUpdater;
import cn.cqjszx.wenshu.util.Callback;

/**
 * 应用更新交互：启动静默检查与设置页手动检查共用确认、下载和安装流程。
 *
 * <p>启动检查无更新或失败都不打扰；没有「安装未知应用」权限时记住安装包，
 * 页面回到前台后自动再调起安装。
 */
public final class UpdateController {

    private final Activity activity;
    private final AppPrefs prefs;
    private AlertDialog busyDialog;
    private AlertDialog updateDialog;
    private boolean checking;
    private File pendingUpdate;

    public UpdateController(Activity activity, AppPrefs prefs) {
        this.activity = activity;
        this.prefs = prefs;
    }

    /** 打开软件时调用：发现新版本弹确认框。 */
    public void checkOnLaunch() {
        if (BuildConfig.DEBUG || checking) {
            return;
        }
        check(false);
    }

    /** 设置页手动检查：有无更新与失败都给出反馈。 */
    public void checkManually() {
        if (checking) {
            return;
        }
        check(true);
    }

    private void check(boolean manual) {
        checking = true;
        if (manual) {
            busyDialog = BusyDialog.show(activity,
                    activity.getString(R.string.settings_checking_update));
        }
        AppUpdater.check(activity, prefs, new Callback<AppUpdater.Update>() {
            @Override
            public void onSuccess(AppUpdater.Update value) {
                checking = false;
                dismissBusy();
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                if (value == null) {
                    if (manual) {
                        toast(activity.getString(R.string.settings_update_latest));
                    }
                    return;
                }
                showUpdate(value);
            }

            @Override
            public void onError(Throwable error) {
                checking = false;
                dismissBusy();
                if (manual && !activity.isFinishing() && !activity.isDestroyed()) {
                    toast(activity.getString(R.string.settings_update_failed, message(error)));
                }
            }
        });
    }

    /** 回到前台时续接安装：用户可能刚从「安装未知应用」授权页返回。 */
    public void onResume() {
        if (pendingUpdate == null || !AppUpdater.canInstall(activity)) {
            return;
        }
        File file = pendingUpdate;
        pendingUpdate = null;
        if (!AppUpdater.install(activity, file)) {
            toast(activity.getString(R.string.settings_update_install_hint));
        }
    }

    private void showUpdate(AppUpdater.Update update) {
        if (updateDialog != null && updateDialog.isShowing()) {
            return;
        }
        String notes = update.notes == null || update.notes.trim().isEmpty()
                ? activity.getString(R.string.settings_update_notes_empty)
                : update.notes.trim();
        if (update.size > 0) {
            notes = notes + "\n\n" + activity.getString(R.string.settings_update_size,
                    Formatter.formatShortFileSize(activity, update.size));
        }
        updateDialog = new MaterialAlertDialogBuilder(activity)
                .setTitle(activity.getString(R.string.settings_update_found, update.versionName))
                .setMessage(notes)
                .setNegativeButton(R.string.settings_update_later, null)
                .setPositiveButton(R.string.settings_update_now,
                        (dialog, which) -> downloadUpdate(update))
                .show();
    }

    private void downloadUpdate(AppUpdater.Update update) {
        if (busyDialog != null) {
            return;
        }
        busyDialog = BusyDialog.show(activity,
                activity.getString(R.string.settings_update_downloading));
        AppUpdater.download(activity, update, new Callback<File>() {
            @Override
            public void onSuccess(File value) {
                dismissBusy();
                if (activity.isFinishing() || activity.isDestroyed()) {
                    return;
                }
                pendingUpdate = value;
                if (AppUpdater.install(activity, value)) {
                    pendingUpdate = null;
                } else {
                    toast(activity.getString(R.string.settings_update_install_hint));
                }
            }

            @Override
            public void onError(Throwable error) {
                dismissBusy();
                if (!activity.isFinishing() && !activity.isDestroyed()) {
                    toast(activity.getString(R.string.settings_update_failed, message(error)));
                }
            }
        });
    }

    public void destroy() {
        dismissBusy();
        if (updateDialog != null) {
            updateDialog.dismiss();
            updateDialog = null;
        }
    }

    private void dismissBusy() {
        BusyDialog.dismiss(busyDialog);
        busyDialog = null;
    }

    private void toast(CharSequence text) {
        if (text != null && text.length() > 0) {
            Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
        }
    }

    private String message(Throwable error) {
        return error == null || error.getMessage() == null ? "未知错误" : error.getMessage();
    }
}
