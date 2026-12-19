package cn.cqjszx.wenshu.auth;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import com.nirvana.prd.sms.auth.ResultCode;
import com.nirvana.prd.sms.auth.Ret;
import com.nirvana.prd.sms.auth.SmsAuthHelper;
import com.nirvana.prd.sms.auth.TokenUpdater;
import com.nirvana.prd.sms.auth.Tokens;

import org.json.JSONObject;

import cn.cqjszx.wenshu.R;

/**
 * 阿里云「短信认证」SDK 封装。
 *
 * <p>SDK 负责向运营商发送验证码；获取 STS 凭据（GetSmsAuthTokens）与校验验证码
 * （VerifySmsCode）必须由自家服务端持 AccessKey 完成，客户端只拿短时 STS 凭据。
 *
 * <p>未填写方案号时 {@link #isConfigured(Context)} 返回 false，登录页回退到
 * 服务端短信接口（本地 mock 可直接联调）。
 */
public final class SmsAuthGateway implements TokenUpdater {

    private static final String TAG = "SmsAuthGateway";
    private static final String PLACEHOLDER = "FILL_ME";
    private static final int COUNTRY_CODE_CN = 86;
    private static final long SEND_TIMEOUT_MS = 8_000L;

    public interface CodeCallback {
        void onSent(String smsVerifyToken);

        void onError(String code, String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private final Context context;
    private final String sceneCode;
    private final String baseUrl;
    private final String deviceId;
    private final String deviceName;

    private SmsAuthHelper helper;

    public SmsAuthGateway(Context context, String baseUrl, String deviceId, String deviceName) {
        this.context = context.getApplicationContext();
        this.sceneCode = sceneCode(context);
        this.baseUrl = baseUrl;
        this.deviceId = deviceId;
        this.deviceName = deviceName;
    }

    public static boolean isConfigured(Context context) {
        return !sceneCode(context).isEmpty();
    }

    public void sendCode(String phone, CodeCallback callback) {
        try {
            ensureHelper().sendVerifyCode(COUNTRY_CODE_CN, phone, ret -> {
                Ret result = ret;
                boolean success = result != null
                        && ResultCode.CODE_SUCCESS.equals(result.getCode())
                        && !TextUtils.isEmpty(result.getSmsVerifyToken());
                String token = success ? result.getSmsVerifyToken() : null;
                MAIN.post(() -> {
                    if (success) {
                        callback.onSent(token);
                    } else {
                        callback.onError(result == null ? "UNKNOWN" : result.getCode(),
                                result == null ? "验证码发送失败" : result.getMsg());
                    }
                });
            }, SEND_TIMEOUT_MS);
        } catch (Throwable error) {
            Log.w(TAG, "发送验证码失败", error);
            callback.onError("SDK_ERROR", error.getMessage() == null
                    ? error.getClass().getSimpleName() : error.getMessage());
        }
    }

    /** SDK 在后台线程回调，必须在 5 秒内返回；失败返回 null 由 SDK 提示重试。 */
    @Override
    public Tokens updateToken() {
        try {
            JSONObject response = new AuthClient(baseUrl, deviceId, deviceName)
                    .requestSmsTokens(sceneCode);
            Tokens tokens = new Tokens();
            tokens.setBizToken(response.optString("bizToken", ""));
            tokens.setAccessKeyId(response.optString("accessKeyId", ""));
            tokens.setAccessKeySecret(response.optString("accessKeySecret", ""));
            tokens.setStsToken(response.optString("stsToken", ""));
            tokens.setExpiredTimeMills(response.optLong("expiredTimeMills",
                    System.currentTimeMillis() + 3_600_000L));
            return tokens;
        } catch (Throwable error) {
            Log.w(TAG, "获取短信认证 STS 凭据失败", error);
            return null;
        }
    }

    public void destroy() {
        if (helper != null) {
            try {
                helper.destroy();
            } catch (Throwable ignored) {
                // 已知 SDK 在部分机型上的销毁异常
            }
            helper = null;
        }
    }

    private SmsAuthHelper ensureHelper() {
        if (helper == null) {
            helper = new SmsAuthHelper(context, sceneCode);
            helper.setTokenUpdater(this);
        }
        return helper;
    }

    private static String sceneCode(Context context) {
        String value = context.getString(R.string.sms_scene_code);
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return PLACEHOLDER.equals(trimmed) ? "" : trimmed;
    }
}
