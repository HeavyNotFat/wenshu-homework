package cn.cqjszx.wenshu.print;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.Typeface;

import java.util.List;

import cn.cqjszx.wenshu.qr.QrEncoder;

/**
 * 把二维码矩阵排到 A4 页面上。
 *
 * <p>版面上只有两样东西：铺满内容区的身份框，以及贯穿整张纸的裁剪虚线。
 * 虚线落在卡片边界、也就是两张卡片拼接处的静区中间，所以沿虚线裁开不会切到任何黑块，
 * 而且线一直延伸到纸边，方便对折或压住裁纸刀。
 *
 * <p>所有尺寸都从 {@link SheetLayout} 的 DPI 推导，因此同一份代码既能渲染 300DPI 的打印图，
 * 也能用 110DPI 渲染屏幕预览，版面比例完全一致。
 */
public final class QrSheetRenderer {

    /** 一个待排版的条目。 */
    public static final class Entry {
        public final String studentNo;
        public final String name;
        public final QrEncoder.Matrix matrix;

        public Entry(String studentNo, String name, QrEncoder.Matrix matrix) {
            this.studentNo = studentNo;
            this.name = name;
            this.matrix = matrix;
        }
    }

    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint guidePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public QrSheetRenderer() {
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setColor(Color.BLACK);
        smallPaint.setColor(Color.rgb(0x55, 0x55, 0x55));
        guidePaint.setStyle(Paint.Style.STROKE);
        // 用不透明的浅灰：半透明色在横竖交叉处会叠两次变成深点
        guidePaint.setColor(Color.rgb(0x96, 0x96, 0x96));
    }

    /**
     * 渲染一整页。
     *
     * @param entries 当前页的条目（已按分页切好）
     * @param layout  版面
     * @return 整页位图，调用方负责 recycle
     */
    public Bitmap renderPage(List<Entry> entries, SheetLayout layout) {
        Bitmap bitmap = Bitmap.createBitmap(layout.getPageWidthPx(),
                layout.getPageHeightPx(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);

        drawCutGuides(canvas, layout);
        for (int index = 0; index < entries.size(); index++) {
            drawEntry(canvas, layout, entries.get(index), index);
        }
        return bitmap;
    }

    /** 贯穿整张纸的裁剪虚线：竖线走满页高，横线走满页宽。 */
    private void drawCutGuides(Canvas canvas, SheetLayout layout) {
        int dpi = layout.getDpi();
        guidePaint.setStrokeWidth(Math.max(1f, SheetLayout.mmToPx(0.2f, dpi)));
        guidePaint.setPathEffect(new DashPathEffect(new float[]{
                SheetLayout.mmToPx(2.4f, dpi), SheetLayout.mmToPx(1.6f, dpi)}, 0f));
        int pageHeight = layout.getPageHeightPx();
        int pageWidth = layout.getPageWidthPx();
        for (int column = 0; column <= layout.getColumns(); column++) {
            float x = layout.columnLeft(column);
            canvas.drawLine(x, 0f, x, pageHeight, guidePaint);
        }
        for (int row = 0; row <= layout.getRows(); row++) {
            float y = layout.rowTop(row);
            canvas.drawLine(0f, y, pageWidth, y, guidePaint);
        }
        guidePaint.setPathEffect(null);
    }

    private void drawEntry(Canvas canvas, SheetLayout layout, Entry entry, int index) {
        float cellWidth = layout.getTileWidthPx();
        float cellHeight = layout.getTileHeightPx();
        float labelHeight = layout.getLabelHeightPx();
        int modules = entry.matrix.size();
        int quiet = SheetLayout.QUIET_ZONE_MODULES;
        // 码本身按固定毫米数画，模块尺寸可以是小数；取整只影响像素吸附，不影响带静区的方块大小
        float modulePx = Math.min(SheetLayout.mmToPx(layout.getQrSizeMm(), layout.getDpi()) / modules,
                cellWidth / (modules + quiet * 2f));
        float blockPx = (modules + quiet * 2) * modulePx;
        float qrLeft = layout.tileLeft(index) + (cellWidth - blockPx) / 2f;
        float qrTop = layout.tileTop(index) + (cellHeight - blockPx - labelHeight) / 2f;
        QrEncoder.drawToCanvas(canvas, entry.matrix, qrLeft, qrTop, modulePx, quiet);

        drawLabel(canvas, layout, entry, layout.tileLeft(index), qrTop + blockPx,
                cellWidth, labelHeight);
    }

    /** 姓名 + 学号：放得下就一行，放不下拆两行，仍然横向居中在卡片里。 */
    private void drawLabel(Canvas canvas, SheetLayout layout, Entry entry, float left,
                           float labelTop, float cellWidth, float labelHeight) {
        int dpi = layout.getDpi();
        textPaint.setTextSize(SheetLayout.mmToPx(3.0f, dpi));
        smallPaint.setTextSize(SheetLayout.mmToPx(2.3f, dpi));
        String name = entry.name == null || entry.name.isEmpty() ? entry.studentNo : entry.name;
        String number = "学号 " + entry.studentNo;
        float maxWidth = cellWidth - SheetLayout.mmToPx(2f, dpi);
        float gap = SheetLayout.mmToPx(1.2f, dpi);
        float nameWidth = textPaint.measureText(name);
        float numberWidth = smallPaint.measureText(number);

        if (nameWidth + gap + numberWidth <= maxWidth) {
            float start = left + (cellWidth - (nameWidth + gap + numberWidth)) / 2f;
            float baseline = labelTop + labelHeight * 0.72f;
            textPaint.setTextAlign(Paint.Align.RIGHT);
            smallPaint.setTextAlign(Paint.Align.LEFT);
            canvas.drawText(name, start + nameWidth, baseline, textPaint);
            canvas.drawText(number, start + nameWidth + gap, baseline, smallPaint);
            return;
        }
        if (nameWidth > maxWidth) {
            textPaint.setTextSize(SheetLayout.mmToPx(3.0f, dpi) * (maxWidth / nameWidth));
        }
        textPaint.setTextAlign(Paint.Align.CENTER);
        smallPaint.setTextAlign(Paint.Align.CENTER);
        float centerX = left + cellWidth / 2f;
        canvas.drawText(name, centerX, labelTop + SheetLayout.mmToPx(3.0f, dpi), textPaint);
        canvas.drawText(number, centerX, labelTop + SheetLayout.mmToPx(6.0f, dpi), smallPaint);
    }
}
