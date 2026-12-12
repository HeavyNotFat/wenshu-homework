package cn.cqjszx.wenshu.scan;

import android.graphics.Rect;

import androidx.camera.core.ImageProxy;

import java.nio.ByteBuffer;

/**
 * 只取画面中心区域做识别：把 YUV_420_888 的亮度平面裁成一张灰度图，
 * 再补一段中性色度得到合法的 NV21。
 *
 * <p>为什么这么做：真正需要识别的是取景框内的那一块；裁剪后送进 ML Kit 的像素量明显减少，
 * 连续扫描时单帧耗时更稳定。亮度就足够二维码识别，色度填 0x80（灰）即可。
 *
 * <p>缓冲区复用，避免每帧分配几百 KB 触发 GC。
 */
public final class RoiCropper {

    private ByteBuffer nv21;
    private byte[] luminance;
    private byte[] chroma;

    /**
     * 裁剪并编码为 NV21。
     *
     * @param image ImageProxy，格式需为 YUV_420_888
     * @param roi   裁剪区域（原图像素坐标）
     * @return 复用中的直接缓冲区，position=0、limit=有效长度；不可跨帧持有
     */
    public ByteBuffer cropToNv21(ImageProxy image, Rect roi) {
        int width = roi.width();
        int height = roi.height();
        if (width <= 0 || height <= 0) {
            return null;
        }
        int ySize = width * height;
        int totalSize = ySize * 3 / 2;
        if (nv21 == null || nv21.capacity() < totalSize) {
            nv21 = ByteBuffer.allocateDirect(totalSize);
            luminance = new byte[ySize];
            chroma = new byte[totalSize - ySize];
            java.util.Arrays.fill(chroma, (byte) 0x80);
        }

        ImageProxy.PlaneProxy yPlane = image.getPlanes()[0];
        ByteBuffer source = yPlane.getBuffer();
        int rowStride = yPlane.getRowStride();
        int pixelStride = yPlane.getPixelStride();
        if (pixelStride != 1) {
            return null;
        }
        if (roi.left < 0 || roi.top < 0
                || roi.right > image.getWidth() || roi.bottom > image.getHeight()) {
            return null;
        }
        int sourceLimit = source.limit();
        for (int row = 0; row < height; row++) {
            int start = (roi.top + row) * rowStride + roi.left;
            int end = start + width;
            if (end > sourceLimit) {
                return null;
            }
            source.position(start);
            source.get(luminance, row * width, width);
        }

        nv21.clear();
        nv21.put(luminance, 0, ySize);
        nv21.put(chroma, 0, chroma.length);
        nv21.flip();
        return nv21;
    }

    /** 取画面中心的正方形区域，边长比例相对于较短边。 */
    public static Rect centerRoi(int width, int height, float fraction) {
        int side = (int) (Math.min(width, height) * fraction);
        side = Math.max(64, Math.min(side, Math.min(width, height)));
        int centerX = width / 2;
        int centerY = height / 2;
        int left = Math.max(0, centerX - side / 2);
        int top = Math.max(0, centerY - side / 2);
        int right = Math.min(width, left + side);
        int bottom = Math.min(height, top + side);
        return new Rect(left, top, right, bottom);
    }

    /** 供测试与调试确认裁剪结果确实是灰度 NV21。 */
    public static boolean isNeutralChroma(ByteBuffer buffer, int width, int height) {
        int ySize = width * height;
        if (buffer.limit() != ySize * 3 / 2) {
            return false;
        }
        for (int i = ySize; i < buffer.limit(); i++) {
            if (buffer.get(i) != (byte) 0x80) {
                return false;
            }
        }
        return true;
    }
}
