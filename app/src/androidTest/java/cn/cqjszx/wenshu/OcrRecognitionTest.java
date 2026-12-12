package cn.cqjszx.wenshu;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import cn.cqjszx.wenshu.data.imports.OcrStudentParser;

/** 中文 OCR 模型可用性：合成一张名单图，识别后能解析出学生。 */
@RunWith(AndroidJUnit4.class)
public class OcrRecognitionTest {

    @Test
    public void recognizesChineseRoster() throws Exception {
        Bitmap bitmap = Bitmap.createBitmap(900, 420, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(Color.BLACK);
        paint.setTextSize(64f);
        canvas.drawText("01 张三", 60, 120, paint);
        canvas.drawText("02 李四", 60, 240, paint);
        canvas.drawText("03 王五", 60, 360, paint);

        TextRecognizer recognizer = TextRecognition.getClient(
                new ChineseTextRecognizerOptions.Builder().build());
        CountDownLatch latch = new CountDownLatch(1);
        String[] result = {""};
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener(text -> {
                    result[0] = text.getText();
                    latch.countDown();
                })
                .addOnFailureListener(error -> latch.countDown());
        assertTrue("OCR 超时", latch.await(20, TimeUnit.SECONDS));
        assertFalse(result[0].isEmpty());
        assertTrue("未识别出名单: " + result[0], OcrStudentParser.parse(result[0]).size() >= 2);
        recognizer.close();
    }
}
