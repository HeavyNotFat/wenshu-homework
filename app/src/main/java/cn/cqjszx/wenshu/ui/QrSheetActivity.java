package cn.cqjszx.wenshu.ui;

import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.AccelerateDecelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;

import androidx.appcompat.app.AlertDialog;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;
import cn.cqjszx.wenshu.crypto.ClassQrCode;
import cn.cqjszx.wenshu.crypto.QrCrypto;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.databinding.ActivityQrSheetBinding;
import cn.cqjszx.wenshu.print.QrSheetPdfExporter;
import cn.cqjszx.wenshu.print.QrSheetPrintAdapter;
import cn.cqjszx.wenshu.print.QrSheetRenderer;
import cn.cqjszx.wenshu.print.SheetLayout;
import cn.cqjszx.wenshu.ui.widget.DropdownMenu;
import cn.cqjszx.wenshu.qr.QrEncoder;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.MediaStoreExport;

/**
 * 二维码打印页：把班级学生加密后排版成 A4，支持预览、分页、系统打印与 PDF/PNG 导出。
 */
public class QrSheetActivity extends BaseActivity {

    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";

    private ActivityQrSheetBinding binding;
    private AppRepository repository;
    private QrCrypto qrCrypto;
    private final QrSheetRenderer renderer = new QrSheetRenderer();

    private long classId;
    private String className;
    private SheetLayout layout;
    private final List<QrSheetRenderer.Entry> entries = new ArrayList<>();
    private int currentPage;
    private int pageCount;
    private AlertDialog busyDialog;
    private boolean pageAnimating;
    private int touchSlop;
    private float touchDownX;
    private float touchDownY;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityQrSheetBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        classId = getIntent().getLongExtra(EXTRA_CLASS_ID, -1L);
        className = getIntent().getStringExtra(EXTRA_CLASS_NAME);
        repository = WenShuApp.get().repository();
        qrCrypto = WenShuApp.get().qrCrypto();
        AppPrefs prefs = WenShuApp.get().prefs();
        layout = SheetLayout.forPreset(resolvePreset(prefs.getQrLayout()),
                SheetLayout.DEFAULT_DPI);
        touchSlop = ViewConfiguration.get(this).getScaledTouchSlop();

        binding.toolbar.setTitle(className == null ? getString(R.string.qr_title)
                : className + " · " + getString(R.string.qr_title));
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.layoutButton.setOnClickListener(v -> showLayoutDialog());
        binding.printButton.setOnClickListener(v -> printSheet());
        binding.pdfButton.setOnClickListener(v -> exportPdf());
        binding.pngButton.setOnClickListener(v -> exportPng());
        binding.prevPageButton.setOnClickListener(v -> flipPage(-1));
        binding.nextPageButton.setOnClickListener(v -> flipPage(1));
        binding.previewContainer.setOnTouchListener(this::onPreviewTouch);

        loadStudents();
    }

    private void loadStudents() {
        showBusy(getString(R.string.loading));
        repository.loadClass(classId, new Callback<SchoolClass>() {
            @Override
            public void onSuccess(SchoolClass value) {
                if (value == null) {
                    dismissBusy();
                    toast(getString(R.string.qr_no_students));
                    finish();
                    return;
                }
                if (value.name != null && !value.name.isEmpty()) {
                    className = value.name;
                    binding.toolbar.setTitle(className + " · " + getString(R.string.qr_title));
                }
                loadStudents(value);
            }

            @Override
            public void onError(Throwable error) {
                dismissBusy();
                Dialogs.showError(QrSheetActivity.this, error);
                finish();
            }
        });
    }

    private void loadStudents(final SchoolClass schoolClass) {
        repository.listStudents(classId, new Callback<List<Student>>() {
            @Override
            public void onSuccess(List<Student> value) {
                dismissBusy();
                if (value == null || value.isEmpty()) {
                    toast(getString(R.string.qr_no_students));
                    finish();
                    return;
                }
                buildEntries(value, schoolClass);
            }

            @Override
            public void onError(Throwable error) {
                dismissBusy();
                Dialogs.showError(QrSheetActivity.this, error);
                finish();
            }
        });
    }

    /** 逐个学生加密并生成二维码矩阵，全部放在 IO 线程，避免卡住列表动画。 */
    private void buildEntries(List<Student> students, SchoolClass schoolClass) {
        showBusy(getString(R.string.qr_generating));
        final String classCode = ClassQrCode.current(schoolClass);
        repository.run(() -> {
            List<QrSheetRenderer.Entry> built = new ArrayList<>();
            for (Student student : students) {
                try {
                    String payload = qrCrypto.encryptForClass(student.studentNo, classCode);
                    QrEncoder.Matrix matrix = QrEncoder.build(payload);
                    built.add(new QrSheetRenderer.Entry(student.studentNo, student.name, matrix));
                } catch (RuntimeException e) {
                    android.util.Log.w("QrSheetActivity", "跳过学生 " + student.studentNo, e);
                }
            }
            repository.executors().main(() -> {
                dismissBusy();
                entries.clear();
                entries.addAll(built);
                if (entries.isEmpty()) {
                    toast(getString(R.string.qr_no_students));
                    finish();
                    return;
                }
                pageCount = layout.pageCount(entries.size());
                currentPage = Math.min(currentPage, Math.max(0, pageCount - 1));
                updateInfo();
                renderPreview();
            });
        });
    }

    private void updateInfo() {
        int capacity = layout.getPageCapacity();
        float qrMm = layout.actualQrMm(entries.isEmpty() ? 37 : entries.get(0).matrix.size());
        binding.sheetInfo.setText(getString(R.string.qr_generated, pageCount, capacity)
                + " · " + layout.getColumns() + "×" + layout.getRows()
                + " · 码 " + String.format(java.util.Locale.CHINA, "%.1f", qrMm / 10f) + "cm");
        binding.pageIndicator.setText(getString(R.string.qr_page_of, currentPage + 1,
                Math.max(1, pageCount)));
        binding.prevPageButton.setEnabled(currentPage > 0);
        binding.nextPageButton.setEnabled(currentPage + 1 < pageCount);
    }

    private void renderPreview() {
        if (entries.isEmpty()) {
            return;
        }
        binding.sheetProgress.setVisibility(View.VISIBLE);
        renderPageBitmap(currentPage, bitmap -> {
            binding.sheetProgress.setVisibility(View.GONE);
            if (bitmap == null) {
                return;
            }
            binding.sheetPreview.setImageBitmap(bitmap);
            animatePreviewIn();
            updateInfo();
        });
    }

    /** 新一页出现时轻轻浮上来，和翻页的 3D 动画保持同一节奏。 */
    private void animatePreviewIn() {
        ImageView preview = binding.sheetPreview;
        preview.animate().cancel();
        preview.setAlpha(0.82f);
        preview.setScaleX(0.985f);
        preview.setScaleY(0.985f);
        preview.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(220)
                .setInterpolator(new DecelerateInterpolator())
                .start();
    }

    private interface PageBitmapCallback {
        void onReady(Bitmap bitmap);
    }

    private void renderPageBitmap(int page, PageBitmapCallback callback) {
        repository.executors().light(() -> {
            try {
                Bitmap full = renderer.renderPage(
                        QrSheetPdfExporter.slice(entries, layout, page), layout);
                int targetWidth = Math.min(1080, full.getWidth());
                int targetHeight = (int) (full.getHeight() * (targetWidth / (float) full.getWidth()));
                Bitmap scaled = Bitmap.createScaledBitmap(full, targetWidth, targetHeight, true);
                full.recycle();
                repository.executors().main(() -> callback.onReady(scaled));
            } catch (Throwable error) {
                repository.executors().main(() -> {
                    toast(getString(R.string.qr_export_failed,
                            error.getMessage() == null ? "生成失败" : error.getMessage()));
                    callback.onReady(null);
                });
            }
        });
    }

    /** 左右滑或点击翻页按钮都走这里；先渲染目标页，再播翻书动画。 */
    private void flipPage(int delta) {
        if (entries.isEmpty() || pageAnimating
                || binding.sheetProgress.getVisibility() == View.VISIBLE) {
            return;
        }
        int target = currentPage + delta;
        if (target < 0 || target >= pageCount) {
            bouncePreview(delta);
            return;
        }
        pageAnimating = true;
        binding.sheetProgress.setVisibility(View.VISIBLE);
        renderPageBitmap(target, bitmap -> {
            binding.sheetProgress.setVisibility(View.GONE);
            if (bitmap == null) {
                pageAnimating = false;
                return;
            }
            animateFlip(target, bitmap, delta);
        });
    }

    private void animateFlip(int target, Bitmap bitmap, int delta) {
        ImageView current = binding.sheetPreview;
        ImageView incoming = binding.sheetPreviewNext;
        incoming.setImageBitmap(bitmap);
        incoming.setVisibility(View.VISIBLE);
        incoming.setTranslationX(0f);
        incoming.setRotationY(0f);
        incoming.setAlpha(1f);
        float distance = 8000f * getResources().getDisplayMetrics().density;
        current.setCameraDistance(distance);
        incoming.setCameraDistance(distance);

        if (delta > 0) {
            // 下一页在底层，当前页从左边缘翻走，翻书后露出下一页
            current.bringToFront();
            current.setPivotX(0f);
            current.setPivotY(current.getHeight() / 2f);
            current.animate().rotationY(-90f).alpha(0.2f)
                    .setDuration(340)
                    .setInterpolator(new AccelerateDecelerateInterpolator())
                    .withEndAction(() -> finishFlip(target, bitmap, current, incoming))
                    .start();
        } else {
            // 上一页从左侧翻回来，盖住当前页
            incoming.bringToFront();
            incoming.setPivotX(0f);
            incoming.setPivotY(incoming.getHeight() / 2f);
            incoming.setRotationY(90f);
            incoming.setAlpha(0.2f);
            incoming.animate().rotationY(0f).alpha(1f)
                    .setDuration(340)
                    .setInterpolator(new AccelerateDecelerateInterpolator())
                    .withEndAction(() -> finishFlip(target, bitmap, current, incoming))
                    .start();
        }
    }

    private void finishFlip(int target, Bitmap bitmap, ImageView current, ImageView incoming) {
        current.animate().setListener(null);
        current.setRotationY(0f);
        current.setAlpha(1f);
        current.setTranslationX(0f);
        current.setPivotX(current.getWidth() / 2f);
        current.setPivotY(current.getHeight() / 2f);
        current.setImageBitmap(bitmap);
        incoming.setVisibility(View.GONE);
        incoming.setImageDrawable(null);
        incoming.setRotationY(0f);
        incoming.setAlpha(1f);
        currentPage = target;
        pageAnimating = false;
        updateInfo();
    }

    private void bouncePreview(int delta) {
        float shift = 18f * (delta > 0 ? -1 : 1);
        binding.sheetPreview.animate().cancel();
        binding.sheetPreview.animate().translationX(shift).setDuration(90)
                .withEndAction(() -> binding.sheetPreview.animate()
                        .translationX(0f).setDuration(120).start())
                .start();
    }

    private boolean onPreviewTouch(View view, MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                touchDownX = event.getX();
                touchDownY = event.getY();
                return true;
            case MotionEvent.ACTION_UP:
                float dx = event.getX() - touchDownX;
                float dy = event.getY() - touchDownY;
                float threshold = Math.max(touchSlop * 4f, view.getWidth() * 0.12f);
                if (Math.abs(dx) > threshold && Math.abs(dx) > Math.abs(dy) * 1.3f) {
                    flipPage(dx < 0 ? 1 : -1);
                }
                return true;
            default:
                return true;
        }
    }

    private static SheetLayout.Preset resolvePreset(String name) {
        if (name != null) {
            try {
                return SheetLayout.Preset.valueOf(name);
            } catch (IllegalArgumentException ignored) {
                // 旧版本或手工改坏的配置回退到大码
            }
        }
        return SheetLayout.Preset.LARGE;
    }

    private void showLayoutDialog() {
        SheetLayout.Preset[] presets = SheetLayout.Preset.values();
        String current = WenShuApp.get().prefs().getQrLayout();
        List<DropdownMenu.Item> options = new ArrayList<>();
        for (SheetLayout.Preset preset : presets) {
            SheetLayout probe = SheetLayout.forPreset(preset, SheetLayout.DEFAULT_DPI);
            options.add(new DropdownMenu.Item(preset.label + " · " + probe.getColumns()
                    + "×" + probe.getRows() + " · " + probe.getPageCapacity() + "/页",
                    0, preset.name().equals(current)));
        }
        DropdownMenu.show(binding.layoutButton, getString(R.string.qr_layout), options, index -> {
            WenShuApp.get().prefs().setQrLayout(presets[index].name());
            layout = SheetLayout.forPreset(presets[index], SheetLayout.DEFAULT_DPI);
            pageCount = layout.pageCount(entries.size());
            currentPage = Math.min(currentPage, Math.max(0, pageCount - 1));
            pageAnimating = false;
            binding.sheetPreview.setRotationY(0f);
            binding.sheetPreview.setAlpha(1f);
            binding.sheetPreview.setTranslationX(0f);
            binding.sheetPreviewNext.setVisibility(View.GONE);
            binding.sheetPreviewNext.setImageDrawable(null);
            updateInfo();
            renderPreview();
        });
    }

    private void printSheet() {
        if (entries.isEmpty()) {
            return;
        }
        PrintManager printManager = (PrintManager) getSystemService(PRINT_SERVICE);
        if (printManager == null) {
            toast("当前设备不支持打印服务");
            return;
        }
        QrSheetPrintAdapter adapter = new QrSheetPrintAdapter(this, entries, layout);
        PrintAttributes attributes = new PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setResolution(new PrintAttributes.Resolution("wenshu300", "300dpi", 300, 300))
                .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                .build();
        printManager.print(getString(R.string.qr_print_job,
                className == null ? "" : className), adapter, attributes);
    }

    private void exportPdf() {
        if (entries.isEmpty()) {
            return;
        }
        showBusy(getString(R.string.qr_generating));
        repository.executors().disk(() -> {
            try {
                Uri uri = new QrSheetPdfExporter(this).export(entries, layout,
                        sheetBaseName() + ".pdf");
                repository.executors().main(() -> {
                    dismissBusy();
                    toast(getString(R.string.qr_export_done, uri.toString()));
                    uploadExport(uri, sheetBaseName() + ".pdf");
                    cn.cqjszx.wenshu.util.ShareUtils.shareFile(QrSheetActivity.this, uri,
                            "application/pdf", getString(R.string.qr_title));
                });
            } catch (Throwable error) {
                repository.executors().main(() -> {
                    dismissBusy();
                    toast(getString(R.string.qr_export_failed,
                            error.getMessage() == null ? "未知错误" : error.getMessage()));
                });
            }
        });
    }

    private void exportPng() {
        if (entries.isEmpty()) {
            return;
        }
        showBusy(getString(R.string.qr_generating));
        final int page = currentPage;
        repository.executors().light(() -> {
            try {
                Bitmap bitmap = renderer.renderPage(
                        QrSheetPdfExporter.slice(entries, layout, page), layout);
                String displayName = fileName("第" + (page + 1) + "页") + ".png";
                Uri uri = MediaStoreExport.savePng(this, bitmap,
                        fileName("第" + (page + 1) + "页"));
                bitmap.recycle();
                repository.executors().main(() -> {
                    dismissBusy();
                    toast(getString(R.string.qr_export_done, uri.toString()));
                    uploadExport(uri, displayName);
                });
            } catch (Throwable error) {
                repository.executors().main(() -> {
                    dismissBusy();
                    toast(getString(R.string.qr_export_failed,
                            error.getMessage() == null ? "未知错误" : error.getMessage()));
                });
            }
        });
    }

    /** 二维码 PDF/图片导出后按设置自动上云，失败只提示不打断分享。 */
    private void uploadExport(Uri uri, String displayName) {
        cn.cqjszx.wenshu.cloud.ExportUploader.uploadAfterExport(uri, displayName,
                className, new cn.cqjszx.wenshu.util.Callback<String>() {
                    @Override
                    public void onSuccess(String value) {
                        if (value != null && !value.isEmpty()) {
                            toast(value);
                        }
                    }

                    @Override
                    public void onError(Throwable error) {
                        toast(error == null || error.getMessage() == null
                                ? getString(R.string.export_failed) : error.getMessage());
                    }
                });
    }

    private String sheetBaseName() {
        String name = "作业统计-" + (className == null || className.isEmpty() ? "班级" : className)
                + "-二维码";
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private String fileName(String suffix) {
        String name = sheetBaseName() + "-" + suffix;
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private void showBusy(String message) {
        dismissBusy();
        busyDialog = BusyDialog.show(this, message);
    }

    private void dismissBusy() {
        BusyDialog.dismiss(busyDialog);
        busyDialog = null;
    }

    @Override
    protected void onDestroy() {
        dismissBusy();
        binding.sheetPreview.animate().cancel();
        binding.sheetPreviewNext.animate().cancel();
        binding.sheetPreview.setImageDrawable(null);
        binding.sheetPreviewNext.setImageDrawable(null);
        super.onDestroy();
    }
}
