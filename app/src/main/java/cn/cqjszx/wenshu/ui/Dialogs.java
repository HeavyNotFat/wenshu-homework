package cn.cqjszx.wenshu.ui;

import android.app.Activity;
import android.content.Context;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ArrayAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.MaterialAutoCompleteTextView;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.entity.SchoolClass;
import cn.cqjszx.wenshu.data.imports.HomeworkMetaParser;
import cn.cqjszx.wenshu.databinding.DialogEditTextBinding;
import cn.cqjszx.wenshu.databinding.DialogHomeworkBinding;

/** 统一风格的输入/确认对话框。 */
public final class Dialogs {

    public interface TextCallback {
        void onText(String value);
    }

    public interface TwoTextCallback {
        void onTexts(String first, String second);
    }

    public interface HomeworkCallback {
        void onHomework(String title, String subject, int pages);
    }

    private Dialogs() {
    }

    public static void promptText(Activity activity, CharSequence title, CharSequence hint,
                                  String initial, boolean required, TextCallback callback) {
        DialogEditTextBinding binding = DialogEditTextBinding.inflate(
                LayoutInflater.from(activity));
        TextInputLayout layout = binding.inputLayout;
        TextInputEditText input = binding.input;
        layout.setHint(hint);
        if (!TextUtils.isEmpty(initial)) {
            input.setText(initial);
            input.setSelection(initial.length());
        }
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
                .setTitle(title)
                .setView(binding.getRoot())
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_save, null);
        androidx.appcompat.app.AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String value = input.getText() == null ? "" : input.getText().toString().trim();
                    if (required && value.isEmpty()) {
                        layout.setError(activity.getString(R.string.student_name_required));
                        return;
                    }
                    layout.setError(null);
                    dialog.dismiss();
                    callback.onText(value);
                }));
        dialog.show();
        input.requestFocus();
    }

    public static void promptClass(Activity activity, @Nullable SchoolClass existing,
                                   TwoTextCallback callback) {
        DialogEditTextBinding binding = DialogEditTextBinding.inflate(
                LayoutInflater.from(activity));
        TextInputLayout nameLayout = binding.inputLayout;
        TextInputEditText nameInput = binding.input;
        TextInputLayout gradeLayout = binding.secondaryLayout;
        TextInputEditText gradeInput = binding.secondaryInput;
        nameLayout.setHint(activity.getString(R.string.class_name_hint));
        gradeLayout.setHint(activity.getString(R.string.grade_hint));
        gradeLayout.setVisibility(View.VISIBLE);
        if (existing != null) {
            nameInput.setText(existing.name);
            gradeInput.setText(existing.grade == null ? "" : existing.grade);
        }
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
                .setTitle(existing == null ? R.string.class_new_title : R.string.class_edit_title)
                .setView(binding.getRoot())
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_save, null);
        androidx.appcompat.app.AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String name = nameInput.getText() == null
                            ? "" : nameInput.getText().toString().trim();
                    if (name.isEmpty()) {
                        nameLayout.setError(activity.getString(R.string.class_name_required));
                        return;
                    }
                    nameLayout.setError(null);
                    String grade = gradeInput.getText() == null
                            ? "" : gradeInput.getText().toString().trim();
                    dialog.dismiss();
                    callback.onTexts(name, grade);
                }));
        dialog.show();
        nameInput.requestFocus();
    }

    public static void promptStudent(Activity activity,
                                     @Nullable cn.cqjszx.wenshu.data.entity.Student existing,
                                     TwoTextCallback callback) {
        DialogEditTextBinding binding = DialogEditTextBinding.inflate(
                LayoutInflater.from(activity));
        TextInputLayout noLayout = binding.inputLayout;
        TextInputEditText noInput = binding.input;
        TextInputLayout nameLayout = binding.secondaryLayout;
        TextInputEditText nameInput = binding.secondaryInput;
        noLayout.setHint(activity.getString(R.string.student_no));
        nameLayout.setHint(activity.getString(R.string.student_name));
        nameLayout.setVisibility(View.VISIBLE);
        if (existing != null) {
            noInput.setText(existing.studentNo);
            nameInput.setText(existing.name);
        }
        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
                .setTitle(existing == null ? R.string.student_new_title
                        : R.string.student_edit_title)
                .setView(binding.getRoot())
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_save, null);
        androidx.appcompat.app.AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String no = noInput.getText() == null
                            ? "" : noInput.getText().toString().trim();
                    if (no.isEmpty()) {
                        noLayout.setError(activity.getString(R.string.student_no_required));
                        return;
                    }
                    String name = nameInput.getText() == null
                            ? "" : nameInput.getText().toString().trim();
                    if (name.isEmpty()) {
                        nameLayout.setError(activity.getString(R.string.student_name_required));
                        return;
                    }
                    noLayout.setError(null);
                    nameLayout.setError(null);
                    dialog.dismiss();
                    callback.onTexts(no, name);
                }));
        dialog.show();
        noInput.requestFocus();
    }

    public static void promptHomework(Activity activity, List<String> subjects,
                                      List<String> names, HomeworkCallback callback) {
        DialogHomeworkBinding binding = DialogHomeworkBinding.inflate(
                LayoutInflater.from(activity));
        TextInputLayout titleLayout = binding.titleLayout;
        MaterialAutoCompleteTextView titleInput = binding.titleInput;
        TextInputLayout subjectLayout = binding.subjectLayout;
        MaterialAutoCompleteTextView subjectInput = binding.subjectInput;
        titleLayout.setHint(activity.getString(R.string.homework_name_hint));
        subjectLayout.setHint(activity.getString(R.string.homework_subject_hint));
        if (names != null && !names.isEmpty()) {
            titleInput.setAdapter(new ArrayAdapter<>(activity,
                    android.R.layout.simple_dropdown_item_1line, names));
            titleInput.setThreshold(0);
            titleInput.setOnClickListener(v -> titleInput.showDropDown());
            titleInput.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    titleInput.postDelayed(titleInput::showDropDown, 200);
                }
            });
        }
        if (subjects != null && !subjects.isEmpty()) {
            subjectInput.setAdapter(new ArrayAdapter<>(activity,
                    android.R.layout.simple_dropdown_item_1line, subjects));
            subjectInput.setText(subjects.contains("数学") ? "数学" : subjects.get(0), false);
            subjectInput.setThreshold(0);
            subjectInput.setOnClickListener(v -> subjectInput.showDropDown());
            subjectInput.setOnFocusChangeListener((v, hasFocus) -> {
                if (hasFocus) {
                    subjectInput.postDelayed(subjectInput::showDropDown, 200);
                }
            });
        }
        titleInput.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                HomeworkMetaParser.Parsed parsed = HomeworkMetaParser.parse(
                        s == null ? "" : s.toString());
                binding.pageInfo.setText(activity.getString(R.string.homework_pages_detected,
                        parsed.pages));
            }
        });

        MaterialAlertDialogBuilder builder = new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.homework_new_title)
                .setView(binding.getRoot())
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_save, null);
        androidx.appcompat.app.AlertDialog dialog = builder.create();
        dialog.setOnShowListener(d -> dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    String rawTitle = titleInput.getText() == null
                            ? "" : titleInput.getText().toString().trim();
                    HomeworkMetaParser.Parsed parsed = HomeworkMetaParser.parse(rawTitle);
                    if (parsed.title.isEmpty()) {
                        titleLayout.setError(activity.getString(
                                R.string.homework_name_required));
                        return;
                    }
                    titleLayout.setError(null);
                    String subject = subjectInput.getText() == null
                            ? "" : subjectInput.getText().toString().trim();
                    if (subject.isEmpty()) {
                        subjectLayout.setError(activity.getString(
                                R.string.homework_subject_required));
                        return;
                    }
                    subjectLayout.setError(null);
                    dialog.dismiss();
                    callback.onHomework(parsed.title, subject, parsed.pages);
                }));
        dialog.show();
        titleInput.requestFocus();
    }

    public static void confirm(Context context, CharSequence title, CharSequence message,
                               Runnable onConfirm) {
        new MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setMessage(message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_confirm, (dialog, which) -> onConfirm.run())
                .show();
    }

    public static void alert(Context context, CharSequence title, CharSequence message) {
        new MaterialAlertDialogBuilder(context)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(R.string.action_confirm, null)
                .show();
    }

    public static void showError(@NonNull Activity activity, Throwable error) {
        String message = error == null || error.getMessage() == null
                ? activity.getString(R.string.error_title)
                : error.getMessage();
        new MaterialAlertDialogBuilder(activity)
                .setTitle(R.string.error_title)
                .setMessage(message)
                .setPositiveButton(R.string.action_confirm, null)
                .show();
    }
}
