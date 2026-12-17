package cn.cqjszx.wenshu.data.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;

import java.util.List;

import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.SubjectCell;
import cn.cqjszx.wenshu.data.entity.Submission;

@Dao
public interface SubmissionDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    long insert(Submission submission);

    @Query("SELECT * FROM submissions")
    List<Submission> all();

    @Query("SELECT * FROM submissions WHERE homeworkId = :homeworkId AND studentId = :studentId")
    Submission find(long homeworkId, long studentId);

    @Query("SELECT * FROM submissions WHERE homeworkId = :homeworkId ORDER BY scannedAt DESC")
    List<Submission> listByHomework(long homeworkId);

    @Query("SELECT COUNT(*) FROM submissions WHERE homeworkId = :homeworkId")
    int countForHomework(long homeworkId);

    @Query("SELECT COUNT(*) FROM submissions WHERE homeworkId = :homeworkId AND status = 1")
    int countLate(long homeworkId);

    @Query("UPDATE submissions SET status = :status WHERE homeworkId = :homeworkId "
            + "AND studentId = :studentId")
    void updateStatus(long homeworkId, long studentId, int status);

    @Query("SELECT DISTINCT subject FROM homeworks WHERE subject IS NOT NULL "
            + "AND subject <> '' AND deleted = 0 AND (:classId <= 0 OR classId = :classId) "
            + "ORDER BY subject")
    List<String> listSubjects(long classId);

    /**
     * 学科导出用的名单矩阵：班级里的每一名学生 × 该学科的每一次作业。
     *
     * <p>用 LEFT JOIN 而不是只查 submissions，未交学生在导出里也要占一行并显示 ✗。
     * 时间范围过滤的是作业创建时间，按收缴时间过滤会把范围外的作业整列误标成未交。
     */
    @Query("SELECT c.id AS classId, c.name AS className, s.studentNo AS studentNo, "
            + "s.name AS studentName, h.id AS homeworkId, h.title AS homeworkTitle, "
            + "h.createdAt AS homeworkCreatedAt, "
            + "CASE WHEN sub.studentId IS NULL OR sub.status = 2 THEN 0 ELSE 1 END AS submitted "
            + "FROM homeworks h "
            + "INNER JOIN classes c ON c.id = h.classId "
            + "INNER JOIN students s ON s.classId = h.classId AND s.deleted = 0 "
            + "LEFT JOIN submissions sub ON sub.homeworkId = h.id AND sub.studentId = s.id "
            + "WHERE h.deleted = 0 AND c.deleted = 0 AND h.subject = :subject "
            + "AND (:classId <= 0 OR h.classId = :classId) "
            + "AND h.createdAt >= :start AND h.createdAt <= :end "
            + "ORDER BY c.name, s.seatNo, s.studentNo, h.createdAt, h.id")
    List<SubjectCell> listSubjectCells(String subject, long classId, long start, long end);

    @Query("SELECT COUNT(*) FROM submissions")
    int countAll();

    @Query("SELECT s.* FROM students s LEFT JOIN submissions sub "
            + "ON sub.studentId = s.id AND sub.homeworkId = :homeworkId "
            + "WHERE s.classId = :classId AND s.deleted = 0 AND sub.studentId IS NULL "
            + "ORDER BY s.seatNo, s.studentNo")
    List<Student> listUnsubmitted(long homeworkId, long classId);

    @Query("SELECT s.* FROM students s INNER JOIN submissions sub "
            + "ON sub.studentId = s.id AND sub.homeworkId = :homeworkId "
            + "WHERE s.classId = :classId AND s.deleted = 0 AND sub.status <> 2 "
            + "ORDER BY sub.scannedAt DESC")
    List<Student> listSubmitted(long homeworkId, long classId);

    @Query("SELECT s.* FROM students s INNER JOIN submissions sub "
            + "ON sub.studentId = s.id AND sub.homeworkId = :homeworkId "
            + "WHERE s.classId = :classId AND s.deleted = 0 AND sub.status = 2 "
            + "ORDER BY s.seatNo, s.studentNo")
    List<Student> listLeave(long homeworkId, long classId);

    @Query("SELECT s.* FROM students s INNER JOIN submissions sub "
            + "ON sub.studentId = s.id AND sub.homeworkId = :homeworkId "
            + "WHERE s.classId = :classId AND s.deleted = 0 AND sub.status = 1 "
            + "ORDER BY sub.scannedAt DESC")
    List<Student> listLate(long homeworkId, long classId);

    @Query("SELECT * FROM submissions WHERE synced = 0 ORDER BY scannedAt")
    List<Submission> listUnsynced();

    @Query("UPDATE submissions SET synced = 1 WHERE homeworkId = :homeworkId "
            + "AND studentId = :studentId")
    void markSynced(long homeworkId, long studentId);

    @Query("DELETE FROM submissions WHERE homeworkId = :homeworkId AND studentId = :studentId")
    void delete(long homeworkId, long studentId);

    @Query("DELETE FROM submissions WHERE homeworkId = :homeworkId")
    void deleteByHomework(long homeworkId);

    @Query("DELETE FROM submissions WHERE studentId = :studentId")
    void deleteByStudent(long studentId);
}
