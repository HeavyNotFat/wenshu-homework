# 文枢 · 教师作业收缴工具

面向班主任/课代表的 Android 原生应用：扫学生作业本上的专属加密二维码，实时统计「已交 / 未交」，
一键生成未交名单，并支持把二维码按 A4 排版打印。

界面采用液态玻璃风格：极光渐变背景 + 半透明磨砂卡片 + 圆角胶囊按钮，文案保持极简。

- 语言与构建：Java 11、AGP 9.4、Gradle 9.6、minSdk 29（Android 10）、targetSdk 37
- 相机：CameraX 1.7（连续对焦、点击对焦、手电筒）
- 扫码：Google ML Kit Barcode Scanning 17.3（内置模型，可离线）；单帧可同时识别多个二维码，
  每个码实时画框，自动去重入库
- 导入：文件、URL、拍照 OCR、相册 OCR 四种方式；OCR 用 ML Kit 中文识别，只导入「学号 + 姓名」
- 作业：学科 / 作业名称为可创建 Combo，按登录手机号独立存储并云端同步；页数从名称自动识别（仅本机）
- 导出：按学科导出名单矩阵，一次作业一列（列名「作业名称(月-日)」，单元格 ✓/✗），
  支持时间范围；从班级页进入时自动限定该班
- 主题：设置里可切换极光 / 薄荷 / 日落 / 石墨，四套主题都有浅色与深色背景
- 作业页：下滑收起操作面板、新建作业按钮缩成「+」，回到顶部自动展开
- 二维码打印：左右滑翻页，带 3D 翻书动画；默认排版可在设置里选择
- 设置：按「扫码与打印 / 显示 / 云端同步 / 服务器 / 安全」排列，另有仅 Wi-Fi 同步等选项
- 搜索：姓名、学号、全拼、首字母均可
- 服务器开发文档：设置页内置离线 Activity
- 同步：默认自动同步（页面回前台、扫码/导入后合并触发，5 分钟兜底），保留手动入口
- 结构：底部 hero 导航（班级 / 导入 / 设置），班级卡片上直接有导入按钮
- 设备名默认取手机厂商 + 型号；机构标识默认 `Wenshu`（旧 `CQJSZX` 码仍可识别）
- 本地库：Room 2.8（WAL、外键级联、软删除）
- 二维码：ZXing core（模块级矩阵绘制，打印边缘锐利）
- 加密：`javax.crypto` AES-256-GCM，PBKDF2-HMAC-SHA256 派生

## 界面

| 主界面 | 班级 |
| --- | --- |
| ![主界面](docs/screenshots/11-main-glass.png) | ![班级](docs/screenshots/12-class-glass.png) |

| 导出完成 | 已加入待上传 |
| --- | --- |
| ![导出](docs/screenshots/18-export-done.png) | ![同步](docs/screenshots/19-export-synced.png) |

> 学生名单、扫码、二维码、未交名单截图含真实学生姓名，未随仓库提交，只保留在本机。

设计要点：极光渐变背景（`bg_aurora`）→ 半透明玻璃面板（`bg_glass`，26dp 圆角 + 1dp 高光描边）→
胶囊按钮；所有页面统一 `BaseActivity` 处理系统栏避让，浅色/深色各一套玻璃色板。

## 目录结构

```
app/src/main/java/cn/cqjszx/wenshu/
├── crypto/          QrCrypto 二维码加解密、SyncEnvelope 云同步信封、KeyDerivation
├── data/
│   ├── entity/      SchoolClass / Student / Homework / Submission / OutboxEntry
│   ├── dao/         Room DAO（含未交/已交联表查询、班级与作业聚合视图）
│   ├── db/          AppDatabase
│   ├── imports/     StudentFileParser（xlsx/csv 表头识别）
│   ├── xlsx/        XlsxReader（自研 OOXML 解析，无 POI 运行时依赖）
│   ├── prefs/       AppPrefs
│   └── repo/        AppRepository（唯一数据入口 + 发件箱）
├── net/             ApiClient（HttpURLConnection + 加密信封）、SyncEngine
├── print/           SheetLayout 版面计算、QrSheetRenderer、PDF / 打印适配器
├── qr/              QrEncoder（ZXing 矩阵 → 画布）
├── scan/            BarcodeAnalyzer、RoiCropper、ScanProcessor、ScanDedupCache、ScanOverlayView
├── ui/              11 个 Activity + 适配器 + 对话框
└── util/            执行器、反馈、导出、分享、名单格式化
```

## 三个核心机制的实现要点

### 1. 只有本应用能扫出正确数据

二维码内容不是明文，而是：

```
Base64URL( version(1) | keyId(1) | nonce(12) | AES-256-GCM(密文 + tag) )
```

- 明文：`1 \t 机构标识 \t 学号 \t 生成时间(秒)`
- 密钥：`PBKDF2-HMAC-SHA256(共享口令, salt="wenshu.qr.v1."+口令, 60000, 32B)`，密钥在进程内缓存
- 机构标识参与认证：别的学校打印的码在本校扫描会得到「不属于当前学校」
- 学生用微信扫只能看到一串 Base64；自己伪造明文二维码时 GCM 校验失败 →
  `InvalidQrException.AUTH_FAILED`，界面提示「无效二维码（可能被伪造）」

同一口令在生成端与扫描端一致，因此**任意一台装了文枢的手机都能扫同一批二维码**（多设备场景）。

### 2. A4 排版与 4cm 二维码

`SheetLayout` 以 300DPI 计算 A4（2480×3508px），从「二维码边长 + 名字行高 + 间距」反推行列数，
保证不溢出纸面。默认「大码」版面为 **4 列 × 5 行 = 20 个/页**，每个二维码黑块约 **4.07cm**，
含静区与文字的单格约 4.6×5.2cm。

> 说明：需求里提到的「3 列 × 8 行 + 4.5cm」在 A4 上数学上无法同时成立
> （8×4.5=36cm > 29.7cm）。因此提供三档预设：大码 4×5（约 4.1cm）、中码 4×6（约 3.1cm）、
> 小码 5×7（约 2.5cm），界面会实时显示实际厘米数，按需切换。

导出：`MediaStore` 写入「下载/文枢」，不申请任何存储权限；打印走系统 `PrintManager`
（`PrintedPdfDocument` 逐页渲染，支持取消）。

### 3. 极速连续扫码

- `ImageAnalysis` 设 1280×720 + `STRATEGY_KEEP_ONLY_LATEST` + 单帧 busy 标志，慢机器不积压
- `RoiCropper` 把中心 78% 区域的亮度平面裁成 NV21（色度填 0x80），送 ML Kit 的像素量减少约 40%
  （裁剪失败自动回退整帧）
- 解密 + 查库 + 落库都在仓库的**单线程 IO 执行器**里，识别线程只负责解码
- `ScanDedupCache`：3 秒窗口 + LRU(256)，同一码停留多帧只记一次；数据库主键
  `(homeworkId, studentId)` 兜底幂等
- 反馈：成功 / 重复 / 无效分别对应不同震动与提示音（`ScanFeedback`）

## Excel 导入

支持 SAF 选择 `.xlsx` / `.csv`，按表头识别「学号」「姓名」（兼容 编号/考号、名字/学生姓名 等别名），
识别不到时退回首两列；导入在事务内完成并按 (班级, 学号) 去重。

**为什么不用 Apache POI 运行时**：POI 的 XSSF 依赖 XmlBeans 与 StAX（`javax.xml.stream`），
ART 不提供该包，直接用会 `NoClassDefFoundError`；换 Android 移植版则要多背十几 MB。
学生名单元数据只有一两个工作表，因此自研 `XlsxReader`（zip + DOM）解析速度在几十毫秒级，
且零额外依赖。POI 仍保留在 **单元测试作用域**，用来生成标准 xlsx 并与自研解析器交叉验证
（`XlsxReaderTest`、`StudentFileParserTest`）。

## 云端同步（加密）

`docs/API.md` 定义了完整契约：登录、`/sync/push`（加密信封）、`/sync/pull`（增量）。

- 请求体先用 `SyncEnvelope` 做 AES-256-GCM 封装再发送：即使对象存储/日志/备份被读取，
  没有共享口令也读不到学生名单
- 与二维码密钥使用不同 salt 前缀做域分离
- 本地写操作先落库再进 `sync_outbox`，断网可继续扫码，联网后按
  「班级 → 学生 → 作业 → 收缴记录」的依赖顺序重放
- 拉取按业务主键合并（班级按名称、学生按班级+学号、作业按班级+标题），首次同步不会重复插入

### 云端服务（已部署）

`https://wenshu.cqjszx.cn/api/v1/*` 已上线，技术栈 **PHP 8.5 + MySQL 5.7 + Redis 7**：

- 手机号注册/登录、短信验证码、阿里云一键登录换取手机号
- AES-256-GCM 信封的 `sync/push`、`sync/pull`
- 验证码与限频存 Redis，业务数据存 MySQL；部署细节见 `server/README.md`

```bash
curl https://wenshu.cqjszx.cn/api/v1/health
# {"ok":true,"db":true,"redis":true,"smsConfigured":true,"pnvsConfigured":true}
```

`tools/mock_server.py` 仍保留为离线参考实现与单测联调用。

## 账号与登录（阿里云）

- 手机号注册/登录页为自绘玻璃 UI，无 Google 登录、无 Firebase
- 已解析并接入阿里云官方 SDK（`app/libs/`，Gradle `fileTree` 引入）：
  - 号码认证 `auth_number_product-2.14.25` → 一键登录
  - 短信认证 `sms_auth_library-1.0.4` → 备用发码链路
  - 共用 `main-2.2.3` + `logger-2.2.2`
- 方案密钥已写入 `res/values/pnvs_config.xml`；一键登录 token 由服务端
  `GetMobile` 换手机号，AccessKey 只在服务端 `config.php`
- 短信走阿里云「短信认证」`SendSmsVerifyCode`（赠送签名「恒创联众科技」、模板 `100001`，
  变量 `code`/`min`），核验用 `CheckSmsVerifyCode`
- 正式签名已配置（`release.jks` + `keystore.properties`，均不提交），
  `assembleRelease` 输出与号码认证方案一致的 `app-release.apk`

## 导出与上云

- 名单页「导出 Excel」生成三张表：全部名单（序号/学号/姓名/状态，✓ 已交、✗ 未交，状态按绿/红加粗）、
  未交名单、已交名单；表头冻结 + 自动筛选 + 列宽，学号按文本保存，前导零不丢
- 导出后进入「导出完成」页：可分享文件，或点「同步到云端」
- 云端上传接口先留桩：`ExportCloudApi`（`cloud` 包），当前实现把文件信息写入本地待上传队列
  （`export_uploads.tsv`），页面提示待上传数量；接入真实接口时替换 `WenShuApp` 里的实现即可，
  契约见 `docs/API.md` 第 4 节

## 本机配置（不提交）

- `local.properties`：除 `sdk.dir` 外，可写 `pnvs.scheme.key`、`pnvs.sms.scene.code`、
  `pnvs.scheme.code`；缺省使用 `FILL_ME`，一键登录入口会自动隐藏。
- `server/php/config.php`：从 `server/php/config.example.php` 复制后填写数据库与阿里云密钥。
- `release.jks`、`keystore.properties`、`12班学生信息-清理.xlsx`、`release/` 与各类构建产物
  已写入 `.gitignore`，不会进入仓库。

## 构建与测试

```bash
export JAVA_HOME=/path/to/jdk17-or-21     # AGP 9 需要 JDK 17+
./gradlew :app:assembleDebug              # app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:assembleRelease            # 无 keystore.properties 时输出未签名包

# 正式签名：复制 keystore.properties.example 为 keystore.properties 并填写，
# 再执行 assembleRelease，输出 app-release.apk（已签名）
./gradlew :app:testDebugUnitTest          # 94 个 JVM 单元测试
```

模拟器上的端到端验证（真实名单文件、加密同步、扫码链路）：

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb push 12班学生信息-清理.xlsx /sdcard/Android/data/cn.cqjszx.wenshu.debug/files/seed.xlsx
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
# Excel → Room → 收缴统计 → 未交名单
adb shell am instrument -w -e class cn.cqjszx.wenshu.SeedDataTest \
    cn.cqjszx.wenshu.debug.test/androidx.test.runner.AndroidJUnitRunner
# 加密载荷 → 解密 → 匹配学生 → 落库 → 去重（7 项）
adb shell am instrument -w -e class cn.cqjszx.wenshu.ScanFlowTest \
    cn.cqjszx.wenshu.debug.test/androidx.test.runner.AndroidJUnitRunner
```

实测结果：JVM 94 项全过；模拟器扫描 7 项、单帧多码 1 项、框绘制 2 项、中文 OCR 1 项、拼音 1 项全过；真实名单 61 人导入成功；
导出 PDF 为 4 页 A4（595×842pt）；导出的 xlsx 可被 Excel/WPS 与 openpyxl 正常打开
（三个工作表、冻结表头、自动筛选，状态列 30 个 ✓ / 32 个 ✗）；加密同步把 62 名学生、2 次作业、
85 条收缴记录推到参考服务端，服务端只保存密文批次。

单元测试覆盖：加解密与伪造检测、与 Python 端信封的互通、二维码矩阵、A4 版面几何、
名单文案/CSV、去重窗口、NV21 裁剪结构、xlsx 解析（含与 POI 的交叉验证、真实名单文件）、
Excel 导出（自研写入器 + POI 双向校验）、待上传队列格式与容错。

## 已知边界

- 短信与一键登录均已实测通过；号码认证授权页 Activity 已在 Manifest 声明，
  缺失会报 `600002 唤起授权页失败`
- 扫码页锁定竖屏，平板/大屏上取景框居中显示
- 二维码密钥是**对称共享**方案：能防学生伪造，但无法防「拿到 APK 并逆向出内置口令」；
  若需要更强保证，应改为服务端私钥签名（ECDSA P-256）、客户端只存公钥
- 未做二维码的时效校验（打印好的码可整学期复用），生成时间仅作审计字段
