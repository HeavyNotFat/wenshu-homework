package cn.cqjszx.wenshu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Point;
import android.graphics.Rect;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.mlkit.vision.barcode.BarcodeScanner;
import com.google.mlkit.vision.barcode.BarcodeScannerOptions;
import com.google.mlkit.vision.barcode.BarcodeScanning;
import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.common.InputImage;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 确认 ML Kit 的包围框和四角坐标都落在旋转后的图像坐标系里。 */
@RunWith(AndroidJUnit4.class)
public class BarcodeCornersTest {

    @Test
    public void cornersAndBoxUseRotatedImageCoordinates() throws Exception {
        // 原图 900x480，顺时针旋转 90 度后变成 480x900；二维码放在原图正中。
        Bitmap frame = Bitmap.createBitmap(900, 480, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(frame);
        canvas.drawColor(Color.WHITE);
        canvas.drawBitmap(qr("WENSHU-CORNER-ROTATE-0001", 300), 300, 90, null);

        BarcodeScanner scanner = BarcodeScanning.getClient(
                new BarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                        .build());
        AtomicReference<List<Barcode>> result = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        scanner.process(InputImage.fromBitmap(frame, 90))
                .addOnSuccessListener(barcodes -> {
                    result.set(barcodes);
                    latch.countDown();
                })
                .addOnFailureListener(error -> latch.countDown());
        assertTrue("ML Kit 超时", latch.await(15, TimeUnit.SECONDS));
        assertNotNull(result.get());
        assertEquals("应识别到一个二维码", 1, result.get().size());

        Barcode barcode = result.get().get(0);
        Rect box = barcode.getBoundingBox();
        assertNotNull(box);
        assertTrue("包围框 x 超出旋转后的宽度：" + box, box.left >= 0 && box.right <= 480);
        assertTrue("包围框 y 超出旋转后的高度：" + box, box.top >= 0 && box.bottom <= 900);
        assertEquals("旋转后二维码应仍在画面中心", 240f, box.exactCenterX(), 20f);
        assertEquals("旋转后二维码应仍在画面中心", 450f, box.exactCenterY(), 20f);

        Point[] corners = barcode.getCornerPoints();
        assertNotNull("二维码应返回四角坐标", corners);
        for (Point corner : corners) {
            assertTrue("角点 x 超出旋转后的宽度：" + corner, corner.x >= 0 && corner.x <= 480);
            assertTrue("角点 y 超出旋转后的高度：" + corner, corner.y >= 0 && corner.y <= 900);
        }
        scanner.close();
    }

    private static Bitmap qr(String text, int size) throws Exception {
        BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size);
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                bitmap.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
            }
        }
        return bitmap;
    }
}
