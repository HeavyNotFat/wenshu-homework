package cn.cqjszx.wenshu.ui;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.view.View;
import android.view.inputmethod.InputMethodManager;

import androidx.core.content.ContextCompat;

import java.util.Locale;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.auth.AuthManager;
import cn.cqjszx.wenshu.auth.AuthSession;
import cn.cqjszx.wenshu.auth.CarrierAuth;
import cn.cqjszx.wenshu.auth.PhoneNumberUtils;
import cn.cqjszx.wenshu.databinding.ActivityPhoneAuthBinding;

/**
 * 手机号注册/登录页：短信验证码为主，配置了阿里云号码认证时额外提供一键登录。
 *
 * <p>页面完全自绘，不依赖 Google 登录组件；运营商 token 只交给自家服务端换手机号。
 */
public class PhoneAuthActivity extends BaseActivity {

    private static final long COUNTDOWN_STEP_MS = 1_000L;

    private ActivityPhoneAuthBinding binding;
    private AuthManager authManager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int countdownSeconds;
    private boolean carrierRequested;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityPhoneAuthBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        authManager = WenShuApp.get().authManager();
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.sendCodeButton.setOnClickListener(v -> sendCode());
        binding.loginButton.setOnClickListener(v -> login());
        binding.skipButton.setOnClickListener(v -> skip());
        binding.carrierButton.setOnClickListener(v -> oneClickLogin());

        if (authManager.isLoggedIn()) {
            showMessage(getString(R.string.auth_logged_in,
                    PhoneNumberUtils.mask(authManager.phone())), false);
        }
        if (CarrierAuth.isConfigured(this) && !authManager.isLoggedIn()) {
            binding.carrierButton.setVisibility(View.VISIBLE);
            binding.dividerRow.setVisibility(View.VISIBLE);
        } else {
            binding.carrierButton.setVisibility(View.GONE);
            binding.dividerRow.setVisibility(View.GONE);
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (carrierRequested) {
            carrierRequested = false;
            binding.carrierButton.postDelayed(() -> {
                CarrierAuth.quitLoginPage();
                binding.carrierButton.setEnabled(true);
            }, 300);
        }
    }

    private void sendCode() {
        String phone = phone();
        if (!PhoneNumberUtils.isValid(phone)) {
            showMessage(getString(R.string.auth_phone_invalid), true);
            return;
        }
        if (countdownSeconds > 0) {
            return;
        }
        setSending(true);
        authManager.sendSmsCode(this, phone, new AuthManager.SendCodeCallback() {
            @Override
            public void onSent(int cooldownSeconds) {
                setSending(false);
                showMessage(getString(R.string.auth_send_success), false);
                startCountdown(Math.max(30, cooldownSeconds));
                binding.codeInput.requestFocus();
            }

            @Override
            public void onError(Throwable error) {
                setSending(false);
                showMessage(messageOf(error), true);
            }
        });
    }

    private void login() {
        String phone = phone();
        String code = text(binding.codeInput.getText());
        if (!PhoneNumberUtils.isValid(phone)) {
            showMessage(getString(R.string.auth_phone_invalid), true);
            return;
        }
        if (code.length() != 6) {
            showMessage(getString(R.string.auth_code_invalid), true);
            return;
        }
        hideKeyboard();
        setBusy(true);
        authManager.loginWithSms(phone, code, new AuthManager.LoginCallback() {
            @Override
            public void onSuccess(AuthSession session) {
                setBusy(false);
                onLoggedIn(session);
            }

            @Override
            public void onError(Throwable error) {
                setBusy(false);
                showMessage(messageOf(error), true);
            }
        });
    }

    private void oneClickLogin() {
        binding.carrierButton.setEnabled(false);
        showMessage(getString(R.string.loading), false);
        carrierRequested = true;
        CarrierAuth.requestToken(this, new CarrierAuth.Callback() {
            @Override
            public void onToken(String token) {
                exchangeCarrierToken(token);
            }

            @Override
            public void onFailed(String code, String message) {
                binding.carrierButton.setEnabled(true);
                String detail = TextUtils.isEmpty(message) ? code : code + " " + message;
                showMessage(getString(R.string.auth_carrier_failed, detail), true);
            }
        });
    }

    private void exchangeCarrierToken(String token) {
        showMessage(getString(R.string.loading), false);
        authManager.loginWithCarrierToken(token, new AuthManager.LoginCallback() {
            @Override
            public void onSuccess(AuthSession session) {
                binding.carrierButton.setEnabled(true);
                onLoggedIn(session);
            }

            @Override
            public void onError(Throwable error) {
                binding.carrierButton.setEnabled(true);
                showMessage(messageOf(error), true);
            }
        });
    }

    private void onLoggedIn(AuthSession session) {
        toast(getString(R.string.auth_logged_in, PhoneNumberUtils.mask(session.phone)));
        setResult(RESULT_OK);
        finish();
    }

    private void skip() {
        WenShuApp.get().prefs().setAuthSkipped(true);
        finish();
    }

    /**
     * 关掉登录页也算一次明确选择。
     *
     * <p>无论点「暂不登录」、点左上角叉还是按返回键，都记住这次不想登录，
     * 下次直接进首页；之后想登录走设置里的「登录 / 切换账号」。
     */
    @Override
    public void finish() {
        if (!authManager.isLoggedIn()) {
            WenShuApp.get().prefs().setAuthSkipped(true);
        }
        super.finish();
    }

    private void startCountdown(int seconds) {
        countdownSeconds = seconds;
        handler.removeCallbacksAndMessages(null);
        updateCountdown();
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (countdownSeconds <= 0) {
                    return;
                }
                countdownSeconds--;
                updateCountdown();
                if (countdownSeconds > 0) {
                    handler.postDelayed(this, COUNTDOWN_STEP_MS);
                }
            }
        }, COUNTDOWN_STEP_MS);
    }

    private void updateCountdown() {
        boolean counting = countdownSeconds > 0;
        binding.sendCodeButton.setEnabled(!counting);
        binding.sendCodeButton.setText(counting
                ? String.format(Locale.CHINA, getString(R.string.auth_resend_in), countdownSeconds)
                : getString(R.string.auth_send_code));
    }

    private void setSending(boolean sending) {
        binding.sendCodeButton.setEnabled(!sending && countdownSeconds <= 0);
        binding.sendCodeButton.setText(sending
                ? getString(R.string.loading) : getString(R.string.auth_send_code));
    }

    private void setBusy(boolean busy) {
        binding.loginButton.setEnabled(!busy);
        binding.sendCodeButton.setEnabled(!busy && countdownSeconds <= 0);
    }

    private void showMessage(String message, boolean error) {
        if (TextUtils.isEmpty(message)) {
            binding.authMessage.setVisibility(View.GONE);
            return;
        }
        binding.authMessage.setVisibility(View.VISIBLE);
        binding.authMessage.setText(message);
        binding.authMessage.setTextColor(ContextCompat.getColor(this,
                error ? R.color.error : R.color.on_surface_variant));
    }

    private String phone() {
        return PhoneNumberUtils.normalize(text(binding.phoneInput.getText()));
    }

    private static String text(CharSequence value) {
        return value == null ? "" : value.toString().trim();
    }

    private String messageOf(Throwable error) {
        if (error == null || error.getMessage() == null || error.getMessage().isEmpty()) {
            return getString(R.string.auth_network_error);
        }
        return error.getMessage();
    }

    private void hideKeyboard() {
        View focus = getCurrentFocus();
        if (focus == null) {
            return;
        }
        InputMethodManager manager = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(focus.getWindowToken(), 0);
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (carrierRequested) {
            CarrierAuth.quitLoginPage();
        }
        authManager.releaseSms();
        super.onDestroy();
    }
}
