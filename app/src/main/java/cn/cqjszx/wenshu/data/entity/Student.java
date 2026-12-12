package cn.cqjszx.wenshu.data.entity;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.ForeignKey;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/** 学生。学号在同一班级内唯一，是二维码载荷里承载的唯一标识。 */
@Entity(
        tableName = "students",
        foreignKeys = @ForeignKey(
                entity = SchoolClass.class,
                parentColumns = "id",
                childColumns = "classId",
                onDelete = ForeignKey.CASCADE),
        indices = {
                @Index("classId"),
                @Index(value = {"classId", "studentNo"}, unique = true),
                @Index(value = "remoteId", unique = true)
        })
public class Student {

    @PrimaryKey(autoGenerate = true)
    public long id;

    public long classId;

    @NonNull
    public String studentNo = "";

    @NonNull
    public String name = "";

    public int seatNo;

    public String remoteId;

    public long createdAt;

    public long updatedAt;

    public boolean deleted;

    public long syncedAt;

    public Student() {
    }

    public static Student create(long classId, String studentNo, String name, int seatNo, long now) {
        Student s = new Student();
        s.classId = classId;
        s.studentNo = studentNo;
        s.name = name;
        s.seatNo = seatNo;
        s.createdAt = now;
        s.updatedAt = now;
        return s;
    }

    public String displayName() {
        return name;
    }

    @Override
    public String toString() {
        return "Student{" + studentNo + ", " + name + '}';
    }
}
