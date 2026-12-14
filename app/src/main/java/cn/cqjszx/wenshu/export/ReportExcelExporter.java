package cn.cqjszx.wenshu.export;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import cn.cqjszx.wenshu.data.entity.Student;

/**
 * 把一次作业的收缴结果导出为 Excel：全部名单（带状态）+ 未交名单 + 已交名单。
 *
 * <p>纯 Java 实现，JVM 单元测试与 Android 运行时共用同一份代码。
 */
public final class ReportExcelExporter {

    /** 状态列使用字符而不是图片，Excel/WPS 里可筛选、可复制。 */
    public static final String STATUS_DONE = "✓";
    public static final String STATUS_MISSING = "✗";
    public static final String STATUS_LEAVE = "假";

    public static final class Data {
        public String className;
        public String homeworkTitle;
        public String subject;
        public final List<Student> submitted = new ArrayList<>();
        public final List<Student> unsubmitted = new ArrayList<>();
        public final List<Student> leave = new ArrayList<>();
        public long exportedAt;
    }

    private static final class RosterRow {
        final Student student;
        final boolean submitted;
        final boolean leave;

        RosterRow(Student student, boolean submitted, boolean leave) {
            this.student = student;
            this.submitted = submitted;
            this.leave = leave;
        }
    }

    private ReportExcelExporter() {
    }

    public static byte[] build(Data data) throws IOException {
        List<XlsxWriter.Sheet> sheets = new ArrayList<>();
        sheets.add(rosterSheet(data));
        sheets.add(nameSheet("未交名单", sortByStudentNo(data.unsubmitted)));
        sheets.add(nameSheet("已交名单", sortByStudentNo(data.submitted)));
        if (!data.leave.isEmpty()) {
            sheets.add(nameSheet("请假名单", sortByStudentNo(data.leave)));
        }

        ByteArrayOutputStream out = new ByteArrayOutputStream(8192);
        XlsxWriter.write(out, sheets);
        return out.toByteArray();
    }

    public static String defaultFileName(String className, String homeworkTitle) {
        String name = "作业统计-" + (isBlank(className) ? "班级" : className) + "-"
                + (isBlank(homeworkTitle) ? "作业" : homeworkTitle) + "-收缴统计";
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static XlsxWriter.Sheet rosterSheet(Data data) {
        Set<Long> submittedIds = new HashSet<>();
        for (Student student : data.submitted) {
            submittedIds.add(student.id);
        }
        Set<Long> leaveIds = new HashSet<>();
        for (Student student : data.leave) {
            leaveIds.add(student.id);
        }
        List<RosterRow> rows = new ArrayList<>();
        for (Student student : data.submitted) {
            rows.add(new RosterRow(student, true, false));
        }
        for (Student student : data.leave) {
            rows.add(new RosterRow(student, false, true));
        }
        for (Student student : data.unsubmitted) {
            rows.add(new RosterRow(student, submittedIds.contains(student.id),
                    leaveIds.contains(student.id)));
        }
        rows.sort(Comparator.comparingDouble(
                        (RosterRow row) -> studentNoValue(row.student))
                .thenComparing(row -> value(row.student.name)));

        XlsxWriter.Sheet sheet = new XlsxWriter.Sheet("全部名单");
        sheet.widths(8, 16, 18, 8);
        sheet.row(XlsxWriter.Cell.header("序号"), XlsxWriter.Cell.header("学号"),
                XlsxWriter.Cell.header("姓名"), XlsxWriter.Cell.header("状态"));
        for (int i = 0; i < rows.size(); i++) {
            RosterRow row = rows.get(i);
            XlsxWriter.Cell statusCell;
            if (row.submitted) {
                statusCell = new XlsxWriter.Cell(STATUS_DONE, XlsxWriter.Style.STATUS_OK);
            } else if (row.leave) {
                statusCell = new XlsxWriter.Cell(STATUS_LEAVE, XlsxWriter.Style.STATUS_LEAVE);
            } else {
                statusCell = new XlsxWriter.Cell(STATUS_MISSING, XlsxWriter.Style.STATUS_BAD);
            }
            sheet.row(XlsxWriter.Cell.of(String.valueOf(i + 1)),
                    XlsxWriter.Cell.of(value(row.student.studentNo)),
                    XlsxWriter.Cell.of(value(row.student.name)),
                    statusCell);
        }
        if (!rows.isEmpty()) {
            sheet.freezeHeader().autoFilter();
        }
        return sheet;
    }

    private static XlsxWriter.Sheet nameSheet(String title, List<Student> students) {
        XlsxWriter.Sheet sheet = new XlsxWriter.Sheet(title);
        sheet.widths(8, 16, 18);
        sheet.row(XlsxWriter.Cell.header("序号"), XlsxWriter.Cell.header("学号"),
                XlsxWriter.Cell.header("姓名"));
        for (int i = 0; i < students.size(); i++) {
            Student student = students.get(i);
            sheet.row(XlsxWriter.Cell.of(String.valueOf(i + 1)),
                    XlsxWriter.Cell.of(value(student.studentNo)),
                    XlsxWriter.Cell.of(value(student.name)));
        }
        if (!students.isEmpty()) {
            sheet.freezeHeader().autoFilter();
        }
        return sheet;
    }

    private static List<Student> sortByStudentNo(List<Student> source) {
        List<Student> copy = new ArrayList<>(source);
        copy.sort(Comparator.comparingDouble(ReportExcelExporter::studentNoValue)
                .thenComparing(student -> value(student.name)));
        return copy;
    }

    /** 学号可能是 "007" 这类带前导零的字符串，优先按数值排序，退化为字典序。 */
    private static double studentNoValue(Student student) {
        String no = student.studentNo == null ? "" : student.studentNo.trim();
        try {
            return Double.parseDouble(no);
        } catch (NumberFormatException e) {
            return Double.MAX_VALUE;
        }
    }

    private static String value(String text) {
        return text == null ? "" : text;
    }

    private static boolean isBlank(String text) {
        return text == null || text.trim().isEmpty();
    }
}
