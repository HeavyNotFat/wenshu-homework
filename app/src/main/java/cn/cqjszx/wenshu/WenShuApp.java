package cn.cqjszx.wenshu;

import android.app.Application;

import java.io.File;

import cn.cqjszx.wenshu.auth.AuthManager;
import cn.cqjszx.wenshu.auth.CarrierAuth;
import cn.cqjszx.wenshu.cloud.CloudFilesClient;
import cn.cqjszx.wenshu.cloud.ExportCloudApi;
import cn.cqjszx.wenshu.cloud.HttpExportCloudApi;
import cn.cqjszx.wenshu.crypto.QrCrypto;
import cn.cqjszx.wenshu.data.db.AppDatabase;
import cn.cqjszx.wenshu.data.db.ClassDatabaseMigrator;
import cn.cqjszx.wenshu.data.db.ClassDatabaseStore;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;
import cn.cqjszx.wenshu.data.presets.PresetStore;
import cn.cqjszx.wenshu.data.repo.AppRepository;
import cn.cqjszx.wenshu.net.SyncEngine;
import cn.cqjszx.wenshu.util.AppExecutors;
import cn.cqjszx.wenshu.util.AutoSync;

public class WenShuApp extends Application {

    private static final String EXPORT_QUEUE_FILE = "export_uploads.tsv";

    private static WenShuApp instance;

    private AppDatabase database;
    private ClassDatabaseStore classStore;
    private AppPrefs prefs;
    private AppExecutors executors;
    private AppRepository repository;
    private SyncEngine syncEngine;
    private HttpExportCloudApi exportCloudApi;
    private CloudFilesClient cloudFiles;
    private AuthManager authManager;
    private PresetStore presetStore;

    private volatile QrCrypto qrCrypto;
    private volatile String qrCryptoCacheKey;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        executors = new AppExecutors();
        prefs = new AppPrefs(this);
        database = AppDatabase.get(this);
        classStore = ClassDatabaseStore.forContext(this, database);
        repository = new AppRepository(database, classStore, prefs, executors);
        syncEngine = new SyncEngine(repository, database, classStore, prefs, executors);
        authManager = new AuthManager(prefs, executors);
        presetStore = new PresetStore(this);
        cloudFiles = new CloudFilesClient(prefs);
        // 阿里云号码认证要求启动阶段完成 setAuthSDKInfo；未放 AAR/密钥时内部自动跳过
        CarrierAuth.preload(this);
        exportCloudApi = new HttpExportCloudApi(this, prefs, executors,
                new File(getFilesDir(), EXPORT_QUEUE_FILE));
        // 旧版单库数据拆到每班独立库，必须排在其他磁盘任务之前
        executors.disk(() -> ClassDatabaseMigrator.runIfNeeded(database, prefs, classStore));
        // 上次没传完的导出文件在这里补传一次
        executors.disk(exportCloudApi::retryPending);
        // 密钥派生要跑 6 万次 PBKDF2，提前在后台算好，避免首次进扫码页时卡主线程
        executors.light(this::qrCrypto);
        AutoSync.startPeriodic();
        AutoSync.request();
    }

    public static WenShuApp get() {
        return instance;
    }

    public AppDatabase database() {
        return database;
    }

    public ClassDatabaseStore classStore() {
        return classStore;
    }

    public AppPrefs prefs() {
        return prefs;
    }

    public AppExecutors executors() {
        return executors;
    }

    public AppRepository repository() {
        return repository;
    }

    public SyncEngine syncEngine() {
        return syncEngine;
    }

    public ExportCloudApi exportCloudApi() {
        return exportCloudApi;
    }

    public HttpExportCloudApi exportUploads() {
        return exportCloudApi;
    }

    public CloudFilesClient cloudFiles() {
        return cloudFiles;
    }

    /** 同步成功后顺手补传上次没传完的导出文件。 */
    public void retryPendingUploads() {
        if (exportCloudApi != null) {
            exportCloudApi.retryPending();
        }
    }

    public AuthManager authManager() {
        return authManager;
    }

    public PresetStore presetStore() {
        return presetStore;
    }

    /**
     * 密钥派生较慢（PBKDF2），按口令+机构标识缓存实例；设置改动后自动失效。
     */
    public QrCrypto qrCrypto() {
        String cacheKey = prefs.getSecret() + '\u0000' + prefs.getIssuer();
        QrCrypto local = qrCrypto;
        if (local != null && cacheKey.equals(qrCryptoCacheKey)) {
            return local;
        }
        synchronized (this) {
            if (qrCrypto == null || !cacheKey.equals(qrCryptoCacheKey)) {
                qrCrypto = new QrCrypto(prefs.getSecret(), prefs.getIssuer());
                qrCryptoCacheKey = cacheKey;
            }
            return qrCrypto;
        }
    }
}
