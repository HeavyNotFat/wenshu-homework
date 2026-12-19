package cn.cqjszx.wenshu.cloud;

import android.content.Context;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.crypto.KeyDerivation;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.net.ApiClient;

/**
 * 云存储文件接口。
 *
 * <p>上传走与同步相同的 AES-256-GCM 信封：文件内容在客户端加密后 Base64 放进请求体，
 * 服务端解封后写入站点目录（该目录在 nginx 上整段拒绝访问），下载同样只能凭令牌。
 */
public final class CloudFilesClient {

    /** 单文件上限；导出文件通常几十 KB，这里留足余量也避免 Base64 撑爆内存。 */
    public static final long MAX_UPLOAD_BYTES = 20L * 1024 * 1024;

    private final AppPrefs prefs;

    public CloudFilesClient(AppPrefs prefs) {
        this.prefs = prefs;
    }

    /** 用量信息，用于列表页顶部的配额条。 */
    public static final class Storage {
        public final long usedBytes;
        public final long quotaBytes;
        public final int fileCount;

        Storage(long usedBytes, long quotaBytes, int fileCount) {
            this.usedBytes = usedBytes;
            this.quotaBytes = quotaBytes;
            this.fileCount = fileCount;
        }

        public static Storage from(JSONObject json) {
            if (json == null) {
                return new Storage(0L, 0L, 0);
            }
            return new Storage(json.optLong("usedBytes", 0L),
                    json.optLong("quotaBytes", 0L), json.optInt("fileCount", 0));
        }

        public int percent() {
            if (quotaBytes <= 0) {
                return 0;
            }
            return (int) Math.min(100L, usedBytes * 100L / quotaBytes);
        }
    }

    public static final class Page {
        public final List<CloudFile> files;
        public final Storage storage;

        Page(List<CloudFile> files, Storage storage) {
            this.files = files;
            this.storage = storage;
        }
    }

    private ApiClient api() {
        return new ApiClient(prefs.getBaseUrl(), prefs.getToken(), prefs.getDeviceId(),
                prefs.getSecret());
    }

    public CloudFile upload(Context context, Uri uri, String displayName, String category,
                            String className, String title) throws Exception {
        byte[] data = readAll(context, uri);
        return uploadBytes(data, displayName, category, className, title);
    }

    public CloudFile uploadBytes(byte[] data, String displayName, String category,
                                 String className, String title) throws Exception {
        if (data == null || data.length == 0) {
            throw new IllegalArgumentException("文件内容为空");
        }
        if (data.length > MAX_UPLOAD_BYTES) {
            throw new IllegalArgumentException("单个文件不能超过 "
                    + (MAX_UPLOAD_BYTES / 1024 / 1024) + "MB");
        }
        String name = displayName == null || displayName.trim().isEmpty()
                ? "未命名文件" : displayName.trim();
        String mime = mimeOf(name);
        String digest = KeyDerivation.hex(KeyDerivation.sha256(data));
        JSONObject export = new JSONObject();
        export.put("displayName", name);
        export.put("sizeBytes", data.length);
        export.put("mime", mime);
        export.put("category", category == null ? "" : category);
        export.put("className", className == null ? "" : className);
        export.put("title", title == null ? "" : title);
        export.put("createdAt", System.currentTimeMillis());
        export.put("contentSha256", digest);
        export.put("source", "android");
        export.put("deviceName", prefs.getDeviceName());

        JSONObject file = new JSONObject();
        file.put("mime", mime);
        file.put("dataBase64", android.util.Base64.encodeToString(data,
                android.util.Base64.NO_WRAP));

        JSONObject plain = new JSONObject();
        plain.put("deviceId", prefs.getDeviceId());
        plain.put("export", export);
        plain.put("file", file);

        ApiClient client = api();
        JSONObject response = client.call("POST", "/api/v1/files", client.seal(plain));
        return CloudFile.fromJson(response.optJSONObject("file"));
    }

    public Page list(int limit, String category, String keyword) throws Exception {
        StringBuilder path = new StringBuilder("/api/v1/files?limit=").append(limit);
        if (category != null && !category.isEmpty()) {
            path.append("&category=").append(URLEncoder.encode(category, "UTF-8"));
        }
        if (keyword != null && !keyword.trim().isEmpty()) {
            path.append("&q=").append(URLEncoder.encode(keyword.trim(), "UTF-8"));
        }
        JSONObject response = api().call("GET", path.toString(), null);
        List<CloudFile> files = new ArrayList<>();
        JSONArray array = response.optJSONArray("files");
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                CloudFile file = CloudFile.fromJson(array.optJSONObject(i));
                if (file != null) {
                    files.add(file);
                }
            }
        }
        return new Page(files, Storage.from(response.optJSONObject("storage")));
    }

    public Storage storage() throws Exception {
        return Storage.from(api().call("GET", "/api/v1/storage", null));
    }

    public byte[] download(String remoteId) throws Exception {
        return api().download("/api/v1/files/" + encode(remoteId) + "/download");
    }

    public void delete(String remoteId) throws Exception {
        api().call("POST", "/api/v1/files/" + encode(remoteId) + "/delete", new JSONObject());
    }

    private static String encode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (IOException error) {
            return value;
        }
    }

    public static String mimeOf(String displayName) {
        String lower = displayName == null ? "" : displayName.toLowerCase();
        if (lower.endsWith(".xlsx")) {
            return "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
        }
        if (lower.endsWith(".csv")) {
            return "text/csv";
        }
        if (lower.endsWith(".pdf")) {
            return "application/pdf";
        }
        if (lower.endsWith(".png")) {
            return "image/png";
        }
        if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) {
            return "image/jpeg";
        }
        if (lower.endsWith(".txt")) {
            return "text/plain";
        }
        if (lower.endsWith(".zip")) {
            return "application/zip";
        }
        return "application/octet-stream";
    }

    public static String categoryOf(String displayName) {
        String lower = displayName == null ? "" : displayName.toLowerCase();
        if (lower.endsWith(".xlsx") || lower.endsWith(".xls") || lower.endsWith(".csv")) {
            return "excel";
        }
        if (lower.endsWith(".pdf")) {
            return "pdf";
        }
        if (lower.endsWith(".png") || lower.endsWith(".jpg") || lower.endsWith(".jpeg")
                || lower.endsWith(".webp")) {
            return "image";
        }
        if (lower.endsWith(".txt") || lower.endsWith(".json")) {
            return "text";
        }
        return "other";
    }

    private static byte[] readAll(Context context, Uri uri) throws Exception {
        if (uri == null) {
            throw new IllegalArgumentException("缺少文件");
        }
        try (InputStream inputStream = context.getContentResolver().openInputStream(uri)) {
            if (inputStream == null) {
                throw new IllegalArgumentException("无法读取所选文件");
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream(64 * 1024);
            byte[] buffer = new byte[8192];
            int read;
            long total = 0;
            while ((read = inputStream.read(buffer)) != -1) {
                total += read;
                if (total > MAX_UPLOAD_BYTES) {
                    throw new IllegalArgumentException("单个文件不能超过 "
                            + (MAX_UPLOAD_BYTES / 1024 / 1024) + "MB");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        }
    }
}
