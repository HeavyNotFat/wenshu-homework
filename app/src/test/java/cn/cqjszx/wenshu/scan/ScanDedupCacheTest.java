package cn.cqjszx.wenshu.scan;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 去重窗口：同一码在窗口内只放行一次，超时后可重扫。 */
public class ScanDedupCacheTest {

    @Test
    public void sameKeyIsBlockedWithinWindow() {
        ScanDedupCache cache = new ScanDedupCache(1000, 16);
        assertTrue(cache.accept("student-1"));
        assertFalse(cache.accept("student-1"));
        assertFalse(cache.accept("student-1"));
    }

    @Test
    public void differentKeysAreIndependent() {
        ScanDedupCache cache = new ScanDedupCache(1000, 16);
        assertTrue(cache.accept("a"));
        assertTrue(cache.accept("b"));
        assertTrue(cache.accept("c"));
        assertFalse(cache.accept("a"));
    }

    @Test
    public void keyCanBeReusedAfterWindow() throws InterruptedException {
        ScanDedupCache cache = new ScanDedupCache(60, 16);
        assertTrue(cache.accept("x"));
        Thread.sleep(90);
        assertTrue("窗口过期后应允许再次识别", cache.accept("x"));
    }

    @Test
    public void forgetAllowsImmediateRetry() {
        ScanDedupCache cache = new ScanDedupCache(10_000, 16);
        assertTrue(cache.accept("y"));
        cache.forget("y");
        assertTrue(cache.accept("y"));
    }

    @Test
    public void nullAndEmptyKeysAreIgnored() {
        ScanDedupCache cache = new ScanDedupCache(10_000, 16);
        assertFalse(cache.accept(null));
        assertFalse(cache.accept(""));
    }

    @Test
    public void sizeIsBounded() {
        ScanDedupCache cache = new ScanDedupCache(10_000, 8);
        for (int i = 0; i < 100; i++) {
            cache.accept("key-" + i);
        }
        assertTrue("LRU 应限制内存占用", cache.size() <= 8);
    }

    @Test
    public void clearResetsAllKeys() {
        ScanDedupCache cache = new ScanDedupCache(10_000, 16);
        cache.accept("z");
        cache.clear();
        assertTrue(cache.accept("z"));
    }
}
