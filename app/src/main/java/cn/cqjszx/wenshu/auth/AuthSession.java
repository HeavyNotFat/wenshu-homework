package cn.cqjszx.wenshu.auth;

/** 登录成功后的会话信息。 */
public final class AuthSession {

    public final String token;
    public final String phone;
    public final String displayName;
    public final boolean registered;

    public AuthSession(String token, String phone, String displayName, boolean registered) {
        this.token = token == null ? "" : token;
        this.phone = phone == null ? "" : phone;
        this.displayName = displayName == null ? "" : displayName;
        this.registered = registered;
    }
}
