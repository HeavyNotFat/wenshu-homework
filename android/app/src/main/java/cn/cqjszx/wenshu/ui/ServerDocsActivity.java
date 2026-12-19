package cn.cqjszx.wenshu.ui;

import android.content.res.Configuration;
import android.os.Bundle;
import android.webkit.WebView;

import androidx.core.content.ContextCompat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.databinding.ActivityServerDocsBinding;

/** 软件内置的服务端开发文档，离线可看。 */
public class ServerDocsActivity extends BaseActivity {

    private ActivityServerDocsBinding binding;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityServerDocsBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        binding.toolbar.setNavigationOnClickListener(v -> finish());
        WebView webView = binding.webView;
        webView.getSettings().setJavaScriptEnabled(false);
        webView.setBackgroundColor(ContextCompat.getColor(this, R.color.docs_background));
        // 给 body 打暗色类而不是只靠 prefers-color-scheme：老版本 WebView 不认媒体查询，
        // 会出现「深色底 + 深色字」；这里由宿主决定配色，行为与系统 WebView 版本无关。
        String page = readAsset("server_docs.html");
        if (page != null && isNightMode()) {
            page = page.replace("<body>", "<body class=\"dark\">");
        }
        if (page == null) {
            webView.loadUrl("file:///android_asset/server_docs.html");
        } else {
            webView.loadDataWithBaseURL("file:///android_asset/", page,
                    "text/html", "UTF-8", null);
        }
    }

    private boolean isNightMode() {
        int mode = getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return mode == Configuration.UI_MODE_NIGHT_YES;
    }

    private String readAsset(String name) {
        try (InputStream input = getAssets().open(name);
             ByteArrayOutputStream output = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return output.toString(StandardCharsets.UTF_8.name());
        } catch (IOException error) {
            return null;
        }
    }

    @Override
    protected void onDestroy() {
        if (binding != null) {
            binding.webView.destroy();
        }
        super.onDestroy();
    }
}
