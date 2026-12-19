package cn.cqjszx.wenshu.crypto;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import cn.cqjszx.wenshu.data.entity.SchoolClass;

public class ClassQrCodeTest {

    private static SchoolClass schoolClass(long id, String remoteId, long createdAt) {
        SchoolClass schoolClass = new SchoolClass();
        schoolClass.id = id;
        schoolClass.createdAt = createdAt;
        schoolClass.remoteId = remoteId;
        return schoolClass;
    }

    @Test
    public void offlineClassUsesStableLocalCode() {
        SchoolClass schoolClass = schoolClass(1, null, 1000L);
        String code = ClassQrCode.current(schoolClass);
        assertTrue(code.startsWith("l"));
        assertEquals(13, code.length());
        assertEquals(code, ClassQrCode.current(schoolClass));
        assertEquals(ClassQrCode.local(schoolClass), code);
    }

    @Test
    public void localCodeDiffersByClassAndCreationTime() {
        String first = ClassQrCode.current(schoolClass(1, null, 1000L));
        String otherId = ClassQrCode.current(schoolClass(2, null, 1000L));
        String otherTime = ClassQrCode.current(schoolClass(1, null, 2000L));
        assertNotEquals(first, otherId);
        assertNotEquals(first, otherTime);
    }

    @Test
    public void syncedClassPrefersRemoteCodeAndStillAcceptsLocalCode() {
        SchoolClass unsynced = schoolClass(1, null, 1000L);
        String local = ClassQrCode.local(unsynced);
        SchoolClass synced = schoolClass(1, "cloud-class-uuid", 1000L);
        String remote = ClassQrCode.current(synced);
        assertTrue(remote.startsWith("r"));
        assertEquals(13, remote.length());
        assertTrue(ClassQrCode.matches(remote, synced));
        assertTrue("同步前打印的本机码在同步后不能失效", ClassQrCode.matches(local, synced));
        assertEquals(remote, ClassQrCode.current(schoolClass(1, "cloud-class-uuid", 9999L)));
    }

    @Test
    public void otherClassCodeDoesNotMatch() {
        SchoolClass first = schoolClass(1, "remote-a", 1000L);
        SchoolClass second = schoolClass(2, "remote-b", 1000L);
        assertFalse(ClassQrCode.matches(ClassQrCode.current(second), first));
    }

    @Test
    public void nullAndEmptyInputsAreSafe() {
        assertEquals("", ClassQrCode.current(null));
        assertEquals("", ClassQrCode.local(null));
        assertFalse(ClassQrCode.matches(null, schoolClass(1, null, 1L)));
        assertFalse(ClassQrCode.matches("", schoolClass(1, null, 1L)));
        assertFalse(ClassQrCode.matches("l000000000000", null));
    }
}
