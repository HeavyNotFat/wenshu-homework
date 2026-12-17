package cn.cqjszx.wenshu.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.View;

import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.databinding.ActivityReportBinding;
import cn.cqjszx.wenshu.export.ReportExcelExporter;
import cn.cqjszx.wenshu.ui.adapter.ReportAdapter;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.MediaStoreExport;
import cn.cqjszx.wenshu.util.ReportFormatter;
import cn.cqjszx.wenshu.util.ShareUtils;

public class ReportActivity extends BaseActivity implements ReportAdapter.Listener {

    public static final String EXTRA_HOMEWORK_ID = "extra_homework_id";
    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";
    public static final String EXTRA_HOMEWORK_TITLE = "extra_homework_title";
    public static final String EXTRA_SUBJECT = "extra_subject";

    private ActivityReportBinding binding;
    private ReportAdapter adapter;
    private AppRepository repository;
    private long homeworkId;
    private long classId;
    private String className;
    private String homeworkTitle;
    private String subject;

    private final List<Student> unsubmitted = new ArrayList<>();
    private final List<Student> submitted = new ArrayList<>();
    private final List<Student> leave = new ArrayList<>();
    private int mode = ReportAdapter.MODE_UNSUBMITTED;
    private int loadGeneration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityReportBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        homeworkId = getIntent().getLongExtra(EXTRA_HOMEWORK_ID, -1L);
        classId = getIntent().getLongExtra(EXTRA_CLASS_ID, -1L);
        className = getIntent().getStringExtra(EXTRA_CLASS_NAME);
        homeworkTitle = getIntent().getStringExtra(EXTRA_HOMEWORK_TITLE);
        subject = getIntent().getStringExtra(EXTRA_SUBJECT);
        repository = WenShuApp.get().repository();

        binding.toolbar.setTitle(getString(R.string.report_title) + " · "
                + (homeworkTitle == null ? "" : homeworkTitle));
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        adapter = new ReportAdapter(this);
        binding.reportList.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(
                this));
        binding.reportList.setAdapter(adapter);
        binding.reportList.setHasFixedSize(true);

        binding.tabGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            if (checkedId == R.id.tabSubmitted) {
                mode = ReportAdapter.MODE_SUBMITTED;
            } else if (checkedId == R.id.tabLeave) {
                mode = ReportAdapter.MODE_LEAVE;
            } else {
                mode = ReportAdapter.MODE_UNSUBMITTED;
            }
            render();
        });
        binding.copyButton.setOnClickListener(v -> copyList());
        binding.shareButton.setOnClickListener(v -> shareList());
        binding.exportButton.setOnClickListener(v -> exportExcel());
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private void load() {
        final int generation = ++loadGeneration;
        final int[] remaining = {3};
        repository.listUnsubmitted(homeworkId, classId, new Callback<List<Student>>() {
            @Override
            public void onSuccess(List<Student> value) {
                if (generation != loadGeneration) {
                    return;
                }
                replace(unsubmitted, value);
                finishLoad(generation, remaining);
            }

            @Override
            public void onError(Throwable error) {
                if (generation != loadGeneration) {
                    return;
                }
                Dialogs.showError(ReportActivity.this, error);
                finishLoad(generation, remaining);
            }
        });
        repository.listSubmitted(homeworkId, classId, new Callback<List<Student>>() {
            @Override
            public void onSuccess(List<Student> value) {
                if (generation != loadGeneration) {
                    return;
                }
                replace(submitted, value);
                finishLoad(generation, remaining);
            }

            @Override
            public void onError(Throwable error) {
                if (generation != loadGeneration) {
                    return;
                }
                Dialogs.showError(ReportActivity.this, error);
                finishLoad(generation, remaining);
            }
        });
        repository.listLeave(homeworkId, classId, new Callback<List<Student>>() {
            @Override
            public void onSuccess(List<Student> value) {
                if (generation != loadGeneration) {
                    return;
                }
                replace(leave, value);
                finishLoad(generation, remaining);
            }

            @Override
            public void onError(Throwable error) {
                if (generation != loadGeneration) {
                    return;
                }
                Dialogs.showError(ReportActivity.this, error);
                finishLoad(generation, remaining);
            }
        });
    }

    private static void replace(List<Student> target, List<Student> value) {
        target.clear();
        if (value != null) {
            target.addAll(value);
        }
    }

    private void finishLoad(int generation, int[] remaining) {
        remaining[0]--;
        if (remaining[0] == 0 && generation == loadGeneration) {
            render();
        }
    }

    private List<Student> currentList() {
        if (mode == ReportAdapter.MODE_SUBMITTED) {
            return submitted;
        }
        if (mode == ReportAdapter.MODE_LEAVE) {
            return leave;
        }
        return unsubmitted;
    }

    private void render() {
        List<Student> list = currentList();
        adapter.submit(list, mode);
        binding.tabUnsubmitted.setText(getString(R.string.report_tab_unsubmitted)
                + " " + unsubmitted.size());
        binding.tabSubmitted.setText(getString(R.string.report_tab_submitted)
                + " " + submitted.size());
        binding.tabLeave.setText(getString(R.string.report_tab_leave)
                + " " + leave.size());
        binding.reportSummary.setText(getString(R.string.report_summary_full,
                submitted.size(), unsubmitted.size(), leave.size()));
        boolean empty = list.isEmpty();
        binding.reportEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.reportList.setVisibility(empty ? View.GONE : View.VISIBLE);
        if (mode == ReportAdapter.MODE_SUBMITTED) {
            binding.reportEmpty.setText(R.string.report_empty_submitted);
        } else if (mode == ReportAdapter.MODE_LEAVE) {
            binding.reportEmpty.setText(R.string.report_empty_leave);
        } else {
            binding.reportEmpty.setText(R.string.report_all_done);
        }
        binding.exportButton.setEnabled(!submitted.isEmpty() || !unsubmitted.isEmpty()
                || !leave.isEmpty());
        binding.copyButton.setEnabled(!list.isEmpty());
        binding.shareButton.setEnabled(!list.isEmpty());
    }

    private String buildText() {
        if (mode == ReportAdapter.MODE_SUBMITTED) {
            StringBuilder sb = new StringBuilder("【" + (className == null ? "" : className)
                    + "】" + (homeworkTitle == null ? "" : homeworkTitle) + " 已交名单（共 "
                    + submitted.size() + " 人）");
            for (Student student : submitted) {
                sb.append('\n').append(student.name).append("（").append(student.studentNo)
                        .append("）");
            }
            return sb.toString();
        }
        if (mode == ReportAdapter.MODE_LEAVE) {
            StringBuilder sb = new StringBuilder("【" + (className == null ? "" : className)
                    + "】" + (homeworkTitle == null ? "" : homeworkTitle) + " 请假名单（共 "
                    + leave.size() + " 人）");
            for (Student student : leave) {
                sb.append('\n').append(student.name).append("（").append(student.studentNo)
                        .append("）");
            }
            return sb.toString();
        }
        return ReportFormatter.buildUnsubmittedText(className == null ? "" : className,
                homeworkTitle, unsubmitted);
    }

    private void copyList() {
        ShareUtils.copyText(this, getString(R.string.report_title), buildText());
    }

    private void shareList() {
        ShareUtils.shareText(this, getString(R.string.report_title), buildText());
    }

    @Override
    public void onMark(Student item, int status) {
        if (status == ReportAdapter.ACTION_MISSING) {
            repository.undoSubmission(classId, homeworkId, item.id, new Callback<Void>() {
                @Override
                public void onSuccess(Void value) {
                    toast(getString(R.string.cell_saved));
                    load();
                }

                @Override
                public void onError(Throwable error) {
                    Dialogs.showError(ReportActivity.this, error);
                }
            });
            return;
        }
        repository.recordSubmission(classId, homeworkId, item.id, status,
                new Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean value) {
                toast(getString(R.string.cell_saved));
                load();
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(ReportActivity.this, error);
            }
        });
    }

    private void exportExcel() {
        final List<Student> submittedSnapshot = new ArrayList<>(submitted);
        final List<Student> unsubmittedSnapshot = new ArrayList<>(unsubmitted);
        final List<Student> leaveSnapshot = new ArrayList<>(leave);
        if (submittedSnapshot.isEmpty() && unsubmittedSnapshot.isEmpty()
                && leaveSnapshot.isEmpty()) {
            return;
        }
        AlertDialog busy = BusyDialog.show(this, getString(R.string.report_exporting));
        repository.executors().disk(() -> {
            try {
                ReportExcelExporter.Data data = new ReportExcelExporter.Data();
                data.className = className;
                data.homeworkTitle = homeworkTitle;
                data.subject = subject;
                data.submitted.addAll(submittedSnapshot);
                data.unsubmitted.addAll(unsubmittedSnapshot);
                data.leave.addAll(leaveSnapshot);
                data.exportedAt = System.currentTimeMillis();

                byte[] bytes = ReportExcelExporter.build(data);
                String fileName = ReportExcelExporter.defaultFileName(className, homeworkTitle);
                Uri uri = MediaStoreExport.saveXlsx(this, fileName, bytes);

                repository.executors().main(() -> {
                    BusyDialog.dismiss(busy);
                    Intent intent = new Intent(ReportActivity.this, ExportActivity.class);
                    intent.putExtra(ExportActivity.EXTRA_URI, uri.toString());
                    intent.putExtra(ExportActivity.EXTRA_NAME, fileName + ".xlsx");
                    intent.putExtra(ExportActivity.EXTRA_SIZE, (long) bytes.length);
                    intent.putExtra(ExportActivity.EXTRA_CLASS_ID, classId);
                    intent.putExtra(ExportActivity.EXTRA_CLASS_NAME, className);
                    intent.putExtra(ExportActivity.EXTRA_HOMEWORK_ID, homeworkId);
                    intent.putExtra(ExportActivity.EXTRA_HOMEWORK_TITLE, homeworkTitle);
                    intent.putExtra(ExportActivity.EXTRA_SUBMITTED, submittedSnapshot.size());
                    intent.putExtra(ExportActivity.EXTRA_UNSUBMITTED, unsubmittedSnapshot.size());
                    startActivity(intent);
                });
            } catch (Throwable error) {
                repository.executors().main(() -> {
                    BusyDialog.dismiss(busy);
                    toast(getString(R.string.error_generic, error.getMessage() == null
                            ? getString(R.string.export_failed) : error.getMessage()));
                });
            }
        });
    }
}
