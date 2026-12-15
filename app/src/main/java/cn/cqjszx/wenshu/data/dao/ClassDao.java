package cn.cqjszx.wenshu.data.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;
import androidx.room.Update;

import java.util.List;

import cn.cqjszx.wenshu.data.entity.ClassSummary;
import cn.cqjszx.wenshu.data.entity.SchoolClass;

@Dao
public interface ClassDao {

    @Insert
    long insert(SchoolClass schoolClass);

    @Update
    void update(SchoolClass schoolClass);

    @Query("SELECT * FROM classes WHERE id = :id")
    SchoolClass byId(long id);

    @Query("SELECT * FROM classes WHERE remoteId = :remoteId LIMIT 1")
    SchoolClass byRemoteId(String remoteId);

    /** 拉取合并用：本机新建但尚未推送的同名班级，避免首次同步产生重复。 */
    @Query("SELECT * FROM classes WHERE name = :name AND remoteId IS NULL AND deleted = 0 "
            + "LIMIT 1")
    SchoolClass findUnsyncedByName(String name);

    @Query("SELECT * FROM classes WHERE deleted = 0 ORDER BY createdAt DESC")
    List<SchoolClass> list();

    @Query("SELECT * FROM classes ORDER BY createdAt DESC")
    List<SchoolClass> listAll();

    @Query("SELECT c.id AS id, c.name AS name, c.grade AS grade, c.updatedAt AS updatedAt, "
            + "(SELECT COUNT(*) FROM students s WHERE s.classId = c.id AND s.deleted = 0) AS studentCount, "
            + "(SELECT COUNT(*) FROM homeworks h WHERE h.classId = c.id AND h.deleted = 0) AS homeworkCount "
            + "FROM classes c WHERE c.deleted = 0 ORDER BY c.createdAt DESC")
    List<ClassSummary> summaries();

    @Query("SELECT * FROM classes WHERE updatedAt > :since ORDER BY updatedAt")
    List<SchoolClass> changedSince(long since);

    /** 尚未分配远程 ID 的记录，同步前补发件箱用。 */
    @Query("SELECT * FROM classes WHERE remoteId IS NULL AND deleted = 0")
    List<SchoolClass> missingRemoteId();

    @Query("DELETE FROM classes WHERE id = :id")
    void hardDelete(long id);
}
