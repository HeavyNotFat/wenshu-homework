# 服务端部署与运维

线上地址 `https://wenshu.cqjszx.cn`，宝塔面板管理，站点目录 `/www/wwwroot/wenshu.cqjszx.cn`，
PHP 8.5（FPM 监听 `/tmp/php-cgi-85.sock`）、MySQL 5.7、Redis 7。入口是 `api/index.php` 的单文件路由。

## 0. 连接前提

服务器地址、SSH 端口和部署密钥只保存在本机环境中，不要写进仓库。
Windows 上 OpenSSH 会拒绝权限过宽的私钥（`UNPROTECTED PRIVATE KEY FILE`），首次使用先收紧 ACL：

```powershell
icacls "<key-path>" /inheritance:r /grant:r "$($env:USERNAME):(R)"
```

```powershell
ssh -i "<key-path>" -p <ssh-port> <user>@<server-address> "uname -a"
```

部署时不要把私钥复制进项目目录；仓库的 `.gitignore` 已经排除 `.ssh/`。

## 1. 目录结构

```
/www/wwwroot/wenshu.cqjszx.cn/           ← nginx root，能被 URL 命中
├── api/
│   ├── index.php          全部接口（含云存储）
│   └── config.php         数据库、令牌、同步口令、阿里云配置、storage.root（640，www:www）
├── import/                学生名单样例等静态文件（正常可访问）
├── .user.ini              open_basedir = 站点目录 + /www/wwwdata/wenshu_storage/ + /tmp（chattr +i 锁定）
└── .htaccess              空文件，仅占位

/www/wwwdata/wenshu_storage/             ← 云存储根目录，不在任何 nginx root 下
└── <sha256(手机号)前16位>/<YYYYMM>/<uuid>.<ext>

/www/backup/wenshu_api/                  ← 接口文件与 .user.ini 的备份，站点外，600 root
/www/backup/site/wenshu_storage/         ← 云存储的每日打包（见第 5 节）
/www/server/panel/vhost/nginx/extension/wenshu.cqjszx.cn/
├── api.conf               /api/ 只执行 index.php，物理文件一律不静态返回
└── storage_deny.conf      /storage 兜底 404 + 点文件/备份后缀拒绝
```

安全上分三层，任何一层失效都还有下一层：

1. **物理层**：云文件在 `/www/wwwdata/`，nginx 的 `root` 是站点目录，URL 根本拼不到这个路径；
2. **路由层**：`/api/` 全靠 `rewrite ^ /api/index.php last;`，站点里的备份、临时文件、点文件都拿不到；
   另有 `/storage` 与 `*.bak` 后缀的兜底 404；
3. **应用层**：只有 `GET /api/v1/files/{id}/download` 能取字节，且必须带 Bearer 令牌、且 `files.phone` 与令牌一致。

数据库表 `files` 记录归属、原始文件名、大小、SHA-256、业务标签与下载次数，软删除。

## 2. 部署接口

```bash
# 本机：上传到临时目录并做语法检查
scp -i <key> -P <ssh-port> server/php/index.php <user>@<server-address>:/tmp/wenshu_index_new.php
ssh -i <key> -p <ssh-port> <user>@<server-address> \
  "/www/server/php/85/bin/php -l /tmp/wenshu_index_new.php"

# 服务器：备份到站点目录之外、替换、刷新 opcache
SITE=/www/wwwroot/wenshu.cqjszx.cn
mkdir -p /www/backup/wenshu_api && chmod 700 /www/backup/wenshu_api
cp -a $SITE/api/index.php /www/backup/wenshu_api/index.php.bak.$(date +%Y%m%d%H%M%S)
install -o www -g www -m 644 /tmp/wenshu_index_new.php $SITE/api/index.php
```

**备份不要放在站点里**：`/api/` 下的物理文件曾经能被 nginx 当静态资源直接返回（`config.php.bak.*`
会泄露数据库口令与同步口令）。现在备份统一放 `/www/backup/wenshu_api/`，同时 nginx 已改为
`/api/` 只执行 `index.php`，见第 3 节。

**必须刷新 OPcache**：线上 `opcache.validate_timestamps=0`，只换文件不会生效（`config.php` 同样被缓存）。两种做法：

```bash
# A. 临时脚本调用 opcache_reset（不停机）
printf '%s\n' "<?php if ((\$_GET['k'] ?? '') === 'SECRET') { var_dump(opcache_reset()); }" \
  > $SITE/_oc.php
curl "https://wenshu.cqjszx.cn/_oc.php?k=SECRET"
rm -f $SITE/_oc.php

# B. 重启 PHP-FPM（约 1 秒抖动，改 .user.ini 后也必须重启才生效）
/etc/init.d/php-fpm-85 restart
```

验证：

```bash
curl -sS https://wenshu.cqjszx.cn/api/v1/health
curl -sS -i https://wenshu.cqjszx.cn/api/v1/files       # 期望 401 + JSON
curl -sS -o /dev/null -w '%{http_code}\n' https://wenshu.cqjszx.cn/storage/probe   # 期望 404
curl -sS -o /dev/null -w '%{http_code}\n' https://wenshu.cqjszx.cn/api/config.php  # 期望 404
```

## 3. 云存储目录与访问控制

### 3.1 站点外目录

```bash
SITE=/www/wwwroot/wenshu.cqjszx.cn
DATA=/www/wwwdata/wenshu_storage

# 1) 站点外的数据目录
mkdir -p "$DATA" && chown www:www "$DATA" && chmod 700 "$DATA"

# 2) 把数据目录加进 PHP 的 open_basedir（.user.ini 被 chattr +i 锁着，先解锁再改再锁回）
chattr -i $SITE/.user.ini
cp -a $SITE/.user.ini /www/backup/wenshu_api/user.ini.bak.$(date +%Y%m%d%H%M%S)
printf '%s' "open_basedir=$SITE/:/www/wwwdata/wenshu_storage/:/tmp/" > $SITE/.user.ini
chown root:root $SITE/.user.ini && chmod 644 $SITE/.user.ini && chattr +i $SITE/.user.ini

# 3) 指定根目录（config.php 保留 db/token/sync/aliyun/sms，只多一个 storage.root）
/www/server/php/85/bin/php -r '
$path = "/www/wwwroot/wenshu.cqjszx.cn/api/config.php";
$c = require $path;
$c["storage"]["root"] = "/www/wwwdata/wenshu_storage";
file_put_contents("/tmp/config.new.php", "<?php\n\nreturn " . var_export($c, true) . ";\n");'
/www/server/php/85/bin/php -l /tmp/config.new.php
install -o www -g www -m 640 /tmp/config.new.php $SITE/api/config.php

# 4) 刷新 opcache + 重启 FPM（.user.ini 有 user_ini.cache_ttl，重启最稳）
/etc/init.d/php-fpm-85 restart
```

### 3.2 nginx 规则

两个文件放在站点扩展目录（内容见 `server/deploy/`）：

- `api.conf`：`/api/` 只走 `rewrite ^ /api/index.php last;`，**任何物理文件都不会被静态返回**；
- `storage_deny.conf`：`/storage` 兜底 404 + 拒绝点文件（保留 `.well-known`）+ 拒绝备份/临时后缀。

```bash
EXT=/www/server/panel/vhost/nginx/extension/wenshu.cqjszx.cn
cp server/deploy/api.conf            $EXT/api.conf
cp server/deploy/storage_deny.conf   $EXT/storage_deny.conf
/www/server/nginx/sbin/nginx -t && /www/server/nginx/sbin/nginx -s reload
```

为什么不放在站点目录：站点目录是 nginx 的 `root`，一旦 `location` 规则被改坏、或多加一条 rewrite，
文件名就能被直接 GET；放到 `/www/wwwdata/` 后连"猜路径"这一步都不存在。`open_basedir` 里加上数据目录后
PHP 仍可正常读写，而 Web 侧没有任何路径映射。

### 3.3 自检清单

```bash
# 都应为 404（且文件确实只在 /www/wwwdata/ 下）
for p in /storage/a/b/c.txt /api/config.php /api/config.php.bak.x /.user.ini /.user.ini.bak.x /.htaccess; do
  echo "$(curl -sS -o /dev/null -w '%{http_code}' --path-as-is "https://wenshu.cqjszx.cn$p")  $p"
done

# 正常静态文件仍可访问，证书验证目录不受影响
curl -sS -o /dev/null -w '%{http_code}\n' https://wenshu.cqjszx.cn/import/s2025c12.xlsx
curl -sS -o /dev/null -w '%{http_code}\n' https://wenshu.cqjszx.cn/.well-known/acme-challenge/probe
```

## 4. 配额

`api/index.php` 顶部的常量（或用 `config.php` 的 `storage` 配置覆盖）：

| 常量 | 默认 | 含义 |
| --- | --- | --- |
| `STORAGE_DEFAULT_QUOTA` | 512MB | 单账号配额 |
| `STORAGE_DEFAULT_GLOBAL_QUOTA` | 4GB | 全站配额 |
| `STORAGE_JSON_MAX_BYTES` | 24MB | 信封上传（Base64）单文件上限 |
| `STORAGE_RAW_MAX_BYTES` | 28MB | 裸二进制上传单文件上限 |

实际还会受 PHP 的 `post_max_size=32M`、`memory_limit=256M` 与
`request_terminate_timeout=100` 限制；要支持更大的文件需要改 php.ini 或改成切片上传。

`config.php` 覆盖（线上就是这一份，写成站点外路径）：

```php
'storage' => [
    'root' => '/www/wwwdata/wenshu_storage',
    'quota_bytes' => 536870912,
    'global_quota_bytes' => 4294967296,
],
```

不写 `storage.root` 时代码回退到 `dirname(__DIR__) . '/storage'`（站点目录内），只适合本地开发；
线上必须显式配置到站点外，否则又会回到"能被 URL 命中"的风险面。

## 5. 备份

云存储文件不参与宝塔默认的站点备份（`/www/backup/site/` 当时为空），因此单独加了一条每日任务：

```bash
cat > /www/server/cron/wenshu_storage_backup.sh <<'EOF'
#!/bin/bash
DATA=/www/wwwdata/wenshu_storage
DEST=/www/backup/site/wenshu_storage
mkdir -p "$DEST"
if [ -d "$DATA" ]; then
    tar -czf "$DEST/wenshu_storage_$(date +%Y-%m-%d).tar.gz" -C "$(dirname "$DATA")" "$(basename "$DATA")"
    find "$DEST" -name 'wenshu_storage_*.tar.gz' -mtime +13 -delete
fi
EOF
chmod 700 /www/server/cron/wenshu_storage_backup.sh
( crontab -l | grep -v wenshu_storage_backup.sh ; \
  echo '40 3 * * * /www/server/cron/wenshu_storage_backup.sh' ) | crontab -
```

数据库仍由面板的每周 `backup.py database ALL 3` 任务覆盖，包含 `files` 表。

## 6. 安全要点

- `api/config.php` 保持 640 `www:www`，nginx 已对 `/api/config.php` 单独 `return 404`。
- 云存储根目录在站点外（`/www/wwwdata/wenshu_storage`），nginx 没有任何 URL 能映射到它；
  站点里的 `/storage` 仍保留 `return 404` 作为兜底。
- `.user.ini` 带 `chattr +i`（宝塔默认锁定），改 `open_basedir` 前先 `chattr -i`，改完记得锁回。
- 目录令牌、同步口令、阿里云 AccessKey 都只放在服务端配置里；客户端只持有用户令牌。
- 文件下载强制 `application/octet-stream` + `nosniff`，避免上传 HTML 后被浏览器当页面执行。
- 所有查询都按 `phone` 过滤，跨账号访问返回 404；文件名只用于展示，磁盘路径是服务端生成的 UUID。
- 追加接口后记得重新验证 `files` 表的 `phone` 索引仍然生效（`SHOW INDEX FROM files`）。

## 7. 常用排查

```bash
tail -n 50 /www/wwwlogs/wenshu.cqjszx.cn.error.log
tail -n 50 /www/server/php/85/var/log/php-fpm.log
find /www/wwwdata/wenshu_storage -type f -printf '%p %s bytes\n'
ls /www/backup/site/wenshu_storage
export MYSQL_PWD=$(/www/server/php/85/bin/php -r \
  '$c=require "/www/wwwroot/wenshu.cqjszx.cn/api/config.php"; echo $c["db"]["pass"];')
/www/server/mysql/bin/mysql --socket=/tmp/mysql.sock -u wenshu_cqjszx_cn -D wenshu_cqjszx_cn \
  -e "SELECT phone, display_name, size_bytes, category, created_at FROM files WHERE deleted = 0;"
```
