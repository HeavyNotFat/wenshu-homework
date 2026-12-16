package cn.cqjszx.wenshu.scan;

import java.util.List;

/**
 * 中心取景框目标选择：只把落在中央取景框内、离画面中心最近的二维码作为本次扫描目标。
 *
 * <p>一页二维码打印得很密时，同一帧里可能同时出现多张码。整帧都识别会把旁边同学的码
 * 一起记到账上，界面又只显示最后一次结果，看起来就像扫出了别人的名字；
 * 这里限定一次只认取景框里的一个。
 */
public final class ScanTargetSelector {

    /** 中心取景框边长占分析图短边的比例。 */
    public static final float TARGET_SIZE = 0.5f;

    private ScanTargetSelector() {
    }

    /** 归一化到 0..1 的二维码框。 */
    public static final class Box {
        public final float left;
        public final float top;
        public final float right;
        public final float bottom;

        public Box(float left, float top, float right, float bottom) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
        }
    }

    /**
     * 选出中心取景框内离画面中心最近的二维码。
     *
     * :param boxes: 归一化框列表
     * :param imageAspect: 分析图宽高比（宽 / 高）
     * :returns: 目标下标；没有落在取景框内的码时返回 -1
     */
    public static int select(List<Box> boxes, float imageAspect) {
        if (boxes == null || boxes.isEmpty() || imageAspect <= 0f) {
            return -1;
        }
        float halfWidth = TARGET_SIZE / 2f;
        float halfHeight = TARGET_SIZE * imageAspect / 2f;
        int best = -1;
        float bestDistance = Float.MAX_VALUE;
        float bestArea = -1f;
        for (int i = 0; i < boxes.size(); i++) {
            Box box = boxes.get(i);
            if (box == null) {
                continue;
            }
            float dx = (box.left + box.right) / 2f - 0.5f;
            float dy = (box.top + box.bottom) / 2f - 0.5f;
            if (Math.abs(dx) > halfWidth || Math.abs(dy) > halfHeight) {
                continue;
            }
            // y 轴按图高归一化，换算成与 x 同尺度后再比较距离
            float distance = dx * dx + (dy / imageAspect) * (dy / imageAspect);
            float area = Math.max(0f, box.right - box.left)
                    * Math.max(0f, box.bottom - box.top) / imageAspect;
            if (distance < bestDistance
                    || (distance == bestDistance && area > bestArea)) {
                best = i;
                bestDistance = distance;
                bestArea = area;
            }
        }
        return best;
    }
}
