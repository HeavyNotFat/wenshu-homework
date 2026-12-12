package cn.cqjszx.wenshu.net;

/** 同步/登录失败，message 直接用于界面提示。 */
public class SyncException extends Exception {

    private final int httpStatus;

    public SyncException(String message) {
        this(message, 0);
    }

    public SyncException(String message, int httpStatus) {
        super(message);
        this.httpStatus = httpStatus;
    }

    public SyncException(String message, Throwable cause) {
        super(message, cause);
        this.httpStatus = 0;
    }

    public int getHttpStatus() {
        return httpStatus;
    }

    public boolean isAuthFailure() {
        return httpStatus == 401 || httpStatus == 403;
    }
}
