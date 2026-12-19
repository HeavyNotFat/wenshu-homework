package cn.cqjszx.wenshu.export;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.util.List;

import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.xlsx.XlsxReader;

/** Excel 导出：先用自研读取器验证内容，再用 POI 验证 Excel 兼容性。 */
public class ReportExcelExporterTest {

    private static Student student(long id, String no, String name) {
        Student student = new Student();
        student.id = id;
        student.studentNo = no;
        student.name = name;
        return student;
    }

    private static ReportExcelExporter.Data sampleData() {
        ReportExcelExporter.Data data = new ReportExcelExporter.Data();
        data.className = "初二(12)班";
        data.homeworkTitle = "数学练习册 P32";
        data.subject = "数学";
        data.exportedAt = 1_700_000_000_000L;
        data.submitted.add(student(1, "01", "张三"));
        data.submitted.add(student(2, "02", "李四"));
        data.submitted.add(student(3, "03", "王五"));
        data.unsubmitted.add(student(10, "10", "赵六"));
        data.unsubmitted.add(student(9, "09", "钱七"));
        return data;
    }

    @Test
    public void writesRosterWithStatusAndTwoNameLists() throws Exception {
        byte[] bytes = ReportExcelExporter.build(sampleData());
        XlsxReader.Workbook workbook = XlsxReader.read(new ByteArrayInputStream(bytes));

        assertEquals(3, workbook.getSheetNames().size());
        assertEquals("全部名单", workbook.getSheetNames().get(0));
        assertEquals("未交名单", workbook.getSheetNames().get(1));
        assertEquals("已交名单", workbook.getSheetNames().get(2));

        List<List<String>> roster = workbook.readSheet(0);
        assertEquals(4, roster.get(0).size());
        assertEquals("序号", roster.get(0).get(0));
        assertEquals("学号", roster.get(0).get(1));
        assertEquals("姓名", roster.get(0).get(2));
        assertEquals("状态", roster.get(0).get(3));
        assertEquals("6", String.valueOf(roster.size()));
        // 按学号排序：01 02 03 09 10
        assertEquals("张三", roster.get(1).get(2));
        assertEquals(ReportExcelExporter.STATUS_DONE, roster.get(1).get(3));
        assertEquals("钱七", roster.get(4).get(2));
        assertEquals(ReportExcelExporter.STATUS_MISSING, roster.get(4).get(3));
        assertEquals("赵六", roster.get(5).get(2));
        assertEquals(ReportExcelExporter.STATUS_MISSING, roster.get(5).get(3));

        List<List<String>> unsubmitted = workbook.readSheet(1);
        assertEquals("序号", unsubmitted.get(0).get(0));
        assertEquals("2", String.valueOf(unsubmitted.size() - 1));
        assertEquals("09", unsubmitted.get(1).get(1));
        assertEquals("10", unsubmitted.get(2).get(1));
    }

    @Test
    public void excelCanOpenViaPoi() throws Exception {
        byte[] bytes = ReportExcelExporter.build(sampleData());
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertEquals(3, workbook.getNumberOfSheets());

            Sheet roster = workbook.getSheetAt(0);
            assertEquals("全部名单", roster.getSheetName());
            assertEquals("状态", roster.getRow(0).getCell(3).getStringCellValue());
            assertEquals(ReportExcelExporter.STATUS_DONE,
                    roster.getRow(1).getCell(3).getStringCellValue());
            assertEquals(ReportExcelExporter.STATUS_MISSING,
                    roster.getRow(4).getCell(3).getStringCellValue());
            assertEquals(5, roster.getLastRowNum());

            XSSFSheet submitted = workbook.getSheetAt(2);
            Row header = submitted.getRow(0);
            assertEquals("序号", header.getCell(0).getStringCellValue());
            assertEquals("学号", header.getCell(1).getStringCellValue());
            assertEquals(3, submitted.getLastRowNum());
            assertEquals("张三", submitted.getRow(1).getCell(2).getStringCellValue());
            assertTrue("表头应冻结", submitted.getCTWorksheet().getSheetViews()
                    .getSheetViewArray(0).isSetPane());
            assertTrue("表头应有自动筛选", submitted.getCTWorksheet().isSetAutoFilter());
            assertTrue("列宽应被设置", submitted.getColumnWidth(1) > 0);
        }
    }

    @Test
    public void leadingZerosSurviveExcelRoundTrip() throws Exception {
        ReportExcelExporter.Data data = new ReportExcelExporter.Data();
        data.className = "测试班";
        data.homeworkTitle = "作业";
        data.submitted.add(student(1, "007", "甲"));
        byte[] bytes = ReportExcelExporter.build(data);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertEquals("007",
                    workbook.getSheetAt(2).getRow(1).getCell(1).getStringCellValue());
            assertEquals("007",
                    workbook.getSheetAt(0).getRow(1).getCell(1).getStringCellValue());
        }
    }

    @Test
    public void specialCharactersAreEscaped() throws Exception {
        ReportExcelExporter.Data data = new ReportExcelExporter.Data();
        data.className = "A&B<班>";
        data.homeworkTitle = "1+1=2 \"测验\"";
        data.submitted.add(student(1, "01", "小<明>&"));
        byte[] bytes = ReportExcelExporter.build(data);
        try (XSSFWorkbook workbook = new XSSFWorkbook(new ByteArrayInputStream(bytes))) {
            assertEquals("小<明>&",
                    workbook.getSheetAt(0).getRow(1).getCell(2).getStringCellValue());
        }
    }

    @Test
    public void rosterListsEveryStudentExactlyOnce() throws Exception {
        ReportExcelExporter.Data data = new ReportExcelExporter.Data();
        data.submitted.add(student(1, "01", "甲"));
        data.unsubmitted.add(student(2, "02", "乙"));
        data.unsubmitted.add(student(3, "03", "丙"));
        byte[] bytes = ReportExcelExporter.build(data);
        XlsxReader.Workbook workbook = XlsxReader.read(new ByteArrayInputStream(bytes));
        List<List<String>> roster = workbook.readSheet(0);
        assertEquals(4, roster.size());
        int done = 0;
        int missing = 0;
        for (int i = 1; i < roster.size(); i++) {
            if (ReportExcelExporter.STATUS_DONE.equals(roster.get(i).get(3))) {
                done++;
            } else if (ReportExcelExporter.STATUS_MISSING.equals(roster.get(i).get(3))) {
                missing++;
            }
        }
        assertEquals(1, done);
        assertEquals(2, missing);
    }

    @Test
    public void defaultFileNameIsSafe() {
        String name = ReportExcelExporter.defaultFileName("初二(12)班", "数学/练习:1");
        assertTrue(name.startsWith("作业统计-"));
        assertTrue(name.contains("收缴统计"));
        assertTrue(!name.contains("/") && !name.contains(":"));
    }
}
