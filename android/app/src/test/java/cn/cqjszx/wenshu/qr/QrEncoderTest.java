package cn.cqjszx.wenshu.qr;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

/** 二维码矩阵生成：只验证纯 Java 部分，位图绘制交给界面验证。 */
public class QrEncoderTest {

    @Test
    public void buildsSquareMatrixWithDarkModules() {
        QrEncoder.Matrix matrix = QrEncoder.build("WS1-test-payload-0123456789");
        assertTrue("二维码边长应在 21~57 模块之间", matrix.size() >= 21 && matrix.size() <= 57);
        int dark = darkCount(matrix);
        assertTrue("应有黑色模块", dark > 0);
        assertTrue("不应全黑", dark < matrix.size() * matrix.size());
    }

    private static int darkCount(QrEncoder.Matrix matrix) {
        int count = 0;
        for (int y = 0; y < matrix.size(); y++) {
            for (int x = 0; x < matrix.size(); x++) {
                if (matrix.isDark(x, y)) {
                    count++;
                }
            }
        }
        return count;
    }

    @Test
    public void sizeGrowsWithContentLength() {
        QrEncoder.Matrix small = QrEncoder.build("a".repeat(20));
        QrEncoder.Matrix large = QrEncoder.build("a".repeat(300));
        assertTrue("内容越长版本越大", large.size() > small.size());
    }

    @Test
    public void sameContentProducesSameSize() {
        String payload = "WS1-abcdefghijklmnopqrstuvwxyz-0123456789";
        assertEquals(QrEncoder.build(payload).size(), QrEncoder.build(payload).size());
    }

    @Test
    public void chineseContentIsEncoded() {
        QrEncoder.Matrix matrix = QrEncoder.build("文枢测试内容");
        assertTrue(matrix.size() >= 21);
        assertTrue(darkCount(matrix) > 0);
    }

    @Test
    public void oversizedContentIsRejected() {
        try {
            QrEncoder.build("a".repeat(4000));
            fail("超出容量应抛异常");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("二维码"));
        }
    }

    @Test
    public void emptyAndOutOfRangeLookupsAreSafe() {
        QrEncoder.Matrix matrix = QrEncoder.build("WS1-x");
        assertTrue(!matrix.isDark(-1, 0));
        assertTrue(!matrix.isDark(0, -1));
        assertTrue(!matrix.isDark(matrix.size(), 0));
        assertNotEquals(0, matrix.size());
    }
}
