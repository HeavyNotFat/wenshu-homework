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
 * 扫码覆盖层：画中央取景框，只给框内选中的二维码加亮，其余检测框压暗。
 *
 * <p>框的位置来自 ML Kit 的归一化坐标，经 {@link ScanBoxMapper} 映射到
 * PreviewView 的 FILL_CENTER 显示区域；识别成功/失败时目标框闪一下。
 */
public final class ScanOverlayView extends View {

    private static final int BOX_COLOR = 0xFF34D399;
    private static final int INVALID_COLOR = 0xFFEF4444;
    private static final int OTHER_BOX_COLOR = 0x80FFFFFF;
    private static final int GUIDE_COLOR = 0xCCFFFFFF;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bracketPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] mapped = new float[4];
    private final float density;

    private final List<RectF> normalizedBoxes = new ArrayList<>();
    private final List<RectF> displayBoxes = new ArrayList<>();
    private float imageAspect = 9f / 16f;
    private float padding;
    private float bracketLength;
    private float cornerRadius;
    private int targetIndex = -1;
    private int flashColor = Color.TRANSPARENT;
    private long flashUntil;

    public ScanOverlayView(Context context) {
        this(context, null);
    }

    public ScanOverlayView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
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

        guidePaint.setStyle(Paint.Style.STROKE);
        guidePaint.setStrokeWidth(1.6f * density);
        guidePaint.setColor(GUIDE_COLOR);
    }

    /** 传入归一化坐标（0..1），并给出分析图宽高比。 */
    public void setDetections(List<RectF> boxes, float imageAspect) {
        setDetections(boxes, -1, imageAspect);
    }

    /** 传入归一化坐标与目标下标；targetIndex < 0 表示当前没有目标。 */
    public void setDetections(List<RectF> boxes, int targetIndex, float imageAspect) {
        normalizedBoxes.clear();
        if (boxes != null) {
            for (RectF box : boxes) {
                if (box != null && !box.isEmpty()) {
                    normalizedBoxes.add(new RectF(box));
                }
            }
        }
        this.targetIndex = targetIndex >= 0 && targetIndex < normalizedBoxes.size()
                ? targetIndex : -1;
        if (imageAspect > 0f) {
            this.imageAspect = imageAspect;
        }
        rebuildDisplayBoxes();
        invalidate();
    }

    public void clearDetections() {
        normalizedBoxes.clear();
        displayBoxes.clear();
        targetIndex = -1;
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
        drawTargetGuide(canvas);
        for (int i = 0; i < displayBoxes.size(); i++) {
            RectF box = displayBoxes.get(i);
            boolean target = i == targetIndex;
            boolean flashTarget = flashing && target;
            int color = flashTarget ? flashColor : (target ? BOX_COLOR : OTHER_BOX_COLOR);
            strokePaint.setColor(color);
            strokePaint.setStrokeWidth((target ? 2.2f : 1.2f) * density);
            strokePaint.setAlpha(flashTarget ? (int) (255 * flashAlpha) : (target ? 255 : 128));
            if (target) {
                canvas.drawRoundRect(box, cornerRadius, cornerRadius, fillPaint);
            }
            canvas.drawRoundRect(box, cornerRadius, cornerRadius, strokePaint);
            if (target) {
                drawBrackets(canvas, box, color, strokePaint.getAlpha());
            }
        }
        if (flashing) {
            postInvalidateOnAnimation();
        }
    }

    /** 中央取景框与 {@link ScanTargetSelector} 使用同一套归一化几何。 */
    private void drawTargetGuide(Canvas canvas) {
        if (getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        float halfX = ScanTargetSelector.TARGET_SIZE / 2f;
        float halfY = ScanTargetSelector.TARGET_SIZE * imageAspect / 2f;
        ScanBoxMapper.map(0.5f - halfX, 0.5f - halfY, 0.5f + halfX, 0.5f + halfY,
                imageAspect, getWidth(), getHeight(), mapped);
        RectF guide = new RectF(mapped[0], mapped[1], mapped[2], mapped[3]);
        float radius = cornerRadius * 1.4f;
        canvas.drawRoundRect(guide, radius, radius, guidePaint);
    }

    private void drawBrackets(Canvas canvas, RectF box, int color, int alpha) {
        bracketPaint.setColor(color);
        bracketPaint.setAlpha(alpha);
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

    /** 识别成功/失败时让目标框闪一下。 */
    public void flash(boolean success) {
        flashColor = success ? BOX_COLOR : INVALID_COLOR;
        flashUntil = System.currentTimeMillis() + 420;
        invalidate();
    }
}
