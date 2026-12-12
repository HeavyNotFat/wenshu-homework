package cn.cqjszx.wenshu.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.presets.PresetStore;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.databinding.ActivityClassDetailBinding;
import cn.cqjszx.wenshu.ui.adapter.HomeworkAdapter;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.ReportFormatter;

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
    private final List<HomeworkSummary> homeworks = new ArrayList<>();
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

        binding.scanButton.setOnClickListener(v -> pickHomeworkAndScan());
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
        binding.addHomeworkFab.setOnClickListener(v -> createHomework());
        binding.emptyHomeworkButton.setOnClickListener(v -> createHomework());
        binding.subjectExportButton.setOnClickListener(v -> openSubjectExport());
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
        repository.listHomeworkSummaries(classId, new Callback<List<HomeworkSummary>>() {
            @Override
            public void onSuccess(List<HomeworkSummary> value) {
                homeworks.clear();
                if (value != null) {
                    homeworks.addAll(value);
                }
                adapter.submit(homeworks);
                binding.emptyState.setVisibility(homeworks.isEmpty()
                        ? View.VISIBLE : View.GONE);
                binding.homeworkList.setVisibility(homeworks.isEmpty()
                        ? View.GONE : View.VISIBLE);
                if (homeworks.isEmpty()) {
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
                homeworks.size()));
    }

    private boolean onMenuItemClick(MenuItem item) {
        if (item.getItemId() == R.id.action_import_students) {
            Intent intent = new Intent(this, ImportActivity.class);
            intent.putExtra(ImportActivity.EXTRA_CLASS_ID, classId);
            intent.putExtra(ImportActivity.EXTRA_CLASS_NAME, className);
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

    private void createHomework() {
        String account = account();
        presets.ensureSeeded(account);
        Dialogs.promptHomework(this, presets.subjects(account),
                presets.homeworkNames(account), (title, subject, pages) -> {
                    presets.addSubject(account, subject);
                    presets.addHomeworkName(account, title);
                    repository.createHomework(classId, title, subject, pages, 0L,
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

    private void pickHomeworkAndScan() {
        if (homeworks.isEmpty()) {
            toast("请先新建一次作业");
            return;
        }
        if (homeworks.size() == 1) {
            openScan(homeworks.get(0));
            return;
        }
        String[] labels = new String[homeworks.size()];
        for (int i = 0; i < homeworks.size(); i++) {
            HomeworkSummary summary = homeworks.get(i);
            String time = ReportFormatter.formatTime(summary.createdAt);
            String status = getString(R.string.homework_status,
                    summary.submittedCount, summary.totalStudents);
            labels[i] = summary.title + "（" + (time.isEmpty() ? "" : time + " · ")
                    + status + "）";
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.scan_title)
                .setItems(labels, (dialog, which) -> openScan(homeworks.get(which)))
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void openScan(HomeworkSummary homework) {
        Intent intent = new Intent(this, ScanActivity.class);
        intent.putExtra(ScanActivity.EXTRA_HOMEWORK_ID, homework.id);
        intent.putExtra(ScanActivity.EXTRA_CLASS_ID, classId);
        intent.putExtra(ScanActivity.EXTRA_CLASS_NAME, className);
        intent.putExtra(ScanActivity.EXTRA_HOMEWORK_TITLE, homework.title);
        startActivity(intent);
    }

    private void openReport(HomeworkSummary homework) {
        Intent intent = new Intent(this, ReportActivity.class);
        intent.putExtra(ReportActivity.EXTRA_HOMEWORK_ID, homework.id);
        intent.putExtra(ReportActivity.EXTRA_CLASS_ID, classId);
        intent.putExtra(ReportActivity.EXTRA_CLASS_NAME, className);
        intent.putExtra(ReportActivity.EXTRA_HOMEWORK_TITLE, homework.title);
        intent.putExtra(ReportActivity.EXTRA_SUBJECT, homework.subject);
        startActivity(intent);
    }

    private void openSubjectExport() {
        Intent intent = new Intent(this, SubjectExportActivity.class);
        intent.putExtra(SubjectExportActivity.EXTRA_CLASS_ID, classId);
        intent.putExtra(SubjectExportActivity.EXTRA_CLASS_NAME, className);
        startActivity(intent);
    }

    @Override
    public void onScan(HomeworkSummary item) {
        openScan(item);
    }

    @Override
    public void onReport(HomeworkSummary item) {
        openReport(item);
    }

    @Override
    public void onDelete(HomeworkSummary item) {
        Dialogs.confirm(this, getString(R.string.action_delete),
                getString(R.string.homework_delete_confirm, item.title),
                () -> repository.deleteHomework(item.id, new Callback<Void>() {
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
