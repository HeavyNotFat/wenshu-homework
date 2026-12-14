package cn.cqjszx.wenshu.data.imports;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assume.assumeTrue;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** 表头识别与真实名单文件的兼容性。 */
public class StudentFileParserTest {

    private static byte[] workbookWithHeader(String noTitle, String nameTitle)
            throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("Sheet1");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue(noTitle);
            header.createCell(1).setCellValue(nameTitle);
            for (int i = 1; i <= 3; i++) {
                Row row = sheet.createRow(i);
                row.createCell(0).setCellValue(String.format("%02d", i));
                row.createCell(1).setCellValue("学生" + i);
            }
            workbook.write(out);
            return out.toByteArray();
        }
    }

    @Test
    public void parsesXlsxWithStandardHeader() throws Exception {
        StudentFileParser.Result result = StudentFileParser.parse(
                new ByteArrayInputStream(workbookWithHeader("学号", "姓名")), "名单.xlsx");
        assertEquals(3, result.rows.size());
        assertEquals("01", result.rows.get(0).studentNo);
        assertEquals("学生1", result.rows.get(0).name);
    }

    @Test
    public void acceptsHeaderAliases() throws Exception {
        StudentFileParser.Result result = StudentFileParser.parse(
                new ByteArrayInputStream(workbookWithHeader("编号", "学生姓名")), "名单.xlsx");
        assertEquals(3, result.rows.size());
    }

    @Test
    public void parsesCsvWithBom() throws Exception {
        String csv = "\uFEFF学号,姓名\n01,张三\n02,李四\n";
        StudentFileParser.Result result = StudentFileParser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "名单.csv");
        assertEquals(2, result.rows.size());
        assertEquals("张三", result.rows.get(0).name);
        assertEquals("02", result.rows.get(1).studentNo);
    }

    @Test
    public void skipsBlankRowsAndTrimsSpaces() throws Exception {
        String csv = "学号,姓名\n 01 , 张三 \n,,\n02,李四\n";
        StudentFileParser.Result result = StudentFileParser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "名单.csv");
        assertEquals(2, result.rows.size());
        assertEquals("01", result.rows.get(0).studentNo);
        assertEquals("张三", result.rows.get(0).name);
    }

    @Test
    public void fallsBackToFirstTwoColumnsWhenHeaderUnknown() throws Exception {
        String csv = "id,name\n01,张三\n";
        StudentFileParser.Result result = StudentFileParser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "名单.csv");
        assertEquals(1, result.rows.size());
        assertEquals("01", result.rows.get(0).studentNo);
        assertEquals("张三", result.rows.get(0).name);
    }

    @Test
    public void realClassListFileIfPresent() throws Exception {
        // 单元测试的工作目录是 app/，名单文件在工程根目录
        File file = new File("../12班学生信息-清理.xlsx");
        assumeTrue("工程根目录没有真实名单时跳过", file.exists());
        try (InputStream stream = new FileInputStream(file)) {
            StudentFileParser.Result result = StudentFileParser.parse(stream, file.getName());
            assertTrue("真实名单应有 60 人以上", result.rows.size() >= 60);
            for (ImportRow row : result.rows) {
                assertTrue("学号不能为空：" + row, row.studentNo != null
                        && !row.studentNo.trim().isEmpty());
                assertTrue("姓名不能为空：" + row, row.name != null && !row.name.trim().isEmpty());
            }
        }
    }

    @Test
    public void skipsTitleRowBeforeHeader() throws Exception {
        String csv = "12班学生信息\n序号,姓名\n1,张三\n2,李四\n";
        StudentFileParser.Result result = StudentFileParser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "名单.csv");
        assertEquals(2, result.rows.size());
        assertEquals("1", result.rows.get(0).studentNo);
        assertEquals("张三", result.rows.get(0).name);
        assertEquals("李四", result.rows.get(1).name);
    }

    @Test
    public void skipsHeaderWhenNoAliasMatched() throws Exception {
        String csv = "12班学生信息\n学号,姓名\n01,张三\n";
        StudentFileParser.Result result = StudentFileParser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "名单.csv");
        assertEquals(1, result.rows.size());
        assertEquals("01", result.rows.get(0).studentNo);
        assertEquals("张三", result.rows.get(0).name);
    }

    @Test
    public void prefersStudentNoOverIndexColumn() throws Exception {
        String csv = "序号,学号,姓名\n1,01,张三\n";
        StudentFileParser.Result result = StudentFileParser.parse(
                new ByteArrayInputStream(csv.getBytes(StandardCharsets.UTF_8)), "名单.csv");
        assertEquals(1, result.rows.size());
        assertEquals("01", result.rows.get(0).studentNo);
        assertEquals("张三", result.rows.get(0).name);
    }

    @Test
    public void emptySheetProducesReadableError() {
        byte[] empty;
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("空表");
            workbook.write(out);
            empty = out.toByteArray();
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        try {
            StudentFileParser.parse(new ByteArrayInputStream(empty), "空表.xlsx");
            org.junit.Assert.fail("空表应报错");
        } catch (IOException expected) {
            assertTrue(expected.getMessage() != null);
        }
    }

    @Test
    public void resultExposesHeaderNote() throws Exception {
        StudentFileParser.Result result = StudentFileParser.parse(
                new ByteArrayInputStream(workbookWithHeader("学号", "姓名")), "名单.xlsx");
        assertTrue(result.headerNote.contains("表头"));
        List<ImportRow> rows = result.rows;
        assertTrue(rows.get(0).toString().contains("学生1"));
    }
}
