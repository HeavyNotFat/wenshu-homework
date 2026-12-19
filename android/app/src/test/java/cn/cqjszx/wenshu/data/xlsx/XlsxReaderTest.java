package cn.cqjszx.wenshu.data.xlsx;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

/**
 * 自研 xlsx 解析器对 Apache POI 生成的表格做交叉验证。
 *
 * <p>POI 只在测试作用域使用：它在 Android 运行期依赖 XmlBeans/StAX，无法直接上机，
 * 但用来生成标准 xlsx 并对照解析结果非常合适。
 */
public class XlsxReaderTest {

    private static byte[] buildSampleWorkbook() throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = workbook.createSheet("12班");
            Row header = sheet.createRow(0);
            header.createCell(0).setCellValue("学号");
            header.createCell(1).setCellValue("姓名");
            for (int i = 1; i <= 5; i++) {
                Row row = sheet.createRow(i);
                row.createCell(0).setCellValue(i);
                row.createCell(1).setCellValue("学生" + i);
            }
            // 留空列制造列空洞，验证按列引用定位
            Row gap = sheet.createRow(6);
            gap.createCell(0).setCellValue(6);
            gap.createCell(3).setCellValue("备注");
            workbook.write(out);
            return out.toByteArray();
        }
    }

    @Test
    public void readsSheetNamesAndCells() throws Exception {
        XlsxReader.Workbook workbook = XlsxReader.read(
                new ByteArrayInputStream(buildSampleWorkbook()));
        assertEquals(1, workbook.getSheetNames().size());
        assertEquals("12班", workbook.getSheetNames().get(0));

        List<List<String>> rows = workbook.readSheet(0);
        assertTrue(rows.size() >= 7);
        assertEquals("学号", rows.get(0).get(0));
        assertEquals("姓名", rows.get(0).get(1));
        assertEquals("1", rows.get(1).get(0));
        assertEquals("学生1", rows.get(1).get(1));
    }

    @Test
    public void numericCellsAreNormalizedWithoutTrailingZero() throws Exception {
        XlsxReader.Workbook workbook = XlsxReader.read(
                new ByteArrayInputStream(buildSampleWorkbook()));
        List<List<String>> rows = workbook.readSheet(0);
        for (int i = 1; i <= 5; i++) {
            assertEquals(String.valueOf(i), rows.get(i).get(0));
            assertFalse(rows.get(i).get(0).contains("."));
        }
    }

    @Test
    public void columnGapsArePaddedWithEmptyStrings() throws Exception {
        XlsxReader.Workbook workbook = XlsxReader.read(
                new ByteArrayInputStream(buildSampleWorkbook()));
        List<List<String>> rows = workbook.readSheet(0);
        List<String> gapRow = rows.get(6);
        assertEquals("6", gapRow.get(0));
        assertEquals("", gapRow.get(1));
        assertTrue(gapRow.size() >= 4);
        assertEquals("备注", gapRow.get(3));
    }

    @Test
    public void multipleSheetsKeepInputOrder() throws Exception {
        byte[] bytes;
        try (XSSFWorkbook workbook = new XSSFWorkbook();
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet first = workbook.createSheet("甲班");
            first.createRow(0).createCell(0).setCellValue("A");
            Sheet second = workbook.createSheet("乙班");
            second.createRow(0).createCell(0).setCellValue("B");
            workbook.write(out);
            bytes = out.toByteArray();
        }
        XlsxReader.Workbook workbook = XlsxReader.read(new ByteArrayInputStream(bytes));
        assertEquals(2, workbook.getSheetNames().size());
        assertEquals("甲班", workbook.getSheetNames().get(0));
        assertEquals("B", workbook.readSheet(1).get(0).get(0));
    }

    @Test
    public void nonZipFileIsRejected() {
        try {
            XlsxReader.read(new ByteArrayInputStream("not an xlsx".getBytes()));
            fail("非 xlsx 内容应抛 IOException");
        } catch (IOException expected) {
            assertTrue(expected.getMessage() != null);
        }
    }

    @Test
    public void sheetIndexOutOfRangeIsRejected() throws Exception {
        XlsxReader.Workbook workbook = XlsxReader.read(
                new ByteArrayInputStream(buildSampleWorkbook()));
        try {
            workbook.readSheet(9);
            fail();
        } catch (IOException expected) {
            assertTrue(expected.getMessage().contains("越界"));
        }
    }
}
