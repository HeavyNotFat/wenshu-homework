package cn.cqjszx.wenshu.net;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import cn.cqjszx.wenshu.BuildConfig;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.util.Callback;

public final class AppUpdater {

    private static final String BUILD_MARKER_HEADER = "X-WenShu-Build";
    // 服务端用这个标记让已安装本构建的 3.8 客户端只看到真实版本号，避免同版本更新循环。
    private static final String BUILD_MARKER = "20261220-ui";

    public static final class Update {
        public final int versionCode;
        public final String versionName;
        public final String notes;
        public final String apkUrl;
        public final long size;

        Update(int versionCode, String versionName, String notes, String apkUrl, long size) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.size = size;
        }
    }

    private AppUpdater() {
    }

    public static void check(Context context, AppPrefs prefs, Callback<Update> callback) {
        WenShuApp app = WenShuApp.get();
        if (app == null) {
            callback.onError(new IOException("应用尚未初始化"));
            return;
        }
        app.executors().light(() -> {
            Update found = null;
            Throwable last = null;
            boolean ok = false;
            for (String address : sources(prefs)) {
                try {
                    Update update = fetch(address);
                    ok = true;
                    if (update != null) {
                        found = update;
                        break;
                    }
                } catch (Throwable error) {
                    last = error;
                }
            }
            Update result = found;
            boolean reachable = ok;
            Throwable failure = last;
            app.executors().main(() -> {
                if (result != null) {
                    callback.onSuccess(result);
                } else if (reachable) {
                    callback.onSuccess(null);
                } else {
                    callback.onError(failure == null
                            ? new IOException("检查更新失败") : failure);
                }
            });
        });
    }

    public static void download(Context context, Update update, Callback<File> callback) {
        WenShuApp app = WenShuApp.get();
        if (app == null) {
            callback.onError(new IOException("应用尚未初始化"));
            return;
        }
        Context appContext = context.getApplicationContext();
        app.executors().disk(() -> {
            try {
                File directory = new File(appContext.getCacheDir(), "updates");
                if (!directory.isDirectory() && !directory.mkdirs()) {
                    throw new IOException("无法创建更新目录");
                }
                String name = safeName(update.versionName);
                File target = new File(directory, "wenshu-" + name + ".apk");
                File temp = new File(directory, "wenshu-" + name + ".apk.tmp");
                if (temp.exists() && !temp.delete()) {
                    throw new IOException("无法清理旧安装包");
                }
                HttpURLConnection connection = null;
                boolean success = false;
                try {
                    connection = open(update.apkUrl);
                    int code = connection.getResponseCode();
                    if (code < 200 || code >= 300) {
                        throw new IOException("下载失败：HTTP " + code);
                    }
                    try (InputStream input = connection.getInputStream();
                         OutputStream output = new FileOutputStream(temp)) {
                        byte[] buffer = new byte[8192];
                        int read;
                        while ((read = input.read(buffer)) != -1) {
                            output.write(buffer, 0, read);
                        }
                    }
                    success = true;
                } finally {
                    if (connection != null) {
                        connection.disconnect();
                    }
                    if (!success && temp.exists()) {
                        temp.delete();
                    }
                }
                if (target.exists() && !target.delete()) {
                    throw new IOException("无法替换安装包");
                }
                if (!temp.renameTo(target)) {
                    throw new IOException("无法保存安装包");
                }
                app.executors().main(() -> callback.onSuccess(target));
            } catch (Throwable error) {
                app.executors().main(() -> callback.onError(error));
            }
        });
    }

    public static boolean canInstall(Context context) {
        return context.getPackageManager().canRequestPackageInstalls();
    }

    public static boolean install(Activity activity, File file) {
        if (file == null || !file.isFile()) {
            return false;
        }
        if (!canInstall(activity)) {
            Intent settings = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(settings);
            return false;
        }
        Uri uri = FileProvider.getUriForFile(activity,
                activity.getPackageName() + ".fileprovider", file);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        activity.startActivity(intent);
        return true;
    }

    private static List<String> sources(AppPrefs prefs) {
        List<String> urls = new ArrayList<>();
        String base = prefs.getBaseUrl();
        if (base != null && !base.trim().isEmpty()) {
            urls.add(base.trim().replaceAll("/+$", "") + "/api/v1/app/latest");
        }
        return urls;
    }

    private static Update fetch(String address) throws Exception {
        JSONObject json = new JSONObject(get(address));
        int versionCode = json.optInt("versionCode", 0);
        String versionName = firstNonEmpty(json.optString("versionName", ""),
                json.optString("version", ""), json.optString("tag_name", ""));
        String notes = firstNonEmpty(json.optString("notes", ""),
                json.optString("body", ""));
        String apkUrl = firstNonEmpty(json.optString("url", ""),
                json.optString("apkUrl", ""), json.optString("downloadUrl", ""));
        long size = json.optLong("size", 0);
        JSONArray assets = json.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset == null) {
                    continue;
                }
                String assetName = asset.optString("name", "");
                if (assetName.toLowerCase(Locale.ROOT).endsWith(".apk")) {
                    apkUrl = asset.optString("browser_download_url", apkUrl);
                    size = asset.optLong("size", size);
                    break;
                }
            }
        }
        if (apkUrl.isEmpty()) {
            throw new IOException("最新版本没有可用的 APK");
        }
        boolean newer = versionCode > 0
                ? versionCode > BuildConfig.VERSION_CODE
                : isNewer(BuildConfig.VERSION_NAME, versionName);
        if (!newer) {
            return null;
        }
        if (versionName.isEmpty()) {
            versionName = address;
        }
        return new Update(versionCode, versionName, notes, apkUrl, size);
    }

    private static String get(String address) throws IOException {
        HttpURLConnection connection = null;
        try {
            connection = open(address);
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            try (InputStream input = connection.getInputStream();
                 ByteArrayOutputStream output = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[4096];
                int read;
                int total = 0;
                while ((read = input.read(buffer)) != -1) {
                    total += read;
                    if (total > 1024 * 1024) {
                        throw new IOException("更新信息过大");
                    }
                    output.write(buffer, 0, read);
                }
                return output.toString(StandardCharsets.UTF_8.name());
            }
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static HttpURLConnection open(String address) throws IOException {
        URL url = new URL(address);
        String protocol = url.getProtocol();
        if (!"http".equalsIgnoreCase(protocol) && !"https".equalsIgnoreCase(protocol)) {
            throw new IOException("只支持 http/https 地址");
        }
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setConnectTimeout(12_000);
        connection.setReadTimeout(20_000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("Accept", "application/json");
        connection.setRequestProperty("User-Agent", "WenShu/" + BuildConfig.VERSION_NAME);
        connection.setRequestProperty(BUILD_MARKER_HEADER, BUILD_MARKER);
        return connection;
    }

    private static boolean isNewer(String current, String candidate) {
        int[] now = numbers(current);
        int[] next = numbers(candidate);
        int length = Math.max(now.length, next.length);
        for (int i = 0; i < length; i++) {
            int left = i < now.length ? now[i] : 0;
            int right = i < next.length ? next[i] : 0;
            if (right > left) {
                return true;
            }
            if (right < left) {
                return false;
            }
        }
        return false;
    }

    private static int[] numbers(String value) {
        if (value == null) {
            return new int[0];
        }
        String text = value.trim().toLowerCase(Locale.ROOT);
        if (text.startsWith("v")) {
            text = text.substring(1);
        }
        String[] parts = text.split("[^0-9]+");
        List<Integer> values = new ArrayList<>();
        for (String part : parts) {
            if (!part.isEmpty()) {
                try {
                    values.add(Integer.parseInt(part));
                } catch (NumberFormatException ignored) {
                }
            }
        }
        int[] result = new int[values.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = values.get(i);
        }
        return result;
    }

    private static String safeName(String value) {
        String name = value == null ? "" : value.trim().replaceAll("[^A-Za-z0-9._-]", "_");
        return name.isEmpty() ? "latest" : name;
    }

    private static String firstNonEmpty(String... values) {
        for (String value : values) {
            if (value != null && !value.trim().isEmpty() && !"null".equals(value)) {
                return value.trim();
            }
        }
        return "";
    }
}
