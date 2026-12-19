package cn.cqjszx.wenshu.data.imports;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class HomeworkMetaParserTest {

    @Test
    public void parsesPageRangeAndCleansTitle() {
        HomeworkMetaParser.Parsed parsed = HomeworkMetaParser.parse("数学练习册 P12-15");
        assertEquals(4, parsed.pages);
        assertEquals("数学练习册", parsed.title);
    }

    @Test
    public void parsesSinglePage() {
        HomeworkMetaParser.Parsed parsed = HomeworkMetaParser.parse("英语听写 第3页");
        assertEquals(1, parsed.pages);
        assertEquals("英语听写", parsed.title);
    }

    @Test
    public void keepsTitleWithoutPageInfo() {
        HomeworkMetaParser.Parsed parsed = HomeworkMetaParser.parse("周末试卷");
        assertEquals(1, parsed.pages);
        assertEquals("周末试卷", parsed.title);
    }
}
