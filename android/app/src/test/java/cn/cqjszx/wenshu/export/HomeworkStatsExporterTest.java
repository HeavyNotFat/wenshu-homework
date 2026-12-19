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

import cn.cqjszx.wenshu.data.entity.HomeworkStats;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.Submission;
import cn.cqjszx.wenshu.data.xlsx.XlsxReader;

public class HomeworkStatsExporterTest {

    private static long day(int month, int date) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(2026, month - 1, date, 10, 0, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    private static Student student(long id, String no, String name, int seatNo) {
        Student student = Student.create(1L, no, name, seatNo, 0L);
        student.id = id;
        return student;
    }

    private static HomeworkSummary homeworkDay(long id, String title, long createdAt) {
        HomeworkSummary summary = new HomeworkSummary();
        summary.id = id;
        summary.classId = 1L;
        summary.title = title;
        summary.createdAt = createdAt;
        return summary;
    }

    /** 数学大本：12-13 布置一次、12-14 再布置一次，第二次张三补交。 */
    private static List<HomeworkStats> sample() {
        HomeworkStats stats = new HomeworkStats();
        stats.className = "初二(12)班";
        stats.itemTitle = "数学大本";
        stats.days.add(homeworkDay(1L, "数学大本", day(12, 13)));
        stats.days.add(homeworkDay(2L, "数学大本", day(12, 14)));
        stats.students.add(student(11L, "01", "张三", 1));
        stats.students.add(student(12L, "02", "李四", 2));
        stats.initGrid();
        stats.setStatus(0, 0, Submission.STATUS_ON_TIME);
        stats.setStatus(1, 0, Submission.STATUS_ON_TIME);
        stats.setStatus(0, 1, Submission.STATUS_LATE);
        List<HomeworkStats> items = new ArrayList<>();
        items.add(stats);
        return items;
    }

    @Test
    public void writesOneBlockPerItemWithOwnTitleRow() throws Exception {
        List<List<String>> sheet = XlsxReader.read(new ByteArrayInputStream(
                HomeworkStatsExporter.build("初二(12)班", sample()))).readSheet(0);

        assertEquals("数学大本（26-12-13 ~ 26-12-14）", sheet.get(0).get(0));
        assertEquals("序号", sheet.get(1).get(0));
        assertEquals("学号", sheet.get(1).get(1));
        assertEquals("姓名", sheet.get(1).get(2));
        assertEquals("26-12-13", sheet.get(1).get(3));
        assertEquals("26-12-14", sheet.get(1).get(4));

        assertEquals("张三", sheet.get(2).get(2));
        assertEquals(HomeworkStatsExporter.MARK_ON_TIME, sheet.get(2).get(3));
        assertEquals(HomeworkStatsExporter.MARK_LATE, sheet.get(2).get(4));

        // 李四第二天没交，格子必须是 ✗ 而不是空白
        assertEquals("李四", sheet.get(3).get(2));
        assertEquals(HomeworkStatsExporter.MARK_ON_TIME, sheet.get(3).get(3));
        assertEquals(HomeworkStatsExporter.MARK_MISSING, sheet.get(3).get(4));
    }

    @Test
    public void stacksSecondItemBelowFirstWithBlankSeparator() throws Exception {
        List<HomeworkStats> items = new ArrayList<>(sample());
        HomeworkStats english = new HomeworkStats();
        english.className = "初二(12)班";
        english.itemTitle = "英语听写";
        english.days.add(homeworkDay(9L, "英语听写", day(12, 15)));
        english.students.add(student(11L, "01", "张三", 1));
        english.initGrid();
        english.setStatus(0, 0, Submission.STATUS_ON_TIME);
        items.add(english);

        List<List<String>> sheet = XlsxReader.read(new ByteArrayInputStream(
                HomeworkStatsExporter.build("初二(12)班", items))).readSheet(0);

        // 第一段 5 行（抬头、表头、2 名学生、空行），第二段从第 6 行开始
        assertEquals("英语听写（26-12-15）", sheet.get(5).get(0));
        assertEquals("26-12-15", sheet.get(6).get(3));
        assertEquals(HomeworkStatsExporter.MARK_ON_TIME, sheet.get(7).get(3));
    }

    @Test
    public void mergesTitleRowAcrossWholeTable() throws Exception {
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(
                HomeworkStatsExporter.build("初二(12)班", sample())))) {
            assertEquals(1, workbook.getNumberOfSheets());
            String reference = workbook.getSheetAt(0).getCTWorksheet().getMergeCells()
                    .getMergeCellArray(0).getRef();
            // 3 个名单列 + 2 个日期列
            assertEquals("A1:E1", reference);
        }
    }

    @Test
    public void fileNameCarriesClassAndDate() {
        String name = HomeworkStatsExporter.defaultFileName("初二(12)班", day(12, 13));
        assertTrue(name.startsWith("作业统计-初二(12)班-"));
        assertTrue(name.endsWith("26-12-13"));
        assertFalse(name.contains("/") || name.contains(":"));
    }
}
