package cn.cqjszx.wenshu.auth;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * 登录/注册接口客户端。
 *
 * <p>只与自家后端通信：短信验证码与运营商 token 的校验都在服务端完成，
 * 阿里云 AccessKey 不会进入 APK。
 */
public final class AuthClient {

    private static final int CONNECT_TIMEOUT_MS = 12_000;
    private static final int READ_TIMEOUT_MS = 20_000;

    private final String baseUrl;
    private final String deviceId;
    private final String deviceName;

    public AuthClient(String baseUrl, String deviceId, String deviceName) {
        String trimmed = baseUrl == null ? "" : baseUrl.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        this.baseUrl = trimmed;
        this.deviceId = deviceId == null ? "" : deviceId;
        this.deviceName = deviceName == null ? "" : deviceName;
    }

    /** @return 服务端下发的重发冷却秒数 */
    public int sendSmsCode(String phone) throws AuthException {
        JSONObject body = new JSONObject();
        try {
            body.put("phone", phone);
            body.put("deviceId", deviceId);
        } catch (JSONException e) {
            throw new AuthException("请求参数错误");
        }
        JSONObject response = post("/api/v1/auth/sms/send", body);
        return response.optInt("cooldown", 60);
    }

    public AuthSession verifySmsCode(String phone, String code) throws AuthException {
        JSONObject body = new JSONObject();
        try {
            body.put("phone", phone);
            body.put("code", code);
            body.put("deviceId", deviceId);
            body.put("deviceName", deviceName);
        } catch (JSONException e) {
            throw new AuthException("请求参数错误");
        }
        return parseSession(post("/api/v1/auth/sms/verify", body));
    }

    /** 短信认证 SDK 需要的短时 STS 凭据（服务端调 GetSmsAuthTokens 获取）。 */
    public JSONObject requestSmsTokens(String sceneCode) throws AuthException {
        JSONObject body = new JSONObject();
        try {
            body.put("sceneCode", sceneCode);
            body.put("deviceId", deviceId);
            body.put("deviceName", deviceName);
        } catch (JSONException e) {
            throw new AuthException("请求参数错误");
        }
        return post("/api/v1/auth/sms/tokens", body);
    }

    /** 短信认证 SDK 发送成功后，用 smsVerifyToken + 验证码换登录态（服务端调 VerifySmsCode）。 */
    public AuthSession verifySmsCodeWithToken(String phone, String smsToken, String code)
            throws AuthException {
        JSONObject body = new JSONObject();
        try {
            body.put("phone", phone);
            body.put("smsToken", smsToken);
            body.put("code", code);
            body.put("deviceId", deviceId);
            body.put("deviceName", deviceName);
        } catch (JSONException e) {
            throw new AuthException("请求参数错误");
        }
        return parseSession(post("/api/v1/auth/sms/verify-sdk", body));
    }

    public AuthSession loginWithCarrierToken(String carrierToken) throws AuthException {
        JSONObject body = new JSONObject();
        try {
            body.put("carrierToken", carrierToken);
            body.put("deviceId", deviceId);
            body.put("deviceName", deviceName);
        } catch (JSONException e) {
            throw new AuthException("请求参数错误");
        }
        return parseSession(post("/api/v1/auth/pnvs/login", body));
    }

    private AuthSession parseSession(JSONObject response) throws AuthException {
        String token = response.optString("token", "");
        String phone = response.optString("phone", "");
        if (token.isEmpty() || phone.isEmpty()) {
            throw new AuthException("服务器未返回登录信息");
        }
        return new AuthSession(token, phone, response.optString("displayName", ""),
                response.optBoolean("registered", true));
    }

    private JSONObject post(String path, JSONObject body) throws AuthException {
        HttpURLConnection connection = null;
        try {
            URL url = new URL(baseUrl + path);
            connection = (HttpURLConnection) url.openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(CONNECT_TIMEOUT_MS);
            connection.setReadTimeout(READ_TIMEOUT_MS);
            connection.setRequestProperty("Accept", "application/json");
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("X-Device-Id", deviceId);
            connection.setRequestProperty("X-Client-Version", "wenshu-android/1.0");
            byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
            connection.setDoOutput(true);
            connection.setFixedLengthStreamingMode(bytes.length);
            try (OutputStream outputStream = connection.getOutputStream()) {
                outputStream.write(bytes);
            }
            int status = connection.getResponseCode();
            String text = readBody(status >= 400
                    ? connection.getErrorStream() : connection.getInputStream());
            if (status < 200 || status >= 300) {
                throw new AuthException(errorMessage(status, text), status);
            }
            try {
                return text.isEmpty() ? new JSONObject() : new JSONObject(text);
            } catch (JSONException e) {
                throw new AuthException("服务器返回了无法解析的数据");
            }
        } catch (AuthException e) {
            throw e;
        } catch (IOException e) {
            throw new AuthException("网络请求失败：" + e.getMessage(), e);
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static String errorMessage(int status, String body) {
        String message = null;
        if (body != null && !body.isEmpty()) {
            try {
                JSONObject json = new JSONObject(body);
                message = json.optString("message", null);
            } catch (JSONException ignored) {
                // 保持下面的通用提示
            }
        }
        if (message == null || message.isEmpty()) {
            if (status == 429) {
                return "操作过于频繁，请稍后再试";
            }
            if (status == 401 || status == 403) {
                return "验证失败，请重新获取验证码";
            }
            return "服务器返回 " + status;
        }
        return message;
    }

    private static String readBody(InputStream inputStream) throws IOException {
        if (inputStream == null) {
            return "";
        }
        try (InputStream in = inputStream;
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
            return out.toString(StandardCharsets.UTF_8.name());
        }
    }
}
