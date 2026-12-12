package cn.cqjszx.wenshu.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.MenuItem;
import android.view.View;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.recyclerview.widget.LinearLayoutManager;

import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.cloud.CloudFile;
import cn.cqjszx.wenshu.cloud.CloudFilesClient;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.databinding.ActivityCloudFilesBinding;
import cn.cqjszx.wenshu.net.SyncException;
import cn.cqjszx.wenshu.ui.adapter.CloudFileAdapter;
import cn.cqjszx.wenshu.util.AppExecutors;
import cn.cqjszx.wenshu.util.MediaStoreExport;
import cn.cqjszx.wenshu.util.StudentImporter;

/**
 * 云存储空间：列出当前账号上传过的导出文件，支持下载到「下载/文枢」、删除与上传本地文件。
 *
 * <p>文件本身只保存在服务端站点目录里且被 nginx 拒绝直连，列表与下载都必须带登录令牌。
 */
public class CloudFilesActivity extends BaseActivity implements CloudFileAdapter.Listener {

    private ActivityCloudFilesBinding binding;
    private AppPrefs prefs;
    private CloudFilesClient client;
    private AppExecutors executors;
    private CloudFileAdapter adapter;
    private AlertDialog busyDialog;
    private boolean loading;

    private final ActivityResultLauncher<String[]> filePicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), uri -> {
                if (uri != null) {
                    upload(uri);
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityCloudFilesBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        WenShuApp app = WenShuApp.get();
        prefs = app.prefs();
        client = app.cloudFiles();
        executors = app.executors();

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.toolbar.inflateMenu(R.menu.menu_cloud_files);
        binding.toolbar.setOnMenuItemClickListener(this::onMenuItemClick);

        adapter = new CloudFileAdapter(this);
        binding.cloudList.setLayoutManager(new LinearLayoutManager(this));
        binding.cloudList.setAdapter(adapter);
    }

    @Override
    protected void onResume() {
        super.onResume();
        load();
    }

    private boolean onMenuItemClick(MenuItem item) {
        int id = item.getItemId();
        if (id == R.id.action_refresh) {
            load();
            return true;
        }
        if (id == R.id.action_upload) {
            pickFile();
            return true;
        }
        return false;
    }

    private void pickFile() {
        if (!prefs.isLoggedIn()) {
            toast(getString(R.string.cloud_login_required));
            return;
        }
        try {
            filePicker.launch(new String[]{"*/*"});
        } catch (RuntimeException error) {
            toast("当前设备没有可用的文件选择器");
        }
    }

    private void load() {
        if (loading) {
            return;
        }
        if (!prefs.isLoggedIn()) {
            adapter.submit(null);
            resetQuota();
            binding.cloudQuotaCard.setVisibility(View.GONE);
            showState(getString(R.string.cloud_login_required),
                    getString(R.string.cloud_login_hint),
                    getString(R.string.cloud_login_action), this::openLogin);
            return;
        }
        loading = true;
        busyDialog = BusyDialog.show(this, getString(R.string.cloud_loading));
        executors.disk(() -> {
            try {
                CloudFilesClient.Page page = client.list(100, "", "");
                executors.main(() -> {
                    loading = false;
                    BusyDialog.dismiss(busyDialog);
                    render(page);
                });
            } catch (Throwable error) {
                executors.main(() -> {
                    loading = false;
                    BusyDialog.dismiss(busyDialog);
                    showLoadError(error);
                });
            }
        });
    }

    /** 令牌过期和网络故障分开提示：前者一点就能重新登录，后者只能重试。 */
    private void showLoadError(Throwable error) {
        adapter.submit(null);
        resetQuota();
        binding.cloudQuotaCard.setVisibility(View.GONE);
        if (error instanceof SyncException && ((SyncException) error).isAuthFailure()) {
            showState(getString(R.string.cloud_session_expired),
                    getString(R.string.cloud_login_hint),
                    getString(R.string.cloud_login_action), this::openLogin);
            return;
        }
        String detail = error == null || error.getMessage() == null
                ? getString(R.string.cloud_error_hint) : error.getMessage();
        showState(getString(R.string.cloud_error_title), detail,
                getString(R.string.cloud_retry), this::load);
    }

    private void openLogin() {
        startActivity(new Intent(this, PhoneAuthActivity.class));
    }

    private void resetQuota() {
        binding.cloudUsage.setText("");
        binding.cloudCount.setText("");
        binding.cloudProgress.setProgress(0);
    }

    private void render(CloudFilesClient.Page page) {
        List<CloudFile> files = page.files;
        adapter.submit(files);
        binding.cloudQuotaCard.setVisibility(View.VISIBLE);
        CloudFilesClient.Storage storage = page.storage;
        if (storage.quotaBytes > 0) {
            binding.cloudProgress.setProgress(storage.percent());
            binding.cloudUsage.setText(getString(R.string.cloud_usage,
                    formatSize(storage.usedBytes), formatSize(storage.quotaBytes)));
            binding.cloudCount.setText(getString(R.string.cloud_count, storage.fileCount));
        } else {
            binding.cloudProgress.setProgress(0);
            binding.cloudUsage.setText("");
            binding.cloudCount.setText(getString(R.string.cloud_count, files.size()));
        }
        boolean empty = files.isEmpty();
        if (!empty) {
            binding.cloudList.setVisibility(View.VISIBLE);
            binding.cloudEmpty.setVisibility(View.GONE);
            return;
        }
        showState(getString(R.string.cloud_empty), getString(R.string.cloud_empty_hint),
                getString(R.string.cloud_upload), this::pickFile);
    }

    private void showState(String title, String hint, String actionText, Runnable action) {
        binding.cloudList.setVisibility(View.GONE);
        binding.cloudEmpty.setVisibility(View.VISIBLE);
        binding.cloudEmptyTitle.setText(title);
        binding.cloudEmptyHint.setText(hint);
        if (action == null || actionText == null) {
            binding.cloudEmptyAction.setVisibility(View.GONE);
            binding.cloudEmptyAction.setOnClickListener(null);
            return;
        }
        binding.cloudEmptyAction.setText(actionText);
        binding.cloudEmptyAction.setOnClickListener(v -> action.run());
        binding.cloudEmptyAction.setVisibility(View.VISIBLE);
    }

    private void upload(Uri uri) {
        String displayName = StudentImporter.queryDisplayName(this, uri);
        if (displayName == null || displayName.isEmpty()) {
            displayName = "云端上传文件";
        }
        final String name = displayName;
        busyDialog = BusyDialog.show(this, getString(R.string.cloud_uploading));
        executors.disk(() -> {
            try {
                client.upload(this, uri, name, CloudFilesClient.categoryOf(name), "", "");
                executors.main(() -> {
                    BusyDialog.dismiss(busyDialog);
                    toast(getString(R.string.cloud_upload_done));
                    load();
                });
            } catch (Throwable error) {
                executors.main(() -> {
                    BusyDialog.dismiss(busyDialog);
                    toast(getString(R.string.cloud_upload_failed,
                            error.getMessage() == null ? "未知错误" : error.getMessage()));
                });
            }
        });
    }

    @Override
    public void onDownload(CloudFile file) {
        busyDialog = BusyDialog.show(this, getString(R.string.cloud_downloading));
        executors.disk(() -> {
            try {
                byte[] data = client.download(file.remoteId);
                String mime = file.mime == null || file.mime.isEmpty()
                        ? CloudFilesClient.mimeOf(file.displayName) : file.mime;
                MediaStoreExport.saveBinary(this, file.displayName, mime, data);
                executors.main(() -> {
                    BusyDialog.dismiss(busyDialog);
                    toast(getString(R.string.cloud_saved, file.displayName));
                });
            } catch (Throwable error) {
                executors.main(() -> {
                    BusyDialog.dismiss(busyDialog);
                    toast(error.getMessage() == null
                            ? getString(R.string.cloud_download_failed)
                            : error.getMessage());
                });
            }
        });
    }

    @Override
    public void onDelete(CloudFile file) {
        Dialogs.confirm(this, getString(R.string.cloud_delete),
                getString(R.string.cloud_delete_confirm, file.displayName), () -> {
                    busyDialog = BusyDialog.show(this, getString(R.string.cloud_deleting));
                    executors.disk(() -> {
                        try {
                            client.delete(file.remoteId);
                            executors.main(() -> {
                                BusyDialog.dismiss(busyDialog);
                                toast(getString(R.string.deleted));
                                load();
                            });
                        } catch (Throwable error) {
                            executors.main(() -> {
                                BusyDialog.dismiss(busyDialog);
                                toast(error.getMessage() == null
                                        ? getString(R.string.error_title)
                                        : error.getMessage());
                            });
                        }
                    });
                });
    }

    private String formatSize(long bytes) {
        if (bytes >= 1024L * 1024L * 1024L) {
            return String.format(java.util.Locale.CHINA, "%.2f GB",
                    bytes / 1024f / 1024f / 1024f);
        }
        if (bytes >= 1024L * 1024L) {
            return String.format(java.util.Locale.CHINA, "%.1f MB", bytes / 1024f / 1024f);
        }
        if (bytes >= 1024L) {
            return String.format(java.util.Locale.CHINA, "%.0f KB", bytes / 1024f);
        }
        return bytes + " B";
    }

    @Override
    protected void onDestroy() {
        BusyDialog.dismiss(busyDialog);
        super.onDestroy();
    }
}
