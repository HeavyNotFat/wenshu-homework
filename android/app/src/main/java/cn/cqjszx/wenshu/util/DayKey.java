package cn.cqjszx.wenshu.util;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/**
 * 自然日工具：把时间戳折算成「本地日」。
 *
 * <p>补交判定、列头显示都按自然日比较，所以统一走这里，
 * 避免各处自己拼 SimpleDateFormat 时区不一致。
 */
public final class DayKey {

    private DayKey() {
    }

    /** yyyyMMdd 形式的本地日键，便于直接比大小。 */
    public static int of(long epochMillis) {
        if (epochMillis <= 0) {
            return 0;
        }
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(epochMillis);
        return calendar.get(Calendar.YEAR) * 10000
                + (calendar.get(Calendar.MONTH) + 1) * 100
                + calendar.get(Calendar.DAY_OF_MONTH);
    }

    public static int today() {
        return of(System.currentTimeMillis());
    }

    /**
     * 列头日期，如 {@code 26-12-13}。
     *
     * :param epochMillis: 该列布置时间
     * :returns: 空串表示时间无效
     */
    public static String label(long epochMillis) {
        if (epochMillis <= 0) {
            return "";
        }
        return new SimpleDateFormat("yy-MM-dd", Locale.CHINA).format(new Date(epochMillis));
    }

    /**
     * 判断这次记录是否算补交：录入日晚于布置日即为补交。
     *
     * :param dayMillis: 布置日时间戳
     * :param nowMillis: 本次录入时间
     * :returns: true 表示补交
     */
    public static boolean isLate(long dayMillis, long nowMillis) {
        int day = of(dayMillis);
        int now = of(nowMillis <= 0 ? System.currentTimeMillis() : nowMillis);
        return day > 0 && now > day;
    }
}
