package cn.cqjszx.wenshu.scan;

/**
 * 稳定帧门限：同一个二维码在中心十字准星下累计命中若干帧后才放行一次。
 *
 * <p>手机扫过一页码时，中途经过的码也可能在某帧恰好落到画面中心；要求稳定命中两帧，
 * 可以过滤掉这种「路过」的码。漏检一两帧不会清空计数，避免 40cm 远距离轻微模糊时
 * 反而扫不出来；目标消失超过闲置窗口后重新计数。
 */
public final class ScanTargetGate {

    public static final int DEFAULT_STABLE_FRAMES = 2;
    public static final long DEFAULT_IDLE_RESET_MS = 500L;

    private final int stableFrames;
    private final long idleResetMs;
    private String candidate;
    private int frames;
    private boolean released;
    private long lastSeenAt;

    public ScanTargetGate() {
        this(DEFAULT_STABLE_FRAMES, DEFAULT_IDLE_RESET_MS);
    }

    public ScanTargetGate(int stableFrames, long idleResetMs) {
        this.stableFrames = Math.max(1, stableFrames);
        this.idleResetMs = Math.max(1L, idleResetMs);
    }

    /**
     * 输入当前帧的目标码，判断是否应该处理。
     *
     * :param key: 目标二维码原文，空值表示当前没有目标
     * :returns: true 表示刚刚稳定命中，可以处理；同一个码在换开或消失前只会返回一次 true
     */
    public boolean accept(String key) {
        return accept(key, System.currentTimeMillis());
    }

    /**
     * 带显式时间的版本，便于单元测试。
     *
     * :param key: 目标二维码原文，空值表示当前没有目标
     * :param nowMillis: 当前时间（毫秒）
     * :returns: true 表示刚刚稳定命中
     */
    public boolean accept(String key, long nowMillis) {
        if (key == null || key.isEmpty()) {
            if (candidate != null && nowMillis - lastSeenAt > idleResetMs) {
                reset();
            }
            return false;
        }
        if (!key.equals(candidate) || nowMillis - lastSeenAt > idleResetMs) {
            candidate = key;
            frames = 1;
            released = false;
        } else {
            frames++;
        }
        lastSeenAt = nowMillis;
        if (released || frames < stableFrames) {
            return false;
        }
        released = true;
        return true;
    }

    public void reset() {
        candidate = null;
        frames = 0;
        released = false;
        lastSeenAt = 0L;
    }
}
