package cn.cqjszx.wenshu.ui;

import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.WenShuApp;

/**
 * 公共页面基类：处理 Android 15+ 强制边到边后的系统栏避让，以及统一的轻提示。
 *
 * <p>开启「减少透明效果」时在 inflate 之前套用实体主题，玻璃卡片与极光背景会退化为纯色表面。
 */
public abstract class BaseActivity extends AppCompatActivity {

    private boolean insetsApplied;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        WenShuApp app = WenShuApp.get();
        if (app != null) {
            setTheme(ThemeManager.resolve(app.prefs()));
        }
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
    }

    @Override
    public void setContentView(int layoutResID) {
        super.setContentView(layoutResID);
        applySystemBarInsets();
    }

    @Override
    public void setContentView(View view) {
        super.setContentView(view);
        applySystemBarInsets();
    }

    /** 把系统栏高度补到根布局的 padding 上，避免内容被状态栏/导航栏遮挡。 */
    private void applySystemBarInsets() {
        if (insetsApplied) {
            return;
        }
        View root = findViewById(R.id.root);
        if (root == null) {
            return;
        }
        insetsApplied = true;
        final int left = root.getPaddingLeft();
        final int top = root.getPaddingTop();
        final int right = root.getPaddingRight();
        final int bottom = root.getPaddingBottom();
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, windowInsets) -> {
            Insets bars = windowInsets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(left + bars.left, top + bars.top, right + bars.right,
                    bottom + bars.bottom);
            return windowInsets;
        });
        ViewCompat.requestApplyInsets(root);
    }

    protected void toast(CharSequence text) {
        if (text == null || text.length() == 0) {
            return;
        }
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }
}
