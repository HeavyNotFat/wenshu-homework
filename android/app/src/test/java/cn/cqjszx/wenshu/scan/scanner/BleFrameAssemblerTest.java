package cn.cqjszx.wenshu.scan.scanner;

import org.junit.Test;

import java.util.Base64;
import java.util.zip.CRC32;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

public class BleFrameAssemblerTest {

    private static long crc32(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length);
        return crc.getValue() & 0xFFFFFFFFL;
    }

    private static String base64(byte[] bytes) {
        return Base64.getEncoder().encodeToString(bytes);
    }

    @Test
    public void assemblesFrameAndChecksCrc() {
        byte[] jpeg = new byte[]{1, 2, 3, 4, 5};
        byte[] first = new byte[]{1, 2};
        byte[] second = new byte[]{3, 4, 5};
        BleFrameAssembler assembler = new BleFrameAssembler();
        assembler.onFrame(new ScannerProtocol.Frame(7L, 320, 240, 60, jpeg.length, 2, crc32(jpeg)));

        assertNull(assembler.onChunk(new ScannerProtocol.FrameChunk(7L, 0, base64(first))));
        ScannerProtocol.CompleteFrame complete = assembler.onChunk(
                new ScannerProtocol.FrameChunk(7L, 1, base64(second)));

        assertNotNull(complete);
        assertArrayEquals(jpeg, complete.jpeg);
    }

    @Test
    public void rejectsBadCrcAndRecoversOnNextHeader() {
        byte[] jpeg = new byte[]{9, 8, 7};
        BleFrameAssembler assembler = new BleFrameAssembler();
        assembler.onFrame(new ScannerProtocol.Frame(1L, 160, 120, 60, jpeg.length, 1, 0L));

        assertNull(assembler.onChunk(new ScannerProtocol.FrameChunk(1L, 0, base64(jpeg))));

        assembler.onFrame(new ScannerProtocol.Frame(2L, 160, 120, 60, jpeg.length, 1, crc32(jpeg)));
        ScannerProtocol.CompleteFrame complete = assembler.onChunk(
                new ScannerProtocol.FrameChunk(2L, 0, base64(jpeg)));
        assertNotNull(complete);
        assertArrayEquals(jpeg, complete.jpeg);
    }

    @Test
    public void rejectsOutOfOrderChunkUntilNextHeader() {
        byte[] jpeg = new byte[]{1, 2, 3, 4};
        BleFrameAssembler assembler = new BleFrameAssembler();
        assembler.onFrame(new ScannerProtocol.Frame(3L, 320, 240, 60, jpeg.length, 2, crc32(jpeg)));
        String all = base64(jpeg);

        assertNull(assembler.onChunk(new ScannerProtocol.FrameChunk(3L, 1, all)));
        assertNull(assembler.onChunk(new ScannerProtocol.FrameChunk(3L, 0, all)));

        assembler.onFrame(new ScannerProtocol.Frame(4L, 320, 240, 60, jpeg.length, 2, crc32(jpeg)));
        assertNull(assembler.onChunk(new ScannerProtocol.FrameChunk(
                4L, 0, base64(new byte[]{1, 2}))));
        assertNotNull(assembler.onChunk(new ScannerProtocol.FrameChunk(
                4L, 1, base64(new byte[]{3, 4}))));
    }
}
