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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import cn.cqjszx.wenshu.scan.ScanTargetGate;
import cn.cqjszx.wenshu.scan.ScanTargetSelector;
import cn.cqjszx.wenshu.ui.adapter.RecentScanAdapter;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.ScanFeedback;

/**
 * 连续扫码页：相机预览 + ML Kit 识别 + 去重解密 + 实时计数。
 */
public class ScanActivity extends BaseActivity implements BarcodeAnalyzer.Listener {

    public static final String EXTRA_HOMEWORK_ID = "extra_homework_id";
    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";
    public static final String EXTRA_HOMEWORK_TITLE = "extra_homework_title";

    private static final long BOX_LINGER_MS = 700L;

    private ActivityScanBinding binding;
    private AppRepository repository;
    private ScanProcessor processor;
    private final ScanTargetGate targetGate = new ScanTargetGate();
    private final Map<String, Student> knownStudents = new HashMap<>();
    private String activeTargetValue;
    private BarcodeAnalyzer analyzer;
    private ScanFeedback feedback;
    private RecentScanAdapter recentAdapter;
    private ExecutorService cameraExecutor;
    private final Handler overlayHandler = new Handler(Looper.getMainLooper());
    private final Runnable clearTargetState = () -> {
        activeTargetValue = null;
        binding.lastScanName.setText(R.string.scan_waiting);
        binding.lastScanMessage.setText("");
        binding.overlay.clearDetections();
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

    /**
     * 一帧里可能同时看到多张二维码，但只收中心十字准星下的那一个：准星落在哪个码的
     * 四边形内就认哪个码。斜扫时不能按包围框中心离画面中心最近来选，透视会让旁边同学
     * 的码更靠近中心；同时要求连续稳定命中，避免路过时误记。
     */
    @Override
    public void onBarcodes(List<BarcodeAnalyzer.Detection> detections, float imageAspect) {
        runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) {
                return;
            }
            overlayHandler.removeCallbacks(clearTargetState);
            if (detections.isEmpty()) {
                overlayHandler.postDelayed(clearTargetState, BOX_LINGER_MS);
                return;
            }
            List<RectF> boxes = new ArrayList<>(detections.size());
            List<ScanTargetSelector.Box> candidates = new ArrayList<>(detections.size());
            for (BarcodeAnalyzer.Detection detection : detections) {
                boxes.add(detection.box);
                candidates.add(new ScanTargetSelector.Box(detection.box.left, detection.box.top,
                        detection.box.right, detection.box.bottom, detection.corners));
            }
            int target = ScanTargetSelector.select(candidates);
            binding.overlay.setDetections(boxes, target, imageAspect);
            if (target < 0) {
                overlayHandler.postDelayed(clearTargetState, BOX_LINGER_MS);
                return;
            }
            BarcodeAnalyzer.Detection picked = detections.get(target);
            String targetValue = picked.rawValue;
            if (!targetValue.equals(activeTargetValue)) {
                activeTargetValue = targetValue;
                showWaitingOrKnown(targetValue);
            }
            if (targetGate.accept(targetValue)) {
                processTarget(targetValue);
            }
        });
    }

    /** 目标换人时清掉上一个学生的名字，避免斜扫/等待识别时看到别人的名字。 */
    private void showWaitingOrKnown(String targetValue) {
        Student known = knownStudents.get(targetValue);
        if (known != null) {
            binding.lastScanName.setText(known.name);
            binding.lastScanMessage.setText(getString(R.string.scan_duplicate, known.name));
            return;
        }
        binding.lastScanName.setText(R.string.scan_waiting);
        binding.lastScanMessage.setText("");
    }

    private void processTarget(final String targetValue) {
        processor.handle(targetValue, new ScanProcessor.Listener() {
            @Override
            public void onRecorded(Student student) {
                knownStudents.put(targetValue, student);
                if (isActiveTarget(targetValue)) {
                    ScanActivity.this.onRecorded(student);
                } else {
                    refreshCountsSoon();
                }
            }

            @Override
            public void onAlreadyRecorded(Student student) {
                knownStudents.put(targetValue, student);
                if (isActiveTarget(targetValue)) {
                    ScanActivity.this.onAlreadyRecorded(student);
                }
            }

            @Override
            public void onUnknownStudent(String studentNo) {
                if (isActiveTarget(targetValue)) {
                    ScanActivity.this.onUnknownStudent(studentNo);
                }
            }

            @Override
            public void onInvalidQr(InvalidQrException error) {
                if (isActiveTarget(targetValue)) {
                    ScanActivity.this.onInvalidQr(error);
                }
            }

            @Override
            public void onIgnored() {
                if (!isActiveTarget(targetValue)) {
                    return;
                }
                Student known = knownStudents.get(targetValue);
                if (known != null) {
                    binding.lastScanName.setText(known.name);
                    binding.lastScanMessage.setText(getString(R.string.scan_duplicate,
                            known.name));
                }
            }
        });
    }

    private boolean isActiveTarget(String targetValue) {
        return targetValue != null && targetValue.equals(activeTargetValue);
    }

    private void refreshCountsSoon() {
        overlayHandler.removeCallbacks(refreshCountsTask);
        overlayHandler.postDelayed(refreshCountsTask, 250);
    }

    // ------------------------------------------------------------------ 识别结果

    private void onRecorded(Student student) {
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

    private void onAlreadyRecorded(Student student) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(student.name);
        binding.lastScanMessage.setText(getString(R.string.scan_duplicate, student.name));
        feedback.duplicate();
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

    private void onUnknownStudent(String studentNo) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(getString(R.string.scan_unknown_student, studentNo));
        binding.lastScanMessage.setText("");
        binding.overlay.flash(false);
        feedback.error();
    }

    private void onInvalidQr(InvalidQrException error) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        binding.lastScanName.setText(getString(R.string.scan_invalid_qr));
        binding.lastScanMessage.setText(error.getMessage());
        binding.overlay.flash(false);
        feedback.error();
    }

    private void refreshCounts() {
        repository.loadHomeworkSummary(homeworkId, new Callback<HomeworkSummary>() {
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
        overlayHandler.removeCallbacks(clearTargetState);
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
