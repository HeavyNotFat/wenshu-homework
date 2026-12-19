package cn.cqjszx.wenshu.scan;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * 扫码覆盖层：给画面中的每个二维码画一个带四角高亮的框。
 *
 * <p>框的位置来自 ML Kit 的归一化坐标，经 {@link ScanBoxMapper} 映射到
 * PreviewView 的 FILL_CENTER 显示区域；识别成功/失败时整组框闪一下。
 */
public final class ScanOverlayView extends View {

    private static final int BOX_COLOR = 0xFF34D399;
    private static final int INVALID_COLOR = 0xFFEF4444;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bracketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] mapped = new float[4];

    private final List<RectF> normalizedBoxes = new ArrayList<>();
    private final List<RectF> displayBoxes = new ArrayList<>();
    private float imageAspect = 9f / 16f;
    private float padding;
    private float bracketLength;
    private float cornerRadius;
    private int flashColor = Color.TRANSPARENT;
    private long flashUntil;

    public ScanOverlayView(Context context) {
        this(context, null);
    }

    public ScanOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        float density = getResources().getDisplayMetrics().density;
        padding = 5f * density;
        bracketLength = 16f * density;
        cornerRadius = 10f * density;

        fillPaint.setStyle(Paint.Style.FILL);
        fillPaint.setColor(0x1A34D399);

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(2.2f * density);
        strokePaint.setColor(BOX_COLOR);

        bracketPaint.setStyle(Paint.Style.STROKE);
        bracketPaint.setStrokeWidth(4f * density);
        bracketPaint.setStrokeCap(Paint.Cap.ROUND);
        bracketPaint.setColor(BOX_COLOR);
    }

    /** 传入归一化坐标（0..1），并给出分析图宽高比。 */
    public void setDetections(List<RectF> boxes, float imageAspect) {
        normalizedBoxes.clear();
        if (boxes != null) {
            for (RectF box : boxes) {
                if (box != null && !box.isEmpty()) {
                    normalizedBoxes.add(new RectF(box));
                }
            }
        }
        if (imageAspect > 0f) {
            this.imageAspect = imageAspect;
        }
        rebuildDisplayBoxes();
        invalidate();
    }

    public void clearDetections() {
        normalizedBoxes.clear();
        displayBoxes.clear();
        invalidate();
    }

    private void rebuildDisplayBoxes() {
        displayBoxes.clear();
        for (RectF box : normalizedBoxes) {
            ScanBoxMapper.map(box.left, box.top, box.right, box.bottom,
                    imageAspect, getWidth(), getHeight(), mapped);
            RectF padded = new RectF(mapped[0], mapped[1], mapped[2], mapped[3]);
            padded.inset(-padding, -padding);
            displayBoxes.add(padded);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildDisplayBoxes();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        long now = System.currentTimeMillis();
        boolean flashing = now < flashUntil;
        float flashAlpha = flashing ? Math.min(1f, (flashUntil - now) / 420f) : 0f;
        for (RectF box : displayBoxes) {
            canvas.drawRoundRect(box, cornerRadius, cornerRadius, fillPaint);
            strokePaint.setColor(flashing ? flashColor : BOX_COLOR);
            strokePaint.setAlpha(flashing ? (int) (255 * flashAlpha) : 255);
            canvas.drawRoundRect(box, cornerRadius, cornerRadius, strokePaint);
            drawBrackets(canvas, box, flashing ? flashColor : BOX_COLOR);
        }
        if (flashing) {
            postInvalidateOnAnimation();
        }
    }

    private void drawBrackets(Canvas canvas, RectF box, int color) {
        bracketPaint.setColor(color);
        float len = Math.min(bracketLength, Math.min(box.width(), box.height()) / 3f);
        float r = cornerRadius * 0.6f;
        canvas.drawLine(box.left, box.top + r + len, box.left, box.top + r, bracketPaint);
        canvas.drawLine(box.left + r, box.top, box.left + r + len, box.top, bracketPaint);
        canvas.drawLine(box.right - r - len, box.top, box.right - r, box.top, bracketPaint);
        canvas.drawLine(box.right, box.top + r, box.right, box.top + r + len, bracketPaint);
        canvas.drawLine(box.left, box.bottom - r - len, box.left, box.bottom - r, bracketPaint);
        canvas.drawLine(box.left + r, box.bottom, box.left + r + len, box.bottom, bracketPaint);
        canvas.drawLine(box.right - r - len, box.bottom, box.right - r, box.bottom, bracketPaint);
        canvas.drawLine(box.right, box.bottom - r - len, box.right, box.bottom - r, bracketPaint);
    }

    /** 识别成功/失败时让所有框闪一下。 */
    public void flash(boolean success) {
        flashColor = success ? BOX_COLOR : INVALID_COLOR;
        flashUntil = System.currentTimeMillis() + 420;
        invalidate();
    }
}
