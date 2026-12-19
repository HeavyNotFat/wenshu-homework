package cn.cqjszx.wenshu.net;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.List;

import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.presets.PresetStore;

/**
 * 学科 / 作业名称的云端同步：先拉远端合并，再把本地全量推上去。
 *
 * <p>失败静默，不影响业务数据的自动同步。
 */
public final class PresetSync {

    private PresetSync() {
    }

    public static void sync(Runnable done) {
        WenShuApp app = WenShuApp.get();
        if (app == null) {
            done.run();
            return;
        }
        AppPrefs prefs = app.prefs();
        if (!prefs.isLoggedIn()) {
            done.run();
            return;
        }
        app.executors().light(() -> {
            try {
                syncBlocking(app, prefs);
            } catch (Throwable ignored) {
                // 预设同步失败不阻塞业务数据同步
            }
            app.executors().main(done);
        });
    }

    private static void syncBlocking(WenShuApp app, AppPrefs prefs) throws Exception {
        String base = prefs.getBaseUrl();
        String phone = prefs.getPhone();
        String account = phone == null || phone.isEmpty() ? "local" : phone;
        PresetStore store = app.presetStore();

        JSONObject remote = get(base + "/api/v1/presets", prefs.getToken());
        JSONArray subjects = remote.optJSONArray("subjects");
        JSONArray names = remote.optJSONArray("homeworkNames");
        if (subjects != null) {
            for (int i = 0; i < subjects.length(); i++) {
                store.addSubject(account, subjects.optString(i));
            }
        }
        if (names != null) {
            for (int i = 0; i < names.length(); i++) {
                store.addHomeworkName(account, names.optString(i));
            }
        }

        JSONObject payload = new JSONObject();
        payload.put("subjects", new JSONArray(store.subjects(account)));
        payload.put("homeworkNames", new JSONArray(store.homeworkNames(account)));
        post(base + "/api/v1/presets", prefs.getToken(), payload);
    }

    private static JSONObject get(String url, String token) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(15_000);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Accept", "application/json");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code);
            }
            String body = read(connection.getInputStream());
            return body.isEmpty() ? new JSONObject() : new JSONObject(body);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static void post(String url, String token, JSONObject payload) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(10_000);
            connection.setReadTimeout(15_000);
            connection.setRequestMethod("POST");
            connection.setDoOutput(true);
            connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream output = connection.getOutputStream()) {
                output.write(bytes);
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code);
            }
            read(connection.getInputStream());
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String read(InputStream inputStream) throws Exception {
        StringBuilder builder = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(inputStream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line);
            }
        }
        return builder.toString();
    }
}
