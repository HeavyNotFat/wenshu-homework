package cn.cqjszx.wenshu.cloud;

import org.json.JSONObject;

import java.util.Locale;

/** 云存储里的一条文件记录。 */
public final class CloudFile {

    public final String remoteId;
    public final String displayName;
    public final String mime;
    public final String category;
    public final String deviceName;
    public final String source;
    public final String className;
    public final String title;
    public final long sizeBytes;
    public final long createdAt;
    public final int downloadCount;

    public CloudFile(String remoteId, String displayName, String mime, String category,
                     String deviceName, String source, String className, String title,
                     long sizeBytes, long createdAt, int downloadCount) {
        this.remoteId = remoteId == null ? "" : remoteId;
        this.displayName = displayName == null ? "" : displayName;
        this.mime = mime == null ? "" : mime;
        this.category = category == null ? "other" : category;
        this.deviceName = deviceName == null ? "" : deviceName;
        this.source = source == null ? "" : source;
        this.className = className == null ? "" : className;
        this.title = title == null ? "" : title;
        this.sizeBytes = sizeBytes;
        this.createdAt = createdAt;
        this.downloadCount = downloadCount;
    }

    public static CloudFile fromJson(JSONObject json) {
        if (json == null) {
            return null;
        }
        String remoteId = json.optString("remoteId", json.optString("id", ""));
        if (remoteId.isEmpty()) {
            return null;
        }
        return new CloudFile(remoteId, json.optString("displayName"), json.optString("mime"),
                json.optString("category"), json.optString("deviceName"),
                json.optString("source"), json.optString("className"),
                json.optString("title"), json.optLong("sizeBytes", 0L),
                json.optLong("createdAt", 0L), json.optInt("downloadCount", 0));
    }

    public String sizeText() {
        if (sizeBytes >= 1024L * 1024L * 1024L) {
            return String.format(Locale.CHINA, "%.2f GB", sizeBytes / 1024f / 1024f / 1024f);
        }
        if (sizeBytes >= 1024L * 1024L) {
            return String.format(Locale.CHINA, "%.1f MB", sizeBytes / 1024f / 1024f);
        }
        if (sizeBytes >= 1024L) {
            return String.format(Locale.CHINA, "%.0f KB", sizeBytes / 1024f);
        }
        return sizeBytes + " B";
    }

    public String categoryLabel() {
        switch (category) {
            case "excel":
                return "表格";
            case "pdf":
                return "PDF";
            case "image":
                return "图片";
            case "text":
                return "文本";
            default:
                return "其他";
        }
    }

    public String sourceLabel() {
        if ("android".equals(source)) {
            return "手机";
        }
        if ("windows".equals(source)) {
            return "电脑";
        }
        return deviceName.isEmpty() ? "未知设备" : deviceName;
    }
}
