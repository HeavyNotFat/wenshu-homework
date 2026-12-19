package cn.cqjszx.wenshu.data.imports;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把 OCR 识别出的名单文本解析成学生行。
 *
 * <p>只接受「学号 + 中文姓名」同时出现的行，支持：
 * {@code 01 张三}、{@code 1、张三}、{@code 张三 01}、{@code 01张三}。
 */
public final class OcrStudentParser {

    private static final Pattern NUMBER_FIRST = Pattern.compile(
            "^\\s*(\\d{1,6})\\s*[、.．,，:：\\-\\s]?\\s*([\\p{IsHan}·]{2,6})\\s*$");
    private static final Pattern NAME_FIRST = Pattern.compile(
            "^\\s*([\\p{IsHan}·]{2,6})\\s*[、.．,，:：\\-\\s]?\\s*(\\d{1,6})\\s*$");
    private static final Pattern DIGITS = Pattern.compile("^\\d{1,6}$");
    private static final Pattern HAN_NAME = Pattern.compile("^[\\p{IsHan}·]{2,6}$");

    private OcrStudentParser() {
    }

    public static List<ImportRow> parse(String text) {
        List<ImportRow> rows = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) {
            return rows;
        }
        Set<String> seen = new HashSet<>();
        for (String rawLine : text.split("\\r?\\n")) {
            String line = Normalizer.normalize(rawLine, Normalizer.Form.NFKC)
                    .replace('\u00A0', ' ')
                    .trim();
            if (line.isEmpty() || isHeader(line)) {
                continue;
            }
            String studentNo = null;
            String name = null;
            Matcher numberFirst = NUMBER_FIRST.matcher(line);
            Matcher nameFirst = NAME_FIRST.matcher(line);
            if (numberFirst.matches()) {
                studentNo = numberFirst.group(1);
                name = numberFirst.group(2);
            } else if (nameFirst.matches()) {
                name = nameFirst.group(1);
                studentNo = nameFirst.group(2);
            } else {
                String[] tokens = line.split("\\s+");
                String digitToken = null;
                String nameToken = null;
                for (String token : tokens) {
                    if (digitToken == null && DIGITS.matcher(token).matches()) {
                        digitToken = token;
                    } else if (nameToken == null && HAN_NAME.matcher(token).matches()) {
                        nameToken = token;
                    }
                }
                studentNo = digitToken;
                name = nameToken;
            }
            if (studentNo == null || name == null || !seen.add(studentNo)) {
                continue;
            }
            rows.add(new ImportRow(studentNo, name));
        }
        return rows;
    }

    private static boolean isHeader(String line) {
        return (line.contains("学号") || line.contains("姓名") || line.contains("序号"))
                && !line.matches(".*\\d.*[\\p{IsHan}]{2,6}.*");
    }
}
