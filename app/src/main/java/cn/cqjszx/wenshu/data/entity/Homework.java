package cn.cqjszx.wenshu.data.entity;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/** 一次作业（收缴任务）。 */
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
        Homework h = new Homework();
        h.classId = classId;
        h.title = title;
        h.subject = subject;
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
