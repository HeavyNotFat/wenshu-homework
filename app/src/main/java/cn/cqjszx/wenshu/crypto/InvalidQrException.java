package cn.cqjszx.wenshu.crypto;

/**
 * 二维码解密失败的分类。UI 依据 {@link #getMessage()} 给出可读提示，
 * 其中 {@link #AUTH_FAILED} 专门覆盖「明文伪造 / 换密钥 / 截断」这类伪造场景。
 */
public class InvalidQrException extends Exception {

    public enum Reason {
        EMPTY("二维码内容为空"),
        NOT_BASE64("不是有效的二维码内容"),
        TOO_SHORT("二维码数据不完整"),
        BAD_VERSION("二维码版本不匹配，请重新生成"),
        AUTH_FAILED("二维码校验失败（可能被伪造）"),
        BAD_PAYLOAD("二维码内容格式错误"),
        ISSUER_MISMATCH("该二维码不属于当前学校"),
        CHECKSUM_MISMATCH("二维码内容被篡改");

        private final String message;

        Reason(String message) {
            this.message = message;
        }
    }

    private final Reason reason;

    public InvalidQrException(Reason reason) {
        super(reason.message);
        this.reason = reason;
    }

    public InvalidQrException(Reason reason, Throwable cause) {
        super(reason.message, cause);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
