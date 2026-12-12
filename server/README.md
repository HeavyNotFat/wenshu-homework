# 文枢服务端（PHP + MySQL + Redis）

## 架构

- Web：`https://wenshu.cqjszx.cn/api/v1/*`
- 入口：`/www/wwwroot/wenshu.cqjszx.cn/api/index.php`（PHP 8.5，opcache 已开）
- 配置：同目录 `config.php`（640，nginx 显式 404，不对外）
- 数据库：MySQL 5.7，库 `wenshu_cqjszx_cn`，用户 `wenshu_cqjszx_cn`（仅本机）
- 缓存/验证码：Redis 7.4.7，`127.0.0.1:6379`，键前缀 `wenshu:`；由宝塔软件商店安装，
  路径 `/www/server/redis`，服务名 `redis`，面板可直接管理
- 反向代理：`/www/server/panel/vhost/nginx/extension/wenshu.cqjszx.cn/api.conf`
- 阿里云 AccessKey 只写在 `config.php`，不下发客户端

## 表结构

`users`、`sms_codes`、`classes`、`students`、`homeworks`、`submissions`，首次请求自动 `CREATE TABLE IF NOT EXISTS`。

## 接口

见 `docs/API.md` 第 5 节；同步接口沿用 AES-256-GCM 信封，服务端只存密文批次解密后的业务行。

## 运维

```bash
# 健康检查
curl https://wenshu.cqjszx.cn/api/v1/health

# 重启 PHP（改配置后必须，opcache 关闭了时间戳校验）
/etc/init.d/php-fpm-85 restart

# 查看数据库
mysql --socket=/tmp/mysql.sock -u wenshu_cqjszx_cn -p -D wenshu_cqjszx_cn

# Redis
redis-cli --scan --pattern 'wenshu:*'
```

## 短信与取号

- 短信：`dypnsapi SendSmsVerifyCode` / `CheckSmsVerifyCode`，赠送签名「恒创联众科技」、
  模板 `100001`，变量 `code`、`min`（5 分钟）
- 一键登录：`dypnsapi GetMobile`
- RAM 用户权限已通，真实短信已成功下发
- `config.php` 中 `sms.dev_code` 仅供本地联调，线上必须为空
