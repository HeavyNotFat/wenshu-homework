package cn.cqjszx.wenshu.print;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;

import java.util.List;

import cn.cqjszx.wenshu.qr.QrEncoder;

/**
 * 把二维码矩阵排到 A4 页面上。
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
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    public QrSheetRenderer() {
        textPaint.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        textPaint.setColor(Color.BLACK);
        smallPaint.setColor(Color.DKGRAY);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setColor(Color.argb(60, 0, 0, 0));
    }

    /**
     * 渲染一整页。
     *
     * @param entries    当前页的条目（已按分页切好）
     * @param layout     版面
     * @param pageIndex  从 0 开始的页码
     * @param pageCount  总页数
     * @param title      页眉标题，通常为「班级名 + 学生二维码」
     * @return 整页位图，调用方负责 recycle
     */
    public Bitmap renderPage(List<Entry> entries, SheetLayout layout, int pageIndex,
                             int pageCount, String title) {
        int dpi = layout.getDpi();
        Bitmap bitmap = Bitmap.createBitmap(layout.getPageWidthPx(),
                layout.getPageHeightPx(), Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.drawColor(Color.WHITE);

        drawHeaderAndFooter(canvas, layout, pageIndex, pageCount, title);

        float tileWidth = layout.getTileWidthPx();
        float tileHeight = layout.getTileHeightPx();
        int qrArea = layout.getQrAreaPx();
        int textHeight = layout.getTextHeightPx();
        textPaint.setTextSize(SheetLayout.mmToPx(3.1f, dpi));
        smallPaint.setTextSize(SheetLayout.mmToPx(2.4f, dpi));
        borderPaint.setStrokeWidth(Math.max(1f, SheetLayout.mmToPx(0.15f, dpi)));

        for (int index = 0; index < entries.size(); index++) {
            Entry entry = entries.get(index);
            float left = layout.tileLeft(index);
            float top = layout.tileTop(index);

            // 裁切辅助线：浅灰细框，方便老师裁成小卡片
            float radius = SheetLayout.mmToPx(1.5f, dpi);
            canvas.drawRoundRect(new RectF(left, top, left + tileWidth, top + tileHeight),
                    radius, radius, borderPaint);

            int modules = entry.matrix.size();
            int modulePx = QrEncoder.bestModuleSize(qrArea, modules,
                    SheetLayout.QUIET_ZONE_MODULES);
            int qrBlock = (modules + SheetLayout.QUIET_ZONE_MODULES * 2) * modulePx;
            float qrLeft = left + (tileWidth - qrBlock) / 2f;
            float qrTop = top + SheetLayout.mmToPx(0.5f, dpi);
            QrEncoder.drawToCanvas(canvas, entry.matrix, qrLeft, qrTop, modulePx,
                    SheetLayout.QUIET_ZONE_MODULES);

            String label = entry.name;
            String number = "学号 " + entry.studentNo;
            float centerX = left + tileWidth / 2f;
            float baseline = top + Math.min(qrArea, qrBlock) + textHeight * 0.62f
                    + SheetLayout.mmToPx(0.2f, dpi);
            textPaint.setTextAlign(Paint.Align.CENTER);
            smallPaint.setTextAlign(Paint.Align.CENTER);
            float labelWidth = textPaint.measureText(label);
            float numberWidth = smallPaint.measureText(number);
            float gap = SheetLayout.mmToPx(1.2f, dpi);
            float totalWidth = labelWidth + gap + numberWidth;
            if (totalWidth <= tileWidth - SheetLayout.mmToPx(1f, dpi)) {
                textPaint.setTextAlign(Paint.Align.RIGHT);
                smallPaint.setTextAlign(Paint.Align.LEFT);
                float start = centerX - totalWidth / 2f;
                canvas.drawText(label, start + labelWidth, baseline, textPaint);
                canvas.drawText(number, start + labelWidth + gap, baseline, smallPaint);
            } else {
                canvas.drawText(label, centerX, baseline, textPaint);
                canvas.drawText(number, centerX,
                        baseline + SheetLayout.mmToPx(3.2f, dpi), smallPaint);
            }
        }
        return bitmap;
    }

    private void drawHeaderAndFooter(Canvas canvas, SheetLayout layout, int pageIndex,
                                     int pageCount, String title) {
        int dpi = layout.getDpi();
        float marginLeft = layout.getContentLeftPx();
        if (title != null && !title.isEmpty()) {
            Paint header = new Paint(Paint.ANTI_ALIAS_FLAG);
            header.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            header.setColor(Color.BLACK);
            header.setTextSize(SheetLayout.mmToPx(3.6f, dpi));
            canvas.drawText(title, marginLeft, SheetLayout.mmToPx(7f, dpi), header);
        }
        Paint footer = new Paint(Paint.ANTI_ALIAS_FLAG);
        footer.setColor(Color.GRAY);
        footer.setTextSize(SheetLayout.mmToPx(2.4f, dpi));
        String pageText = "第 " + (pageIndex + 1) + " / " + pageCount + " 页";
        footer.setTextAlign(Paint.Align.RIGHT);
        canvas.drawText(pageText, layout.getPageWidthPx() - marginLeft,
                layout.getPageHeightPx() - SheetLayout.mmToPx(3f, dpi), footer);
    }

    /** 生成适合屏幕展示的缩略图，避免把 300DPI 大图长期留在内存里。 */
    public Bitmap renderPreview(List<Entry> entries, SheetLayout layout, int pageIndex,
                                int pageCount, String title, int maxWidthPx) {
        float scale = Math.min(1f, maxWidthPx / (float) layout.getPageWidthPx());
        if (scale >= 1f) {
            return renderPage(entries, layout, pageIndex, pageCount, title);
        }
        Bitmap page = renderPage(entries, layout, pageIndex, pageCount, title);
        int width = Math.max(1, Math.round(page.getWidth() * scale));
        int height = Math.max(1, Math.round(page.getHeight() * scale));
        Bitmap scaled = Bitmap.createScaledBitmap(page, width, height, true);
        page.recycle();
        return scaled;
    }
}
