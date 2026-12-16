package cn.cqjszx.wenshu.scan;

import java.util.List;

/**
 * 中心准星选码：只把画面中心点落在其内部的那个二维码作为本次扫描目标。
 *
 * <p>不能按「框中心离画面中心最近」来选：手机斜着扫满版二维码时，透视会让
 * 每个码的轴对齐包围框中心偏移，旁边同学的码可能比正对的码更靠近画面中心，
 * 于是扫 A 却记成 B。中心点落在哪个码的四边形内，就只认哪个码，斜扫时也不会串人。
 */
public final class ScanTargetSelector {

    private ScanTargetSelector() {
    }

    /** 归一化到 0..1 的二维码检测框，可带四角坐标。 */
    public static final class Box {
        public final float left;
        public final float top;
        public final float right;
        public final float bottom;
        /** 四角坐标：left/top/right/bottom 顺序，共 8 个浮点数；没有时为 null。 */
        public final float[] corners;

        public Box(float left, float top, float right, float bottom) {
            this(left, top, right, bottom, null);
        }

        public Box(float left, float top, float right, float bottom, float[] corners) {
            this.left = left;
            this.top = top;
            this.right = right;
            this.bottom = bottom;
            this.corners = corners != null && corners.length == 8 ? corners.clone() : null;
        }
    }

    /**
     * 选出包含画面中心点的二维码；多个检测框重叠时取面积较大的那个。
     *
     * :param boxes: 归一化框列表
     * :returns: 目标下标；中心点没有落在任何二维码内时返回 -1
     */
    public static int select(List<Box> boxes) {
        if (boxes == null || boxes.isEmpty()) {
            return -1;
        }
        int best = -1;
        float bestArea = -1f;
        for (int i = 0; i < boxes.size(); i++) {
            Box box = boxes.get(i);
            if (box == null || !containsCenter(box)) {
                continue;
            }
            float area = Math.max(0f, box.right - box.left)
                    * Math.max(0f, box.bottom - box.top);
            if (area > bestArea) {
                best = i;
                bestArea = area;
            }
        }
        return best;
    }

    private static boolean containsCenter(Box box) {
        if (box.corners != null) {
            return containsPoint(box.corners, 0.5f, 0.5f);
        }
        return 0.5f >= box.left && 0.5f <= box.right
                && 0.5f >= box.top && 0.5f <= box.bottom;
    }

    private static boolean containsPoint(float[] corners, float x, float y) {
        boolean inside = false;
        for (int i = 0, j = 3; i < 4; j = i++) {
            float xi = corners[i * 2];
            float yi = corners[i * 2 + 1];
            float xj = corners[j * 2];
            float yj = corners[j * 2 + 1];
            boolean crosses = (yi > y) != (yj > y);
            if (crosses && x < (xj - xi) * (y - yi) / (yj - yi) + xi) {
                inside = !inside;
            }
        }
        return inside;
    }
}
