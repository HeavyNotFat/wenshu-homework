package cn.cqjszx.wenshu.util;

import android.icu.text.Transliterator;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 中文姓名的拼音搜索：支持原文、全拼、首字母，并给出匹配强度用于排序。
 *
 * <p>老师补录时手输「张三」「zhangsan」「zs」都该命中，且精确命中要排在最前，
 * 所以这里不只回答「匹配吗」，还回答「有多像」。
 */
public final class PinyinUtils {

    private static final Transliterator HAN_LATIN =
            Transliterator.getInstance("Han-Latin");
    private static final Map<String, String> FULL_CACHE = new ConcurrentHashMap<>();
    private static final Map<String, String> INITIALS_CACHE = new ConcurrentHashMap<>();
    private static final int CACHE_LIMIT = 4096;

    private PinyinUtils() {
    }

    public static boolean matches(String name, String studentNo, String query) {
        return rank(name, studentNo, query) > 0;
    }

    /**
     * 匹配强度，0 表示不匹配，数值越大越靠前。
     *
     * :param name: 学生姓名
     * :param studentNo: 学号
     * :param query: 输入的关键词，可以是中文、全拼、首字母或学号片段
     * :returns: 0 ~ 100 的分数
     */
    public static int rank(String name, String studentNo, String query) {
        String raw = query == null ? "" : query.trim();
        if (raw.isEmpty()) {
            return 1;
        }
        String keyword = normalize(raw);
        String display = name == null ? "" : name.trim();
        String no = studentNo == null ? "" : studentNo.trim();
        String lowerRaw = raw.toLowerCase(Locale.ROOT);
        String lowerName = display.toLowerCase(Locale.ROOT);
        String lowerNo = no.toLowerCase(Locale.ROOT);

        if (!no.isEmpty()) {
            if (no.equals(raw)) {
                return 100;
            }
            if (no.equalsIgnoreCase(raw)) {
                return 98;
            }
        }
        if (!display.isEmpty() && display.equals(raw)) {
            return 96;
        }
        if (!no.isEmpty() && lowerNo.startsWith(lowerRaw)) {
            return 84;
        }
        if (!lowerName.isEmpty() && lowerName.startsWith(lowerRaw)) {
            return 82;
        }
        // 原文包含必须排在拼音判定之前：单个汉字归一化后是空串，先做拼音就把「三」这类查询判死了
        if (!lowerName.isEmpty() && lowerName.contains(lowerRaw)) {
            return 60;
        }
        if (!lowerNo.isEmpty() && lowerNo.contains(lowerRaw)) {
            return 56;
        }
        if (keyword.isEmpty()) {
            return 0;
        }

        String full = fullPinyin(display);
        String head = initials(display);
        if (!full.isEmpty() && full.equals(keyword)) {
            return 78;
        }
        if (!head.isEmpty() && head.equals(keyword)) {
            return 76;
        }
        if (!full.isEmpty() && full.startsWith(keyword)) {
            return 68;
        }
        if (!head.isEmpty() && head.startsWith(keyword)) {
            return 66;
        }
        if (!full.isEmpty() && full.contains(keyword)) {
            return 48;
        }
        if (!head.isEmpty() && head.contains(keyword)) {
            return 40;
        }
        return 0;
    }

    public static String fullPinyin(String name) {
        if (name == null || name.isEmpty()) {
            return "";
        }
        String cached = FULL_CACHE.get(name);
        if (cached != null) {
            return cached;
        }
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < name.length(); ) {
            int codePoint = name.codePointAt(i);
            String token = transliterate(new String(Character.toChars(codePoint)));
            result.append(token);
            i += Character.charCount(codePoint);
        }
        String value = normalize(result.toString());
        if (FULL_CACHE.size() < CACHE_LIMIT) {
            FULL_CACHE.put(name, value);
        }
        return value;
    }

    public static String initials(String name) {
        if (name == null || name.isEmpty()) {
            return "";
        }
        String cached = INITIALS_CACHE.get(name);
        if (cached != null) {
            return cached;
        }
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < name.length(); ) {
            int codePoint = name.codePointAt(i);
            String token = transliterate(new String(Character.toChars(codePoint)));
            if (!token.isEmpty()) {
                result.append(token.charAt(0));
            }
            i += Character.charCount(codePoint);
        }
        String value = normalize(result.toString());
        if (INITIALS_CACHE.size() < CACHE_LIMIT) {
            INITIALS_CACHE.put(name, value);
        }
        return value;
    }

    private static String transliterate(String text) {
        if (HAN_LATIN == null) {
            return text;
        }
        try {
            return HAN_LATIN.transliterate(text);
        } catch (RuntimeException error) {
            return text;
        }
    }

    private static String normalize(String text) {
        if (text == null) {
            return "";
        }
        String decomposed = Normalizer.normalize(text, Normalizer.Form.NFD)
                .replaceAll("\\p{M}+", "")
                .toLowerCase(Locale.ROOT);
        return decomposed.replaceAll("[^a-z0-9]", "");
    }
}
