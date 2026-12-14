package cn.cqjszx.wenshu.util;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Environment;
import android.provider.MediaStore;

import java.io.IOException;
import java.io.OutputStream;

/**
 * 分区存储下的导出入口：统一写入「下载/作业统计」，不申请任何存储权限。
 *
 * <p>API 29 起可直接用 MediaStore 占位插入（IS_PENDING），写完再置为可见，
 * 避免半成品文件被相册或文件管理器扫到。
 */
public final class MediaStoreExport {

    public static final String FOLDER = "作业统计";
    public static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private MediaStoreExport() {
    }

    /** Excel 报表：一次写入，不经过临时文件。 */
    public static Uri saveXlsx(Context context, String displayName, byte[] bytes)
            throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, ensureSuffix(displayName, ".xlsx"));
        values.put(MediaStore.Downloads.MIME_TYPE, XLSX_MIME);
        values.put(MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        return writeContent(context, values, stream -> stream.write(bytes));
    }

    public static Uri savePng(Context context, Bitmap bitmap, String displayName)
            throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, ensureSuffix(displayName, ".png"));
        values.put(MediaStore.Downloads.MIME_TYPE, "image/png");
        values.put(MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        return writeContent(context, values, stream -> {
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) {
                throw new IOException("PNG 编码失败");
            }
        });
    }

    /** PDF 由调用方直接写入流，避免在内存中再复制一份。 */
    public static Uri savePdf(Context context, String displayName, PdfWriter writer)
            throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, ensureSuffix(displayName, ".pdf"));
        values.put(MediaStore.Downloads.MIME_TYPE, "application/pdf");
        values.put(MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        return writeContent(context, values, writer::write);
    }

    public static Uri saveText(Context context, String displayName, String mimeType,
                               String content) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, ensureSuffix(displayName, ".csv"));
        values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
        values.put(MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        byte[] bytes = content.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        return writeContent(context, values, stream -> stream.write(bytes));
    }

    /** 云端下载：MIME 与文件名由服务端记录决定，统一写入「下载/作业统计」。 */
    public static Uri saveBinary(Context context, String displayName, String mimeType,
                                 byte[] bytes) throws IOException {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Downloads.DISPLAY_NAME, ensureSuffix(displayName, ""));
        values.put(MediaStore.Downloads.MIME_TYPE,
                mimeType == null || mimeType.isEmpty() ? XLSX_MIME : mimeType);
        values.put(MediaStore.Downloads.RELATIVE_PATH,
                Environment.DIRECTORY_DOWNLOADS + "/" + FOLDER);
        values.put(MediaStore.Downloads.IS_PENDING, 1);
        return writeContent(context, values, stream -> stream.write(bytes));
    }

    private interface StreamWriter {
        void write(OutputStream stream) throws IOException;
    }

    /** PDF 写入回调；公开是为了让打印模块直接复用写入流程。 */
    public interface PdfWriter {
        void write(OutputStream stream) throws IOException;
    }

    private static Uri writeContent(Context context, ContentValues values, StreamWriter writer)
            throws IOException {
        ContentResolver resolver = context.getContentResolver();
        Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
        if (uri == null) {
            throw new IOException("无法在下载目录创建文件");
        }
        boolean success = false;
        try (OutputStream stream = resolver.openOutputStream(uri)) {
            if (stream == null) {
                throw new IOException("无法写入目标文件");
            }
            writer.write(stream);
            success = true;
        } finally {
            if (!success) {
                resolver.delete(uri, null, null);
            }
        }
        ContentValues done = new ContentValues();
        done.put(MediaStore.Downloads.IS_PENDING, 0);
        resolver.update(uri, done, null, null);
        return uri;
    }

    private static String ensureSuffix(String name, String suffix) {
        return name.toLowerCase().endsWith(suffix) ? name : name + suffix;
    }
}
