package cn.cqjszx.wenshu.print;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;

import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.util.MediaStoreExport;

/** 把排版结果写成真正的 A4 PDF（595×842pt），一页对应一张打印纸。 */
public final class QrSheetPdfExporter {

    /** A4 的 PostScript 尺寸。 */
    public static final int PAGE_WIDTH_PT = 595;
    public static final int PAGE_HEIGHT_PT = 842;

    private final Context context;
    private final QrSheetRenderer renderer = new QrSheetRenderer();

    public QrSheetPdfExporter(Context context) {
        this.context = context.getApplicationContext();
    }

    /**
     * 导出全部页面到「下载/文枢」。
     *
     * @param entries 全部学生条目
     * @param layout  300DPI 版面
     * @param title   页眉标题
     * @return MediaStore 中的文件 Uri
     */
    public Uri export(List<QrSheetRenderer.Entry> entries, SheetLayout layout, String title,
                      String displayName) throws IOException {
        int pageCount = layout.pageCount(entries.size());
        if (pageCount <= 0) {
            throw new IOException("没有可导出的学生");
        }
        return MediaStoreExport.savePdf(context, displayName, stream -> writePdf(stream, entries,
                layout, title, pageCount));
    }

    private void writePdf(OutputStream stream, List<QrSheetRenderer.Entry> entries,
                          SheetLayout layout, String title, int pageCount) throws IOException {
        PdfDocument document = new PdfDocument();
        try {
            for (int page = 0; page < pageCount; page++) {
                PdfDocument.PageInfo pageInfo = new PdfDocument.PageInfo.Builder(
                        PAGE_WIDTH_PT, PAGE_HEIGHT_PT, page + 1).create();
                PdfDocument.Page pdfPage = document.startPage(pageInfo);
                Canvas canvas = pdfPage.getCanvas();
                canvas.drawColor(Color.WHITE);
                android.graphics.Bitmap bitmap = renderer.renderPage(
                        slice(entries, layout, page), layout, page, pageCount, title);
                android.graphics.Rect source = new android.graphics.Rect(
                        0, 0, bitmap.getWidth(), bitmap.getHeight());
                android.graphics.RectF target =
                        new android.graphics.RectF(0, 0, PAGE_WIDTH_PT, PAGE_HEIGHT_PT);
                Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
                canvas.drawBitmap(bitmap, source, target, paint);
                bitmap.recycle();
                document.finishPage(pdfPage);
            }
            document.writeTo(stream);
        } finally {
            document.close();
        }
    }

    /** 切出某一页对应的条目，供渲染与打印共用。 */
    public static List<QrSheetRenderer.Entry> slice(List<QrSheetRenderer.Entry> entries,
                                                    SheetLayout layout, int pageIndex) {
        int capacity = layout.getPageCapacity();
        int from = pageIndex * capacity;
        int to = Math.min(entries.size(), from + capacity);
        if (from >= entries.size()) {
            return new ArrayList<>();
        }
        return new ArrayList<>(entries.subList(from, to));
    }
}
