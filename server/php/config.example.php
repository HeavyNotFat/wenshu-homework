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
