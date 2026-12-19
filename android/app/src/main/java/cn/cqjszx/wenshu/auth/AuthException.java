package cn.cqjszx.wenshu.auth;

/** 登录接口错误，message 可直接展示。 */
public class AuthException extends Exception {

    public AuthException(String message) {
        super(message);
    }

    public AuthException(String message, Throwable cause) {
        super(message, cause);
    }
}
