package cn.cqjszx.wenshu;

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
}
