package cn.cqjszx.wenshu.data.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;
import androidx.room.Update;

import java.util.List;

import cn.cqjszx.wenshu.data.entity.Homework;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;

@Dao
public interface HomeworkDao {

    @Insert
    long insert(Homework homework);

    @Update
    void update(Homework homework);

    @Query("SELECT * FROM homeworks WHERE id = :id")
    Homework byId(long id);

    @Query("SELECT * FROM homeworks WHERE remoteId = :remoteId LIMIT 1")
    Homework byRemoteId(String remoteId);

    /** 拉取合并用：本机新建、同班同名的作业。 */
    @Query("SELECT * FROM homeworks WHERE classId = :classId AND title = :title "
            + "AND remoteId IS NULL AND deleted = 0 LIMIT 1")
    Homework findUnsyncedByTitle(long classId, String title);

    @Query("SELECT h.id AS id, h.classId AS classId, h.title AS title, h.subject AS subject, "
            + "h.dueAt AS dueAt, h.createdAt AS createdAt, "
            + "(SELECT COUNT(*) FROM submissions sub WHERE sub.homeworkId = h.id) AS submittedCount, "
            + "(SELECT COUNT(*) FROM students s WHERE s.classId = h.classId AND s.deleted = 0) AS totalStudents "
            + "FROM homeworks h WHERE h.classId = :classId AND h.deleted = 0 ORDER BY h.createdAt DESC")
    List<HomeworkSummary> summaries(long classId);

    @Query("SELECT h.id AS id, h.classId AS classId, h.title AS title, h.subject AS subject, "
            + "h.dueAt AS dueAt, h.createdAt AS createdAt, "
            + "(SELECT COUNT(*) FROM submissions sub WHERE sub.homeworkId = h.id) AS submittedCount, "
            + "(SELECT COUNT(*) FROM students s WHERE s.classId = h.classId AND s.deleted = 0) AS totalStudents "
            + "FROM homeworks h WHERE h.id = :id")
    HomeworkSummary summary(long id);

    @Query("SELECT * FROM homeworks WHERE classId = :classId AND deleted = 0 ORDER BY createdAt DESC")
    List<Homework> listByClass(long classId);

    @Query("SELECT * FROM homeworks WHERE updatedAt > :since ORDER BY updatedAt")
    List<Homework> changedSince(long since);

    @Query("SELECT * FROM homeworks WHERE remoteId IS NULL AND deleted = 0")
    List<Homework> missingRemoteId();

    @Query("DELETE FROM homeworks WHERE classId = :classId")
    void hardDeleteByClass(long classId);

    @Query("DELETE FROM homeworks WHERE id = :id")
    void hardDelete(long id);
}
