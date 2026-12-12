package cn.cqjszx.wenshu.print;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.pdf.PdfDocument;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.print.PageRange;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintDocumentInfo;
import android.print.pdf.PrintedPdfDocument;

import java.util.ArrayList;
import java.util.List;

/**
 * 系统打印服务适配器：逐页渲染、支持取消，单页渲染完立即回收位图以控制内存。
 */
public final class QrSheetPrintAdapter extends PrintDocumentAdapter {

    private final Context context;
    private final List<QrSheetRenderer.Entry> entries;
    private final SheetLayout layout;
    private final String title;
    private final QrSheetRenderer renderer = new QrSheetRenderer();

    private int pageCount;

    public QrSheetPrintAdapter(Context context, List<QrSheetRenderer.Entry> entries,
                               SheetLayout layout, String title) {
        this.context = context.getApplicationContext();
        this.entries = new ArrayList<>(entries);
        this.layout = layout;
        this.title = title;
        this.pageCount = layout.pageCount(entries.size());
    }

    @Override
    public void onLayout(PrintAttributes oldAttributes, PrintAttributes newAttributes,
                         CancellationSignal cancellationSignal, LayoutResultCallback callback,
                         Bundle extras) {
        if (cancellationSignal.isCanceled()) {
            callback.onLayoutCancelled();
            return;
        }
        pageCount = layout.pageCount(entries.size());
        PrintDocumentInfo info = new PrintDocumentInfo.Builder("wenshu-qr-sheet.pdf")
                .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(pageCount)
                .build();
        boolean changed = !newAttributes.equals(oldAttributes) || pageCount <= 0;
        callback.onLayoutFinished(info, changed);
    }

    @Override
    public void onWrite(PageRange[] pages, ParcelFileDescriptor destination,
                        CancellationSignal cancellationSignal, WriteResultCallback callback) {
        PrintedPdfDocument document = new PrintedPdfDocument(context,
                new PrintAttributes.Builder()
                        .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                        .setResolution(new PrintAttributes.Resolution("wenshu", "300dpi", 300, 300))
                        .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                        .build());
        try {
            for (int page = 0; page < pageCount; page++) {
                if (cancellationSignal.isCanceled()) {
                    callback.onWriteCancelled();
                    return;
                }
                if (!containsPage(pages, page)) {
                    continue;
                }
                PdfDocument.PageInfo pageInfo = new PdfDocument.PageInfo.Builder(
                        document.getPageWidth(), document.getPageHeight(), page + 1).create();
                PdfDocument.Page pdfPage = document.startPage(pageInfo);
                Canvas canvas = pdfPage.getCanvas();
                canvas.drawColor(Color.WHITE);

                Bitmap bitmap = renderer.renderPage(
                        QrSheetPdfExporter.slice(entries, layout, page), layout, page, pageCount,
                        title);
                Rect source = new Rect(0, 0, bitmap.getWidth(), bitmap.getHeight());
                RectF target = new RectF(0, 0, document.getPageWidth(), document.getPageHeight());
                canvas.drawBitmap(bitmap, source, target,
                        new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG));
                bitmap.recycle();

                document.finishPage(pdfPage);
            }
            try (ParcelFileDescriptor.AutoCloseOutputStream stream =
                         new ParcelFileDescriptor.AutoCloseOutputStream(destination)) {
                document.writeTo(stream);
            }
            callback.onWriteFinished(new PageRange[]{PageRange.ALL_PAGES});
        } catch (Exception e) {
            callback.onWriteFailed(e.getMessage());
        } finally {
            document.close();
        }
    }

    private static boolean containsPage(PageRange[] pages, int pageIndex) {
        if (pages == null || pages.length == 0) {
            return true;
        }
        for (PageRange range : pages) {
            if (pageIndex >= range.getStart() && pageIndex <= range.getEnd()) {
                return true;
            }
        }
        return false;
    }
}
