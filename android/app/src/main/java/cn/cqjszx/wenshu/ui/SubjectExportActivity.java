package cn.cqjszx.wenshu.ui;

import android.app.DatePickerDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.widget.Toast;

import com.google.android.material.chip.Chip;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.entity.SubjectCell;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.databinding.ActivitySubjectExportBinding;
import cn.cqjszx.wenshu.export.SubjectExport;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.MediaStoreExport;

/** 按学科导出名单矩阵，支持时间范围与按班级筛选。 */
public class SubjectExportActivity extends BaseActivity {

    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";

    private ActivitySubjectExportBinding binding;
    private AppRepository repository;
    private long startMillis;
    private long endMillis;
    private long classId;
    private String className;
    private String selectedSubject;
    private androidx.appcompat.app.AlertDialog busyDialog;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivitySubjectExportBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        repository = WenShuApp.get().repository();
        classId = getIntent().getLongExtra(EXTRA_CLASS_ID, 0L);
        className = getIntent().getStringExtra(EXTRA_CLASS_NAME);

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        if (classId > 0 && className != null && !className.isEmpty()) {
            binding.toolbar.setSubtitle(className);
        }
        binding.startButton.setOnClickListener(v -> pickDate(true));
        binding.endButton.setOnClickListener(v -> pickDate(false));
        binding.resetRangeButton.setOnClickListener(v -> {
            startMillis = 0L;
            endMillis = 0L;
            updateRangeLabels();
        });
        binding.exportButton.setOnClickListener(v -> export());

        updateRangeLabels();
        repository.listSubjects(classId, new Callback<List<String>>() {
            @Override
            public void onSuccess(List<String> value) {
                if (value == null || value.isEmpty()) {
                    binding.exportStatus.setText(R.string.subject_export_empty);
                    return;
                }
                for (String subject : value) {
                    Chip chip = (Chip) LayoutInflater.from(SubjectExportActivity.this)
                            .inflate(R.layout.chip_filter, binding.subjectChips, false);
                    chip.setText(subject);
                    chip.setCheckable(true);
                    chip.setId(android.view.View.generateViewId());
                    binding.subjectChips.addView(chip);
                }
                selectedSubject = value.get(0);
                ((Chip) binding.subjectChips.getChildAt(0)).setChecked(true);
                binding.subjectChips.setOnCheckedStateChangeListener((group, checkedIds) -> {
                    if (!checkedIds.isEmpty()) {
                        Chip chip = group.findViewById(checkedIds.get(0));
                        selectedSubject = chip == null ? null : chip.getText().toString();
                    }
                });
            }

            @Override
            public void onError(Throwable error) {
                binding.exportStatus.setText(message(error));
            }
        });
    }

    private void pickDate(boolean start) {
        Calendar calendar = Calendar.getInstance();
        calendar.setTimeInMillis(start ? (startMillis <= 0 ? System.currentTimeMillis() : startMillis)
                : (endMillis <= 0 ? System.currentTimeMillis() : endMillis));
        new DatePickerDialog(this, (view, year, month, day) -> {
            Calendar picked = Calendar.getInstance();
            picked.set(year, month, day, start ? 0 : 23,
                    start ? 0 : 59, start ? 0 : 59);
            if (start) {
                startMillis = picked.getTimeInMillis();
            } else {
                endMillis = picked.getTimeInMillis();
            }
            updateRangeLabels();
        }, calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH),
                calendar.get(Calendar.DAY_OF_MONTH)).show();
    }

    private void updateRangeLabels() {
        binding.startButton.setText(startMillis <= 0
                ? getString(R.string.subject_export_start)
                : formatDate(startMillis));
        binding.endButton.setText(endMillis <= 0
                ? getString(R.string.subject_export_end)
                : formatDate(endMillis));
    }

    private void export() {
        String subject = selectedSubject == null ? "" : selectedSubject;
        if (subject.isEmpty()) {
            toast(getString(R.string.subject_export_required));
            return;
        }
        long start = startMillis;
        long end = endMillis <= 0 ? Long.MAX_VALUE : endMillis;
        if (start > end) {
            long swap = start;
            start = end;
            end = swap;
        }
        long finalStart = start;
        long finalEnd = end;
        busyDialog = BusyDialog.show(this, getString(R.string.report_exporting));
        // 时间范围按作业创建时间过滤，与列头的 (月-日) 对齐，而不是按收缴时间。
        repository.listSubjectCells(subject, classId, start, end,
                new Callback<List<SubjectCell>>() {
                    @Override
                    public void onSuccess(List<SubjectCell> value) {
                        BusyDialog.dismiss(busyDialog);
                        if (value == null || value.isEmpty()) {
                            binding.exportStatus.setText(R.string.subject_export_empty);
                            return;
                        }
                        try {
                            byte[] bytes = SubjectExport.build(subject, value);
                            String name = SubjectExport.defaultFileName(className, subject,
                                    finalStart,
                                    finalEnd == Long.MAX_VALUE ? 0L : finalEnd);
                            Uri uri = MediaStoreExport.saveXlsx(
                                    SubjectExportActivity.this, name, bytes);
                            binding.exportStatus.setText(getString(
                                    R.string.subject_export_done, name + ".xlsx"));
                            uploadExport(uri, name + ".xlsx", subject);
                            share(uri);
                        } catch (Exception error) {
                            binding.exportStatus.setText(message(error));
                        }
                    }

                    @Override
                    public void onError(Throwable error) {
                        BusyDialog.dismiss(busyDialog);
                        binding.exportStatus.setText(message(error));
                    }
                });
    }

    /** 科目统计导出后按设置自动上云；失败把原因补到状态文本里。 */
    private void uploadExport(Uri uri, String displayName, String subject) {
        cn.cqjszx.wenshu.cloud.ExportUploader.uploadAfterExport(uri, displayName, subject,
                new Callback<String>() {
                    @Override
                    public void onSuccess(String value) {
                        if (value != null && !value.isEmpty()) {
                            binding.exportStatus.setText(getString(
                                    R.string.subject_export_done, displayName) + "，" + value);
                        }
                    }

                    @Override
                    public void onError(Throwable error) {
                        String message = error == null || error.getMessage() == null
                                ? getString(R.string.export_failed) : error.getMessage();
                        binding.exportStatus.setText(message);
                    }
                });
    }

    private void share(Uri uri) {
        try {
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType(MediaStoreExport.XLSX_MIME);
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, getString(R.string.export_share)));
        } catch (RuntimeException error) {
            Toast.makeText(this, message(error), Toast.LENGTH_SHORT).show();
        }
    }

    private static String formatDate(long millis) {
        return new java.text.SimpleDateFormat("yyyy-MM-dd", Locale.CHINA)
                .format(new java.util.Date(millis));
    }

    private String message(Throwable error) {
        return error == null || error.getMessage() == null ? "未知错误" : error.getMessage();
    }

    @Override
    protected void onDestroy() {
        BusyDialog.dismiss(busyDialog);
        super.onDestroy();
    }
}
