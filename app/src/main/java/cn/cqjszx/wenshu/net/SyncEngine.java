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
 * <p>合并策略按业务主键匹配：班级按名称、学生按 (班级, 学号)、作业按 (班级, 标题)，
 * 因此首次同步不会把同一批数据重复插入。
 */
public class SyncEngine {

    public static final class SyncResult {
        public int uploaded;
        public int downloaded;
    }

    private static final int PUSH_BATCH = 300;

    private final AppRepository repository;
    private final AppDatabase db;
    private final AppPrefs prefs;
    private final AppExecutors executors;

    private volatile boolean running;

    public SyncEngine(AppRepository repository, AppDatabase db, AppPrefs prefs,
                      AppExecutors executors) {
        this.repository = repository;
        this.db = db;
        this.prefs = prefs;
        this.executors = executors;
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
        repairOutbox();
        int totalPushed = 0;
        for (int round = 0; round < 5; round++) {
            List<OutboxEntry> entries = db.outboxDao().head(PUSH_BATCH);
            if (entries.isEmpty()) {
                break;
            }
            Map<String, List<OutboxEntry>> grouped = groupByType(entries);
            JSONObject changes = new JSONObject();
            List<OutboxEntry> sent = new ArrayList<>();

            buildClasses(changes, grouped.get(OutboxEntry.TYPE_CLASS), sent);
            buildStudents(changes, grouped.get(OutboxEntry.TYPE_STUDENT), sent);
            buildHomeworks(changes, grouped.get(OutboxEntry.TYPE_HOMEWORK), sent);
            buildSubmissions(changes, grouped.get(OutboxEntry.TYPE_SUBMISSION), sent);

            if (sent.isEmpty()) {
                break;
            }
            JSONObject response = client.push(changes);
            applyRemoteIds(response.optJSONObject("ids"));
            for (OutboxEntry entry : sent) {
                db.outboxDao().delete(entry.id);
            }
            markEntitiesSynced(sent);
            totalPushed += sent.size();
            if (sent.size() < entries.size()) {
                // 有依赖尚未满足的条目，下一轮再试
                continue;
            }
            if (db.outboxDao().count() == 0) {
                break;
            }
        }
        return totalPushed;
    }

    /**
     * 补发件箱：历史上由导入/迁移或旧版本写入、但没有进发件箱的记录，在这里补齐。
     * 否则收缴记录会永远卡在「父级没有 remoteId」的分支上，同步看起来成功却什么都没上传。
     */
    private void repairOutbox() {
        long now = System.currentTimeMillis();
        for (SchoolClass schoolClass : db.classDao().missingRemoteId()) {
            db.outboxDao().insert(OutboxEntry.create(OutboxEntry.TYPE_CLASS, schoolClass.id,
                    "upsert", null, now));
        }
        for (Student student : db.studentDao().missingRemoteId()) {
            db.outboxDao().insert(OutboxEntry.create(OutboxEntry.TYPE_STUDENT, student.id,
                    "upsert", String.valueOf(student.classId), now));
        }
        for (Homework homework : db.homeworkDao().missingRemoteId()) {
            db.outboxDao().insert(OutboxEntry.create(OutboxEntry.TYPE_HOMEWORK, homework.id,
                    "upsert", String.valueOf(homework.classId), now));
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

    private void buildStudents(JSONObject changes, List<OutboxEntry> entries,
                               List<OutboxEntry> sent) throws JSONException {
        if (entries == null) {
            return;
        }
        JSONArray array = new JSONArray();
        for (OutboxEntry entry : entries) {
            Student student = db.studentDao().byId(entry.localId);
            if (student == null) {
                sent.add(entry);
                continue;
            }
            SchoolClass schoolClass = db.classDao().byId(student.classId);
            if (schoolClass == null || schoolClass.remoteId == null) {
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

    private void buildHomeworks(JSONObject changes, List<OutboxEntry> entries,
                                List<OutboxEntry> sent) throws JSONException {
        if (entries == null) {
            return;
        }
        JSONArray array = new JSONArray();
        for (OutboxEntry entry : entries) {
            Homework homework = db.homeworkDao().byId(entry.localId);
            if (homework == null) {
                sent.add(entry);
                continue;
            }
            SchoolClass schoolClass = db.classDao().byId(homework.classId);
            if (schoolClass == null || schoolClass.remoteId == null) {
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

    private void buildSubmissions(JSONObject changes, List<OutboxEntry> entries,
                                  List<OutboxEntry> sent) throws JSONException {
        if (entries == null) {
            return;
        }
        JSONArray array = new JSONArray();
        for (OutboxEntry entry : entries) {
            long homeworkId = parseFirst(entry.payload);
            long studentId = parseSecond(entry.payload);
            Homework homework = db.homeworkDao().byId(homeworkId);
            Student student = db.studentDao().byId(studentId);
            if (homework == null || student == null) {
                sent.add(entry);
                continue;
            }
            SchoolClass schoolClass = db.classDao().byId(homework.classId);
            if (homework.remoteId == null || student.remoteId == null
                    || schoolClass == null || schoolClass.remoteId == null) {
                continue;
            }
            Submission submission = db.submissionDao().find(homeworkId, studentId);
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

    private void applyRemoteIds(JSONObject ids) {
        if (ids == null) {
            return;
        }
        applyClassIds(ids.optJSONObject("classes"));
        applyStudentIds(ids.optJSONObject("students"));
        applyHomeworkIds(ids.optJSONObject("homeworks"));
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
            }
        }
    }

    private void applyStudentIds(JSONObject map) {
        if (map == null) {
            return;
        }
        for (String localKey : keys(map)) {
            long localId = localIdFromClientId(localKey);
            Student student = db.studentDao().byId(localId);
            if (student != null) {
                student.remoteId = map.optString(localKey, null);
                student.syncedAt = System.currentTimeMillis();
                db.studentDao().update(student);
            }
        }
    }

    private void applyHomeworkIds(JSONObject map) {
        if (map == null) {
            return;
        }
        for (String localKey : keys(map)) {
            long localId = localIdFromClientId(localKey);
            Homework homework = db.homeworkDao().byId(localId);
            if (homework != null) {
                homework.remoteId = map.optString(localKey, null);
                homework.syncedAt = System.currentTimeMillis();
                db.homeworkDao().update(homework);
            }
        }
    }

    private void markEntitiesSynced(List<OutboxEntry> sent) {
        long now = System.currentTimeMillis();
        for (OutboxEntry entry : sent) {
            switch (entry.entityType) {
                case OutboxEntry.TYPE_SUBMISSION: {
                    long homeworkId = parseFirst(entry.payload);
                    long studentId = parseSecond(entry.payload);
                    db.submissionDao().markSynced(homeworkId, studentId);
                    break;
                }
                case OutboxEntry.TYPE_CLASS: {
                    SchoolClass schoolClass = db.classDao().byId(entry.localId);
                    if (schoolClass != null) {
                        schoolClass.syncedAt = now;
                        db.classDao().update(schoolClass);
                    }
                    break;
                }
                case OutboxEntry.TYPE_STUDENT: {
                    Student student = db.studentDao().byId(entry.localId);
                    if (student != null) {
                        student.syncedAt = now;
                        db.studentDao().update(student);
                    }
                    break;
                }
                case OutboxEntry.TYPE_HOMEWORK: {
                    Homework homework = db.homeworkDao().byId(entry.localId);
                    if (homework != null) {
                        homework.syncedAt = now;
                        db.homeworkDao().update(homework);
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
                db.classDao().insert(created);
            } else {
                existing.remoteId = remoteId;
                existing.name = name;
                existing.grade = json.optString("grade", existing.grade);
                existing.deleted = json.optBoolean("deleted", existing.deleted);
                existing.updatedAt = json.optLong("updatedAt", existing.updatedAt);
                existing.syncedAt = System.currentTimeMillis();
                db.classDao().update(existing);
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
            if (schoolClass == null) {
                continue;
            }
            Student existing = db.studentDao().byRemoteId(remoteId);
            if (existing == null) {
                existing = db.studentDao().findByNo(schoolClass.id, studentNo);
            }
            if (existing == null) {
                Student created = Student.create(schoolClass.id, studentNo,
                        name.isEmpty() ? studentNo : name, json.optInt("seatNo", 0),
                        System.currentTimeMillis());
                created.remoteId = remoteId;
                created.deleted = json.optBoolean("deleted", false);
                created.updatedAt = json.optLong("updatedAt", created.createdAt);
                created.syncedAt = System.currentTimeMillis();
                db.studentDao().insertIgnore(created);
            } else {
                existing.remoteId = remoteId;
                existing.studentNo = studentNo;
                if (json.has("name") && !name.isEmpty()) {
                    existing.name = name;
                }
                existing.deleted = json.optBoolean("deleted", existing.deleted);
                existing.updatedAt = json.optLong("updatedAt", existing.updatedAt);
                existing.syncedAt = System.currentTimeMillis();
                db.studentDao().update(existing);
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
            if (schoolClass == null) {
                continue;
            }
            Homework existing = db.homeworkDao().byRemoteId(remoteId);
            if (existing == null) {
                existing = db.homeworkDao().findUnsyncedByTitle(schoolClass.id, title);
            }
            if (existing == null) {
                Homework created = Homework.create(schoolClass.id, title,
                        json.optString("subject", null), json.optLong("dueAt", 0L),
                        System.currentTimeMillis());
                created.remoteId = remoteId;
                created.deleted = json.optBoolean("deleted", false);
                created.updatedAt = json.optLong("updatedAt", created.createdAt);
                created.syncedAt = System.currentTimeMillis();
                db.homeworkDao().insert(created);
            } else {
                existing.remoteId = remoteId;
                existing.title = title;
                existing.subject = json.optString("subject", existing.subject);
                existing.dueAt = json.optLong("dueAt", existing.dueAt);
                existing.deleted = json.optBoolean("deleted", existing.deleted);
                existing.updatedAt = json.optLong("updatedAt", existing.updatedAt);
                existing.syncedAt = System.currentTimeMillis();
                db.homeworkDao().update(existing);
            }
            count++;
        }
        return count;
    }

    private int applySubmissions(JSONArray array) {
        if (array == null) {
            return 0;
        }
        int count = 0;
        for (int i = 0; i < array.length(); i++) {
            JSONObject json = array.optJSONObject(i);
            if (json == null) {
                continue;
            }
            Homework homework = db.homeworkDao().byRemoteId(
                    json.optString("homeworkRemoteId", ""));
            Student student = db.studentDao().byRemoteId(
                    json.optString("studentRemoteId", ""));
            if (homework == null || student == null) {
                continue;
            }
            Submission submission = Submission.create(homework.id, student.id,
                    json.optString("qrPayload", null), json.optString("deviceName", ""),
                    json.optLong("scannedAt", System.currentTimeMillis()));
            submission.synced = true;
            db.submissionDao().insert(submission);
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
            int count = db.outboxDao().count();
            executors.main(() -> callback.onSuccess(count));
        });
    }

    public Map<String, Integer> debugOutboxCounts() {
        Map<String, Integer> map = new HashMap<>();
        map.put(OutboxEntry.TYPE_CLASS, db.outboxDao().countByType(OutboxEntry.TYPE_CLASS));
        map.put(OutboxEntry.TYPE_STUDENT, db.outboxDao().countByType(OutboxEntry.TYPE_STUDENT));
        map.put(OutboxEntry.TYPE_HOMEWORK, db.outboxDao().countByType(OutboxEntry.TYPE_HOMEWORK));
        map.put(OutboxEntry.TYPE_SUBMISSION,
                db.outboxDao().countByType(OutboxEntry.TYPE_SUBMISSION));
        return map;
    }
}
