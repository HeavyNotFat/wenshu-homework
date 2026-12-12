package cn.cqjszx.wenshu.data.imports;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从作业名称里识别页数，并把页码片段从标题中剥离。
 *
 * <p>支持 {@code P12-15}、{@code 12~15页}、{@code 第12页}、{@code 12页} 等写法；
 * 无法识别时页数按 1 处理。
 */
public final class HomeworkMetaParser {

    public static final class Parsed {
        public final String title;
        public final int pages;

        Parsed(String title, int pages) {
            this.title = title;
            this.pages = pages;
        }
    }

    private static final Pattern RANGE = Pattern.compile(
            "(?i)(?:p|第)?\\s*(\\d{1,3})\\s*(?:-|~|—|至|到)\\s*(\\d{1,3})\\s*页?");
    private static final Pattern SINGLE = Pattern.compile(
            "(?i)(?:p|第)?\\s*(\\d{1,3})\\s*页");

    private HomeworkMetaParser() {
    }

    public static Parsed parse(String raw) {
        String title = raw == null ? "" : raw.trim();
        if (title.isEmpty()) {
            return new Parsed("", 1);
        }
        int pages = 1;
        String cleaned = title;
        Matcher range = RANGE.matcher(title);
        if (range.find()) {
            int start = parseInt(range.group(1));
            int end = parseInt(range.group(2));
            int count = Math.abs(end - start) + 1;
            if (count > 0 && count <= 200) {
                pages = count;
                cleaned = remove(title, range.start(), range.end());
            }
        } else {
            Matcher single = SINGLE.matcher(title);
            if (single.find()) {
                pages = 1;
                cleaned = remove(title, single.start(), single.end());
            }
        }
        cleaned = cleaned.replaceAll("[\\s,，、;；:：\\-—_]+$", "").trim();
        if (cleaned.isEmpty()) {
            cleaned = title;
        }
        return new Parsed(cleaned, pages);
    }

    private static String remove(String text, int start, int end) {
        return (text.substring(0, start) + " " + text.substring(end))
                .replaceAll("\\s+", " ")
                .trim();
    }

    private static int parseInt(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException error) {
            return 0;
        }
    }
}
