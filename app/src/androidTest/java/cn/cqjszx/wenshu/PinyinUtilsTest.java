package cn.cqjszx.wenshu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import cn.cqjszx.wenshu.util.PinyinUtils;

@RunWith(AndroidJUnit4.class)
public class PinyinUtilsTest {

    @Test
    public void matchesFullPinyinAndInitials() {
        assertTrue(PinyinUtils.matches("张三", "01", "zhangsan"));
        assertTrue(PinyinUtils.matches("张三", "01", "zs"));
        assertTrue(PinyinUtils.matches("张三", "01", "张"));
        assertTrue(PinyinUtils.matches("张三", "01", "01"));
        assertFalse(PinyinUtils.matches("张三", "01", "lisi"));
    }

    @Test
    public void singleHanCharacterStillFindsSubstring() {
        // 单个汉字归一化后是空串，拼音档位全都失配，只能靠原文包含兜住
        assertEquals(60, PinyinUtils.rank("张伟", "07", "伟"));
        assertEquals(96, PinyinUtils.rank("张伟", "07", "张伟"));
    }

    @Test
    public void rankOrdersExactBeforeFuzzy() {
        assertEquals(100, PinyinUtils.rank("张三", "01", "01"));
        assertEquals(96, PinyinUtils.rank("张三", "01", "张三"));
        assertEquals(78, PinyinUtils.rank("张三", "01", "zhangsan"));
        assertEquals(76, PinyinUtils.rank("张三", "01", "zs"));
        assertEquals(68, PinyinUtils.rank("张三", "01", "zhang"));
        assertEquals(48, PinyinUtils.rank("张三", "01", "san"));
        assertEquals(0, PinyinUtils.rank("张三", "01", "wang"));
    }
}
