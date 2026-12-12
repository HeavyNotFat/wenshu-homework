package cn.cqjszx.wenshu.scan;

/**
 * 把归一化图片坐标映射到 PreviewView 的 FILL_CENTER 显示坐标。
 *
 * <p>相机分析图与预览可能分辨率不同，但宽高比一致；按比例缩放并居中裁切即可对齐。
 * 这里只用 float，便于 JVM 单元测试。
 */
public final class ScanBoxMapper {

    private ScanBoxMapper() {
    }

    /**
     * 映射一个归一化矩形。
     *
     * @param left 0..1
     * @param top 0..1
     * @param right 0..1
     * @param bottom 0..1
     * @param imageAspect 分析图宽高比
     * @param viewWidth 覆盖层宽
     * @param viewHeight 覆盖层高
     * @param out 长度至少 4 的输出数组
     */
    public static void map(float left, float top, float right, float bottom,
                           float imageAspect, int viewWidth, int viewHeight, float[] out) {
        if (imageAspect <= 0f || viewWidth <= 0 || viewHeight <= 0) {
            out[0] = out[1] = out[2] = out[3] = 0f;
            return;
        }
        float viewAspect = viewWidth / (float) viewHeight;
        float mappedWidth;
        float mappedHeight;
        float offsetX;
        float offsetY;
        if (viewAspect > imageAspect) {
            mappedHeight = viewHeight;
            mappedWidth = imageAspect * viewHeight;
            offsetX = (viewWidth - mappedWidth) / 2f;
            offsetY = 0f;
        } else {
            mappedWidth = viewWidth;
            mappedHeight = viewWidth / imageAspect;
            offsetX = 0f;
            offsetY = (viewHeight - mappedHeight) / 2f;
        }
        out[0] = offsetX + left * mappedWidth;
        out[1] = offsetY + top * mappedHeight;
        out[2] = offsetX + right * mappedWidth;
        out[3] = offsetY + bottom * mappedHeight;
    }
}
