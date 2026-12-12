package cn.cqjszx.wenshu.ui;

import android.net.Uri;
import android.os.Bundle;

import java.util.Locale;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.cloud.ExportCloudApi;
import cn.cqjszx.wenshu.cloud.ExportRecord;
import cn.cqjszx.wenshu.databinding.ActivityExportBinding;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.MediaStoreExport;
import cn.cqjszx.wenshu.util.ShareUtils;

/**
 * 导出完成页：展示生成的 Excel，并提供分享与「同步到云端」入口。
 *
 * <p>云端上传目前走 {@link ExportCloudApi} 的占位实现：文件进入本地待上传队列，
 * 接口接入后无需改动本页。
 */
public class ExportActivity extends BaseActivity {

    public static final String EXTRA_URI = "extra_uri";
    public static final String EXTRA_NAME = "extra_name";
    public static final String EXTRA_SIZE = "extra_size";
    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";
    public static final String EXTRA_HOMEWORK_ID = "extra_homework_id";
    public static final String EXTRA_HOMEWORK_TITLE = "extra_homework_title";
    public static final String EXTRA_SUBMITTED = "extra_submitted";
    public static final String EXTRA_UNSUBMITTED = "extra_unsubmitted";

    private ActivityExportBinding binding;
    private ExportCloudApi cloudApi;
    private ExportRecord record;
    private Uri fileUri;
    private String displayName;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityExportBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        String uriText = getIntent().getStringExtra(EXTRA_URI);
        displayName = getIntent().getStringExtra(EXTRA_NAME);
        long size = getIntent().getLongExtra(EXTRA_SIZE, 0L);
        long classId = getIntent().getLongExtra(EXTRA_CLASS_ID, -1L);
        long homeworkId = getIntent().getLongExtra(EXTRA_HOMEWORK_ID, -1L);
        String title = getIntent().getStringExtra(EXTRA_HOMEWORK_TITLE);
        int submitted = getIntent().getIntExtra(EXTRA_SUBMITTED, 0);
        int unsubmitted = getIntent().getIntExtra(EXTRA_UNSUBMITTED, 0);

        if (uriText == null || uriText.isEmpty()) {
            toast(getString(R.string.export_failed));
            finish();
            return;
        }
        fileUri = Uri.parse(uriText);
        record = ExportRecord.create(uriText, displayName, size, classId, homeworkId, title);
        cloudApi = WenShuApp.get().exportCloudApi();

        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.exportFileName.setText(displayName);
        binding.exportFileMeta.setText(getString(R.string.export_size, formatSize(size))
                + " · " + getString(R.string.export_location));
        binding.exportStats.setText(getString(R.string.report_summary_short,
                submitted, unsubmitted));
        binding.shareButton.setOnClickListener(v -> ShareUtils.shareFile(this, fileUri,
                MediaStoreExport.XLSX_MIME, displayName));
        binding.syncButton.setOnClickListener(v -> syncToCloud());
        binding.finishButton.setOnClickListener(v -> finish());
        refreshPendingStatus();
        // 导出的报表默认直接进云端；关掉自动上传时保留按钮由老师手动点
        WenShuApp app = WenShuApp.get();
        if (app.prefs().isAutoUpload() && app.prefs().isLoggedIn()) {
            syncToCloud();
        }
    }

    private void syncToCloud() {
        binding.syncButton.setEnabled(false);
        binding.syncStatus.setText(R.string.export_syncing);
        cloudApi.upload(record, new ExportCloudApi.UploadCallback() {
            @Override
            public void onQueued(int pendingCount) {
                binding.syncStatus.setText(getString(R.string.export_sync_queued, pendingCount));
            }

            @Override
            public void onUploaded() {
                binding.syncStatus.setText(R.string.export_sync_done);
            }

            @Override
            public void onError(Throwable error) {
                binding.syncButton.setEnabled(true);
                binding.syncStatus.setText(getString(R.string.export_sync_failed,
                        error == null || error.getMessage() == null
                                ? getString(R.string.export_failed) : error.getMessage()));
            }
        });
    }

    private void refreshPendingStatus() {
        cloudApi.pendingCount(new Callback<Integer>() {
            @Override
            public void onSuccess(Integer value) {
                int pending = value == null ? 0 : value;
                binding.syncStatus.setText(pending > 0
                        ? getString(R.string.export_pending, pending)
                        : getString(R.string.export_sync_hint));
            }

            @Override
            public void onError(Throwable error) {
                binding.syncStatus.setText(R.string.export_sync_hint);
            }
        });
    }

    private String formatSize(long bytes) {
        if (bytes >= 1024 * 1024) {
            return String.format(Locale.CHINA, "%.1f MB", bytes / 1024f / 1024f);
        }
        if (bytes >= 1024) {
            return String.format(Locale.CHINA, "%.0f KB", bytes / 1024f);
        }
        return bytes + " B";
    }
}
