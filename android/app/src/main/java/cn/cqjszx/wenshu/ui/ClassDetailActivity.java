package cn.cqjszx.wenshu.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.entity.HomeworkItem;
import cn.cqjszx.wenshu.data.entity.HomeworkStats;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.presets.PresetStore;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.databinding.ActivityClassDetailBinding;
import cn.cqjszx.wenshu.ui.adapter.HomeworkAdapter;
import cn.cqjszx.wenshu.ui.widget.DropdownMenu;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.DayKey;

public class ClassDetailActivity extends BaseActivity implements HomeworkAdapter.Listener {

    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";

    private ActivityClassDetailBinding binding;
    private HomeworkAdapter adapter;
    private AppRepository repository;
    private PresetStore presets;
    private AppPrefs prefs;
    private long classId;
    private String className;
    private SchoolClass schoolClass;
    private final List<HomeworkItem> items = new ArrayList<>();
    private int studentCount;
    private boolean fabCollapsed;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityClassDetailBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        classId = getIntent().getLongExtra(EXTRA_CLASS_ID, -1L);
        className = getIntent().getStringExtra(EXTRA_CLASS_NAME);
        repository = WenShuApp.get().repository();
        presets = WenShuApp.get().presetStore();
        prefs = WenShuApp.get().prefs();

        binding.toolbar.setTitle(className == null ? getString(R.string.class_detail_title)
                : className);
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.toolbar.inflateMenu(R.menu.menu_class_detail);
        binding.toolbar.setOnMenuItemClickListener(this::onMenuItemClick);

        adapter = new HomeworkAdapter(this);
        binding.homeworkList.setLayoutManager(new LinearLayoutManager(this));
        binding.homeworkList.setAdapter(adapter);
        binding.homeworkList.setHasFixedSize(true);
        binding.scanButton.setOnClickListener(v -> pickItemAndScan());
        binding.studentsButton.setOnClickListener(v -> {
            Intent intent = new Intent(this, StudentsActivity.class);
            intent.putExtra(StudentsActivity.EXTRA_CLASS_ID, classId);
            intent.putExtra(StudentsActivity.EXTRA_CLASS_NAME, className);
            startActivity(intent);
        });
        binding.qrSheetButton.setOnClickListener(v -> {
            Intent intent = new Intent(this, QrSheetActivity.class);
            intent.putExtra(QrSheetActivity.EXTRA_CLASS_ID, classId);
            intent.putExtra(QrSheetActivity.EXTRA_CLASS_NAME, className);
            startActivity(intent);
        });
        binding.addHomeworkFab.setOnClickListener(v -> createHomeworkItem());
        binding.emptyHomeworkButton.setOnClickListener(v -> createHomeworkItem());
        binding.subjectExportButton.setOnClickListener(v -> exportStats());
        binding.appBar.addOnOffsetChangedListener((bar, verticalOffset) -> {
            int range = bar.getTotalScrollRange();
            boolean collapsed = range > 0 && Math.abs(verticalOffset) >= range / 2f;
            if (collapsed != fabCollapsed) {
                fabCollapsed = collapsed;
                if (collapsed) {
                    binding.addHomeworkFab.shrink();
                } else {
                    binding.addHomeworkFab.extend();
                }
            }
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
        cn.cqjszx.wenshu.util.AutoSync.request();
    }

    private void refresh() {
        repository.loadClass(classId, new Callback<SchoolClass>() {
            @Override
            public void onSuccess(SchoolClass value) {
                schoolClass = value;
                if (value != null && value.name != null && !value.name.isEmpty()) {
                    className = value.name;
                    binding.toolbar.setTitle(value.name);
                }
                updateStats();
            }

            @Override
            public void onError(Throwable error) {
                toast(error.getMessage());
            }
        });
        repository.listStudents(classId, new Callback<List<Student>>() {
            @Override
            public void onSuccess(List<Student> value) {
                studentCount = value == null ? 0 : value.size();
                updateStats();
            }

            @Override
            public void onError(Throwable error) {
                studentCount = 0;
            }
        });
        repository.listHomeworkItems(classId, new Callback<List<HomeworkItem>>() {
            @Override
            public void onSuccess(List<HomeworkItem> value) {
                items.clear();
                if (value != null) {
                    items.addAll(value);
                }
                adapter.submit(items);
                binding.emptyState.setVisibility(items.isEmpty()
                        ? View.VISIBLE : View.GONE);
                binding.homeworkList.setVisibility(items.isEmpty()
                        ? View.GONE : View.VISIBLE);
                if (items.isEmpty()) {
                    binding.appBar.setExpanded(true, true);
                }
                updateStats();
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(ClassDetailActivity.this, error);
            }
        });
    }

    private void updateStats() {
        binding.classStats.setText(getString(R.string.class_detail_stats, studentCount,
                items.size()));
    }

    private boolean onMenuItemClick(MenuItem item) {
        if (item.getItemId() == R.id.action_import_students) {
            Intent intent = new Intent(this, ImportActivity.class);
            intent.putExtra(ImportActivity.EXTRA_CLASS_ID, classId);
            intent.putExtra(ImportActivity.EXTRA_CLASS_NAME, className);
            startActivity(intent);
            return true;
        }
        if (item.getItemId() == R.id.action_export_subject) {
            Intent intent = new Intent(this, SubjectExportActivity.class);
            intent.putExtra(SubjectExportActivity.EXTRA_CLASS_ID, classId);
            intent.putExtra(SubjectExportActivity.EXTRA_CLASS_NAME, className);
            startActivity(intent);
            return true;
        }
        if (item.getItemId() == R.id.action_edit_class) {
            if (schoolClass == null) {
                return true;
            }
            Dialogs.promptClass(this, schoolClass, (name, grade) -> {
                schoolClass.name = name;
                schoolClass.grade = grade.isEmpty() ? null : grade;
                repository.updateClass(schoolClass, new Callback<Void>() {
                    @Override
                    public void onSuccess(Void value) {
                        className = name;
                        binding.toolbar.setTitle(name);
                        toast(getString(R.string.saved));
                    }

                    @Override
                    public void onError(Throwable error) {
                        Dialogs.showError(ClassDetailActivity.this, error);
                    }
                });
            });
            return true;
        }
        if (item.getItemId() == R.id.action_delete_class) {
            Dialogs.confirm(this, getString(R.string.action_delete),
                    getString(R.string.class_delete_confirm,
                            className == null ? "" : className),
                    () -> repository.deleteClass(classId, new Callback<Void>() {
                        @Override
                        public void onSuccess(Void value) {
                            toast(getString(R.string.deleted));
                            finish();
                        }

                        @Override
                        public void onError(Throwable error) {
                            Dialogs.showError(ClassDetailActivity.this, error);
                        }
                    }));
            return true;
        }
        return false;
    }

    private void createHomeworkItem() {
        String account = account();
        presets.ensureSeeded(account);
        Dialogs.promptHomework(this, presets.subjects(account),
                presets.homeworkNames(account), (title, subject, pages) -> {
                    for (HomeworkItem existing : items) {
                        if (existing.title != null && existing.title.equals(title)) {
                            toast(getString(R.string.homework_item_exists, title));
                            return;
                        }
                    }
                    presets.addSubject(account, subject);
                    presets.addHomeworkName(account, title);
                    repository.createHomeworkItem(classId, title, subject, null,
                            new Callback<Long>() {
                                @Override
                                public void onSuccess(Long value) {
                                    toast(getString(R.string.saved));
                                    cn.cqjszx.wenshu.util.AutoSync.request();
                                    refresh();
                                }

                                @Override
                                public void onError(Throwable error) {
                                    Dialogs.showError(ClassDetailActivity.this, error);
                                }
                            });
                });
    }

    private String account() {
        String phone = prefs.getPhone();
        return phone == null || phone.isEmpty() ? "local" : phone;
    }

    private void pickItemAndScan() {
        if (items.isEmpty()) {
            toast(getString(R.string.homework_item_name_required));
            createHomeworkItem();
            return;
        }
        if (items.size() == 1) {
            scanToday(items.get(0));
            return;
        }
        List<DropdownMenu.Item> options = new ArrayList<>();
        for (HomeworkItem item : items) {
            options.add(new DropdownMenu.Item(item.title + "（"
                    + getString(R.string.homework_days_count, item.dayCount()) + "）"));
        }
        DropdownMenu.show(binding.scanButton, getString(R.string.scan_title), options,
                index -> scanToday(items.get(index)));
    }

    /** 扫码总是扫「今天」这一列：没有就新建，有了直接复用最近加的那一列。 */
    private void scanToday(HomeworkItem item) {
        scanToday(item, false);
    }

    private void scanToday(HomeworkItem item, boolean machineOnly) {
        repository.ensureTodayDay(classId, item.title, item.subject,
                new Callback<Long>() {
                    @Override
                    public void onSuccess(Long dayId) {
                        if (dayId == null) {
                            return;
                        }
                        repository.loadHomeworkSummary(classId, dayId,
                                new Callback<cn.cqjszx.wenshu.data.entity.HomeworkSummary>() {
                                    @Override
                                    public void onSuccess(
                                            cn.cqjszx.wenshu.data.entity.HomeworkSummary day) {
                                        if (day == null) {
                                            return;
                                        }
                                        openScan(day.id, item.title, DayKey.label(day.createdAt),
                                                machineOnly);
                                    }

                                    @Override
                                    public void onError(Throwable error) {
                                        Dialogs.showError(ClassDetailActivity.this, error);
                                    }
                                });
                    }

                    @Override
                    public void onError(Throwable error) {
                        Dialogs.showError(ClassDetailActivity.this, error);
                    }
                });
    }

    private void openScan(long homeworkId, String title, String dayLabel, boolean machineOnly) {
        Intent intent = new Intent(this, ScanActivity.class);
        intent.putExtra(ScanActivity.EXTRA_HOMEWORK_ID, homeworkId);
        intent.putExtra(ScanActivity.EXTRA_CLASS_ID, classId);
        intent.putExtra(ScanActivity.EXTRA_CLASS_NAME, className);
        intent.putExtra(ScanActivity.EXTRA_HOMEWORK_TITLE, title + "，" + dayLabel);
        intent.putExtra(ScanActivity.EXTRA_MACHINE_ONLY, machineOnly);
        startActivity(intent);
    }

    private void openStats(HomeworkItem item) {
        Intent intent = new Intent(this, HomeworkStatsActivity.class);
        intent.putExtra(HomeworkStatsActivity.EXTRA_CLASS_ID, classId);
        intent.putExtra(HomeworkStatsActivity.EXTRA_CLASS_NAME, className);
        intent.putExtra(HomeworkStatsActivity.EXTRA_ITEM_TITLE, item.title);
        startActivity(intent);
    }

    private void exportStats() {
        if (items.isEmpty()) {
            toast(getString(R.string.homework_stats_empty));
            return;
        }
        repository.listHomeworkStats(classId, new Callback<List<HomeworkStats>>() {
            @Override
            public void onSuccess(List<HomeworkStats> value) {
                if (value == null || value.isEmpty()) {
                    toast(getString(R.string.homework_stats_empty));
                    return;
                }
                StatsExport.promptAndExport(ClassDetailActivity.this, repository, value,
                        className, classId, className, binding.subjectExportButton);
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(ClassDetailActivity.this, error);
            }
        });
    }

    @Override
    public void onOpen(HomeworkItem item) {
        openStats(item);
    }

    @Override
    public void onScan(HomeworkItem item) {
        scanToday(item, false);
    }

    @Override
    public void onMachineScan(HomeworkItem item) {
        if (prefs == null || !prefs.hasPairedScanner()) {
            toast(getString(R.string.scan_scanner_pair_first));
            startActivity(new Intent(this, ScannerSettingsActivity.class));
            return;
        }
        scanToday(item, true);
    }

    /** 卡片上的「额外批改」：按选定时间给这一项新开一列，同一天连点几次就加几列。 */
    @Override
    public void onAddDay(HomeworkItem item) {
        Dialogs.promptExtraGrading(this, getString(R.string.homework_add_day) + "，" + item.title,
                "", (time, note) -> repository.addHomeworkDay(classId, item.title, item.subject,
                        note, time, new Callback<Long>() {
                            @Override
                            public void onSuccess(Long value) {
                                toast(getString(R.string.homework_add_day_done));
                                refresh();
                            }

                            @Override
                            public void onError(Throwable error) {
                                Dialogs.showError(ClassDetailActivity.this, error);
                            }
                        }));
    }

    @Override
    public void onDelete(HomeworkItem item) {
        Dialogs.confirm(this, getString(R.string.action_delete),
                getString(R.string.homework_delete_item_confirm, item.title, item.dayCount()),
                () -> repository.deleteHomeworkItem(classId, item.title, new Callback<Void>() {
                    @Override
                    public void onSuccess(Void value) {
                        toast(getString(R.string.deleted));
                        refresh();
                    }

                    @Override
                    public void onError(Throwable error) {
                        Dialogs.showError(ClassDetailActivity.this, error);
                    }
                }));
    }
}
