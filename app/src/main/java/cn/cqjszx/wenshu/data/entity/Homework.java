package cn.cqjszx.wenshu.data.entity;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * 一次布置（一列）。同名的一批行归为同一个「作业项」，见 {@link HomeworkItem}。
 *
 * <p>title 保存作业项名称（如「数学大本」），因此同项多行 title 相同；
 * 云端按 remoteId 区分，不依赖 title 唯一。
 */
@Entity(
        tableName = "homeworks",
        foreignKeys = @ForeignKey(
                entity = SchoolClass.class,
                parentColumns = "id",
                childColumns = "classId",
                onDelete = ForeignKey.CASCADE),
        indices = {@Index("classId"), @Index(value = "remoteId", unique = true)})
public class Homework {

    @PrimaryKey(autoGenerate = true)
    public long id;

    public long classId;

    @NonNull
    public String title = "";

    /** 当次布置的内容备注，如「P110」；只在本机使用，不参与云端同步。 */
    public String note;

    public String subject;

    /** 作业页数，默认 1；只在本机使用，不参与云端同步。 */
    public int pages = 1;

    /** 截止时间（毫秒），0 表示未设置。 */
    public long dueAt;

    public String remoteId;

    public long createdAt;

    public long updatedAt;

    public boolean deleted;

    public long syncedAt;

    public Homework() {
    }

    public static Homework create(long classId, String title, String subject, long dueAt, long now) {
        return create(classId, title, subject, 1, dueAt, now);
    }

    public static Homework create(long classId, String title, String subject, int pages,
                                  long dueAt, long now) {
        return create(classId, title, subject, null, pages, dueAt, now);
    }

    public static Homework create(long classId, String title, String subject, String note,
                                  int pages, long dueAt, long now) {
        Homework h = new Homework();
        h.classId = classId;
        h.title = title;
        h.subject = subject;
        h.note = note;
        h.pages = Math.max(1, pages);
        h.dueAt = dueAt;
        h.createdAt = now;
        h.updatedAt = now;
        return h;
    }

    @Override
    public String toString() {
        return "Homework{id=" + id + ", title='" + title + "'}";
    }
}
