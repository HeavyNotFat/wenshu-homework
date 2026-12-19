# 作业统计 Windows 客户端

作业统计（WenShu）用于记录班级作业收缴情况：导入学生名单、打印加密二维码、扫码登记已交、按作业项生成统计表与 Excel 报表。
本仓库是同一套业务的 **Windows 桌面端**，界面用 PyQt5 + QFluentWidgets，功能与 Android 端对齐，并新增 **云存储空间**：
手机端与电脑端导出的所有文件都会进同一个云端空间，按账号隔离，可以通过令牌下载回本机。

![首页](docs/screenshots/01-home.png)

![班级作业](docs/screenshots/02-class.png)

![扫码收缴](docs/screenshots/03-scan.png)

![云存储空间](docs/screenshots/04-storage.png)

## 功能对照

| 能力 | Android 端 | Windows 客户端 |
| --- | --- | --- |
| 班级 / 学生 / 作业项管理 | ✓ | ✓（卡片列表 + 表格，支持拼音搜索） |
| 作业项与布置日 | 同名作业 = 一项多列，可加列 / 改名 / 删列 | ✓（作业统计页可加一天、改本次内容、重命名、删列） |
| 学生名单导入 | xlsx / csv / 链接 / 拍照 OCR | xlsx / csv / 链接 / 粘贴文本（导入前预览） |
| 二维码生成与打印 | A4 排版、PDF / PNG、系统打印 | A4 排版、PDF / PNG、系统打印（同一套几何参数） |
| 扫码收作业 | CameraX + ML Kit，多码 | 摄像头（多码同识别、可选并记忆设备）、USB 扫码枪、图片识别、手输搜索 |
| 作业统计表 | 学生 × 布置日矩阵，格子改状态 | ✓（左侧三列冻结、日期列横向滚动） |
| 未交名单 | 复制 / 分享 / 导出 Excel | 复制 / 导出 CSV / 导出 Excel |
| 学科统计导出 | 学科 + 日期范围 | 学科 + 班级 + 日期范围，带矩阵预览 |
| 云端同步 | 加密信封推拉 | 同一接口、同一口令域 |
| 云存储空间 | 列表 / 下载 / 删除 / 上传本地文件 | 列表 / 配额 / 分类筛选 / 下载 / 删除 / 拖拽上传 |
| 导出自动上云 | ✓ | ✓（可在设置里关闭） |
| 服务端文档 | 内置 WebView 页面 | 内置离线 HTML 文档 + 服务状态检测 |

## 目录

```
main.py                  启动入口（--data-dir / --theme / --width / --height）
app/config.py            设置与数据目录
app/core/                加密、数据库、仓库、接口、同步、导出、二维码、云存储
app/ui/                  页面（首页/班级/学生/扫码/二维码/作业统计/名单/科目/云存储/设置）
server/php/index.php     线上 API（新增云存储路由）
server/README.md         服务端部署与运维
docs/API.md              客户端使用的接口约定
tools/make_icon.py       由 Android 自适应图标生成桌面图标
tools/build_exe.ps1      可选的 PyInstaller 打包脚本
```

## 运行

需要 Python 3.10+（开发环境为 3.12）与 Windows 10/11。

```powershell
python -m pip install -r requirements.txt
python main.py
```

窗口图标与 Android 端自适应图标同源（由 `tools/make_icon.py` 从同一套路径参数生成 `assets/wenshu.png` 与
`assets/wenshu.ico`）；默认窗口 1160×760 并在当前屏幕居中，屏幕较小时自动收窄，最小 1000×640。

数据默认保存在 `%LOCALAPPDATA%\WenShu`（可用 `--data-dir` 指定），导出的文件默认写到 `下载\作业统计`。
第一次使用可以按下面的顺序走：

1. 设置 → 云端地址保持 `https://wenshu.cqjszx.cn`，点「检测连接」确认服务可用。
2. 设置 → 手机号登录，输入手机号与短信验证码（与 Android 端同一个账号）。
3. 首页新建班级 → 导入学生名单 → 二维码打印 → 新建作业项 → 开始扫码。

作业项是「数学大本」这类可复用的收缴任务，一项下按天布置（一行 `homeworks` 就是一天 / 统计表的一列）。
同一天重复点扫码不会重复建列；「统计」页里可以把某格改成补交或取消记录，也可以给某一天补写「本次内容」（如 `P110`）。

二维码密钥与机构标识决定二维码能否和手机端互扫：公共仓库的默认口令是占位值 `FILL_ME`，不能用于正式数据；正式使用时在设置中填写与手机端一致的密钥（也可用环境变量 `WENSHU_QR_SECRET` 提供），不要提交真实密钥。

## 隐私与本地配置

仓库不包含真实部署服务器的 SSH 地址、端口、私钥、数据库口令、二维码正式口令、无线网络密码或签名证书私钥。`server/php/config.php`、`.env*`、`.ssh/`、证书文件、本机日志和构建产物均已在 `.gitignore` 中排除。二维码正式口令可在设置中填写，或用环境变量 `WENSHU_QR_SECRET` 提供。

## 云存储空间

- 导出的收缴 Excel、科目统计 Excel、二维码 PDF/PNG 默认导出后自动上传（设置里可关闭）；也可以手动「上传到云存储」。
- 云端文件按登录账号隔离：列表、下载、删除都要求 Bearer 令牌，服务端校验文件归属；**没有公开下载地址**。
- 文件实际存放在站点目录之外的 `/www/wwwdata/wenshu_storage/`，磁盘名是 `<账号哈希>/<年月>/<uuid>.<扩展名>`；
  接口目录也改成"`/api/` 只执行 index.php"，站点里的备份/临时文件不会被静态返回（见 [server/README.md](server/README.md)）。
- 单账号默认配额 512MB，服务器总配额 4GB（在 `server/php/index.php` 的配置项里调整）；单文件上限 30MB。
- 手机端导出后如果离线，会自动进入待上传队列，下次同步或启动时补传。
- 手机与电脑看到的是同一个空间：手机上传的在电脑上能下载，电脑上传的手机也能下载。

## 导出文件命名（与 Android 端一致）

| 文件 | 命名 |
| --- | --- |
| 作业统计 Excel | `作业统计-<班级>-<yy-MM-dd>.xlsx` |
| 收缴统计 Excel | `作业统计-<班级>-<作业>-收缴统计.xlsx` |
| 科目统计 Excel | `作业统计-[<班级>-]<学科>-科目统计-<开始>_<结束>.xlsx` |
| 二维码 PDF | `作业统计-<班级>-二维码.pdf` |
| 二维码 PNG | `作业统计-<班级>-二维码-第N页.png` 或单页时 `作业统计-<班级>-二维码.png` |
| 名单 CSV | `作业统计-<班级>-<作业>-收缴统计-<未交/已交>名单.csv` |

非法字符 `\ / : * ? " < > |` 统一替换为 `_`。

## 扫码方式

1. **USB / 蓝牙扫码枪**：扫码页的输入框默认获得焦点，扫完回车即可；也支持直接粘贴二维码原文。
2. **摄像头**：点击右上角相机图标打开，pyzbar 与 OpenCV 两个解码器结果取并集；
   **同一画面里的多张二维码会一次全部识别**，界面汇总成「N 人已交 / 姓名列表」。
   为了认远处的码，打开摄像头时会请求 1440p（不足再退 1080p），识别时会自动做灰度增强、
   2 倍放大与 2×2/3×3 重叠分块（按原生分辨率），所以画面里码比较小也能认出来。
   经验值：二维码在画面里至少要占约 120 像素宽（每模块 3 像素）；再小的话请靠近一点，
   或者把二维码打印得大一些。
   摄像头可以在预览下方下拉选择（自动探测可用设备），选择结果会记住，下次进入直接用这台。
   Windows 上优先用 Media Foundation 打开，老设备回退 DirectShow；探测失败不会往控制台刷 OpenCV 警告。
3. **图片识别**：右上角图片图标选择照片或截图，一张图里有多张码时也会全部识别。
4. **手输**：右上角「手输」输入学号、姓名、全拼或首字母，按匹配强度排序列出候选人；
   点一行即记为已交，回车直接记最匹配的那位（分数 ≥ 76 或只有唯一候选），记完自动清空输入，方便连续补录。
5. **手动录入**：按完整学号补录，适合学生忘带二维码又知道学号的情况。

**默认没有提示音**：连续扫码时每响一下都很吵，需要提示音可以在
设置 → 扫码与安全 → 「扫码成功提示音」打开。

重复扫码不会重复计数，同一学生在同一作业里只会有一条记录；最近识别列表里可以撤销误扫。
「结束收缴」可以选择「查看未交名单」或「返回班级」；点取消/关闭对话框则继续扫码，不会退出页面。

## 打包为 exe

Windows x64 发布使用项目的 `.venv`，不回退到系统 Python。复建本次环境请用 **CPython 3.12.2 x64**（脚本接受 3.12.x）；PyInstaller、hooks 和运行依赖的完整版本锁在 `tools/build_exe.ps1` 中。已配好本项目环境的机器不需要重新安装。

```powershell
# 从仓库根执行；仅第一次在没有 .venv 时创建
py -3.12-64 -m venv .venv

# 使用两个新的或空的目录。首次准备加 -InstallDependencies；之后构建不自动安装或更新包。
$out = @{ DistPath = '.\artifacts\rc1\dist'; WorkPath = '.\artifacts\rc1\build' }
.\tools\build_exe.ps1 @out -InstallDependencies
```

- **只做预检**：在已准备好的环境中运行 `.\tools\build_exe.ps1 @out -CheckOnly`；去掉 `-CheckOnly` 即构建。如果 zbar DLL 在干净的构建机上无法加载，请检查 Microsoft Visual C++ 2013 x64 运行库（`MSVCR120.dll`）。
- **隔离输出**：`-DistPath`、`-WorkPath` 的相对路径按仓库根解析；默认分别为 `dist`、`build`。两个目录须为空或尚不存在，不可互相包含，也不能位于 `assets` 或 `docs` 内。每次复建换一对空目录，旧包不被覆盖，PyInstaller 的缓存也留在对应工作目录。
- **分发**：ZIP 位于 `<DistPath>\作业统计-<产品版本>-win64.zip`，版本读取自 exe。整个 ZIP 解压后再运行 `作业统计\作业统计.exe`，不要单发 exe 或移走同级的 `_internal`。脚本输出 ZIP 的 SHA-256 供传输校验；锁定环境不等于不同机器生成的 ZIP 必然逐字节相同。

`作业统计.spec` 是唯一的 onedir 配置。Fluent 的 Qt 资源随 Python 模块导入，不扫描整套可选播放器。摄像头枚举、系统打印和 SVG 等仍由 PyInstaller 的 PyQt5 hooks 收集，保留其所需的原生插件和间接 DLL。OpenCV videoio、pyzbar 的 zbar 和 iconv DLL、Excel、完整的 `assets` 和 `docs` 也保留。禁用 UPX，不随本机 PATH 改变 DLL 压缩方式。

发布前请在目标 Windows 机器用独立 `--data-dir` 验证图片多码、摄像头、Excel 导入导出、PDF/系统打印、窗口图标和离线文档。

### 代码签名

构建会先给 `作业统计.exe` 打 Authenticode 签名再压缩，未签成功就不出 ZIP。默认签名身份 `CN=WenShu Project, O=WenShu, C=CN`，可用 `-SignSubject` 或 `-SignThumbprint` 指定；`-NoSign` 跳过签名（产物会提示「未知发布者」）。时间戳用 DigiCert，失败时自动退回不带时间戳。

```powershell
# 已有 CA 证书：按指纹指定
.\tools\build_exe.ps1 @out -SignThumbprint <证书指纹>

# 只给已构建的 exe 补签名（可重复执行）
.\tools\sign_exe.ps1 -ExePath .\dist\作业统计\作业统计.exe -TrustCurrentUser -ExportCertificate .\dist\wenshu-publisher.cer
```

Windows 只在证书链受信任时才显示发布者名字。自签名证书（`tools/sign_exe.ps1 -CreateSelfSigned`）仅适用于本机或内网：
在管理员 PowerShell 里执行 `certutil.exe -addstore -f Root wenshu-publisher.cer` 与 `certutil.exe -addstore -f TrustedPublisher wenshu-publisher.cer`，
受管机房可用组策略下发同一个 `.cer`。对外分发要彻底消除「Windows 已保护你的电脑」，必须购买受信任 CA 的代码签名证书
（OV 证书仍需累积 SmartScreen 信誉，EV 证书可立即通过）；自签名证书无论装不装信任，在别人电脑上都无法避免该提示。

## 服务端

线上部署在 `wenshu.cqjszx.cn`（宝塔面板，PHP 8.5 + MySQL 5.7 + Redis）。
云存储代码在 `server/php/index.php`，部署方式、opcache 刷新、nginx 目录拒绝与备份策略见 [server/README.md](server/README.md)。

## 已知限制

- 桌面端没有实现 Android 的拍照 OCR 名单导入，改为「粘贴表格文本」与文件/链接导入。
- 二维码打印按 A4 纵向排版：码固定 3.5 / 3.0 / 2.5cm 三档，四边只留 5mm 打印边距，其余区域被
  「二维码 + 姓名学号」铺满，裁剪虚线贯穿整页；打印对话框里保持 A4，选其他纸型会整页缩放。
- 云端文件只做账号级隔离，没有公开分享链接（按需求「不能被别人访问」）。
