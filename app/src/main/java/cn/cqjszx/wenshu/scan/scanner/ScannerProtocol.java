package cn.cqjszx.wenshu.scan.scanner;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * 扫码机 BLE NUS 的命令和 JSON 报文格式。
 *
 * <p>设备端每行输出一个 JSON，手机端不能依赖单次 BLE 通知的边界来拆包。
 */
public final class ScannerProtocol {

    public static final String DEVICE_NAME_PREFIX = "WenShu-Scanner";
    public static final UUID NUS_SERVICE_UUID =
            UUID.fromString("6e400001-b5a3-f393-e0a9-e50e24dcca9e");
    public static final UUID NUS_RX_UUID =
            UUID.fromString("6e400002-b5a3-f393-e0a9-e50e24dcca9e");
    public static final UUID NUS_TX_UUID =
            UUID.fromString("6e400003-b5a3-f393-e0a9-e50e24dcca9e");
    public static final int DEFAULT_BATCH_LIMIT = 8;
    public static final String MODE_FAST = "fast";
    public static final String MODE_MAX = "max";

    private static final String TYPE_STATUS = "status";
    private static final String TYPE_EVENT = "event";
    private static final String TYPE_EVENTS = "events";
    private static final String TYPE_PREVIEW = "preview";
    private static final String TYPE_MODE = "mode";
    private static final String TYPE_RES = "res";
    private static final String TYPE_BLEVIEW = "bleview";
    private static final String TYPE_FRAME = "frame";
    private static final String TYPE_CHUNK = "chunk";
    private static final List<Resolution> RESOLUTIONS = Collections.unmodifiableList(Arrays.asList(
            new Resolution("96X96", 96, 96),
            new Resolution("128X128", 128, 128),
            new Resolution("QQVGA", 160, 120),
            new Resolution("QCIF", 176, 144),
            new Resolution("HQVGA", 240, 176),
            new Resolution("240X240", 240, 240),
            new Resolution("QVGA", 320, 240),
            new Resolution("320X320", 320, 320),
            new Resolution("CIF", 400, 296),
            new Resolution("HVGA", 480, 320),
            new Resolution("VGA", 640, 480),
            new Resolution("SVGA", 800, 600),
            new Resolution("XGA", 1024, 768),
            new Resolution("HD", 1280, 720),
            new Resolution("SXGA", 1280, 1024),
            new Resolution("UXGA", 1600, 1200)));

    private ScannerProtocol() {
    }

    public static List<Resolution> resolutions() {
        return RESOLUTIONS;
    }

    public static Resolution findResolution(String id) {
        if (id == null) {
            return null;
        }
        for (Resolution resolution : RESOLUTIONS) {
            if (resolution.id.equalsIgnoreCase(id)) {
                return resolution;
            }
        }
        return null;
    }

    public static String statusCommand() {
        return "STATUS\n";
    }

    public static String eventsCommand(String boot, long since, int limit) {
        String bootValue = boot == null || boot.isEmpty() ? "-" : boot;
        return String.format(Locale.US, "EVENTS %s %d %d\n", bootValue, since, limit);
    }

    /** 请求扫码机暂停扫码并切换到 WiFi 取景热点。 */
    public static String previewCommand() {
        return "PREVIEW\n";
    }

    /** 设置扫码或取景画质；target 为 SCAN 或 VIEW，mode 为 fast 或 max。 */
    public static String modeCommand(String target, String mode) {
        String cleanTarget = target == null ? "" : target.trim().toUpperCase(Locale.US);
        String cleanMode = mode == null ? "" : mode.trim().toLowerCase(Locale.US);
        return "MODE " + cleanTarget + " " + cleanMode + "\n";
    }

    /** 设置扫码或取景分辨率；target 为 SCAN 或 VIEW，id 为固件分辨率 ID。 */
    public static String resolutionCommand(String target, String id) {
        String cleanTarget = target == null ? "" : target.trim().toUpperCase(Locale.US);
        String cleanId = id == null ? "" : id.trim().toUpperCase(Locale.US);
        return "RES " + cleanTarget + " " + cleanId + "\n";
    }

    /** 开启或关闭低帧率蓝牙实时画面。 */
    public static String bleViewCommand(boolean start) {
        return start ? "BLEVIEW START\n" : "BLEVIEW STOP\n";
    }

    /** 通知扫码机当前帧已收齐，可以发送下一帧。 */
    public static String bleViewNextCommand() {
        return "BLEVIEW NEXT\n";
    }

    public static JSONObject parseObject(String line) throws JSONException {
        return new JSONObject(line);
    }

    public static Status parseStatus(JSONObject object) throws JSONException {
        requireType(object, TYPE_STATUS);
        return new Status(
                object.getString("deviceId"),
                object.getString("boot"),
                object.optBoolean("ready", false),
                object.getLong("latestSeq"),
                object.getLong("oldestSeq"),
                object.optInt("cached", 0),
                object.optInt("capacity", 0),
                object.optString("scanMode", ""),
                object.optString("viewMode", ""),
                object.optString("scanRes", ""),
                object.optString("viewRes", ""));
    }

    public static Event parseEvent(JSONObject object) throws JSONException {
        requireType(object, TYPE_EVENT);
        return parseEventFields(object, object.getString("deviceId"), object.getString("boot"));
    }

    public static Events parseEvents(JSONObject object) throws JSONException {
        requireType(object, TYPE_EVENTS);
        String deviceId = object.getString("deviceId");
        String boot = object.getString("boot");
        JSONArray items = object.optJSONArray("events");
        List<Event> events = new ArrayList<>();
        if (items != null) {
            for (int i = 0; i < items.length(); i++) {
                events.add(parseEventFields(items.getJSONObject(i), deviceId, boot));
            }
        }
        return new Events(
                deviceId,
                boot,
                Collections.unmodifiableList(events),
                object.optBoolean("more", false),
                object.optLong("latestSeq", 0L),
                object.optLong("oldestSeq", 0L),
                object.optInt("cached", 0));
    }

    public static Preview parsePreview(JSONObject object) throws JSONException {
        requireType(object, TYPE_PREVIEW);
        return new Preview(
                object.optString("ssid", ""),
                object.optString("password", ""),
                object.optString("url", "http://192.168.4.1/"));
    }

    public static Mode parseMode(JSONObject object) throws JSONException {
        requireType(object, TYPE_MODE);
        return new Mode(
                object.optString("scan", MODE_FAST),
                object.optString("view", MODE_FAST));
    }

    public static ResolutionState parseResolution(JSONObject object) throws JSONException {
        requireType(object, TYPE_RES);
        return new ResolutionState(
                object.optString("scan", ""),
                object.optString("view", ""));
    }

    public static BleView parseBleView(JSONObject object) throws JSONException {
        requireType(object, TYPE_BLEVIEW);
        return new BleView(
                object.optBoolean("active", false),
                object.optInt("w", 0),
                object.optInt("h", 0),
                object.optInt("q", 0),
                object.optLong("intervalMs", 0L));
    }

    public static Frame parseFrame(JSONObject object) throws JSONException {
        requireType(object, TYPE_FRAME);
        return new Frame(
                object.optLong("seq", 0L),
                object.optInt("w", 0),
                object.optInt("h", 0),
                object.optInt("q", 0),
                object.optInt("bytes", 0),
                object.optInt("chunks", 0),
                object.optLong("crc", 0L));
    }

    public static FrameChunk parseFrameChunk(JSONObject object) throws JSONException {
        requireType(object, TYPE_CHUNK);
        return new FrameChunk(
                object.optLong("seq", 0L),
                object.optInt("i", 0),
                object.optString("data", ""));
    }

    private static Event parseEventFields(JSONObject object, String deviceId, String boot)
            throws JSONException {
        return new Event(
                object.optString("deviceId", deviceId),
                object.optString("boot", boot),
                object.getLong("seq"),
                object.optLong("ms", 0L),
                object.getString("payload"));
    }

    private static void requireType(JSONObject object, String type) throws JSONException {
        if (!type.equals(object.optString("type"))) {
            throw new JSONException("unexpected message type");
        }
    }

    public static final class Status {
        public final String deviceId;
        public final String boot;
        public final boolean ready;
        public final long latestSeq;
        public final long oldestSeq;
        public final int cached;
        public final int capacity;
        public final String scanMode;
        public final String viewMode;
        public final String scanResolution;
        public final String viewResolution;

        public Status(String deviceId, String boot, boolean ready, long latestSeq,
                      long oldestSeq, int cached, int capacity, String scanMode,
                      String viewMode, String scanResolution, String viewResolution) {
            this.deviceId = deviceId;
            this.boot = boot;
            this.ready = ready;
            this.latestSeq = latestSeq;
            this.oldestSeq = oldestSeq;
            this.cached = cached;
            this.capacity = capacity;
            this.scanMode = scanMode == null ? "" : scanMode;
            this.viewMode = viewMode == null ? "" : viewMode;
            this.scanResolution = scanResolution == null ? "" : scanResolution;
            this.viewResolution = viewResolution == null ? "" : viewResolution;
        }
    }

    public static final class Preview {
        public final String ssid;
        public final String password;
        public final String url;

        public Preview(String ssid, String password, String url) {
            this.ssid = ssid;
            this.password = password;
            this.url = url;
        }
    }

    public static final class Mode {
        public final String scanMode;
        public final String viewMode;

        public Mode(String scanMode, String viewMode) {
            this.scanMode = scanMode == null ? MODE_FAST : scanMode;
            this.viewMode = viewMode == null ? MODE_FAST : viewMode;
        }
    }

    public static final class Resolution {
        public final String id;
        public final int width;
        public final int height;
        public final String label;

        public Resolution(String id, int width, int height) {
            this.id = id;
            this.width = width;
            this.height = height;
            this.label = width + "×" + height;
        }
    }

    public static final class ResolutionState {
        public final String scanResolution;
        public final String viewResolution;

        public ResolutionState(String scanResolution, String viewResolution) {
            this.scanResolution = scanResolution == null ? "" : scanResolution;
            this.viewResolution = viewResolution == null ? "" : viewResolution;
        }
    }

    public static final class BleView {
        public final boolean active;
        public final int width;
        public final int height;
        public final int quality;
        public final long intervalMs;

        public BleView(boolean active, int width, int height, int quality, long intervalMs) {
            this.active = active;
            this.width = width;
            this.height = height;
            this.quality = quality;
            this.intervalMs = intervalMs;
        }
    }

    public static final class Frame {
        public final long seq;
        public final int width;
        public final int height;
        public final int quality;
        public final int byteLength;
        public final int chunkCount;
        public final long crc32;

        public Frame(long seq, int width, int height, int quality, int byteLength,
                     int chunkCount, long crc32) {
            this.seq = seq;
            this.width = width;
            this.height = height;
            this.quality = quality;
            this.byteLength = byteLength;
            this.chunkCount = chunkCount;
            this.crc32 = crc32 & 0xFFFFFFFFL;
        }
    }

    public static final class FrameChunk {
        public final long seq;
        public final int index;
        public final String dataBase64;

        public FrameChunk(long seq, int index, String dataBase64) {
            this.seq = seq;
            this.index = index;
            this.dataBase64 = dataBase64 == null ? "" : dataBase64;
        }
    }

    public static final class CompleteFrame {
        public final long seq;
        public final int width;
        public final int height;
        public final int quality;
        public final byte[] jpeg;

        public CompleteFrame(long seq, int width, int height, int quality, byte[] jpeg) {
            this.seq = seq;
            this.width = width;
            this.height = height;
            this.quality = quality;
            this.jpeg = jpeg;
        }
    }

    public static final class Event {
        public final String deviceId;
        public final String boot;
        public final long seq;
        public final long ms;
        public final String payload;

        public Event(String deviceId, String boot, long seq, long ms, String payload) {
            this.deviceId = deviceId;
            this.boot = boot;
            this.seq = seq;
            this.ms = ms;
            this.payload = payload;
        }
    }

    public static final class Events {
        public final String deviceId;
        public final String boot;
        public final List<Event> events;
        public final boolean more;
        public final long latestSeq;
        public final long oldestSeq;
        public final int cached;

        public Events(String deviceId, String boot, List<Event> events, boolean more,
                      long latestSeq, long oldestSeq, int cached) {
            this.deviceId = deviceId;
            this.boot = boot;
            this.events = events;
            this.more = more;
            this.latestSeq = latestSeq;
            this.oldestSeq = oldestSeq;
            this.cached = cached;
        }
    }
}
