# 文枢 · 云端同步接口约定

客户端（Android）、命令行工具（`tools/wenshu_cloud.py`）和参考服务端（`tools/mock_server.py`）
共用这一份契约。基地址由「设置 → 云端地址」配置，默认 `https://wenshu.cqjszx.cn`。
线上实现为 PHP 8.5 + MySQL 5.7 + Redis 7，部署说明见 `server/README.md`。

## 通用约定

- 传输：HTTPS（`wenshu.cqjszx.cn` 同时允许 HTTP，便于内网联调）。
- 编码：`application/json; charset=utf-8`。
- 鉴权：除登录外均需 `Authorization: Bearer <token>`。
- 设备标识：请求头 `X-Device-Id`，客户端首次启动生成并持久化。
- 版本：请求头 `X-Client-Version: wenshu-android/1.0`。

## 1. 登录

登录已改为手机号验证码 / 运营商一键登录，不再支持账号密码，接口见第 5 节。

## 2. 推送变更（加密）

```http
POST /api/v1/sync/push
Authorization: Bearer <token>
```

请求体是**加密信封**，服务端用共享口令解封后才能读到业务数据：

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
        "title": "数学练习册 P32", "subject": "数学", "dueAt": 0,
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
- `clientId` 用于幂等去重，服务端应当把它映射到自己的 `remoteId`。
- 删除用 `deleted: true` 表示，客户端侧是软删除。

成功响应：

```json
{
  "accepted": { "classes": 1, "students": 62, "homeworks": 0, "submissions": 0 },
  "ids": {
    "classes": { "device:1": "c-9f1" },
    "students": { "device:1000": "s-001" },
    "homeworks": {}
  }
}
```

`ids` 是「客户端 ID → 远程 ID」的映射，客户端据此回填本地记录的 `remoteId`。
若服务端拒绝解密（口令不一致），返回 `400 {"message": "解密失败：..."}`。

## 3. 拉取增量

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
    { "remoteId": "h-1", "classRemoteId": "c-9f1", "title": "数学练习册 P32",
      "subject": "数学", "dueAt": 0, "deleted": false, "updatedAt": 1765470000000 }
  ],
  "submissions": [
    { "homeworkRemoteId": "h-1", "studentRemoteId": "s-001",
      "scannedAt": 1765470000000, "qrPayload": "...", "deviceName": "讲台平板" }
  ]
}
```

- `cursor` 由服务端给出，客户端下次拉取时作为 `since`。
- 响应也可以是加密信封（带 `encrypted: true` 与 `iv`/`ct`），客户端会自动解封，便于以后收紧传输要求。

## 加解密算法（必须与客户端一致）

| 项目 | 取值 |
| --- | --- |
| 口令 | 学校共享口令，默认内置（可在设置中修改） |
| 密钥派生 | `PBKDF2-HMAC-SHA256(secret, salt="wenshu.cloud.v1." + kid, 60000 次, 32 字节)` |
| 加密 | `AES-256-GCM`，随机 12 字节 IV，16 字节 tag 附在密文尾部 |
| AAD | `wenshu.sync.v1|<kid>` |
| 编码 | Base64URL 无填充 |

二维码载荷使用**另一把**由同一口令派生的密钥（salt 前缀 `wenshu.qr.v1.`），
两套密钥做了域分离，泄露其一不会连带另一套。

二维码二进制布局：`version(1) | keyId(1) | nonce(12) | AES-GCM 密文+tag`，
明文为 `版本 \t 机构标识 \t 学号 \t 生成时间(秒)`。

## 参考实现

```bash
# 共享口令不入仓库：通过环境变量或 --secret 传入
export WENSHU_SECRET='<共享口令>'

# 本地起一个参考服务端（只监听 127.0.0.1）
python tools/mock_server.py --port 8787 --db dist/cloud.db --secret "$WENSHU_SECRET"

# 把学生名单加密后推过去
python tools/wenshu_cloud.py --base-url http://127.0.0.1:8787 \
    --secret "$WENSHU_SECRET" --account teacher --password wenshu --push
```

正式后端只要实现上面三个接口并复用同一套 AES-GCM 参数，Android 客户端无需改动。

## 4. 导出文件上传（接口预留）

导出 Excel 后，客户端会进入「导出完成」页，提供分享与「同步到云端」两个动作。
当前实现是占位的 `PendingExportCloudApi`：点击同步只把文件信息写入本地待上传队列
（`App 私有目录/export_uploads.tsv`），页面提示「已加入待上传队列」。
接口接入时新增一个 `ExportCloudApi` 实现替换 `WenShuApp` 中的实例即可，页面无需改动。

约定接口：

```http
POST /api/v1/exports
Authorization: Bearer <token>
Content-Type: application/json
```

请求体沿用同步信封（`encrypted: true`），明文结构：

```json
{
  "deviceId": "设备 UUID",
  "export": {
    "displayName": "文枢-12班-数学练习册-收缴统计.xlsx",
    "sizeBytes": 20480,
    "classRemoteId": "c-9f1",
    "homeworkRemoteId": "h-1",
    "title": "数学练习册 P32",
    "createdAt": 1765500000000,
    "contentSha256": "文件内容 SHA-256"
  },
  "file": {
    "mime": "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
    "dataBase64": "xlsx 字节的 Base64"
  }
}
```

成功响应：

```json
{ "remoteId": "e-1", "url": "https://wenshu.cqjszx.cn/files/e-1.xlsx" }
```

上传成功后客户端应把该条记录从本地待上传队列移除；失败则保留以便重试。

## 5. 手机号注册 / 登录

客户端已完成页面与调用逻辑（详见 `docs/AUTH.md`），后端按以下契约实现即可。

### 5.1 发送短信验证码

```http
POST /api/v1/auth/sms/send
```

```json
{ "phone": "13800138000", "deviceId": "设备 UUID" }
```

成功：`200 {"ok": true, "cooldown": 60}`。

服务端职责：校验手机号、按手机号与 IP 限频、生成 6 位验证码（5 分钟有效）、
调用阿里云短信服务或短信认证接口发送。**响应中不得包含验证码**。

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

服务端用 RAM AccessKey 调阿里云号码认证 `GetMobile` 换取手机号，再签发与 5.2 相同结构的响应。
同一手机号首次出现即注册。

> AccessKey 只配置在服务端环境变量中，客户端不包含、也无法获取。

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
{ "phone": "1300001111", "smsToken": "SDK 返回的 smsVerifyToken",
  "code": "123456", "deviceId": "...", "deviceName": "..." }
```

服务端调用阿里云 `VerifySmsCode` 校验后，返回与 5.2 相同的登录响应。
