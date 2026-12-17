package cn.cqjszx.wenshu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;

import androidx.room.Room;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import cn.cqjszx.wenshu.data.db.AppDatabase;
import cn.cqjszx.wenshu.data.db.ClassDatabaseMigrator;
import cn.cqjszx.wenshu.data.db.ClassDatabaseStore;
import cn.cqjszx.wenshu.data.entity.Homework;
import cn.cqjszx.wenshu.data.entity.OutboxEntry;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.Submission;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;

/** 旧版单库拆分为每班独立库：数据不串班、旧表清空、发件箱按班分流。 */
@RunWith(AndroidJUnit4.class)
public class ClassDatabaseIsolationTest {

    @Test
    public void splitsLegacyDatabaseIntoPerClassDatabases() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        AppDatabase mainDb = Room.inMemoryDatabaseBuilder(context, AppDatabase.class)
                .allowMainThreadQueries()
                .build();
        final Map<Long, AppDatabase> classDbs = new HashMap<>();
        ClassDatabaseStore store = new ClassDatabaseStore(mainDb,
                new ClassDatabaseStore.Factory() {
                    @Override
                    public AppDatabase open(long classId) {
                        return classDbs.computeIfAbsent(classId, key ->
                                Room.inMemoryDatabaseBuilder(context, AppDatabase.class)
                                        .allowMainThreadQueries()
                                        .build());
                    }

                    @Override
                    public void delete(long classId) {
                        AppDatabase db = classDbs.remove(classId);
                        if (db != null) {
                            db.close();
                        }
                    }

                    @Override
                    public boolean exists(long classId) {
                        return classDbs.containsKey(classId);
                    }
                });
        AppPrefs prefs = new AppPrefs(context, "wenshu_class_isolation_test");
        prefs.setClassDbSplitDone(false);
        try {
            long now = System.currentTimeMillis();
            SchoolClass firstClass = SchoolClass.create("甲班", null, now);
            firstClass.id = mainDb.classDao().insert(firstClass);
            SchoolClass secondClass = SchoolClass.create("乙班", null, now + 1);
            secondClass.id = mainDb.classDao().insert(secondClass);

            Student firstStudent = Student.create(firstClass.id, "01", "张三", 1, now);
            firstStudent.id = mainDb.studentDao().insertIgnore(firstStudent);
            Student secondStudent = Student.create(secondClass.id, "01", "李四", 1, now);
            secondStudent.id = mainDb.studentDao().insertIgnore(secondStudent);

            Homework firstHomework = Homework.create(firstClass.id, "数学", "数学", 0L, now);
            firstHomework.id = mainDb.homeworkDao().insert(firstHomework);
            Homework secondHomework = Homework.create(secondClass.id, "语文", "语文", 0L, now);
            secondHomework.id = mainDb.homeworkDao().insert(secondHomework);

            mainDb.submissionDao().insert(Submission.create(firstHomework.id, firstStudent.id,
                    "payload-a", "test", now));
            mainDb.submissionDao().insert(Submission.create(secondHomework.id, secondStudent.id,
                    "payload-b", "test", now));

            mainDb.outboxDao().insert(OutboxEntry.create(OutboxEntry.TYPE_CLASS,
                    firstClass.id, "upsert", null, now));
            mainDb.outboxDao().insert(OutboxEntry.create(OutboxEntry.TYPE_STUDENT,
                    firstStudent.id, "upsert", String.valueOf(firstClass.id), now));
            mainDb.outboxDao().insert(OutboxEntry.create(OutboxEntry.TYPE_SUBMISSION,
                    firstHomework.id * 1_000_003L + firstStudent.id, "upsert",
                    firstHomework.id + ":" + firstStudent.id, now));

            ClassDatabaseMigrator.runIfNeeded(mainDb, prefs, store);

            assertTrue(prefs.isClassDbSplitDone());
            assertEquals("主库只保留班级行", 2, mainDb.classDao().listAll().size());
            assertTrue("旧学生表应清空", mainDb.studentDao().all().isEmpty());
            assertTrue("旧作业表应清空", mainDb.homeworkDao().all().isEmpty());
            assertTrue("旧收缴表应清空", mainDb.submissionDao().all().isEmpty());
            List<OutboxEntry> mainOutbox = mainDb.outboxDao().all();
            assertEquals(1, mainOutbox.size());
            assertEquals(OutboxEntry.TYPE_CLASS, mainOutbox.get(0).entityType);

            AppDatabase firstDb = store.open(firstClass.id);
            AppDatabase secondDb = store.open(secondClass.id);
            assertEquals("甲班只能有甲班学生", 1, firstDb.studentDao().all().size());
            assertEquals("学生本地 ID 必须保持，发件箱才能对上",
                    firstStudent.id, firstDb.studentDao().all().get(0).id);
            assertEquals("张三", firstDb.studentDao().all().get(0).name);
            assertEquals("乙班只能有乙班学生", 1, secondDb.studentDao().all().size());
            assertEquals("李四", secondDb.studentDao().all().get(0).name);
            assertEquals(1, firstDb.homeworkDao().all().size());
            assertEquals(1, secondDb.homeworkDao().all().size());
            assertEquals(1, firstDb.submissionDao().all().size());
            assertEquals(1, secondDb.submissionDao().all().size());
            assertEquals("甲班关联数据只迁入甲班库",
                    "payload-a", firstDb.submissionDao().all().get(0).qrPayload);
            assertFalse(firstDb.outboxDao().all().isEmpty());
            boolean foundStudentOutbox = false;
            for (OutboxEntry entry : firstDb.outboxDao().all()) {
                if (OutboxEntry.TYPE_STUDENT.equals(entry.entityType)
                        && entry.localId == firstStudent.id) {
                    foundStudentOutbox = true;
                }
            }
            assertTrue("学生发件箱应指向迁移后的学生 ID", foundStudentOutbox);
            assertTrue("班级级发件箱不复制到班级库",
                    firstDb.outboxDao().countByType(OutboxEntry.TYPE_CLASS) == 0);
            assertNotNull(firstDb.classDao().byId(firstClass.id));
            assertNotNull(secondDb.classDao().byId(secondClass.id));
            // 第二次执行不应重复复制
            ClassDatabaseMigrator.runIfNeeded(mainDb, prefs, store);
            assertEquals(1, firstDb.studentDao().all().size());
            assertEquals(1, firstDb.submissionDao().all().size());
        } finally {
            store.closeAll();
            mainDb.close();
        }
    }
}
