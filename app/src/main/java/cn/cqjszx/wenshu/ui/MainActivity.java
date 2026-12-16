package cn.cqjszx.wenshu.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;

import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.data.entity.ClassSummary;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.databinding.ActivityMainBinding;
import cn.cqjszx.wenshu.net.SyncEngine;
import cn.cqjszx.wenshu.ui.adapter.ClassAdapter;
import cn.cqjszx.wenshu.ui.widget.DropdownMenu;
import cn.cqjszx.wenshu.util.AppExecutors;

public class MainActivity extends BaseActivity implements ClassAdapter.Listener {

    private static final long CLOUD_BADGE_INTERVAL_MS = 20_000L;

    private ActivityMainBinding binding;
    private ClassAdapter adapter;
    private AppRepository repository;
    private AppPrefs prefs;
    private UpdateController updates;
    private AlertDialog busyDialog;
    private boolean autoUpdateChecked;
    private List<ClassSummary> lastClasses = new ArrayList<>();
    private long cloudBadgeAt;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityMainBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        WenShuApp app = WenShuApp.get();
        repository = app.repository();
        prefs = app.prefs();
        updates = new UpdateController(this, prefs);
        // 旋转屏幕恢复页面时不再重复检查，重新打开应用才查
        autoUpdateChecked = savedInstanceState != null;

        binding.toolbar.inflateMenu(R.menu.menu_main);
        binding.toolbar.setOnMenuItemClickListener(this::onMenuItemClick);

        adapter = new ClassAdapter(this);
        binding.classList.setLayoutManager(new LinearLayoutManager(this));
        binding.classList.setAdapter(adapter);
        binding.classList.setHasFixedSize(true);
        binding.classList.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(RecyclerView recyclerView, int dx, int dy) {
                binding.bottomHero.onListScrolled(dx, dy);
            }
        });

        binding.addClassFab.setOnClickListener(v -> createClass());
        binding.emptyImportButton.setOnClickListener(v -> startImport(v));
        binding.navClasses.setOnClickListener(v -> {
            binding.classList.smoothScrollToPosition(0);
            refresh();
        });
        binding.heroImport.setOnClickListener(v -> startImport(v));
        binding.heroImportButton.setOnClickListener(v -> startImport(v));
        binding.navCloud.setOnClickListener(v -> openCloudFiles());

        if (!WenShuApp.get().authManager().isLoggedIn()
                && !prefs.isAuthSkipped()) {
            startActivity(new Intent(this, PhoneAuthActivity.class));
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        binding.bottomHero.setMotionPaused(false);
        refresh();
        cn.cqjszx.wenshu.util.AutoSync.request();
        updates.onResume();
        if (!autoUpdateChecked) {
            autoUpdateChecked = true;
            updates.checkOnLaunch();
        }
    }

    @Override
    protected void onPause() {
        binding.bottomHero.setMotionPaused(true);
        super.onPause();
    }

    private void refresh() {
        repository.listClassSummaries(new cn.cqjszx.wenshu.util.Callback<List<ClassSummary>>() {
            @Override
            public void onSuccess(List<ClassSummary> value) {
                lastClasses = value == null ? new ArrayList<>() : value;
                adapter.submit(lastClasses);
                int students = 0;
                for (ClassSummary summary : lastClasses) {
                    students += summary.studentCount;
                }
                binding.overviewClasses.setText(String.valueOf(lastClasses.size()));
                binding.overviewStudents.setText(String.valueOf(students));
                binding.emptyState.setVisibility(lastClasses.isEmpty()
                        ? View.VISIBLE : View.GONE);
                binding.classList.setVisibility(lastClasses.isEmpty()
                        ? View.GONE : View.VISIBLE);
            }

            @Override
            public void onError(Throwable error) {
                Dialogs.showError(MainActivity.this, error);
            }
        });
        repository.pendingSyncCount(new cn.cqjszx.wenshu.util.Callback<Integer>() {
            @Override
            public void onSuccess(Integer value) {
                binding.overviewPending.setText(String.valueOf(value == null ? 0 : value));
            }

            @Override
            public void onError(Throwable error) {
                binding.overviewPending.setText("0");
            }
        });
        refreshCloudBadge();
    }

    /** 云空间入口在底部 hero 栏，徽标显示账号下的文件数，失败时保持原样不打扰首页。 */
    private void refreshCloudBadge() {
        if (!prefs.isLoggedIn()) {
            binding.navCloudBadge.setVisibility(View.GONE);
            return;
        }
        long now = System.currentTimeMillis();
        if (now - cloudBadgeAt < CLOUD_BADGE_INTERVAL_MS) {
            return;
        }
        cloudBadgeAt = now;
        AppExecutors executors = WenShuApp.get().executors();
        executors.disk(() -> {
            int fileCount;
            try {
                fileCount = WenShuApp.get().cloudFiles().storage().fileCount;
            } catch (Throwable error) {
                return;
            }
            int count = fileCount;
            executors.main(() -> showCloudBadge(count));
        });
    }

    private void showCloudBadge(int fileCount) {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (fileCount <= 0) {
            binding.navCloudBadge.setVisibility(View.GONE);
            return;
        }
        binding.navCloudBadge.setText(fileCount > 99 ? "99+" : String.valueOf(fileCount));
        binding.navCloudBadge.setContentDescription(
                getString(R.string.cloud_badge_desc, fileCount));
        binding.navCloudBadge.setVisibility(View.VISIBLE);
    }

    private void openCloudFiles() {
        // 回到首页时立即刷新徽标，避免刚删完文件还显示旧数量
        cloudBadgeAt = 0L;
        startActivity(new Intent(this, CloudFilesActivity.class));
    }

    private boolean onMenuItemClick(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_settings) {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        }
        if (id == R.id.action_sync) {
            startSync();
            return true;
        }
        if (id == R.id.action_import) {
            startImport(binding.toolbar);
            return true;
        }
        if (id == R.id.action_subject_export) {
            startActivity(new Intent(this, SubjectExportActivity.class));
            return true;
        }
        return false;
    }

    private void createClass() {
        Dialogs.promptClass(this, null, (name, grade) -> repository.createClass(name,
                grade.isEmpty() ? null : grade,
                new cn.cqjszx.wenshu.util.Callback<Long>() {
                    @Override
                    public void onSuccess(Long value) {
                        toast(getString(R.string.saved));
                        refresh();
                    }

                    @Override
                    public void onError(Throwable error) {
                        Dialogs.showError(MainActivity.this, error);
                    }
                }));
    }

    @Override
    public void onOpen(ClassSummary item) {
        Intent intent = new Intent(this, ClassDetailActivity.class);
        intent.putExtra(ClassDetailActivity.EXTRA_CLASS_ID, item.id);
        intent.putExtra(ClassDetailActivity.EXTRA_CLASS_NAME, item.name);
        startActivity(intent);
    }

    @Override
    public void onImport(ClassSummary item) {
        openImport(item.id, item.name);
    }

    @Override
    public void onMore(ClassSummary item, View anchor) {
        java.util.List<DropdownMenu.Item> options = new java.util.ArrayList<>();
        options.add(new DropdownMenu.Item(getString(R.string.action_edit)));
        options.add(new DropdownMenu.Item(getString(R.string.action_delete), R.color.error));
        DropdownMenu.show(anchor, null, options, index -> {
            if (index == 0) {
                repository.loadClass(item.id,
                        new cn.cqjszx.wenshu.util.Callback<cn.cqjszx.wenshu.data.entity.SchoolClass>() {
                            @Override
                            public void onSuccess(cn.cqjszx.wenshu.data.entity.SchoolClass value) {
                                Dialogs.promptClass(MainActivity.this, value, (name, grade) -> {
                                    value.name = name;
                                    value.grade = grade.isEmpty() ? null : grade;
                                    repository.updateClass(value,
                                            new cn.cqjszx.wenshu.util.Callback<Void>() {
                                                @Override
                                                public void onSuccess(Void ignored) {
                                                    toast(getString(R.string.saved));
                                                    refresh();
                                                }

                                                @Override
                                                public void onError(Throwable error) {
                                                    Dialogs.showError(MainActivity.this, error);
                                                }
                                            });
                                });
                            }

                            @Override
                            public void onError(Throwable error) {
                                Dialogs.showError(MainActivity.this, error);
                            }
                        });
                return;
            }
            if (index == 1) {
                Dialogs.confirm(this, getString(R.string.action_delete),
                        getString(R.string.class_delete_confirm, item.name), () ->
                                repository.deleteClass(item.id,
                                        new cn.cqjszx.wenshu.util.Callback<Void>() {
                                            @Override
                                            public void onSuccess(Void ignored) {
                                                toast(getString(R.string.deleted));
                                                refresh();
                                            }

                                            @Override
                                            public void onError(Throwable error) {
                                                Dialogs.showError(MainActivity.this, error);
                                            }
                                        }));
            }
        });
    }

    // ------------------------------------------------------------------ 导入

    private void startImport(View anchor) {
        if (lastClasses.isEmpty()) {
            repository.listClassSummaries(
                    new cn.cqjszx.wenshu.util.Callback<List<ClassSummary>>() {
                        @Override
                        public void onSuccess(List<ClassSummary> value) {
                            if (value == null || value.isEmpty()) {
                                toast("请先新建班级，再导入学生名单");
                                createClass();
                            } else {
                                lastClasses = value;
                                chooseClassAndImport(anchor);
                            }
                        }

                        @Override
                        public void onError(Throwable error) {
                            Dialogs.showError(MainActivity.this, error);
                        }
                    });
            return;
        }
        chooseClassAndImport(anchor);
    }

    private void chooseClassAndImport(View anchor) {
        if (lastClasses.size() == 1) {
            ClassSummary only = lastClasses.get(0);
            openImport(only.id, only.name);
            return;
        }
        java.util.List<DropdownMenu.Item> options = new java.util.ArrayList<>();
        for (ClassSummary summary : lastClasses) {
            options.add(new DropdownMenu.Item(summary.name));
        }
        DropdownMenu.show(anchor, getString(R.string.import_choose_class), options, index -> {
            ClassSummary selected = lastClasses.get(index);
            openImport(selected.id, selected.name);
        });
    }

    private void openImport(long classId, String className) {
        Intent intent = new Intent(this, ImportActivity.class);
        intent.putExtra(ImportActivity.EXTRA_CLASS_ID, classId);
        intent.putExtra(ImportActivity.EXTRA_CLASS_NAME, className);
        startActivity(intent);
    }

    // ------------------------------------------------------------------ 同步

    private void startSync() {
        if (!prefs.isLoggedIn()) {
            toast(getString(R.string.sync_need_login));
            startActivity(new Intent(this, SettingsActivity.class));
            return;
        }
        busyDialog = BusyDialog.show(this, getString(R.string.sync_running));
        WenShuApp.get().syncEngine().sync(new cn.cqjszx.wenshu.util.Callback<SyncEngine.SyncResult>() {
            @Override
            public void onSuccess(SyncEngine.SyncResult value) {
                BusyDialog.dismiss(busyDialog);
                toast(getString(R.string.sync_success, value.uploaded, value.downloaded));
                refresh();
            }

            @Override
            public void onError(Throwable error) {
                BusyDialog.dismiss(busyDialog);
                toast(getString(R.string.sync_failed,
                        error.getMessage() == null ? "未知错误" : error.getMessage()));
            }
        });
    }

    @Override
    protected void onDestroy() {
        BusyDialog.dismiss(busyDialog);
        if (updates != null) {
            updates.destroy();
        }
        super.onDestroy();
    }
}
