package cn.cqjszx.wenshu.auth;

import android.app.Activity;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;

import com.mobile.auth.gatewayauth.PhoneNumberAuthHelper;
import com.mobile.auth.gatewayauth.ResultCode;
import com.mobile.auth.gatewayauth.TokenResultListener;
import com.mobile.auth.gatewayauth.model.TokenRet;

import cn.cqjszx.wenshu.R;

/**
 * 阿里云号码认证（PNVS）一键登录。
 *
 * <p>SDK 以 AAR 形式放在 {@code app/libs}，已直接编译进来；未填方案密钥时
 * {@link #isConfigured(Context)} 返回 false，登录页隐藏一键登录入口，不影响短信登录。
 *
 * <p>客户端只拿到运营商 token，换取手机号必须由服务端持 AccessKey 调 GetMobile 完成。
 */
public final class CarrierAuth {

    private static final String TAG = "CarrierAuth";
    private static final String PLACEHOLDER = "FILL_ME";
    private static final long DEFAULT_TIMEOUT_MS = 5_000L;

    public interface Callback {
        void onToken(String token);

        void onFailed(String code, String message);
    }

    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private static PhoneNumberAuthHelper helper;
    private static TokenResultListener activeListener;

    private CarrierAuth() {
    }

    /** 是否已配置方案密钥。 */
    public static boolean isConfigured(Context context) {
        return !schemeKey(context).isEmpty();
    }

    /** Application 启动时调用，提前完成 setAuthSDKInfo 鉴权，减少登录耗时。 */
    public static void preload(Context context) {
        if (!isConfigured(context)) {
            return;
        }
        try {
            PhoneNumberAuthHelper instance = ensureHelper(context);
            if (instance != null) {
                instance.setAuthSDKInfo(schemeKey(context));
                instance.getReporter().setLoggerEnable(false);
            }
        } catch (Throwable error) {
            Log.w(TAG, "一键登录预初始化失败", error);
        }
    }

    /** 拉起运营商授权页，成功后回调 token。 */
    public static void requestToken(Activity activity, Callback callback) {
        requestToken(activity, DEFAULT_TIMEOUT_MS, callback);
    }

    public static void requestToken(Activity activity, long timeoutMs, Callback callback) {
        if (!isConfigured(activity)) {
            callback.onFailed("NOT_CONFIGURED", "一键登录未配置");
            return;
        }
        try {
            PhoneNumberAuthHelper instance = ensureHelper(activity);
            if (instance == null) {
                callback.onFailed("NOT_READY", "一键登录初始化失败");
                return;
            }
            if (!instance.checkEnvAvailable()) {
                Log.i(TAG, "checkEnvAvailable=false abi=" + Build.SUPPORTED_ABIS[0]
                        + " carrier=" + instance.getCurrentCarrierName()
                        + " sdk=" + PhoneNumberAuthHelper.getVersion());
                callback.onFailed("NOT_SUPPORTED",
                        "一键登录需真机移动数据，模拟器/Wi-Fi 不可用");
                return;
            }
            try {
                instance.quitLoginPage();
            } catch (Throwable ignored) {
                // 首次调用时没有可关闭的授权页
            }
            try {
                instance.setAuthSDKInfo(schemeKey(activity));
            } catch (Throwable error) {
                Log.w(TAG, "setAuthSDKInfo retry failed", error);
            }
            Log.i(TAG, "requestToken abi=" + Build.SUPPORTED_ABIS[0]
                    + " carrier=" + instance.getCurrentCarrierName()
                    + " sdk=" + PhoneNumberAuthHelper.getVersion()
                    + " keyLength=" + schemeKey(activity).length());
            activeListener = new TokenResultListener() {
                @Override
                public void onTokenSuccess(String result) {
                    TokenRet tokenRet = TokenRet.fromJson(result);
                    if (tokenRet == null) {
                        MAIN.post(() -> callback.onFailed("PARSE_ERROR", "授权结果解析失败"));
                        return;
                    }
                    if (ResultCode.CODE_START_AUTHPAGE_SUCCESS.equals(tokenRet.getCode())) {
                        // 授权页已拉起，等待用户确认
                        return;
                    }
                    if (ResultCode.CODE_SUCCESS.equals(tokenRet.getCode())
                            && !TextUtils.isEmpty(tokenRet.getToken())) {
                        String token = tokenRet.getToken();
                        MAIN.post(() -> callback.onToken(token));
                    }
                }

                @Override
                public void onTokenFailed(String result) {
                    Log.i(TAG, "onTokenFailed raw=" + result);
                    TokenRet tokenRet = TokenRet.fromJson(result);
                    String code = tokenRet == null ? "FAILED" : tokenRet.getCode();
                    String message = tokenRet == null ? result : tokenRet.getMsg();
                    MAIN.post(() -> callback.onFailed(code, message));
                }
            };
            instance = PhoneNumberAuthHelper.getInstance(
                    activity.getApplicationContext(), activeListener);
            helper = instance;
            instance.setAuthSDKInfo(schemeKey(activity));
            instance.quitLoginPage();
            instance.getLoginToken(activity, (int) timeoutMs);
        } catch (Throwable error) {
            Log.w(TAG, "拉起一键登录失败", error);
            callback.onFailed("SDK_ERROR", error.getMessage() == null
                    ? error.getClass().getSimpleName() : error.getMessage());
        }
    }

    /** 退出登录页/取消时调用。 */
    public static void quitLoginPage() {
        if (helper == null) {
            return;
        }
        try {
            helper.quitLoginPage();
            helper.setAuthListener(null);
        } catch (Throwable ignored) {
            // SDK 版本差异，忽略
        }
        activeListener = null;
    }

    private static PhoneNumberAuthHelper ensureHelper(Context context) {
        if (helper != null) {
            return helper;
        }
        TokenResultListener noop = new TokenResultListener() {
            @Override
            public void onTokenSuccess(String result) {
            }

            @Override
            public void onTokenFailed(String result) {
            }
        };
        helper = PhoneNumberAuthHelper.getInstance(context.getApplicationContext(), noop);
        return helper;
    }

    private static String schemeKey(Context context) {
        String value = context.getString(R.string.pnvs_scheme_key);
        if (value == null) {
            return "";
        }
        String trimmed = value.trim();
        return PLACEHOLDER.equals(trimmed) ? "" : trimmed;
    }
}
