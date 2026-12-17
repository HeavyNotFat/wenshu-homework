package cn.cqjszx.wenshu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import cn.cqjszx.wenshu.crypto.ClassQrCode;
import cn.cqjszx.wenshu.crypto.InvalidQrException;
import cn.cqjszx.wenshu.crypto.QrCrypto;
import cn.cqjszx.wenshu.data.db.AppDatabase;
import cn.cqjszx.wenshu.data.db.ClassDatabaseStore;
import cn.cqjszx.wenshu.data.entity.Homework;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.scan.ScanProcessor;
import cn.cqjszx.wenshu.util.AppExecutors;

/**
 * 扫码链路的端到端校验：加密载荷 → 解密 → 匹配学生 → 落库 → 去重。
 *
 * <p>相机与 ML Kit 无法在模拟器里可靠驱动，所以这里直接从「识别出二维码原文」之后开始，
 * 覆盖解密、查库、幂等与错误分类；相机部分靠手工截图验证。
 */
@RunWith(AndroidJUnit4.class)
public class ScanFlowTest {

    private AppDatabase database;
    private ClassDatabaseStore classStore;
    private AppDatabase classDb;
    private AppRepository repository;
    private ScanProcessor processor;
    private QrCrypto crypto;
    private long homeworkId;
    private long classId;
    private SchoolClass schoolClass;
    private Student firstStudent;
    private Student secondStudent;

    @Before
    public void setUp() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase.class)
                .allowMainThreadQueries()
                .build();
        final Map<Long, AppDatabase> classDbs = new HashMap<>();
        classStore = new ClassDatabaseStore(database, new ClassDatabaseStore.Factory() {
            @Override
            public AppDatabase open(long id) {
                return classDbs.computeIfAbsent(id, key ->
                        Room.inMemoryDatabaseBuilder(context, AppDatabase.class)
                                .allowMainThreadQueries()
                                .build());
            }

            @Override
            public void delete(long id) {
                AppDatabase db = classDbs.remove(id);
                if (db != null) {
                    db.close();
                }
            }

            @Override
            public boolean exists(long id) {
                return classDbs.containsKey(id);
            }
        });
        AppExecutors executors = new AppExecutors();
        repository = new AppRepository(database, classStore, new AppPrefs(context), executors);
        crypto = new QrCrypto("", "CQJSZX");

        long now = System.currentTimeMillis();
        schoolClass = SchoolClass.create("测试班", null, now);
        classId = database.classDao().insert(schoolClass);
        schoolClass.id = classId;
        classDb = classStore.open(classId);
        firstStudent = Student.create(classId, "001", "张三", 1, now);
        secondStudent = Student.create(classId, "002", "李四", 2, now);
        classDb.studentDao().insertIgnore(firstStudent);
        classDb.studentDao().insertIgnore(secondStudent);
        homeworkId = classDb.homeworkDao().insert(
                Homework.create(classId, "测试作业", "数学", 0L, now));

        processor = new ScanProcessor(crypto, repository, homeworkId, classId);
        assertTrue(homeworkId > 0);
    }

    @After
    public void tearDown() {
        classStore.closeAll();
        database.close();
    }

    /** 记录回调结果，便于断言。 */
    private static final class Recorder implements ScanProcessor.Listener {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicInteger recorded = new AtomicInteger();
        final AtomicInteger duplicates = new AtomicInteger();
        final AtomicInteger unknown = new AtomicInteger();
        final AtomicInteger invalid = new AtomicInteger();
        final AtomicInteger ignored = new AtomicInteger();
        final AtomicInteger otherClass = new AtomicInteger();
        final AtomicReference<String> lastError = new AtomicReference<>();
        final AtomicReference<String> otherClassName = new AtomicReference<>();
        final AtomicReference<Student> lastStudent = new AtomicReference<>();

        @Override
        public void onRecorded(Student student) {
            recorded.incrementAndGet();
            lastStudent.set(student);
            latch.countDown();
        }

        @Override
        public void onAlreadyRecorded(Student student) {
            duplicates.incrementAndGet();
            lastStudent.set(student);
            latch.countDown();
        }

        @Override
        public void onUnknownStudent(String studentNo) {
            unknown.incrementAndGet();
            lastError.set(studentNo);
            latch.countDown();
        }

        @Override
        public void onInvalidQr(InvalidQrException error) {
            invalid.incrementAndGet();
            lastError.set(error.getReason().name());
            latch.countDown();
        }

        @Override
        public void onOtherClass(String className, String studentNo) {
            otherClass.incrementAndGet();
            otherClassName.set(className);
            lastError.set(studentNo);
            latch.countDown();
        }

        @Override
        public void onIgnored() {
            ignored.incrementAndGet();
            latch.countDown();
        }

        boolean await() throws InterruptedException {
            return latch.await(5, TimeUnit.SECONDS);
        }
    }

    private static String state(Recorder recorder) {
        return "recorded=" + recorder.recorded.get()
                + " duplicate=" + recorder.duplicates.get()
                + " unknown=" + recorder.unknown.get()
                + " invalid=" + recorder.invalid.get()
                + " otherClass=" + recorder.otherClass.get()
                + " ignored=" + recorder.ignored.get()
                + " error=" + recorder.lastError.get();
    }

    @Test
    public void validPayloadRecordsSubmission() throws Exception {
        String payload = crypto.encrypt("001", System.currentTimeMillis() / 1000);
        assertNotNull("自检：同一实例应能解密自己生成的载荷", crypto.decrypt(payload));
        Recorder recorder = new Recorder();
        processor.handle(payload, recorder);
        assertTrue("回调超时", recorder.await());
        assertEquals(state(recorder), 1, recorder.recorded.get());
        assertEquals("张三", recorder.lastStudent.get().name);
        assertNotNull(classDb.submissionDao().find(homeworkId,
                classDb.studentDao().findByNo(classId, "001").id));
        assertEquals(1, classDb.submissionDao().countForHomework(homeworkId));
    }

    @Test
    public void classBoundPayloadRecordsSubmission() throws Exception {
        String payload = crypto.encryptForClass("002", ClassQrCode.current(schoolClass));
        Recorder recorder = new Recorder();
        processor.handle(payload, recorder);
        assertTrue(recorder.await());
        assertEquals(state(recorder), 1, recorder.recorded.get());
        assertEquals("李四", recorder.lastStudent.get().name);
    }

    @Test
    public void samePayloadIsIgnoredByDedupWindow() throws Exception {
        String payload = crypto.encrypt("001", System.currentTimeMillis() / 1000);
        Recorder first = new Recorder();
        processor.handle(payload, first);
        assertTrue(first.await());
        assertEquals(1, first.recorded.get());

        Recorder second = new Recorder();
        processor.handle(payload, second);
        assertTrue(second.await());
        assertEquals("重复帧应静默忽略", 1, second.ignored.get());
        assertEquals(1, classDb.submissionDao().countForHomework(homeworkId));
    }

    @Test
    public void differentTimestampSameStudentIsAlreadyRecorded() throws Exception {
        Recorder first = new Recorder();
        processor.handle(crypto.encrypt("002", 1_700_000_000L), first);
        assertTrue(first.await());
        assertEquals(1, first.recorded.get());

        Recorder second = new Recorder();
        processor.handle(crypto.encrypt("002", 1_700_000_100L), second);
        assertTrue(second.await());
        assertEquals(1, second.duplicates.get());
        assertEquals(1, classDb.submissionDao().countForHomework(homeworkId));
    }

    @Test
    public void plainTextQrIsRejected() throws Exception {
        Recorder recorder = new Recorder();
        processor.handle("001", recorder);
        assertTrue(recorder.await());
        assertEquals(1, recorder.invalid.get());
        assertEquals(0, classDb.submissionDao().countForHomework(homeworkId));
    }

    @Test
    public void forgedPayloadWithOtherSecretIsRejected() throws Exception {
        QrCrypto attacker = new QrCrypto("attacker-secret", "CQJSZX");
        String forged = attacker.encrypt("001", System.currentTimeMillis() / 1000);
        Recorder recorder = new Recorder();
        processor.handle(forged, recorder);
        assertTrue(recorder.await());
        assertEquals(1, recorder.invalid.get());
        assertEquals("AUTH_FAILED", recorder.lastError.get());
    }

    @Test
    public void unknownStudentIsReportedWithoutWriting() throws Exception {
        Recorder recorder = new Recorder();
        processor.handle(crypto.encrypt("999", System.currentTimeMillis() / 1000), recorder);
        assertTrue(recorder.await());
        assertEquals(1, recorder.unknown.get());
        assertEquals("999", recorder.lastError.get());
        assertEquals(0, classDb.submissionDao().countForHomework(homeworkId));
    }

    @Test
    public void qrFromOtherClassIsRejectedWithoutWriting() throws Exception {
        long now = System.currentTimeMillis();
        SchoolClass otherClass = SchoolClass.create("另一个班", null, now);
        otherClass.id = database.classDao().insert(otherClass);
        AppDatabase otherDb = classStore.open(otherClass.id);
        otherDb.studentDao().insertIgnore(Student.create(otherClass.id, "001", "王五", 1, now));
        long otherHomeworkId = otherDb.homeworkDao().insert(
                Homework.create(otherClass.id, "测试作业", "数学", 0L, now));
        ScanProcessor otherProcessor = new ScanProcessor(crypto, repository, otherHomeworkId,
                otherClass.id);
        String payload = crypto.encryptForClass("001",
                ClassQrCode.current(schoolClass));
        Recorder recorder = new Recorder();
        otherProcessor.handle(payload, recorder);
        assertTrue(recorder.await());
        assertEquals(state(recorder), 1, recorder.otherClass.get());
        assertEquals("测试班", recorder.otherClassName.get());
        assertEquals(0, otherDb.submissionDao().countForHomework(otherHomeworkId));
        assertEquals(2, classDb.studentDao().countByClass(classId));
    }

    @Test
    public void legacyQrFromOtherClassIsDetectedByStudentNo() throws Exception {
        long now = System.currentTimeMillis();
        SchoolClass otherClass = SchoolClass.create("另一个班", null, now);
        otherClass.id = database.classDao().insert(otherClass);
        AppDatabase otherDb = classStore.open(otherClass.id);
        long otherHomeworkId = otherDb.homeworkDao().insert(
                Homework.create(otherClass.id, "测试作业", "数学", 0L, now));
        ScanProcessor otherProcessor = new ScanProcessor(crypto, repository, otherHomeworkId,
                otherClass.id);
        // 旧版码没有班级标识，000 不在另一个班，但在测试班存在
        String payload = crypto.encrypt("001", now / 1000);
        Recorder recorder = new Recorder();
        otherProcessor.handle(payload, recorder);
        assertTrue(recorder.await());
        assertEquals(state(recorder), 1, recorder.otherClass.get());
        assertEquals("测试班", recorder.otherClassName.get());
        assertEquals(0, otherDb.submissionDao().countForHomework(otherHomeworkId));
    }

    @Test
    public void unsubmittedListShrinksAfterEachScan() throws Exception {
        List<Student> before = classDb.submissionDao().listUnsubmitted(homeworkId, classId);
        assertEquals(2, before.size());

        Recorder recorder = new Recorder();
        processor.handle(crypto.encrypt("002", System.currentTimeMillis() / 1000), recorder);
        assertTrue(recorder.await());

        List<Student> after = classDb.submissionDao().listUnsubmitted(homeworkId, classId);
        assertEquals(1, after.size());
        assertEquals("001", after.get(0).studentNo);
    }
}
