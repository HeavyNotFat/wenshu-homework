package cn.cqjszx.wenshu.data.repo;

import android.database.sqlite.SQLiteConstraintException;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;

import cn.cqjszx.wenshu.data.dao.ClassDao;
import cn.cqjszx.wenshu.data.dao.HomeworkDao;
import cn.cqjszx.wenshu.data.dao.OutboxDao;
import cn.cqjszx.wenshu.data.dao.StudentDao;
import cn.cqjszx.wenshu.data.dao.SubmissionDao;
import cn.cqjszx.wenshu.data.db.AppDatabase;
import cn.cqjszx.wenshu.data.entity.ClassSummary;
import cn.cqjszx.wenshu.data.entity.Homework;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.OutboxEntry;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.SubjectCell;
import cn.cqjszx.wenshu.data.entity.Submission;
import cn.cqjszx.wenshu.data.imports.ImportRow;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.util.AppExecutors;
import cn.cqjszx.wenshu.util.Callback;

/**
 * 业务数据的唯一入口：所有读写都在 IO 线程完成，结果回投主线程。
 *
 * <p>写操作同时维护 {@code sync_outbox}，让离线操作在恢复网络后可重放；
 * 发件箱按 (entityType, localId) 去重，连续编辑同一实体只会产生一条待同步记录。
 */
public class AppRepository {

    public static final class ImportResult {
        public int inserted;
        public int skipped;
        public final List<String> duplicates = new ArrayList<>();
    }

    private final AppDatabase db;
    private final AppPrefs prefs;
    private final AppExecutors executors;
    private final ClassDao classDao;
    private final StudentDao studentDao;
    private final HomeworkDao homeworkDao;
    private final SubmissionDao submissionDao;
    private final OutboxDao outboxDao;

    public AppRepository(AppDatabase db, AppPrefs prefs, AppExecutors executors) {
        this.db = db;
        this.prefs = prefs;
        this.executors = executors;
        this.classDao = db.classDao();
        this.studentDao = db.studentDao();
        this.homeworkDao = db.homeworkDao();
        this.submissionDao = db.submissionDao();
        this.outboxDao = db.outboxDao();
    }

    public AppDatabase db() {
        return db;
    }

    public AppPrefs prefs() {
        return prefs;
    }

    public AppExecutors executors() {
        return executors;
    }

    public <T> void run(Callback<T> callback, Callable<T> work) {
        executors.disk(() -> {
            try {
                T value = work.call();
                if (callback != null) {
                    executors.main(() -> callback.onSuccess(value));
                }
            } catch (Throwable error) {
                if (callback != null) {
                    executors.main(() -> callback.onError(error));
                }
            }
        });
    }

    public void run(Runnable work) {
        executors.disk(work);
    }

    // ------------------------------------------------------------------ 班级

    public void listClassSummaries(Callback<List<ClassSummary>> callback) {
        run(callback, () -> classDao.summaries());
    }

    public void loadClass(long classId, Callback<SchoolClass> callback) {
        run(callback, () -> classDao.byId(classId));
    }

    public void createClass(String name, String grade, Callback<Long> callback) {
        run(callback, () -> {
            long now = System.currentTimeMillis();
            SchoolClass schoolClass = SchoolClass.create(name, grade, now);
            long id = classDao.insert(schoolClass);
            enqueue(OutboxEntry.TYPE_CLASS, id, "upsert", null);
            return id;
        });
    }

    public void updateClass(SchoolClass schoolClass, Callback<Void> callback) {
        run(callback, () -> {
            schoolClass.updatedAt = System.currentTimeMillis();
            classDao.update(schoolClass);
            enqueue(OutboxEntry.TYPE_CLASS, schoolClass.id, "upsert", null);
            return null;
        });
    }

    public void deleteClass(long classId, Callback<Void> callback) {
        run(callback, () -> {
            SchoolClass schoolClass = classDao.byId(classId);
            if (schoolClass != null && schoolClass.remoteId != null) {
                enqueue(OutboxEntry.TYPE_CLASS, classId, "delete", schoolClass.remoteId);
            } else {
                outboxDao.deleteByEntity(OutboxEntry.TYPE_CLASS, classId);
            }
            classDao.hardDelete(classId);
            return null;
        });
    }

    // ------------------------------------------------------------------ 学生

    public void listStudents(long classId, Callback<List<Student>> callback) {
        run(callback, () -> studentDao.listByClass(classId));
    }

    public void searchStudents(long classId, String query, Callback<List<Student>> callback) {
        run(callback, () -> (query == null || query.trim().isEmpty())
                ? studentDao.listByClass(classId)
                : studentDao.search(classId, query.trim()));
    }

    public void addStudent(long classId, String studentNo, String name, Callback<Long> callback) {
        run(callback, () -> {
            String no = studentNo.trim();
            String display = name.trim();
            if (no.isEmpty()) {
                throw new IllegalArgumentException("学号不能为空");
            }
            if (display.isEmpty()) {
                throw new IllegalArgumentException("姓名不能为空");
            }
            Student exists = studentDao.findByNo(classId, no);
            if (exists != null) {
                throw new IllegalArgumentException("学号 " + no + " 已存在（" + exists.name + "）");
            }
            long now = System.currentTimeMillis();
            Student student = Student.create(classId, no, display, nextSeatNo(classId), now);
            long id = studentDao.insertIgnore(student);
            if (id <= 0) {
                throw new IllegalArgumentException("学号 " + no + " 已存在");
            }
            enqueue(OutboxEntry.TYPE_STUDENT, id, "upsert", String.valueOf(classId));
            return id;
        });
    }

    public void updateStudent(Student student, Callback<Void> callback) {
        run(callback, () -> {
            String no = student.studentNo == null ? "" : student.studentNo.trim();
            String display = student.name == null ? "" : student.name.trim();
            if (no.isEmpty() || display.isEmpty()) {
                throw new IllegalArgumentException("学号与姓名不能为空");
            }
            Student other = studentDao.findByNo(student.classId, no);
            if (other != null && other.id != student.id) {
                throw new IllegalArgumentException("学号 " + no + " 已被占用");
            }
            student.studentNo = no;
            student.name = display;
            student.updatedAt = System.currentTimeMillis();
            studentDao.update(student);
            enqueue(OutboxEntry.TYPE_STUDENT, student.id, "upsert",
                    String.valueOf(student.classId));
            return null;
        });
    }

    public void deleteStudent(Student student, Callback<Void> callback) {
        run(callback, () -> {
            student.deleted = true;
            student.updatedAt = System.currentTimeMillis();
            studentDao.update(student);
            if (student.remoteId == null) {
                outboxDao.deleteByEntity(OutboxEntry.TYPE_STUDENT, student.id);
            } else {
                enqueue(OutboxEntry.TYPE_STUDENT, student.id, "delete",
                        String.valueOf(student.classId));
            }
            return null;
        });
    }

    public void importStudents(long classId, List<ImportRow> rows,
                               Callback<ImportResult> callback) {
        run(callback, () -> importStudentsBlocking(classId, rows));
    }

    /** 同步版本：供已经在 IO 线程上的导入流程直接调用。 */
    public ImportResult importStudentsBlocking(long classId, List<ImportRow> rows) {
        ImportResult result = new ImportResult();
        long now = System.currentTimeMillis();
        final int[] seatRef = {nextSeatNo(classId)};
        db.runInTransaction(() -> {
            for (ImportRow row : rows) {
                String no = row.studentNo == null ? "" : row.studentNo.trim();
                String name = row.name == null ? "" : row.name.trim();
                if (no.isEmpty() || name.isEmpty()) {
                    result.skipped++;
                    continue;
                }
                if (studentDao.findByNo(classId, no) != null) {
                    result.skipped++;
                    result.duplicates.add(no);
                    continue;
                }
                Student student = Student.create(classId, no, name, seatRef[0]++, now);
                try {
                    long id = studentDao.insertIgnore(student);
                    if (id > 0) {
                        result.inserted++;
                        enqueue(OutboxEntry.TYPE_STUDENT, id, "upsert",
                                String.valueOf(classId));
                    } else {
                        result.skipped++;
                    }
                } catch (SQLiteConstraintException e) {
                    result.skipped++;
                }
            }
        });
        return result;
    }

    private int nextSeatNo(long classId) {
        List<Student> students = studentDao.listByClass(classId);
        int max = 0;
        for (Student s : students) {
            max = Math.max(max, s.seatNo);
        }
        return max + 1;
    }

    // ------------------------------------------------------------------ 作业

    public void listHomeworkSummaries(long classId, Callback<List<HomeworkSummary>> callback) {
        run(callback, () -> homeworkDao.summaries(classId));
    }

    public void loadHomework(long homeworkId, Callback<Homework> callback) {
        run(callback, () -> homeworkDao.byId(homeworkId));
    }

    public void loadHomeworkSummary(long homeworkId, Callback<HomeworkSummary> callback) {
        run(callback, () -> homeworkDao.summary(homeworkId));
    }

    public void createHomework(long classId, String title, String subject, long dueAt,
                               Callback<Long> callback) {
        createHomework(classId, title, subject, 1, dueAt, callback);
    }

    public void createHomework(long classId, String title, String subject, int pages,
                               long dueAt, Callback<Long> callback) {
        run(callback, () -> {
            long now = System.currentTimeMillis();
            Homework homework = Homework.create(classId, title.trim(), subject, pages, dueAt, now);
            long id = homeworkDao.insert(homework);
            enqueue(OutboxEntry.TYPE_HOMEWORK, id, "upsert", String.valueOf(classId));
            return id;
        });
    }

    public void deleteHomework(long homeworkId, Callback<Void> callback) {
        run(callback, () -> {
            Homework homework = homeworkDao.byId(homeworkId);
            if (homework != null && homework.remoteId != null) {
                enqueue(OutboxEntry.TYPE_HOMEWORK, homeworkId, "delete",
                        String.valueOf(homework.classId));
            } else {
                outboxDao.deleteByEntity(OutboxEntry.TYPE_HOMEWORK, homeworkId);
            }
            homeworkDao.hardDelete(homeworkId);
            return null;
        });
    }

    // ------------------------------------------------------------------ 提交

    /**
     * 记录一次收缴。返回 true 表示本次确实新增（用于提示音与高亮），
     * false 表示数据库里已有记录（界面仍会显示名字，但计入「已记录」）。
     */
    public void markSubmitted(long homeworkId, long studentId, String payload,
                              Callback<Boolean> callback) {
        run(callback, () -> markSubmittedBlocking(homeworkId, studentId, payload));
    }

    /**
     * 同步版本，供已经在串行 IO 线程上的调用方（扫码链路）直接使用。
     *
     * @return true 表示新增了一条收缴记录
     */
    public boolean markSubmittedBlocking(long homeworkId, long studentId, String payload) {
        Submission existing = submissionDao.find(homeworkId, studentId);
        if (existing != null) {
            return false;
        }
        Submission submission = Submission.create(
                homeworkId, studentId, payload, prefs.getDeviceName(),
                System.currentTimeMillis());
        submissionDao.insert(submission);
        enqueue(OutboxEntry.TYPE_SUBMISSION, submissionOutboxKey(homeworkId, studentId),
                "upsert", homeworkId + ":" + studentId);
        return true;
    }

    /**
     * 发件箱按 (entityType, localId) 去重，而收缴记录的主键是 (homeworkId, studentId)，
     * 因此把两者混算成一个键，避免同一个学生在不同作业里的记录互相覆盖。
     */
    public static long submissionOutboxKey(long homeworkId, long studentId) {
        return homeworkId * 1_000_003L + studentId;
    }

    public void listUnsubmitted(long homeworkId, long classId,
                                Callback<List<Student>> callback) {
        run(callback, () -> submissionDao.listUnsubmitted(homeworkId, classId));
    }

    public void listSubmitted(long homeworkId, long classId,
                              Callback<List<Student>> callback) {
        run(callback, () -> submissionDao.listSubmitted(homeworkId, classId));
    }

    public void listSubjects(long classId, Callback<List<String>> callback) {
        run(callback, () -> submissionDao.listSubjects(classId));
    }

    public void listSubjectCells(String subject, long classId, long start, long end,
                                 Callback<List<SubjectCell>> callback) {
        run(callback, () -> submissionDao.listSubjectCells(
                subject == null ? "" : subject, classId, start, end));
    }

    public void undoSubmission(long homeworkId, long studentId, Callback<Void> callback) {
        run(callback, () -> {
            submissionDao.delete(homeworkId, studentId);
            outboxDao.deleteByEntity(OutboxEntry.TYPE_SUBMISSION,
                    submissionOutboxKey(homeworkId, studentId));
            return null;
        });
    }

    public void studentByNo(long classId, String studentNo, Callback<Student> callback) {
        run(callback, () -> studentDao.findByNo(classId, studentNo));
    }

    // ------------------------------------------------------------------ 发件箱

    public void pendingSyncCount(Callback<Integer> callback) {
        run(callback, () -> outboxDao.count());
    }

    public void enqueue(String type, long localId, String op, String detail) {
        outboxDao.insert(OutboxEntry.create(type, localId, op, detail,
                System.currentTimeMillis()));
    }
}
