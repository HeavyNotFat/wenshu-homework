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
import java.util.concurrent.atomic.AtomicReference;

import cn.cqjszx.wenshu.data.db.AppDatabase;
import cn.cqjszx.wenshu.data.db.ClassDatabaseStore;
import cn.cqjszx.wenshu.data.entity.ClassSummary;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.util.AppExecutors;
import cn.cqjszx.wenshu.util.Callback;

/** 仓库路由：两个班各自建库，学生和作业不会混到对方库里。 */
@RunWith(AndroidJUnit4.class)
public class AppRepositoryIsolationTest {

    private interface Async<T> {
        void run(Callback<T> callback);
    }

    private AppDatabase mainDb;
    private ClassDatabaseStore classStore;
    private AppRepository repository;

    @Before
    public void setUp() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        mainDb = Room.inMemoryDatabaseBuilder(context, AppDatabase.class)
                .allowMainThreadQueries()
                .build();
        final Map<Long, AppDatabase> classDbs = new HashMap<>();
        classStore = new ClassDatabaseStore(mainDb, new ClassDatabaseStore.Factory() {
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
        repository = new AppRepository(mainDb, classStore,
                new AppPrefs(context, "wenshu_repo_isolation_test"), new AppExecutors());
    }

    @After
    public void tearDown() {
        classStore.closeAll();
        mainDb.close();
    }

    private static <T> T await(Async<T> async) throws Exception {
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<Throwable> failure = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);
        async.run(new Callback<T>() {
            @Override
            public void onSuccess(T value) {
                result.set(value);
                latch.countDown();
            }

            @Override
            public void onError(Throwable error) {
                failure.set(error);
                latch.countDown();
            }
        });
        assertTrue("回调超时", latch.await(10, TimeUnit.SECONDS));
        if (failure.get() != null) {
            throw new AssertionError(failure.get());
        }
        return result.get();
    }

    @Test
    public void repositoryRoutesDataIntoPerClassDatabases() throws Exception {
        long firstClass = await(callback -> repository.createClass("甲班", null, callback));
        long secondClass = await(callback -> repository.createClass("乙班", null, callback));
        await((Async<Long>) callback -> repository.addStudent(firstClass, "01", "张三",
                callback));
        await((Async<Long>) callback -> repository.addStudent(secondClass, "01", "李四",
                callback));
        await((Async<Long>) callback -> repository.createHomeworkItem(firstClass, "数学",
                "数学", null, callback));
        await((Async<Long>) callback -> repository.createHomeworkItem(secondClass, "语文",
                "语文", null, callback));

        AppDatabase firstDb = classStore.open(firstClass);
        AppDatabase secondDb = classStore.open(secondClass);
        List<Student> firstStudents = firstDb.studentDao().listByClass(firstClass);
        List<Student> secondStudents = secondDb.studentDao().listByClass(secondClass);
        assertEquals(1, firstStudents.size());
        assertEquals("张三", firstStudents.get(0).name);
        assertEquals(1, secondStudents.size());
        assertEquals("李四", secondStudents.get(0).name);
        assertEquals(1, firstDb.homeworkDao().countActive(firstClass));
        assertEquals(1, secondDb.homeworkDao().countActive(secondClass));
        assertTrue("未同步班级的班级级发件箱留在主库",
                mainDb.outboxDao().countByType(cn.cqjszx.wenshu.data.entity.OutboxEntry.TYPE_CLASS)
                        == 2);
        assertNotNull(firstDb.classDao().byId(firstClass));
        assertNotNull(secondDb.classDao().byId(secondClass));

        List<ClassSummary> summaries = await(repository::listClassSummaries);
        assertEquals(2, summaries.size());
        for (ClassSummary summary : summaries) {
            assertEquals(1, summary.studentCount);
            assertEquals(1, summary.homeworkCount);
        }

        await((Async<Void>) callback -> repository.deleteClass(firstClass, callback));
        assertTrue("删除班级应连同班级库一起删除", !classStore.exists(firstClass));
        List<ClassSummary> afterDelete = await(repository::listClassSummaries);
        assertEquals(1, afterDelete.size());
        assertEquals("乙班", afterDelete.get(0).name);
        assertEquals(1, classStore.open(secondClass).studentDao().all().size());
    }
}
