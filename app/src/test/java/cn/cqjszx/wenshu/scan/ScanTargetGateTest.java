package cn.cqjszx.wenshu.scan;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 稳定帧门限：累计命中同一码若干帧才放行，漏检不计数但也不清空。 */
public class ScanTargetGateTest {

    @Test
    public void releasesOnlyAfterStableFrames() {
        ScanTargetGate gate = new ScanTargetGate(2, 500L);
        assertFalse(gate.accept("code-a", 0L));
        assertTrue(gate.accept("code-a", 50L));
        assertFalse("同一个码稳定后只放行一次", gate.accept("code-a", 100L));
    }

    @Test
    public void changingCodeResetsCounter() {
        ScanTargetGate gate = new ScanTargetGate(2, 500L);
        assertFalse(gate.accept("code-a", 0L));
        assertFalse(gate.accept("code-b", 50L));
        assertTrue(gate.accept("code-b", 100L));
    }

    @Test
    public void missedFramesDoNotDiscardProgress() {
        ScanTargetGate gate = new ScanTargetGate(2, 500L);
        assertFalse(gate.accept("code-a", 0L));
        assertFalse(gate.accept(null, 100L));
        assertTrue(gate.accept("code-a", 200L));
    }

    @Test
    public void codeIsReleasedAgainAfterIdleReset() {
        ScanTargetGate gate = new ScanTargetGate(2, 500L);
        assertFalse(gate.accept("code-a", 0L));
        assertTrue(gate.accept("code-a", 50L));
        assertFalse(gate.accept("code-a", 200L));
        // 间隔超过闲置窗口后重新计数
        assertFalse(gate.accept("code-a", 1000L));
        assertTrue(gate.accept("code-a", 1050L));
    }

    @Test
    public void singleFrameGateReleasesImmediately() {
        ScanTargetGate gate = new ScanTargetGate(1, 500L);
        assertTrue(gate.accept("code-a", 0L));
    }
}
