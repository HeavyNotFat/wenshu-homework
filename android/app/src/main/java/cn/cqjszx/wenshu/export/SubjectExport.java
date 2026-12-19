package cn.cqjszx.wenshu.export;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import cn.cqjszx.wenshu.data.entity.SubjectCell;
import cn.cqjszx.wenshu.util.ReportFormatter;

/**
 * 按学科导出名单矩阵：每行一名学生，每列一次作业，单元格为 ✓ / ✗。
 *
 * <p>与「未交名单」导出保持同一套列语义（序号 / 学号 / 姓名 + 状态），
 * 因此老师不需要为两种报表分别适应格式。
 */
public final class SubjectExport {

    private static final class Column {
        final long homeworkId;
        final String title;
        final long createdAt;

        Column(SubjectCell cell) {
            this.homeworkId = cell.homeworkId;
            this.title = cell.homeworkTitle;
            this.createdAt = cell.homeworkCreatedAt;
        }
    }

    private static final class Row {
        final String className;
        final String studentNo;
        final String studentName;
        final Map<Long, Boolean> submitted = new LinkedHashMap<>();

        Row(SubjectCell cell) {
            this.className = cell.className;
            this.studentNo = cell.studentNo;
            this.studentName = cell.studentName;
        }
    }

    private SubjectExport() {
    }

    /**
     * 生成单表工作簿。
     *
     * @param subject 科目名，用作工作表名
     * @param cells   学生 × 作业的扁平投影，未交记录也必须出现
     * @throws IOException 写入 zip 失败时抛出
     */
    public static byte[] build(String subject, List<SubjectCell> cells) throws IOException {
        List<Column> columns = columns(cells);
        List<Row> rows = rows(cells);
        boolean showClass = multiClass(rows);

        XlsxWriter.Sheet sheet = new XlsxWriter.Sheet(
                subject == null || subject.trim().isEmpty() ? "科目统计" : subject.trim());
        sheet.widths(widths(columns, showClass));

        List<XlsxWriter.Cell> header = new ArrayList<>();
        header.add(XlsxWriter.Cell.header("序号"));
        if (showClass) {
            header.add(XlsxWriter.Cell.header("班级"));
        }
        header.add(XlsxWriter.Cell.header("学号"));
        header.add(XlsxWriter.Cell.header("姓名"));
        for (Column column : columns) {
            header.add(XlsxWriter.Cell.header(columnTitle(column)));
        }
        sheet.row(header);

        int index = 0;
        for (Row row : rows) {
            List<XlsxWriter.Cell> line = new ArrayList<>();
            line.add(XlsxWriter.Cell.of(String.valueOf(++index)));
            if (showClass) {
                line.add(XlsxWriter.Cell.of(value(row.className)));
            }
            line.add(XlsxWriter.Cell.of(value(row.studentNo)));
            line.add(XlsxWriter.Cell.of(value(row.studentName)));
            for (Column column : columns) {
                boolean done = Boolean.TRUE.equals(row.submitted.get(column.homeworkId));
                line.add(new XlsxWriter.Cell(done ? ReportExcelExporter.STATUS_DONE
                        : ReportExcelExporter.STATUS_MISSING,
                        done ? XlsxWriter.Style.STATUS_OK : XlsxWriter.Style.STATUS_BAD));
            }
            sheet.row(line);
        }
        if (!rows.isEmpty()) {
            sheet.freezeHeader().autoFilter();
        }

        List<XlsxWriter.Sheet> sheets = new ArrayList<>();
        sheets.add(sheet);
        ByteArrayOutputStream output = new ByteArrayOutputStream(8192);
        XlsxWriter.write(output, sheets);
        return output.toByteArray();
    }

    public static String defaultFileName(String className, String subject, long start, long end) {
        String prefix = className == null || className.trim().isEmpty()
                ? "" : className.trim() + "-";
        String name = "作业统计-" + prefix
                + (subject == null || subject.isEmpty() ? "全部学科" : subject)
                + "-科目统计-" + ReportFormatter.formatDate(start) + "_"
                + ReportFormatter.formatDate(end);
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static List<Column> columns(List<SubjectCell> cells) {
        Map<Long, Column> columns = new LinkedHashMap<>();
        for (SubjectCell cell : cells) {
            columns.putIfAbsent(cell.homeworkId, new Column(cell));
        }
        List<Column> sorted = new ArrayList<>(columns.values());
        sorted.sort(Comparator.comparingLong((Column column) -> column.createdAt)
                .thenComparingLong(column -> column.homeworkId));
        return sorted;
    }

    /** 依赖 SQL 的排序（班级、座位、学号、作业时间），按首次出现顺序建行。 */
    private static List<Row> rows(List<SubjectCell> cells) {
        Map<String, Row> rows = new LinkedHashMap<>();
        for (SubjectCell cell : cells) {
            String key = cell.classId + "\u0000" + value(cell.studentNo);
            Row row = rows.get(key);
            if (row == null) {
                row = new Row(cell);
                rows.put(key, row);
            }
            row.submitted.put(cell.homeworkId, cell.submitted);
        }
        return new ArrayList<>(rows.values());
    }

    private static boolean multiClass(List<Row> rows) {
        Set<String> names = new LinkedHashSet<>();
        for (Row row : rows) {
            names.add(value(row.className));
        }
        return names.size() > 1;
    }

    private static int[] widths(List<Column> columns, boolean showClass) {
        List<Integer> widths = new ArrayList<>();
        widths.add(8);
        if (showClass) {
            widths.add(14);
        }
        widths.add(16);
        widths.add(18);
        for (int i = 0; i < columns.size(); i++) {
            widths.add(12);
        }
        int[] result = new int[widths.size()];
        for (int i = 0; i < result.length; i++) {
            result[i] = widths.get(i);
        }
        return result;
    }

    private static String columnTitle(Column column) {
        String title = column.title == null || column.title.trim().isEmpty()
                ? "作业" : column.title.trim();
        String date = ReportFormatter.formatMonthDay(column.createdAt);
        return date.isEmpty() ? title : title + "(" + date + ")";
    }

    private static String value(String text) {
        return text == null ? "" : text;
    }
}
