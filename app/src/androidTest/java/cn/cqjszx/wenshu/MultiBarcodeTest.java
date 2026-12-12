package cn.cqjszx.wenshu;

import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Color;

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

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** 验证单帧能同时识别多个二维码。 */
@RunWith(AndroidJUnit4.class)
public class MultiBarcodeTest {

    @Test
    public void detectsTwoQrCodesInOneFrame() throws Exception {
        Bitmap left = qr("WENSHU-MULTI-LEFT-0001", 360);
        Bitmap right = qr("WENSHU-MULTI-RIGHT-0002", 360);
        Bitmap frame = Bitmap.createBitmap(900, 480, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas canvas = new android.graphics.Canvas(frame);
        canvas.drawColor(Color.WHITE);
        canvas.drawBitmap(left, 40, 60, null);
        canvas.drawBitmap(right, 500, 60, null);

        BarcodeScanner scanner = BarcodeScanning.getClient(
                new BarcodeScannerOptions.Builder()
                        .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                        .build());
        CountDownLatch latch = new CountDownLatch(1);
        Set<String> values = new HashSet<>();
        scanner.process(InputImage.fromBitmap(frame, 0))
                .addOnSuccessListener(barcodes -> {
                    for (Barcode barcode : barcodes) {
                        if (barcode.getRawValue() != null) {
                            values.add(barcode.getRawValue());
                        }
                    }
                    latch.countDown();
                })
                .addOnFailureListener(error -> latch.countDown());

        assertTrue("ML Kit 超时", latch.await(15, TimeUnit.SECONDS));
        assertTrue("只识别到 " + values.size() + " 个二维码: " + values, values.size() >= 2);
        assertTrue(values.contains("WENSHU-MULTI-LEFT-0001"));
        assertTrue(values.contains("WENSHU-MULTI-RIGHT-0002"));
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
