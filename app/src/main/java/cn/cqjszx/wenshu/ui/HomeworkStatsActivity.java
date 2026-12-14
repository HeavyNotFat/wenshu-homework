package cn.cqjszx.wenshu.ui;

import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import com.google.android.material.progressindicator.LinearProgressIndicator;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.entity.HomeworkStats;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.Submission;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.databinding.ActivityHomeworkStatsBinding;
import cn.cqjszx.wenshu.databinding.PreviewActionsBinding;
import cn.cqjszx.wenshu.export.HomeworkStatsExporter;
import cn.cqjszx.wenshu.ui.widget.DropdownMenu;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.DayKey;

public class HomeworkStatsActivity extends BaseActivity {

    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";
    public static final String EXTRA_ITEM_TITLE = "extra_item_title";

    private static final int PREVIEW_DAYS = 7;

    private ActivityHomeworkStatsBinding binding;
    private AppRepository repository;
    private long classId;
    private String className;
    private String itemTitle;
    private HomeworkStats stats;
    private boolean showAll;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityHomeworkStatsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        classId = getIntent().getLongExtra(EXTRA_CLASS_ID, -1L);
        className = getIntent().getStringExtra(EXTRA_CLASS_NAME);
        itemTitle = getIntent().getStringExtra(EXTRA_ITEM_TITLE);
        repository = WenShuApp.get().repository();

        binding.toolbar.setTitle(itemTitle == null ? getString(R.string.homework_stats_title)
                : itemTitle);
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.toolbar.inflateMenu(R.menu.menu_homework_stats);
        binding.toolbar.setOnMenuItemClickListener(this::onMenuItemClick);

        binding.addDayButton.setOnClickListener(v -> addDay());
        binding.exportButton.setOnClickListener(v -> exportStats());
        binding.toggleButton.setOnClickListener(v -> {
            showAll = !showAll;
            render();
            binding.previewScroll.scrollTo(0, 0);
            binding.tableScroll.scrollTo(0, 0);
        });
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
        cn.cqjszx.wenshu.util.AutoSync.request();
    }

    private void load() {
        repository.loadHomeworkStats(classId, itemTitle, new Callback<HomeworkStats>() {
            @Override
            public void onSuccess(HomeworkStats value) {
                stats = value;
                render();
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(HomeworkStatsActivity.this, error);
            }
        });
    }

    private boolean onMenuItemClick(MenuItem item) {
        if (item.getItemId() == R.id.action_rename_item) {
            renameItem();
            return true;
        }
        if (item.getItemId() == R.id.action_delete_item) {
            deleteItem();
            return true;
        }
        return false;
    }

    private void render() {
        binding.previewList.removeAllViews();
        binding.leftColumn.removeAllViews();
        binding.rightColumn.removeAllViews();
        if (stats == null) {
            return;
        }
        binding.toolbar.setTitle(stats.itemTitle);
        boolean empty = stats.isEmpty();
        binding.summaryCard.setVisibility(empty ? View.GONE : View.VISIBLE);
        binding.previewScroll.setVisibility(empty || showAll ? View.GONE : View.VISIBLE);
        binding.tableScroll.setVisibility(empty || !showAll ? View.GONE : View.VISIBLE);
        binding.emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
        binding.exportButton.setEnabled(!empty);
        if (empty) {
            return;
        }
        binding.previewTitle.setText(showAll
                ? R.string.homework_all_title : R.string.homework_preview_title);
        binding.toggleButton.setText(showAll
                ? R.string.homework_view_recent : R.string.homework_view_all);
        binding.toggleButton.setIconResource(showAll
                ? R.drawable.ic_arrow_back : R.drawable.ic_arrow_drop_down);
        if (showAll) {
            renderSummary();
            renderTable();
        } else {
            renderPreviewSummary();
            renderPreview();
        }
    }

    private void renderSummary() {
        int lastDay = stats.days.size() - 1;
        binding.statsSummary.setText(getString(R.string.homework_stats_summary,
                stats.students.size(), stats.days.size(),
                lastDay < 0 ? 0 : stats.submittedIn(lastDay), stats.students.size()));
    }

    private void renderPreviewSummary() {
        int count = Math.min(stats.days.size(), PREVIEW_DAYS);
        int submitted = 0;
        int late = 0;
        int leave = 0;
        for (int i = stats.days.size() - count; i < stats.days.size(); i++) {
            submitted += stats.submittedIn(i);
            late += stats.days.get(i).lateCount;
            leave += stats.days.get(i).leaveCount;
        }
        binding.statsSummary.setText(getString(R.string.homework_preview_summary,
                count, submitted, count * stats.students.size(), late, leave));
    }

    private void renderPreview() {
        int start = Math.max(0, stats.days.size() - PREVIEW_DAYS);
        for (int i = stats.days.size() - 1; i >= start; i--) {
            binding.previewList.addView(previewRow(i));
        }
    }

    private View previewRow(int dayIndex) {
        HomeworkSummary day = stats.days.get(dayIndex);
        int total = stats.students.size();
        int submitted = stats.submittedIn(dayIndex);
        int late = day.lateCount;
        int leave = day.leaveCount;

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackgroundResource(R.drawable.bg_preview_row_ripple);
        card.setClickable(true);
        card.setOnClickListener(v -> openReport(day));
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        cardParams.bottomMargin = dp(8);
        card.setLayoutParams(cardParams);

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        card.addView(titleRow);

        TextView date = new TextView(this);
        date.setText(DayKey.label(day.createdAt));
        date.setTextSize(15f);
        date.setTextColor(ContextCompat.getColor(this, R.color.on_surface));
        date.setTypeface(date.getTypeface(), android.graphics.Typeface.BOLD);
        titleRow.addView(date, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView status = new TextView(this);
        status.setText(getString(R.string.homework_status, submitted, total));
        status.setTextSize(13f);
        status.setTextColor(ContextCompat.getColor(this, statusColor(submitted, total)));
        titleRow.addView(status);

        LinearLayout detailRow = new LinearLayout(this);
        detailRow.setOrientation(LinearLayout.HORIZONTAL);
        detailRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams detailParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        detailParams.topMargin = dp(4);
        card.addView(detailRow, detailParams);

        TextView note = new TextView(this);
        String text = day.note == null ? "" : day.note.trim();
        note.setText(text.isEmpty()
                ? getString(R.string.homework_preview_session, dayIndex + 1) : text);
        note.setTextSize(12f);
        note.setTextColor(ContextCompat.getColor(this, R.color.on_surface_variant));
        note.setMaxLines(1);
        note.setEllipsize(android.text.TextUtils.TruncateAt.END);
        detailRow.addView(note, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        if (late > 0) {
            TextView lateView = new TextView(this);
            lateView.setText(getString(R.string.homework_late_count, late));
            lateView.setTextSize(12f);
            lateView.setTextColor(ContextCompat.getColor(this, R.color.warning));
            detailRow.addView(lateView);
        }

        if (leave > 0) {
            TextView leaveView = new TextView(this);
            leaveView.setText(getString(R.string.homework_leave_count, leave));
            leaveView.setTextSize(12f);
            leaveView.setTextColor(ContextCompat.getColor(this, R.color.primary));
            LinearLayout.LayoutParams leaveParams = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            leaveParams.leftMargin = dp(6);
            detailRow.addView(leaveView, leaveParams);
        }

        LinearProgressIndicator progress = new LinearProgressIndicator(this);
        progress.setMax(Math.max(total, 1));
        progress.setProgressCompat(submitted, false);
        progress.setTrackThickness(dp(4));
        progress.setTrackStopIndicatorSize(0);
        progress.setIndicatorColor(ContextCompat.getColor(this, R.color.primary));
        progress.setTrackColor(ContextCompat.getColor(this, R.color.outline));
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(6));
        progressParams.topMargin = dp(10);
        card.addView(progress, progressParams);

        PreviewActionsBinding actions = PreviewActionsBinding.inflate(
                getLayoutInflater(), card, false);
        actions.previewActionNote.setOnClickListener(v -> editDayNote(day));
        actions.previewActionScan.setOnClickListener(v -> openScan(day));
        actions.previewActionReport.setOnClickListener(v -> openReport(day));
        actions.previewActionDelete.setOnClickListener(v -> confirmDeleteDay(day));
        card.addView(actions.getRoot());
        return card;
    }

    private int statusColor(int submitted, int total) {
        if (total > 0 && submitted >= total) {
            return R.color.success;
        }
        if (submitted <= 0) {
            return R.color.error;
        }
        return R.color.warning;
    }

    private void renderTable() {
        binding.leftColumn.addView(headerRow());
        binding.rightColumn.addView(headerDays());
        for (int row = 0; row < stats.students.size(); row++) {
            binding.leftColumn.addView(studentRow(row));
            binding.rightColumn.addView(statusRow(row));
        }
    }

    private LinearLayout headerRow() {
        LinearLayout row = tableRow();
        row.addView(cell(getString(R.string.student_no_index), width(44), headerHeight(),
                R.color.on_primary_container, true, false, R.drawable.bg_table_header));
        row.addView(cell(getString(R.string.student_no), width(72), headerHeight(),
                R.color.on_primary_container, true, false, R.drawable.bg_table_header));
        row.addView(cell(getString(R.string.student_name), width(76), headerHeight(),
                R.color.on_primary_container, true, false, R.drawable.bg_table_header));
        return row;
    }

    private LinearLayout headerDays() {
        LinearLayout row = tableRow();
        for (int day = 0; day < stats.days.size(); day++) {
            HomeworkSummary summary = stats.days.get(day);
            String label = DayKey.label(summary.createdAt);
            if (summary.note != null && !summary.note.trim().isEmpty()) {
                label += "\n" + summary.note.trim();
            }
            TextView view = cell(label, width(66), headerHeight(),
                    R.color.on_primary_container, true, true, R.drawable.bg_table_header);
            int index = day;
            view.setOnClickListener(v -> openReport(stats.days.get(index)));
            view.setOnLongClickListener(v -> {
                showDayMenu(v, index);
                return true;
            });
            row.addView(view);
        }
        return row;
    }

    private LinearLayout studentRow(int studentIndex) {
        Student student = stats.students.get(studentIndex);
        LinearLayout row = tableRow();
        row.addView(cell(String.valueOf(studentIndex + 1), width(44), rowHeight(),
                R.color.on_surface, false, false, R.drawable.bg_table_cell));
        row.addView(cell(student.studentNo == null ? "" : student.studentNo, width(72),
                rowHeight(), R.color.on_surface_variant, false, false,
                R.drawable.bg_table_cell));
        row.addView(cell(student.name == null ? "" : student.name, width(76), rowHeight(),
                R.color.on_surface, false, false, R.drawable.bg_table_cell));
        return row;
    }

    private LinearLayout statusRow(int studentIndex) {
        LinearLayout row = tableRow();
        for (int day = 0; day < stats.days.size(); day++) {
            int status = stats.statusAt(studentIndex, day);
            TextView view = cell(markOf(status), width(66), rowHeight(), colorOf(status),
                    true, true, R.drawable.bg_table_cell);
            int dayIndex = day;
            View.OnClickListener open = v -> showCellMenu(v, studentIndex, dayIndex);
            view.setOnClickListener(open);
            view.setOnLongClickListener(v -> {
                open.onClick(v);
                return true;
            });
            row.addView(view);
        }
        return row;
    }

    private static String markOf(int status) {
        if (status == Submission.STATUS_LEAVE) {
            return HomeworkStatsExporter.MARK_LEAVE;
        }
        if (status == Submission.STATUS_LATE) {
            return HomeworkStatsExporter.MARK_LATE;
        }
        if (status == Submission.STATUS_ON_TIME) {
            return HomeworkStatsExporter.MARK_ON_TIME;
        }
        return HomeworkStatsExporter.MARK_MISSING;
    }

    private int colorOf(int status) {
        if (status == Submission.STATUS_LEAVE) {
            return R.color.primary;
        }
        if (status == Submission.STATUS_LATE) {
            return R.color.warning;
        }
        if (status == Submission.STATUS_ON_TIME) {
            return R.color.success;
        }
        return R.color.error;
    }

    private LinearLayout tableRow() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private TextView cell(String text, int widthPx, int heightPx, int colorRes,
                          boolean centered, boolean caret, int backgroundRes) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(12f);
        int color = ContextCompat.getColor(this, colorRes);
        view.setTextColor(color);
        view.setMaxLines(2);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(widthPx, heightPx);
        params.rightMargin = dp(1);
        view.setLayoutParams(params);
        view.setPadding(dp(2), 0, dp(2), 0);
        view.setGravity(centered ? Gravity.CENTER : Gravity.START | Gravity.CENTER_VERTICAL);
        if (centered) {
            view.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        }
        view.setBackgroundResource(backgroundRes);
        if (caret) {
            Drawable icon = ContextCompat.getDrawable(this, R.drawable.ic_arrow_drop_down);
            if (icon != null) {
                icon = icon.mutate();
                icon.setBounds(0, 0, dp(9), dp(9));
                androidx.core.graphics.drawable.DrawableCompat.setTint(icon, color);
                view.setCompoundDrawables(null, null, icon, null);
                view.setCompoundDrawablePadding(dp(1));
            }
        }
        return view;
    }

    private int headerHeight() {
        return dp(46);
    }

    private int rowHeight() {
        return dp(38);
    }

    private int width(int dp) {
        return dp(dp);
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private void showCellMenu(View anchor, int studentIndex, int dayIndex) {
        int status = stats.statusAt(studentIndex, dayIndex);
        List<DropdownMenu.Item> options = new ArrayList<>();
        options.add(new DropdownMenu.Item(getString(R.string.cell_mark_on_time), 0,
                status == Submission.STATUS_ON_TIME));
        options.add(new DropdownMenu.Item(getString(R.string.cell_mark_late), 0,
                status == Submission.STATUS_LATE));
        options.add(new DropdownMenu.Item(getString(R.string.cell_mark_leave), 0,
                status == Submission.STATUS_LEAVE));
        if (status != HomeworkStats.MISSING) {
            options.add(new DropdownMenu.Item(getString(R.string.cell_clear), R.color.error));
        }
        DropdownMenu.show(anchor, null, options, index -> {
            if (index == 0) {
                saveStatus(studentIndex, dayIndex, Submission.STATUS_ON_TIME);
            } else if (index == 1) {
                saveStatus(studentIndex, dayIndex, Submission.STATUS_LATE);
            } else if (index == 2) {
                saveStatus(studentIndex, dayIndex, Submission.STATUS_LEAVE);
            } else if (index == 3) {
                clearStatus(studentIndex, dayIndex);
            }
        });
    }

    private void showDayMenu(View anchor, int dayIndex) {
        HomeworkSummary day = stats.days.get(dayIndex);
        List<DropdownMenu.Item> options = new ArrayList<>();
        options.add(new DropdownMenu.Item(getString(R.string.homework_note_action)));
        options.add(new DropdownMenu.Item(getString(R.string.action_scan_shortcut)));
        options.add(new DropdownMenu.Item(getString(R.string.action_unsubmitted_list)));
        options.add(new DropdownMenu.Item(getString(R.string.homework_delete_day), R.color.error));
        DropdownMenu.show(anchor, DayKey.label(day.createdAt), options, index -> {
            if (index == 0) {
                editDayNote(day);
            } else if (index == 1) {
                openScan(day);
            } else if (index == 2) {
                openReport(day);
            } else if (index == 3) {
                confirmDeleteDay(day);
            }
        });
    }

    private void editDayNote(HomeworkSummary day) {
        String hint = getString(R.string.homework_note_hint);
        Dialogs.promptText(this, DayKey.label(day.createdAt) + " · " + hint, hint,
                day.note, false, text -> repository.updateHomeworkNote(day.id, text,
                        new Callback<Void>() {
                            @Override
                            public void onSuccess(Void value) {
                                load();
                            }

                            @Override
                            public void onError(Throwable error) {
                                Dialogs.showError(HomeworkStatsActivity.this, error);
                            }
                        }));
    }

    private void confirmDeleteDay(HomeworkSummary day) {
        Dialogs.confirm(this, getString(R.string.action_delete),
                getString(R.string.homework_delete_day_confirm, DayKey.label(day.createdAt)),
                () -> repository.deleteHomework(day.id, new Callback<Void>() {
                    @Override
                    public void onSuccess(Void value) {
                        toast(getString(R.string.deleted));
                        load();
                    }

                    @Override
                    public void onError(Throwable error) {
                        Dialogs.showError(HomeworkStatsActivity.this, error);
                    }
                }));
    }

    private void openScan(HomeworkSummary day) {
        Intent intent = new Intent(this, ScanActivity.class);
        intent.putExtra(ScanActivity.EXTRA_HOMEWORK_ID, day.id);
        intent.putExtra(ScanActivity.EXTRA_CLASS_ID, classId);
        intent.putExtra(ScanActivity.EXTRA_CLASS_NAME, className);
        intent.putExtra(ScanActivity.EXTRA_HOMEWORK_TITLE,
                itemTitle + " · " + DayKey.label(day.createdAt));
        startActivity(intent);
    }

    private void openReport(HomeworkSummary day) {
        Intent intent = new Intent(this, ReportActivity.class);
        intent.putExtra(ReportActivity.EXTRA_HOMEWORK_ID, day.id);
        intent.putExtra(ReportActivity.EXTRA_CLASS_ID, classId);
        intent.putExtra(ReportActivity.EXTRA_CLASS_NAME, className);
        intent.putExtra(ReportActivity.EXTRA_HOMEWORK_TITLE,
                itemTitle + " · " + DayKey.label(day.createdAt));
        intent.putExtra(ReportActivity.EXTRA_SUBJECT, day.subject);
        startActivity(intent);
    }

    private void saveStatus(int studentIndex, int dayIndex, int status) {
        long homeworkId = stats.days.get(dayIndex).id;
        long studentId = stats.students.get(studentIndex).id;
        repository.recordSubmission(homeworkId, studentId, status, new Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean value) {
                toast(getString(R.string.cell_saved));
                load();
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(HomeworkStatsActivity.this, error);
            }
        });
    }

    private void clearStatus(int studentIndex, int dayIndex) {
        long homeworkId = stats.days.get(dayIndex).id;
        long studentId = stats.students.get(studentIndex).id;
        repository.undoSubmission(homeworkId, studentId, new Callback<Void>() {
            @Override
            public void onSuccess(Void value) {
                toast(getString(R.string.cell_saved));
                load();
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(HomeworkStatsActivity.this, error);
            }
        });
    }

    private void addDay() {
        Dialogs.promptText(this, getString(R.string.homework_add_day),
                getString(R.string.homework_note_hint), "", false, text ->
                        repository.addHomeworkDay(classId, itemTitle, null, text,
                                new Callback<Long>() {
                                    @Override
                                    public void onSuccess(Long value) {
                                        toast(getString(R.string.homework_add_day_done));
                                        load();
                                    }

                                    @Override
                                    public void onError(Throwable error) {
                                        Dialogs.showError(HomeworkStatsActivity.this, error);
                                    }
                                }));
    }

    private void renameItem() {
        Dialogs.promptText(this, getString(R.string.homework_rename_item),
                getString(R.string.homework_item_name_hint), itemTitle, true, text ->
                        repository.renameHomeworkItem(classId, itemTitle, text,
                                new Callback<Void>() {
                                    @Override
                                    public void onSuccess(Void value) {
                                        itemTitle = text;
                                        toast(getString(R.string.saved));
                                        load();
                                    }

                                    @Override
                                    public void onError(Throwable error) {
                                        Dialogs.showError(HomeworkStatsActivity.this, error);
                                    }
                                }));
    }

    private void deleteItem() {
        if (stats == null) {
            return;
        }
        Dialogs.confirm(this, getString(R.string.action_delete),
                getString(R.string.homework_delete_item_confirm, itemTitle, stats.days.size()),
                () -> repository.deleteHomeworkItem(classId, itemTitle, new Callback<Void>() {
                    @Override
                    public void onSuccess(Void value) {
                        toast(getString(R.string.deleted));
                        finish();
                    }

                    @Override
                    public void onError(Throwable error) {
                        Dialogs.showError(HomeworkStatsActivity.this, error);
                    }
                }));
    }

    private void exportStats() {
        if (stats == null || stats.isEmpty()) {
            toast(getString(R.string.homework_stats_empty));
            return;
        }
        List<HomeworkStats> single = java.util.Collections.singletonList(stats);
        StatsExport.promptAndExport(this, repository, single, className, classId, className,
                binding.exportButton);
    }
}
