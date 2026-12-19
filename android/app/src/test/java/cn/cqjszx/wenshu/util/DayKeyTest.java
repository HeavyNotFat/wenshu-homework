package cn.cqjszx.wenshu.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Calendar;

public class DayKeyTest {

    private static long at(int year, int month, int date, int hour) {
        Calendar calendar = Calendar.getInstance();
        calendar.set(year, month - 1, date, hour, 0, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        return calendar.getTimeInMillis();
    }

    @Test
    public void labelUsesTwoDigitYear() {
        assertEquals("26-12-13", DayKey.label(at(2026, 12, 13, 10)));
    }

    @Test
    public void sameDayIsNotLate() {
        assertFalse(DayKey.isLate(at(2026, 12, 13, 8), at(2026, 12, 13, 23)));
    }

    @Test
    public void nextDayIsLate() {
        assertTrue(DayKey.isLate(at(2026, 12, 13, 23), at(2026, 12, 14, 0)));
    }

    @Test
    public void dayKeyComparesAcrossMonths() {
        assertTrue(DayKey.of(at(2026, 12, 31, 12)) < DayKey.of(at(2027, 1, 1, 1)));
    }

    @Test
    public void zeroMeansUnset() {
        assertEquals(0, DayKey.of(0));
        assertEquals("", DayKey.label(0));
        assertFalse(DayKey.isLate(0, System.currentTimeMillis()));
    }
}
