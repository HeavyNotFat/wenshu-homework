package cn.cqjszx.wenshu.auth;

/** 登录成功后的会话信息。 */
public final class AuthSession {

    public final String token;
    public final String phone;

    public AuthSession(String token, String phone) {
        this.token = token == null ? "" : token;
        this.phone = phone == null ? "" : phone;
    }
}
