package cn.cqjszx.wenshu.util;

import android.content.Context;
import android.net.Uri;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.imports.ImportRow;
import cn.cqjszx.wenshu.data.imports.OcrStudentParser;
import cn.cqjszx.wenshu.data.imports.StudentFileParser;
import cn.cqjszx.wenshu.data.repo.AppRepository;

/** 通过 SAF 选中的 Excel/CSV 导入学生：读取、解析、去重入库，全部在 IO 线程完成。 */
public final class StudentImporter {

    public static final String[] MIME_TYPES = {
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "application/vnd.ms-excel",
            "application/octet-stream",
            "text/csv",
            "text/comma-separated-values",
            "text/plain"
    };

    /** 导入结果：成功条数、跳过条数、解析出的总行数。 */
    public static final class Outcome {
        public final AppRepository.ImportResult result;
        public final int parsedRows;
        public final String headerNote;

        Outcome(AppRepository.ImportResult result, int parsedRows, String headerNote) {
            this.result = result;
            this.parsedRows = parsedRows;
            this.headerNote = headerNote;
        }
    }

    private StudentImporter() {
    }

    /** 取 SAF 文件的显示名，用于识别扩展名与提示信息。 */
    public static String queryDisplayName(Context context, Uri uri) {
        try (android.database.Cursor cursor = context.getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    return cursor.getString(index);
                }
            }
        } catch (RuntimeException ignored) {
            // 某些文档提供方不支持查询，退回用路径末段
        }
        return uri.getLastPathSegment();
    }

    public static void importFrom(long classId, Uri uri, String displayName,
                                  Callback<Outcome> callback) {
        WenShuApp app = WenShuApp.get();
        app.repository().run(() -> {
            try {
                Outcome outcome = readAndImport(app, classId, uri, displayName);
                app.executors().main(() -> callback.onSuccess(outcome));
            } catch (Throwable error) {
                app.executors().main(() -> callback.onError(error));
            }
        });
    }

    /** OCR 文本解析后导入。 */
    public static void importFromOcr(long classId, String text, Callback<Outcome> callback) {
        WenShuApp app = WenShuApp.get();
        app.repository().run(() -> {
            try {
                List<ImportRow> rows = OcrStudentParser.parse(text);
                Outcome outcome = importRows(app, classId, rows, "OCR 识别");
                app.executors().main(() -> callback.onSuccess(outcome));
            } catch (Throwable error) {
                app.executors().main(() -> callback.onError(error));
            }
        });
    }

    /** 从 http/https 链接下载 Excel/CSV 后导入。 */
    public static void importFromUrl(long classId, String url, Callback<Outcome> callback) {
        WenShuApp app = WenShuApp.get();
        app.repository().run(() -> {
            try {
                String trimmed = url == null ? "" : url.trim();
                URL parsed = new URL(trimmed);
                String protocol = parsed.getProtocol();
                if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
                    throw new IllegalArgumentException("只支持 http/https 链接");
                }
                byte[] bytes = download(parsed);
                String name = parsed.getPath();
                int slash = name == null ? -1 : name.lastIndexOf('/');
                name = slash >= 0 ? name.substring(slash + 1) : name;
                if (name == null || name.isEmpty() || !name.contains(".")) {
                    name = "students.xlsx";
                }
                StudentFileParser.Result result = StudentFileParser.parse(
                        new ByteArrayInputStream(bytes), name);
                Outcome outcome = importRows(app, classId, result.rows, "链接导入");
                app.executors().main(() -> callback.onSuccess(outcome));
            } catch (Throwable error) {
                app.executors().main(() -> callback.onError(error));
            }
        });
    }

    private static Outcome importRows(WenShuApp app, long classId, List<ImportRow> rows,
                                      String note) throws Exception {
        if (rows == null || rows.isEmpty()) {
            throw new IllegalArgumentException("没有可导入的学生");
        }
        AppRepository.ImportResult result = app.repository()
                .importStudentsBlocking(classId, new ArrayList<>(rows));
        return new Outcome(result, rows.size(), note);
    }

    private static byte[] download(URL url) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) url.openConnection();
            connection.setConnectTimeout(15_000);
            connection.setReadTimeout(20_000);
            connection.setInstanceFollowRedirects(true);
            connection.setRequestProperty("User-Agent", "WenShu/1.0");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalArgumentException("下载失败：HTTP " + code);
            }
            try (InputStream inputStream = connection.getInputStream();
                 ByteArrayOutputStream outputStream = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                int total = 0;
                while ((read = inputStream.read(buffer)) != -1) {
                    total += read;
                    if (total > 12 * 1024 * 1024) {
                        throw new IllegalArgumentException("文件超过 12MB");
                    }
                    outputStream.write(buffer, 0, read);
                }
                return outputStream.toByteArray();
            }
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static Outcome readAndImport(WenShuApp app, long classId, Uri uri,
                                         String displayName) throws Exception {
        Context context = app.getApplicationContext();
        String name = displayName;
        if (name == null || name.isEmpty()) {
            name = uri.getLastPathSegment();
        }
        StudentFileParser.Result parsed;
        try (InputStream inputStream = context.getContentResolver().openInputStream(uri)) {
            if (inputStream == null) {
                throw new IllegalArgumentException("无法读取所选文件");
            }
            parsed = StudentFileParser.parse(inputStream, name);
        }
        List<ImportRow> rows = parsed.rows;
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("表格里没有可导入的学生");
        }
        AppRepository.ImportResult result = app.repository()
                .importStudentsBlocking(classId, rows);
        return new Outcome(result, rows.size(), parsed.headerNote);
    }
}
