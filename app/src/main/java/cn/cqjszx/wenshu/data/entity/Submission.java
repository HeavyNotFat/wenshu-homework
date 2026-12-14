package cn.cqjszx.wenshu.data.entity;

import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;

/**
 * 收缴记录。主键是 (homeworkId, studentId)，重复扫码走 REPLACE 语义天然幂等，
 * 去重主要发生在扫码链路的短时效缓存里。
 */
@Entity(
        tableName = "submissions",
        primaryKeys = {"homeworkId", "studentId"},
        foreignKeys = {
                @ForeignKey(
                        entity = Homework.class,
                        parentColumns = "id",
                        childColumns = "homeworkId",
                        onDelete = ForeignKey.CASCADE),
                @ForeignKey(
                        entity = Student.class,
                        parentColumns = "id",
                        childColumns = "studentId",
                        onDelete = ForeignKey.CASCADE)
        },
        indices = {@Index("homeworkId"), @Index("studentId")})
public class Submission {

    /** 当天扫码/录入，算按时交。 */
    public static final int STATUS_ON_TIME = 0;

    public static final int STATUS_LATE = 1;

    public static final int STATUS_LEAVE = 2;

    public long homeworkId;

    public long studentId;

    public long scannedAt;

    /** {@link #STATUS_ON_TIME} 或 {@link #STATUS_LATE}；只在本机使用。 */
    public int status;

    /** 原始加密载荷，便于审计与排查。 */
    public String qrPayload;

    public String scanDevice;

    public boolean synced;

    public Submission() {
    }

    public static Submission create(long homeworkId, long studentId, String payload, String device,
                                    long now) {
        return create(homeworkId, studentId, payload, device, now, STATUS_ON_TIME);
    }

    public static Submission create(long homeworkId, long studentId, String payload, String device,
                                    long now, int status) {
        Submission s = new Submission();
        s.homeworkId = homeworkId;
        s.studentId = studentId;
        s.scannedAt = now;
        s.status = status;
        s.qrPayload = payload;
        s.scanDevice = device;
        return s;
    }

    public boolean isLate() {
        return status == STATUS_LATE;
    }
}
