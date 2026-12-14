package cn.cqjszx.wenshu.ui;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.entity.HomeworkStats;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.export.HomeworkStatsExporter;
import cn.cqjszx.wenshu.ui.widget.DropdownMenu;
import cn.cqjszx.wenshu.util.MediaStoreExport;

final class StatsExport {

    private StatsExport() {
    }

    static void promptAndExport(Activity activity, AppRepository repository,
                                List<HomeworkStats> items, String className,
                                long classId, String classLabel, View anchor) {
        List<HomeworkStats> available = new ArrayList<>();
        if (items != null) {
            for (HomeworkStats item : items) {
                if (item != null && !item.isEmpty()) {
                    available.add(item);
                }
            }
        }
        if (available.isEmpty()) {
            Toast.makeText(activity, R.string.homework_export_none, Toast.LENGTH_SHORT).show();
            return;
        }
        List<DropdownMenu.Item> scopes = new ArrayList<>();
        scopes.add(new DropdownMenu.Item(activity.getString(R.string.homework_export_all)));
        scopes.add(new DropdownMenu.Item(activity.getString(R.string.homework_export_month)));
        scopes.add(new DropdownMenu.Item(activity.getString(R.string.homework_export_student)));
        DropdownMenu.show(anchor, activity.getString(R.string.homework_export_scope), scopes,
                index -> {
                    if (index == 0) {
                        exportRange(activity, repository, available, className, classId,
                                classLabel, null, null, "");
                    } else if (index == 1) {
                        chooseMonth(activity, anchor, available, false, month -> exportRange(
                                activity, repository, available, className, classId, classLabel,
                                month, null, month == null ? "" : monthSuffix(month)));
                    } else {
                        chooseStudent(activity, anchor, available, student ->
                                chooseMonth(activity, anchor, available, true, month ->
                                        exportRange(activity, repository, available, className,
                                                classId, classLabel, month, student.id,
                                                joinSuffix(studentSuffix(student),
                                                        month == null ? ""
                                                                : monthSuffix(month)))));
                    }
                });
    }

    private interface MonthCallback {
        void onMonth(Integer month);
    }

    private interface StudentCallback {
        void onStudent(Student student);
    }

    private static void chooseMonth(Activity activity, View anchor, List<HomeworkStats> items,
                                    boolean allowAll, MonthCallback callback) {
        Map<Integer, String> months = months(items);
        List<Integer> keys = new ArrayList<>(months.keySet());
        if (keys.isEmpty() && !allowAll) {
            Toast.makeText(activity, R.string.homework_export_none, Toast.LENGTH_SHORT).show();
            return;
        }
        int offset = allowAll ? 1 : 0;
        List<DropdownMenu.Item> options = new ArrayList<>();
        if (allowAll) {
            options.add(new DropdownMenu.Item(
                    activity.getString(R.string.homework_export_all_months)));
        }
        for (Integer key : keys) {
            options.add(new DropdownMenu.Item(months.get(key)));
        }
        DropdownMenu.show(anchor, activity.getString(R.string.homework_export_pick_month),
                options, index -> callback.onMonth(index < offset ? null : keys.get(index - offset)));
    }

    private static void chooseStudent(Activity activity, View anchor, List<HomeworkStats> items,
                                      StudentCallback callback) {
        Map<Long, Student> students = new LinkedHashMap<>();
        for (HomeworkStats item : items) {
            for (Student student : item.students) {
                if (!students.containsKey(student.id)) {
                    students.put(student.id, student);
                }
            }
        }
        List<Student> list = new ArrayList<>(students.values());
        if (list.isEmpty()) {
            Toast.makeText(activity, R.string.homework_export_none, Toast.LENGTH_SHORT).show();
            return;
        }
        List<DropdownMenu.Item> options = new ArrayList<>();
        for (Student student : list) {
            String no = student.studentNo == null ? "" : student.studentNo.trim();
            String name = student.name == null ? "" : student.name.trim();
            options.add(new DropdownMenu.Item(no.isEmpty() ? name : no + " " + name));
        }
        DropdownMenu.show(anchor, activity.getString(R.string.homework_export_pick_student),
                options, index -> callback.onStudent(list.get(index)));
    }

    private static void exportRange(Activity activity, AppRepository repository,
                                    List<HomeworkStats> items, String className,
                                    long classId, String classLabel, Integer month,
                                    Long studentId, String suffix) {
        List<HomeworkStats> filtered = new ArrayList<>();
        for (HomeworkStats item : items) {
            HomeworkStats value = filter(item, month, studentId);
            if (value != null) {
                filtered.add(value);
            }
        }
        if (filtered.isEmpty()) {
            Toast.makeText(activity, R.string.homework_export_none, Toast.LENGTH_SHORT).show();
            return;
        }
        String base = items.size() == 1 && items.get(0).itemTitle != null
                ? className + "-" + items.get(0).itemTitle.trim()
                : className;
        String fileName = HomeworkStatsExporter.defaultFileName(base,
                System.currentTimeMillis());
        if (suffix != null && !suffix.isEmpty()) {
            fileName = fileName + "-" + suffix;
        }
        fileName = fileName.replaceAll("[\\\\/:*?\"<>|]", "_");
        export(activity, repository, filtered, className, fileName, classId, classLabel);
    }

    private static HomeworkStats filter(HomeworkStats item, Integer month, Long studentId) {
        HomeworkStats result = new HomeworkStats();
        result.className = item.className;
        result.itemTitle = item.itemTitle;
        List<Integer> days = new ArrayList<>();
        for (int i = 0; i < item.days.size(); i++) {
            HomeworkSummary day = item.days.get(i);
            if (month == null || monthOf(day.createdAt) == month) {
                result.days.add(day);
                days.add(i);
            }
        }
        List<Integer> students = new ArrayList<>();
        for (int i = 0; i < item.students.size(); i++) {
            Student student = item.students.get(i);
            if (studentId == null || student.id == studentId) {
                result.students.add(student);
                students.add(i);
            }
        }
        if (result.days.isEmpty() || result.students.isEmpty()) {
            return null;
        }
        result.initGrid();
        for (int row = 0; row < students.size(); row++) {
            for (int column = 0; column < days.size(); column++) {
                result.setStatus(row, column,
                        item.statusAt(students.get(row), days.get(column)));
            }
        }
        return result;
    }

    private static Map<Integer, String> months(List<HomeworkStats> items) {
        List<Integer> keys = new ArrayList<>();
        for (HomeworkStats item : items) {
            for (HomeworkSummary day : item.days) {
                int key = monthOf(day.createdAt);
                if (key > 0 && !keys.contains(key)) {
                    keys.add(key);
                }
            }
        }
        keys.sort((a, b) -> Integer.compare(b, a));
        Map<Integer, String> result = new LinkedHashMap<>();
        for (Integer key : keys) {
            result.put(key, monthLabel(key));
        }
        return result;
    }

    private static int monthOf(long epochMillis) {
        if (epochMillis <= 0) {
            return 0;
        }
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(epochMillis);
        return calendar.get(Calendar.YEAR) * 100 + calendar.get(Calendar.MONTH) + 1;
    }

    private static String monthLabel(int key) {
        return String.format(Locale.CHINA, "%d年%d月", key / 100, key % 100);
    }

    private static String monthSuffix(int key) {
        return String.format(Locale.CHINA, "%04d-%02d", key / 100, key % 100);
    }

    private static String studentSuffix(Student student) {
        String name = student.name == null ? "" : student.name.trim();
        return name.isEmpty() ? String.valueOf(student.id) : name;
    }

    private static String joinSuffix(String first, String second) {
        if (first == null || first.isEmpty()) {
            return second == null ? "" : second;
        }
        if (second == null || second.isEmpty()) {
            return first;
        }
        return first + "-" + second;
    }

    static void export(Activity activity, AppRepository repository, List<HomeworkStats> items,
                       String className, String fileName, long classId, String classLabel) {
        if (items == null || items.isEmpty()) {
            return;
        }
        int submitted = 0;
        int missing = 0;
        for (HomeworkStats item : items) {
            for (int day = 0; day < item.days.size(); day++) {
                submitted += item.submittedIn(day);
                missing += Math.max(0, item.students.size() - item.submittedIn(day));
            }
        }
        final int totalSubmitted = submitted;
        final int totalMissing = missing;

        AlertDialog busy = BusyDialog.show(activity, activity.getString(R.string.report_exporting));
        repository.executors().disk(() -> {
            try {
                byte[] bytes = HomeworkStatsExporter.build(className, items);
                Uri uri = MediaStoreExport.saveXlsx(activity, fileName, bytes);
                repository.executors().main(() -> {
                    BusyDialog.dismiss(busy);
                    if (activity.isFinishing()) {
                        return;
                    }
                    Intent intent = new Intent(activity, ExportActivity.class);
                    intent.putExtra(ExportActivity.EXTRA_URI, uri.toString());
                    intent.putExtra(ExportActivity.EXTRA_NAME, fileName + ".xlsx");
                    intent.putExtra(ExportActivity.EXTRA_SIZE, (long) bytes.length);
                    intent.putExtra(ExportActivity.EXTRA_CLASS_ID, classId);
                    intent.putExtra(ExportActivity.EXTRA_CLASS_NAME, classLabel);
                    intent.putExtra(ExportActivity.EXTRA_SUBMITTED, totalSubmitted);
                    intent.putExtra(ExportActivity.EXTRA_UNSUBMITTED, totalMissing);
                    activity.startActivity(intent);
                });
            } catch (Throwable error) {
                repository.executors().main(() -> {
                    BusyDialog.dismiss(busy);
                    if (activity.isFinishing()) {
                        return;
                    }
                    Dialogs.showError(activity, error);
                });
            }
        });
    }
}
