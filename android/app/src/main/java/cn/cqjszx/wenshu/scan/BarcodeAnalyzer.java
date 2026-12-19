package cn.cqjszx.wenshu.scan;

import android.annotation.SuppressLint;
import android.graphics.ImageFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.media.Image;
import android.os.Handler;
import android.os.Looper;

import androidx.annotation.NonNull;
import androidx.camera.core.ImageAnalysis;
import androidx.camera.core.ImageProxy;

import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * CameraX 分析器：一次识别画面里的所有二维码，并把归一化坐标交给覆盖层。
 *
 * <p>不再裁中心 ROI：多码场景下，画面边缘的码也必须能识别。ML Kit 本身支持
 * 单帧多码，这里只负责过滤、归一化和按面积排序。
 */
public final class BarcodeAnalyzer implements ImageAnalysis.Analyzer, AutoCloseable {

    public interface Listener {
        /** 在识别线程回调，实现方需自行切主线程；无码时传空列表。 */
        void onBarcodes(List<Detection> detections, float imageAspect);
    }

    /** 归一化到 0..1 的二维码检测结果。 */
    public static final class Detection {
        public final String rawValue;
        public final RectF box;

        public Detection(String rawValue, RectF box) {
            this.rawValue = rawValue;
            this.box = box;
        }
    }

    private static final int MIN_RAW_LENGTH = 16;

    private final Listener listener;
    private final BarcodeScanner scanner;
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "wenshu-barcode");
        thread.setDaemon(true);
        return thread;
    });
    private final AtomicBoolean busy = new AtomicBoolean(false);

    public BarcodeAnalyzer(Listener listener) {
        this.listener = listener;
        BarcodeScannerOptions options = new BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build();
        this.scanner = BarcodeScanning.getClient(options);
    }

    @SuppressLint("UnsafeOptInUsageError")
    @Override
    public void analyze(@NonNull ImageProxy image) {
        if (!busy.compareAndSet(false, true)) {
            image.close();
            return;
        }
        try {
            Image mediaImage = image.getImage();
            if (mediaImage == null) {
                busy.set(false);
                image.close();
                return;
            }
            int rotation = image.getImageInfo().getRotationDegrees();
            InputImage input = InputImage.fromMediaImage(mediaImage, rotation);
            int rotatedWidth = rotation == 90 || rotation == 270
                    ? image.getHeight() : image.getWidth();
            int rotatedHeight = rotation == 90 || rotation == 270
                    ? image.getWidth() : image.getHeight();
            scanner.process(input)
                    .addOnSuccessListener(executor, barcodes ->
                            listener.onBarcodes(toDetections(barcodes, rotatedWidth, rotatedHeight),
                                    rotatedWidth / (float) rotatedHeight))
                    .addOnFailureListener(executor, error ->
                            android.util.Log.w("BarcodeAnalyzer", "扫码失败", error))
                    .addOnCompleteListener(executor, task -> {
                        busy.set(false);
                        image.close();
                    });
        } catch (RuntimeException error) {
            android.util.Log.w("BarcodeAnalyzer", "分析帧失败", error);
            busy.set(false);
            image.close();
        }
    }

    private static List<Detection> toDetections(List<Barcode> barcodes,
                                                int imageWidth, int imageHeight) {
        if (barcodes == null || barcodes.isEmpty() || imageWidth <= 0 || imageHeight <= 0) {
            return Collections.emptyList();
        }
        List<Detection> detections = new ArrayList<>();
        for (Barcode barcode : barcodes) {
            if (barcode.getFormat() != Barcode.FORMAT_QR_CODE) {
                continue;
            }
            String raw = barcode.getRawValue();
            Rect box = barcode.getBoundingBox();
            if (raw == null || raw.length() < MIN_RAW_LENGTH || box == null) {
                continue;
            }
            RectF normalized = new RectF(
                    clamp(box.left / (float) imageWidth),
                    clamp(box.top / (float) imageHeight),
                    clamp(box.right / (float) imageWidth),
                    clamp(box.bottom / (float) imageHeight));
            if (normalized.width() <= 0f || normalized.height() <= 0f) {
                continue;
            }
            detections.add(new Detection(raw, normalized));
        }
        detections.sort(Comparator.comparingDouble(
                (Detection item) -> -item.box.width() * item.box.height()));
        return detections;
    }

    private static float clamp(float value) {
        return Math.max(0f, Math.min(1f, value));
    }

    @Override
    public void close() {
        try {
            scanner.close();
        } catch (RuntimeException ignored) {
            // 已释放时忽略
        }
        executor.shutdownNow();
    }
}
