package cn.cqjszx.wenshu.data.entity;

import androidx.annotation.NonNull;
import androidx.room.Entity;
import androidx.room.Index;
import androidx.room.PrimaryKey;

/**
 * 班级。{@code deleted}/{@code syncedAt} 采用软删除 + 同步水位，保证多设备合并时能传播删除动作。
 */
@Entity(tableName = "classes", indices = {@Index(value = "remoteId", unique = true)})
public class SchoolClass {

    @PrimaryKey(autoGenerate = true)
    public long id;

    @NonNull
    public String name = "";

    public String grade;

    public String remoteId;

    public long createdAt;

    public long updatedAt;

    public boolean deleted;

    /** 0 表示尚未同步到云端。 */
    public long syncedAt;

    public SchoolClass() {
    }

    public static SchoolClass create(String name, String grade, long now) {
        SchoolClass c = new SchoolClass();
        c.name = name;
        c.grade = grade;
        c.createdAt = now;
        c.updatedAt = now;
        return c;
    }

    @Override
    public String toString() {
        return "SchoolClass{id=" + id + ", name='" + name + "'}";
    }
}
