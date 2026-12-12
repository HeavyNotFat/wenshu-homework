# 手机号登录接入

App 提供短信验证码登录和运营商一键登录。手机号首次验证成功时创建账号；后续登录会返回同一账号的访问令牌。

## Android 端

阿里云 SDK 以 AAR 放在 `app/libs/`，由 Gradle 引入：

- `auth_number_product` 2.14.25：号码认证和一键登录
- `sms_auth_library` 1.0.4：短信认证 SDK
- `main` 2.2.3、`logger` 2.2.2：SDK 共用组件

相关代码在 `app/src/main/java/cn/cqjszx/wenshu/auth/`：`CarrierAuth` 处理运营商授权，`SmsAuthGateway` 封装短信认证 SDK，`AuthClient` 调用服务端，`AuthManager` 管理登录状态。

`pnvs.scheme.key` 用于号码认证，`pnvs.sms.scene.code` 用于短信认证 SDK；Gradle 从本机 `local.properties` 读取这些值。不要把该文件或密钥提交到仓库。

运营商 SDK 只把临时 token 交给 App。服务端调用阿里云 `GetMobile` 换取手机号；阿里云 AccessKey 保存在服务端配置中。

## 登录请求

短信登录分两步：

1. `POST /api/v1/auth/sms/send`：服务端校验手机号并发送验证码，返回重发等待时间。
2. `POST /api/v1/auth/sms/verify`：服务端核验验证码并签发令牌。

一键登录通过 `POST /api/v1/auth/pnvs/login` 交换运营商 token。接入 SDK 短信链路时，服务端还需实现 `POST /api/v1/auth/sms/tokens` 和 `POST /api/v1/auth/sms/verify-sdk`。请求和响应字段见[接口说明](API.md)。

## 本地联调

在本机启动参考服务端：

```bash
python tools/mock_server.py --port 8787 --secret local-dev-only
```

Mock 服务必须提供 `--secret` 或 `WENSHU_SECRET`。如果还要联调云端同步，在 App 的「二维码密钥」里也填 `local-dev-only`。

Android 模拟器连接本机端口：

```bash
adb reverse tcp:8787 tcp:8787
```

然后在 App 设置中把云端地址改为 `http://127.0.0.1:8787`。Mock 服务的短信验证码为 `123456`；此验证码仅用于本地联调。

## 发布配置

- 号码认证方案需绑定应用包名 `cn.cqjszx.wenshu` 和发布证书。模拟器或 Wi-Fi 环境不一定支持运营商取号；发布前需用支持的实体设备验证。
- 服务端配置放在 `server/php/config.example.php` 对应的 `config.php` 中。不要把 AccessKey、签名密钥或正式验证码写入客户端或提交到仓库。
- 短信验证码有效期为 5 分钟，发送间隔为 60 秒；账号令牌有效期为 30 天。验证码校验由阿里云服务完成。
- 服务端部署地址、数据库和 PHP-FPM 运维方式见[服务端说明](../server/README.md)。
