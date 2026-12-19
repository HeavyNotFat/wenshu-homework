package cn.cqjszx.wenshu.export;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.data.entity.HomeworkStats;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.Submission;
import cn.cqjszx.wenshu.util.DayKey;

/**
 * 作业统计导出：每个作业项一段，独占抬头 + 序号/学号/姓名 + 每个布置日一列。
 *
 * <pre>
 * 数学大本
 * 序号 | 学号 | 姓名 | 26-12-13 | 26-12-14
 * 1    | 01   | 张三 | ✓        | 补
 * </pre>
 *
 * <p>纯 Java 实现，JVM 单元测试与 Android 运行时共用同一份代码。
 */
public final class HomeworkStatsExporter {

    /** 按时交。 */
    public static final String MARK_ON_TIME = "✓";
    /** 补交。 */
    public static final String MARK_LATE = "补";
    /** 未交。 */
    public static final String MARK_MISSING = "✗";
    public static final String MARK_LEAVE = "假";

    private HomeworkStatsExporter() {
    }

    /**
     * 生成单表工作簿，按 {@code items} 的顺序自上而下堆叠。
     *
     * :param className: 班级名，写进文件名与首行
     * :param items: 每个作业项一份统计矩阵
     * :returns: xlsx 字节
     * :raises IOException: 写 zip 失败时抛出
     */
    public static byte[] build(String className, List<HomeworkStats> items) throws IOException {
        XlsxWriter.Sheet sheet = new XlsxWriter.Sheet(
                className == null || className.trim().isEmpty() ? "作业统计" : className.trim());

        int maxDays = 0;
        for (HomeworkStats item : items) {
            maxDays = Math.max(maxDays, item.days.size());
        }
        sheet.widths(widths(maxDays));

        boolean first = true;
        for (HomeworkStats item : items) {
            if (!first) {
                sheet.row();
            }
            first = false;
            sheet.title(titleOf(item), 3 + maxDays);
            List<XlsxWriter.Cell> header = new ArrayList<>();
            header.add(XlsxWriter.Cell.header("序号"));
            header.add(XlsxWriter.Cell.header("学号"));
            header.add(XlsxWriter.Cell.header("姓名"));
            for (HomeworkSummary day : item.days) {
                header.add(XlsxWriter.Cell.header(DayKey.label(day.createdAt)));
            }
            sheet.row(header);

            for (int row = 0; row < item.students.size(); row++) {
                Student student = item.students.get(row);
                List<XlsxWriter.Cell> line = new ArrayList<>();
                line.add(XlsxWriter.Cell.of(String.valueOf(row + 1)));
                line.add(XlsxWriter.Cell.of(value(student.studentNo)));
                line.add(XlsxWriter.Cell.of(value(student.name)));
                for (int day = 0; day < item.days.size(); day++) {
                    line.add(statusCell(item.statusAt(row, day)));
                }
                sheet.row(line);
            }
        }

        List<XlsxWriter.Sheet> sheets = new ArrayList<>();
        sheets.add(sheet);
        ByteArrayOutputStream output = new ByteArrayOutputStream(8192);
        XlsxWriter.write(output, sheets);
        return output.toByteArray();
    }

    public static String defaultFileName(String className, long exportedAt) {
        String name = "作业统计-" + (isBlank(className) ? "班级" : className.trim())
                + "-" + DayKey.label(exportedAt);
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static XlsxWriter.Cell statusCell(int status) {
        if (status == Submission.STATUS_LEAVE) {
            return new XlsxWriter.Cell(MARK_LEAVE, XlsxWriter.Style.STATUS_LEAVE);
        }
        if (status == Submission.STATUS_LATE) {
            return new XlsxWriter.Cell(MARK_LATE, XlsxWriter.Style.STATUS_LATE);
        }
        if (status == Submission.STATUS_ON_TIME) {
            return new XlsxWriter.Cell(MARK_ON_TIME, XlsxWriter.Style.STATUS_OK);
        }
        return new XlsxWriter.Cell(MARK_MISSING, XlsxWriter.Style.STATUS_BAD);
    }

    /** 抬头带上首列布置日，同一天布置两次时也能区分。 */
    private static String titleOf(HomeworkStats item) {
        String title = isBlank(item.itemTitle) ? "作业" : item.itemTitle.trim();
        if (item.days.isEmpty()) {
            return title;
        }
        String firstDay = DayKey.label(item.days.get(0).createdAt);
        String lastDay = DayKey.label(item.days.get(item.days.size() - 1).createdAt);
        if (firstDay.isEmpty()) {
            return title;
        }
        String range = item.days.size() == 1 || firstDay.equals(lastDay)
                ? firstDay : firstDay + " ~ " + lastDay;
        return title + "（" + range + "）";
    }

    private static int[] widths(int maxDays) {
        List<Integer> widths = new ArrayList<>();
        widths.add(8);
        widths.add(16);
        widths.add(18);
        for (int i = 0; i < maxDays; i++) {
            widths.add(11);
        }
        int[] result = new int[widths.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = widths.get(i);
        }
        return result;
    }

    private static String value(String text) {
        return text == null ? "" : text;
    }

    private static boolean isBlank(String text) {
        return text == null || text.trim().isEmpty();
    }
}
