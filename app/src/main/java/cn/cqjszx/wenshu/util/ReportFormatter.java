package cn.cqjszx.wenshu.util;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import cn.cqjszx.wenshu.data.entity.Student;

/**
 * 名单文本的拼装逻辑，独立成纯函数便于单元测试。
 *
 * <p>输出格式是老师直接发到家长群/班级群的文案，所以保留中文标点，
 * 并同时给出「序号 + 姓名 + 学号」，避免同名同姓时认错人。
 */
public final class ReportFormatter {

    private ReportFormatter() {
    }

    public static String buildUnsubmittedText(String className, String homeworkTitle,
                                              List<Student> unsubmitted) {
        StringBuilder sb = new StringBuilder();
        String title = homeworkTitle == null || homeworkTitle.trim().isEmpty()
                ? "本次作业" : homeworkTitle.trim();
        sb.append("【").append(className).append("】").append(title)
                .append(" 未交名单（共 ").append(unsubmitted.size()).append(" 人）");
        if (unsubmitted.isEmpty()) {
            sb.append("\n全员已交，感谢配合！");
            return sb.toString();
        }
        for (int i = 0; i < unsubmitted.size(); i++) {
            Student student = unsubmitted.get(i);
            sb.append('\n').append(i + 1).append(". ").append(student.name)
                    .append("（").append(student.studentNo).append("）");
        }
        return sb.toString();
    }

    public static String buildCsv(List<Student> students) {
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF').append("序号,学号,姓名\n");
        for (int i = 0; i < students.size(); i++) {
            Student student = students.get(i);
            sb.append(i + 1).append(',')
                    .append(escapeCsv(student.studentNo)).append(',')
                    .append(escapeCsv(student.name)).append('\n');
        }
        return sb.toString();
    }

    public static String buildPlainNames(List<Student> students) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < students.size(); i++) {
            if (i > 0) {
                sb.append('、');
            }
            sb.append(students.get(i).name);
        }
        return sb.toString();
    }

    public static String formatTime(long epochMillis) {
        if (epochMillis <= 0) {
            return "";
        }
        return new SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
                .format(new Date(epochMillis));
    }

    public static String formatDateTime(long epochMillis) {
        if (epochMillis <= 0) {
            return "";
        }
        return new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA)
                .format(new Date(epochMillis));
    }

    public static String formatMonthDay(long epochMillis) {
        if (epochMillis <= 0) {
            return "";
        }
        return new SimpleDateFormat("MM-dd", Locale.CHINA)
                .format(new Date(epochMillis));
    }

    public static String formatDate(long epochMillis) {
        if (epochMillis <= 0) {
            return "全部";
        }
        return new SimpleDateFormat("yyyyMMdd", Locale.CHINA)
                .format(new Date(epochMillis));
    }

    private static String escapeCsv(String value) {
        if (value == null) {
            return "";
        }
        if (value.contains(",") || value.contains("\"") || value.contains("\n")) {
            return "\"" + value.replace("\"", "\"\"") + "\"";
        }
        return value;
    }
}
