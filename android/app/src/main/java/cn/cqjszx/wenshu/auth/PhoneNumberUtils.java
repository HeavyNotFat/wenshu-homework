package cn.cqjszx.wenshu.auth;

import java.util.regex.Pattern;

/** 中国大陆手机号校验与脱敏。 */
public final class PhoneNumberUtils {

    private static final Pattern MOBILE = Pattern.compile("^1[3-9]\\d{9}$");

    private PhoneNumberUtils() {
    }

    public static boolean isValid(String phone) {
        return MOBILE.matcher(normalize(phone)).matches();
    }

    public static String normalize(String phone) {
        if (phone == null) {
            return "";
        }
        return phone.replace(" ", "").replace("-", "").trim();
    }

    /** 138****8000 */
    public static String mask(String phone) {
        String value = normalize(phone);
        if (value.length() != 11) {
            return value;
        }
        return value.substring(0, 3) + "****" + value.substring(7);
    }
}
