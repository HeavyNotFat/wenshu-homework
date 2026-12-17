package cn.cqjszx.wenshu.data.db;

import android.content.Context;

import androidx.room.Room;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import cn.cqjszx.wenshu.data.entity.SchoolClass;

/**
 * 班级数据库管理：每个班级一个独立的 SQLite 文件，主库只保留班级列表。
 *
 * <p>班级库沿用 AppDatabase 的完整表结构，里面只有本班的学生、作业、收缴记录和同步发件箱；
 * 班级行也复制一份，用于满足外键和导出的联表查询。班级改名或拿到云端 remoteId 后同步更新。
 */
public final class ClassDatabaseStore {

    public interface Factory {
        AppDatabase open(long classId);

        void delete(long classId);

        boolean exists(long classId);
    }

    private static final String DB_PREFIX = "wenshu_class_";

    private final AppDatabase mainDb;
    private final Factory factory;
    private final Map<Long, AppDatabase> opened = new HashMap<>();
    private final Object lock = new Object();

    public ClassDatabaseStore(AppDatabase mainDb, Factory factory) {
        this.mainDb = mainDb;
        this.factory = factory;
    }

    public static ClassDatabaseStore forContext(Context context, AppDatabase mainDb) {
        final Context app = context.getApplicationContext();
        return new ClassDatabaseStore(mainDb, new Factory() {
            @Override
            public AppDatabase open(long classId) {
                return Room.databaseBuilder(app, AppDatabase.class, name(classId))
                        .addMigrations(AppDatabase.MIGRATION_1_2, AppDatabase.MIGRATION_2_3)
                        .build();
            }

            @Override
            public void delete(long classId) {
                app.deleteDatabase(name(classId));
            }

            @Override
            public boolean exists(long classId) {
                return app.getDatabasePath(name(classId)).exists();
            }
        });
    }

    public static String name(long classId) {
        return DB_PREFIX + classId + ".db";
    }

    /** 打开班级库；首次打开时把主库里的班级行补进班级库。 */
    public AppDatabase open(long classId) {
        AppDatabase classDb;
        synchronized (lock) {
            classDb = opened.get(classId);
            if (classDb == null || !classDb.isOpen()) {
                classDb = factory.open(classId);
                opened.put(classId, classDb);
            }
        }
        ensureClassRow(classDb, classId);
        return classDb;
    }

    public boolean exists(long classId) {
        synchronized (lock) {
            if (opened.containsKey(classId)) {
                return true;
            }
        }
        return factory.exists(classId);
    }

    /** 班级信息变化后同步班级库里的 classes 行；班级库不存在时不强行创建。 */
    public void updateClassRow(SchoolClass schoolClass) {
        if (schoolClass == null || !exists(schoolClass.id)) {
            return;
        }
        AppDatabase classDb = open(schoolClass.id);
        upsertClassRow(classDb, schoolClass);
    }

    public void delete(long classId) {
        AppDatabase classDb;
        synchronized (lock) {
            classDb = opened.remove(classId);
        }
        if (classDb != null && classDb.isOpen()) {
            classDb.close();
        }
        factory.delete(classId);
    }

    /** 关闭所有已打开的班级库（测试和进程收尾用）。 */
    public void closeAll() {
        List<AppDatabase> databases;
        synchronized (lock) {
            databases = new ArrayList<>(opened.values());
            opened.clear();
        }
        for (AppDatabase database : databases) {
            if (database.isOpen()) {
                database.close();
            }
        }
    }

    private void ensureClassRow(AppDatabase classDb, long classId) {
        SchoolClass schoolClass = mainDb.classDao().byId(classId);
        if (schoolClass != null) {
            upsertClassRow(classDb, schoolClass);
        }
    }

    private static void upsertClassRow(AppDatabase classDb, SchoolClass schoolClass) {
        SchoolClass existing = classDb.classDao().byId(schoolClass.id);
        if (existing == null) {
            classDb.classDao().insert(schoolClass);
        } else if (!sameClass(existing, schoolClass)) {
            classDb.classDao().update(schoolClass);
        }
    }

    private static boolean sameClass(SchoolClass left, SchoolClass right) {
        return left.id == right.id
                && eq(left.name, right.name)
                && eq(left.grade, right.grade)
                && eq(left.remoteId, right.remoteId)
                && left.deleted == right.deleted
                && left.createdAt == right.createdAt
                && left.updatedAt == right.updatedAt
                && left.syncedAt == right.syncedAt;
    }

    private static boolean eq(String left, String right) {
        return left == null ? right == null : left.equals(right);
    }
}
