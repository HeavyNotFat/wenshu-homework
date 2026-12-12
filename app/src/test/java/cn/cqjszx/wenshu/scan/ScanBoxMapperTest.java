package cn.cqjszx.wenshu.scan;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

/** 归一化二维码框到预览坐标的映射。 */
public class ScanBoxMapperTest {

    private static final float EPSILON = 0.01f;

    @Test
    public void centerStaysCenterForPortraitCrop() {
        float[] out = new float[4];
        // 分析图 9:16，覆盖层更高更窄，按高度铺满、左右裁切
        ScanBoxMapper.map(0.4f, 0.4f, 0.6f, 0.6f, 9f / 16f, 720, 1600, out);
        assertArrayEquals(new float[]{288f, 672f, 432f, 928f}, out, EPSILON);
    }

    @Test
    public void wideViewLetterboxesVertically() {
        float[] out = new float[4];
        // 正方形分析图放进 1000x500 的宽视图，左右铺满、上下留黑边
        ScanBoxMapper.map(0f, 0f, 0.5f, 0.5f, 1f, 1000, 500, out);
        assertArrayEquals(new float[]{250f, 0f, 500f, 250f}, out, EPSILON);
    }

    @Test
    public void degenerateInputFallsBackToZero() {
        float[] out = new float[4];
        ScanBoxMapper.map(0.1f, 0.1f, 0.2f, 0.2f, 0f, 720, 1600, out);
        assertArrayEquals(new float[]{0f, 0f, 0f, 0f}, out, EPSILON);
    }
}
