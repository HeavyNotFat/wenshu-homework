package cn.cqjszx.wenshu.ui;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.app.AlertDialog;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.progressindicator.CircularProgressIndicator;

/** 轻量加载框：解析表格、生成二维码、同步时用，避免重复写 ProgressBar 布局。 */
public final class BusyDialog {

    private BusyDialog() {
    }

    public static AlertDialog show(Context context, CharSequence message) {
        float density = context.getResources().getDisplayMetrics().density;
        LinearLayout container = new LinearLayout(context);
        container.setOrientation(LinearLayout.HORIZONTAL);
        int padding = (int) (20 * density);
        container.setPadding(padding, padding, padding, padding);
        container.setGravity(Gravity.CENTER_VERTICAL);

        CircularProgressIndicator indicator = new CircularProgressIndicator(context);
        indicator.setIndeterminate(true);
        LinearLayout.LayoutParams indicatorParams = new LinearLayout.LayoutParams(
                (int) (28 * density), (int) (28 * density));
        container.addView(indicator, indicatorParams);

        TextView text = new TextView(context);
        text.setText(message);
        text.setTextSize(15f);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        textParams.leftMargin = (int) (16 * density);
        container.addView(text, textParams);

        AlertDialog dialog = new MaterialAlertDialogBuilder(context)
                .setView(container)
                .setCancelable(false)
                .create();
        dialog.show();
        View decor = dialog.getWindow() == null ? null : dialog.getWindow().getDecorView();
        if (decor != null) {
            decor.setKeepScreenOn(true);
        }
        return dialog;
    }

    public static void dismiss(AlertDialog dialog) {
        if (dialog != null && dialog.isShowing()) {
            try {
                dialog.dismiss();
            } catch (IllegalArgumentException ignored) {
                // 页面已销毁时忽略
            }
        }
    }
}
