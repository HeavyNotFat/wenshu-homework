package cn.cqjszx.wenshu.data.repo;

import android.database.sqlite.SQLiteConstraintException;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;

import cn.cqjszx.wenshu.data.dao.ClassDao;
import cn.cqjszx.wenshu.data.dao.HomeworkDao;
import cn.cqjszx.wenshu.data.dao.OutboxDao;
import cn.cqjszx.wenshu.data.dao.StudentDao;
import cn.cqjszx.wenshu.data.dao.SubmissionDao;
import cn.cqjszx.wenshu.data.db.AppDatabase;
import cn.cqjszx.wenshu.data.entity.ClassSummary;
import cn.cqjszx.wenshu.data.entity.Homework;
import cn.cqjszx.wenshu.data.entity.HomeworkItem;
import cn.cqjszx.wenshu.data.entity.HomeworkStats;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.OutboxEntry;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.StatsCell;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.SubjectCell;
import cn.cqjszx.wenshu.data.entity.Submission;
import cn.cqjszx.wenshu.data.imports.ImportRow;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.util.AppExecutors;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.DayKey;

/**
 * 业务数据的唯一入口：所有读写都在 IO 线程完成，结果回投主线程。
 *
 * <p>写操作同时维护 {@code sync_outbox}，让离线操作在恢复网络后可重放；
 * 发件箱按 (entityType, localId) 去重，连续编辑同一实体只会产生一条待同步记录。
 */
public class AppRepository {

    public static final class ImportResult {
        public int inserted;
        public int updated;
        public int removed;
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
        db.runInTransaction(() -> {
            List<Student> existing = studentDao.listByClass(classId);
            Map<String, Student> existingByNo = new HashMap<>();
            for (Student student : existing) {
                existingByNo.put(student.studentNo, student);
            }
            Set<String> importedNos = new HashSet<>();
            int seat = 1;
            for (ImportRow row : rows) {
                String no = row.studentNo == null ? "" : row.studentNo.trim();
                String name = row.name == null ? "" : row.name.trim();
                if (no.isEmpty() || name.isEmpty()) {
                    result.skipped++;
                    continue;
                }
                if (!importedNos.add(no)) {
                    result.skipped++;
                    result.duplicates.add(no);
                    continue;
                }
                Student matched = existingByNo.get(no);
                if (matched != null) {
                    matched.name = name;
                    matched.seatNo = seat;
                    matched.updatedAt = now;
                    studentDao.update(matched);
                    enqueue(OutboxEntry.TYPE_STUDENT, matched.id, "upsert",
                            String.valueOf(classId));
                    result.updated++;
                    seat++;
                    continue;
                }
                Student student = Student.create(classId, no, name, seat, now);
                seat++;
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
            for (Student student : existing) {
                if (importedNos.contains(student.studentNo)) {
                    continue;
                }
                student.deleted = true;
                student.updatedAt = now;
                student.studentNo = student.studentNo + "#" + student.id;
                studentDao.update(student);
                if (student.remoteId == null) {
                    outboxDao.deleteByEntity(OutboxEntry.TYPE_STUDENT, student.id);
                } else {
                    enqueue(OutboxEntry.TYPE_STUDENT, student.id, "delete",
                            String.valueOf(classId));
                }
                result.removed++;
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

    /**
     * 作业项列表：同名 homeworks 行合并成一项，项内按日期升序排成列。
     *
     * <p>即使班级还没有学生也会返回条目，卡片不会凭空消失。
     */
    public void listHomeworkItems(long classId, Callback<List<HomeworkItem>> callback) {
        run(callback, () -> homeworkItemsBlocking(classId));
    }

    public List<HomeworkItem> homeworkItemsBlocking(long classId) {
        List<HomeworkSummary> summaries = homeworkDao.summaries(classId);
        List<HomeworkItem> items = new ArrayList<>();
        HomeworkItem current = null;
        String currentTitle = null;
        for (HomeworkSummary summary : summaries) {
            String title = summary.title == null ? "" : summary.title;
            if (current == null || !title.equals(currentTitle)) {
                current = new HomeworkItem(title);
                currentTitle = title;
                items.add(current);
            }
            current.days.add(summary);
        }
        for (HomeworkItem item : items) {
            item.days.sort((a, b) -> a.createdAt != b.createdAt
                    ? Long.compare(a.createdAt, b.createdAt) : Long.compare(a.id, b.id));
            HomeworkSummary latest = item.days.get(item.days.size() - 1);
            item.totalStudents = latest.totalStudents;
            item.latestSubmitted = latest.submittedCount;
            item.latestLateCount = latest.lateCount;
            item.latestLeaveCount = latest.leaveCount;
            item.latestCreatedAt = latest.createdAt;
            item.latestNote = latest.note;
            for (HomeworkSummary day : item.days) {
                if (day.subject != null && !day.subject.trim().isEmpty()) {
                    item.subject = day.subject;
                    break;
                }
            }
        }
        // 最近布置过的作业项排在最前面
        items.sort((a, b) -> Long.compare(b.latestCreatedAt, a.latestCreatedAt));
        return items;
    }

    public void loadHomeworkStats(long classId, String itemTitle, Callback<HomeworkStats> callback) {
        run(callback, () -> homeworkStatsBlocking(classId, itemTitle));
    }

    /** 导出整班用量：每个作业项一份矩阵，顺序与卡片列表一致。 */
    public void listHomeworkStats(long classId, Callback<List<HomeworkStats>> callback) {
        run(callback, () -> {
            List<HomeworkStats> all = new ArrayList<>();
            for (HomeworkItem item : homeworkItemsBlocking(classId)) {
                all.add(homeworkStatsBlocking(classId, item.title));
            }
            return all;
        });
    }

    public HomeworkStats homeworkStatsBlocking(long classId, String itemTitle) {
        HomeworkStats stats = new HomeworkStats();
        SchoolClass schoolClass = classDao.byId(classId);
        stats.className = schoolClass == null ? "" : schoolClass.name;
        stats.itemTitle = itemTitle;
        stats.days.addAll(homeworkDao.summariesByItem(classId, itemTitle));
        stats.students.addAll(studentDao.listByClass(classId));
        stats.initGrid();
        for (StatsCell cell : homeworkDao.statsCells(classId)) {
            if (!itemTitle.equals(cell.itemTitle) || cell.status == null) {
                continue;
            }
            int dayIndex = indexOfDay(stats.days, cell.dayId);
            if (dayIndex < 0) {
                continue;
            }
            int studentIndex = indexOfStudent(stats.students, cell.studentId);
            if (studentIndex < 0) {
                continue;
            }
            stats.setStatus(studentIndex, dayIndex, cell.status);
        }
        return stats;
    }

    private static int indexOfDay(List<HomeworkSummary> days, long dayId) {
        for (int i = 0; i < days.size(); i++) {
            if (days.get(i).id == dayId) {
                return i;
            }
        }
        return -1;
    }

    private static int indexOfStudent(List<Student> students, long studentId) {
        for (int i = 0; i < students.size(); i++) {
            if (students.get(i).id == studentId) {
                return i;
            }
        }
        return -1;
    }

    public void loadHomework(long homeworkId, Callback<Homework> callback) {
        run(callback, () -> homeworkDao.byId(homeworkId));
    }

    public void loadHomeworkSummary(long homeworkId, Callback<HomeworkSummary> callback) {
        run(callback, () -> homeworkDao.summary(homeworkId));
    }

    /** 新建作业项：同时开出今天这一列，避免出现「有项没列」的空状态。 */
    public void createHomeworkItem(long classId, String title, String subject, String note,
                                   Callback<Long> callback) {
        run(callback, () -> {
            String name = title == null ? "" : title.trim();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("作业名称不能为空");
            }
            requireTitleFree(classId, name, null);
            return insertDay(classId, name, subject, note);
        });
    }

    private void requireTitleFree(long classId, String title, String allowExisting) {
        for (String existing : homeworkDao.itemTitles(classId)) {
            if (existing != null && existing.equals(title)
                    && (allowExisting == null || !allowExisting.equals(title))) {
                throw new IllegalArgumentException("已经有一个叫「" + title + "」的作业项");
            }
        }
    }

    /**
     * 手工加一列：不按日期去重，点几次就加几列。
     *
     * <p>同一天排两次作业是真实场景（早读交一次、午休交一次），靠当天备注区分；
     * 想去重的是「扫码自动补列」，那走 {@link #ensureTodayDay}。
     */
    public void addHomeworkDay(long classId, String itemTitle, String subject, String note,
                               Callback<Long> callback) {
        addHomeworkDay(classId, itemTitle, subject, note, System.currentTimeMillis(), callback);
    }

    /**
     * 按指定时间新增一列，用于「额外批改」补录过去的日期或预排之后的时间。
     */
    public void addHomeworkDay(long classId, String itemTitle, String subject, String note,
                               long createdAt, Callback<Long> callback) {
        run(callback, () -> insertDay(classId, itemTitle, subject, note, createdAt));
    }

    /** 扫码前的兜底：今天已经有这一项就复用最近加的那一列，没有才建。 */
    public void ensureTodayDay(long classId, String itemTitle, String subject,
                               Callback<Long> callback) {
        run(callback, () -> {
            int today = DayKey.today();
            List<HomeworkSummary> days = homeworkDao.summariesByItem(classId, itemTitle);
            // 倒着找：同一天可能排过多次，扫码应该落在刚加的那一列上
            for (int i = days.size() - 1; i >= 0; i--) {
                if (DayKey.of(days.get(i).createdAt) == today) {
                    return days.get(i).id;
                }
            }
            return insertDay(classId, itemTitle, subject, null);
        });
    }

    private long insertDay(long classId, String title, String subject, String note) {
        return insertDay(classId, title, subject, note, System.currentTimeMillis());
    }

    private long insertDay(long classId, String title, String subject, String note,
                           long createdAt) {
        long now = System.currentTimeMillis();
        Homework homework = Homework.create(classId, title, subject,
                note == null || note.trim().isEmpty() ? null : note.trim(), 1, 0L, now);
        // createdAt 决定列日期与补交判定，updatedAt 必须保持当前时间供云端增量同步
        homework.createdAt = createdAt > 0 ? createdAt : now;
        homework.updatedAt = now;
        long id = homeworkDao.insert(homework);
        enqueue(OutboxEntry.TYPE_HOMEWORK, id, "upsert", String.valueOf(classId));
        return id;
    }

    public void createHomework(long classId, String title, String subject, long dueAt,
                               Callback<Long> callback) {
        createHomework(classId, title, subject, 1, dueAt, callback);
    }

    public void createHomework(long classId, String title, String subject, int pages,
                               long dueAt, Callback<Long> callback) {
        createHomework(classId, title, subject, null, pages, dueAt, callback);
    }

    public void createHomework(long classId, String title, String subject, String note, int pages,
                               long dueAt, Callback<Long> callback) {
        run(callback, () -> {
            long now = System.currentTimeMillis();
            Homework homework = Homework.create(classId, title.trim(), subject, note, pages,
                    dueAt, now);
            long id = homeworkDao.insert(homework);
            enqueue(OutboxEntry.TYPE_HOMEWORK, id, "upsert", String.valueOf(classId));
            return id;
        });
    }

    /** 改作业项名称：该项下所有列一起改，云端按 remoteId 更新，不会拆成两项。 */
    public void renameHomeworkItem(long classId, String oldTitle, String newTitle,
                                   Callback<Void> callback) {
        run(callback, () -> {
            String name = newTitle == null ? "" : newTitle.trim();
            if (name.isEmpty()) {
                throw new IllegalArgumentException("作业名称不能为空");
            }
            if (name.equals(oldTitle)) {
                return null;
            }
            requireTitleFree(classId, name, oldTitle);
            long now = System.currentTimeMillis();
            homeworkDao.renameItem(classId, oldTitle, name, now);
            for (Homework homework : homeworkDao.daysOfItem(classId, name)) {
                enqueue(OutboxEntry.TYPE_HOMEWORK, homework.id, "upsert", String.valueOf(classId));
            }
            return null;
        });
    }

    public void updateHomeworkNote(long homeworkId, String note, Callback<Void> callback) {
        run(callback, () -> {
            homeworkDao.updateNote(homeworkId,
                    note == null || note.trim().isEmpty() ? null : note.trim(),
                    System.currentTimeMillis());
            return null;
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

    /** 删除整个作业项（连同所有列与收缴记录，由外键级联）。 */
    public void deleteHomeworkItem(long classId, String itemTitle, Callback<Void> callback) {
        run(callback, () -> {
            for (Homework homework : homeworkDao.daysOfItem(classId, itemTitle)) {
                if (homework.remoteId != null) {
                    enqueue(OutboxEntry.TYPE_HOMEWORK, homework.id, "delete",
                            String.valueOf(classId));
                } else {
                    outboxDao.deleteByEntity(OutboxEntry.TYPE_HOMEWORK, homework.id);
                }
            }
            homeworkDao.hardDeleteItem(classId, itemTitle);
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
     * 状态按「录入日 vs 布置日」自动判定，晚于布置日即为补交。
     *
     * :returns: true 表示新增了一条收缴记录
     */
    public boolean markSubmittedBlocking(long homeworkId, long studentId, String payload) {
        Homework homework = homeworkDao.byId(homeworkId);
        int status = homework != null && DayKey.isLate(homework.createdAt, 0)
                ? Submission.STATUS_LATE : Submission.STATUS_ON_TIME;
        return markSubmittedBlocking(homeworkId, studentId, payload, status);
    }

    public boolean markSubmittedBlocking(long homeworkId, long studentId, String payload,
                                         int status) {
        Submission existing = submissionDao.find(homeworkId, studentId);
        if (existing != null) {
            if (existing.status != status) {
                submissionDao.updateStatus(homeworkId, studentId, status);
                enqueue(OutboxEntry.TYPE_SUBMISSION, submissionOutboxKey(homeworkId, studentId),
                        "upsert", homeworkId + ":" + studentId);
            }
            return false;
        }
        Submission submission = Submission.create(
                homeworkId, studentId, payload, prefs.getDeviceName(),
                System.currentTimeMillis(), status);
        submissionDao.insert(submission);
        enqueue(OutboxEntry.TYPE_SUBMISSION, submissionOutboxKey(homeworkId, studentId),
                "upsert", homeworkId + ":" + studentId);
        return true;
    }

    /**
     * 手动录入或表格里改状态：没有记录就补一条，已有记录就改状态。
     *
     * :returns: true 表示新增
     */
    public void recordSubmission(long homeworkId, long studentId, int status,
                                 Callback<Boolean> callback) {
        run(callback, () -> markSubmittedBlocking(homeworkId, studentId, "manual", status));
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

    public void listLeave(long homeworkId, long classId, Callback<List<Student>> callback) {
        run(callback, () -> submissionDao.listLeave(homeworkId, classId));
    }

    public void listLate(long homeworkId, long classId, Callback<List<Student>> callback) {
        run(callback, () -> submissionDao.listLate(homeworkId, classId));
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
