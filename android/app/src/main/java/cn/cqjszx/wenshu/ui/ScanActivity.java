package cn.cqjszx.wenshu.ui;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.RectF;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Size;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.camera.core.Camera;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.FocusMeteringAction;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.camera.core.MeteringPoint;
import androidx.core.content.ContextCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.recyclerview.widget.DefaultItemAnimator;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.crypto.InvalidQrException;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.databinding.ActivityScanBinding;
import cn.cqjszx.wenshu.scan.BarcodeAnalyzer;
import cn.cqjszx.wenshu.scan.ScanOverlayView;
import cn.cqjszx.wenshu.scan.ScanProcessor;
import cn.cqjszx.wenshu.scan.scanner.ScannerBleClient;
import cn.cqjszx.wenshu.scan.scanner.ScannerProtocol;
import cn.cqjszx.wenshu.ui.adapter.RecentScanAdapter;
import cn.cqjszx.wenshu.util.AutoSync;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.ScanFeedback;

/**
 * 连续扫码页：相机预览 + ML Kit 识别 + 去重解密 + 实时计数。
 */
public class ScanActivity extends BaseActivity implements BarcodeAnalyzer.Listener,
        ScanProcessor.Listener, ScannerBleClient.Listener {

    public static final String EXTRA_HOMEWORK_ID = "extra_homework_id";
    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";
    public static final String EXTRA_HOMEWORK_TITLE = "extra_homework_title";
    public static final String EXTRA_MACHINE_ONLY = "extra_machine_only";

    private static final long BOX_LINGER_MS = 700L;
    private static final long CROSS_CLASS_BANNER_MS = 4_000L;
    private static final long SCANNER_BATCH_TIMEOUT_MS = 8_000L;
    private static final long BLE_VIEW_OPEN_TIMEOUT_MS = 15_000L;
    private static final long BLE_VIEW_NEXT_INTERVAL_MS = 3_000L;

    private ActivityScanBinding binding;
    private AppRepository repository;
    private AppPrefs prefs;
    private ScanProcessor processor;
    private BarcodeAnalyzer analyzer;
    private ScanFeedback feedback;
    private RecentScanAdapter recentAdapter;
    private ExecutorService cameraExecutor;
    private ScannerBleClient scannerClient;
    private AlertDialog scannerDialog;
    private boolean scannerScanning;
    private boolean scannerConnecting;
    private boolean scannerReady;
    private boolean scannerAutoConnect;
    private boolean scannerDisconnectRequested;
    private String scannerName = "";
    private String scannerAddress = "";
    private String scannerDeviceId;
    private String scannerBoot;
    private String scannerViewResolution = "";
    private long scannerCursor;
    private boolean scannerStatusReceived;
    private boolean scannerCatchUpActive;
    private boolean scannerBatchInFlight;
    private boolean scannerPageActive;
    private boolean scannerReconnecting;
    private int scannerReconnectAttempts;
    private boolean bleViewActive;
    private boolean bleViewRequested;
    private boolean bleViewHasFrame;
    private boolean bleViewAutoResume;
    private long bleViewLastSeq = -1L;
    private int bleViewFrameWidth;
    private int bleViewFrameHeight;
    private final List<ScannerProtocol.Event> pendingScannerEvents = new ArrayList<>();
    private final Runnable scannerReconnectRunnable = this::autoConnectScanner;
    private final Handler overlayHandler = new Handler(Looper.getMainLooper());
    private final Runnable clearBoxes = () -> binding.overlay.clearDetections();
    private final Runnable hideBanner = () -> {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.scanBanner.animate().cancel();
        binding.scanBanner.animate().alpha(0f).setDuration(180)
                .withEndAction(() -> {
                    if (!isFinishing() && !isDestroyed()) {
                        binding.scanBanner.setVisibility(View.GONE);
                    }
                })
                .start();
    };
    private final Runnable refreshCountsTask = this::refreshCounts;
    private final Runnable scannerBatchTimeout = () -> {
        if (!scannerBatchInFlight) {
            return;
        }
        scannerBatchInFlight = false;
        if (scannerReady) {
            requestScannerEvents();
        }
    };
    private final Runnable bleViewTimeout = () -> {
        if (!bleViewRequested || bleViewActive || isFinishing() || isDestroyed()) {
            return;
        }
        if (scannerClient != null) {
            scannerClient.sendCommand(ScannerProtocol.bleViewCommand(false));
        }
        bleViewAutoResume = false;
        resetBleView(true);
    };
    private final Runnable bleViewRetry = new Runnable() {
        @Override
        public void run() {
            if (!bleViewActive || !scannerPageActive || isFinishing() || isDestroyed()) {
                return;
            }
            if (scannerClient != null) {
                scannerClient.sendCommand(ScannerProtocol.bleViewNextCommand());
            }
            overlayHandler.removeCallbacks(this);
            overlayHandler.postDelayed(this, BLE_VIEW_NEXT_INTERVAL_MS);
        }
    };

    private ProcessCameraProvider cameraProvider;
    private Camera camera;
    private boolean torchEnabled;
    private boolean machineOnly;
    private long homeworkId;
    private long classId;
    private String className;
    private String homeworkTitle;
    private int submittedCount;
    private int totalStudents;
    private long homeworkCreatedAt;

    private final ActivityResultLauncher<String> permissionLauncher = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(),
            granted -> {
                if (granted) {
                    setupCamera();
                } else {
                    toast(getString(R.string.scan_camera_permission));
                    finish();
                }
            });

    private final ActivityResultLauncher<String[]> scannerPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> {
                        if (hasScannerPermissions()) {
                            prepareBluetoothScan();
                        } else {
                            toast(getString(R.string.scan_scanner_permission));
                        }
                    });

    private final ActivityResultLauncher<Intent> scannerBluetoothEnableLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(),
                    result -> {
                        if (result.getResultCode() == Activity.RESULT_OK) {
                            startScannerScan();
                        } else {
                            toast(getString(R.string.scan_scanner_bluetooth_off));
                        }
                    });

    private final ScanProcessor.Listener scannerBatchListener = new ScanProcessor.Listener() {
        @Override
        public void onRecorded(Student student) {
            showRecorded(student, true);
        }

        @Override
        public void onAlreadyRecorded(Student student) {
            showAlreadyRecorded(student, true);
        }

        @Override
        public void onUnknownStudent(String studentNo) {
            showUnknownStudent(studentNo, true);
        }

        @Override
        public void onInvalidQr(InvalidQrException error) {
            showInvalidQr(error, true);
        }

        @Override
        public void onOtherClass(String otherClassName, String studentNo) {
            showCrossClassBanner(otherClassName, studentNo);
        }

        @Override
        public void onIgnored() {
            // 后台补传的去重命中不需要提示。
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowInsetsControllerCompat controller = WindowCompat.getInsetsController(
                getWindow(), getWindow().getDecorView());
        controller.setAppearanceLightStatusBars(false);
        controller.setAppearanceLightNavigationBars(false);

        binding = ActivityScanBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        homeworkId = getIntent().getLongExtra(EXTRA_HOMEWORK_ID, -1L);
        classId = getIntent().getLongExtra(EXTRA_CLASS_ID, -1L);
        className = getIntent().getStringExtra(EXTRA_CLASS_NAME);
        homeworkTitle = getIntent().getStringExtra(EXTRA_HOMEWORK_TITLE);
        machineOnly = getIntent().getBooleanExtra(EXTRA_MACHINE_ONLY, false);

        repository = WenShuApp.get().repository();
        processor = new ScanProcessor(WenShuApp.get().qrCrypto(), repository, homeworkId, classId);
        prefs = WenShuApp.get().prefs();
        scannerClient = new ScannerBleClient(this, this);
        feedback = new ScanFeedback(this, prefs.isScanSoundEnabled(),
                prefs.isScanVibrationEnabled());
        recentAdapter = new RecentScanAdapter();

        binding.scanTitle.setText(homeworkTitle == null
                ? getString(R.string.scan_title) : homeworkTitle);
        binding.recentList.setLayoutManager(new LinearLayoutManager(this,
                LinearLayoutManager.HORIZONTAL, false));
        DefaultItemAnimator itemAnimator = new DefaultItemAnimator();
        itemAnimator.setAddDuration(220);
        itemAnimator.setChangeDuration(180);
        binding.recentList.setItemAnimator(itemAnimator);
        binding.recentList.setAdapter(recentAdapter);
        binding.closeButton.setOnClickListener(v -> finish());
        binding.finishButton.setOnClickListener(v -> showSummaryAndFinish());
        binding.torchButton.setOnClickListener(v -> toggleTorch());
        binding.manualButton.setOnClickListener(v -> openManualEntry());
        binding.scannerButton.setOnClickListener(v -> onScannerButtonClick());
        binding.bleViewButton.setOnClickListener(v -> onBleViewButtonClick());
        updateScannerButton();
        binding.previewView.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                focusAt(event.getX(), event.getY());
            }
            return true;
        });

        if (machineOnly) {
            binding.previewView.setVisibility(View.GONE);
            binding.overlay.setVisibility(View.GONE);
            binding.torchButton.setVisibility(View.GONE);
            binding.scannerButton.setVisibility(View.VISIBLE);
            binding.bleViewButton.setVisibility(View.VISIBLE);
            binding.scanHint.setText(R.string.scan_machine_hint);
        } else if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            setupCamera();
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA);
        }
        refreshCounts();
    }

    @Override
    protected void onStart() {
        super.onStart();
        scannerPageActive = true;
        if (scannerClient == null) {
            scannerClient = new ScannerBleClient(this, this);
        }
        autoConnectScanner();
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshCounts();
        // onPause 会解绑相机，回到前台时重新绑定
        if (cameraProvider != null && analyzer != null) {
            bindUseCases();
        }
    }

    @Override
    protected void onStop() {
        scannerPageActive = false;
        overlayHandler.removeCallbacks(scannerReconnectRunnable);
        overlayHandler.removeCallbacks(bleViewTimeout);
        overlayHandler.removeCallbacks(bleViewRetry);
        scannerReconnecting = false;
        bleViewAutoResume = false;
        if ((bleViewRequested || bleViewActive) && scannerClient != null) {
            scannerClient.sendCommand(ScannerProtocol.bleViewCommand(false));
        }
        resetBleView(false);
        disconnectScannerOnStop();
        super.onStop();
    }

    /** 回到扫码页时自动连接已配对扫码机，扫码页关闭期间扫码机继续本地缓存。 */
    private void autoConnectScanner() {
        if (!scannerPageActive || scannerClient == null || !scannerClient.isSupported()
                || !scannerClient.isEnabled() || scannerReady || scannerConnecting
                || scannerScanning) {
            return;
        }
        String address = prefs.getScannerAddress();
        if (address.isEmpty() || !hasScannerPermissions()) {
            return;
        }
        scannerName = prefs.getScannerName();
        scannerAddress = address;
        scannerConnecting = true;
        scannerReady = false;
        scannerScanning = false;
        scannerAutoConnect = true;
        scannerDisconnectRequested = false;
        resetScannerSession();
        updateScannerButton();
        scannerClient.connect(scannerAddress, scannerName);
    }

    private void disconnectScannerOnStop() {
        if (scannerClient != null) {
            // 关闭连接并丢弃旧回调，避免快速返回时旧连接状态覆盖新连接。
            scannerClient.close();
            scannerClient = null;
        }
        scannerScanning = false;
        scannerConnecting = false;
        scannerReady = false;
        scannerAutoConnect = false;
        scannerDisconnectRequested = false;
        scannerReconnecting = false;
        scannerReconnectAttempts = 0;
        resetScannerSession();
        updateScannerButton();
    }

    private void scheduleScannerReconnect() {
        if (!scannerPageActive || isFinishing() || isDestroyed() || scannerClient == null
                || !scannerClient.isSupported() || !scannerClient.isEnabled()
                || !hasScannerPermissions() || scannerReady || scannerScanning
                || scannerAddress == null || scannerAddress.isEmpty()) {
            return;
        }
        scannerReconnecting = true;
        scannerReconnectAttempts++;
        final long delay = Math.min(2_000L + 1_000L * scannerReconnectAttempts, 8_000L);
        overlayHandler.removeCallbacks(scannerReconnectRunnable);
        overlayHandler.postDelayed(scannerReconnectRunnable, delay);
        updateScannerButton();
    }

    private void cancelScannerReconnect() {
        overlayHandler.removeCallbacks(scannerReconnectRunnable);
        scannerReconnecting = false;
        scannerReconnectAttempts = 0;
    }

    private void setupCamera() {
        cameraExecutor = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "wenshu-camera");
            thread.setDaemon(true);
            return thread;
        });
        final ListenableFuture<ProcessCameraProvider> future =
                ProcessCameraProvider.getInstance(this);
        future.addListener(() -> {
            try {
                cameraProvider = future.get();
            } catch (Exception e) {
                toast(getString(R.string.scan_camera_error, String.valueOf(e.getMessage())));
                finish();
                return;
            }
            bindUseCases();
        }, ContextCompat.getMainExecutor(this));
    }

    private void bindUseCases() {
        try {
            Preview preview = new Preview.Builder().build();
            preview.setSurfaceProvider(binding.previewView.getSurfaceProvider());

            ImageAnalysis imageAnalysis = new ImageAnalysis.Builder()
                    .setTargetResolution(new Size(1920, 1080))
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_YUV_420_888)
                    .build();
            analyzer = new BarcodeAnalyzer(this);
            imageAnalysis.setAnalyzer(cameraExecutor, analyzer);

            cameraProvider.unbindAll();
            camera = cameraProvider.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA,
                    preview, imageAnalysis);
        } catch (RuntimeException e) {
            toast(getString(R.string.scan_camera_error, String.valueOf(e.getMessage())));
            finish();
        }
    }

    /** 全屏识别：一帧里的每个二维码都处理，同帧相同的原文只处理一次。 */
    @Override
    public void onBarcodes(List<BarcodeAnalyzer.Detection> detections, float imageAspect) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            overlayHandler.removeCallbacks(clearBoxes);
            if (detections.isEmpty()) {
                overlayHandler.postDelayed(clearBoxes, BOX_LINGER_MS);
                return;
            }
            List<RectF> boxes = new ArrayList<>(detections.size());
            Set<String> unique = new HashSet<>();
            for (BarcodeAnalyzer.Detection detection : detections) {
                boxes.add(detection.box);
                if (unique.add(detection.rawValue)) {
                    processor.handle(detection.rawValue, this);
                }
            }
            binding.overlay.setDetections(boxes, imageAspect);
        });
    }

    private void refreshCountsSoon() {
        overlayHandler.removeCallbacks(refreshCountsTask);
        overlayHandler.postDelayed(refreshCountsTask, 250);
    }

    @Override
    public void onRecorded(Student student) {
        showRecorded(student, false);
    }

    private void showRecorded(Student student, boolean quiet) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(getString(R.string.scan_success, student.name));
        binding.lastScanMessage.setText(student.studentNo);
        if (!quiet) {
            pulseResult(binding.lastScanName);
            binding.overlay.flash(true);
            feedback.success();
        }
        recentAdapter.push(new RecentScanAdapter.Entry(student.name, System.currentTimeMillis()));
        refreshCountsSoon();
    }

    @Override
    public void onAlreadyRecorded(Student student) {
        showAlreadyRecorded(student, false);
    }

    private void showAlreadyRecorded(Student student, boolean quiet) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(student.name);
        binding.lastScanMessage.setText(getString(R.string.scan_duplicate, student.name));
        if (!quiet) {
            feedback.duplicate();
        }
    }

    @Override
    public void onOtherClass(String otherClassName, String studentNo) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        showCrossClassBanner(otherClassName, studentNo);
    }

    /** 新记录出现时让名字弹一下：缩放 + 回弹，配合覆盖层闪光更容易捕捉最新一条。 */
    private void pulseResult(View name) {
        name.animate().cancel();
        name.setScaleX(0.94f);
        name.setScaleY(0.94f);
        name.setAlpha(0.55f);
        name.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(240)
                .setInterpolator(new OvershootInterpolator(1.4f))
                .start();
    }

    @Override
    public void onUnknownStudent(String studentNo) {
        showUnknownStudent(studentNo, false);
    }

    private void showUnknownStudent(String studentNo, boolean quiet) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(getString(R.string.scan_unknown_student, studentNo));
        binding.lastScanMessage.setText("");
        if (!quiet) {
            binding.overlay.flash(false);
            feedback.error();
        }
    }

    @Override
    public void onInvalidQr(InvalidQrException error) {
        showInvalidQr(error, false);
    }

    private void showInvalidQr(InvalidQrException error, boolean quiet) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(getString(R.string.scan_invalid_qr));
        binding.lastScanMessage.setText(error.getMessage());
        if (!quiet) {
            binding.overlay.flash(false);
            feedback.error();
        }
    }

    @Override
    public void onIgnored() {
        // 去重窗口内的重复帧，静默处理
    }

    private void onScannerButtonClick() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (scannerReady) {
            showScannerConnectedDialog();
            return;
        }
        if (scannerScanning || scannerConnecting) {
            return;
        }
        cancelScannerReconnect();
        if (scannerClient == null || !scannerClient.isSupported()) {
            toast(getString(R.string.scan_scanner_unsupported));
            return;
        }
        List<String> missing = new ArrayList<>();
        for (String permission : requiredScannerPermissions()) {
            if (ContextCompat.checkSelfPermission(this, permission)
                    != PackageManager.PERMISSION_GRANTED) {
                missing.add(permission);
            }
        }
        if (!missing.isEmpty()) {
            scannerPermissionLauncher.launch(missing.toArray(new String[0]));
            return;
        }
        prepareBluetoothScan();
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

    private void prepareBluetoothScan() {
        if (scannerClient == null || !scannerClient.isSupported()) {
            toast(getString(R.string.scan_scanner_unsupported));
            return;
        }
        if (!scannerClient.isEnabled()) {
            try {
                scannerBluetoothEnableLauncher.launch(
                        new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE));
            } catch (RuntimeException e) {
                toast(getString(R.string.scan_scanner_bluetooth_off));
            }
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && !isLocationServiceEnabled()) {
            toast(getString(R.string.scan_scanner_location));
            return;
        }
        startScannerScan();
    }

    private boolean isLocationServiceEnabled() {
        LocationManager manager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        return manager != null && manager.isLocationEnabled();
    }

    private void startScannerScan() {
        if (scannerScanning || scannerConnecting || scannerReady
                || scannerClient == null || !scannerClient.isSupported()) {
            return;
        }
        cancelScannerReconnect();
        scannerScanning = true;
        updateScannerButton();
        scannerClient.scan();
    }

    private void updateScannerButton() {
        if (binding == null) {
            return;
        }
        int label;
        if (scannerScanning) {
            label = R.string.scan_scanner_searching;
        } else if (scannerConnecting) {
            label = R.string.scan_scanner_connecting;
        } else if (scannerReconnecting) {
            label = R.string.scan_scanner_reconnecting;
        } else if (scannerReady) {
            label = R.string.scan_scanner_connected;
        } else {
            label = R.string.scan_scanner_connect;
        }
        binding.scannerButton.setText(label);
        updateBleViewUi();
    }

    private void onBleViewButtonClick() {
        if (!machineOnly || !scannerReady || !scannerStatusReceived || scannerClient == null) {
            return;
        }
        if (bleViewRequested || bleViewActive) {
            bleViewAutoResume = false;
            scannerClient.sendCommand(ScannerProtocol.bleViewCommand(false));
            resetBleView(false);
            return;
        }
        startBleViewRequest();
    }

    private void startBleViewRequest() {
        if (!machineOnly || !scannerReady || !scannerStatusReceived || scannerClient == null) {
            return;
        }
        if ("UXGA".equalsIgnoreCase(scannerViewResolution)) {
            toast(getString(R.string.scan_machine_view_uxga));
            return;
        }
        bleViewAutoResume = false;
        bleViewRequested = true;
        bleViewActive = false;
        bleViewHasFrame = false;
        bleViewLastSeq = -1L;
        bleViewFrameWidth = 0;
        bleViewFrameHeight = 0;
        overlayHandler.removeCallbacks(bleViewTimeout);
        overlayHandler.removeCallbacks(bleViewRetry);
        overlayHandler.postDelayed(bleViewTimeout, BLE_VIEW_OPEN_TIMEOUT_MS);
        scannerClient.sendCommand(ScannerProtocol.bleViewCommand(true));
        updateScannerButton();
    }

    private void requestNextBleViewFrame() {
        if (!bleViewActive || scannerClient == null) {
            return;
        }
        scannerClient.sendCommand(ScannerProtocol.bleViewNextCommand());
        resetBleViewRetryTimer();
    }

    private void resetBleViewRetryTimer() {
        overlayHandler.removeCallbacks(bleViewRetry);
        if (bleViewActive) {
            overlayHandler.postDelayed(bleViewRetry, BLE_VIEW_NEXT_INTERVAL_MS);
        }
    }

    private void updateBleViewUi() {
        if (binding == null) {
            return;
        }
        if (!machineOnly) {
            binding.bleViewButton.setVisibility(View.GONE);
            binding.bleViewImage.setVisibility(View.GONE);
            return;
        }
        binding.bleViewButton.setVisibility(View.VISIBLE);
        binding.bleViewButton.setEnabled(scannerReady && scannerStatusReceived);
        binding.bleViewButton.setText((bleViewRequested || bleViewActive)
                ? R.string.scan_machine_view_close : R.string.scan_machine_view);
        binding.bleViewImage.setVisibility(
                (bleViewRequested || bleViewActive) ? View.VISIBLE : View.GONE);
        if (bleViewRequested && !bleViewActive) {
            binding.scanHint.setText(R.string.scan_machine_view_waiting);
        } else if (bleViewActive && !bleViewHasFrame) {
            binding.scanHint.setText(R.string.scan_machine_view_waiting_frame);
        } else if (bleViewActive) {
            final int width = bleViewFrameWidth;
            final int height = bleViewFrameHeight;
            if (width > 0 && height > 0) {
                binding.scanHint.setText(
                        getString(R.string.scan_machine_view_hint, width, height));
            } else {
                binding.scanHint.setText(R.string.scan_machine_view_waiting_frame);
            }
        } else {
            binding.scanHint.setText(R.string.scan_machine_hint);
        }
    }

    private void resetBleView(boolean showFailure) {
        overlayHandler.removeCallbacks(bleViewTimeout);
        overlayHandler.removeCallbacks(bleViewRetry);
        bleViewActive = false;
        bleViewRequested = false;
        bleViewHasFrame = false;
        bleViewLastSeq = -1L;
        bleViewFrameWidth = 0;
        bleViewFrameHeight = 0;
        if (binding != null) {
            binding.bleViewImage.setImageDrawable(null);
            binding.bleViewImage.setVisibility(View.GONE);
            if (machineOnly) {
                binding.scanHint.setText(R.string.scan_machine_hint);
            }
            updateScannerButton();
        }
        if (showFailure && !isFinishing() && !isDestroyed()) {
            toast(getString(R.string.scan_machine_view_failed));
        }
    }

    private void connectToScanner(ScannerBleClient.DiscoveredScanner scanner) {
        dismissScannerDialog();
        cancelScannerReconnect();
        scannerDisconnectRequested = false;
        scannerScanning = false;
        scannerConnecting = true;
        scannerReady = false;
        scannerAutoConnect = false;
        scannerName = scanner.displayName();
        scannerAddress = scanner.address;
        resetScannerSession();
        updateScannerButton();
        if (scannerClient != null) {
            scannerClient.connect(scanner);
        }
    }

    private void resetScannerSession() {
        overlayHandler.removeCallbacks(scannerBatchTimeout);
        scannerDeviceId = null;
        scannerBoot = null;
        scannerCursor = 0L;
        scannerViewResolution = "";
        scannerStatusReceived = false;
        scannerCatchUpActive = false;
        scannerBatchInFlight = false;
        pendingScannerEvents.clear();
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
                        connectToScanner(scanners.get(index));
                    }
                })
                .create();
        scannerDialog.show();
    }

    private void dismissScannerDialog() {
        if (scannerDialog != null) {
            if (scannerDialog.isShowing()) {
                scannerDialog.dismiss();
            }
            scannerDialog = null;
        }
    }

    private void showScannerConnectedDialog() {
        dismissScannerDialog();
        String name = scannerName == null || scannerName.trim().isEmpty()
                ? getString(R.string.scan_scanner_connect) : scannerName;
        String deviceId = scannerDeviceId == null ? "—" : scannerDeviceId;
        String boot = scannerBoot == null ? "—" : scannerBoot;
        scannerDialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.scan_scanner_connected)
                .setMessage(getString(R.string.scan_scanner_connected_info, name, deviceId, boot,
                        scannerCursor))
                .setPositiveButton(R.string.scan_scanner_disconnect, (dialog, which) -> {
                    scannerDisconnectRequested = true;
                    bleViewAutoResume = false;
                    cancelScannerReconnect();
                    if (scannerClient != null) {
                        scannerClient.disconnect();
                    }
                })
                .setNegativeButton(R.string.action_close, null)
                .create();
        scannerDialog.show();
    }

    @Override
    public void onScanFinished(List<ScannerBleClient.DiscoveredScanner> scanners) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        scannerScanning = false;
        updateScannerButton();
        if (scanners == null || scanners.isEmpty()) {
            toast(getString(R.string.scan_scanner_not_found));
            return;
        }
        showScannerPicker(scanners);
    }

    @Override
    public void onConnectionStateChanged(ScannerBleClient.State state, String name, String address) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (name != null && !name.isEmpty()) {
            scannerName = name;
        }
        if (address != null && !address.isEmpty()) {
            scannerAddress = address;
        }
        if (state == ScannerBleClient.State.CONNECTING) {
            scannerConnecting = true;
            scannerReady = false;
            updateScannerButton();
            return;
        }
        if (state == ScannerBleClient.State.READY) {
            overlayHandler.removeCallbacks(scannerReconnectRunnable);
            scannerConnecting = false;
            scannerReady = true;
            scannerAutoConnect = false;
            scannerReconnecting = false;
            scannerReconnectAttempts = 0;
            resetScannerSession();
            updateScannerButton();
            toast(getString(R.string.scan_scanner_connected_toast));
            return;
        }
        boolean wasReady = scannerReady;
        scannerConnecting = false;
        scannerReady = false;
        if (scannerDisconnectRequested || !scannerPageActive) {
            bleViewAutoResume = false;
        } else if (bleViewRequested || bleViewActive) {
            bleViewAutoResume = true;
        }
        if (bleViewRequested || bleViewActive) {
            resetBleView(false);
        }
        resetScannerSession();
        updateScannerButton();
        if (wasReady && !scannerDisconnectRequested) {
            toast(getString(R.string.scan_scanner_disconnected));
            scheduleScannerReconnect();
        }
        scannerDisconnectRequested = false;
        scannerAutoConnect = false;
    }

    @Override
    public void onStatus(ScannerProtocol.Status status) {
        if (isFinishing() || isDestroyed() || !scannerReady || status == null) {
            return;
        }
        if (scannerStatusReceived && status.deviceId.equals(scannerDeviceId)
                && status.boot.equals(scannerBoot)) {
            return;
        }
        if (!status.ready) {
            bleViewAutoResume = false;
            toast(getString(R.string.scan_scanner_not_ready));
            return;
        }
        scannerDeviceId = status.deviceId;
        scannerBoot = status.boot;
        scannerViewResolution = status.viewResolution == null ? "" : status.viewResolution;
        scannerCursor = prefs.getScannerCursor(scannerDeviceId, scannerBoot);
        if (scannerCursor > status.latestSeq) {
            scannerCursor = 0L;
        }
        pendingScannerEvents.clear();
        scannerCatchUpActive = true;
        scannerBatchInFlight = false;
        scannerStatusReceived = true;
        updateScannerButton();
        requestScannerEvents();
        if (bleViewAutoResume && machineOnly && scannerPageActive) {
            bleViewAutoResume = false;
            overlayHandler.post(this::startBleViewRequest);
        }
    }

    @Override
    public void onEventBatch(ScannerProtocol.Events events) {
        if (isFinishing() || isDestroyed() || !scannerReady || events == null
                || scannerDeviceId == null || scannerBoot == null) {
            return;
        }
        scannerBatchInFlight = false;
        overlayHandler.removeCallbacks(scannerBatchTimeout);
        if (!scannerDeviceId.equals(events.deviceId) || !scannerBoot.equals(events.boot)) {
            if (scannerCatchUpActive) {
                requestScannerEvents();
            }
            return;
        }

        List<ScannerProtocol.Event> batch = new ArrayList<>(events.events);
        batch.sort((left, right) -> Long.compare(left.seq, right.seq));
        for (ScannerProtocol.Event event : batch) {
            if (event.seq <= scannerCursor) {
                continue;
            }
            applyScannerEvent(event, true);
        }

        if (events.more) {
            scannerCatchUpActive = true;
            requestScannerEvents();
            return;
        }

        scannerCatchUpActive = false;
        if (!pendingScannerEvents.isEmpty()) {
            List<ScannerProtocol.Event> pending = new ArrayList<>(pendingScannerEvents);
            pendingScannerEvents.clear();
            pending.sort((left, right) -> Long.compare(left.seq, right.seq));
            for (ScannerProtocol.Event event : pending) {
                if (event.seq > scannerCursor) {
                    applyScannerEvent(event, false);
                }
            }
        }
    }

    @Override
    public void onEvent(ScannerProtocol.Event event) {
        if (isFinishing() || isDestroyed() || !scannerReady || !scannerStatusReceived
                || event == null || scannerDeviceId == null || scannerBoot == null) {
            return;
        }
        if (!scannerDeviceId.equals(event.deviceId) || !scannerBoot.equals(event.boot)) {
            return;
        }
        if (event.seq <= scannerCursor) {
            return;
        }
        if (scannerBatchInFlight || scannerCatchUpActive) {
            pendingScannerEvents.add(event);
            return;
        }
        if (event.seq > scannerCursor + 1) {
            pendingScannerEvents.add(event);
            scannerCatchUpActive = true;
            requestScannerEvents();
            return;
        }
        applyScannerEvent(event, false);
    }

    @Override
    public void onBleViewState(ScannerProtocol.BleView state) {
        if (isFinishing() || isDestroyed() || !machineOnly || state == null) {
            return;
        }
        if (!state.active) {
            if (bleViewActive) {
                bleViewAutoResume = false;
                resetBleView(false);
                toast(getString(R.string.scan_machine_view_stopped));
            } else if (bleViewRequested) {
                bleViewAutoResume = false;
                resetBleView(true);
            }
            return;
        }
        if (!bleViewRequested && !bleViewActive) {
            return;
        }
        bleViewRequested = false;
        bleViewActive = true;
        if (state.width > 0 && state.height > 0) {
            bleViewFrameWidth = state.width;
            bleViewFrameHeight = state.height;
        }
        overlayHandler.removeCallbacks(bleViewTimeout);
        resetBleViewRetryTimer();
        updateBleViewUi();
    }

    @Override
    public void onBleViewFrameStart(ScannerProtocol.Frame frame) {
        if (isFinishing() || isDestroyed() || !machineOnly || !scannerPageActive || frame == null
                || (!bleViewRequested && !bleViewActive)) {
            return;
        }
        bleViewRequested = false;
        bleViewActive = true;
        if (frame.width > 0 && frame.height > 0) {
            bleViewFrameWidth = frame.width;
            bleViewFrameHeight = frame.height;
        }
        overlayHandler.removeCallbacks(bleViewTimeout);
        resetBleViewRetryTimer();
        updateBleViewUi();
    }

    @Override
    public void onBleViewFrameProgress() {
        if (isFinishing() || isDestroyed() || !scannerPageActive
                || (!bleViewRequested && !bleViewActive)) {
            return;
        }
        final boolean activated = !bleViewActive;
        bleViewRequested = false;
        bleViewActive = true;
        overlayHandler.removeCallbacks(bleViewTimeout);
        resetBleViewRetryTimer();
        if (activated) {
            updateBleViewUi();
        }
    }

    @Override
    public void onBleViewFrame(ScannerProtocol.CompleteFrame frame) {
        if (isFinishing() || isDestroyed() || !machineOnly || !scannerPageActive
                || frame == null || frame.jpeg == null || frame.jpeg.length == 0
                || (!bleViewRequested && !bleViewActive) || frame.seq <= bleViewLastSeq) {
            return;
        }
        Bitmap bitmap = BitmapFactory.decodeByteArray(frame.jpeg, 0, frame.jpeg.length);
        if (bitmap == null) {
            bleViewRequested = false;
            bleViewActive = true;
            overlayHandler.removeCallbacks(bleViewTimeout);
            requestNextBleViewFrame();
            return;
        }
        bleViewLastSeq = frame.seq;
        bleViewRequested = false;
        bleViewActive = true;
        bleViewHasFrame = true;
        bleViewFrameWidth = frame.width;
        bleViewFrameHeight = frame.height;
        overlayHandler.removeCallbacks(bleViewTimeout);
        binding.bleViewImage.setImageBitmap(bitmap);
        requestNextBleViewFrame();
        updateBleViewUi();
    }

    @Override
    public void onError(String message) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (bleViewActive) {
            return;
        }
        if (bleViewRequested) {
            scannerAutoConnect = false;
            bleViewAutoResume = false;
            if (scannerClient != null) {
                scannerClient.sendCommand(ScannerProtocol.bleViewCommand(false));
            }
            resetBleView(true);
            return;
        }
        boolean quiet = scannerAutoConnect;
        scannerAutoConnect = false;
        if (scannerScanning) {
            scannerScanning = false;
            updateScannerButton();
        }
        if (quiet) {
            scheduleScannerReconnect();
            return;
        }
        String text = message == null || message.trim().isEmpty()
                ? getString(R.string.scan_scanner_connect_failed) : message;
        toast(getString(R.string.scan_scanner_error, text));
    }

    private void requestScannerEvents() {
        if (!scannerReady || scannerBoot == null || scannerBoot.isEmpty()
                || scannerBatchInFlight || scannerClient == null) {
            return;
        }
        scannerBatchInFlight = true;
        overlayHandler.removeCallbacks(scannerBatchTimeout);
        overlayHandler.postDelayed(scannerBatchTimeout, SCANNER_BATCH_TIMEOUT_MS);
        scannerClient.sendCommand(ScannerProtocol.eventsCommand(scannerBoot, scannerCursor,
                ScannerProtocol.DEFAULT_BATCH_LIMIT));
    }

    private void applyScannerEvent(ScannerProtocol.Event event, boolean replay) {
        if (event.seq <= scannerCursor) {
            return;
        }
        scannerCursor = event.seq;
        processor.handle(event.payload, replay ? scannerBatchListener : this);
        prefs.setScannerCursor(scannerDeviceId, scannerBoot, scannerCursor);
        AutoSync.request();
    }

    /** 非模态顶部提示条：扫到别的班的码时闪出来几秒，不打断继续扫码。 */
    private void showCrossClassBanner(String otherClassName, String studentNo) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        String message;
        if (otherClassName == null || otherClassName.trim().isEmpty()) {
            message = getString(R.string.scan_cross_class_unknown, studentNo);
        } else {
            message = getString(R.string.scan_cross_class_named, otherClassName, studentNo);
        }
        binding.scanBanner.animate().cancel();
        binding.scanBanner.setText(message);
        binding.scanBanner.setAlpha(0f);
        binding.scanBanner.setVisibility(View.VISIBLE);
        binding.scanBanner.animate().alpha(1f).setDuration(180).start();
        overlayHandler.removeCallbacks(hideBanner);
        overlayHandler.postDelayed(hideBanner, CROSS_CLASS_BANNER_MS);
    }

    private void refreshCounts() {
        repository.loadHomeworkSummary(classId, homeworkId, new Callback<HomeworkSummary>() {
            @Override
            public void onSuccess(HomeworkSummary value) {
                if (value == null) {
                    return;
                }
                submittedCount = value.submittedCount;
                totalStudents = value.totalStudents;
                homeworkCreatedAt = value.createdAt;
                binding.scanCount.setText(getString(R.string.scan_count, submittedCount,
                        totalStudents));
                binding.scanSummary.setText(getString(R.string.scan_summary, submittedCount,
                        Math.max(0, totalStudents - submittedCount)));
                if (totalStudents > 0 && submittedCount >= totalStudents) {
                    binding.lastScanMessage.setText(R.string.scan_all_done);
                }
            }

            @Override
            public void onError(Throwable error) {
                // 计数失败不影响扫码主流程
            }
        });
    }

    /** 二维码丢了就走手动录入：扫码页保持在前台，回来时计数会自动刷新。 */
    private void openManualEntry() {
        if (homeworkId <= 0) {
            return;
        }
        startActivity(ManualEntryActivity.intent(this, homeworkId, classId,
                homeworkCreatedAt, homeworkTitle));
    }

    private void toggleTorch() {
        if (camera == null) {
            return;
        }
        torchEnabled = !torchEnabled;
        camera.getCameraControl().enableTorch(torchEnabled);
        binding.torchButton.setImageResource(torchEnabled
                ? R.drawable.ic_flash_off : R.drawable.ic_flash_on);
        binding.torchButton.setContentDescription(getString(torchEnabled
                ? R.string.scan_torch_off : R.string.scan_torch_on));
    }

    private void focusAt(float x, float y) {
        if (camera == null) {
            return;
        }
        MeteringPoint point = binding.previewView.getMeteringPointFactory().createPoint(x, y);
        FocusMeteringAction action = new FocusMeteringAction.Builder(point,
                FocusMeteringAction.FLAG_AF | FocusMeteringAction.FLAG_AE)
                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                .build();
        camera.getCameraControl().startFocusAndMetering(action);
    }

    private void showSummaryAndFinish() {
        int missing = Math.max(0, totalStudents - submittedCount);
        String message = getString(R.string.scan_summary, submittedCount, missing);
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.scan_finish_title)
                .setMessage(message)
                .setPositiveButton(R.string.scan_view_report, (dialog, which) -> {
                    Intent intent = new Intent(this, ReportActivity.class);
                    intent.putExtra(ReportActivity.EXTRA_HOMEWORK_ID, homeworkId);
                    intent.putExtra(ReportActivity.EXTRA_CLASS_ID, classId);
                    intent.putExtra(ReportActivity.EXTRA_CLASS_NAME, className);
                    intent.putExtra(ReportActivity.EXTRA_HOMEWORK_TITLE, homeworkTitle);
                    startActivity(intent);
                    finish();
                })
                .setNegativeButton(R.string.scan_continue, null)
                .setNeutralButton(R.string.action_confirm, (dialog, which) -> finish())
                .show();
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (cameraProvider != null) {
            cameraProvider.unbindAll();
        }
        AutoSync.request();
    }

    @Override
    protected void onDestroy() {
        overlayHandler.removeCallbacks(clearBoxes);
        overlayHandler.removeCallbacks(hideBanner);
        overlayHandler.removeCallbacks(refreshCountsTask);
        overlayHandler.removeCallbacks(scannerBatchTimeout);
        overlayHandler.removeCallbacks(scannerReconnectRunnable);
        overlayHandler.removeCallbacks(bleViewTimeout);
        dismissScannerDialog();
        if (scannerClient != null) {
            scannerClient.close();
        }
        if (analyzer != null) {
            analyzer.close();
        }
        if (cameraExecutor != null) {
            cameraExecutor.shutdownNow();
        }
        if (feedback != null) {
            feedback.release();
        }
        if (processor != null) {
            processor.reset();
        }
        super.onDestroy();
    }
}
