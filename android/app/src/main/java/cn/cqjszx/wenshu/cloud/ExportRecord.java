package cn.cqjszx.wenshu.cloud;

import java.util.UUID;

/**
 * 一次「导出文件 → 云端」的上传记录。
 *
 * <p>先用它把文件与业务信息打包，真实上传接口接入后直接复用，不必改页面。
 */
public final class ExportRecord {

    public final String id;
    public final String uri;
    public final String displayName;
    public final long sizeBytes;
    public final long classId;
    public final long homeworkId;
    public final String title;
    public final long createdAt;

    public ExportRecord(String id, String uri, String displayName, long sizeBytes, long classId,
                        long homeworkId, String title, long createdAt) {
        this.id = id == null ? UUID.randomUUID().toString() : id;
        this.uri = uri;
        this.displayName = displayName;
        this.sizeBytes = sizeBytes;
        this.classId = classId;
        this.homeworkId = homeworkId;
        this.title = title;
        this.createdAt = createdAt;
    }

    public static ExportRecord create(String uri, String displayName, long sizeBytes,
                                      long classId, long homeworkId, String title) {
        return new ExportRecord(UUID.randomUUID().toString(), uri, displayName, sizeBytes,
                classId, homeworkId, title, System.currentTimeMillis());
    }
}
