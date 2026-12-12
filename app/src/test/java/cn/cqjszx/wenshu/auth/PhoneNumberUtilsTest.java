package cn.cqjszx.wenshu.auth;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 手机号校验与脱敏。 */
public class PhoneNumberUtilsTest {

    @Test
    public void acceptsMainlandMobileNumbers() {
        assertTrue(PhoneNumberUtils.isValid("13800138000"));
        assertTrue(PhoneNumberUtils.isValid("19912345678"));
        assertTrue(PhoneNumberUtils.isValid(" 150 1234 5678 "));
    }

    @Test
    public void rejectsInvalidNumbers() {
        assertFalse(PhoneNumberUtils.isValid(null));
        assertFalse(PhoneNumberUtils.isValid(""));
        assertFalse(PhoneNumberUtils.isValid("12800138000"));
        assertFalse(PhoneNumberUtils.isValid("1380013800"));
        assertFalse(PhoneNumberUtils.isValid("138001380001"));
        assertFalse(PhoneNumberUtils.isValid("abcdefghijk"));
    }

    @Test
    public void normalizesSeparators() {
        assertEquals("13800138000", PhoneNumberUtils.normalize(" 138-0013-8000 "));
    }

    @Test
    public void masksMiddleDigits() {
        assertEquals("138****8000", PhoneNumberUtils.mask("13800138000"));
        assertEquals("", PhoneNumberUtils.mask(""));
        assertEquals("123", PhoneNumberUtils.mask("123"));
    }
}
