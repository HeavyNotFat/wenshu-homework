package cn.cqjszx.wenshu.ui;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.Text;
import com.google.mlkit.vision.text.TextRecognition;
import com.google.mlkit.vision.text.TextRecognizer;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;

import java.io.InputStream;
import java.util.List;
import java.util.Locale;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.imports.ImportRow;
import cn.cqjszx.wenshu.data.imports.OcrStudentParser;
import cn.cqjszx.wenshu.databinding.ActivityImportStudentsBinding;
import cn.cqjszx.wenshu.util.Callback;
import cn.cqjszx.wenshu.util.StudentImporter;

/**
 * 学生名单导入：文件、URL、拍照 OCR、相册 OCR 四种入口。
 *
 * <p>OCR 只负责把图片转成文本，最终仍走 {@link OcrStudentParser} 的结构化校验，
 * 避免把标题、页码等噪声当学生导入。
 */
public class ImportActivity extends BaseActivity {

    public static final String EXTRA_CLASS_ID = "extra_class_id";
    public static final String EXTRA_CLASS_NAME = "extra_class_name";

    private ActivityImportStudentsBinding binding;
    private long classId;
    private TextRecognizer recognizer;
    private AlertDialog busyDialog;

    private final ActivityResultLauncher<String[]> filePicker = registerForActivityResult(
            new ActivityResultContracts.OpenDocument(), this::onFilePicked);

    private final ActivityResultLauncher<Void> cameraLauncher = registerForActivityResult(
            new ActivityResultContracts.TakePicturePreview(), bitmap -> {
                if (bitmap != null) {
                    recognize(bitmap);
                }
            });

    private final ActivityResultLauncher<String> galleryLauncher = registerForActivityResult(
            new ActivityResultContracts.GetContent(), this::onImagePicked);

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityImportStudentsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());

        classId = getIntent().getLongExtra(EXTRA_CLASS_ID, -1L);
        if (classId <= 0) {
            finish();
            return;
        }
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        binding.fileButton.setOnClickListener(v ->
                filePicker.launch(StudentImporter.MIME_TYPES));
        binding.urlButton.setOnClickListener(v -> showUrlDialog());
        binding.cameraButton.setOnClickListener(v -> {
            try {
                cameraLauncher.launch(null);
            } catch (RuntimeException error) {
                toast("当前设备没有可用的相机应用");
            }
        });
        binding.galleryButton.setOnClickListener(v ->
                galleryLauncher.launch("image/*"));

        recognizer = TextRecognition.getClient(
                new ChineseTextRecognizerOptions.Builder().build());
    }

    private void onFilePicked(Uri uri) {
        if (uri == null) {
            return;
        }
        String displayName = StudentImporter.queryDisplayName(this, uri);
        busyDialog = BusyDialog.show(this, getString(R.string.import_parsing));
        StudentImporter.importFrom(classId, uri, displayName,
                new Callback<StudentImporter.Outcome>() {
                    @Override
                    public void onSuccess(StudentImporter.Outcome outcome) {
                        finishImport(outcome);
                    }

                    @Override
                    public void onError(Throwable error) {
                        failImport(error);
                    }
                });
    }

    private void onImagePicked(Uri uri) {
        if (uri == null) {
            return;
        }
        try (InputStream inputStream = getContentResolver().openInputStream(uri)) {
            Bitmap bitmap = BitmapFactory.decodeStream(inputStream);
            if (bitmap == null) {
                toast("无法读取图片");
                return;
            }
            recognize(bitmap);
        } catch (Exception error) {
            toast(error.getMessage());
        }
    }

    private void recognize(Bitmap bitmap) {
        binding.importStatus.setText(R.string.import_recognizing);
        recognizer.process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener(ContextCompat.getMainExecutor(this), this::showOcrPreview)
                .addOnFailureListener(ContextCompat.getMainExecutor(this), error -> {
                    binding.importStatus.setText("");
                    toast(getString(R.string.import_failed, message(error)));
                });
    }

    private void showOcrPreview(Text text) {
        String content = text == null ? "" : text.getText();
        List<ImportRow> rows = OcrStudentParser.parse(content);
        if (rows.isEmpty()) {
            binding.importStatus.setText("");
            toast(getString(R.string.import_ocr_empty));
            return;
        }
        StringBuilder preview = new StringBuilder();
        int limit = Math.min(6, rows.size());
        for (int i = 0; i < limit; i++) {
            ImportRow row = rows.get(i);
            preview.append(row.studentNo).append(' ').append(row.name);
            if (i < limit - 1) {
                preview.append('\n');
            }
        }
        if (rows.size() > limit) {
            preview.append("\n…");
        }
        binding.importStatus.setText(getString(R.string.import_ocr_message,
                rows.size(), preview.toString()));
        new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.import_ocr_title)
                .setMessage(getString(R.string.import_ocr_message,
                        rows.size(), preview.toString()))
                .setPositiveButton(R.string.import_ocr_confirm,
                        (dialog, which) -> importOcr(content))
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void importOcr(String content) {
        busyDialog = BusyDialog.show(this, getString(R.string.import_parsing));
        StudentImporter.importFromOcr(classId, content,
                new Callback<StudentImporter.Outcome>() {
                    @Override
                    public void onSuccess(StudentImporter.Outcome outcome) {
                        finishImport(outcome);
                    }

                    @Override
                    public void onError(Throwable error) {
                        failImport(error);
                    }
                });
    }

    private void showUrlDialog() {
        TextInputLayout layout = new TextInputLayout(this);
        layout.setHint(getString(R.string.import_url_hint));
        TextInputEditText input = new TextInputEditText(this);
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        layout.addView(input);
        FrameLayout container = new FrameLayout(this);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        container.setPadding(padding, padding / 2, padding, 0);
        container.addView(layout, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        AlertDialog dialog = new MaterialAlertDialogBuilder(this)
                .setTitle(R.string.import_from_url)
                .setView(container)
                .setPositiveButton(R.string.import_ocr_confirm, null)
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String url = input.getText() == null
                            ? "" : input.getText().toString().trim();
                    if (!url.startsWith("http://") && !url.startsWith("https://")) {
                        layout.setError(getString(R.string.import_url_invalid));
                        return;
                    }
                    layout.setError(null);
                    dialog.dismiss();
                    importUrl(url);
                }));
        dialog.show();
    }

    private void importUrl(String url) {
        busyDialog = BusyDialog.show(this, getString(R.string.import_parsing));
        StudentImporter.importFromUrl(classId, url,
                new Callback<StudentImporter.Outcome>() {
                    @Override
                    public void onSuccess(StudentImporter.Outcome outcome) {
                        finishImport(outcome);
                    }

                    @Override
                    public void onError(Throwable error) {
                        failImport(error);
                    }
                });
    }

    private void finishImport(StudentImporter.Outcome outcome) {
        BusyDialog.dismiss(busyDialog);
        toast(getString(R.string.import_result, outcome.result.inserted,
                outcome.result.updated, outcome.result.removed, outcome.result.skipped));
        setResult(RESULT_OK);
        finish();
    }

    private void failImport(Throwable error) {
        BusyDialog.dismiss(busyDialog);
        binding.importStatus.setText("");
        toast(getString(R.string.import_failed, message(error)));
    }

    private String message(Throwable error) {
        if (error == null || TextUtils.isEmpty(error.getMessage())) {
            return getString(R.string.import_ocr_empty);
        }
        return error.getMessage();
    }

    @Override
    protected void onDestroy() {
        BusyDialog.dismiss(busyDialog);
        if (recognizer != null) {
            recognizer.close();
        }
        super.onDestroy();
    }
}
