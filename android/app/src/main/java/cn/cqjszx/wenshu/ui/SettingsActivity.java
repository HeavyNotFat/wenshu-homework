package cn.cqjszx.wenshu.ui;

import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;

import com.google.android.material.card.MaterialCardView;
import com.google.android.material.chip.Chip;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.auth.PhoneNumberUtils;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.databinding.ActivitySettingsBinding;
import cn.cqjszx.wenshu.net.SyncEngine;
import cn.cqjszx.wenshu.print.SheetLayout;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.ReportFormatter;

/** 设置页：云端地址、手机号账号、二维码密钥、同步开关与手动同步。 */
public class SettingsActivity extends BaseActivity {

    private ActivitySettingsBinding binding;
    private AppPrefs prefs;
    private SyncEngine syncEngine;
    private UpdateController updates;
    private AlertDialog busyDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySettingsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        prefs = WenShuApp.get().prefs();
        syncEngine = WenShuApp.get().syncEngine();
        updates = new UpdateController(this, prefs);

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
        setupThemeModeOptions();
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

        binding.scannerSettingsButton.setOnClickListener(v ->
                startActivity(new Intent(this, ScannerSettingsActivity.class)));
        binding.loginButton.setOnClickListener(v -> {
            saveFields();
            startActivity(new Intent(this, PhoneAuthActivity.class));
        });
        binding.logoutButton.setOnClickListener(v -> logout());
        binding.syncNowButton.setOnClickListener(v -> syncNow());
        binding.serverDocsButton.setOnClickListener(v ->
                startActivity(new Intent(this, ServerDocsActivity.class)));
        binding.checkUpdateButton.setOnClickListener(v -> {
            saveFields();
            updates.checkManually();
        });
        binding.aboutVersion.setText(getString(R.string.settings_version, versionName()));

        setupQrLayoutChips();
        refreshStatus();
    }

    private void setupThemeModeOptions() {
        binding.themeModeLight.setOnClickListener(v ->
                selectThemeMode(AppPrefs.THEME_MODE_LIGHT));
        binding.themeModeDark.setOnClickListener(v ->
                selectThemeMode(AppPrefs.THEME_MODE_DARK));
        binding.themeModeSystem.setOnClickListener(v ->
                selectThemeMode(AppPrefs.THEME_MODE_SYSTEM));
        renderThemeModeOptions(prefs.getThemeMode());
    }

    private void selectThemeMode(String mode) {
        if (mode.equals(prefs.getThemeMode())) {
            return;
        }
        prefs.setThemeMode(mode);
        renderThemeModeOptions(mode);
        AppCompatDelegate.setDefaultNightMode(ThemeManager.nightMode(mode));
    }

    private void renderThemeModeOptions(String mode) {
        renderThemeModeOption(binding.themeModeLight, binding.themeModeLightLabel,
                AppPrefs.THEME_MODE_LIGHT.equals(mode));
        renderThemeModeOption(binding.themeModeDark, binding.themeModeDarkLabel,
                AppPrefs.THEME_MODE_DARK.equals(mode));
        renderThemeModeOption(binding.themeModeSystem, binding.themeModeSystemLabel,
                AppPrefs.THEME_MODE_SYSTEM.equals(mode));
    }

    private void renderThemeModeOption(MaterialCardView card, TextView label, boolean selected) {
        card.setCheckable(true);
        card.setChecked(selected);
        card.setCheckedIconTint(ColorStateList.valueOf(ContextCompat.getColor(this,
                R.color.primary)));
        card.setCheckedIconSize(dp(18));
        card.setCheckedIconMargin(dp(4));
        card.setStrokeColor(ColorStateList.valueOf(ContextCompat.getColor(this,
                selected ? R.color.primary : R.color.theme_mode_stroke)));
        card.setStrokeWidth(dp(selected ? 2 : 1));
        card.setCardBackgroundColor(selected
                ? ContextCompat.getColor(this, R.color.theme_mode_fill) : Color.TRANSPARENT);
        label.setTextColor(ContextCompat.getColor(this,
                selected ? R.color.primary : R.color.on_surface));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshStatus();
        refreshScannerCard();
        updates.onResume();
    }

    private void refreshScannerCard() {
        if (binding == null || prefs == null) {
            return;
        }
        if (!prefs.hasPairedScanner()) {
            binding.scannerSummary.setText(R.string.settings_scanner_summary_unpaired);
            return;
        }
        String name = prefs.getScannerName();
        if (name == null || name.trim().isEmpty()) {
            name = prefs.getScannerAddress();
        }
        binding.scannerSummary.setText(getString(R.string.settings_scanner_summary_paired, name));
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

    private void setupQrLayoutChips() {
        SheetLayout.Preset current = qrLayoutPreset();
        binding.qrLayoutChips.removeAllViews();
        for (SheetLayout.Preset preset : SheetLayout.Preset.values()) {
            Chip chip = (Chip) LayoutInflater.from(this)
                    .inflate(R.layout.chip_filter, binding.qrLayoutChips, false);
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
                binding.syncStatus.setText(status + "，" + getString(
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
        if (updates != null) {
            updates.destroy();
        }
        super.onDestroy();
    }
}
