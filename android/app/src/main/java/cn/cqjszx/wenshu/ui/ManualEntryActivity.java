package cn.cqjszx.wenshu.ui;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.Submission;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.databinding.ActivityManualEntryBinding;
import cn.cqjszx.wenshu.ui.adapter.StudentAdapter;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.DayKey;
import cn.cqjszx.wenshu.util.PinyinUtils;

/**
 * 二维码丢了也能录入：输入学号、姓名、全拼或首字母，挑中即算交。
 *
 * <p>匹配强度由 {@link PinyinUtils#rank} 给出，精确命中排最前；
 * 输入框回车时如果已经很明确，直接记那一位，省掉一次点击。
 */
public class ManualEntryActivity extends BaseActivity implements StudentAdapter.PickListener {

    public static final String EXTRA_HOMEWORK_ID = "extra_homework_id";
    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_DAY_AT = "extra_day_at";
    public static final String EXTRA_ITEM_TITLE = "extra_item_title";

    /** 达到这个分数就连点击都省了，回车直接记。 */
    private static final int CONFIRM_SCORE = 76;

    private ActivityManualEntryBinding binding;
    private AppRepository repository;
    private StudentAdapter adapter;
    private long homeworkId;
    private long classId;
    private long dayAt;
    private String itemTitle;

    private final List<Student> students = new ArrayList<>();
    private final Set<Long> submittedIds = new HashSet<>();
    private List<Student> ranked = new ArrayList<>();
    private int submittedCount;
    private int totalStudents;

    private final TextWatcher watcher = new TextWatcher() {
        @Override
        public void beforeTextChanged(CharSequence s, int start, int count, int after) {
        }

        @Override
        public void onTextChanged(CharSequence s, int start, int before, int count) {
        }

        @Override
        public void afterTextChanged(Editable s) {
            filter(s == null ? "" : s.toString());
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityManualEntryBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        homeworkId = getIntent().getLongExtra(EXTRA_HOMEWORK_ID, -1L);
        classId = getIntent().getLongExtra(EXTRA_CLASS_ID, -1L);
        dayAt = getIntent().getLongExtra(EXTRA_DAY_AT, 0L);
        itemTitle = getIntent().getStringExtra(EXTRA_ITEM_TITLE);
        repository = WenShuApp.get().repository();

        binding.toolbar.setTitle(itemTitle == null
                ? getString(R.string.manual_title) : itemTitle);
        binding.toolbar.setNavigationOnClickListener(v -> finish());

        adapter = new StudentAdapter(null);
        adapter.setPickListener(this);
        adapter.setSubmittedIds(submittedIds);
        binding.candidateList.setLayoutManager(new LinearLayoutManager(this));
        binding.candidateList.setAdapter(adapter);
        binding.candidateList.setHasFixedSize(true);

        binding.searchInput.addTextChangedListener(watcher);
        binding.searchInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEARCH
                    || actionId == EditorInfo.IME_ACTION_DONE) {
                confirmTopMatch();
                return true;
            }
            return false;
        });

        binding.getRoot().post(() -> {
            binding.searchInput.requestFocus();
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) {
                imm.showSoftInput(binding.searchInput, InputMethodManager.SHOW_IMPLICIT);
            }
        });

        loadStudents();
        loadSubmittedIds();
        refreshSummary();
    }

    private void loadSubmittedIds() {
        repository.listSubmitted(homeworkId, classId, new Callback<List<Student>>() {
            @Override
            public void onSuccess(List<Student> value) {
                submittedIds.clear();
                if (value != null) {
                    for (Student student : value) {
                        submittedIds.add(student.id);
                    }
                }
                adapter.setSubmittedIds(submittedIds);
            }

            @Override
            public void onError(Throwable error) {
            }
        });
    }

    private void loadStudents() {
        repository.listStudents(classId, new Callback<List<Student>>() {
            @Override
            public void onSuccess(List<Student> value) {
                students.clear();
                if (value != null) {
                    students.addAll(value);
                }
                totalStudents = students.size();
                filter(binding.searchInput.getText() == null
                        ? "" : binding.searchInput.getText().toString());
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(ManualEntryActivity.this, error);
            }
        });
    }

    private void refreshSummary() {
        repository.loadHomeworkSummary(classId, homeworkId, new Callback<HomeworkSummary>() {
            @Override
            public void onSuccess(HomeworkSummary value) {
                if (value == null) {
                    return;
                }
                submittedCount = value.submittedCount;
                totalStudents = value.totalStudents;
                binding.manualStatus.setText(getString(R.string.manual_status,
                        DayKey.label(value.createdAt), submittedCount, totalStudents));
            }

            @Override
            public void onError(Throwable error) {
                // 计数失败不影响录入
            }
        });
    }

    private void filter(String query) {
        String keyword = query == null ? "" : query.trim();
        List<Student> matched = new ArrayList<>();
        List<Integer> scores = new ArrayList<>();
        for (Student student : students) {
            int score = PinyinUtils.rank(student.name, student.studentNo, keyword);
            if (score > 0) {
                matched.add(student);
                scores.add(score);
            }
        }
        // 同分时按座位号保持名单顺序
        Integer[] order = new Integer[matched.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(order, (a, b) -> {
            int diff = scores.get(b) - scores.get(a);
            if (diff != 0) {
                return diff;
            }
            return Integer.compare(matched.get(a).seatNo, matched.get(b).seatNo);
        });
        List<Student> sorted = new ArrayList<>(matched.size());
        for (int index : order) {
            sorted.add(matched.get(index));
        }
        ranked = sorted;
        adapter.submit(sorted);
        boolean empty = sorted.isEmpty();
        binding.candidateEmpty.setVisibility(empty ? android.view.View.VISIBLE
                : android.view.View.GONE);
        binding.candidateList.setVisibility(empty ? android.view.View.GONE
                : android.view.View.VISIBLE);
        binding.searchLayout.setError(empty && !keyword.isEmpty()
                ? getString(R.string.manual_no_match) : null);
    }

    private void confirmTopMatch() {
        if (ranked.isEmpty()) {
            return;
        }
        Student top = ranked.get(0);
        boolean confident = ranked.size() == 1
                || PinyinUtils.rank(top.name, top.studentNo, text()) >= CONFIRM_SCORE;
        if (confident) {
            onPick(top);
        }
    }

    private String text() {
        return binding.searchInput.getText() == null
                ? "" : binding.searchInput.getText().toString();
    }

    @Override
    public void onPick(Student item) {
        int status = DayKey.isLate(dayAt, 0)
                ? Submission.STATUS_LATE : Submission.STATUS_ON_TIME;
        repository.recordSubmission(classId, homeworkId, item.id, status,
                new Callback<Boolean>() {
            @Override
            public void onSuccess(Boolean created) {
                toast(getString(Boolean.TRUE.equals(created)
                        ? R.string.manual_recorded : R.string.manual_already, item.name));
                submittedIds.add(item.id);
                adapter.markSubmitted(item.id);
                refreshSummary();
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(ManualEntryActivity.this, error);
            }
        });
    }

    /** 供扫码页在手动录入后回到前台刷新用。 */
    static Intent intent(android.content.Context context, long homeworkId, long classId,
                         long dayAt, String itemTitle) {
        Intent intent = new Intent(context, ManualEntryActivity.class);
        intent.putExtra(EXTRA_HOMEWORK_ID, homeworkId);
        intent.putExtra(EXTRA_CLASS_ID, classId);
        intent.putExtra(EXTRA_DAY_AT, dayAt);
        intent.putExtra(EXTRA_ITEM_TITLE, itemTitle);
        return intent;
    }

    @Override
    protected void onDestroy() {
        binding.searchInput.removeTextChangedListener(watcher);
        super.onDestroy();
    }
}
