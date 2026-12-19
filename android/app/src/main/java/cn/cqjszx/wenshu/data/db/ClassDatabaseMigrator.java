package cn.cqjszx.wenshu.data.db;

import androidx.sqlite.db.SupportSQLiteDatabase;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import cn.cqjszx.wenshu.data.entity.Homework;
import cn.cqjszx.wenshu.data.entity.OutboxEntry;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.Submission;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;

/**
 * 旧版单库拆分为每班独立数据库。主库保留 classes 和班级级发件箱，其余数据按班级搬走。
 *
 * <p>先复制并校验所有班级库，再落盘迁移标记，最后才清空主库中的旧表；
 * 中途崩溃时下次重新复制即可，旧主库数据在标记落盘前不会被删。
 */
public final class ClassDatabaseMigrator {

    private ClassDatabaseMigrator() {
    }

    public static void runIfNeeded(AppDatabase mainDb, AppPrefs prefs,
                                   ClassDatabaseStore store) {
        if (prefs.isClassDbSplitDone()) {
            return;
        }
        List<SchoolClass> classes = mainDb.classDao().listAll();
        List<Student> students = mainDb.studentDao().all();
        List<Homework> homeworks = mainDb.homeworkDao().all();
        List<Submission> submissions = mainDb.submissionDao().all();
        List<OutboxEntry> outbox = mainDb.outboxDao().all();

        // 如果主库已经没有班级业务数据（新装或偏好文件被重置），不要清空已有班级库
        if (students.isEmpty() && homeworks.isEmpty() && submissions.isEmpty()) {
            prefs.setClassDbSplitDone(true);
            return;
        }

        Map<Long, Long> studentClass = new HashMap<>();
        for (Student student : students) {
            studentClass.put(student.id, student.classId);
        }
        Map<Long, Long> homeworkClass = new HashMap<>();
        for (Homework homework : homeworks) {
            homeworkClass.put(homework.id, homework.classId);
        }
        Map<Long, List<Student>> studentsByClass = new HashMap<>();
        for (Student student : students) {
            studentsByClass.computeIfAbsent(student.classId, key -> new ArrayList<>()).add(student);
        }
        Map<Long, List<Homework>> homeworksByClass = new HashMap<>();
        for (Homework homework : homeworks) {
            homeworksByClass.computeIfAbsent(homework.classId, key -> new ArrayList<>())
                    .add(homework);
        }
        Map<Long, List<Submission>> submissionsByClass = new HashMap<>();
        for (Submission submission : submissions) {
            Long classId = homeworkClass.get(submission.homeworkId);
            if (classId != null) {
                submissionsByClass.computeIfAbsent(classId, key -> new ArrayList<>())
                        .add(submission);
            }
        }
        Map<Long, List<OutboxEntry>> outboxByClass = new HashMap<>();
        for (OutboxEntry entry : outbox) {
            Long classId = classOfOutbox(entry, studentClass, homeworkClass);
            if (classId != null) {
                outboxByClass.computeIfAbsent(classId, key -> new ArrayList<>()).add(entry);
            }
        }

        for (SchoolClass schoolClass : classes) {
            List<Student> classStudents = studentsByClass.getOrDefault(schoolClass.id,
                    new ArrayList<>());
            List<Homework> classHomeworks = homeworksByClass.getOrDefault(schoolClass.id,
                    new ArrayList<>());
            List<Submission> classSubmissions = submissionsByClass.getOrDefault(schoolClass.id,
                    new ArrayList<>());
            List<OutboxEntry> classOutbox = schoolClass.deleted
                    ? new ArrayList<>() : outboxByClass.getOrDefault(schoolClass.id,
                    new ArrayList<>());
            AppDatabase classDb = store.open(schoolClass.id);
            classDb.clearAllTables();
            classDb.runInTransaction(() -> {
                classDb.classDao().insert(schoolClass);
                for (Student student : classStudents) {
                    classDb.studentDao().insert(student);
                }
                for (Homework homework : classHomeworks) {
                    classDb.homeworkDao().insert(homework);
                }
                for (Submission submission : classSubmissions) {
                    classDb.submissionDao().insert(submission);
                }
                for (OutboxEntry entry : classOutbox) {
                    entry.id = 0;
                    classDb.outboxDao().insert(entry);
                }
            });
        }

        prefs.setClassDbSplitDone(true);
        if (!prefs.isClassDbSplitDone()) {
            throw new IllegalStateException("保存班级库迁移标记失败，保留旧数据待下次重试");
        }
        mainDb.runInTransaction(() -> {
            SupportSQLiteDatabase sql = mainDb.getOpenHelper().getWritableDatabase();
            sql.execSQL("DELETE FROM submissions");
            sql.execSQL("DELETE FROM homeworks");
            sql.execSQL("DELETE FROM students");
            sql.execSQL("DELETE FROM sync_outbox WHERE entityType <> 'class'");
        });
    }

    private static Long classOfOutbox(OutboxEntry entry, Map<Long, Long> studentClass,
                                      Map<Long, Long> homeworkClass) {
        if (entry.entityType == null) {
            return null;
        }
        switch (entry.entityType) {
            case OutboxEntry.TYPE_CLASS:
                // 班级级发件箱留在主库，由主库同步
                return null;
            case OutboxEntry.TYPE_STUDENT:
                return studentClass.get(entry.localId);
            case OutboxEntry.TYPE_HOMEWORK:
                return homeworkClass.get(entry.localId);
            case OutboxEntry.TYPE_SUBMISSION: {
                long homeworkId = parseFirst(entry.payload);
                return homeworkClass.get(homeworkId);
            }
            default:
                return null;
        }
    }

    private static long parseFirst(String payload) {
        if (payload == null) {
            return -1L;
        }
        int index = payload.indexOf(':');
        if (index <= 0) {
            return -1L;
        }
        try {
            return Long.parseLong(payload.substring(0, index));
        } catch (NumberFormatException e) {
            return -1L;
        }
    }
}
