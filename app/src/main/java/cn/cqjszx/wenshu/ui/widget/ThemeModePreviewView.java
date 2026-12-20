package cn.cqjszx.wenshu.ui.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import cn.cqjszx.wenshu.R;

/** 设置页里的亮暗基调预览，不依赖当前界面已经应用的主题。 */
public final class ThemeModePreviewView extends View {

    private static final int MODE_SYSTEM = 0;
    private static final int MODE_LIGHT = 1;
    private static final int MODE_DARK = 2;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Path path = new Path();
    private int mode = MODE_SYSTEM;

    public ThemeModePreviewView(Context context) {
        this(context, null);
    }

    public ThemeModePreviewView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public ThemeModePreviewView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        if (attrs != null) {
            TypedArray a = context.obtainStyledAttributes(attrs,
                    R.styleable.ThemeModePreviewView, defStyleAttr, 0);
            mode = a.getInt(R.styleable.ThemeModePreviewView_themePreviewMode, MODE_SYSTEM);
            a.recycle();
        }
    }

    public void setMode(int mode) {
        if (this.mode != mode) {
            this.mode = mode;
            invalidate();
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0f || height <= 0f) {
            return;
        }
        float inset = dp(1f);
        if (mode == MODE_SYSTEM) {
            float gap = dp(3f);
            float half = (width - gap) / 2f;
            drawScreen(canvas, 0f, inset, half, height - inset, false);
            drawScreen(canvas, half + gap, inset, width, height - inset, true);
        } else {
            drawScreen(canvas, 0f, inset, width, height - inset, mode == MODE_DARK);
        }
    }

    private void drawScreen(Canvas canvas, float left, float top, float right, float bottom,
                            boolean dark) {
        float width = right - left;
        float height = bottom - top;
        float radius = Math.min(width, height) * 0.16f;
        path.reset();
        path.addRoundRect(left, top, right, bottom, radius, radius, Path.Direction.CW);
        int save = canvas.save();
        canvas.clipPath(path);

        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        paint.setShader(new LinearGradient(left, top, left, bottom,
                color(dark ? R.color.theme_preview_dark_bg_top
                        : R.color.theme_preview_light_bg_top),
                color(dark ? R.color.theme_preview_dark_bg_bottom
                        : R.color.theme_preview_light_bg_bottom),
                Shader.TileMode.CLAMP));
        canvas.drawRect(left, top, right, bottom, paint);
        paint.setShader(null);

        int ink = color(dark ? R.color.theme_preview_dark_ink
                : R.color.theme_preview_light_ink);
        int cardFill = color(dark ? R.color.theme_preview_dark_card
                : R.color.theme_preview_light_card);
        int cardBorder = color(dark ? R.color.theme_preview_dark_card_border
                : R.color.theme_preview_light_card_border);
        int accent = color(dark ? R.color.theme_preview_dark_accent
                : R.color.theme_preview_light_accent);

        float pad = width * 0.10f;
        float lineHeight = Math.max(dp(1.2f), height * 0.055f);
        float titleTop = top + height * 0.12f;
        pill(canvas, left + pad, titleTop, left + pad + width * 0.32f,
                titleTop + lineHeight, lineHeight / 2f, ink, dark ? 200 : 220);

        float dotRadius = lineHeight * 0.44f;
        circle(canvas, right - pad - dotRadius, titleTop + lineHeight / 2f,
                dotRadius, ink, 110);

        float cardLeft = left + pad;
        float cardRight = right - pad;
        float cardTop = top + height * 0.30f;
        float cardBottom = top + height * 0.66f;
        float cardRadius = Math.max(dp(2.2f), height * 0.065f);
        pill(canvas, cardLeft, cardTop, cardRight, cardBottom, cardRadius, cardFill, 255);
        outline(canvas, cardLeft, cardTop, cardRight, cardBottom, cardRadius, cardBorder,
                dp(0.75f));

        float innerPad = Math.max(dp(2.2f), width * 0.055f);
        float innerLine = Math.max(dp(1.1f), height * 0.045f);
        float dotSize = Math.max(dp(2.8f), height * 0.095f);
        float dotLeft = cardLeft + innerPad;
        float dotTop = cardTop + (cardBottom - cardTop - dotSize) / 2f;
        pill(canvas, dotLeft, dotTop, dotLeft + dotSize, dotTop + dotSize,
                dotSize * 0.35f, accent, 255);

        float lineLeft = dotLeft + dotSize + Math.max(dp(1.4f), width * 0.035f);
        float lineWidth = Math.max(dp(6f), cardRight - innerPad - lineLeft);
        pill(canvas, lineLeft, cardTop + (cardBottom - cardTop) * 0.28f,
                lineLeft + lineWidth * 0.72f, cardTop + (cardBottom - cardTop) * 0.28f
                        + innerLine, innerLine / 2f, ink, dark ? 185 : 200);
        pill(canvas, lineLeft, cardTop + (cardBottom - cardTop) * 0.56f,
                lineLeft + lineWidth * 0.48f, cardTop + (cardBottom - cardTop) * 0.56f
                        + innerLine * 0.8f, innerLine * 0.4f, ink, 105);

        float buttonWidth = width * 0.32f;
        float buttonHeight = Math.max(dp(3f), height * 0.105f);
        float buttonTop = bottom - height * 0.115f - buttonHeight;
        pill(canvas, left + (width - buttonWidth) / 2f, buttonTop,
                left + (width + buttonWidth) / 2f, buttonTop + buttonHeight,
                buttonHeight / 2f, accent, 255);

        canvas.restoreToCount(save);
        outline(canvas, left, top, right, bottom, radius, cardBorder, dp(1f));
    }

    private void pill(Canvas canvas, float left, float top, float right, float bottom,
                      float radius, int color, int alpha) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(color);
        paint.setAlpha(alpha);
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
    }

    private void circle(Canvas canvas, float cx, float cy, float radius, int color, int alpha) {
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(color);
        paint.setAlpha(alpha);
        canvas.drawCircle(cx, cy, radius, paint);
    }

    private void outline(Canvas canvas, float left, float top, float right, float bottom,
                         float radius, int color, float width) {
        paint.setStyle(Paint.Style.STROKE);
        paint.setShader(null);
        paint.setColor(color);
        paint.setAlpha(255);
        paint.setStrokeWidth(width);
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private int color(int resId) {
        return ContextCompat.getColor(getContext(), resId);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
