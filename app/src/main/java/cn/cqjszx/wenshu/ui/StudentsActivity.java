package cn.cqjszx.wenshu.ui;

import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.MenuItem;
import android.view.View;
import android.widget.PopupMenu;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.databinding.ActivityStudentsBinding;
import cn.cqjszx.wenshu.ui.adapter.StudentAdapter;
import cn.cqjszx.wenshu.util.Callback;

public class StudentsActivity extends BaseActivity implements StudentAdapter.Listener {

    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";
    public static final String EXTRA_AUTO_IMPORT = "extra_auto_import";

    private ActivityStudentsBinding binding;
    private StudentAdapter adapter;
    private AppRepository repository;
    private long classId;
    private String className;
    private String query = "";
    private boolean autoImportLaunched;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityStudentsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        classId = getIntent().getLongExtra(EXTRA_CLASS_ID, -1L);
        className = getIntent().getStringExtra(EXTRA_CLASS_NAME);
        repository = WenShuApp.get().repository();
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.toolbar.inflateMenu(R.menu.menu_students);
        binding.toolbar.setOnMenuItemClickListener(this::onMenuItemClick);

        adapter = new StudentAdapter(this);
        binding.studentList.setLayoutManager(new LinearLayoutManager(this));
        binding.studentList.setAdapter(adapter);

        binding.addStudentFab.setOnClickListener(v -> addStudent());
        binding.emptyStudentButton.setOnClickListener(v -> addStudent());

        binding.searchInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                query = s == null ? "" : s.toString().trim();
                load();
            }
        });

        if (getIntent().getBooleanExtra(EXTRA_AUTO_IMPORT, false)) {
            binding.getRoot().post(() -> {
                if (!autoImportLaunched) {
                    autoImportLaunched = true;
                    openImport();
                }
            });
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
        cn.cqjszx.wenshu.util.AutoSync.request();
    }

    private void addStudent() {
        Dialogs.promptStudent(this, null,
                (no, name) -> repository.addStudent(classId, no, name, new Callback<Long>() {
                    @Override
                    public void onSuccess(Long value) {
                        toast(getString(R.string.saved));
                        load();
                    }

                    @Override
                    public void onError(Throwable error) {
                        toast(error.getMessage());
                    }
                }));
    }

    private void load() {
        repository.listStudents(classId, new Callback<List<Student>>() {
            @Override
            public void onSuccess(List<Student> value) {
                java.util.List<Student> filtered = new java.util.ArrayList<>();
                if (value != null) {
                    for (Student student : value) {
                        if (cn.cqjszx.wenshu.util.PinyinUtils.matches(
                                student.name, student.studentNo, query)) {
                            filtered.add(student);
                        }
                    }
                }
                adapter.submit(filtered);
                boolean empty = filtered.isEmpty();
                binding.emptyState.setVisibility(empty ? View.VISIBLE : View.GONE);
                binding.studentList.setVisibility(empty ? View.GONE : View.VISIBLE);
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(StudentsActivity.this, error);
            }
        });
    }

    private boolean onMenuItemClick(MenuItem item) {
        if (item.getItemId() == R.id.action_import_students) {
            openImport();
            return true;
        }
        return false;
    }

    private void openImport() {
        Intent intent = new Intent(this, ImportActivity.class);
        intent.putExtra(ImportActivity.EXTRA_CLASS_ID, classId);
        intent.putExtra(ImportActivity.EXTRA_CLASS_NAME, className);
        startActivity(intent);
    }

    @Override
    public void onMore(Student item, View anchor) {
        PopupMenu popup = new PopupMenu(this, anchor);
        popup.getMenu().add(0, 1, 0, R.string.action_edit);
        popup.getMenu().add(0, 2, 1, R.string.action_delete);
        popup.setOnMenuItemClickListener(menuItem -> {
            if (menuItem.getItemId() == 1) {
                Dialogs.promptStudent(this, item, (no, name) -> {
                    item.studentNo = no;
                    item.name = name;
                    repository.updateStudent(item, new Callback<Void>() {
                        @Override
                        public void onSuccess(Void value) {
                            toast(getString(R.string.saved));
                            load();
                        }

                        @Override
                        public void onError(Throwable error) {
                            toast(error.getMessage());
                        }
                    });
                });
                return true;
            }
            if (menuItem.getItemId() == 2) {
                Dialogs.confirm(this, getString(R.string.action_delete),
                        getString(R.string.student_delete_confirm, item.name), () ->
                                repository.deleteStudent(item, new Callback<Void>() {
                                    @Override
                                    public void onSuccess(Void value) {
                                        toast(getString(R.string.deleted));
                                        load();
                                    }

                                    @Override
                                    public void onError(Throwable error) {
                                        toast(error.getMessage());
                                    }
                                }));
                return true;
            }
            return false;
        });
        popup.show();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
    }
}
