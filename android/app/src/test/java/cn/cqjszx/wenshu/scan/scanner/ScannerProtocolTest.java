package cn.cqjszx.wenshu.scan.scanner;

import org.json.JSONException;
import org.json.JSONObject;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

public class ScannerProtocolTest {

    @Test
    public void parsesFirmwareStatus() throws JSONException {
        JSONObject object = ScannerProtocol.parseObject(
                "{\"type\":\"status\",\"protocol\":\"wenshu-scanner/1\","
                        + "\"deviceId\":\"AA:BB:CC:DD:EE:FF\",\"boot\":\"A1B2C3D4\","
                        + "\"ready\":true,\"latestSeq\":12,\"oldestSeq\":1,"
                        + "\"cached\":12,\"capacity\":512,\"scanMode\":\"fast\","
                        + "\"viewMode\":\"max\",\"scanRes\":\"VGA\",\"viewRes\":\"QQVGA\","
                        + "\"width\":640,\"height\":480}");

        ScannerProtocol.Status status = ScannerProtocol.parseStatus(object);

        assertEquals("AA:BB:CC:DD:EE:FF", status.deviceId);
        assertEquals("A1B2C3D4", status.boot);
        assertTrue(status.ready);
        assertEquals(12L, status.latestSeq);
        assertEquals(1L, status.oldestSeq);
        assertEquals(12, status.cached);
        assertEquals(512, status.capacity);
        assertEquals("fast", status.scanMode);
        assertEquals("max", status.viewMode);
        assertEquals("VGA", status.scanResolution);
        assertEquals("QQVGA", status.viewResolution);
    }

    @Test
    public void parsesSingleEventAndBatch() throws JSONException {
        ScannerProtocol.Event single = ScannerProtocol.parseEvent(ScannerProtocol.parseObject(
                "{\"type\":\"event\",\"deviceId\":\"AA:BB\",\"boot\":\"B1\","
                        + "\"seq\":7,\"ms\":1234,\"payload\":\"a\\\"b\"}"));

        assertEquals(7L, single.seq);
        assertEquals("a\"b", single.payload);

        ScannerProtocol.Events batch = ScannerProtocol.parseEvents(ScannerProtocol.parseObject(
                "{\"type\":\"events\",\"deviceId\":\"AA:BB\",\"boot\":\"B1\","
                        + "\"latestSeq\":9,\"oldestSeq\":1,\"cached\":9,\"more\":true,"
                        + "\"events\":[{\"seq\":8,\"ms\":10,\"payload\":\"p8\"},"
                        + "{\"seq\":9,\"ms\":11,\"payload\":\"p9\"}]}"));

        assertEquals("AA:BB", batch.deviceId);
        assertEquals(9L, batch.latestSeq);
        assertTrue(batch.more);
        assertEquals(2, batch.events.size());
        assertEquals(8L, batch.events.get(0).seq);
        assertEquals("p9", batch.events.get(1).payload);
        assertEquals("B1", batch.events.get(1).boot);
    }

    @Test
    public void buildsCommands() {
        assertEquals("STATUS\n", ScannerProtocol.statusCommand());
        assertEquals("EVENTS B1 12 8\n", ScannerProtocol.eventsCommand("B1", 12, 8));
        assertEquals("EVENTS - 0 8\n", ScannerProtocol.eventsCommand("", 0, 8));
        assertEquals("MODE SCAN max\n", ScannerProtocol.modeCommand("scan", "MAX"));
        assertEquals("MODE VIEW fast\n", ScannerProtocol.modeCommand("view", "fast"));
        assertEquals("RES SCAN VGA\n", ScannerProtocol.resolutionCommand("scan", "vga"));
        assertEquals("RES VIEW UXGA\n", ScannerProtocol.resolutionCommand("view", "UXGA"));
        assertEquals("BLEVIEW START\n", ScannerProtocol.bleViewCommand(true));
        assertEquals("BLEVIEW STOP\n", ScannerProtocol.bleViewCommand(false));
        assertEquals("BLEVIEW NEXT\n", ScannerProtocol.bleViewNextCommand());
    }

    @Test
    public void parsesQualityModeReply() throws JSONException {
        ScannerProtocol.Mode mode = ScannerProtocol.parseMode(ScannerProtocol.parseObject(
                "{\"type\":\"mode\",\"scan\":\"max\",\"view\":\"fast\"}"));

        assertEquals("max", mode.scanMode);
        assertEquals("fast", mode.viewMode);

        ScannerProtocol.ResolutionState resolution = ScannerProtocol.parseResolution(
                ScannerProtocol.parseObject(
                        "{\"type\":\"res\",\"scan\":\"SVGA\",\"view\":\"QQVGA\"}"));
        assertEquals("SVGA", resolution.scanResolution);
        assertEquals("QQVGA", resolution.viewResolution);
    }

    @Test
    public void parsesBleViewStateAndFrame() throws JSONException {
        ScannerProtocol.BleView state = ScannerProtocol.parseBleView(
                ScannerProtocol.parseObject("{\"type\":\"bleview\",\"active\":true,"
                        + "\"w\":320,\"h\":240,\"q\":60,\"intervalMs\":400}"));
        assertTrue(state.active);
        assertEquals(320, state.width);
        assertEquals(240, state.height);
        assertEquals(60, state.quality);
        assertEquals(400L, state.intervalMs);

        ScannerProtocol.Frame frame = ScannerProtocol.parseFrame(
                ScannerProtocol.parseObject("{\"type\":\"frame\",\"seq\":7,\"w\":320,"
                        + "\"h\":240,\"q\":60,\"bytes\":5,\"chunks\":2,\"crc\":123}"));
        assertEquals(7L, frame.seq);
        assertEquals(320, frame.width);
        assertEquals(5, frame.byteLength);
        assertEquals(2, frame.chunkCount);
        assertEquals(123L, frame.crc32);

        ScannerProtocol.FrameChunk chunk = ScannerProtocol.parseFrameChunk(
                ScannerProtocol.parseObject(
                        "{\"type\":\"chunk\",\"seq\":7,\"i\":1,\"data\":\"AAEC\"}"));
        assertEquals(7L, chunk.seq);
        assertEquals(1, chunk.index);
        assertEquals("AAEC", chunk.dataBase64);
    }

    @Test
    public void listsAllSupportedResolutions() {
        assertEquals(16, ScannerProtocol.resolutions().size());
        ScannerProtocol.Resolution vga = ScannerProtocol.findResolution("vga");
        assertTrue(vga != null);
        assertEquals("640×480", vga.label);
        assertTrue(ScannerProtocol.findResolution("NOPE") == null);
    }

    @Test
    public void parsesPreviewHotspot() throws JSONException {
        ScannerProtocol.Preview preview = ScannerProtocol.parsePreview(
                ScannerProtocol.parseObject("{\"type\":\"preview\","
                        + "\"ssid\":\"WenShu-CAM-TEST\",\"password\":\"unit-test-password\","
                        + "\"url\":\"http://192.168.4.1/\"}"));

        assertEquals("WenShu-CAM-TEST", preview.ssid);
        assertEquals("unit-test-password", preview.password);
        assertEquals("http://192.168.4.1/", preview.url);
        assertEquals("PREVIEW\n", ScannerProtocol.previewCommand());
    }

    @Test
    public void rejectsWrongMessageType() {
        JSONObject object = new JSONObject();
        assertThrows(JSONException.class, () -> ScannerProtocol.parseEvents(object));
    }

    @Test
    public void statusWithoutReadyInsideIsFalse() throws JSONException {
        ScannerProtocol.Status status = ScannerProtocol.parseStatus(ScannerProtocol.parseObject(
                "{\"type\":\"status\",\"deviceId\":\"d\",\"boot\":\"b\","
                        + "\"latestSeq\":0,\"oldestSeq\":0}"));
        assertFalse(status.ready);
        assertTrue(status.scanMode.isEmpty());
        assertTrue(status.viewMode.isEmpty());
        assertTrue(status.scanResolution.isEmpty());
        assertTrue(status.viewResolution.isEmpty());
    }
}
