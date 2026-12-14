package cn.cqjszx.wenshu.ui;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.format.Formatter;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.chip.Chip;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.File;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.auth.PhoneNumberUtils;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.databinding.ActivitySettingsBinding;
import cn.cqjszx.wenshu.net.AppUpdater;
import cn.cqjszx.wenshu.net.SyncEngine;
import cn.cqjszx.wenshu.print.SheetLayout;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.ReportFormatter;

/** 设置页：云端地址、手机号账号、二维码密钥、同步开关与手动同步。 */
public class SettingsActivity extends BaseActivity {

    private ActivitySettingsBinding binding;
    private AppPrefs prefs;
    private SyncEngine syncEngine;
    private AlertDialog busyDialog;
    private File pendingUpdate;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySettingsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        prefs = WenShuApp.get().prefs();
        syncEngine = WenShuApp.get().syncEngine();

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.serverInput.setText(prefs.getBaseUrl());
        binding.secretInput.setText(prefs.getSecret());
        binding.issuerValue.setText(prefs.getIssuer());
        binding.deviceValue.setText(prefs.getDeviceName());
        binding.autoSyncSwitch.setChecked(prefs.isAutoSync());
        binding.autoSyncSwitch.setOnCheckedChangeListener(
                (buttonView, isChecked) -> prefs.setAutoSync(isChecked));
        binding.wifiOnlySyncSwitch.setChecked(prefs.isWifiOnlySync());
        binding.wifiOnlySyncSwitch.setOnCheckedChangeListener(
                (buttonView, isChecked) -> prefs.setWifiOnlySync(isChecked));
        binding.autoUploadSwitch.setChecked(prefs.isAutoUpload());
        binding.autoUploadSwitch.setOnCheckedChangeListener(
                (buttonView, isChecked) -> prefs.setAutoUpload(isChecked));
        binding.scanSoundSwitch.setChecked(prefs.isScanSoundEnabled());
        binding.scanSoundSwitch.setOnCheckedChangeListener(
                (buttonView, isChecked) -> prefs.setScanSoundEnabled(isChecked));
        binding.scanVibrationSwitch.setChecked(prefs.isScanVibrationEnabled());
        binding.scanVibrationSwitch.setOnCheckedChangeListener(
                (buttonView, isChecked) -> prefs.setScanVibrationEnabled(isChecked));

        binding.reduceTransparencySwitch.setChecked(prefs.isReducedTransparency());
        binding.reduceTransparencySwitch.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (prefs.isReducedTransparency() != isChecked) {
                prefs.setReducedTransparency(isChecked);
                recreate();
            }
        });
        binding.themeAurora.setChecked(ThemeManager.AURORA.equals(prefs.getTheme()));
        binding.themeMint.setChecked(ThemeManager.MINT.equals(prefs.getTheme()));
        binding.themeSunset.setChecked(ThemeManager.SUNSET.equals(prefs.getTheme()));
        binding.themeSlate.setChecked(ThemeManager.SLATE.equals(prefs.getTheme()));
        binding.themeChips.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) {
                return;
            }
            int id = checkedIds.get(0);
            String theme = id == R.id.themeMint ? ThemeManager.MINT
                    : id == R.id.themeSunset ? ThemeManager.SUNSET
                    : id == R.id.themeSlate ? ThemeManager.SLATE : ThemeManager.AURORA;
            if (!theme.equals(prefs.getTheme())) {
                prefs.setTheme(theme);
                recreate();
            }
        });

        binding.loginButton.setOnClickListener(v -> {
            saveFields();
            startActivity(new Intent(this, PhoneAuthActivity.class));
        });
        binding.logoutButton.setOnClickListener(v -> logout());
        binding.syncNowButton.setOnClickListener(v -> syncNow());
        binding.serverDocsButton.setOnClickListener(v ->
                startActivity(new Intent(this, ServerDocsActivity.class)));
        binding.checkUpdateButton.setOnClickListener(v -> checkUpdate());
        binding.aboutVersion.setText(getString(R.string.settings_version, versionName()));

        setupQrLayoutChips();
        refreshStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        if (pendingUpdate != null && AppUpdater.canInstall(this)) {
            File file = pendingUpdate;
            pendingUpdate = null;
            AppUpdater.install(this, file);
        }
    }

    @Override
    protected void onPause() {
        saveFields();
        super.onPause();
    }

    private void saveFields() {
        prefs.setBaseUrl(text(binding.serverInput.getText()));
        prefs.setSecret(text(binding.secretInput.getText()));
    }

    private static String text(CharSequence value) {
        return value == null ? "" : value.toString().trim();
    }

    private void logout() {
        Dialogs.confirm(this, getString(R.string.settings_logout),
                "退出后需要重新登录才能同步，本机数据不会删除。",
                () -> {
                    WenShuApp.get().authManager().logout();
                    refreshStatus();
                    toast("已退出登录");
                });
    }

    private void syncNow() {
        saveFields();
        if (!prefs.isLoggedIn()) {
            toast(getString(R.string.sync_need_login));
            return;
        }
        if (syncEngine.isRunning()) {
            toast(getString(R.string.sync_running));
            return;
        }
        busyDialog = BusyDialog.show(this, getString(R.string.sync_running));
        syncEngine.sync(new Callback<SyncEngine.SyncResult>() {
            @Override
            public void onSuccess(SyncEngine.SyncResult value) {
                BusyDialog.dismiss(busyDialog);
                busyDialog = null;
                toast(getString(R.string.sync_success, value.uploaded, value.downloaded));
                WenShuApp.get().retryPendingUploads();
                refreshStatus();
            }

            @Override
            public void onError(Throwable error) {
                BusyDialog.dismiss(busyDialog);
                busyDialog = null;
                toast(getString(R.string.sync_failed, message(error)));
                refreshStatus();
            }
        });
    }

    private void checkUpdate() {
        saveFields();
        if (busyDialog != null) {
            return;
        }
        busyDialog = BusyDialog.show(this, getString(R.string.settings_checking_update));
        AppUpdater.check(this, prefs, new Callback<AppUpdater.Update>() {
            @Override
            public void onSuccess(AppUpdater.Update value) {
                BusyDialog.dismiss(busyDialog);
                busyDialog = null;
                if (isFinishing()) {
                    return;
                }
                if (value == null) {
                    toast(getString(R.string.settings_update_latest));
                    return;
                }
                showUpdate(value);
            }

            @Override
            public void onError(Throwable error) {
                BusyDialog.dismiss(busyDialog);
                busyDialog = null;
                if (!isFinishing()) {
                    toast(getString(R.string.settings_update_failed, message(error)));
                }
            }
        });
    }

    private void showUpdate(AppUpdater.Update update) {
        String notes = update.notes == null || update.notes.trim().isEmpty()
                ? getString(R.string.settings_update_notes_empty) : update.notes.trim();
        if (update.size > 0) {
            notes = notes + "\n\n" + getString(R.string.settings_update_size,
                    Formatter.formatShortFileSize(this, update.size));
        }
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.settings_update_found, update.versionName))
                .setMessage(notes)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.settings_update_now,
                        (dialog, which) -> downloadUpdate(update))
                .show();
    }

    private void downloadUpdate(AppUpdater.Update update) {
        if (busyDialog != null) {
            return;
        }
        busyDialog = BusyDialog.show(this, getString(R.string.settings_update_downloading));
        AppUpdater.download(this, update, new Callback<File>() {
            @Override
            public void onSuccess(File value) {
                BusyDialog.dismiss(busyDialog);
                busyDialog = null;
                if (isFinishing()) {
                    return;
                }
                pendingUpdate = value;
                if (AppUpdater.install(SettingsActivity.this, value)) {
                    pendingUpdate = null;
                } else {
                    toast(getString(R.string.settings_update_install_hint));
                }
            }

            @Override
            public void onError(Throwable error) {
                BusyDialog.dismiss(busyDialog);
                busyDialog = null;
                if (!isFinishing()) {
                    toast(getString(R.string.settings_update_failed, message(error)));
                }
            }
        });
    }

    private void setupQrLayoutChips() {
        SheetLayout.Preset current = qrLayoutPreset();
        binding.qrLayoutChips.removeAllViews();
        for (SheetLayout.Preset preset : SheetLayout.Preset.values()) {
            Chip chip = new Chip(this);
            chip.setText(preset.label);
            chip.setCheckable(true);
            chip.setId(android.view.View.generateViewId());
            chip.setTag(preset.name());
            binding.qrLayoutChips.addView(chip);
            if (preset == current) {
                chip.setChecked(true);
            }
        }
        binding.qrLayoutChips.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) {
                return;
            }
            Chip chip = group.findViewById(checkedIds.get(0));
            if (chip != null && chip.getTag() instanceof String) {
                prefs.setQrLayout((String) chip.getTag());
            }
        });
    }

    private SheetLayout.Preset qrLayoutPreset() {
        try {
            return SheetLayout.Preset.valueOf(prefs.getQrLayout());
        } catch (IllegalArgumentException error) {
            return SheetLayout.Preset.LARGE;
        }
    }

    private void refreshStatus() {
        boolean loggedIn = prefs.isLoggedIn();
        String phone = prefs.getPhone();
        binding.loginStatus.setText(loggedIn
                ? "已登录：" + PhoneNumberUtils.mask(phone)
                : "未登录");
        binding.loginButton.setText(loggedIn
                ? getString(R.string.settings_switch_account)
                : getString(R.string.settings_login_phone));
        binding.logoutButton.setEnabled(loggedIn);
        binding.syncNowButton.setEnabled(loggedIn);
        long lastSync = prefs.getLastSyncAt();
        final String status = lastSync <= 0
                ? getString(R.string.settings_never_synced)
                : getString(R.string.settings_sync_status,
                        ReportFormatter.formatDateTime(lastSync));
        binding.syncStatus.setText(status);
        WenShuApp.get().syncEngine().pendingCount(new Callback<Integer>() {
            @Override
            public void onSuccess(Integer value) {
                binding.syncStatus.setText(status + " · " + getString(
                        R.string.settings_pending, value == null ? 0 : value));
            }

            @Override
            public void onError(Throwable error) {
                // 忽略
            }
        });
    }

    private String message(Throwable error) {
        return error == null || error.getMessage() == null ? "未知错误" : error.getMessage();
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "1.0";
        }
    }

    @Override
    protected void onDestroy() {
        BusyDialog.dismiss(busyDialog);
        super.onDestroy();
    }
}
