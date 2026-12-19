package cn.cqjszx.wenshu.data.db;

import android.content.Context;

import androidx.room.Database;
import androidx.room.Room;
import androidx.room.RoomDatabase;
import androidx.room.migration.Migration;
import androidx.sqlite.db.SupportSQLiteDatabase;

import cn.cqjszx.wenshu.data.dao.ClassDao;
import cn.cqjszx.wenshu.data.dao.HomeworkDao;
import cn.cqjszx.wenshu.data.dao.OutboxDao;
import cn.cqjszx.wenshu.data.dao.StudentDao;
import cn.cqjszx.wenshu.data.dao.SubmissionDao;
import cn.cqjszx.wenshu.data.entity.Homework;
import cn.cqjszx.wenshu.data.entity.OutboxEntry;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.Submission;

@Database(
        entities = {
                SchoolClass.class,
                Student.class,
                Homework.class,
                Submission.class,
                OutboxEntry.class
        },
        version = 3,
        exportSchema = false)
public abstract class AppDatabase extends RoomDatabase {

    private static final String DB_NAME = "wenshu.db";

    static final Migration MIGRATION_1_2 = new Migration(1, 2) {
        @Override
        public void migrate(SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE homeworks ADD COLUMN pages INTEGER NOT NULL DEFAULT 1");
        }
    };

    /** 作业项分组 + 每日列备注 + 补交状态。 */
    static final Migration MIGRATION_2_3 = new Migration(2, 3) {
        @Override
        public void migrate(SupportSQLiteDatabase database) {
            database.execSQL("ALTER TABLE homeworks ADD COLUMN note TEXT");
            database.execSQL(
                    "ALTER TABLE submissions ADD COLUMN status INTEGER NOT NULL DEFAULT 0");
        }
    };

    private static volatile AppDatabase instance;

    public abstract ClassDao classDao();

    public abstract StudentDao studentDao();

    public abstract HomeworkDao homeworkDao();

    public abstract SubmissionDao submissionDao();

    public abstract OutboxDao outboxDao();

    public static AppDatabase get(Context context) {
        if (instance == null) {
            synchronized (AppDatabase.class) {
                if (instance == null) {
                    instance = Room.databaseBuilder(
                                    context.getApplicationContext(), AppDatabase.class, DB_NAME)
                            .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                            .build();
                }
            }
        }
        return instance;
    }
}
