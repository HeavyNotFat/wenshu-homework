package cn.cqjszx.wenshu.data.entity;

import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * 同步发件箱。实体先落库、再入队上传，避免网络失败时丢数据；
 * {@code payload} 保存上传时刻的 JSON 快照，重放时保持一致。
 */
@Entity(tableName = "sync_outbox", indices = {@Index(value = {"entityType", "localId"}, unique = true)})
public class OutboxEntry {

    public static final String TYPE_CLASS = "class";
    public static final String TYPE_STUDENT = "student";
    public static final String TYPE_HOMEWORK = "homework";
    public static final String TYPE_SUBMISSION = "submission";

    @PrimaryKey(autoGenerate = true)
    public long id;

    public String entityType;

    public long localId;

    public String op;

    public String payload;

    public long createdAt;

    public int retryCount;

    public String lastError;

    public OutboxEntry() {
    }

    public static OutboxEntry create(String type, long localId, String op, String payload,
                                     long now) {
        OutboxEntry e = new OutboxEntry();
        e.entityType = type;
        e.localId = localId;
        e.op = op;
        e.payload = payload;
        e.createdAt = now;
        return e;
    }
}
