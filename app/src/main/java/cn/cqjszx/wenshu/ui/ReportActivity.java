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

/** 未交/已交名单：复制、分享、导出 Excel。 */
public class ReportActivity extends BaseActivity {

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
    private boolean showSubmitted;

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

        adapter = new ReportAdapter();
        binding.reportList.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(
                this));
        binding.reportList.setAdapter(adapter);

        binding.tabGroup.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            showSubmitted = checkedId == R.id.tabSubmitted;
            render();
        });
        binding.copyButton.setOnClickListener(v -> copyList());
        binding.shareButton.setOnClickListener(v -> shareList());
        binding.exportButton.setOnClickListener(v -> exportExcel());

        load();
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private void load() {
        repository.listUnsubmitted(homeworkId, classId, new Callback<List<Student>>() {
            @Override
            public void onSuccess(List<Student> value) {
                unsubmitted.clear();
                if (value != null) {
                    unsubmitted.addAll(value);
                }
                render();
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(ReportActivity.this, error);
            }
        });
        repository.listSubmitted(homeworkId, classId, new Callback<List<Student>>() {
            @Override
            public void onSuccess(List<Student> value) {
                submitted.clear();
                if (value != null) {
                    submitted.addAll(value);
                }
                render();
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(ReportActivity.this, error);
            }
        });
    }

    private List<Student> currentList() {
        return showSubmitted ? submitted : unsubmitted;
    }

    private void render() {
        List<Student> list = currentList();
        adapter.submit(list, showSubmitted);
        binding.tabUnsubmitted.setText(getString(R.string.report_tab_unsubmitted)
                + " " + unsubmitted.size());
        binding.tabSubmitted.setText(getString(R.string.report_tab_submitted)
                + " " + submitted.size());
        int total = unsubmitted.size() + submitted.size();
        binding.reportSummary.setText(getString(R.string.report_summary_short,
                submitted.size(), unsubmitted.size()));
        boolean empty = list.isEmpty();
        binding.reportEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.reportList.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.reportEmpty.setText(showSubmitted ? "还没有已交记录"
                : getString(R.string.report_all_done));
        binding.exportButton.setEnabled(total > 0);
        binding.copyButton.setEnabled(!list.isEmpty());
        binding.shareButton.setEnabled(!list.isEmpty());
    }

    private String buildText() {
        if (showSubmitted) {
            StringBuilder sb = new StringBuilder("【" + (className == null ? "" : className)
                    + "】" + (homeworkTitle == null ? "" : homeworkTitle) + " 已交名单（共 "
                    + submitted.size() + " 人）");
            for (Student student : submitted) {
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

    /** 生成 Excel（汇总 + 未交 + 已交），成功后进入导出完成页，由用户决定分享或同步。 */
    private void exportExcel() {
        final List<Student> submittedSnapshot = new ArrayList<>(submitted);
        final List<Student> unsubmittedSnapshot = new ArrayList<>(unsubmitted);
        if (submittedSnapshot.isEmpty() && unsubmittedSnapshot.isEmpty()) {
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
