package cn.cqjszx.wenshu.util;

import android.content.Context;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

/**
 * 扫码反馈：不同结果用不同震动节奏 + 提示音，老师不用盯屏幕也能判断。
 *
 * <p>ToneGenerator 与 Vibrator 都是系统资源，需在页面销毁时 {@link #release()}。
 */
public final class ScanFeedback {

    private final ToneGenerator toneGenerator;
    private final Vibrator vibrator;
    private final boolean soundEnabled;
    private final boolean vibrationEnabled;

    public ScanFeedback(Context context, boolean soundEnabled, boolean vibrationEnabled) {
        this.soundEnabled = soundEnabled;
        this.vibrationEnabled = vibrationEnabled;
        ToneGenerator generator = null;
        try {
            generator = new ToneGenerator(AudioManager.STREAM_MUSIC, 85);
        } catch (RuntimeException ignored) {
            // 部分机型无提示音通道，退化为仅震动
        }
        this.toneGenerator = generator;
        this.vibrator = resolveVibrator(context);
    }

    private static Vibrator resolveVibrator(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            VibratorManager manager =
                    (VibratorManager) context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
            return manager == null ? null : manager.getDefaultVibrator();
        }
        return (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
    }

    /** 识别成功：短促确认音 + 一次轻震。 */
    public void success() {
        play(ToneGenerator.TONE_PROP_ACK, 120);
        vibrate(45);
    }

    /** 重复扫码：两声短音提示，不打断操作。 */
    public void duplicate() {
        play(ToneGenerator.TONE_PROP_BEEP, 90);
        vibrate(25);
    }

    /** 无效二维码或未知学生：低频长震。 */
    public void error() {
        play(ToneGenerator.TONE_PROP_NACK, 180);
        if (vibrationEnabled && vibrator != null && vibrator.hasVibrator()) {
            vibrator.vibrate(VibrationEffect.createWaveform(new long[]{0, 70, 90, 70}, -1));
        }
    }

    private void play(int tone, int durationMs) {
        if (!soundEnabled || toneGenerator == null) {
            return;
        }
        try {
            toneGenerator.startTone(tone, durationMs);
        } catch (RuntimeException ignored) {
            // 忽略音频通道异常，震动仍然生效
        }
    }

    private void vibrate(long durationMs) {
        if (!vibrationEnabled || vibrator == null || !vibrator.hasVibrator()) {
            return;
        }
        vibrator.vibrate(VibrationEffect.createOneShot(durationMs,
                VibrationEffect.DEFAULT_AMPLITUDE));
    }

    public void release() {
        if (toneGenerator != null) {
            toneGenerator.release();
        }
    }
}
