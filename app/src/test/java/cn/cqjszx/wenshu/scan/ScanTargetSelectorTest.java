package cn.cqjszx.wenshu.scan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** 中心取景框选码：一帧多码时只认框内离中心最近的那一个。 */
public class ScanTargetSelectorTest {

    private static ScanTargetSelector.Box box(float left, float top, float right, float bottom) {
        return new ScanTargetSelector.Box(left, top, right, bottom);
    }

    private static ScanTargetSelector.Box square(float cx, float cy, float size) {
        return box(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
    }

    @Test
    public void emptyListHasNoTarget() {
        assertEquals(-1, ScanTargetSelector.select(Collections.emptyList(), 9f / 16f));
        assertEquals(-1, ScanTargetSelector.select(null, 9f / 16f));
    }

    @Test
    public void picksCodeClosestToCenter() {
        float aspect = 9f / 16f;
        int index = ScanTargetSelector.select(Arrays.asList(
                square(0.20f, 0.50f, 0.08f),
                square(0.55f, 0.50f, 0.08f),
                square(0.50f, 0.60f, 0.08f)), aspect);
        assertEquals(1, index);
    }

    @Test
    public void codeOutsideCenterFrameIsIgnored() {
        float aspect = 9f / 16f;
        // 中心框半宽 0.25；这个码中心 x=0.85，不在框内
        assertEquals(-1, ScanTargetSelector.select(
                Collections.singletonList(square(0.85f, 0.50f, 0.08f)), aspect));
    }

    @Test
    public void centerFrameUsesSquareGeometry() {
        float aspect = 9f / 16f;
        // 同一行上，框的纵向范围是 0.5 ± 0.25 * aspect ≈ 0.36..0.64
        assertEquals(-1, ScanTargetSelector.select(
                Collections.singletonList(square(0.5f, 0.80f, 0.06f)), aspect));
        assertEquals(0, ScanTargetSelector.select(
                Collections.singletonList(square(0.5f, 0.60f, 0.06f)), aspect));
    }

    @Test
    public void equidistantCodesPreferLargerOne() {
        float aspect = 9f / 16f;
        int index = ScanTargetSelector.select(Arrays.asList(
                square(0.45f, 0.50f, 0.04f),
                square(0.55f, 0.50f, 0.10f)), aspect);
        assertEquals(1, index);
    }

    @Test
    public void invalidAspectHasNoTarget() {
        assertEquals(-1, ScanTargetSelector.select(
                Collections.singletonList(square(0.5f, 0.5f, 0.1f)), 0f));
    }

    @Test
    public void frameBoundariesAreInclusive() {
        assertTrue(ScanTargetSelector.select(
                Collections.singletonList(square(0.25f, 0.5f, 0.04f)), 9f / 16f) == 0);
        assertFalse(ScanTargetSelector.select(
                Collections.singletonList(square(0.249f, 0.5f, 0.04f)), 9f / 16f) >= 0);
    }
}
