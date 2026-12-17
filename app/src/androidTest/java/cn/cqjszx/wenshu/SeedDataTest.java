package cn.cqjszx.wenshu;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.os.Environment;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.util.List;

import cn.cqjszx.wenshu.data.db.AppDatabase;
import cn.cqjszx.wenshu.data.db.ClassDatabaseStore;
import cn.cqjszx.wenshu.data.entity.Homework;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.imports.ImportRow;
import cn.cqjszx.wenshu.data.imports.StudentFileParser;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.util.AppExecutors;

/**
 * 真机/模拟器上的端到端数据校验：Excel → Room → 收缴记录 → 未交名单。
 *
 * <p>测试前需要把名单文件推到应用外部目录：
 * {@code adb push 12班学生信息-清理.xlsx /sdcard/Android/data/<包名>/files/seed.xlsx}
 * 这样既不把学生隐私提交进仓库，又能用真实表格验证解析链路。
 */
@RunWith(AndroidJUnit4.class)
public class SeedDataTest {

    @Test
    public void importsRealClassListAndBuildsSubmissionStats() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File external = context.getExternalFilesDir(null);
        assertNotNull(external);
        File seed = new File(external, "seed.xlsx");
        assertTrue("缺少 seed.xlsx，请先 adb push 名单到 " + external, seed.exists());

        AppDatabase database = AppDatabase.get(context);
        database.clearAllTables();
        ClassDatabaseStore classStore = ClassDatabaseStore.forContext(context, database);
        AppRepository repository = new AppRepository(database, classStore,
                new AppPrefs(context), new AppExecutors());

        List<ImportRow> rows;
        try (InputStream inputStream = new FileInputStream(seed)) {
            rows = StudentFileParser.parse(inputStream, seed.getName()).rows;
        }
        // 名单文件会随学期更新，人数不写死，只校验导入结果与源文件一致
        int totalStudents = rows.size();
        assertTrue("真实名单不应为空", totalStudents > 0);

        long now = System.currentTimeMillis();
        SchoolClass schoolClass = SchoolClass.create("12班", "初二", now);
        long classId = database.classDao().insert(schoolClass);
        schoolClass.id = classId;
        AppDatabase classDb = classStore.open(classId);
        AppRepository.ImportResult importResult = repository.importStudentsBlocking(classId, rows);
        assertEquals(totalStudents, importResult.inserted);
        assertEquals(0, importResult.skipped);

        long homeworkId = classDb.homeworkDao().insert(
                Homework.create(classId, "数学练习册 P32", "数学", 0L, now));
        long secondHomeworkId = classDb.homeworkDao().insert(
                Homework.create(classId, "英语单词默写", "英语", 0L, now + 1000));

        List<Student> students = classDb.studentDao().listByClass(classId);
        assertEquals(totalStudents, students.size());
        int submitted = 0;
        for (int i = 0; i < students.size(); i++) {
            if (i < 55) {
                assertTrue(repository.markSubmittedBlocking(classId, homeworkId,
                        students.get(i).id, "seed-payload"));
                submitted++;
            }
            if (i < 30) {
                assertTrue(repository.markSubmittedBlocking(classId, secondHomeworkId,
                        students.get(i).id, "seed-payload"));
            }
        }
        assertEquals(55, submitted);

        HomeworkSummary summary = classDb.homeworkDao().summary(homeworkId);
        assertNotNull(summary);
        assertEquals(55, summary.submittedCount);
        assertEquals(totalStudents, summary.totalStudents);

        List<Student> unsubmitted = classDb.submissionDao()
                .listUnsubmitted(homeworkId, classId);
        assertEquals("未交人数 = 总人数 - 已交人数", totalStudents - 55, unsubmitted.size());
        List<Student> submittedStudents = classDb.submissionDao()
                .listSubmitted(homeworkId, classId);
        assertEquals(55, submittedStudents.size());

        assertEquals(1, database.classDao().list().size());
        assertEquals(totalStudents, classDb.studentDao().countByClass(classId));
        assertEquals(2, classDb.homeworkDao().countActive(classId));

        assertTrue("外部目录路径可直接用于手工核验",
                Environment.getExternalStorageDirectory() != null);
        String first = students.get(0).name;
        assertNotNull(first);
        assertTrue("学生姓名不应为空", first.length() > 0);
        classStore.closeAll();
    }
}
