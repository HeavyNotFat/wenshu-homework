package cn.cqjszx.wenshu.auth;

/** 登录接口错误，message 可直接展示。 */
public class AuthException extends Exception {

    private final int httpStatus;

    public AuthException(String message) {
        this(message, 0);
    }

    public AuthException(String message, int httpStatus) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public AuthException(String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = 0;
    }

    public int getHttpStatus() {
        return httpStatus;
    }
}
