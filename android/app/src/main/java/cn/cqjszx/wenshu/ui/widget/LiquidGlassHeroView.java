package cn.cqjszx.wenshu.ui.widget;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ViewOutlineProvider;
import android.view.animation.LinearInterpolator;
import android.widget.LinearLayout;

import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import cn.cqjszx.wenshu.R;

public final class LiquidGlassHeroView extends LinearLayout {

    private static final long FLOW_DURATION_MS = 11000L;
    private static final long INTRO_FLOW_MS = 2600L;
    private static final long TOUCH_IDLE_MS = 720L;
    private static final long SCROLL_IDLE_MS = 360L;

    private final Handler idleHandler = new Handler(Looper.getMainLooper());
    private ValueAnimator animator;
    private boolean touching;
    private final Runnable idlePause = () -> {
        if (!touching && animator != null && animator.isStarted()) {
            animator.pause();
        }
    };

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint whiteBlobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint blueBlobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pinkBlobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint touchPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint topGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bottomShadePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tintRingPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private final Path clipPath = new Path();
    private final Matrix shaderMatrix = new Matrix();

    private final float radius;
    private final boolean opaque;
    private final boolean dark;
    private final int fillTop;
    private final int fillBottom;
    private final int strokeColor;
    private final int highlightColor;
    private final int shadowColor;
    private final int sheenColor;

    private boolean motionPaused;
    private float phase = 0.31f;
    private float touchStrength;
    private float touchX;
    private float touchY;
    private float scrollImpulse;

    public LiquidGlassHeroView(Context context) {
        this(context, null);
    }

    public LiquidGlassHeroView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidGlassHeroView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        radius = dp(30);
        dark = (context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        android.content.res.TypedArray theme = context.getTheme().obtainStyledAttributes(
                new int[]{R.attr.glassOpaque});
        opaque = theme.getBoolean(0, false);
        theme.recycle();

        if (opaque) {
            fillTop = ContextCompat.getColor(context, R.color.surface);
            fillBottom = fillTop;
            strokeColor = ContextCompat.getColor(context, R.color.outline);
            highlightColor = 0;
            shadowColor = 0;
            sheenColor = 0;
        } else {
            fillTop = ContextCompat.getColor(context, R.color.liquid_fill_top);
            fillBottom = ContextCompat.getColor(context, R.color.liquid_fill_bottom);
            strokeColor = ContextCompat.getColor(context, R.color.liquid_stroke);
            highlightColor = ContextCompat.getColor(context, R.color.liquid_highlight);
            shadowColor = ContextCompat.getColor(context, R.color.liquid_shadow);
            sheenColor = ContextCompat.getColor(context, R.color.liquid_sheen);
        }

        fillPaint.setStyle(Paint.Style.FILL);
        sheenPaint.setStyle(Paint.Style.FILL);
        whiteBlobPaint.setStyle(Paint.Style.FILL);
        blueBlobPaint.setStyle(Paint.Style.FILL);
        pinkBlobPaint.setStyle(Paint.Style.FILL);
        touchPaint.setStyle(Paint.Style.FILL);
        topGlowPaint.setStyle(Paint.Style.STROKE);
        topGlowPaint.setStrokeWidth(dp(1f));
        bottomShadePaint.setStyle(Paint.Style.STROKE);
        bottomShadePaint.setStrokeWidth(dp(1f));
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(dp(1f));
        borderPaint.setColor(strokeColor);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeWidth(dp(1.4f));
        ringPaint.setColor(Color.WHITE);
        tintRingPaint.setStyle(Paint.Style.STROKE);
        tintRingPaint.setStrokeWidth(dp(1f));
        tintRingPaint.setColor(ContextCompat.getColor(context, R.color.primary));
        bottomShadePaint.setColor(shadowColor);

        setWillNotDraw(false);
        setClipToPadding(false);
        setClipToOutline(true);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(android.view.View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
    }

    public void setMotionPaused(boolean paused) {
        motionPaused = paused;
        if (opaque) {
            return;
        }
        if (paused) {
            idleHandler.removeCallbacks(idlePause);
            if (animator != null && animator.isStarted()) {
                animator.pause();
            }
            return;
        }
        wakeMotion(INTRO_FLOW_MS);
    }

    private void wakeMotion(long idleDelay) {
        if (opaque || motionPaused) {
            return;
        }
        idleHandler.removeCallbacks(idlePause);
        if (animator == null) {
            startMotion();
        } else if (animator.isPaused()) {
            animator.resume();
        }
        idleHandler.postDelayed(idlePause, idleDelay);
    }

    public void onListScrolled(int dx, int dy) {
        if (opaque || dy == 0) {
            return;
        }
        float delta = (float) dy / Math.max(1, getHeight());
        scrollImpulse = Math.max(-1f, Math.min(1f, scrollImpulse + delta * 1.8f));
        wakeMotion(SCROLL_IDLE_MS);
        if (animator == null || !animator.isStarted()) {
            invalidate();
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!motionPaused) {
            wakeMotion(INTRO_FLOW_MS);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        idleHandler.removeCallbacks(idlePause);
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        super.onDetachedFromWindow();
    }

    private void startMotion() {
        if (opaque || animator != null || !isAttachedToWindow()
                || !ValueAnimator.areAnimatorsEnabled()) {
            return;
        }
        ValueAnimator valueAnimator = ValueAnimator.ofFloat(0f, 1f);
        valueAnimator.setDuration(FLOW_DURATION_MS);
        valueAnimator.setRepeatCount(ValueAnimator.INFINITE);
        valueAnimator.setInterpolator(new LinearInterpolator());
        valueAnimator.setFrameDelay(32L);
        valueAnimator.addUpdateListener(animation -> {
            phase = (float) animation.getAnimatedValue();
            float target = touching ? 1f : 0f;
            touchStrength += (target - touchStrength) * (touching ? 0.22f : 0.11f);
            if (Math.abs(target - touchStrength) < 0.002f) {
                touchStrength = target;
            }
            scrollImpulse *= 0.93f;
            invalidate();
        });
        animator = valueAnimator;
        valueAnimator.start();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (!opaque) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                touching = true;
                updateTouch(event);
                wakeMotion(TOUCH_IDLE_MS);
            } else if (action == MotionEvent.ACTION_MOVE) {
                updateTouch(event);
            } else if (action == MotionEvent.ACTION_UP
                    || action == MotionEvent.ACTION_CANCEL) {
                touching = false;
                wakeMotion(TOUCH_IDLE_MS);
            }
            if (action != MotionEvent.ACTION_MOVE
                    && (animator == null || !animator.isStarted())) {
                invalidate();
            }
        }
        return super.dispatchTouchEvent(event);
    }

    private void updateTouch(MotionEvent event) {
        touchX = Math.max(0f, Math.min(getWidth(), event.getX()));
        touchY = Math.max(0f, Math.min(getHeight(), event.getY()));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) {
            return;
        }
        bounds.set(0f, 0f, w, h);
        clipPath.reset();
        clipPath.addRoundRect(bounds, radius, radius, Path.Direction.CW);
        if (touchX == 0f && touchY == 0f) {
            touchX = w / 2f;
            touchY = h / 2f;
        }
        if (opaque) {
            fillPaint.setShader(null);
            fillPaint.setColor(fillTop);
            return;
        }
        float blobRadius = Math.max(h * 1.25f, dp(78));
        float bandHalf = Math.max(h * 1.02f, dp(68));
        int peakAlpha = Color.alpha(sheenColor);
        sheenPaint.setShader(new LinearGradient(-bandHalf, 0f, bandHalf, 0f,
                new int[]{ColorUtils.setAlphaComponent(Color.WHITE, 0),
                        ColorUtils.setAlphaComponent(Color.WHITE, peakAlpha),
                        ColorUtils.setAlphaComponent(Color.WHITE, 0)},
                new float[]{0.22f, 0.5f, 0.78f}, Shader.TileMode.CLAMP));
        fillPaint.setShader(new LinearGradient(0f, 0f, 0f, h,
                fillTop, fillBottom, Shader.TileMode.CLAMP));
        whiteBlobPaint.setShader(new RadialGradient(0f, 0f, blobRadius,
                new int[]{Color.WHITE, Color.WHITE,
                        ColorUtils.setAlphaComponent(Color.WHITE, 0)},
                new float[]{0f, 0.28f, 1f}, Shader.TileMode.CLAMP));
        int blue = ContextCompat.getColor(getContext(), R.color.primary);
        blueBlobPaint.setShader(new RadialGradient(0f, 0f, blobRadius * 0.94f,
                new int[]{blue, blue, ColorUtils.setAlphaComponent(blue, 0)},
                new float[]{0f, 0.3f, 1f}, Shader.TileMode.CLAMP));
        int pink = ContextCompat.getColor(getContext(), R.color.liquid_pink);
        pinkBlobPaint.setShader(new RadialGradient(0f, 0f, blobRadius * 0.86f,
                new int[]{pink, pink, ColorUtils.setAlphaComponent(pink, 0)},
                new float[]{0f, 0.3f, 1f}, Shader.TileMode.CLAMP));
        touchPaint.setShader(new RadialGradient(0f, 0f, dp(92),
                new int[]{Color.WHITE, ColorUtils.setAlphaComponent(Color.WHITE, 0)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        topGlowPaint.setShader(new LinearGradient(0f, 0f, Math.max(1f, w * 0.82f), 0f,
                new int[]{highlightColor, ColorUtils.setAlphaComponent(highlightColor, 0)},
                new float[]{0f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (getWidth() <= 0 || getHeight() <= 0) {
            return;
        }
        if (opaque) {
            canvas.drawRoundRect(bounds, radius, radius, fillPaint);
            canvas.drawRoundRect(bounds, radius, radius, borderPaint);
            return;
        }

        float w = getWidth();
        float h = getHeight();
        float angle = phase * (float) (Math.PI * 2f);
        float strength = touchStrength;
        float pullX = (touchX - w / 2f) * 0.34f * strength;
        float pullY = (touchY - h / 2f) * 0.26f * strength;
        float scrollX = scrollImpulse * w * 0.09f;

        canvas.drawRoundRect(bounds, radius, radius, fillPaint);
        drawBlob(canvas, whiteBlobPaint,
                w * (0.26f + 0.08f * (float) Math.sin(angle))
                        + pullX * 0.7f + scrollX,
                h * (0.18f + 0.16f * (float) Math.cos(angle * 0.8f)) + pullY * 0.6f,
                30 + (int) (12 * (float) Math.sin(angle * 0.7f + 1.2f)) + (int) (18 * strength));
        drawBlob(canvas, blueBlobPaint,
                w * (0.68f + 0.10f * (float) Math.cos(angle * 0.75f))
                        + pullX * 1.3f - scrollX,
                h * (0.36f + 0.20f * (float) Math.sin(angle + 1.7f)) + pullY * 1.2f,
                15 + (int) (5 * (float) Math.sin(angle + 0.4f)) + (int) (12 * strength));
        drawBlob(canvas, pinkBlobPaint,
                w * (0.46f + 0.16f * (float) Math.sin(angle * 0.9f + 2.1f))
                        + pullX * 1.1f + scrollX * 0.6f,
                h * (0.68f + 0.18f * (float) Math.cos(angle * 0.65f + 0.8f)) + pullY,
                10 + (int) (4 * (float) Math.cos(angle * 0.8f)) + (int) (9 * strength));

        shaderMatrix.reset();
        shaderMatrix.setRotate(-20f + scrollImpulse * 7f
                + (touchX - w / 2f) / Math.max(1f, w) * 14f * strength);
        shaderMatrix.postTranslate(
                w * 0.5f + w * 0.64f * (float) Math.sin(angle),
                h * 0.5f + (touchY - h * 0.5f) * 0.18f * strength);
        sheenPaint.getShader().setLocalMatrix(shaderMatrix);
        canvas.drawRoundRect(bounds, radius, radius, sheenPaint);

        if (strength > 0.02f) {
            shaderMatrix.reset();
            shaderMatrix.setTranslate(touchX, touchY);
            touchPaint.getShader().setLocalMatrix(shaderMatrix);
            touchPaint.setAlpha(Math.round((dark ? 68f : 54f) * strength));
            canvas.drawRoundRect(bounds, radius, radius, touchPaint);
            canvas.save();
            canvas.clipPath(clipPath);
            ringPaint.setAlpha(Math.round(96f * strength));
            canvas.drawCircle(touchX, touchY, dp(25) * (0.86f + 0.28f * strength), ringPaint);
            tintRingPaint.setAlpha(Math.round(52f * strength));
            canvas.drawCircle(touchX, touchY, dp(29) * (0.86f + 0.28f * strength),
                    tintRingPaint);
            canvas.restore();
        }

        canvas.drawRoundRect(bounds, radius, radius, bottomShadePaint);
        canvas.drawLine(bounds.left + radius * 0.55f, bounds.top + dp(0.9f),
                bounds.right - radius * 0.55f, bounds.top + dp(0.9f), topGlowPaint);
        canvas.drawRoundRect(bounds, radius, radius, borderPaint);
    }

    private void drawBlob(Canvas canvas, Paint paint, float x, float y, int alpha) {
        shaderMatrix.reset();
        shaderMatrix.setTranslate(x, y);
        paint.getShader().setLocalMatrix(shaderMatrix);
        paint.setAlpha(Math.max(0, Math.min(255, alpha)));
        canvas.drawRoundRect(bounds, radius, radius, paint);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
