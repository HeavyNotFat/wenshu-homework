package cn.cqjszx.wenshu.util;

import android.icu.text.Transliterator;

import java.text.Normalizer;
import java.util.Locale;

/** 中文姓名的拼音搜索：支持全拼、首字母和原文。 */
public final class PinyinUtils {

    private static final Transliterator HAN_LATIN =
            Transliterator.getInstance("Han-Latin");

    private PinyinUtils() {
    }

    public static boolean matches(String name, String studentNo, String query) {
        String q = normalize(query);
        if (q.isEmpty()) {
            return true;
        }
        String n = name == null ? "" : name;
        if (n.toLowerCase(Locale.ROOT).contains(q)
                || (studentNo != null && studentNo.toLowerCase(Locale.ROOT).contains(q))) {
            return true;
        }
        String pinyin = fullPinyin(n);
        if (!pinyin.isEmpty() && pinyin.contains(q)) {
            return true;
        }
        String initials = initials(n);
        return !initials.isEmpty() && initials.contains(q);
    }

    public static String fullPinyin(String name) {
        if (name == null || name.isEmpty()) {
            return "";
        }
        StringBuilder result = new StringBuilder();
        for (int i = 0; i < name.length(); ) {
            int codePoint = name.codePointAt(i);
            String token = transliterate(new String(Character.toChars(codePoint)));
            result.append(token);
            i += Character.charCount(codePoint);
        }
        return normalize(result.toString());
    }

    public static String initials(String name) {
        if (name == null || name.isEmpty()) {
            return "";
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
        return normalize(result.toString());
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
