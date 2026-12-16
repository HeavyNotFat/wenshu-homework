package cn.cqjszx.wenshu.scan;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

/** 中心准星选码：只有画面中心点落在其内部的二维码才算目标。 */
public class ScanTargetSelectorTest {

    private static ScanTargetSelector.Box box(float left, float top, float right, float bottom) {
        return new ScanTargetSelector.Box(left, top, right, bottom);
    }

    private static ScanTargetSelector.Box box(float left, float top, float right, float bottom,
                                              float[] corners) {
        return new ScanTargetSelector.Box(left, top, right, bottom, corners);
    }

    private static ScanTargetSelector.Box square(float cx, float cy, float size) {
        return box(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
    }

    @Test
    public void emptyListHasNoTarget() {
        assertEquals(-1, ScanTargetSelector.select(Collections.emptyList()));
        assertEquals(-1, ScanTargetSelector.select(null));
    }

    @Test
    public void selectsCodeContainingCenterEvenIfOtherBoxCenterIsCloser() {
        // A 覆盖中心，但包围框中心在 0.41；B 更靠近中心却不覆盖中心。
        ScanTargetSelector.Box covering = box(0.30f, 0.45f, 0.52f, 0.55f);
        ScanTargetSelector.Box closerCenter = box(0.51f, 0.49f, 0.53f, 0.51f);
        assertEquals(0, ScanTargetSelector.select(Arrays.asList(covering, closerCenter)));
    }

    @Test
    public void noCodeUnderCenterHasNoTarget() {
        assertEquals(-1, ScanTargetSelector.select(
                Collections.singletonList(square(0.25f, 0.25f, 0.2f))));
        // 即使只有一个码、而且离中心不远，也不盲选
        assertEquals(-1, ScanTargetSelector.select(
                Collections.singletonList(square(0.62f, 0.50f, 0.06f))));
    }

    @Test
    public void cornersWinOverBoundingBox() {
        // 菱形四角：包围框覆盖中心，但四边形本身不覆盖中心
        float[] diamond = {0.40f, 0.25f, 0.55f, 0.40f, 0.40f, 0.55f, 0.25f, 0.40f};
        assertEquals(-1, ScanTargetSelector.select(Collections.singletonList(
                box(0.25f, 0.25f, 0.55f, 0.55f, diamond))));
    }

    @Test
    public void perspectiveQuadContainingCenterIsSelected() {
        float[] trapezoid = {0.42f, 0.42f, 0.58f, 0.42f, 0.60f, 0.58f, 0.30f, 0.58f};
        assertEquals(0, ScanTargetSelector.select(Collections.singletonList(
                box(0.30f, 0.42f, 0.60f, 0.58f, trapezoid))));
    }

    @Test
    public void overlappingCodesPreferLargerOne() {
        ScanTargetSelector.Box small = box(0.40f, 0.40f, 0.60f, 0.60f);
        ScanTargetSelector.Box large = box(0.20f, 0.20f, 0.80f, 0.80f);
        assertEquals(1, ScanTargetSelector.select(Arrays.asList(small, large)));
    }

    @Test
    public void malformedCornersFallBackToBoundingBox() {
        assertEquals(0, ScanTargetSelector.select(Collections.singletonList(
                box(0.40f, 0.40f, 0.60f, 0.60f, new float[]{0.1f, 0.2f, 0.3f}))));
    }
}
