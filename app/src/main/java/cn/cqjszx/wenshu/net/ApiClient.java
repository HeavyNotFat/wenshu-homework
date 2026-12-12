package cn.cqjszx.wenshu.net;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;

import cn.cqjszx.wenshu.crypto.KeyDerivation;
import cn.cqjszx.wenshu.crypto.SyncEnvelope;

/**
 * 极简 HTTP 客户端（HttpURLConnection + org.json），避免为几个 REST 调用引入额外依赖。
 *
 * <p>约定的接口见 docs/API.md：{@code POST /api/v1/auth/login}、
 * {@code POST /api/v1/sync/push}、{@code GET /api/v1/sync/pull}。
 *
 * <p>同步请求体一律先做 AES-256-GCM 封装再发送（见 {@link SyncEnvelope}），
 * 服务端用同一共享口令解封；拉取响应若带 {@code encrypted=true} 同样在此解密。
 */
public class ApiClient {

    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 25_000;
    private static final String FALLBACK_SECRET = cn.cqjszx.wenshu.crypto.QrCrypto.DEFAULT_SECRET;

    private final String baseUrl;
    private final String token;
    private final String deviceId;
    private final SyncEnvelope envelope;

    public ApiClient(String baseUrl, String token, String deviceId, String cloudSecret) {
        this.baseUrl = trimTrailingSlash(baseUrl);
        this.token = token == null ? "" : token;
        this.deviceId = deviceId == null ? "" : deviceId;
        this.envelope = new SyncEnvelope(
                cloudSecret == null || cloudSecret.trim().isEmpty()
                        ? FALLBACK_SECRET : cloudSecret,
                SyncEnvelope.DEFAULT_KEY_ID);
    }

    public JSONObject login(String account, String password, String deviceName)
            throws SyncException {
        JSONObject body = new JSONObject();
        try {
            body.put("account", account);
            body.put("password", password);
            body.put("deviceId", deviceId);
            body.put("deviceName", deviceName);
            body.put("clientVersion", "wenshu-android/1.0");
        } catch (JSONException e) {
            throw new SyncException("登录参数错误", e);
        }
        return request("POST", "/api/v1/auth/login", body, false);
    }

    public JSONObject push(JSONObject changes) throws SyncException {
        JSONObject plain = new JSONObject();
        try {
            plain.put("deviceId", deviceId);
            plain.put("changes", changes);
        } catch (JSONException e) {
            throw new SyncException("同步参数错误", e);
        }
        return request("POST", "/api/v1/sync/push", seal(plain), true);
    }

    public JSONObject pull(long since) throws SyncException {
        JSONObject response = request("GET",
                "/api/v1/sync/pull?since=" + since + "&deviceId=" + deviceId, null, true);
        return unseal(response);
    }

    /** 明文 JSON 封装成加密信封；字段与服务端约定见 docs/API.md。 */
    public JSONObject seal(JSONObject plain) throws SyncException {
        byte[] bytes = plain.toString().getBytes(StandardCharsets.UTF_8);
        SyncEnvelope.Encrypted encrypted = envelope.encrypt(bytes);
        try {
            JSONObject body = new JSONObject();
            body.put("v", SyncEnvelope.VERSION);
            body.put("alg", SyncEnvelope.ALGORITHM);
            body.put("kid", envelope.getKeyId());
            body.put("encrypted", true);
            body.put("deviceId", deviceId);
            body.put("iv", KeyDerivation.base64Url(encrypted.iv));
            body.put("ct", KeyDerivation.base64Url(encrypted.cipherText));
            body.put("sha256", KeyDerivation.hex(KeyDerivation.sha256(bytes)));
            body.put("ts", System.currentTimeMillis() / 1000L);
            return body;
        } catch (JSONException e) {
            throw new SyncException("封装同步数据失败", e);
        }
    }

    /** 通用 JSON 请求，供云存储等新接口复用同一套令牌与错误处理。 */
    public JSONObject call(String method, String path, JSONObject body) throws SyncException {
        return request(method, path, body, true);
    }

    /** 二进制下载：云存储的文件正文不能当 JSON 解析。 */
    public byte[] download(String path) throws SyncException {
        java.net.HttpURLConnection connection = null;
        try {
            java.net.URL url = new java.net.URL(baseUrl + path);
            connection = (java.net.HttpURLConnection) url.openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(60_000);
            connection.setRequestProperty("Accept", "application/octet-stream");
            connection.setRequestProperty("X-Device-Id", deviceId);
            connection.setRequestProperty("X-Client-Version", "wenshu-android/1.0");
            if (!token.isEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                String text = readBody(connection.getErrorStream());
                throw new SyncException(errorMessage(status, text), status);
            }
            try (InputStream inputStream = connection.getInputStream();
                 ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = inputStream.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
                return out.toByteArray();
            }
        } catch (SyncException error) {
            throw error;
        } catch (IOException error) {
            throw new SyncException("网络请求失败：" + error.getMessage(), error);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private JSONObject unseal(JSONObject response) throws SyncException {
        if (response == null || !response.optBoolean("encrypted", false)) {
            return response;
        }
        try {
            byte[] iv = KeyDerivation.parseBase64Url(response.getString("iv"));
            byte[] cipherText = KeyDerivation.parseBase64Url(response.getString("ct"));
            String plain = envelope.decryptToString(iv, cipherText);
            return new JSONObject(plain);
        } catch (JSONException | GeneralSecurityException | IllegalArgumentException e) {
            throw new SyncException("无法解密服务器返回的数据（共享口令不一致？）", e);
        }
    }

    private JSONObject request(String method, String path, JSONObject body, boolean authorized)
            throws SyncException {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(baseUrl + path);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod(method);
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("X-Device-Id", deviceId);
            connection.setRequestProperty("X-Client-Version", "wenshu-android/1.0");
            if (authorized && !token.isEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream os = connection.getOutputStream()) {
                    os.write(bytes);
                }
            }
            int status = connection.getResponseCode();
            String text = readBody(status >= 400
                    ? connection.getErrorStream() : connection.getInputStream());
            if (status < 200 || status >= 300) {
                throw new SyncException(errorMessage(status, text), status);
            }
            if (text.isEmpty()) {
                return new JSONObject();
            }
            try {
                return new JSONObject(text);
            } catch (JSONException e) {
                throw new SyncException("服务器返回了无法解析的数据", e);
            }
        } catch (SyncException e) {
            throw e;
        } catch (IOException e) {
            throw new SyncException("网络请求失败：" + e.getMessage(), e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String errorMessage(int status, String body) {
        String serverMessage = null;
        if (body != null && !body.isEmpty()) {
            try {
                JSONObject json = new JSONObject(body);
                serverMessage = json.optString("message", null);
                if (serverMessage == null || serverMessage.isEmpty()) {
                    serverMessage = json.optString("error", null);
                }
            } catch (JSONException ignored) {
                serverMessage = body.length() > 200 ? body.substring(0, 200) : body;
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append("服务器返回 ").append(status);
        if (status == 401 || status == 403) {
            sb.append("（账号或令牌无效）");
        } else if (status >= 500) {
            sb.append("（服务端异常，请稍后重试）");
        }
        if (serverMessage != null && !serverMessage.isEmpty()) {
            sb.append("：").append(serverMessage);
        }
        return sb.toString();
    }

    private static String readBody(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            return "";
        }
        try (InputStream in = inputStream;
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }

    private static String trimTrailingSlash(String url) {
        String result = url == null ? "" : url.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
