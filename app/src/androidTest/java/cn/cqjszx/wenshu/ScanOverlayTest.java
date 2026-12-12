package cn.cqjszx.wenshu;

import static org.junit.Assert.assertNotEquals;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.RectF;
import android.view.View;

import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.scan.ScanOverlayView;

/** 验证二维码框确实画在映射后的位置，并输出一张预览图。 */
@RunWith(AndroidJUnit4.class)
public class ScanOverlayTest {

    private static final int WIDTH = 720;
    private static final int HEIGHT = 1600;

    @Test
    public void drawsBoxAtMappedCenter() {
        ScanOverlayView view = new ScanOverlayView(ApplicationProvider.getApplicationContext());
        layout(view);
        view.setDetections(java.util.Collections.singletonList(
                new RectF(0.4f, 0.4f, 0.6f, 0.6f)), 9f / 16f);

        Bitmap bitmap = draw(view, null);
        assertNotEquals(Color.WHITE, bitmap.getPixel(360, 800));
    }

    @Test
    public void rendersBoxesOverQrSheet() throws Exception {
        Context context = ApplicationProvider.getApplicationContext();
        Bitmap sheet = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(sheet);
        canvas.drawColor(Color.WHITE);

        int[][] positions = {{60, 220}, {400, 220}, {230, 700}};
        int size = 200;
        List<RectF> boxes = new ArrayList<>();
        for (int[] position : positions) {
            canvas.drawBitmap(qr("WENSHU-PREVIEW-" + position[0], size),
                    position[0], position[1], null);
            boxes.add(new RectF(
                    position[0] / (float) WIDTH,
                    position[1] / (float) HEIGHT,
                    (position[0] + size) / (float) WIDTH,
                    (position[1] + size) / (float) HEIGHT));
        }

        ScanOverlayView view = new ScanOverlayView(context);
        layout(view);
        view.setDetections(boxes, WIDTH / (float) HEIGHT);
        view.draw(canvas);

        File output = new File(context.getExternalFilesDir(null), "scan-overlay-preview.png");
        try (FileOutputStream stream = new FileOutputStream(output)) {
            sheet.compress(Bitmap.CompressFormat.PNG, 100, stream);
        }
        assertNotEquals(Color.WHITE, sheet.getPixel(160, 320));
    }

    private static Bitmap draw(ScanOverlayView view, Bitmap background) {
        Bitmap bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        if (background != null) {
            canvas.drawBitmap(background, 0, 0, null);
        } else {
            canvas.drawColor(Color.WHITE);
        }
        view.draw(canvas);
        return bitmap;
    }

    private static void layout(View view) {
        view.measure(View.MeasureSpec.makeMeasureSpec(WIDTH, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(HEIGHT, View.MeasureSpec.EXACTLY));
        view.layout(0, 0, WIDTH, HEIGHT);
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
