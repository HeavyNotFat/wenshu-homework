package cn.cqjszx.wenshu.auth;

import android.app.Activity;

import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.util.AppExecutors;

/**
 * 账号会话管理：短信验证码登录、运营商一键登录、登出。
 *
 * <p>短信优先走阿里云「短信认证」SDK（填了方案号时），否则回退到自家后端发短信；
 * 两条路径最终都由后端校验并签发 token。所有网络请求在后台线程执行，结果回投主线程。
 */
public final class AuthManager {

    public interface SendCodeCallback {
        void onSent(int cooldownSeconds);

        void onError(Throwable error);
    }

    public interface LoginCallback {
        void onSuccess(AuthSession session);

        void onError(Throwable error);
    }

    private final AppPrefs prefs;
    private final AppExecutors executors;

    private SmsAuthGateway smsGateway;
    private String pendingSmsToken;

    public AuthManager(AppPrefs prefs, AppExecutors executors) {
        this.prefs = prefs;
        this.executors = executors;
    }

    public boolean isLoggedIn() {
        return prefs.isLoggedIn() && !prefs.getPhone().isEmpty();
    }

    public String phone() {
        return prefs.getPhone();
    }

    public void sendSmsCode(Activity activity, String phone, SendCodeCallback callback) {
        pendingSmsToken = null;
        if (SmsAuthGateway.isConfigured(activity)) {
            gateway(activity).sendCode(phone, new SmsAuthGateway.CodeCallback() {
                @Override
                public void onSent(String smsVerifyToken) {
                    pendingSmsToken = smsVerifyToken;
                    callback.onSent(60);
                }

                @Override
                public void onError(String code, String message) {
                    callback.onError(new AuthException(message == null ? code : message));
                }
            });
            return;
        }
        sendSmsCodeViaServer(phone, callback);
    }

    private void sendSmsCodeViaServer(String phone, SendCodeCallback callback) {
        executors.light(() -> {
            try {
                AuthClient client = client();
                int cooldown = client.sendSmsCode(phone);
                executors.main(() -> callback.onSent(cooldown));
            } catch (Throwable error) {
                executors.main(() -> callback.onError(error));
            }
        });
    }

    public void loginWithSms(String phone, String code, LoginCallback callback) {
        final boolean sdkFlow = pendingSmsToken != null;
        final String smsToken = pendingSmsToken;
        executors.light(() -> {
            try {
                AuthSession session = sdkFlow
                        ? client().verifySmsCodeWithToken(phone, smsToken, code)
                        : client().verifySmsCode(phone, code);
                pendingSmsToken = null;
                persist(session);
                executors.main(() -> callback.onSuccess(session));
            } catch (Throwable error) {
                executors.main(() -> callback.onError(error));
            }
        });
    }

    public void loginWithCarrierToken(String carrierToken, LoginCallback callback) {
        executors.light(() -> {
            try {
                AuthSession session = client().loginWithCarrierToken(carrierToken);
                persist(session);
                executors.main(() -> callback.onSuccess(session));
            } catch (Throwable error) {
                executors.main(() -> callback.onError(error));
            }
        });
    }

    /** 页面销毁时释放短信 SDK。 */
    public void releaseSms() {
        if (smsGateway != null) {
            smsGateway.destroy();
            smsGateway = null;
        }
        pendingSmsToken = null;
    }

    public void logout() {
        releaseSms();
        prefs.setToken("");
        prefs.setPhone("");
        prefs.setAccount("");
        prefs.setDisplayName("");
        prefs.setLastSyncAt(0L);
        prefs.setAuthSkipped(false);
    }

    private SmsAuthGateway gateway(Activity activity) {
        if (smsGateway == null) {
            smsGateway = new SmsAuthGateway(activity, prefs.getBaseUrl(), prefs.getDeviceId(),
                    prefs.getDeviceName());
        }
        return smsGateway;
    }

    private AuthClient client() {
        return new AuthClient(prefs.getBaseUrl(), prefs.getDeviceId(), prefs.getDeviceName());
    }

    private void persist(AuthSession session) {
        prefs.setToken(session.token);
        prefs.setPhone(session.phone);
        prefs.setAccount(session.phone);
        prefs.setDisplayName(session.displayName);
        prefs.setAuthSkipped(false);
    }
}
