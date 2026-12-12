<?php
declare(strict_types=1);

const TOKEN_TTL = 30 * 24 * 3600;
const CODE_TTL = 300;
const SEND_COOLDOWN = 60;
const MAX_ATTEMPTS = 5;
const KDF_SALT_PREFIX = 'wenshu.cloud.v1.';
const KDF_ITERATIONS = 60000;
const ENVELOPE_VERSION = 1;

$configPath = __DIR__ . '/config.php';
if (!is_file($configPath)) {
    http_response_code(500);
    header('Content-Type: application/json; charset=utf-8');
    echo json_encode(['message' => '服务端配置缺失'], JSON_UNESCAPED_UNICODE);
    exit;
}
$CONFIG = require $configPath;

function cfg(string $path, $default = null)
{
    global $CONFIG;
    $value = $CONFIG;
    foreach (explode('.', $path) as $key) {
        if (!is_array($value) || !array_key_exists($key, $value)) {
            return $default;
        }
        $value = $value[$key];
    }
    return $value;
}

function b64u(string $data): string
{
    return rtrim(strtr(base64_encode($data), '+/', '-_'), '=');
}

function b64u_decode(string $text): string
{
    $padded = strtr($text, '-_', '+/') . str_repeat('=', (4 - strlen($text) % 4) % 4);
    $decoded = base64_decode($padded, true);
    if ($decoded === false) {
        throw new RuntimeException('base64 decode failed');
    }
    return $decoded;
}

function json_out(int $status, array $payload): void
{
    http_response_code($status);
    header('Content-Type: application/json; charset=utf-8');
    echo json_encode($payload, JSON_UNESCAPED_UNICODE | JSON_UNESCAPED_SLASHES);
    exit;
}

function fail(int $status, string $message): void
{
    json_out($status, ['message' => $message]);
}

function body(): array
{
    $raw = file_get_contents('php://input');
    if ($raw === false || trim($raw) === '') {
        return [];
    }
    $data = json_decode($raw, true);
    if (!is_array($data)) {
        fail(400, '请求体不是合法 JSON');
    }
    return $data;
}

function db(): PDO
{
    static $pdo = null;
    if ($pdo instanceof PDO) {
        return $pdo;
    }
    $dsn = sprintf('mysql:host=%s;port=%d;dbname=%s;charset=%s',
        cfg('db.host', '127.0.0.1'), (int) cfg('db.port', 3306),
        cfg('db.name', 'wenshu'), cfg('db.charset', 'utf8mb4'));
    $pdo = new PDO($dsn, cfg('db.user'), cfg('db.pass'), [
        PDO::ATTR_ERRMODE => PDO::ERRMODE_EXCEPTION,
        PDO::ATTR_DEFAULT_FETCH_MODE => PDO::FETCH_ASSOC,
        PDO::ATTR_EMULATE_PREPARES => false,
    ]);
    return $pdo;
}

function init_schema(): void
{
    $statements = [
        'CREATE TABLE IF NOT EXISTS users (phone VARCHAR(20) PRIMARY KEY, display_name VARCHAR(64) NULL, created_at BIGINT NOT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4',
        'CREATE TABLE IF NOT EXISTS sms_codes (phone VARCHAR(20) PRIMARY KEY, code VARCHAR(64) NOT NULL, expires_at BIGINT NOT NULL, attempts INT NOT NULL DEFAULT 0, sent_at BIGINT NOT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4',
        'CREATE TABLE IF NOT EXISTS classes (remote_id CHAR(36) PRIMARY KEY, name VARCHAR(128) NOT NULL, grade VARCHAR(64) NULL, deleted TINYINT NOT NULL DEFAULT 0, updated_at BIGINT NOT NULL, KEY idx_updated (updated_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4',
        'CREATE TABLE IF NOT EXISTS students (remote_id CHAR(36) PRIMARY KEY, class_remote_id CHAR(36) NOT NULL, student_no VARCHAR(32) NOT NULL, name VARCHAR(64) NOT NULL, seat_no INT NOT NULL DEFAULT 0, deleted TINYINT NOT NULL DEFAULT 0, updated_at BIGINT NOT NULL, UNIQUE KEY uniq_student (class_remote_id, student_no), KEY idx_updated (updated_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4',
        'CREATE TABLE IF NOT EXISTS homeworks (remote_id CHAR(36) PRIMARY KEY, class_remote_id CHAR(36) NOT NULL, title VARCHAR(160) NOT NULL, subject VARCHAR(64) NULL, due_at BIGINT NOT NULL DEFAULT 0, deleted TINYINT NOT NULL DEFAULT 0, updated_at BIGINT NOT NULL, KEY idx_updated (updated_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4',
        'CREATE TABLE IF NOT EXISTS submissions (homework_remote_id CHAR(36) NOT NULL, student_remote_id CHAR(36) NOT NULL, scanned_at BIGINT NOT NULL, qr_payload TEXT NULL, device_name VARCHAR(64) NULL, PRIMARY KEY (homework_remote_id, student_remote_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4',
        'CREATE TABLE IF NOT EXISTS subjects (phone VARCHAR(20) NOT NULL, name VARCHAR(64) NOT NULL, updated_at BIGINT NOT NULL, PRIMARY KEY (phone, name)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4',
        'CREATE TABLE IF NOT EXISTS homework_names (phone VARCHAR(20) NOT NULL, name VARCHAR(64) NOT NULL, updated_at BIGINT NOT NULL, PRIMARY KEY (phone, name)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4',
    ];
    foreach ($statements as $sql) {
        db()->exec($sql);
    }
}

function redis_client(): ?Redis
{
    static $redis = false;
    if ($redis !== false) {
        return $redis;
    }
    if (!class_exists('Redis')) {
        $redis = null;
        return null;
    }
    try {
        $client = new Redis();
        $client->connect(cfg('redis.host', '127.0.0.1'), (int) cfg('redis.port', 6379),
            (float) cfg('redis.timeout', 1.5));
        $client->select((int) cfg('redis.db', 0));
        $redis = $client;
    } catch (Throwable $error) {
        error_log('[wenshu-api] redis unavailable: ' . $error->getMessage());
        $redis = null;
    }
    return $redis;
}

function uuid4(): string
{
    $data = random_bytes(16);
    $data[6] = chr((ord($data[6]) & 0x0f) | 0x40);
    $data[8] = chr((ord($data[8]) & 0x3f) | 0x80);
    return vsprintf('%s%s-%s-%s-%s-%s%s%s', str_split(bin2hex($data), 4));
}

function issue_token(string $phone): string
{
    $payload = $phone . '|' . (time() + TOKEN_TTL);
    $signature = hash_hmac('sha256', $payload, (string) cfg('token_secret'), true);
    return b64u($payload) . '.' . b64u($signature);
}

function auth_phone(): ?string
{
    $header = $_SERVER['HTTP_AUTHORIZATION'] ?? '';
    if (!str_starts_with($header, 'Bearer ')) {
        return null;
    }
    $token = trim(substr($header, 7));
    $parts = explode('.', $token);
    if (count($parts) !== 2) {
        return null;
    }
    try {
        $payload = b64u_decode($parts[0]);
        $expected = hash_hmac('sha256', $payload, (string) cfg('token_secret'), true);
        if (!hash_equals($expected, b64u_decode($parts[1]))) {
            return null;
        }
        $segments = explode('|', $payload);
        if (count($segments) !== 2 || (int) $segments[1] < time()) {
            return null;
        }
        return $segments[0];
    } catch (Throwable $error) {
        return null;
    }
}

function normalize_phone(string $phone): string
{
    $value = preg_replace('/[\s\-]/', '', $phone) ?? '';
    if (str_starts_with($value, '+86')) {
        $value = substr($value, 3);
    } elseif (strlen($value) === 13 && str_starts_with($value, '86')) {
        $value = substr($value, 2);
    }
    return $value;
}

function valid_phone(string $phone): bool
{
    return preg_match('/^1[3-9]\d{9}$/', $phone) === 1;
}

function issue_login(string $phone): array
{
    $pdo = db();
    $stmt = $pdo->prepare('SELECT display_name FROM users WHERE phone = ?');
    $stmt->execute([$phone]);
    $row = $stmt->fetch();
    $registered = $row !== false;
    if (!$registered) {
        $name = '教师' . substr($phone, -4);
        $pdo->prepare('INSERT INTO users (phone, display_name, created_at) VALUES (?,?,?)')
            ->execute([$phone, $name, (int) (microtime(true) * 1000)]);
    } else {
        $name = $row['display_name'] ?? '教师' . substr($phone, -4);
    }
    return ['token' => issue_token($phone), 'phone' => $phone,
        'displayName' => $name, 'registered' => $registered];
}

function percent_encode(string $value): string
{
    return rawurlencode($value);
}

function aliyun_rpc(string $domain, string $action, string $version, array $params): array
{
    $akId = (string) cfg('aliyun.ak_id', '');
    $akSecret = (string) cfg('aliyun.ak_secret', '');
    if ($akId === '' || $akSecret === '') {
        throw new RuntimeException('not_configured');
    }
    $all = array_merge([
        'AccessKeyId' => $akId,
        'Action' => $action,
        'Format' => 'JSON',
        'RegionId' => 'cn-hangzhou',
        'SignatureMethod' => 'HMAC-SHA1',
        'SignatureNonce' => bin2hex(random_bytes(16)),
        'SignatureVersion' => '1.0',
        'Timestamp' => gmdate('Y-m-d\TH:i:s\Z'),
        'Version' => $version,
    ], $params);
    ksort($all);
    $pairs = [];
    foreach ($all as $key => $value) {
        $pairs[] = percent_encode((string) $key) . '=' . percent_encode((string) $value);
    }
    $stringToSign = 'POST&' . percent_encode('/') . '&' . percent_encode(implode('&', $pairs));
    $all['Signature'] = base64_encode(hash_hmac('sha1', $stringToSign, $akSecret . '&', true));

    $handle = curl_init('https://' . $domain . '/');
    curl_setopt_array($handle, [
        CURLOPT_POST => true,
        CURLOPT_POSTFIELDS => http_build_query($all, '', '&', PHP_QUERY_RFC3986),
        CURLOPT_HTTPHEADER => ['Content-Type: application/x-www-form-urlencoded'],
        CURLOPT_RETURNTRANSFER => true,
        CURLOPT_CONNECTTIMEOUT => 5,
        CURLOPT_TIMEOUT => 12,
    ]);
    $raw = curl_exec($handle);
    if ($raw === false) {
        throw new RuntimeException('aliyun request failed: ' . curl_error($handle));
    }
    $result = json_decode($raw, true);
    if (!is_array($result)) {
        throw new RuntimeException('aliyun invalid response');
    }
    return $result;
}

function send_sms_verify_code(string $phone): void
{
    $minutes = (int) cfg('sms.ttl_minutes', 5);
    $result = aliyun_rpc('dypnsapi.aliyuncs.com', 'SendSmsVerifyCode', '2017-05-25', [
        'PhoneNumber' => $phone,
        'SignName' => (string) cfg('sms.sign', ''),
        'TemplateCode' => (string) cfg('sms.template', ''),
        'TemplateParam' => json_encode([
            'code' => '##code##',
            'min' => (string) $minutes,
        ], JSON_UNESCAPED_UNICODE),
        'CodeLength' => (int) cfg('sms.code_length', 6),
        'ValidTime' => (int) cfg('sms.valid_seconds', 300),
        'Interval' => (int) cfg('sms.interval', 60),
        'DuplicatePolicy' => 1,
    ]);
    if (($result['Code'] ?? '') !== 'OK') {
        throw new RuntimeException(
            (string) ($result['Code'] ?? '') . ' ' .
            (string) ($result['Message'] ?? '') . ' requestId=' .
            (string) ($result['RequestId'] ?? ''));
    }
}

function check_sms_verify_code(string $phone, string $code): bool
{
    $result = aliyun_rpc('dypnsapi.aliyuncs.com', 'CheckSmsVerifyCode', '2017-05-25', [
        'PhoneNumber' => $phone,
        'VerifyCode' => $code,
        'CountryCode' => 86,
        'CaseAuthPolicy' => 1,
    ]);
    if (($result['Code'] ?? '') === 'isv.ValidateFail') {
        return false;
    }
    if (($result['Code'] ?? '') !== 'OK') {
        throw new RuntimeException(
            (string) ($result['Code'] ?? '') . ' ' .
            (string) ($result['Message'] ?? '') . ' requestId=' .
            (string) ($result['RequestId'] ?? ''));
    }
    return ($result['Model']['VerifyResult'] ?? '') === 'PASS';
}

function get_mobile(string $accessToken): string
{
    $result = aliyun_rpc('dypnsapi.aliyuncs.com', 'GetMobile', '2017-05-25', [
        'AccessToken' => $accessToken,
    ]);
    if (($result['Code'] ?? '') !== 'OK') {
        throw new RuntimeException(
            (string) ($result['Code'] ?? '') . ' ' .
            (string) ($result['Message'] ?? '') . ' requestId=' .
            (string) ($result['RequestId'] ?? ''));
    }
    $phone = normalize_phone((string) ($result['GetMobileResultDTO']['Mobile'] ?? ''));
    if (!valid_phone($phone)) {
        throw new RuntimeException('invalid mobile');
    }
    return $phone;
}

function sms_configured(): bool
{
    $dev = (string) cfg('sms.dev_code', '');
    return cfg('sms.sign') !== '' && cfg('sms.template') !== ''
        && ((string) cfg('aliyun.ak_id') !== '' || $dev !== '');
}

function sync_key(string $kid): string
{
    return hash_pbkdf2('sha256', (string) cfg('sync_secret'),
        KDF_SALT_PREFIX . $kid, KDF_ITERATIONS, 32, true);
}

function unseal_envelope(array $envelope): array
{
    $kid = (string) ($envelope['kid'] ?? 'cqjszx-1');
    $iv = b64u_decode((string) ($envelope['iv'] ?? ''));
    $combined = b64u_decode((string) ($envelope['ct'] ?? ''));
    $tag = b64u_decode((string) ($envelope['tag'] ?? ''));
    if ($tag === '') {
        if (strlen($combined) <= 16) {
            throw new RuntimeException('invalid ciphertext');
        }
        $tag = substr($combined, -16);
        $combined = substr($combined, 0, -16);
    }
    $aad = 'wenshu.sync.v' . ENVELOPE_VERSION . '|' . $kid;
    $plain = openssl_decrypt($combined, 'aes-256-gcm', sync_key($kid),
        OPENSSL_RAW_DATA, $iv, $tag, $aad);
    if ($plain === false) {
        throw new RuntimeException('decrypt failed');
    }
    if (!empty($envelope['sha256']) && hash('sha256', $plain) !== $envelope['sha256']) {
        throw new RuntimeException('sha256 mismatch');
    }
    $payload = json_decode($plain, true);
    if (!is_array($payload)) {
        throw new RuntimeException('invalid payload');
    }
    return $payload;
}

function apply_changes(array $payload): array
{
    $changes = $payload['changes'] ?? [];
    $pdo = db();
    $pdo->beginTransaction();
    $ids = ['classes' => [], 'students' => [], 'homeworks' => []];
    $classMap = [];
    $now = (int) (microtime(true) * 1000);
    try {
        foreach ($changes['classes'] ?? [] as $item) {
            $name = trim((string) ($item['name'] ?? ''));
            if ($name === '') {
                continue;
            }
            $remoteId = (string) ($item['remoteId'] ?? '') ?: uuid4();
            $pdo->prepare('INSERT INTO classes (remote_id, name, grade, deleted, updated_at)
                VALUES (?,?,?,?,?) ON DUPLICATE KEY UPDATE name=VALUES(name),
                grade=VALUES(grade), deleted=VALUES(deleted), updated_at=VALUES(updated_at)')
                ->execute([$remoteId, $name, $item['grade'] ?? null,
                    !empty($item['deleted']) ? 1 : 0, (int) ($item['updatedAt'] ?? $now)]);
            if (!empty($item['clientId'])) {
                $classMap[(string) $item['clientId']] = $remoteId;
                $ids['classes'][(string) $item['clientId']] = $remoteId;
            }
            $classMap[$remoteId] = $remoteId;
        }

        foreach ($changes['students'] ?? [] as $item) {
            $classRemote = (string) ($item['classRemoteId'] ?? '');
            if ($classRemote === '' && !empty($item['classClientId'])) {
                $classRemote = $classMap[(string) $item['classClientId']] ?? '';
            }
            if ($classRemote === '') {
                continue;
            }
            $studentNo = (string) ($item['studentNo'] ?? '');
            $remoteId = (string) ($item['remoteId'] ?? '');
            if ($remoteId === '') {
                $stmt = $pdo->prepare('SELECT remote_id FROM students WHERE class_remote_id=? AND student_no=?');
                $stmt->execute([$classRemote, $studentNo]);
                $existing = $stmt->fetchColumn();
                $remoteId = $existing !== false ? (string) $existing : uuid4();
            }
            $pdo->prepare('INSERT INTO students (remote_id, class_remote_id, student_no, name,
                seat_no, deleted, updated_at) VALUES (?,?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE name=VALUES(name), student_no=VALUES(student_no),
                seat_no=VALUES(seat_no), deleted=VALUES(deleted), updated_at=VALUES(updated_at)')
                ->execute([$remoteId, $classRemote, $studentNo,
                    (string) ($item['name'] ?? ''), (int) ($item['seatNo'] ?? 0),
                    !empty($item['deleted']) ? 1 : 0, (int) ($item['updatedAt'] ?? $now)]);
            if (!empty($item['clientId'])) {
                $stmt = $pdo->prepare('SELECT remote_id FROM students WHERE class_remote_id=? AND student_no=?');
                $stmt->execute([$classRemote, $studentNo]);
                $mapped = $stmt->fetchColumn();
                $ids['students'][(string) $item['clientId']] =
                    $mapped !== false ? (string) $mapped : $remoteId;
            }
        }

        foreach ($changes['homeworks'] ?? [] as $item) {
            $classRemote = (string) ($item['classRemoteId'] ?? '');
            if ($classRemote === '' && !empty($item['classClientId'])) {
                $classRemote = $classMap[(string) $item['classClientId']] ?? '';
            }
            if ($classRemote === '') {
                continue;
            }
            $remoteId = (string) ($item['remoteId'] ?? '') ?: uuid4();
            $pdo->prepare('INSERT INTO homeworks (remote_id, class_remote_id, title, subject,
                due_at, deleted, updated_at) VALUES (?,?,?,?,?,?,?)
                ON DUPLICATE KEY UPDATE title=VALUES(title), subject=VALUES(subject),
                due_at=VALUES(due_at), deleted=VALUES(deleted), updated_at=VALUES(updated_at)')
                ->execute([$remoteId, $classRemote, (string) ($item['title'] ?? ''),
                    $item['subject'] ?? null, (int) ($item['dueAt'] ?? 0),
                    !empty($item['deleted']) ? 1 : 0, (int) ($item['updatedAt'] ?? $now)]);
            if (!empty($item['clientId'])) {
                $ids['homeworks'][(string) $item['clientId']] = $remoteId;
            }
        }

        foreach ($changes['submissions'] ?? [] as $item) {
            $homework = (string) ($item['homeworkRemoteId'] ?? '');
            $student = (string) ($item['studentRemoteId'] ?? '');
            if ($homework === '' || $student === '') {
                continue;
            }
            $pdo->prepare('INSERT INTO submissions (homework_remote_id, student_remote_id,
                scanned_at, qr_payload, device_name) VALUES (?,?,?,?,?)
                ON DUPLICATE KEY UPDATE scanned_at=VALUES(scanned_at),
                qr_payload=VALUES(qr_payload), device_name=VALUES(device_name)')
                ->execute([$homework, $student, (int) ($item['scannedAt'] ?? $now),
                    (string) ($item['qrPayload'] ?? ''), (string) ($item['deviceName'] ?? '')]);
        }
        $pdo->commit();
    } catch (Throwable $error) {
        if ($pdo->inTransaction()) {
            $pdo->rollBack();
        }
        throw $error;
    }
    return ['ids' => $ids, 'accepted' => [
        'classes' => count($ids['classes']),
        'students' => count($ids['students']),
        'homeworks' => count($ids['homeworks']),
        'submissions' => count($changes['submissions'] ?? []),
    ]];
}

function cast_sync_rows(array $rows, array &$cursors): array
{
    foreach ($rows as &$row) {
        $row['deleted'] = (int) $row['deleted'];
        $row['updatedAt'] = (int) $row['updatedAt'];
        $cursors[] = $row['updatedAt'];
    }
    unset($row);
    return $rows;
}

function pull_changes(int $since): array
{
    $pdo = db();
    $classes = $pdo->prepare('SELECT remote_id AS remoteId, name, grade, deleted,
        updated_at AS updatedAt FROM classes WHERE updated_at > ? ORDER BY updated_at');
    $classes->execute([$since]);
    $students = $pdo->prepare('SELECT remote_id AS remoteId, class_remote_id AS classRemoteId,
        student_no AS studentNo, name, seat_no AS seatNo, deleted, updated_at AS updatedAt
        FROM students WHERE updated_at > ? ORDER BY updated_at');
    $students->execute([$since]);
    $homeworks = $pdo->prepare('SELECT remote_id AS remoteId, class_remote_id AS classRemoteId,
        title, subject, due_at AS dueAt, deleted, updated_at AS updatedAt
        FROM homeworks WHERE updated_at > ? ORDER BY updated_at');
    $homeworks->execute([$since]);
    $submissions = $pdo->query('SELECT homework_remote_id AS homeworkRemoteId,
        student_remote_id AS studentRemoteId, scanned_at AS scannedAt,
        qr_payload AS qrPayload, device_name AS deviceName FROM submissions');

    $classRows = $classes->fetchAll();
    $studentRows = $students->fetchAll();
    $homeworkRows = $homeworks->fetchAll();
    $cursors = [$since];
    $classRows = cast_sync_rows($classRows, $cursors);
    $studentRows = cast_sync_rows($studentRows, $cursors);
    $homeworkRows = cast_sync_rows($homeworkRows, $cursors);
    return [
        'cursor' => max($cursors),
        'classes' => $classRows,
        'students' => $studentRows,
        'homeworks' => $homeworkRows,
        'submissions' => array_map(static function (array $row): array {
            $row['scannedAt'] = (int) $row['scannedAt'];
            return $row;
        }, $submissions->fetchAll()),
    ];
}

function handle_sms_send(): void
{
    $input = body();
    $phone = normalize_phone((string) ($input['phone'] ?? ''));
    if (!valid_phone($phone)) {
        fail(400, '手机号格式不正确');
    }
    if (!sms_configured()) {
        fail(503, '短信服务未配置，请联系管理员');
    }
    $redis = redis_client();
    $cooldownKey = 'wenshu:sms:cooldown:' . $phone;
    if ($redis instanceof Redis) {
        if (!$redis->set($cooldownKey, '1', ['nx', 'ex' => SEND_COOLDOWN])) {
            fail(429, '发送过于频繁，请稍后再试');
        }
    } else {
        $stmt = db()->prepare('SELECT sent_at FROM sms_codes WHERE phone = ?');
        $stmt->execute([$phone]);
        $sentAt = $stmt->fetchColumn();
        if ($sentAt !== false && time() - (int) $sentAt < SEND_COOLDOWN) {
            fail(429, '发送过于频繁，请稍后再试');
        }
    }

    $devCode = (string) cfg('sms.dev_code', '');
    try {
        if ($devCode === '') {
            send_sms_verify_code($phone);
        }
    } catch (Throwable $error) {
        error_log('[wenshu-api] send sms failed: ' . $error->getMessage());
        if ($redis instanceof Redis) {
            $redis->del($cooldownKey);
        }
        fail(502, '短信发送失败，请稍后重试');
    }
    json_out(200, ['ok' => true, 'cooldown' => SEND_COOLDOWN]);
}

function handle_sms_verify(): void
{
    $input = body();
    $phone = normalize_phone((string) ($input['phone'] ?? ''));
    $code = trim((string) ($input['code'] ?? ''));
    if (!valid_phone($phone)) {
        fail(400, '手机号格式不正确');
    }
    if ($code === '') {
        fail(400, '请输入验证码');
    }
    $devCode = (string) cfg('sms.dev_code', '');
    if ($devCode !== '') {
        if (!hash_equals($devCode, $code)) {
            fail(401, '验证码错误或已过期');
        }
        json_out(200, issue_login($phone));
    }
    try {
        $ok = check_sms_verify_code($phone, $code);
    } catch (Throwable $error) {
        error_log('[wenshu-api] check sms failed: ' . $error->getMessage());
        fail(502, '验证码校验失败，请稍后重试');
    }
    if (!$ok) {
        fail(401, '验证码错误或已过期');
    }
    json_out(200, issue_login($phone));
}

function handle_pnvs_login(): void
{
    $input = body();
    $token = trim((string) ($input['carrierToken'] ?? ''));
    if ($token === '') {
        fail(400, '缺少运营商 token');
    }
    if ((string) cfg('aliyun.ak_id') === '') {
        fail(503, '号码认证未配置，请联系管理员');
    }
    try {
        $phone = get_mobile($token);
    } catch (Throwable $error) {
        error_log('[wenshu-api] get mobile failed: ' . $error->getMessage());
        fail(502, '号码认证失败，请改用短信验证码登录');
    }
    json_out(200, issue_login($phone));
}

function handle_sync_push(): void
{
    if (auth_phone() === null) {
        fail(401, '缺少或无效的令牌');
    }
    $input = body();
    if (empty($input['encrypted'])) {
        fail(400, '必须提交加密信封（encrypted=true）');
    }
    try {
        $payload = unseal_envelope($input);
    } catch (Throwable $error) {
        error_log('[wenshu-api] unseal failed: ' . $error->getMessage());
        fail(400, '解密失败');
    }
    json_out(200, apply_changes($payload));
}

function handle_health(): void
{
    $dbOk = false;
    $redisOk = false;
    try {
        db()->query('SELECT 1');
        $dbOk = true;
    } catch (Throwable $error) {
        error_log('[wenshu-api] health db: ' . $error->getMessage());
    }
    $redis = redis_client();
    if ($redis instanceof Redis) {
        try {
            $redisOk = $redis->ping() !== false;
        } catch (Throwable $error) {
            $redisOk = false;
        }
    }
    json_out(200, ['ok' => $dbOk, 'ts' => (int) (microtime(true) * 1000),
        'db' => $dbOk, 'redis' => $redisOk,
        'smsConfigured' => sms_configured(),
        'pnvsConfigured' => (string) cfg('aliyun.ak_id') !== '']);
}

function handle_presets_get(): void
{
    $phone = auth_phone();
    if ($phone === null) {
        fail(401, '缺少或无效的令牌');
    }
    $pdo = db();
    $subjects = $pdo->prepare('SELECT name FROM subjects WHERE phone = ? ORDER BY updated_at DESC');
    $subjects->execute([$phone]);
    $names = $pdo->prepare('SELECT name FROM homework_names WHERE phone = ? ORDER BY updated_at DESC');
    $names->execute([$phone]);
    json_out(200, [
        'subjects' => array_column($subjects->fetchAll(), 'name'),
        'homeworkNames' => array_column($names->fetchAll(), 'name'),
    ]);
}

function handle_presets_post(): void
{
    $phone = auth_phone();
    if ($phone === null) {
        fail(401, '缺少或无效的令牌');
    }
    $input = body();
    $pdo = db();
    $now = (int) (microtime(true) * 1000);
    $tables = ['subjects' => 'subjects', 'homeworkNames' => 'homework_names'];
    foreach ($tables as $key => $table) {
        $items = $input[$key] ?? [];
        if (!is_array($items)) {
            continue;
        }
        $statement = $pdo->prepare("INSERT INTO {$table} (phone, name, updated_at)
            VALUES (?,?,?) ON DUPLICATE KEY UPDATE updated_at = VALUES(updated_at)");
        foreach ($items as $name) {
            $value = trim((string) $name);
            if ($value !== '' && mb_strlen($value) <= 64) {
                $statement->execute([$phone, $value, $now]);
            }
        }
    }
    json_out(200, ['ok' => true]);
}

init_schema();
$method = $_SERVER['REQUEST_METHOD'] ?? 'GET';
$path = parse_url($_SERVER['REQUEST_URI'] ?? '/', PHP_URL_PATH) ?: '/';

if ($method === 'GET' && $path === '/api/v1/health') {
    handle_health();
}
if ($method === 'GET' && $path === '/api/v1/sync/pull') {
    if (auth_phone() === null) {
        fail(401, '缺少或无效的令牌');
    }
    json_out(200, pull_changes((int) ($_GET['since'] ?? 0)));
}
if ($method === 'GET' && $path === '/api/v1/presets') {
    handle_presets_get();
}
if ($method === 'POST') {
    switch ($path) {
        case '/api/v1/presets':
            handle_presets_post();
            break;
        case '/api/v1/auth/sms/send':
            handle_sms_send();
            break;
        case '/api/v1/auth/sms/verify':
            handle_sms_verify();
            break;
        case '/api/v1/auth/pnvs/login':
            handle_pnvs_login();
            break;
        case '/api/v1/auth/sms/tokens':
        case '/api/v1/auth/sms/verify-sdk':
            fail(501, '当前使用服务端短信模式，未启用短信认证 SDK');
            break;
        case '/api/v1/sync/push':
            handle_sync_push();
            break;
    }
}
fail(404, 'not found');
