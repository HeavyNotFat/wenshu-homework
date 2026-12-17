package cn.cqjszx.wenshu.data.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.Update;

import java.util.List;

import cn.cqjszx.wenshu.data.entity.Student;

@Dao
public interface StudentDao {

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    long insertIgnore(Student student);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    long insert(Student student);

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    List<Long> upsertAll(List<Student> students);

    @Update
    void update(Student student);

    @Query("SELECT * FROM students")
    List<Student> all();

    @Query("SELECT * FROM students WHERE id = :id")
    Student byId(long id);

    @Query("SELECT * FROM students WHERE classId = :classId AND deleted = 0 "
            + "ORDER BY seatNo, studentNo")
    List<Student> listByClass(long classId);

    @Query("SELECT * FROM students WHERE classId = :classId AND deleted = 0 "
            + "ORDER BY seatNo, studentNo")
    List<Student> listAllForClass(long classId);

    @Query("SELECT * FROM students WHERE classId = :classId AND deleted = 0 "
            + "AND (name LIKE '%' || :query || '%' OR studentNo LIKE '%' || :query || '%') "
            + "ORDER BY seatNo, studentNo")
    List<Student> search(long classId, String query);

    @Query("SELECT * FROM students WHERE classId = :classId AND studentNo = :studentNo "
            + "AND deleted = 0 LIMIT 1")
    Student findByNo(long classId, String studentNo);

    @Query("SELECT * FROM students WHERE remoteId = :remoteId LIMIT 1")
    Student byRemoteId(String remoteId);

    @Query("SELECT COUNT(*) FROM students WHERE classId = :classId AND deleted = 0")
    int countByClass(long classId);

    @Query("DELETE FROM students WHERE name = :name")
    void deleteByName(String name);

    @Query("SELECT * FROM students WHERE updatedAt > :since ORDER BY updatedAt")
    List<Student> changedSince(long since);

    @Query("SELECT * FROM students WHERE remoteId IS NULL AND deleted = 0")
    List<Student> missingRemoteId();

    @Query("DELETE FROM students WHERE classId = :classId")
    void hardDeleteByClass(long classId);

    @Query("DELETE FROM students WHERE id = :id")
    void hardDelete(long id);
}
