package cn.cqjszx.wenshu.scan;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.ByteBuffer;

/** ROI 裁剪产物的结构校验（几何部分依赖 Android Rect，放在仪器测试里验证）。 */
public class RoiCropperTest {

    @Test
    public void neutralChromaIsValidNv21() {
        int width = 8;
        int height = 4;
        int ySize = width * height;
        ByteBuffer buffer = ByteBuffer.allocate(ySize * 3 / 2);
        for (int i = 0; i < ySize; i++) {
            buffer.put((byte) 0xFF);
        }
        while (buffer.position() < buffer.capacity()) {
            buffer.put((byte) 0x80);
        }
        buffer.flip();
        assertTrue(RoiCropper.isNeutralChroma(buffer, width, height));
    }

    @Test
    public void wrongLengthIsRejected() {
        ByteBuffer buffer = ByteBuffer.allocate(10);
        assertFalse(RoiCropper.isNeutralChroma(buffer, 8, 4));
    }

    @Test
    public void nonNeutralChromaIsRejected() {
        int width = 4;
        int height = 2;
        int ySize = width * height;
        ByteBuffer buffer = ByteBuffer.allocate(ySize * 3 / 2);
        for (int i = 0; i < ySize; i++) {
            buffer.put((byte) 0x00);
        }
        while (buffer.position() < buffer.capacity()) {
            buffer.put((byte) 0x7F);
        }
        buffer.flip();
        assertFalse(RoiCropper.isNeutralChroma(buffer, width, height));
    }
}
