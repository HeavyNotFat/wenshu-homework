# 云端接口

Windows 客户端、Android 客户端与 `server/php/index.php` 共用这份约定。线上基地址 `https://wenshu.cqjszx.cn`，
接口前缀 `/api/v1`。除健康检查与认证接口外都需要 `Authorization: Bearer <token>`。

## 通用约定

- 生产环境只走 HTTPS；请求与响应都是 `application/json; charset=utf-8`（下载接口返回二进制）。
- 客户端生成并持久化 `X-Device-Id`（UUID）；请求还带 `X-Device-Name`（URL 编码）与 `X-Client-Version`
  （`wenshu-windows/1.0` 或 `wenshu-android/1.0`）。
- 错误统一返回 `{ "message": "..." }`，HTTP 状态码表达语义（400 参数、401 令牌、404 不存在、413 超限、429 频繁）。

## 1. 健康检查

```http
GET /api/v1/health
```

```json
{"ok": true, "ts": 1797084109652, "db": true, "redis": true,
 "smsConfigured": true, "pnvsConfigured": true}
```

## 2. 手机号登录

```http
POST /api/v1/auth/sms/send     {"phone": "13800138000", "deviceId": "..."}
POST /api/v1/auth/sms/verify   {"phone": "...", "code": "123456", "deviceId": "...", "deviceName": "..."}
```

发送成功返回 `{"ok": true, "cooldown": 60}`；校验成功返回：

```json
{"token": "登录令牌", "phone": "13800138000", "displayName": "张老师", "registered": true}
```

令牌有效期 30 天（`phone|expire` 的 HMAC-SHA256 签名，服务端不落库）。

## 3. 同步

### 3.1 推送（加密信封）

```http
POST /api/v1/sync/push
```

```json
{"v": 1, "alg": "AES-256-GCM", "kid": "cqjszx-1", "encrypted": true,
 "deviceId": "设备 UUID", "iv": "Base64URL(12B)", "ct": "Base64URL(密文+16B tag)",
 "sha256": "明文 SHA-256", "ts": 1765470000}
```

明文包含 `deviceId` 与 `changes`（`classes` / `students` / `homeworks` / `submissions`），字段见
Android 端 `docs/API.md`。响应返回 `accepted` 与 `ids`（客户端 ID → 远端 ID 的映射）。

### 3.2 拉取

```http
GET /api/v1/sync/pull?since=<毫秒>&deviceId=<设备 UUID>
```

返回 `{cursor, classes, students, homeworks, submissions}`；若响应带 `encrypted: true`，客户端会用同一口令解密。

### 3.3 加密参数

| 用途 | salt | AAD |
| --- | --- | --- |
| 云端同步 / 文件信封 | `wenshu.cloud.v1.` + kid | `wenshu.sync.v1|kid` |
| 学生二维码 | `wenshu.qr.v1.` + 口令自身 | `{0x01, 0x01}` |

密钥派生：`PBKDF2-HMAC-SHA256(secret, salt, 60000, 32B)`；加密 `AES-256-GCM`，随机 12 字节 IV，16 字节 tag；
二进制字段用无填充 Base64URL。

## 4. 云存储

文件实际存放在 **站点目录之外** 的 `/www/wwwdata/wenshu_storage/`（`config.php` 的 `storage.root`），
该目录不在任何 nginx root 之下，因此不存在可以被 URL 命中的静态路径；站点里的 `/storage` 路由另有
`return 404` 兜底。下载必须提供服务端签发的令牌，且只能取到自己账号的文件。

磁盘命名：`<sha256(手机号) 前16位>/<YYYYMM>/<uuid>.<ext>`；原始文件名、大小、SHA-256、班级/作业标签只存在
MySQL 的 `files` 表里。

### 4.1 上传（加密信封，Android 与导出文件使用）

```http
POST /api/v1/files
```

请求体即上面的信封，明文结构：

```json
{
  "deviceId": "设备 UUID",
  "export": {
    "displayName": "作业统计-初二(12)班-数学练习册 P32-35-收缴统计.xlsx",
    "sizeBytes": 18432,
    "mime": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "category": "excel",
    "classRemoteId": "可空",
    "homeworkRemoteId": "可空",
    "className": "初二(12)班",
    "title": "数学练习册 P32-35",
    "createdAt": 1765500000000,
    "contentSha256": "文件内容 SHA-256（十六进制）",
    "source": "android",
    "deviceName": "HUAWEI MatePad"
  },
  "file": {
    "mime": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "dataBase64": "文件内容 Base64"
  }
}
```

成功响应：

```json
{"ok": true,
 "file": {"remoteId": "e-...", "displayName": "...", "sizeBytes": 18432, "mime": "...",
          "category": "excel", "contentSha256": "...", "className": "...", "title": "...",
          "deviceName": "...", "source": "android", "createdAt": 1765500000123,
          "downloadCount": 0},
 "storage": {"usedBytes": 18432, "quotaBytes": 536870912, "fileCount": 1,
             "globalUsedBytes": 18432, "globalQuotaBytes": 4294967296}}
```

限制：单文件 ≤ 24MB（Base64 解码后），超过账号配额或服务器总配额返回 413/507。

### 4.2 上传（裸二进制，电脑端大文件使用）

```http
POST /api/v1/files/raw
Content-Type: <文件 MIME>
X-File-Name: <URL 编码的文件名>
X-File-Category: excel|pdf|image|text|other
X-File-Sha256: <十六进制>
X-File-Source: windows
X-File-Class-Name: <URL 编码，可空>
X-File-Title: <URL 编码，可空>
```

请求体就是文件字节，响应同 4.1。上限 28MB（受 `post_max_size=32M` 约束）。

### 4.3 列表

```http
GET /api/v1/files?limit=100&before=<毫秒>&category=excel&q=<关键词>
```

- `limit` 1–200，默认 100；`before` 用于翻页；`category` 与 `q` 可选（`q` 匹配文件名/标题/班级）。
- 只返回当前账号、未删除的文件，按 `createdAt` 倒序。

```json
{"files": [{"remoteId": "...", "displayName": "...", "sizeBytes": 18432, "mime": "...",
            "category": "excel", "contentSha256": "...", "className": "...", "title": "...",
            "deviceName": "...", "source": "android", "createdAt": 1765500000123,
            "downloadCount": 3}],
 "storage": {"usedBytes": 18432, "quotaBytes": 536870912, "fileCount": 1,
             "globalUsedBytes": 18432, "globalQuotaBytes": 4294967296}}
```

### 4.4 下载

```http
GET /api/v1/files/{remoteId}/download
```

返回文件字节，`Content-Disposition: attachment; filename*=UTF-8''...`，`X-Content-Type-Options: nosniff`。
校验归属：别的账号拿同一个 ID 请求会得到 404。

### 4.5 删除

```http
POST /api/v1/files/{remoteId}/delete
```

软删除数据库记录并删除磁盘文件，返回 `{"ok": true, "storage": {...}}`。

### 4.6 用量

```http
GET /api/v1/storage
```

返回 `{usedBytes, quotaBytes, fileCount, globalUsedBytes, globalQuotaBytes}`。

### 4.7 预设同步（学科 / 作业名称）

```http
GET  /api/v1/presets
POST /api/v1/presets    {"subjects": ["数学", ...], "homeworkNames": ["练习册 P32", ...]}
```

## 5. 与 Android 端的兼容

- 二维码载荷格式、排版参数、Excel 结构与文件名规则完全一致，见 Android 仓库 `docs/API.md`。
- 文件上传使用同一套信封与口令域，因此手机端与电脑端可以互相下载对方导出的文件。
- `kid` 默认为 `cqjszx-1`；`sync_secret` 与二维码默认口令在服务端是同一个值，换口令时两端都要改。
