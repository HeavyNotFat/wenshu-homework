package cn.cqjszx.wenshu.scan;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 短时效去重队列。
 *
 * <p>同一本作业的二维码会在取景框里停留几十帧，如果每帧都计数，一次扫描会被重复记录。
 * 这里用「键 + 时间戳」的 LRU 表：同一键在 {@code windowMs} 内只放行一次，
 * 窗口过后允许再次识别（例如老师误扫后想重扫同一本）。
 *
 * <p>线程安全，供分析线程与 UI 线程共用。
 */
public final class ScanDedupCache {

    private final long windowMs;
    private final int maxEntries;
    private final LinkedHashMap<String, Long> timestamps;

    public ScanDedupCache(long windowMs, int maxEntries) {
        this.windowMs = windowMs;
        this.maxEntries = Math.max(8, maxEntries);
        this.timestamps = new LinkedHashMap<String, Long>(64, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
                return size() > ScanDedupCache.this.maxEntries;
            }
        };
    }

    public static ScanDedupCache defaults() {
        return new ScanDedupCache(3_000L, 256);
    }

    /**
     * 判断这次识别是否应该被处理。
     *
     * @param key 去重键，可用学生 ID 或二维码原文
     * @return true 表示窗口内首次出现，可以继续处理
     */
    public synchronized boolean accept(String key) {
        if (key == null || key.isEmpty()) {
            return false;
        }
        long now = System.currentTimeMillis();
        Long last = timestamps.get(key);
        if (last != null && now - last < windowMs) {
            return false;
        }
        timestamps.put(key, now);
        prune(now);
        return true;
    }

    /** 允许同一键立即重试（例如解密失败后换帧再试）。 */
    public synchronized void forget(String key) {
        timestamps.remove(key);
    }

    public synchronized void clear() {
        timestamps.clear();
    }

    public synchronized int size() {
        return timestamps.size();
    }

    private void prune(long now) {
        timestamps.entrySet().removeIf(entry -> now - entry.getValue() > windowMs * 4);
    }
}
