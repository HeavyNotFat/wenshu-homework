# 作业统计

作业统计（WenShu）按端拆分在同一仓库维护。主分支整合了 Android 客户端、ESP32-CAM 扫码机固件、Windows 完整客户端和 Windows 轻量版。

## 目录

- `android/`：Android 手机端，支持手机扫码和外置蓝牙扫码机。
- `hardware/`：ESP32-CAM 扫码机固件，使用 PlatformIO。
- `desktop/`：Windows 完整客户端，包含名单导入、二维码打印、扫码、统计和云空间。
- `desktop-lite/`：Windows 轻量版，聚焦扫码收缴和统计表。

服务端部署源码单独维护在 `serversrc` 分支。各客户端目录内原有的 `server` 文件夹跟随原项目保留，正式服务端部署请以 `serversrc` 分支为准。

## 分支

- `main`：四个项目合并后的整合分支。
- `android`、`hardware`、`desktop`、`desktop-lite`：各端独立分支，分支根目录即对应项目。
- `serversrc`：服务端源码和部署配置。

## 构建

Android 需要 JDK 21 和 Android SDK 37：

```powershell
cd android
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebug
```

扫码机固件需要 PlatformIO：

```powershell
cd hardware
pio run -e esp32cam
```

Windows 客户端和轻量版：

```powershell
cd desktop
python -m pip install -r requirements.txt
python main.py
```

```powershell
cd desktop-lite
python -m pip install -r requirements.txt
python main.py
```

## 配置与隐私

各端 README 记录了构建和本机配置。真实服务器凭据、SSH 密钥、数据库口令、无线网络密码、二维码正式口令、签名证书、登录令牌和学生个人数据不要提交。桌面二维码口令通过完整版设置或环境变量 `WENSHU_QR_SECRET` 提供；扫码机网络和热点密码在 `hardware/include/app_config.h` 中用占位值，烧录前请在本机填写。
