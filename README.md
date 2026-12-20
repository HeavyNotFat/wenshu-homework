# 服务端部署与运维

线上 API 地址为 `https://wenshu.cqjszx.cn/api/v1/`，入口由 nginx 转给 PHP-FPM。当前环境使用 PHP 8.5、MySQL 5.7 和 Redis 7。本分支只包含服务端源码和部署文件，真实的 `config.php`、`update.json`、SSH 密钥、数据库口令和 AccessKey 不入库。

## 配置与数据

部署目录中的 `api/config.php` 保存数据库、Redis、令牌签名、同步口令和阿里云配置。可参考本分支的 `php/config.example.php`；真实配置不要提交。线上 `sms.dev_code` 应留空。

服务端收到同步请求后会用共享口令解密，再将班级、学生、作业和收缴记录写入 MySQL。短信验证码由阿里云发送并核验；Redis 保存手机号的发送冷却标记，键前缀为 `wenshu:`。

首次 API 请求会创建 `users`、`sms_codes`、`classes`、`students`、`homeworks`、`submissions`、`subjects`、`homework_names` 和 `files` 等表。接口字段见 [API 文档](https://github.com/HeavyNotFat/wenshu-homework/blob/main/android/docs/API.md)。

## 云存储

- 文件写在 `config.php` 的 `storage.root`：线上为 `/www/wwwdata/wenshu`，按 `账号哈希/YYYYMM/原文件名` 分层，重名加序号，文件可以直接在目录里看懂。
- 该目录不在任何站点根目录内，nginx 没有 URL 能映射到它，只能凭登录令牌走 `/api/v1/files/{id}/download`。
- 站点根目录 `.user.ini` 的 `open_basedir` 必须放行 `storage.root`，该文件带不可变属性，改之前要 `chattr -i`，改完再 `chattr +i` 挂回去，然后 reload PHP-FPM。
- 同账号、同 `content_sha256` 且未删除的上传会复用原记录，响应带 `"deduplicated": true`，上传队列重试不会产生重复文件。
- 单账号配额默认 512MB、全站 4GB，分别由 `storage.quota_bytes` 和 `storage.global_quota_bytes` 覆盖。

## Nginx 配置

- `deploy/api.conf`：`/api/` 只执行 `index.php`，并拒绝直接访问 `config.php`。
- `deploy/storage_deny.conf`：兜底拒绝 `/storage`、点文件和备份或临时后缀。
- 上线前请按实际站点目录和域名修改后校验并 reload nginx。

## 常用检查

```bash
# 服务健康状态
curl https://wenshu.cqjszx.cn/api/v1/health

# 修改配置后重启 PHP-FPM
/etc/init.d/php-fpm-85 restart

# 连接生产数据库
mysql --socket=/tmp/mysql.sock -u <db-user> -p -D <db-name>

# 查看 Redis 中的文枢键
redis-cli --scan --pattern 'wenshu:*'
```

## 应用更新

客户端通过 `GET /api/v1/app/latest` 读取 `api/update.json`，直接连接 `wenshu.cqjszx.cn`；打开应用时会自动检查并弹出更新确认框，设置页也保留手动检查入口。APK 放到站点的 `download/` 目录：

```bash
SITE=/www/wwwroot/wenshu.cqjszx.cn
install -d -o www -g www -m 755 $SITE/download
install -o www -g www -m 644 wenshu-3.8.apk $SITE/download/wenshu-3.8.apk
install -o www -g www -m 644 update.json $SITE/api/update.json
```

`update.json` 字段：`versionCode`、`versionName`、`url`、`notes`、`size`。参照 `php/update.example.json`。

旧 3.8 安装包只比较 versionCode。服务端对不带 `X-WenShu-Build: 20261220-ui` 的请求返回兼容用的 `"versionCode": 31`；带这个构建标记的新包会拿到真实的 `versionCode: 30`，安装后不会反复提示更新。

## 阿里云登录服务

- 短信验证码由 `dypnsapi` 的 `SendSmsVerifyCode` 发送，并由 `CheckSmsVerifyCode` 核验。
- 一键登录由 `GetMobile` 将运营商 token 换成手机号。
- AccessKey 只放在服务端配置中。生产环境不要设置 `sms.dev_code`。

客户端接入步骤见 [手机号登录说明](https://github.com/HeavyNotFat/wenshu-homework/blob/main/android/docs/AUTH.md)。
