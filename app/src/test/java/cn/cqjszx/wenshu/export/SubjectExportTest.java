package cn.cqjszx.wenshu.export;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;

import cn.cqjszx.wenshu.data.entity.SubjectCell;
import cn.cqjszx.wenshu.data.xlsx.XlsxReader;

public class SubjectExportTest {

    private static long day(int month, int day) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(2026, month - 1, day, 10, 0, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    private static SubjectCell cell(long homeworkId, String title, long createdAt,
                                    long classId, String className, String no, String name,
                                    boolean submitted) {
        SubjectCell cell = new SubjectCell();
        cell.homeworkId = homeworkId;
        cell.homeworkTitle = title;
        cell.homeworkCreatedAt = createdAt;
        cell.classId = classId;
        cell.className = className;
        cell.studentNo = no;
        cell.studentName = name;
        cell.submitted = submitted;
        return cell;
    }

    private static List<SubjectCell> sample() {
        long first = day(9, 3);
        long second = day(9, 5);
        List<SubjectCell> cells = new ArrayList<>();
        cells.add(cell(1, "练习册", first, 1, "初二(12)班", "01", "张三", true));
        cells.add(cell(1, "练习册", first, 1, "初二(12)班", "02", "李四", false));
        cells.add(cell(2, "试卷", second, 1, "初二(12)班", "01", "张三", false));
        cells.add(cell(2, "试卷", second, 1, "初二(12)班", "02", "李四", true));
        return cells;
    }

    @Test
    public void buildsStudentByHomeworkMatrix() throws Exception {
        byte[] bytes = SubjectExport.build("数学", sample());
        XlsxReader.Workbook workbook = XlsxReader.read(new ByteArrayInputStream(bytes));

        // 需求：只输出名单矩阵，不再附带「说明」页
        assertEquals(1, workbook.getSheetNames().size());
        assertEquals("数学", workbook.getSheetNames().get(0));

        List<List<String>> sheet = workbook.readSheet(0);
        assertEquals("序号", sheet.get(0).get(0));
        assertEquals("学号", sheet.get(0).get(1));
        assertEquals("姓名", sheet.get(0).get(2));
        assertEquals("练习册(09-03)", sheet.get(0).get(3));
        assertEquals("试卷(09-05)", sheet.get(0).get(4));

        assertEquals(3, sheet.size());
        assertEquals("张三", sheet.get(1).get(2));
        assertEquals(ReportExcelExporter.STATUS_DONE, sheet.get(1).get(3));
        assertEquals(ReportExcelExporter.STATUS_MISSING, sheet.get(1).get(4));
        assertEquals("李四", sheet.get(2).get(2));
        assertEquals(ReportExcelExporter.STATUS_MISSING, sheet.get(2).get(3));
        assertEquals(ReportExcelExporter.STATUS_DONE, sheet.get(2).get(4));
    }

    @Test
    public void addsClassColumnOnlyAcrossClasses() throws Exception {
        long first = day(9, 3);
        List<SubjectCell> cells = new ArrayList<>(sample());
        cells.add(cell(1, "练习册", first, 2, "初二(13)班", "01", "王五", true));
        cells.add(cell(2, "试卷", day(9, 5), 2, "初二(13)班", "01", "王五", false));

        List<List<String>> sheet = XlsxReader.read(new ByteArrayInputStream(
                SubjectExport.build("数学", cells))).readSheet(0);
        assertEquals("班级", sheet.get(0).get(1));
        assertEquals("初二(12)班", sheet.get(1).get(1));
        assertEquals("初二(13)班", sheet.get(3).get(1));
    }

    @Test
    public void opensInExcelWithFrozenHeaderAndFilter() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(
                SubjectExport.build("数学", sample())))) {
            assertEquals(1, workbook.getNumberOfSheets());
            assertTrue(workbook.getSheetAt(0).getCTWorksheet().getSheetViews()
                    .getSheetViewArray(0).isSetPane());
            assertTrue(workbook.getSheetAt(0).getCTWorksheet().isSetAutoFilter());
        }
    }

    @Test
    public void fileNameIsSafeAndIdentifiesClass() {
        String name = SubjectExport.defaultFileName("初二(12)班", "数学", 0L, 0L);
        assertTrue(name.startsWith("作业统计-初二(12)班-数学-"));
        assertTrue(name.contains("全部"));
        assertFalse(name.contains("/") || name.contains(":"));
    }
}
