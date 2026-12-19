package cn.cqjszx.wenshu.ui;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.databinding.ActivityScannerSettingsBinding;
import cn.cqjszx.wenshu.scan.scanner.ScannerBleClient;
import cn.cqjszx.wenshu.scan.scanner.ScannerProtocol;

/**
 * 扫码机设置页：配对、连接、状态、分辨率与 WiFi 取景入口。
 */
public class ScannerSettingsActivity extends BaseActivity implements ScannerBleClient.Listener {

    private static final int ACTION_NONE = 0;
    private static final int ACTION_SCAN = 1;
    private static final int ACTION_CONNECT = 2;
    private static final int ACTION_PREVIEW = 3;
    private static final long PREVIEW_TIMEOUT_MS = 12_000L;
    private static final long AUTO_CONNECT_DELAY_MS = 350L;
    private static final long RETURN_FROM_PREVIEW_DELAY_MS = 2_200L;
    private static final long RECONNECT_ON_DISCONNECT_MS = 4_000L;

    private ActivityScannerSettingsBinding binding;
    private AppPrefs prefs;
    private ScannerBleClient scannerClient;
    private AlertDialog scannerDialog;
    private final List<ScannerProtocol.Resolution> resolutions = ScannerProtocol.resolutions();
    private ArrayAdapter<String> scanResolutionAdapter;
    private ArrayAdapter<String> viewResolutionAdapter;
    private ArrayAdapter<String> resolutionPlaceholderAdapter;

    private boolean scannerScanning;
    private boolean scannerConnecting;
    private boolean scannerReady;
    private boolean scannerDisconnectRequested;
    private boolean previewRequested;
    private boolean previewLaunched;
    private boolean waitingPreviewSwitch;
    private boolean pendingPreview;
    private boolean autoConnectAttempt;
    private boolean active;
    private boolean scannerStatusReceived;
    private boolean resolutionChangePending;
    private boolean reconnecting;
    private boolean updatingResolutionSpinners;
    private int reconnectAttempts;
    private int pendingAction = ACTION_NONE;
    private String currentName = "";
    private String currentAddress = "";
    private String scannerDeviceId = "";
    private String scannerBoot = "";
    private String scannerScanResolution = "";
    private String scannerViewResolution = "";
    private ScannerProtocol.Preview pendingPreviewInfo;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable previewTimeout = () -> {
        if (!previewRequested) {
            return;
        }
        previewRequested = false;
        pendingPreview = false;
        toast(getString(R.string.scanner_settings_preview_failed));
        updateUi();
    };
    private final Runnable previewSwitchTimeout = () -> {
        if (waitingPreviewSwitch && active) {
            launchPreviewActivity();
        }
    };
    private final Runnable autoConnectRunnable = this::autoConnectIfPaired;

    private final ActivityResultLauncher<String[]> scannerPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> {
                        if (pendingAction == ACTION_NONE) {
                            return;
                        }
                        if (!hasScannerPermissions()) {
                            pendingAction = ACTION_NONE;
                            toast(getString(R.string.scan_scanner_permission));
                            return;
                        }
                        continueScannerAction(pendingAction);
                    });

    private final ActivityResultLauncher<Intent> scannerBluetoothEnableLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (pendingAction == ACTION_NONE) {
                            return;
                        }
                        if (result.getResultCode() == Activity.RESULT_OK) {
                            continueScannerAction(pendingAction);
                        } else {
                            pendingAction = ACTION_NONE;
                            toast(getString(R.string.scan_scanner_bluetooth_off));
                        }
                    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityScannerSettingsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        prefs = WenShuApp.get().prefs();
        scannerClient = new ScannerBleClient(this, this);

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.scanButton.setOnClickListener(v -> startScannerAction(ACTION_SCAN));
        binding.reconnectButton.setOnClickListener(v -> startScannerAction(ACTION_CONNECT));
        binding.disconnectButton.setOnClickListener(v -> {
            scannerDisconnectRequested = true;
            previewRequested = false;
            pendingPreview = false;
            resolutionChangePending = false;
            reconnecting = false;
            handler.removeCallbacks(autoConnectRunnable);
            hidePreviewProgress();
            if (scannerClient != null) {
                scannerClient.disconnect();
            }
            updateUi();
        });
        binding.previewButton.setOnClickListener(v -> startScannerAction(ACTION_PREVIEW));
        setupResolutionSpinners();

        updateUi();
    }

    private void setupResolutionSpinners() {
        List<String> labels = new ArrayList<>();
        for (ScannerProtocol.Resolution resolution : resolutions) {
            labels.add(resolution.label);
        }
        scanResolutionAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        scanResolutionAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        viewResolutionAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item, labels);
        viewResolutionAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        resolutionPlaceholderAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item);
        resolutionPlaceholderAdapter.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item);
        resolutionPlaceholderAdapter.add(getString(R.string.scanner_settings_resolution_choose));
        binding.scanResolutionSpinner.setAdapter(resolutionPlaceholderAdapter);
        binding.viewResolutionSpinner.setAdapter(resolutionPlaceholderAdapter);
        binding.scanResolutionSpinner.setOnItemSelectedListener(
                new ResolutionSpinnerListener(true));
        binding.viewResolutionSpinner.setOnItemSelectedListener(
                new ResolutionSpinnerListener(false));
        updateResolutionSpinners();
    }

    private final class ResolutionSpinnerListener implements AdapterView.OnItemSelectedListener {
        private final boolean scan;

        private ResolutionSpinnerListener(boolean scan) {
            this.scan = scan;
        }

        @Override
        public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
            onResolutionSelected(scan, position);
        }

        @Override
        public void onNothingSelected(AdapterView<?> parent) {
        }
    }

    private void onResolutionSelected(boolean scan, int position) {
        if (updatingResolutionSpinners || !scannerReady || !scannerStatusReceived
                || resolutionChangePending || previewRequested || waitingPreviewSwitch
                || position < 0 || position >= resolutions.size()) {
            return;
        }
        String current = scan ? scannerScanResolution : scannerViewResolution;
        // 旧固件没有分辨率字段，禁止把占位项当成真实分辨率下发。
        if (resolutionIndex(current) < 0) {
            return;
        }
        ScannerProtocol.Resolution chosen = resolutions.get(position);
        if (chosen.id.equalsIgnoreCase(current)) {
            return;
        }
        if (scan) {
            scannerScanResolution = chosen.id;
        } else {
            scannerViewResolution = chosen.id;
        }
        resolutionChangePending = true;
        if (scannerClient != null) {
            scannerClient.sendCommand(
                    ScannerProtocol.resolutionCommand(scan ? "SCAN" : "VIEW", chosen.id));
        }
        updateUi();
    }

    private int resolutionIndex(String id) {
        if (id == null) {
            return -1;
        }
        for (int i = 0; i < resolutions.size(); i++) {
            if (resolutions.get(i).id.equalsIgnoreCase(id)) {
                return i;
            }
        }
        return -1;
    }

    @Override
    protected void onStart() {
        super.onStart();
        active = true;
        handler.removeCallbacks(autoConnectRunnable);
        final long delay = previewLaunched
                ? RETURN_FROM_PREVIEW_DELAY_MS
                : (reconnecting ? RECONNECT_ON_DISCONNECT_MS : AUTO_CONNECT_DELAY_MS);
        previewLaunched = false;
        handler.postDelayed(autoConnectRunnable, delay);
    }

    @Override
    protected void onStop() {
        active = false;
        handler.removeCallbacks(autoConnectRunnable);
        handler.removeCallbacks(previewTimeout);
        if (!previewLaunched) {
            previewRequested = false;
            pendingPreview = false;
            waitingPreviewSwitch = false;
            pendingPreviewInfo = null;
            handler.removeCallbacks(previewSwitchTimeout);
            hidePreviewProgress();
        }
        if (scannerScanning && scannerClient != null) {
            scannerScanning = false;
            scannerClient.stopScan();
        }
        updateUi();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        dismissScannerDialog();
        if (scannerClient != null) {
            scannerClient.close();
        }
        super.onDestroy();
    }

    private void autoConnectIfPaired() {
        if (!active || isFinishing() || isDestroyed() || scannerReady || scannerConnecting
                || scannerScanning || !prefs.hasPairedScanner() || scannerClient == null
                || !scannerClient.isSupported() || !scannerClient.isEnabled()
                || !hasScannerPermissions()) {
            return;
        }
        currentName = prefs.getScannerName();
        currentAddress = prefs.getScannerAddress();
        autoConnectAttempt = true;
        scannerDisconnectRequested = false;
        connectNow();
    }

    private void scheduleReconnect(long delayMs) {
        if (!active || isFinishing() || isDestroyed() || !prefs.hasPairedScanner()
                || scannerClient == null || !scannerClient.isSupported()
                || !scannerClient.isEnabled() || !hasScannerPermissions()
                || scannerScanning || previewRequested || pendingPreview
                || previewLaunched || waitingPreviewSwitch) {
            return;
        }
        reconnecting = true;
        handler.removeCallbacks(autoConnectRunnable);
        handler.postDelayed(autoConnectRunnable, delayMs);
        updateUi();
    }

    private void startScannerAction(int action) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (scannerClient == null || !scannerClient.isSupported()) {
            toast(getString(R.string.scan_scanner_unsupported));
            return;
        }
        if (action == ACTION_CONNECT || action == ACTION_PREVIEW) {
            if (!prefs.hasPairedScanner()) {
                toast(getString(R.string.scan_scanner_not_found));
                return;
            }
            currentName = prefs.getScannerName();
            currentAddress = prefs.getScannerAddress();
        }
        pendingAction = action;
        if (!hasScannerPermissions()) {
            scannerPermissionLauncher.launch(requiredScannerPermissions());
            return;
        }
        continueScannerAction(action);
    }

    private void continueScannerAction(int action) {
        if (scannerClient == null || !scannerClient.isSupported()) {
            pendingAction = ACTION_NONE;
            toast(getString(R.string.scan_scanner_unsupported));
            return;
        }
        if (!scannerClient.isEnabled()) {
            try {
                scannerBluetoothEnableLauncher.launch(
                        new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            } catch (RuntimeException e) {
                pendingAction = ACTION_NONE;
                toast(getString(R.string.scan_scanner_bluetooth_off));
            }
            return;
        }
        if (action == ACTION_SCAN && Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                && !isLocationServiceEnabled()) {
            pendingAction = ACTION_NONE;
            toast(getString(R.string.scan_scanner_location));
            return;
        }
        executeScannerAction(action);
    }

    private void executeScannerAction(int action) {
        pendingAction = ACTION_NONE;
        if (action == ACTION_SCAN) {
            startScannerScan();
        } else if (action == ACTION_CONNECT) {
            reconnecting = false;
            reconnectAttempts = 0;
            autoConnectAttempt = false;
            handler.removeCallbacks(autoConnectRunnable);
            connectNow();
        } else if (action == ACTION_PREVIEW) {
            if (scannerReady) {
                requestPreview();
            } else {
                pendingPreview = true;
                autoConnectAttempt = false;
                reconnecting = false;
                handler.removeCallbacks(autoConnectRunnable);
                connectNow();
            }
        }
    }

    private void connectNow() {
        if (scannerClient == null || currentAddress == null || currentAddress.isEmpty()) {
            pendingPreview = false;
            toast(getString(R.string.scan_scanner_not_found));
            return;
        }
        dismissScannerDialog();
        scannerScanning = false;
        scannerConnecting = true;
        scannerReady = false;
        scannerDisconnectRequested = false;
        scannerStatusReceived = false;
        resolutionChangePending = false;
        scannerDeviceId = "";
        scannerBoot = "";
        updateUi();
        scannerClient.connect(currentAddress, currentName);
    }

    private void startScannerScan() {
        if (scannerScanning || scannerConnecting || scannerReady || scannerClient == null) {
            return;
        }
        reconnecting = false;
        autoConnectAttempt = false;
        handler.removeCallbacks(autoConnectRunnable);
        scannerScanning = true;
        updateUi();
        scannerClient.scan();
    }

    private void requestPreview() {
        if (scannerClient == null || !scannerReady || resolutionChangePending) {
            return;
        }
        previewRequested = true;
        pendingPreview = false;
        hidePreviewProgress();
        binding.previewProgress.setVisibility(View.VISIBLE);
        binding.previewButton.setEnabled(false);
        updateUi();
        scannerClient.sendCommand(ScannerProtocol.previewCommand());
        handler.removeCallbacks(previewTimeout);
        handler.postDelayed(previewTimeout, PREVIEW_TIMEOUT_MS);
    }

    private void hidePreviewProgress() {
        if (binding == null) {
            return;
        }
        binding.previewProgress.setVisibility(View.GONE);
    }

    private void updateUi() {
        if (binding == null) {
            return;
        }
        boolean paired = prefs.hasPairedScanner();
        String name = currentName == null || currentName.trim().isEmpty()
                ? prefs.getScannerName() : currentName.trim();
        String address = currentAddress == null || currentAddress.trim().isEmpty()
                ? prefs.getScannerAddress() : currentAddress.trim();
        if (name.isEmpty()) {
            name = address;
        }

        if (reconnecting) {
            binding.scannerStatus.setText(R.string.scanner_settings_reconnecting);
        } else if (resolutionChangePending) {
            binding.scannerStatus.setText(R.string.scanner_settings_scan_mode_switching);
        } else if (scannerScanning) {
            binding.scannerStatus.setText(R.string.scanner_settings_scanning);
        } else if (scannerConnecting) {
            binding.scannerStatus.setText(getString(R.string.scanner_settings_connecting, name));
        } else if (scannerReady) {
            binding.scannerStatus.setText(getString(R.string.scanner_settings_connected, name));
        } else if (paired) {
            binding.scannerStatus.setText(getString(R.string.scanner_settings_paired, name));
        } else {
            binding.scannerStatus.setText(R.string.scanner_settings_unpaired);
        }

        if (!address.isEmpty()) {
            binding.scannerDetail.setText(getString(R.string.scanner_settings_device_detail, address));
        } else {
            binding.scannerDetail.setText("");
        }

        binding.scanButton.setVisibility(
                (!scannerReady && !scannerConnecting && !scannerScanning
                        && !previewRequested && !waitingPreviewSwitch)
                        ? View.VISIBLE : View.GONE);
        binding.reconnectButton.setVisibility(
                (paired && !scannerReady && !scannerConnecting && !scannerScanning
                        && !previewRequested && !waitingPreviewSwitch)
                        ? View.VISIBLE : View.GONE);
        binding.disconnectButton.setVisibility(
                (scannerReady || scannerConnecting || scannerScanning)
                        ? View.VISIBLE : View.GONE);
        binding.previewButton.setVisibility(
                paired ? View.VISIBLE : View.GONE);
        binding.previewButton.setEnabled(paired && scannerReady && !previewRequested
                && !previewLaunched && !waitingPreviewSwitch && !scannerScanning
                && !scannerConnecting && !resolutionChangePending && !reconnecting);
        binding.previewProgress.setVisibility(
                (previewRequested || waitingPreviewSwitch)
                        ? View.VISIBLE : View.GONE);
        updateResolutionSpinners();
    }

    private void updateResolutionSpinners() {
        if (binding == null) {
            return;
        }
        final boolean known = scannerStatusReceived
                && resolutionIndex(scannerScanResolution) >= 0
                && resolutionIndex(scannerViewResolution) >= 0;
        final String placeholder = (!scannerReady || !scannerStatusReceived)
                ? getString(R.string.scanner_settings_resolution_choose)
                : getString(R.string.scanner_settings_resolution_unavailable);
        if (resolutionPlaceholderAdapter.getCount() == 0
                || !placeholder.contentEquals(resolutionPlaceholderAdapter.getItem(0))) {
            resolutionPlaceholderAdapter.clear();
            resolutionPlaceholderAdapter.add(placeholder);
            resolutionPlaceholderAdapter.notifyDataSetChanged();
        }
        updatingResolutionSpinners = true;
        if (known) {
            if (binding.scanResolutionSpinner.getAdapter() != scanResolutionAdapter) {
                binding.scanResolutionSpinner.setAdapter(scanResolutionAdapter);
            }
            if (binding.viewResolutionSpinner.getAdapter() != viewResolutionAdapter) {
                binding.viewResolutionSpinner.setAdapter(viewResolutionAdapter);
            }
            final int scanIndex = resolutionIndex(scannerScanResolution);
            final int viewIndex = resolutionIndex(scannerViewResolution);
            if (binding.scanResolutionSpinner.getSelectedItemPosition() != scanIndex) {
                binding.scanResolutionSpinner.setSelection(scanIndex, false);
            }
            if (binding.viewResolutionSpinner.getSelectedItemPosition() != viewIndex) {
                binding.viewResolutionSpinner.setSelection(viewIndex, false);
            }
        } else {
            if (binding.scanResolutionSpinner.getAdapter() != resolutionPlaceholderAdapter) {
                binding.scanResolutionSpinner.setAdapter(resolutionPlaceholderAdapter);
            }
            if (binding.viewResolutionSpinner.getAdapter() != resolutionPlaceholderAdapter) {
                binding.viewResolutionSpinner.setAdapter(resolutionPlaceholderAdapter);
            }
        }
        updatingResolutionSpinners = false;
        final boolean enabled = scannerReady && known && !resolutionChangePending
                && !previewRequested && !waitingPreviewSwitch && !reconnecting;
        binding.scanResolutionSpinner.setEnabled(enabled);
        binding.viewResolutionSpinner.setEnabled(enabled);
    }

    private void showScannerPicker(List<ScannerBleClient.DiscoveredScanner> scanners) {
        if (scanners == null || scanners.isEmpty() || isFinishing() || isDestroyed()) {
            return;
        }
        dismissScannerDialog();
        String[] labels = new String[scanners.size()];
        for (int i = 0; i < scanners.size(); i++) {
            ScannerBleClient.DiscoveredScanner scanner = scanners.get(i);
            labels[i] = getString(R.string.scan_scanner_option, scanner.displayName(),
                    scanner.address, scanner.rssi);
        }
        final int[] selected = {0};
        scannerDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.scan_scanner_pick_title)
                .setSingleChoiceItems(labels, 0, (dialog, which) -> selected[0] = which)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.scan_scanner_connect, (dialog, which) -> {
                    int index = selected[0];
                    if (index >= 0 && index < scanners.size()) {
                        connectTo(scanners.get(index));
                    }
                })
                .create();
        scannerDialog.show();
    }

    private void connectTo(ScannerBleClient.DiscoveredScanner scanner) {
        dismissScannerDialog();
        currentName = scanner.displayName();
        currentAddress = scanner.address;
        autoConnectAttempt = false;
        reconnecting = false;
        reconnectAttempts = 0;
        handler.removeCallbacks(autoConnectRunnable);
        scannerScanning = false;
        scannerConnecting = true;
        scannerReady = false;
        scannerDisconnectRequested = false;
        scannerStatusReceived = false;
        updateUi();
        if (scannerClient != null) {
            scannerClient.connect(scanner);
        }
    }

    private void dismissScannerDialog() {
        if (scannerDialog != null) {
            if (scannerDialog.isShowing()) {
                scannerDialog.dismiss();
            }
            scannerDialog = null;
        }
    }

    private static String[] requiredScannerPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new String[]{
                    Manifest.permission.BLUETOOTH_SCAN,
                    Manifest.permission.BLUETOOTH_CONNECT
            };
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private boolean hasScannerPermissions() {
        for (String permission : requiredScannerPermissions()) {
            if (ContextCompat.checkSelfPermission(this, permission)
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    private boolean isLocationServiceEnabled() {
        LocationManager manager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        return manager != null && manager.isLocationEnabled();
    }

    @Override
    public void onScanFinished(List<ScannerBleClient.DiscoveredScanner> scanners) {
        if (!active || isFinishing() || isDestroyed()) {
            scannerScanning = false;
            return;
        }
        scannerScanning = false;
        updateUi();
        if (scanners == null || scanners.isEmpty()) {
            toast(getString(R.string.scan_scanner_not_found));
            return;
        }
        showScannerPicker(scanners);
    }

    @Override
    public void onConnectionStateChanged(ScannerBleClient.State state, String name,
                                         String address) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (name != null && !name.isEmpty()) {
            currentName = name;
        }
        if (address != null && !address.isEmpty()) {
            currentAddress = address;
        }
        if (state == ScannerBleClient.State.CONNECTING) {
            scannerConnecting = true;
            scannerReady = false;
            scannerStatusReceived = false;
            updateUi();
            return;
        }
        if (state == ScannerBleClient.State.READY) {
            handler.removeCallbacks(autoConnectRunnable);
            scannerConnecting = false;
            scannerReady = true;
            autoConnectAttempt = false;
            reconnecting = false;
            reconnectAttempts = 0;
            scannerDisconnectRequested = false;
            scannerStatusReceived = false;
            resolutionChangePending = false;
            if (!currentAddress.isEmpty()) {
                prefs.setScannerPairing(currentAddress, currentName);
            }
            updateUi();
            if (pendingPreview) {
                pendingPreview = false;
                handler.postDelayed(this::requestPreview, 180L);
            }
            return;
        }
        final boolean intentional = scannerDisconnectRequested || previewRequested
                || pendingPreview || previewLaunched || waitingPreviewSwitch;
        final boolean wasReady = scannerReady;
        scannerConnecting = false;
        scannerReady = false;
        scannerStatusReceived = false;
        resolutionChangePending = false;
        if (pendingPreview) {
            pendingPreview = false;
            toast(getString(R.string.scanner_settings_preview_failed));
        }
        scannerDisconnectRequested = false;
        autoConnectAttempt = false;
        updateUi();
        if (waitingPreviewSwitch && pendingPreviewInfo != null && active) {
            launchPreviewActivity();
        }
        if (wasReady && !intentional && active) {
            reconnectAttempts = 0;
            scheduleReconnect(RECONNECT_ON_DISCONNECT_MS);
        }
    }

    @Override
    public void onStatus(ScannerProtocol.Status status) {
        if (status == null) {
            return;
        }
        scannerDeviceId = status.deviceId;
        scannerBoot = status.boot;
        scannerScanResolution = status.scanResolution;
        scannerViewResolution = status.viewResolution;
        scannerStatusReceived = true;
        resolutionChangePending = false;
        reconnecting = false;
        updateUi();
    }

    @Override
    public void onResolutionChanged(ScannerProtocol.ResolutionState state) {
        if (state == null) {
            return;
        }
        if (!state.scanResolution.isEmpty()) {
            scannerScanResolution = state.scanResolution;
        }
        if (!state.viewResolution.isEmpty()) {
            scannerViewResolution = state.viewResolution;
        }
        resolutionChangePending = false;
        updateUi();
    }

    @Override
    public void onEvent(ScannerProtocol.Event event) {
        // 扫码页负责处理扫码事件，设置页不重复入账。
    }

    @Override
    public void onEventBatch(ScannerProtocol.Events events) {
        // 扫码页负责处理扫码事件，设置页不重复入账。
    }

    @Override
    public void onPreviewInfo(ScannerProtocol.Preview preview) {
        if (isFinishing() || isDestroyed() || !active || preview == null) {
            return;
        }
        handler.removeCallbacks(previewTimeout);
        previewRequested = false;
        pendingPreview = false;
        if (preview.ssid == null || preview.ssid.trim().isEmpty()) {
            toast(getString(R.string.scanner_settings_preview_failed));
            updateUi();
            return;
        }
        pendingPreviewInfo = preview;
        waitingPreviewSwitch = true;
        handler.removeCallbacks(previewSwitchTimeout);
        handler.postDelayed(previewSwitchTimeout, 5_000L);
        updateUi();
    }

    private void launchPreviewActivity() {
        if (pendingPreviewInfo == null || previewLaunched || isFinishing() || isDestroyed()) {
            return;
        }
        ScannerProtocol.Preview preview = pendingPreviewInfo;
        pendingPreviewInfo = null;
        waitingPreviewSwitch = false;
        handler.removeCallbacks(previewSwitchTimeout);
        previewLaunched = true;
        hidePreviewProgress();
        updateUi();

        Intent intent = new Intent(this, ScannerPreviewActivity.class);
        intent.putExtra(ScannerPreviewActivity.EXTRA_SSID, preview.ssid);
        intent.putExtra(ScannerPreviewActivity.EXTRA_PASSWORD, preview.password);
        intent.putExtra(ScannerPreviewActivity.EXTRA_URL,
                preview.url == null || preview.url.isEmpty()
                        ? "http://192.168.4.1/" : preview.url);
        startActivity(intent);
    }

    @Override
    public void onError(String message) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        boolean quiet = autoConnectAttempt;
        autoConnectAttempt = false;
        resolutionChangePending = false;
        if (previewRequested || pendingPreview) {
            handler.removeCallbacks(previewTimeout);
            previewRequested = false;
            pendingPreview = false;
            hidePreviewProgress();
            updateUi();
            toast(getString(R.string.scanner_settings_preview_failed));
            return;
        }
        if (!active) {
            updateUi();
            return;
        }
        if (quiet || reconnecting) {
            reconnectAttempts++;
            long delay = Math.min(2_000L + 1_000L * reconnectAttempts, 8_000L);
            scheduleReconnect(delay);
            return;
        }
        updateUi();
        String text = message == null || message.trim().isEmpty()
                ? getString(R.string.scan_scanner_connect_failed) : message;
        toast(getString(R.string.scan_scanner_error, text));
    }
}
