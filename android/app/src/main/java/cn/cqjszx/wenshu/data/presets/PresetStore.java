package cn.cqjszx.wenshu.data.presets;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/**
 * 学科 / 作业名称的独立小库，按登录手机号隔离。
 *
 * <p>数据量很小，用独立 SQLite 而不是塞进 Room 的业务库，方便单独清理与上云。
 */
public final class PresetStore extends SQLiteOpenHelper {

    private static final String DB_NAME = "wenshu_presets.db";
    private static final int VERSION = 1;

    public static final String[] DEFAULT_SUBJECTS = {
            "数学", "语文", "英语", "物理", "化学", "生物", "历史", "政治", "地理"
    };

    public PresetStore(Context context) {
        super(context.getApplicationContext(), DB_NAME, null, VERSION);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE subjects ("
                + "account TEXT NOT NULL, name TEXT NOT NULL, updated_at INTEGER NOT NULL,"
                + " PRIMARY KEY(account, name))");
        db.execSQL("CREATE TABLE homework_names ("
                + "account TEXT NOT NULL, name TEXT NOT NULL, updated_at INTEGER NOT NULL,"
                + " PRIMARY KEY(account, name))");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        // 只存少量预设，升级时保留数据，结构变化再迁移
    }

    public void ensureSeeded(String account) {
        if (count("subjects", account) > 0) {
            return;
        }
        for (String subject : DEFAULT_SUBJECTS) {
            addSubject(account, subject);
        }
    }

    public List<String> subjects(String account) {
        return list("subjects", account);
    }

    public List<String> homeworkNames(String account) {
        return list("homework_names", account);
    }

    public void addSubject(String account, String name) {
        add("subjects", account, name);
    }

    public void addHomeworkName(String account, String name) {
        add("homework_names", account, name);
    }

    private void add(String table, String account, String name) {
        String value = name == null ? "" : name.trim();
        if (value.isEmpty()) {
            return;
        }
        ContentValues values = new ContentValues();
        values.put("account", account);
        values.put("name", value);
        values.put("updated_at", System.currentTimeMillis());
        getWritableDatabase().insertWithOnConflict(table, null, values,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    private List<String> list(String table, String account) {
        List<String> result = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(table,
                new String[]{"name"}, "account = ?", new String[]{account},
                null, null, "updated_at DESC")) {
            while (cursor.moveToNext()) {
                result.add(cursor.getString(0));
            }
        }
        return result;
    }

    private int count(String table, String account) {
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT COUNT(*) FROM " + table + " WHERE account = ?",
                new String[]{account})) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        }
    }
}
