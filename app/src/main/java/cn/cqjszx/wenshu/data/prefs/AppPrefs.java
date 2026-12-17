package cn.cqjszx.wenshu.data.prefs;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;

/** 本地设置：云端地址、登录态、二维码密钥与设备标识。 */
public final class AppPrefs {

    public static final String DEFAULT_BASE_URL = "https://wenshu.cqjszx.cn";
    public static final String DEFAULT_ISSUER = "Wenshu";
    private static final String LEGACY_ISSUER = "CQJSZX";

    private static final String FILE = "wenshu_prefs";
    private static final String KEY_BASE_URL = "base_url";
    private static final String KEY_SECRET = "qr_secret";
    private static final String KEY_ISSUER = "qr_issuer";
    private static final String KEY_DEVICE_NAME = "device_name";
    private static final String KEY_TOKEN = "auth_token";
    private static final String KEY_ACCOUNT = "account";
    private static final String KEY_DISPLAY_NAME = "display_name";
    private static final String KEY_LAST_SYNC = "last_sync_at";
    private static final String KEY_AUTO_SYNC = "auto_sync";
    private static final String KEY_AUTO_UPLOAD = "auto_upload";
    private static final String KEY_WIFI_ONLY_SYNC = "wifi_only_sync";
    private static final String KEY_SCAN_SOUND = "scan_sound";
    private static final String KEY_SCAN_VIBRATION = "scan_vibration";
    private static final String KEY_QR_LAYOUT = "qr_layout";
    private static final String KEY_LAST_CLASS = "last_class_id";
    private static final String KEY_LAST_HOMEWORK = "last_homework_id";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEY_REDUCE_TRANSPARENCY = "reduce_transparency";
    private static final String KEY_THEME = "app_theme";
    private static final String KEY_PHONE = "phone";
    private static final String KEY_AUTH_SKIPPED = "auth_skipped";
    private static final String KEY_CLASS_DB_SPLIT = "class_db_split_v1";

    private final SharedPreferences prefs;

    public AppPrefs(Context context) {
        this(context, FILE);
    }

    /** 指定偏好文件名，供隔离迁移测试等场景使用。 */
    public AppPrefs(Context context, String fileName) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(fileName, Context.MODE_PRIVATE);
    }

    public String getBaseUrl() {
        String value = prefs.getString(KEY_BASE_URL, DEFAULT_BASE_URL);
        if (value == null || value.trim().isEmpty()) {
            return DEFAULT_BASE_URL;
        }
        return normalizeBaseUrl(value);
    }

    public void setBaseUrl(String url) {
        prefs.edit().putString(KEY_BASE_URL, normalizeBaseUrl(url)).apply();
    }

    public static String normalizeBaseUrl(String url) {
        String trimmed = url == null ? "" : url.trim();
        if (trimmed.isEmpty()) {
            return DEFAULT_BASE_URL;
        }
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            trimmed = "https://" + trimmed;
        }
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    public String getSecret() {
        return prefs.getString(KEY_SECRET, "");
    }

    public void setSecret(String secret) {
        prefs.edit().putString(KEY_SECRET, secret == null ? "" : secret.trim()).apply();
    }

    public String getIssuer() {
        String value = prefs.getString(KEY_ISSUER, null);
        if (value == null || value.trim().isEmpty() || LEGACY_ISSUER.equalsIgnoreCase(value.trim())) {
            prefs.edit().putString(KEY_ISSUER, DEFAULT_ISSUER).apply();
            return DEFAULT_ISSUER;
        }
        return value;
    }

    public void setIssuer(String issuer) {
        String value = issuer == null || issuer.trim().isEmpty()
                ? DEFAULT_ISSUER : issuer.trim();
        prefs.edit().putString(KEY_ISSUER, value).apply();
    }

    public String getDeviceName() {
        String value = prefs.getString(KEY_DEVICE_NAME, null);
        if (value == null || value.trim().isEmpty() || "文枢设备".equals(value.trim()) || "作业统计设备".equals(value.trim())) {
            value = defaultDeviceName();
            prefs.edit().putString(KEY_DEVICE_NAME, value).apply();
        }
        return value;
    }

    /** 用手机厂商 + 型号作为默认设备名，方便老师区分多台设备。 */
    public static String defaultDeviceName() {
        String manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.trim();
        String model = Build.MODEL == null ? "" : Build.MODEL.trim();
        if (manufacturer.isEmpty() || model.toLowerCase().startsWith(
                manufacturer.toLowerCase())) {
            return model.isEmpty() ? "Android 设备" : model;
        }
        if (model.isEmpty()) {
            return manufacturer;
        }
        return manufacturer + " " + model;
    }

    public void setDeviceName(String name) {
        prefs.edit().putString(KEY_DEVICE_NAME, name == null ? "" : name.trim()).apply();
    }

    public String getToken() {
        return prefs.getString(KEY_TOKEN, "");
    }

    public void setToken(String token) {
        prefs.edit().putString(KEY_TOKEN, token == null ? "" : token).apply();
    }

    public String getAccount() {
        return prefs.getString(KEY_ACCOUNT, "");
    }

    public void setAccount(String account) {
        prefs.edit().putString(KEY_ACCOUNT, account == null ? "" : account.trim()).apply();
    }

    /** 登录手机号，未登录时为空。 */
    public String getPhone() {
        return prefs.getString(KEY_PHONE, "");
    }

    public void setPhone(String phone) {
        prefs.edit().putString(KEY_PHONE, phone == null ? "" : phone.trim()).apply();
    }

    /** 用户选择「先不登录」后不再每次启动都弹登录页。 */
    public boolean isAuthSkipped() {
        return prefs.getBoolean(KEY_AUTH_SKIPPED, false);
    }

    public void setAuthSkipped(boolean value) {
        prefs.edit().putBoolean(KEY_AUTH_SKIPPED, value).apply();
    }

    public String getDisplayName() {
        return prefs.getString(KEY_DISPLAY_NAME, "");
    }

    public void setDisplayName(String displayName) {
        prefs.edit().putString(KEY_DISPLAY_NAME, displayName == null ? "" : displayName).apply();
    }

    public boolean isLoggedIn() {
        return !getToken().isEmpty();
    }

    public long getLastSyncAt() {
        return prefs.getLong(KEY_LAST_SYNC, 0L);
    }

    public void setLastSyncAt(long value) {
        prefs.edit().putLong(KEY_LAST_SYNC, value).apply();
    }

    public boolean isAutoSync() {
        return prefs.getBoolean(KEY_AUTO_SYNC, true);
    }

    public void setAutoSync(boolean value) {
        prefs.edit().putBoolean(KEY_AUTO_SYNC, value).apply();
    }

    /** 导出后是否自动上传到云存储空间；关闭后仍可在导出完成页手动上传。 */
    public boolean isAutoUpload() {
        return prefs.getBoolean(KEY_AUTO_UPLOAD, true);
    }

    public void setAutoUpload(boolean value) {
        prefs.edit().putBoolean(KEY_AUTO_UPLOAD, value).apply();
    }

    /** 自动同步只在 Wi-Fi 下执行，避免消耗老师的移动流量；手动同步不受限制。 */
    public boolean isWifiOnlySync() {
        return prefs.getBoolean(KEY_WIFI_ONLY_SYNC, false);
    }

    public void setWifiOnlySync(boolean value) {
        prefs.edit().putBoolean(KEY_WIFI_ONLY_SYNC, value).apply();
    }

    public boolean isScanSoundEnabled() {
        return prefs.getBoolean(KEY_SCAN_SOUND, true);
    }

    public void setScanSoundEnabled(boolean value) {
        prefs.edit().putBoolean(KEY_SCAN_SOUND, value).apply();
    }

    public boolean isScanVibrationEnabled() {
        return prefs.getBoolean(KEY_SCAN_VIBRATION, true);
    }

    public void setScanVibrationEnabled(boolean value) {
        prefs.edit().putBoolean(KEY_SCAN_VIBRATION, value).apply();
    }

    /** 二维码打印页的默认排版，存 {@code SheetLayout.Preset} 的名字。 */
    public String getQrLayout() {
        return prefs.getString(KEY_QR_LAYOUT, "LARGE");
    }

    public void setQrLayout(String preset) {
        prefs.edit().putString(KEY_QR_LAYOUT, preset == null ? "LARGE" : preset).apply();
    }

    /** 无障碍：关闭玻璃透明效果，改用实体表面。 */
    public boolean isReducedTransparency() {
        return prefs.getBoolean(KEY_REDUCE_TRANSPARENCY, false);
    }

    public void setReducedTransparency(boolean value) {
        prefs.edit().putBoolean(KEY_REDUCE_TRANSPARENCY, value).apply();
    }

    public String getTheme() {
        return prefs.getString(KEY_THEME, "aurora");
    }

    public void setTheme(String theme) {
        prefs.edit().putString(KEY_THEME, theme == null ? "aurora" : theme).apply();
    }

    public long getLastClassId() {
        return prefs.getLong(KEY_LAST_CLASS, 0L);
    }

    public void setLastClassId(long id) {
        prefs.edit().putLong(KEY_LAST_CLASS, id).apply();
    }

    /** 设备标识：首次生成后固定，用于服务端去重与多设备合并。 */
    public String getDeviceId() {
        String value = prefs.getString(KEY_DEVICE_ID, null);
        if (value == null || value.isEmpty()) {
            value = java.util.UUID.randomUUID().toString();
            prefs.edit().putString(KEY_DEVICE_ID, value).apply();
        }
        return value;
    }

    public long getLastHomeworkId() {
        return prefs.getLong(KEY_LAST_HOMEWORK, 0L);
    }

    public void setLastHomeworkId(long id) {
        prefs.edit().putLong(KEY_LAST_HOMEWORK, id).apply();
    }

    /** 旧版单库数据是否已经拆分到每班独立的数据库文件。 */
    public boolean isClassDbSplitDone() {
        return prefs.getBoolean(KEY_CLASS_DB_SPLIT, false);
    }

    public void setClassDbSplitDone(boolean value) {
        // 迁移要先落盘标记再清空旧表，避免进程被杀后下次把空旧表当成数据源
        prefs.edit().putBoolean(KEY_CLASS_DB_SPLIT, value).commit();
    }
}
