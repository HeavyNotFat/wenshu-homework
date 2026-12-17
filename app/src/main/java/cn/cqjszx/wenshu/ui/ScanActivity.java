package cn.cqjszx.wenshu.ui;

import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.RectF;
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
import cn.cqjszx.wenshu.ui.adapter.RecentScanAdapter;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.ScanFeedback;

/**
 * 连续扫码页：相机预览 + ML Kit 识别 + 去重解密 + 实时计数。
 */
public class ScanActivity extends BaseActivity implements BarcodeAnalyzer.Listener,
        ScanProcessor.Listener {

    public static final String EXTRA_HOMEWORK_ID = "extra_homework_id";
    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";
    public static final String EXTRA_HOMEWORK_TITLE = "extra_homework_title";

    private static final long BOX_LINGER_MS = 700L;
    private static final long CROSS_CLASS_BANNER_MS = 4_000L;

    private ActivityScanBinding binding;
    private AppRepository repository;
    private ScanProcessor processor;
    private BarcodeAnalyzer analyzer;
    private ScanFeedback feedback;
    private RecentScanAdapter recentAdapter;
    private ExecutorService cameraExecutor;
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

    private ProcessCameraProvider cameraProvider;
    private Camera camera;
    private boolean torchEnabled;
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

        repository = WenShuApp.get().repository();
        processor = new ScanProcessor(WenShuApp.get().qrCrypto(), repository, homeworkId, classId);
        AppPrefs prefs = WenShuApp.get().prefs();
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
        binding.previewView.setOnTouchListener((v, event) -> {
            if (event.getAction() == MotionEvent.ACTION_UP) {
                focusAt(event.getX(), event.getY());
            }
            return true;
        });

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            setupCamera();
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA);
        }
        refreshCounts();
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

    // ------------------------------------------------------------------ 识别结果

    @Override
    public void onRecorded(Student student) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(getString(R.string.scan_success, student.name));
        binding.lastScanMessage.setText(student.studentNo);
        pulseResult(binding.lastScanName);
        binding.overlay.flash(true);
        feedback.success();
        recentAdapter.push(new RecentScanAdapter.Entry(student.name, System.currentTimeMillis()));
        refreshCountsSoon();
    }

    @Override
    public void onAlreadyRecorded(Student student) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(student.name);
        binding.lastScanMessage.setText(getString(R.string.scan_duplicate, student.name));
        feedback.duplicate();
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
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(getString(R.string.scan_unknown_student, studentNo));
        binding.lastScanMessage.setText("");
        binding.overlay.flash(false);
        feedback.error();
    }

    @Override
    public void onInvalidQr(InvalidQrException error) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(getString(R.string.scan_invalid_qr));
        binding.lastScanMessage.setText(error.getMessage());
        binding.overlay.flash(false);
        feedback.error();
    }

    @Override
    public void onIgnored() {
        // 去重窗口内的重复帧，静默处理
    }

    /** 非模态顶部提示条：扫到别的班的码时闪出来几秒，不打断继续扫码。 */
    private void showCrossClassBanner(String otherClassName, String studentNo) {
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

    // ------------------------------------------------------------------ 相机控制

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

    // ------------------------------------------------------------------ 结束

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
        cn.cqjszx.wenshu.util.AutoSync.request();
    }

    @Override
    protected void onDestroy() {
        overlayHandler.removeCallbacks(clearBoxes);
        overlayHandler.removeCallbacks(hideBanner);
        overlayHandler.removeCallbacks(refreshCountsTask);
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
