package cn.cqjszx.wenshu.ui.widget;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import cn.cqjszx.wenshu.R;

/**
 * 玻璃卡片：把 glassmorphism 的四个要素做成一个可复用控件。
 *
 * <p>半透明渐变填充（透）+ 顶部受光边（边缘高光）+ 1dp 描边（玻璃边缘）+ 环境阴影（悬浮感）。
 * 主题里 {@code glassOpaque=true} 时退化为不透明表面，满足「减少透明效果」的无障碍要求。
 *
 * <p>描边与高光在子控件之后绘制，避免被内容压住；整体按圆角裁剪，
 * 点击水波纹也能正确落在圆角范围内。
 */
public final class GlassCardView extends LinearLayout {

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint highlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint whiteBlobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blueBlobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinkBlobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final Path shape = new Path();
    private final float[] radii = new float[8];

    private final int fillTop;
    private final int fillBottom;
    private final int strokeColor;
    private final int highlightColor;
    private final float radius;
    private final boolean opaque;
    private final boolean topOnly;

    public GlassCardView(Context context) {
        this(context, null);
    }

    public GlassCardView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public GlassCardView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        TypedArray a = context.obtainStyledAttributes(attrs, R.styleable.GlassCardView);
        boolean strong = a.getBoolean(R.styleable.GlassCardView_glassStrong, false);
        topOnly = a.getBoolean(R.styleable.GlassCardView_glassTopOnly, false);
        radius = a.getDimension(R.styleable.GlassCardView_glassRadius, dp(20));
        a.recycle();

        TypedArray theme = context.getTheme().obtainStyledAttributes(
                new int[]{R.attr.glassOpaque});
        opaque = theme.getBoolean(0, false);
        theme.recycle();

        if (opaque) {
            fillTop = ContextCompat.getColor(context, R.color.surface);
            fillBottom = fillTop;
            strokeColor = ContextCompat.getColor(context, R.color.outline);
            highlightColor = 0x00000000;
        } else {
            fillTop = ContextCompat.getColor(context, strong
                    ? R.color.glass_fill_strong : R.color.liquid_fill_top);
            fillBottom = ContextCompat.getColor(context, strong
                    ? R.color.glass_fill_strong : R.color.liquid_fill_bottom);
            strokeColor = ContextCompat.getColor(context, R.color.liquid_stroke);
            highlightColor = ContextCompat.getColor(context, R.color.liquid_highlight);
        }

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(1));
        strokePaint.setColor(strokeColor);
        highlightPaint.setStyle(Paint.Style.STROKE);
        highlightPaint.setStrokeWidth(dp(1));
        shadePaint.setStyle(Paint.Style.STROKE);
        shadePaint.setStrokeWidth(dp(1));
        shadePaint.setColor(ContextCompat.getColor(context, R.color.liquid_shadow));
        sheenPaint.setStyle(Paint.Style.FILL);
        whiteBlobPaint.setStyle(Paint.Style.FILL);
        blueBlobPaint.setStyle(Paint.Style.FILL);
        pinkBlobPaint.setStyle(Paint.Style.FILL);

        setWillNotDraw(false);
        setClipToPadding(false);
        if (!opaque) {
            // 不用 elevation：半透明填充会把背后的阴影透出来，边缘发灰。
            // 玻璃的“浮起感”由顶部受光边 + 底部暗边 + 描边提供。
            setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override
                public void getOutline(android.view.View view,
                                       android.graphics.Outline outline) {
                    // Outline 使用视图本地坐标系，不能用 getLeft()/getTop()
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
                }
            });
            setClipToOutline(true);
        }
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        rebuildShape(w, h);
    }

    private void rebuildShape(int w, int h) {
        float inset = dp(0.5f);
        bounds.set(inset, inset, w - inset, h - inset);
        float top = radius;
        float bottom = topOnly ? 0f : radius;
        radii[0] = top;
        radii[1] = top;
        radii[2] = top;
        radii[3] = top;
        radii[4] = bottom;
        radii[5] = bottom;
        radii[6] = bottom;
        radii[7] = bottom;
        shape.reset();
        shape.addRoundRect(bounds, radii, Path.Direction.CW);

        fillPaint.setShader(new LinearGradient(0, bounds.top, 0,
                Math.max(bounds.top + 1, bounds.bottom), fillTop, fillBottom,
                Shader.TileMode.CLAMP));
        float highlightEnd = bounds.left + bounds.width() * 0.72f;
        highlightPaint.setShader(new LinearGradient(bounds.left, 0,
                Math.max(bounds.left + 1, highlightEnd), 0,
                highlightColor, 0x00FFFFFF, Shader.TileMode.CLAMP));
        if (!opaque) {
            float width = Math.max(1f, (float) w);
            float height = Math.max(1f, (float) h);
            float reach = Math.max(width, height);
            int softWhite = Color.argb(38, 255, 255, 255);
            int softBlue = ContextCompat.getColor(getContext(), R.color.primary);
            softBlue = Color.argb(30, Color.red(softBlue), Color.green(softBlue),
                    Color.blue(softBlue));
            int softPink = ContextCompat.getColor(getContext(), R.color.liquid_pink);
            softPink = Color.argb(18, Color.red(softPink), Color.green(softPink),
                    Color.blue(softPink));
            sheenPaint.setShader(new LinearGradient(-width * 0.18f, height * 0.05f,
                    width * 0.95f, height * 0.95f,
                    new int[]{0x00FFFFFF, 0x24FFFFFF, 0x00FFFFFF},
                    new float[]{0.18f, 0.5f, 0.82f}, Shader.TileMode.CLAMP));
            whiteBlobPaint.setShader(new RadialGradient(width * 0.24f, height * 0.12f,
                    reach * 0.72f, softWhite, 0x00FFFFFF, Shader.TileMode.CLAMP));
            blueBlobPaint.setShader(new RadialGradient(width * 0.82f, height * 0.86f,
                    reach * 0.68f, softBlue, 0x00FFFFFF, Shader.TileMode.CLAMP));
            pinkBlobPaint.setShader(new RadialGradient(width * 0.16f, height * 0.92f,
                    reach * 0.62f, softPink, 0x00FFFFFF, Shader.TileMode.CLAMP));
        }
        invalidateOutline();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        canvas.drawPath(shape, fillPaint);
        if (!opaque) {
            canvas.save();
            canvas.clipPath(shape);
            canvas.drawRect(bounds, whiteBlobPaint);
            canvas.drawRect(bounds, blueBlobPaint);
            canvas.drawRect(bounds, pinkBlobPaint);
            canvas.drawRect(bounds, sheenPaint);
            canvas.restore();
        }
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (bounds.width() <= 0 || bounds.height() <= 0) {
            return;
        }
        if (!opaque) {
            // 顶部受光边：靠左更亮，向右渐隐
            canvas.drawLine(bounds.left + radius * 0.6f, bounds.top + dp(0.5f),
                    bounds.right - radius * 0.6f, bounds.top + dp(0.5f), highlightPaint);
            // 底部暗边：给面板一点厚度
            canvas.drawLine(bounds.left + radius * 0.6f, bounds.bottom - dp(0.5f),
                    bounds.right - radius * 0.6f, bounds.bottom - dp(0.5f), shadePaint);
        }
        canvas.drawPath(shape, strokePaint);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
