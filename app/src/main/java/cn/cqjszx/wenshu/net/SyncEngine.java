package cn.cqjszx.wenshu.net;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import cn.cqjszx.wenshu.data.db.AppDatabase;
import cn.cqjszx.wenshu.data.db.ClassDatabaseStore;
import cn.cqjszx.wenshu.data.entity.Homework;
import cn.cqjszx.wenshu.data.entity.OutboxEntry;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.Submission;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.util.AppExecutors;
import cn.cqjszx.wenshu.util.Callback;

/**
 * 离线优先的同步引擎：先拉取远端增量合并到本地，再按「班级 → 学生 → 作业 → 收缴记录」
 * 的依赖顺序把发件箱推上去。
 *
 * <p>合并策略按业务主键匹配：班级按名称、学生按 (班级, 学号)、作业按 remoteId。
 * 作业不再按标题猜合并——同名的行是同一个作业项的不同日子，标题本来就会重复。
 */
public class SyncEngine {

    public static final class SyncResult {
        public int uploaded;
        public int downloaded;
    }

    private static final int PUSH_BATCH = 300;

    private final AppRepository repository;
    private final AppDatabase db;
    private final ClassDatabaseStore classStore;
    private final AppPrefs prefs;
    private final AppExecutors executors;

    private volatile boolean running;

    public SyncEngine(AppRepository repository, AppDatabase db, ClassDatabaseStore classStore,
                      AppPrefs prefs, AppExecutors executors) {
        this.repository = repository;
        this.db = db;
        this.classStore = classStore;
        this.prefs = prefs;
        this.executors = executors;
    }

    private static final class StudentRef {
        final AppDatabase classDb;
        final Student student;

        StudentRef(AppDatabase classDb, Student student) {
            this.classDb = classDb;
            this.student = student;
        }
    }

    private static final class HomeworkRef {
        final AppDatabase classDb;
        final Homework homework;

        HomeworkRef(AppDatabase classDb, Homework homework) {
            this.classDb = classDb;
            this.homework = homework;
        }
    }

    public boolean isRunning() {
        return running;
    }

    public void login(String account, String password, Callback<String> callback) {
        executors.light(() -> {
            try {
                ApiClient client = new ApiClient(prefs.getBaseUrl(), "", prefs.getDeviceId(),
                        prefs.getSecret());
                JSONObject response = client.login(account, password, prefs.getDeviceName());
                String token = response.optString("token", "");
                if (token.isEmpty()) {
                    throw new SyncException("服务器未返回登录令牌");
                }
                JSONObject teacher = response.optJSONObject("teacher");
                String displayName = teacher != null ? teacher.optString("name", "") : "";
                prefs.setToken(token);
                prefs.setAccount(account);
                prefs.setDisplayName(displayName);
                String finalName = displayName;
                executors.main(() -> callback.onSuccess(finalName));
            } catch (Throwable error) {
                executors.main(() -> callback.onError(error));
            }
        });
    }

    public void logout() {
        prefs.setToken("");
        prefs.setAccount("");
        prefs.setDisplayName("");
        prefs.setLastSyncAt(0L);
    }

    public void sync(Callback<SyncResult> callback) {
        if (running) {
            executors.main(() -> callback.onError(new SyncException("同步正在进行中")));
            return;
        }
        if (!prefs.isLoggedIn()) {
            executors.main(() -> callback.onError(new SyncException("请先在设置中登录")));
            return;
        }
        running = true;
        executors.disk(() -> {
            try {
                SyncResult result = doSync();
                executors.main(() -> {
                    running = false;
                    callback.onSuccess(result);
                });
            } catch (Throwable error) {
                executors.main(() -> {
                    running = false;
                    if (error instanceof SyncException
                            && ((SyncException) error).isAuthFailure()) {
                        prefs.setToken("");
                    }
                    callback.onError(error);
                });
            }
        });
    }

    private SyncResult doSync() throws Exception {
        SyncResult result = new SyncResult();
        ApiClient client = new ApiClient(prefs.getBaseUrl(), prefs.getToken(),
                prefs.getDeviceId(), prefs.getSecret());

        JSONObject pullResponse = client.pull(prefs.getLastSyncAt());
        result.downloaded = applyPull(pullResponse);
        long cursor = pullResponse.optLong("cursor", prefs.getLastSyncAt());

        result.uploaded = pushPending(client);

        prefs.setLastSyncAt(cursor == 0 ? System.currentTimeMillis() : cursor);
        return result;
    }

    // ------------------------------------------------------------------ push

    /**
     * 按依赖顺序分批推送。学生/作业/收缴记录要等父级拿到 remoteId 才能上报，
     * 所以同一轮同步里循环几遍：第一遍推班级，回填 remoteId 后第二遍推学生……
     * 连续两轮都没有可推进的条目时提前结束，避免空转。
     */
    private int pushPending(ApiClient client) throws Exception {
        repairMainOutbox();
        int totalPushed = pushMainClasses(client);
        for (SchoolClass schoolClass : db.classDao().list()) {
            if (schoolClass.remoteId == null || schoolClass.remoteId.isEmpty()
                    || !classStore.exists(schoolClass.id)) {
                continue;
            }
            AppDatabase classDb = classStore.open(schoolClass.id);
            repairClassOutbox(classDb);
            totalPushed += pushClassOutbox(client, classDb, schoolClass);
        }
        return totalPushed;
    }

    private int pushMainClasses(ApiClient client) throws Exception {
        int totalPushed = 0;
        for (int round = 0; round < 5; round++) {
            List<OutboxEntry> entries = db.outboxDao()
                    .headByType(OutboxEntry.TYPE_CLASS, PUSH_BATCH);
            if (entries.isEmpty()) {
                break;
            }
            JSONObject changes = new JSONObject();
            List<OutboxEntry> sent = new ArrayList<>();
            buildClasses(changes, entries, sent);
            if (sent.isEmpty()) {
                break;
            }
            JSONObject response = client.push(changes);
            JSONObject ids = response.optJSONObject("ids");
            applyClassIds(ids == null ? null : ids.optJSONObject("classes"));
            for (OutboxEntry entry : sent) {
                db.outboxDao().delete(entry.id);
            }
            markClassesSynced(sent);
            totalPushed += sent.size();
            if (sent.size() < entries.size()) {
                continue;
            }
            if (db.outboxDao().countByType(OutboxEntry.TYPE_CLASS) == 0) {
                break;
            }
        }
        return totalPushed;
    }

    private int pushClassOutbox(ApiClient client, AppDatabase classDb, SchoolClass schoolClass)
            throws Exception {
        int totalPushed = 0;
        for (int round = 0; round < 5; round++) {
            List<OutboxEntry> entries = classDb.outboxDao().head(PUSH_BATCH);
            if (entries.isEmpty()) {
                break;
            }
            Map<String, List<OutboxEntry>> grouped = groupByType(entries);
            JSONObject changes = new JSONObject();
            List<OutboxEntry> sent = new ArrayList<>();
            buildStudents(classDb, schoolClass, changes, grouped.get(OutboxEntry.TYPE_STUDENT),
                    sent);
            buildHomeworks(classDb, schoolClass, changes, grouped.get(OutboxEntry.TYPE_HOMEWORK),
                    sent);
            buildSubmissions(classDb, schoolClass, changes,
                    grouped.get(OutboxEntry.TYPE_SUBMISSION), sent);
            if (sent.isEmpty()) {
                break;
            }
            JSONObject response = client.push(changes);
            applyClassEntityIds(classDb, response.optJSONObject("ids"));
            for (OutboxEntry entry : sent) {
                classDb.outboxDao().delete(entry.id);
            }
            markEntitiesSynced(classDb, sent);
            totalPushed += sent.size();
            if (sent.size() < entries.size()) {
                continue;
            }
            if (classDb.outboxDao().count() == 0) {
                break;
            }
        }
        return totalPushed;
    }

    /**
     * 补发件箱：历史上由导入/迁移或旧版本写入、但没有进发件箱的记录，在这里补齐。
     * 否则收缴记录会永远卡在「父级没有 remoteId」的分支上，同步看起来成功却什么都没上传。
     */
    private void repairMainOutbox() {
        long now = System.currentTimeMillis();
        for (SchoolClass schoolClass : db.classDao().missingRemoteId()) {
            db.outboxDao().insert(OutboxEntry.create(OutboxEntry.TYPE_CLASS, schoolClass.id,
                    "upsert", null, now));
        }
    }

    private void repairClassOutbox(AppDatabase classDb) {
        long now = System.currentTimeMillis();
        for (Student student : classDb.studentDao().missingRemoteId()) {
            classDb.outboxDao().insert(OutboxEntry.create(OutboxEntry.TYPE_STUDENT,
                    student.id, "upsert", String.valueOf(student.classId), now));
        }
        for (Homework homework : classDb.homeworkDao().missingRemoteId()) {
            classDb.outboxDao().insert(OutboxEntry.create(OutboxEntry.TYPE_HOMEWORK,
                    homework.id, "upsert", String.valueOf(homework.classId), now));
        }
    }

    private static Map<String, List<OutboxEntry>> groupByType(List<OutboxEntry> entries) {
        Map<String, List<OutboxEntry>> grouped = new LinkedHashMap<>();
        for (OutboxEntry entry : entries) {
            List<OutboxEntry> bucket = grouped.get(entry.entityType);
            if (bucket == null) {
                bucket = new ArrayList<>();
                grouped.put(entry.entityType, bucket);
            }
            bucket.add(entry);
        }
        return grouped;
    }

    private void buildClasses(JSONObject changes, List<OutboxEntry> entries,
                              List<OutboxEntry> sent) throws JSONException {
        if (entries == null) {
            return;
        }
        JSONArray array = new JSONArray();
        for (OutboxEntry entry : entries) {
            SchoolClass schoolClass = db.classDao().byId(entry.localId);
            if (schoolClass == null) {
                sent.add(entry);
                continue;
            }
            JSONObject json = new JSONObject();
            json.put("clientId", clientId(entry.localId));
            putIfPresent(json, "remoteId", schoolClass.remoteId);
            json.put("name", schoolClass.name);
            putIfPresent(json, "grade", schoolClass.grade);
            json.put("deleted", schoolClass.deleted || "delete".equals(entry.op));
            json.put("updatedAt", schoolClass.updatedAt);
            array.put(json);
            sent.add(entry);
        }
        if (array.length() > 0) {
            changes.put("classes", array);
        }
    }

    private void buildStudents(AppDatabase classDb, SchoolClass schoolClass, JSONObject changes,
                               List<OutboxEntry> entries, List<OutboxEntry> sent)
            throws JSONException {
        if (entries == null) {
            return;
        }
        JSONArray array = new JSONArray();
        for (OutboxEntry entry : entries) {
            Student student = classDb.studentDao().byId(entry.localId);
            if (student == null) {
                sent.add(entry);
                continue;
            }
            if (schoolClass == null || schoolClass.remoteId == null
                    || schoolClass.remoteId.isEmpty()) {
                // 父级班级尚未同步，保留在发件箱等下一轮
                continue;
            }
            JSONObject json = new JSONObject();
            json.put("clientId", clientId(entry.localId));
            putIfPresent(json, "remoteId", student.remoteId);
            json.put("classRemoteId", schoolClass.remoteId);
            json.put("studentNo", student.studentNo);
            json.put("name", student.name);
            json.put("seatNo", student.seatNo);
            json.put("deleted", student.deleted || "delete".equals(entry.op));
            json.put("updatedAt", student.updatedAt);
            array.put(json);
            sent.add(entry);
        }
        if (array.length() > 0) {
            changes.put("students", array);
        }
    }

    private void buildHomeworks(AppDatabase classDb, SchoolClass schoolClass, JSONObject changes,
                                List<OutboxEntry> entries, List<OutboxEntry> sent)
            throws JSONException {
        if (entries == null) {
            return;
        }
        JSONArray array = new JSONArray();
        for (OutboxEntry entry : entries) {
            Homework homework = classDb.homeworkDao().byId(entry.localId);
            if (homework == null) {
                sent.add(entry);
                continue;
            }
            if (schoolClass == null || schoolClass.remoteId == null
                    || schoolClass.remoteId.isEmpty()) {
                continue;
            }
            JSONObject json = new JSONObject();
            json.put("clientId", clientId(entry.localId));
            putIfPresent(json, "remoteId", homework.remoteId);
            json.put("classRemoteId", schoolClass.remoteId);
            json.put("title", homework.title);
            putIfPresent(json, "subject", homework.subject);
            json.put("dueAt", homework.dueAt);
            json.put("deleted", homework.deleted || "delete".equals(entry.op));
            json.put("updatedAt", homework.updatedAt);
            array.put(json);
            sent.add(entry);
        }
        if (array.length() > 0) {
            changes.put("homeworks", array);
        }
    }

    private void buildSubmissions(AppDatabase classDb, SchoolClass schoolClass,
                                  JSONObject changes, List<OutboxEntry> entries,
                                  List<OutboxEntry> sent) throws JSONException {
        if (entries == null) {
            return;
        }
        JSONArray array = new JSONArray();
        for (OutboxEntry entry : entries) {
            long homeworkId = parseFirst(entry.payload);
            long studentId = parseSecond(entry.payload);
            Homework homework = classDb.homeworkDao().byId(homeworkId);
            Student student = classDb.studentDao().byId(studentId);
            if (homework == null || student == null) {
                sent.add(entry);
                continue;
            }
            if (homework.remoteId == null || student.remoteId == null
                    || schoolClass == null || schoolClass.remoteId == null
                    || schoolClass.remoteId.isEmpty()) {
                continue;
            }
            Submission submission = classDb.submissionDao().find(homeworkId, studentId);
            if (submission == null) {
                sent.add(entry);
                continue;
            }
            JSONObject json = new JSONObject();
            json.put("clientId", clientId(studentId));
            json.put("homeworkRemoteId", homework.remoteId);
            json.put("studentRemoteId", student.remoteId);
            json.put("classRemoteId", schoolClass.remoteId);
            json.put("scannedAt", submission.scannedAt);
            json.put("qrPayload", submission.qrPayload == null ? "" : submission.qrPayload);
            json.put("deviceName", submission.scanDevice == null ? "" : submission.scanDevice);
            array.put(json);
            sent.add(entry);
        }
        if (array.length() > 0) {
            changes.put("submissions", array);
        }
    }

    private void applyClassIds(JSONObject map) {
        if (map == null) {
            return;
        }
        for (String localKey : keys(map)) {
            long localId = localIdFromClientId(localKey);
            SchoolClass schoolClass = db.classDao().byId(localId);
            if (schoolClass != null) {
                schoolClass.remoteId = map.optString(localKey, null);
                schoolClass.syncedAt = System.currentTimeMillis();
                db.classDao().update(schoolClass);
                classStore.updateClassRow(schoolClass);
            }
        }
    }

    private void applyClassEntityIds(AppDatabase classDb, JSONObject ids) {
        if (ids == null) {
            return;
        }
        JSONObject students = ids.optJSONObject("students");
        if (students != null) {
            for (String localKey : keys(students)) {
                long localId = localIdFromClientId(localKey);
                Student student = classDb.studentDao().byId(localId);
                if (student != null) {
                    student.remoteId = students.optString(localKey, null);
                    student.syncedAt = System.currentTimeMillis();
                    classDb.studentDao().update(student);
                }
            }
        }
        JSONObject homeworks = ids.optJSONObject("homeworks");
        if (homeworks != null) {
            for (String localKey : keys(homeworks)) {
                long localId = localIdFromClientId(localKey);
                Homework homework = classDb.homeworkDao().byId(localId);
                if (homework != null) {
                    homework.remoteId = homeworks.optString(localKey, null);
                    homework.syncedAt = System.currentTimeMillis();
                    classDb.homeworkDao().update(homework);
                }
            }
        }
    }

    private void markClassesSynced(List<OutboxEntry> sent) {
        long now = System.currentTimeMillis();
        for (OutboxEntry entry : sent) {
            if (!OutboxEntry.TYPE_CLASS.equals(entry.entityType)) {
                continue;
            }
            SchoolClass schoolClass = db.classDao().byId(entry.localId);
            if (schoolClass != null) {
                schoolClass.syncedAt = now;
                db.classDao().update(schoolClass);
                classStore.updateClassRow(schoolClass);
            }
        }
    }

    private void markEntitiesSynced(AppDatabase classDb, List<OutboxEntry> sent) {
        long now = System.currentTimeMillis();
        for (OutboxEntry entry : sent) {
            switch (entry.entityType) {
                case OutboxEntry.TYPE_SUBMISSION: {
                    long homeworkId = parseFirst(entry.payload);
                    long studentId = parseSecond(entry.payload);
                    classDb.submissionDao().markSynced(homeworkId, studentId);
                    break;
                }
                case OutboxEntry.TYPE_STUDENT: {
                    Student student = classDb.studentDao().byId(entry.localId);
                    if (student != null) {
                        student.syncedAt = now;
                        classDb.studentDao().update(student);
                    }
                    break;
                }
                case OutboxEntry.TYPE_HOMEWORK: {
                    Homework homework = classDb.homeworkDao().byId(entry.localId);
                    if (homework != null) {
                        homework.syncedAt = now;
                        classDb.homeworkDao().update(homework);
                    }
                    break;
                }
                default:
                    break;
            }
        }
    }

    // ------------------------------------------------------------------ pull

    private int applyPull(JSONObject response) {
        if (response == null) {
            return 0;
        }
        int applied = 0;
        applied += applyClasses(response.optJSONArray("classes"));
        applied += applyStudents(response.optJSONArray("students"));
        applied += applyHomeworks(response.optJSONArray("homeworks"));
        applied += applySubmissions(response.optJSONArray("submissions"));
        return applied;
    }

    private int applyClasses(JSONArray array) {
        if (array == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json == null) {
                continue;
            }
            String remoteId = json.optString("remoteId", "");
            String name = json.optString("name", "");
            if (remoteId.isEmpty() || name.isEmpty()) {
                continue;
            }
            SchoolClass existing = db.classDao().byRemoteId(remoteId);
            if (existing == null) {
                existing = db.classDao().findUnsyncedByName(name);
            }
            if (existing == null) {
                SchoolClass created = new SchoolClass();
                created.remoteId = remoteId;
                created.name = name;
                created.grade = json.optString("grade", null);
                created.deleted = json.optBoolean("deleted", false);
                created.updatedAt = json.optLong("updatedAt", System.currentTimeMillis());
                created.createdAt = created.updatedAt;
                created.syncedAt = System.currentTimeMillis();
                long id = db.classDao().insert(created);
                created.id = id;
                if (!created.deleted) {
                    classStore.open(id);
                }
            } else {
                existing.remoteId = remoteId;
                existing.name = name;
                existing.grade = json.optString("grade", existing.grade);
                if (!existing.deleted) {
                    existing.deleted = json.optBoolean("deleted", false);
                }
                existing.updatedAt = json.optLong("updatedAt", existing.updatedAt);
                existing.syncedAt = System.currentTimeMillis();
                db.classDao().update(existing);
                classStore.updateClassRow(existing);
                if (existing.deleted && classStore.exists(existing.id)) {
                    // 远端已删班，本地班级库里的待同步队列不再上传，避免待同步数卡住
                    classStore.open(existing.id).outboxDao().clear();
                }
            }
            count++;
        }
        return count;
    }

    private int applyStudents(JSONArray array) {
        if (array == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json == null) {
                continue;
            }
            String remoteId = json.optString("remoteId", "");
            String classRemoteId = json.optString("classRemoteId", "");
            String studentNo = json.optString("studentNo", "");
            String name = json.optString("name", "");
            if (remoteId.isEmpty() || classRemoteId.isEmpty() || studentNo.isEmpty()) {
                continue;
            }
            SchoolClass schoolClass = db.classDao().byRemoteId(classRemoteId);
            if (schoolClass == null || schoolClass.deleted) {
                continue;
            }
            AppDatabase classDb = classStore.open(schoolClass.id);
            Student existing = classDb.studentDao().byRemoteId(remoteId);
            if (existing == null) {
                existing = classDb.studentDao().findByNo(schoolClass.id, studentNo);
            }
            if (existing == null) {
                Student created = Student.create(schoolClass.id, studentNo,
                        name.isEmpty() ? studentNo : name, json.optInt("seatNo", 0),
                        System.currentTimeMillis());
                created.remoteId = remoteId;
                created.deleted = json.optBoolean("deleted", false);
                created.updatedAt = json.optLong("updatedAt", created.createdAt);
                created.syncedAt = System.currentTimeMillis();
                classDb.studentDao().insertIgnore(created);
            } else {
                existing.remoteId = remoteId;
                existing.studentNo = studentNo;
                if (json.has("name") && !name.isEmpty()) {
                    existing.name = name;
                }
                existing.deleted = json.optBoolean("deleted", existing.deleted);
                existing.updatedAt = json.optLong("updatedAt", existing.updatedAt);
                existing.syncedAt = System.currentTimeMillis();
                classDb.studentDao().update(existing);
            }
            count++;
        }
        return count;
    }

    private int applyHomeworks(JSONArray array) {
        if (array == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json == null) {
                continue;
            }
            String remoteId = json.optString("remoteId", "");
            String classRemoteId = json.optString("classRemoteId", "");
            String title = json.optString("title", "");
            if (remoteId.isEmpty() || classRemoteId.isEmpty() || title.isEmpty()) {
                continue;
            }
            SchoolClass schoolClass = db.classDao().byRemoteId(classRemoteId);
            if (schoolClass == null || schoolClass.deleted) {
                continue;
            }
            AppDatabase classDb = classStore.open(schoolClass.id);
            Homework existing = classDb.homeworkDao().byRemoteId(remoteId);
            if (existing == null) {
                Homework created = Homework.create(schoolClass.id, title,
                        json.optString("subject", null), json.optLong("dueAt", 0L),
                        System.currentTimeMillis());
                created.remoteId = remoteId;
                created.deleted = json.optBoolean("deleted", false);
                created.updatedAt = json.optLong("updatedAt", created.createdAt);
                created.syncedAt = System.currentTimeMillis();
                classDb.homeworkDao().insert(created);
            } else {
                existing.remoteId = remoteId;
                existing.title = title;
                existing.subject = json.optString("subject", existing.subject);
                existing.dueAt = json.optLong("dueAt", existing.dueAt);
                existing.deleted = json.optBoolean("deleted", existing.deleted);
                existing.updatedAt = json.optLong("updatedAt", existing.updatedAt);
                existing.syncedAt = System.currentTimeMillis();
                classDb.homeworkDao().update(existing);
            }
            count++;
        }
        return count;
    }

    private int applySubmissions(JSONArray array) {
        if (array == null) {
            return 0;
        }
        Map<String, HomeworkRef> homeworksByRemoteId = new HashMap<>();
        Map<String, StudentRef> studentsByRemoteId = new HashMap<>();
        for (SchoolClass schoolClass : db.classDao().list()) {
            if (!classStore.exists(schoolClass.id)) {
                continue;
            }
            AppDatabase classDb = classStore.open(schoolClass.id);
            for (Homework homework : classDb.homeworkDao().all()) {
                if (homework.remoteId != null && !homework.remoteId.isEmpty()) {
                    homeworksByRemoteId.put(homework.remoteId, new HomeworkRef(classDb, homework));
                }
            }
            for (Student student : classDb.studentDao().all()) {
                if (student.remoteId != null && !student.remoteId.isEmpty()) {
                    studentsByRemoteId.put(student.remoteId, new StudentRef(classDb, student));
                }
            }
        }
        int count = 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json == null) {
                continue;
            }
            HomeworkRef homeworkRef = homeworksByRemoteId.get(
                    json.optString("homeworkRemoteId", ""));
            StudentRef studentRef = studentsByRemoteId.get(
                    json.optString("studentRemoteId", ""));
            if (homeworkRef == null || studentRef == null
                    || homeworkRef.classDb != studentRef.classDb) {
                continue;
            }
            Submission submission = Submission.create(homeworkRef.homework.id,
                    studentRef.student.id, json.optString("qrPayload", null),
                    json.optString("deviceName", ""),
                    json.optLong("scannedAt", System.currentTimeMillis()));
            // 补交标记不上行，跨设备拉回来按「按时交」显示
            submission.synced = true;
            homeworkRef.classDb.submissionDao().insert(submission);
            count++;
        }
        return count;
    }

    // ------------------------------------------------------------------ 工具

    private String clientId(long localId) {
        return prefs.getDeviceId() + ":" + localId;
    }

    private long localIdFromClientId(String clientId) {
        int index = clientId.lastIndexOf(':');
        if (index < 0) {
            return -1;
        }
        try {
            return Long.parseLong(clientId.substring(index + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static List<String> keys(JSONObject object) {
        List<String> result = new ArrayList<>();
        java.util.Iterator<String> iterator = object.keys();
        while (iterator.hasNext()) {
            result.add(iterator.next());
        }
        return result;
    }

    private static void putIfPresent(JSONObject json, String key, String value)
            throws JSONException {
        if (value != null) {
            json.put(key, value);
        }
    }

    private static long parseFirst(String payload) {
        if (payload == null) {
            return -1;
        }
        int index = payload.indexOf(':');
        if (index <= 0) {
            return -1;
        }
        try {
            return Long.parseLong(payload.substring(0, index));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private static long parseSecond(String payload) {
        if (payload == null) {
            return -1;
        }
        int index = payload.indexOf(':');
        if (index < 0 || index == payload.length() - 1) {
            return -1;
        }
        try {
            return Long.parseLong(payload.substring(index + 1));
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /** 供界面显示待同步条数。 */
    public void pendingCount(Callback<Integer> callback) {
        executors.disk(() -> {
            int count = repository.pendingOutboxCountBlocking();
            executors.main(() -> callback.onSuccess(count));
        });
    }

    public Map<String, Integer> debugOutboxCounts() {
        Map<String, Integer> map = new HashMap<>();
        String[] types = {OutboxEntry.TYPE_CLASS, OutboxEntry.TYPE_STUDENT,
                OutboxEntry.TYPE_HOMEWORK, OutboxEntry.TYPE_SUBMISSION};
        for (String type : types) {
            map.put(type, 0);
        }
        map.put(OutboxEntry.TYPE_CLASS, db.outboxDao().countByType(OutboxEntry.TYPE_CLASS));
        for (SchoolClass schoolClass : db.classDao().listAll()) {
            if (!classStore.exists(schoolClass.id)) {
                continue;
            }
            AppDatabase classDb = classStore.open(schoolClass.id);
            for (String type : types) {
                map.put(type, map.get(type) + classDb.outboxDao().countByType(type));
            }
        }
        return map;
    }
}
