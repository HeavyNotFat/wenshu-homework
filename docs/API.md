# 云端 API

Android 客户端、`tools/wenshu_cloud.py` 和 `tools/mock_server.py` 共用这份接口约定。线上基地址是 `https://wenshu.cqjszx.cn`；开发时可在 App 设置里改成 Mock 服务地址。线上服务由 PHP、MySQL 和 Redis 组成，部署方式见[服务端说明](../server/README.md)。

## 通用约定

- 生产环境使用 HTTPS。本地 Mock 服务可通过 HTTP 联调。
- 请求和响应使用 `application/json; charset=utf-8`。
- 除健康检查、认证接口和 `/api/v1/app/latest` 外，其他接口都需要 `Authorization: Bearer <token>`。
- 客户端生成并持久化 `X-Device-Id`，后续请求复用该标识。
- Android 请求带 `X-Client-Version: wenshu-android/1.0`。

## 登录

线上登录使用短信验证码或运营商一键登录，不提供账号密码登录。请求字段见[手机号认证接口](#5-手机号认证接口)。Mock 服务另保留账号密码入口，仅供命令行工具联调。

## 1. 推送变更（加密）

```http
POST /api/v1/sync/push
Authorization: Bearer <token>
```

请求体是加密信封。服务端用同一共享口令解封，再把记录写入 MySQL 业务表；数据库中的同步数据可由服务端读取。

```json
{
  "v": 1,
  "alg": "AES-256-GCM",
  "kid": "cqjszx-1",
  "encrypted": true,
  "deviceId": "设备 UUID",
  "iv": "Base64URL(12 字节随机数)",
  "ct": "Base64URL(密文 + 16 字节 GCM tag)",
  "sha256": "明文 JSON 的 SHA-256（十六进制）",
  "ts": 1765470000
}
```

明文结构与字段：

```json
{
  "deviceId": "设备 UUID",
  "changes": {
    "classes": [
      { "clientId": "device:1", "remoteId": "可选", "name": "初二(12)班",
        "grade": "初二", "deleted": false, "updatedAt": 1765470000000 }
    ],
    "students": [
      { "clientId": "device:1000", "remoteId": "可选", "classRemoteId": "班级远程 ID",
        "studentNo": "01", "name": "张三", "seatNo": 1,
        "deleted": false, "updatedAt": 1765470000000 }
    ],
    "homeworks": [
      { "clientId": "device:2", "remoteId": "可选", "classRemoteId": "班级远程 ID",
        "title": "数学大本", "subject": "数学", "dueAt": 0,
        "deleted": false, "updatedAt": 1765470000000 }
    ],
    "submissions": [
      { "clientId": "device:1000", "homeworkRemoteId": "作业远程 ID",
        "studentRemoteId": "学生远程 ID", "classRemoteId": "班级远程 ID",
        "scannedAt": 1765470000000, "qrPayload": "加密二维码原文",
        "deviceName": "12班讲台平板" }
    ]
  }
}
```

- 客户端先推班级，再推学生/作业，最后推收缴记录；父级没有 `remoteId` 时本轮跳过，下一轮重试。
- `clientId` 是客户端记录的本地标识。服务端在响应 `ids` 中返回对应的 `remoteId`，客户端据此回填本地记录。
- 删除用 `deleted: true` 表示，客户端和服务端都保留软删除记录。
- `homeworks.title` 存「作业项」名称（如「数学大本」），同一班级里 title 相同的多条作业是
  同一作业项的不同布置日；服务端按 `remoteId` 区分，不要求 title 唯一。
  当天的内容备注（如 P110）与补交标记只存在本机，不上行。

成功响应：

```json
{
  "accepted": { "classes": 1, "students": 1, "homeworks": 1, "submissions": 1 },
  "ids": {
    "classes": { "device:1": "c-9f1" },
    "students": { "device:1000": "s-001" },
    "homeworks": { "device:2": "h-1" }
  }
}
```

`ids` 是「客户端 ID → 远程 ID」的映射，客户端据此回填本地记录的 `remoteId`。
若服务端拒绝解密（口令不一致），返回 `400 {"message": "解密失败：..."}`。

## 2. 拉取增量

```http
GET /api/v1/sync/pull?since=<毫秒时间戳>&deviceId=<设备 UUID>
Authorization: Bearer <token>
```

响应：

```json
{
  "cursor": 1765470300000,
  "classes": [
    { "remoteId": "c-9f1", "name": "初二(12)班", "grade": "初二",
      "deleted": false, "updatedAt": 1765470000000 }
  ],
  "students": [
    { "remoteId": "s-001", "classRemoteId": "c-9f1", "studentNo": "01",
      "name": "张三", "seatNo": 1, "deleted": false, "updatedAt": 1765470000000 }
  ],
  "homeworks": [
    { "remoteId": "h-1", "classRemoteId": "c-9f1", "title": "数学大本",
      "subject": "数学", "dueAt": 0, "deleted": false, "updatedAt": 1765470000000 }
  ],
  "submissions": [
    { "homeworkRemoteId": "h-1", "studentRemoteId": "s-001",
      "scannedAt": 1765470000000, "qrPayload": "...", "deviceName": "讲台平板" }
  ]
}
```

- `cursor` 由服务端返回，客户端下次拉取时作为 `since`。
- 当前 PHP 实现按 `since` 筛选班级、学生和作业；收缴记录每次都全量返回。
- 线上服务当前直接返回 JSON。客户端也支持 `encrypted: true` 的响应，并会用同步密钥解密 `iv` 和 `ct`。

## 3. 加密格式

- 共享口令：App 设置中的二维码密钥；服务端配置同一口令。
- 同步密钥：`PBKDF2-HMAC-SHA256(secret, salt="wenshu.cloud.v1." + kid, 60000 次, 32 字节)`。
- 加密：`AES-256-GCM`，随机 12 字节 IV，16 字节认证标签附在密文尾部。
- 附加认证数据：`wenshu.sync.v1|<kid>`。
- 二进制字段使用无填充的 Base64URL 编码。

二维码使用同一口令，但 salt 前缀是 `wenshu.qr.v1.`，派生密钥与同步密钥不同。两把密钥仍依赖同一口令；口令泄露时，两者都需要更换。

二维码载荷布局：`version(1) | keyId(1) | nonce(12) | AES-GCM 密文 + tag`。版本 1 的明文为 `1 \t 机构标识 \t 学号 \t 生成时间(秒)`；版本 2 的明文为 `2 \t 机构标识 \t 学号 \t 班级标识`，用班级标识替换时间字段以保持二维码仍为 37 模块。新版本 App 同时支持解出版本 1 和版本 2，旧版本 App 扫到版本 2 会提示版本不匹配。

班级标识由 `ClassQrCode` 生成：班级已同步时取 `remoteId` 的短哈希（`r` 前缀），未同步时取本机班级 ID + 创建时间的短哈希（`l` 前缀）。扫描端同时接受当前班的远程码和本机码，避免同步前打印的二维码在同步后失效；扫到其他班标识时不会落库，扫码页顶部给出一次性提示条。

## 参考实现

```bash
# 在本机设置共享口令，不要把真实口令写入脚本或仓库
export WENSHU_SECRET='<共享口令>'

# 启动只监听 127.0.0.1 的 Mock 服务
python tools/mock_server.py --port 8787 --db dist/cloud.db --secret "$WENSHU_SECRET"

# 命令行工具只推送本地名单；teacher / wenshu 是 Mock 服务的默认账号
python tools/wenshu_cloud.py --xlsx roster.xlsx --base-url http://127.0.0.1:8787 \
    --secret "$WENSHU_SECRET" --account teacher --password wenshu --push
```

此命令使用 Mock 服务的账号密码入口。仓库内 PHP 服务已接入短信与运营商登录，并实现了报表上传接口。

## 4. 云存储（导出文件上传）

导出完成的报表、二维码 PDF/PNG 会自动上传到云存储空间（设置里可关），成功后从本机待上传队列移除。
服务端把文件写到 `storage.root` 指定的目录（线上为 `/www/wwwdata/wenshu`，
按 `账号哈希/YYYYMM/原文件名` 分层，重名自动加 ` (1)` 之类的序号），该目录不在任何站点根目录里，
因此**没有公开下载地址**；列表与下载都要带登录令牌，且只能取到自己账号的文件。

### 4.1 上传（加密信封）

```http
POST /api/v1/files
Authorization: Bearer <token>
```

请求体沿用同步信封（`encrypted: true`），明文结构：

```json
{
  "deviceId": "设备 UUID",
  "export": {
    "displayName": "作业统计-12班-26-12-13.xlsx",
    "sizeBytes": 20480,
    "mime": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "category": "excel",
    "className": "初二(12)班",
    "title": "数学练习册 P32",
    "createdAt": 1765500000000,
    "contentSha256": "文件内容 SHA-256",
    "source": "android",
    "deviceName": "HUAWEI MatePad"
  },
  "file": {
    "mime": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "dataBase64": "xlsx 字节的 Base64"
  }
}
```

成功响应：

```json
{"ok": true,
 "file": {"remoteId": "e-1", "displayName": "...", "sizeBytes": 20480, "mime": "...",
          "category": "excel", "contentSha256": "...", "className": "...", "title": "...",
          "deviceName": "...", "source": "android", "createdAt": 1765500000000,
          "downloadCount": 0},
 "storage": {"usedBytes": 20480, "quotaBytes": 536870912, "fileCount": 1,
             "globalUsedBytes": 20480, "globalQuotaBytes": 4294967296}}
```

单文件上限 24MB（Base64 解码后），超过账号配额返回 `413`。上传失败时客户端把记录留在
`filesDir/export_uploads.tsv` 队列里，下次启动或同步成功后重试。

同一账号内容相同（`contentSha256` 一致）且未删除的文件只保留一条记录：命中时复用原记录与磁盘文件、
只刷新展示名称等元信息，响应里带 `"deduplicated": true`，`file.remoteId` 仍是原来那条。
两端都会重试上传队列，没有这层去重就会出现同名重复记录、白占配额。

### 4.2 列表 / 下载 / 删除

```http
GET  /api/v1/files?limit=100&category=excel&q=关键词
GET  /api/v1/storage
GET  /api/v1/files/{remoteId}/download
POST /api/v1/files/{remoteId}/delete
```

列表按 `createdAt` 倒序，只返回当前账号未删除的文件；下载返回文件字节，文件名放在
`Content-Disposition` 里；删除是软删除并移除磁盘文件。跨账号访问统一返回 404。

### 4.3 预设同步

```http
GET  /api/v1/presets
POST /api/v1/presets    {"subjects": ["数学"], "homeworkNames": ["练习册 P32"]}
```

## 5. 手机号认证接口

App 使用以下端点完成短信登录和运营商登录。SDK 配置见[登录接入说明](AUTH.md)。当前 PHP 服务实现 5.1–5.3；5.4–5.5 的短信认证 SDK 接口返回 HTTP 501，尚未启用。

### 5.1 发送短信验证码

```http
POST /api/v1/auth/sms/send
```

```json
{ "phone": "13800138000", "deviceId": "设备 UUID" }
```

线上成功响应为 `200 {"ok": true, "cooldown": 60}`。本地 Mock 另返回 `devCode`，仅供联调。

服务端校验手机号并限制同一号码的发送频率，再调用阿里云短信接口发送 6 位验证码。验证码有效 5 分钟，60 秒内不能重复发送；响应中不得包含验证码。

### 5.2 校验验证码并登录/注册

```http
POST /api/v1/auth/sms/verify
```

```json
{ "phone": "13800138000", "code": "123456", "deviceId": "...", "deviceName": "..." }
```

成功：

```json
{
  "token": "登录令牌",
  "phone": "13800138000",
  "displayName": "张老师",
  "registered": true
}
```

失败：`401 {"message": "验证码错误或已过期"}`、`429 {"message": "操作过于频繁"}`。

### 5.3 运营商一键登录

```http
POST /api/v1/auth/pnvs/login
```

```json
{ "carrierToken": "SDK 返回的运营商 token", "deviceId": "...", "deviceName": "..." }
```

服务端从私有配置文件读取 RAM AccessKey，调用阿里云号码认证 `GetMobile` 换取手机号，再签发与 5.2 相同结构的响应。
同一手机号首次出现即注册。

> AccessKey 只放在服务端私有配置文件中，不放进 APK。

### 5.4 短信认证 SDK：获取短时凭据

```http
POST /api/v1/auth/sms/tokens
```

```json
{ "sceneCode": "短信认证方案号", "deviceId": "...", "deviceName": "..." }
```

成功：

```json
{
  "bizToken": "...",
  "accessKeyId": "STS AccessKeyId",
  "accessKeySecret": "STS AccessKeySecret",
  "stsToken": "STS Token",
  "expiredTimeMills": 1765503600000
}
```

服务端调用阿里云 `GetSmsAuthTokens`（`dypnsapi`）获取，客户端 SDK 用它在本地发短信。
返回的是短时 STS 凭据，可以下发给 App；主账号 AccessKey 绝不能下发。

### 5.5 短信认证 SDK：校验验证码并登录

```http
POST /api/v1/auth/sms/verify-sdk
```

```json
{ "phone": "13800138000", "smsToken": "SDK 返回的 smsVerifyToken",
  "code": "123456", "deviceId": "...", "deviceName": "..." }
```

服务端调用阿里云 `VerifySmsCode` 校验后，返回与 5.2 相同的登录响应。

## 6. 应用更新

```http
GET /api/v1/app/latest
```

```json
{
  "versionCode": 30,
  "versionName": "3.8",
  "url": "https://wenshu.cqjszx.cn/download/wenshu-3.8.apk",
  "notes": "液态玻璃去掉白色光斑和斜向反光，改为低对比磨砂质感；主操作统一使用蓝色，普通操作使用中性色，绿色和橙色只用于状态提示；设置页的“显示”里新增亮色、暗色、跟随系统三张基调预览卡，默认跟随系统；需扫码机固件 3.5。",
  "size": 79036918
}
```

客户端用设置里的云端基地址拼出这个地址，直接向 `https://wenshu.cqjszx.cn` 查询；
打开应用时自动检查一次，发现 `versionCode` 大于当前安装包就弹出确认框，确认后下载 APK 并调起安装。
设置页也保留手动检查入口。服务端读取 `api/update.json`，APK 放在站点 `download/` 目录下。

安装包版本号仍为 3.8（versionCode 30）时，旧 3.8 客户端只比较 versionCode。服务端对不带 `X-WenShu-Build: 20261220-ui` 的请求返回兼容用的 `"versionCode": 31`，让旧安装包触发一次更新提示；当前构建携带该请求头，拿到 `update.json` 中真实的 `versionCode: 30`，安装后不会再次提示。
