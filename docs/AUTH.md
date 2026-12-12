# 手机号注册 / 短信认证 / 一键登录接入说明

## 一、客户端

两个官方 SDK 已从压缩包解析并放入 `app/libs/`，Gradle 以 `fileTree` 引入：

| 文件 | 版本 | 作用 |
| --- | --- | --- |
| `auth_number_product-2.14.25-...aar` | 2.14.25 | 号码认证：一键登录 |
| `sms_auth_library-1.0.4-...aar` | 1.0.4 | 短信认证 SDK（备用链路） |
| `main-2.2.3-release.aar` | 2.2.3 | 共用基础组件 |
| `logger-2.2.2-release.aar` | 2.2.2 | 共用日志组件 |

- `auth/CarrierAuth`：`PhoneNumberAuthHelper` 一键登录，解析 `TokenRet`
- `auth/SmsAuthGateway`：`SmsAuthHelper` 发码（配置了短信认证 SceneCode 时启用）
- `auth/AuthManager`、`auth/AuthClient`：会话与自家后端调用
- `ui/PhoneAuthActivity`：自绘玻璃风格登录页，无 Google 登录组件

方案密钥通过 `local.properties` 的 `pnvs.scheme.key` 注入（不提交），
登录页会显示「本机号码一键登录」。短信走服务端阿里云短信认证（签名「恒创联众科技」、
模板 `100001`，变量 `code`/`min`）。

## 二、服务端（已部署）

- 域名：`https://wenshu.cqjszx.cn/api/v1/*`
- 技术栈：**PHP 8.5 + MySQL 5.7 + Redis 7**，nginx 反代到 PHP-FPM
- 入口：`/www/wwwroot/wenshu.cqjszx.cn/api/index.php`
- 配置：同目录 `config.php`（640，nginx 已 404）
- 数据库：`wenshu_cqjszx_cn`，用户 `wenshu_cqjszx_cn`；缓存：宝塔 Redis 7.4.7，键前缀 `wenshu:`
- 部署细节见 `server/README.md`

已通过的线上联调：

- `/api/v1/health` 返回 `db=true, redis=true`
- 验证码登录（测试模式一次性验证）签发 token
- AES-256-GCM 信封 `sync/push` 入库、`sync/pull` 回读成功
- `SendSmsVerifyCode` 已向 `1300001111` 成功下发验证码并完成核验
- 一键登录已在测试环境（联通 186****6912）完成取号并登录成功

## 三、两条登录链路

### 短信（当前，短信认证）

1. `POST /api/v1/auth/sms/send`：服务端调阿里云 `dypnsapi SendSmsVerifyCode`
   （赠送签名「恒创联众科技」、模板 `100001`，变量 `code` 与 `min`，5 分钟有效）
2. 阿里云生成并下发验证码，客户端 60 秒内不可重发
3. `POST /api/v1/auth/sms/verify`：服务端调 `CheckSmsVerifyCode` 核验，通过后签发 token

早期短信服务（`dysmsapi SendSms`）因签名不可用已弃用。

### 一键登录

1. 客户端 SDK 拉起运营商授权页，得到 `carrierToken`
2. `POST /api/v1/auth/pnvs/login`
3. 服务端调 `dypnsapi GetMobile` 换手机号，签发 token

AccessKey 只在服务端 `config.php`，客户端不接触。

## 四、本地联调

- Mock 服务端：`python tools/mock_server.py --port 8787`
- 模拟器：`adb reverse tcp:8787 tcp:8787`，设置里云端地址填 `http://127.0.0.1:8787`
- 测试号 **1300001111** + 验证码 **123456** 已验证登录与同步
- 已在本机测试环境完成授权页拉起与取号登录（联通 `186****6912`）
- 号码认证 AAR 不会自动注册授权页，必须在 `AndroidManifest.xml` 声明
  `com.mobile.auth.gatewayauth.LoginAuthActivity`、`PrivacyDialogActivity`、
  `activity.AuthWebVeiwActivity`；缺失时 SDK 报 `600002 唤起授权页失败`
- 正式包使用 `release.jks` 签名，证书与认证方案一致

## 五、阿里云侧

1. **号码认证**：方案 `FC220000013755276`，绑定包名 `cn.cqjszx.wenshu`
   与正式证书（不是调试证书）
2. **短信认证**：`SendSmsVerifyCode`，赠送签名「恒创联众科技」、模板 `100001`
3. **RAM 子账号**：授予
   - `dysms:SendSms`
   - `dypns:GetMobile`
4. SDK 升级时替换 `app/libs/` 里的 AAR 即可

签名指纹（认证方案绑定用）：

```
包名：cn.cqjszx.wenshu
SHA-1：6A:21:0D:DB:51:31:4F:DD:9F:2E:F3:42:A6:73:8D:B4:48:04:13:31
MD5：A2:C7:E4:51:79:4C:83:71:9A:C6:3C:B2:9F:4E:B5:A8
SHA-256：C4:29:B3:96:F0:8F:DE:9C:50:CA:00:AE:C4:4C:63:0D:7C:31:62:F5:69:56:B4:68:F5:F5:2D:FA:57:B3:8B:D6
```

## 六、签名

正式 keystore 已配置为项目根目录 `release.jks` + `keystore.properties`（均已 gitignore），
`assembleRelease` 直接产出与认证方案一致的签名包：

- 证书：`CN=ZHANG JIAQI`
- SHA-256：`C4:29:B3:96:F0:8F:DE:9C:50:CA:00:AE:C4:4C:63:0D:7C:31:62:F5:69:56:B4:68:F5:F5:2D:FA:57:B3:8B:D6`
- 输出：`app/release/wenshu-release-signed.apk`

内部程序，不需要隐私政策/用户协议；登录页无协议勾选。

## 七、安全与合规

- 验证码 5 分钟、一次性、Redis 限频与尝试次数限制
- token 为 HMAC 签名、30 天过期；服务端不下发 AccessKey
- 手机号脱敏展示，日志不打印完整号码与验证码
