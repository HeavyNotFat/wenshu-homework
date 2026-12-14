package cn.cqjszx.wenshu.ui;

import android.app.Activity;
import android.content.Context;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.textfield.TextInputEditText;
import com.google.android.material.textfield.TextInputLayout;

import java.util.Collections;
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

    private interface OptionCallback {
        void onSelected(String value);
    }

    private static void showOptions(Activity activity, ScrollView panel, LinearLayout list,
                                    List<String> options, OptionCallback callback) {
        if (panel.getVisibility() == View.VISIBLE) {
            panel.setVisibility(View.GONE);
            return;
        }
        list.removeAllViews();
        if (options == null || options.isEmpty()) {
            panel.setVisibility(View.GONE);
            return;
        }
        LayoutInflater inflater = LayoutInflater.from(activity);
        for (String option : options) {
            TextView item = (TextView) inflater.inflate(R.layout.item_dropdown, list, false);
            item.setText(option);
            item.setOnClickListener(v -> {
                callback.onSelected(option);
                panel.setVisibility(View.GONE);
            });
            list.addView(item);
        }
        int rows = Math.min(options.size(), 4);
        panel.getLayoutParams().height = Math.round(activity.getResources()
                .getDisplayMetrics().density * (rows * 46 + 2));
        panel.setVisibility(View.VISIBLE);
        panel.scrollTo(0, 0);
    }

    private static void hideKeyboard(Activity activity, View view) {
        InputMethodManager manager = (InputMethodManager) activity.getSystemService(
                Context.INPUT_METHOD_SERVICE);
        if (manager != null) {
            manager.hideSoftInputFromWindow(view.getWindowToken(), 0);
        }
    }

    public static void promptHomework(Activity activity, List<String> subjects,
                                      List<String> names, HomeworkCallback callback) {
        DialogHomeworkBinding binding = DialogHomeworkBinding.inflate(
                LayoutInflater.from(activity));
        TextInputLayout titleLayout = binding.titleLayout;
        TextInputEditText titleInput = binding.titleInput;
        TextInputLayout subjectLayout = binding.subjectLayout;
        TextInputEditText subjectInput = binding.subjectInput;
        titleLayout.setHint(activity.getString(R.string.homework_name_hint));
        subjectLayout.setHint(activity.getString(R.string.homework_subject_hint));

        List<String> nameOptions = names == null ? Collections.emptyList() : names;
        if (nameOptions.isEmpty()) {
            titleLayout.setEndIconVisible(false);
        } else {
            titleLayout.setEndIconOnClickListener(v -> {
                binding.subjectDropdown.setVisibility(View.GONE);
                hideKeyboard(activity, titleInput);
                showOptions(activity, binding.titleDropdown, binding.titleOptions, nameOptions,
                        value -> {
                            titleInput.setText(value);
                            titleInput.setSelection(titleInput.length());
                        });
            });
        }

        List<String> subjectOptions = subjects == null ? Collections.emptyList() : subjects;
        if (subjectOptions.isEmpty()) {
            subjectLayout.setEndIconVisible(false);
            subjectInput.setFocusableInTouchMode(true);
            subjectInput.setFocusable(true);
            subjectInput.setCursorVisible(true);
            subjectInput.setInputType(InputType.TYPE_CLASS_TEXT);
        } else {
            String defaultSubject = subjectOptions.contains("数学")
                    ? "数学" : subjectOptions.get(0);
            subjectInput.setText(defaultSubject);
            View.OnClickListener showSubjects = v -> {
                binding.titleDropdown.setVisibility(View.GONE);
                hideKeyboard(activity, subjectInput);
                showOptions(activity, binding.subjectDropdown, binding.subjectOptions,
                        subjectOptions, value -> subjectInput.setText(value));
            };
            subjectInput.setOnClickListener(showSubjects);
            subjectLayout.setEndIconOnClickListener(showSubjects);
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
                binding.titleDropdown.setVisibility(View.GONE);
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
