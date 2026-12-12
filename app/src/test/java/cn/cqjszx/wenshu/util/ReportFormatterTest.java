package cn.cqjszx.wenshu.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import cn.cqjszx.wenshu.data.entity.Student;

/** 名单文案是老师直接发群的文本，格式必须稳定。 */
public class ReportFormatterTest {

    private static Student student(long id, String no, String name) {
        Student student = new Student();
        student.id = id;
        student.studentNo = no;
        student.name = name;
        return student;
    }

    private static List<Student> sample() {
        List<Student> students = new ArrayList<>();
        students.add(student(1, "03", "王小明"));
        students.add(student(2, "07", "李四"));
        return students;
    }

    @Test
    public void unsubmittedTextListsNamesWithNumbers() {
        String text = ReportFormatter.buildUnsubmittedText("初二(12)班", "数学练习册 P32", sample());
        assertTrue(text.startsWith("【初二(12)班】数学练习册 P32 未交名单（共 2 人）"));
        assertTrue(text.contains("1. 王小明（03）"));
        assertTrue(text.contains("2. 李四（07）"));
    }

    @Test
    public void emptyListSaysEveryoneSubmitted() {
        String text = ReportFormatter.buildUnsubmittedText("12班", null, new ArrayList<>());
        assertTrue(text.contains("共 0 人"));
        assertTrue(text.contains("全员已交"));
    }

    @Test
    public void nullHomeworkTitleFallsBack() {
        String text = ReportFormatter.buildUnsubmittedText("12班", "", sample());
        assertTrue(text.contains("本次作业"));
    }

    @Test
    public void csvHasBomHeaderAndRows() {
        String csv = ReportFormatter.buildCsv(sample());
        assertTrue("Excel 打开中文需要 BOM", csv.startsWith("\uFEFF"));
        assertTrue(csv.contains("序号,学号,姓名"));
        assertTrue(csv.contains("1,03,王小明"));
        assertTrue(csv.contains("2,07,李四"));
        assertEquals(3, csv.split("\n").length);
    }

    @Test
    public void csvEscapesSpecialCharacters() {
        List<Student> students = Arrays.asList(student(1, "001", "张,三"),
                student(2, "002", "李\"四"));
        String csv = ReportFormatter.buildCsv(students);
        assertTrue(csv.contains("\"张,三\""));
        assertTrue(csv.contains("\"李\"\"四\""));
    }

    @Test
    public void plainNamesJoinWithChineseComma() {
        assertEquals("王小明、李四", ReportFormatter.buildPlainNames(sample()));
    }

    @Test
    public void timeFormattingHandlesZero() {
        assertEquals("", ReportFormatter.formatTime(0));
        assertEquals("", ReportFormatter.formatDateTime(-1));
        assertTrue(ReportFormatter.formatDateTime(1_700_000_000_000L).startsWith("20"));
    }
}
