package cn.cqjszx.wenshu.qr;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import com.google.zxing.EncodeHintType;
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel;
import com.google.zxing.qrcode.encoder.ByteMatrix;
import com.google.zxing.qrcode.encoder.Encoder;
import com.google.zxing.qrcode.encoder.QRCode;

import java.util.EnumMap;
import java.util.Map;

/**
 * 二维码矩阵生成与绘制。
 *
 * <p>直接用 ZXing 的 {@link Encoder} 拿到「模块级」矩阵，再由调用方按整像素倍数绘制：
 * 这样打印出来的模块边缘锐利，不会因为缩放产生灰边而降低识别率。
 */
public final class QrEncoder {

    /** 与业务无关的纯矩阵，便于在 JVM 单元测试里断言版本与模块数。 */
    public static final class Matrix {
        private final int size;
        private final boolean[] cells;

        Matrix(int size, boolean[] cells) {
            this.size = size;
            this.cells = cells;
        }

        public int size() {
            return size;
        }

        public boolean isDark(int x, int y) {
            return x >= 0 && y >= 0 && x < size && y < size && cells[y * size + x];
        }

        /** 用于单元测试：统计黑块数量，能间接反映编码是否成功。 */
        public int darkCount() {
            int count = 0;
            for (boolean cell : cells) {
                if (cell) {
                    count++;
                }
            }
            return count;
        }
    }

    private QrEncoder() {
    }

    public static Matrix build(String content) {
        Map<EncodeHintType, Object> hints = new EnumMap<>(EncodeHintType.class);
        hints.put(EncodeHintType.ERROR_CORRECTION, ErrorCorrectionLevel.M);
        hints.put(EncodeHintType.CHARACTER_SET, "UTF-8");
        hints.put(EncodeHintType.MARGIN, 0);
        try {
            QRCode code = Encoder.encode(content, ErrorCorrectionLevel.M, hints);
            ByteMatrix matrix = code.getMatrix();
            int size = matrix.getWidth();
            boolean[] cells = new boolean[size * size];
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    cells[y * size + x] = matrix.get(x, y) == 1;
                }
            }
            return new Matrix(size, cells);
        } catch (Exception e) {
            throw new IllegalArgumentException("二维码内容过长或非法：" + e.getMessage(), e);
        }
    }

    /**
     * 在画布上绘制二维码（含静区）。
     *
     * @param modulePx  单个模块的像素边长；允许小数，模块会吸附到设备像素，边缘依然不抗锯齿
     * @param quietZone 静区模块数，纸质标签建议 2（四周留白由版面提供）
     * @return 实际占用的正方形边长（像素）
     */
    public static float drawToCanvas(Canvas canvas, Matrix matrix, float left, float top,
                                     float modulePx, int quietZone) {
        int totalModules = matrix.size() + quietZone * 2;
        float sizePx = totalModules * modulePx;
        Paint paint = new Paint();
        paint.setAntiAlias(false);
        paint.setColor(Color.BLACK);
        for (int y = 0; y < matrix.size(); y++) {
            for (int x = 0; x < matrix.size(); x++) {
                if (!matrix.isDark(x, y)) {
                    continue;
                }
                float leftPx = left + (x + quietZone) * modulePx;
                float topPx = top + (y + quietZone) * modulePx;
                canvas.drawRect(leftPx, topPx, leftPx + modulePx, topPx + modulePx, paint);
            }
        }
        return sizePx;
    }

    /** 生成独立 Bitmap，供预览与「导出单张二维码」使用。 */
    public static Bitmap toBitmap(Matrix matrix, int sizePx, int quietZone) {
        int totalModules = matrix.size() + quietZone * 2;
        float modulePx = Math.max(1, sizePx / (float) totalModules);
        Bitmap bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        float offset = (sizePx - totalModules * modulePx) / 2f;
        drawToCanvas(canvas, matrix, offset, offset, modulePx, quietZone);
        return bitmap;
    }

    /** 在给定边长内能取到的最大整数模块尺寸。 */
    public static int bestModuleSize(int availablePx, int modules, int quietZone) {
        int totalModules = modules + quietZone * 2;
        return Math.max(1, availablePx / Math.max(1, totalModules));
    }
}
