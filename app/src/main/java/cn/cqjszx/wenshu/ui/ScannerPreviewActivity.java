package cn.cqjszx.wenshu.ui;

import android.Manifest;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.location.LocationManager;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.WindowManager;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.core.content.ContextCompat;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.databinding.ActivityScannerPreviewBinding;

/**
 * 扫码机 WiFi 取景页：申请本地热点网络并在 WebView 中显示最高分辨率画面。
 */
public class ScannerPreviewActivity extends BaseActivity {

    public static final String EXTRA_SSID = "scanner_ssid";
    public static final String EXTRA_PASSWORD = "scanner_password";
    public static final String EXTRA_URL = "scanner_url";

    private static final long INITIAL_NETWORK_DELAY_MS = 900L;
    private static final long NETWORK_RETRY_DELAY_MS = 1_500L;
    private static final int MAX_NETWORK_ATTEMPTS = 3;
    private static final int NETWORK_REQUEST_TIMEOUT_MS = 30_000;

    private ActivityScannerPreviewBinding binding;
    private ConnectivityManager connectivityManager;
    private ConnectivityManager.NetworkCallback networkCallback;
    private boolean networkRequested;
    private boolean networkBound;
    private boolean pageLoaded;
    private boolean previewFinishing;
    private int networkAttempts;
    private String ssid;
    private String password;
    private String url;

    private final Handler handler = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String[]> wifiPermissionLauncher =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(),
                    result -> {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        if (!hasWifiPermissions()) {
                            toast(getString(R.string.scanner_preview_permission));
                            finish();
                            return;
                        }
                        scheduleNetworkRequest();
                    });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityScannerPreviewBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        ssid = getIntent().getStringExtra(EXTRA_SSID);
        password = getIntent().getStringExtra(EXTRA_PASSWORD);
        url = getIntent().getStringExtra(EXTRA_URL);
        if (ssid == null || ssid.trim().isEmpty() || url == null || url.trim().isEmpty()) {
            toast(getString(R.string.scanner_settings_preview_failed));
            finish();
            return;
        }
        if (!url.endsWith("/")) {
            url = url + "/";
        }
        connectivityManager = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);

        configureWebView();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                stopPreviewThenFinish();
            }
        });
        requestPreviewPermissions();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (binding != null) {
            binding.webView.onResume();
        }
    }

    @Override
    protected void onPause() {
        if (binding != null) {
            binding.webView.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        unregisterNetworkRequest();
        unbindPreviewNetwork();
        if (binding != null && binding.webView != null) {
            binding.webView.stopLoading();
            binding.webView.loadUrl("about:blank");
            binding.webView.destroy();
        }
        super.onDestroy();
    }

    private void configureWebView() {
        WebSettings settings = binding.webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        binding.webView.setBackgroundColor(android.graphics.Color.BLACK);
        binding.webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri target = request.getUrl();
                if (target != null && "wenshucam".equals(target.getScheme())) {
                    previewFinishing = true;
                    finish();
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String loadedUrl) {
                pageLoaded = true;
                if (binding != null) {
                    binding.loadingOverlay.setVisibility(View.GONE);
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request,
                                        WebResourceError error) {
                if (!request.isForMainFrame() || previewFinishing) {
                    return;
                }
                if (binding != null) {
                    binding.loadingOverlay.setVisibility(View.VISIBLE);
                    binding.previewStatus.setText(R.string.scanner_preview_lost);
                }
            }
        });
    }

    private void requestPreviewPermissions() {
        if (!hasWifiPermissions()) {
            wifiPermissionLauncher.launch(requiredWifiPermissions());
            return;
        }
        scheduleNetworkRequest();
    }

    private void scheduleNetworkRequest() {
        if (isFinishing() || isDestroyed()) {
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU
                && !isLocationServiceEnabled()) {
            toast(getString(R.string.scanner_preview_location));
            finish();
            return;
        }
        handler.postDelayed(this::requestNetwork, INITIAL_NETWORK_DELAY_MS);
    }

    private static String[] requiredWifiPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return new String[]{Manifest.permission.NEARBY_WIFI_DEVICES};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION};
    }

    private boolean hasWifiPermissions() {
        for (String permission : requiredWifiPermissions()) {
            if (ContextCompat.checkSelfPermission(this, permission)
                    != PackageManager.PERMISSION_GRANTED) {
                return false;
            }
        }
        return true;
    }

    private boolean isLocationServiceEnabled() {
        LocationManager manager = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        return manager != null && manager.isLocationEnabled();
    }

    private void requestNetwork() {
        if (isFinishing() || isDestroyed() || previewFinishing || networkRequested
                || networkBound) {
            return;
        }
        if (connectivityManager == null) {
            failPreview(getString(R.string.scanner_preview_unavailable));
            return;
        }
        unregisterNetworkRequest();
        networkAttempts++;

        WifiNetworkSpecifier.Builder builder = new WifiNetworkSpecifier.Builder().setSsid(ssid);
        if (password != null && !password.isEmpty()) {
            builder.setWpa2Passphrase(password);
        }
        WifiNetworkSpecifier specifier = builder.build();
        NetworkRequest request = new NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .setNetworkSpecifier(specifier)
                .build();

        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override
            public void onAvailable(Network network) {
                handler.post(() -> onPreviewNetworkAvailable(network));
            }

            @Override
            public void onUnavailable() {
                handler.post(ScannerPreviewActivity.this::onPreviewNetworkUnavailable);
            }

            @Override
            public void onLost(Network network) {
                handler.post(ScannerPreviewActivity.this::onPreviewNetworkLost);
            }
        };
        try {
            connectivityManager.requestNetwork(request, networkCallback,
                    NETWORK_REQUEST_TIMEOUT_MS);
            networkRequested = true;
        } catch (RuntimeException e) {
            networkCallback = null;
            failPreview(getString(R.string.scan_scanner_connect_failed));
        }
    }

    private void onPreviewNetworkAvailable(Network network) {
        if (isFinishing() || isDestroyed() || previewFinishing) {
            return;
        }
        networkRequested = false;
        boolean bound = bindPreviewNetwork(network);
        if (!bound) {
            failPreview(getString(R.string.scan_scanner_connect_failed));
            return;
        }
        if (binding != null) {
            binding.loadingOverlay.setVisibility(View.VISIBLE);
            binding.previewStatus.setText(R.string.scanner_preview_connecting);
        }
        binding.webView.loadUrl(url);
    }

    private void onPreviewNetworkUnavailable() {
        if (isFinishing() || isDestroyed() || previewFinishing) {
            return;
        }
        networkRequested = false;
        networkCallback = null;
        if (networkAttempts < MAX_NETWORK_ATTEMPTS) {
            if (binding != null) {
                binding.loadingOverlay.setVisibility(View.VISIBLE);
                binding.previewStatus.setText(R.string.scanner_preview_retrying);
            }
            handler.postDelayed(this::requestNetwork, NETWORK_RETRY_DELAY_MS);
        } else {
            failPreview(getString(R.string.scanner_preview_unavailable));
        }
    }

    private void onPreviewNetworkLost() {
        if (isFinishing() || isDestroyed() || previewFinishing || !pageLoaded) {
            return;
        }
        toast(getString(R.string.scanner_preview_lost));
        finish();
    }

    @SuppressWarnings("deprecation")
    private boolean bindPreviewNetwork(Network network) {
        if (connectivityManager == null) {
            return false;
        }
        if (connectivityManager.bindProcessToNetwork(network)) {
            networkBound = true;
            return true;
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private void unbindPreviewNetwork() {
        if (networkBound && connectivityManager != null) {
            connectivityManager.bindProcessToNetwork(null);
            networkBound = false;
        }
    }

    private void unregisterNetworkRequest() {
        if (networkCallback != null && connectivityManager != null) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback);
            } catch (RuntimeException ignored) {
                // 回调可能已经随请求超时结束。
            }
        }
        networkCallback = null;
        networkRequested = false;
    }

    private void failPreview(String message) {
        if (previewFinishing || isFinishing() || isDestroyed()) {
            return;
        }
        previewFinishing = true;
        toast(getString(R.string.scanner_preview_failed, message));
        finish();
    }

    private void stopPreviewThenFinish() {
        if (previewFinishing || isFinishing() || isDestroyed()) {
            return;
        }
        previewFinishing = true;
        if (binding != null && binding.webView != null && pageLoaded) {
            binding.webView.loadUrl(url + "stop");
        }
        handler.postDelayed(this::finish, 800L);
    }
}
