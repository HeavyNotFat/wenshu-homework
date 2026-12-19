package cn.cqjszx.wenshu.scan.scanner;

import java.io.ByteArrayOutputStream;
import java.util.Base64;
import java.util.zip.CRC32;

/**
 * 把 BLE 分块画面上传的帧头和分块重新组装为完整 JPEG。
 */
public final class BleFrameAssembler {

    private ScannerProtocol.Frame header;
    private ByteArrayOutputStream data;
    private int nextIndex;

    /** 清除当前未完成的帧。 */
    public void reset() {
        header = null;
        data = null;
        nextIndex = 0;
    }

    /** 收到帧头，开始等待分块。 */
    public void onFrame(ScannerProtocol.Frame frame) {
        reset();
        if (frame == null || frame.width <= 0 || frame.height <= 0 || frame.byteLength <= 0
                || frame.chunkCount <= 0 || frame.chunkCount > frame.byteLength
                || frame.seq < 0) {
            return;
        }
        header = frame;
        data = new ByteArrayOutputStream(frame.byteLength);
        nextIndex = 0;
    }

    /** 收到分块；完整且校验通过时返回新帧，否则返回 null。 */
    public ScannerProtocol.CompleteFrame onChunk(ScannerProtocol.FrameChunk chunk) {
        if (header == null || data == null || chunk == null || chunk.seq != header.seq
                || chunk.index != nextIndex || chunk.dataBase64.isEmpty()) {
            reset();
            return null;
        }
        final byte[] part;
        try {
            part = Base64.getDecoder().decode(chunk.dataBase64);
        } catch (IllegalArgumentException error) {
            reset();
            return null;
        }
        if (part.length == 0 || data.size() + part.length > header.byteLength) {
            reset();
            return null;
        }
        data.write(part, 0, part.length);
        nextIndex++;
        if (nextIndex < header.chunkCount) {
            return null;
        }
        final byte[] jpeg = data.toByteArray();
        final long expected = header.crc32;
        final long actual = crc32(jpeg);
        if (jpeg.length != header.byteLength || actual != expected) {
            reset();
            return null;
        }
        ScannerProtocol.CompleteFrame frame = new ScannerProtocol.CompleteFrame(
                header.seq, header.width, header.height, header.quality, jpeg);
        reset();
        return frame;
    }

    private static long crc32(byte[] bytes) {
        CRC32 crc = new CRC32();
        crc.update(bytes, 0, bytes.length);
        return crc.getValue() & 0xFFFFFFFFL;
    }
}
