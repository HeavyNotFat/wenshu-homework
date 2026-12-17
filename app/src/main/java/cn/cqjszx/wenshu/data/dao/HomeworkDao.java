package cn.cqjszx.wenshu.data.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;
import androidx.room.Update;

import java.util.List;

import cn.cqjszx.wenshu.data.entity.Homework;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.StatsCell;

@Dao
public interface HomeworkDao {

    String SUMMARY_COLUMNS = "h.id AS id, h.classId AS classId, h.title AS title, "
            + "h.subject AS subject, h.note AS note, h.dueAt AS dueAt, h.createdAt AS createdAt, "
            + "(SELECT COUNT(*) FROM submissions sub WHERE sub.homeworkId = h.id "
            + "AND sub.status <> 2) AS submittedCount, "
            + "(SELECT COUNT(*) FROM submissions sub WHERE sub.homeworkId = h.id "
            + "AND sub.status = 1) AS lateCount, "
            + "(SELECT COUNT(*) FROM submissions sub WHERE sub.homeworkId = h.id "
            + "AND sub.status = 2) AS leaveCount, "
            + "(SELECT COUNT(*) FROM students s WHERE s.classId = h.classId "
            + "AND s.deleted = 0) AS totalStudents";

    @Insert
    long insert(Homework homework);

    @Update
    void update(Homework homework);

    @Query("SELECT * FROM homeworks")
    List<Homework> all();

    @Query("SELECT COUNT(*) FROM homeworks WHERE classId = :classId AND deleted = 0")
    int countActive(long classId);

    @Query("SELECT * FROM homeworks WHERE id = :id")
    Homework byId(long id);

    @Query("SELECT * FROM homeworks WHERE remoteId = :remoteId LIMIT 1")
    Homework byRemoteId(String remoteId);

    /** 按 title 聚在一起，调用方顺序分组即可还原作业项，不需要额外排序。 */
    @Query("SELECT " + SUMMARY_COLUMNS + " FROM homeworks h WHERE h.classId = :classId "
            + "AND h.deleted = 0 ORDER BY h.title, h.createdAt, h.id")
    List<HomeworkSummary> summaries(long classId);

    @Query("SELECT " + SUMMARY_COLUMNS + " FROM homeworks h WHERE h.id = :id")
    HomeworkSummary summary(long id);

    /** 某个作业项下的全部布置日，按布置时间升序（越往右越新）。 */
    @Query("SELECT " + SUMMARY_COLUMNS + " FROM homeworks h WHERE h.classId = :classId "
            + "AND h.deleted = 0 AND h.title = :title ORDER BY h.createdAt, h.id")
    List<HomeworkSummary> summariesByItem(long classId, String title);

    /** 作业项名称列表，按最近一次布置倒序。 */
    @Query("SELECT h.title FROM homeworks h WHERE h.classId = :classId AND h.deleted = 0 "
            + "GROUP BY h.title ORDER BY MAX(h.createdAt) DESC")
    List<String> itemTitles(long classId);

    @Query("SELECT * FROM homeworks WHERE classId = :classId AND deleted = 0 AND title = :title "
            + "ORDER BY createdAt, id")
    List<Homework> daysOfItem(long classId, String title);

    /** 统计表用：作业项 × 布置日 × 学生的完整矩阵。 */
    @Query("SELECT h.title AS itemTitle, h.id AS dayId, h.createdAt AS dayCreatedAt, "
            + "h.note AS note, s.seatNo AS seatNo, s.id AS studentId, "
            + "s.studentNo AS studentNo, s.name AS studentName, sub.status AS status "
            + "FROM homeworks h "
            + "INNER JOIN students s ON s.classId = h.classId AND s.deleted = 0 "
            + "LEFT JOIN submissions sub ON sub.homeworkId = h.id AND sub.studentId = s.id "
            + "WHERE h.classId = :classId AND h.deleted = 0 "
            + "ORDER BY h.createdAt, h.id, s.seatNo, s.studentNo")
    List<StatsCell> statsCells(long classId);

    @Query("SELECT * FROM homeworks WHERE classId = :classId AND deleted = 0 ORDER BY createdAt DESC")
    List<Homework> listByClass(long classId);

    @Query("SELECT * FROM homeworks WHERE updatedAt > :since ORDER BY updatedAt")
    List<Homework> changedSince(long since);

    @Query("SELECT * FROM homeworks WHERE remoteId IS NULL AND deleted = 0")
    List<Homework> missingRemoteId();

    @Query("UPDATE homeworks SET title = :title, updatedAt = :now WHERE classId = :classId "
            + "AND title = :oldTitle")
    void renameItem(long classId, String oldTitle, String title, long now);

    @Query("UPDATE homeworks SET note = :note, updatedAt = :now WHERE id = :id")
    void updateNote(long id, String note, long now);

    @Query("DELETE FROM homeworks WHERE classId = :classId")
    void hardDeleteByClass(long classId);

    @Query("DELETE FROM homeworks WHERE id = :id")
    void hardDelete(long id);

    @Query("DELETE FROM homeworks WHERE classId = :classId AND title = :title")
    void hardDeleteItem(long classId, String title);
}
