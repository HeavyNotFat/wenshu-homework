package cn.cqjszx.wenshu.data.imports;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

public class OcrStudentParserTest {

    @Test
    public void parsesCommonLineFormats() {
        List<ImportRow> rows = OcrStudentParser.parse(
                "学号 姓名\n"
                        + "01 张三\n"
                        + "2、李四\n"
                        + "王五 03\n"
                        + "04赵六\n"
                        + "05 欧阳·娜娜\n");
        assertEquals(5, rows.size());
        assertEquals("01", rows.get(0).studentNo);
        assertEquals("张三", rows.get(0).name);
        assertEquals("李四", rows.get(1).name);
        assertEquals("王五", rows.get(2).name);
        assertEquals("赵六", rows.get(3).name);
        assertEquals("欧阳·娜娜", rows.get(4).name);
    }

    @Test
    public void ignoresHeadersNoiseAndDuplicates() {
        List<ImportRow> rows = OcrStudentParser.parse(
                "高二12班名单\n序号 学号 姓名\n01 张三\n01 张三\n没有学号\n");
        assertEquals(1, rows.size());
    }
}
