<?php
// 复制为同目录下的 config.php 后填写；config.php 已在 .gitignore 中忽略。
return [
    'db' => [
        'host' => '127.0.0.1',
        'port' => 3306,
        'name' => 'wenshu',
        'user' => 'wenshu',
        'pass' => 'CHANGE_ME',
        'charset' => 'utf8mb4',
    ],
    'redis' => ['host' => '127.0.0.1', 'port' => 6379, 'db' => 0, 'timeout' => 1.5],
    // 云存储：root 放在站点根目录之外，nginx 没有任何 URL 能映射到文件；
    // 站点 .user.ini 的 open_basedir 必须放行同一个目录，否则 PHP 写不进去。
    // 线上实际用的是 /www/wwwdata/wenshu（文枢自己的目录，不和 pan 的 STORAGE_PAN 混放）。
    'storage' => [
        'root' => '/www/wwwdata/wenshu',
        'quota_bytes' => 536870912,
        'global_quota_bytes' => 4294967296,
    ],
    'token_secret' => 'CHANGE_ME',
    'sync_secret' => 'CHANGE_ME',
    'aliyun' => ['ak_id' => 'CHANGE_ME', 'ak_secret' => 'CHANGE_ME'],
    'sms' => [
        'sign' => 'CHANGE_ME',
        'template' => '100001',
        'ttl_minutes' => 5,
        'code_length' => 6,
        'valid_seconds' => 300,
        'interval' => 60,
        'dev_code' => '',
    ],
];
