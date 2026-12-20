<?php
declare(strict_types=1);

const TOKEN_TTL = 30 * 24 * 3600;
const CODE_TTL = 300;
const SEND_COOLDOWN = 60;
const MAX_ATTEMPTS = 5;
const KDF_SALT_PREFIX = 'wenshu.cloud.v1.';
const KDF_ITERATIONS = 60000;
const ENVELOPE_VERSION = 1;
const STORAGE_DEFAULT_QUOTA = 536870912;
const STORAGE_DEFAULT_GLOBAL_QUOTA = 4294967296;
const STORAGE_JSON_MAX_BYTES = 25165824;
const STORAGE_RAW_MAX_BYTES = 29360128;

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
        'CREATE TABLE IF NOT EXISTS files (remote_id CHAR(36) PRIMARY KEY, phone VARCHAR(20) NOT NULL, display_name VARCHAR(180) NOT NULL, size_bytes BIGINT NOT NULL, mime VARCHAR(128) NULL, category VARCHAR(16) NOT NULL DEFAULT \'other\', content_sha256 CHAR(64) NOT NULL, storage_key VARCHAR(255) NOT NULL, class_remote_id CHAR(36) NULL, homework_remote_id CHAR(36) NULL, class_name VARCHAR(128) NULL, title VARCHAR(160) NULL, device_name VARCHAR(64) NULL, source VARCHAR(16) NULL, created_at BIGINT NOT NULL, deleted TINYINT NOT NULL DEFAULT 0, download_count INT NOT NULL DEFAULT 0, KEY idx_owner (phone, created_at), KEY idx_created (created_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4',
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

function handle_app_latest(): void
{
    $path = __DIR__ . '/update.json';
    if (!is_file($path)) {
        fail(404, '未配置更新信息');
    }
    $data = json_decode((string) file_get_contents($path), true);
    if (!is_array($data)) {
        fail(500, '更新信息格式错误');
    }
    // 旧 3.8 安装只比较 versionCode，没有这个构建标记时给一次兼容用的更高版本号。
    $clientBuild = (string) ($_SERVER['HTTP_X_WENSHU_BUILD'] ?? '');
    if ($clientBuild !== '20261220-ui' && (int) ($data['versionCode'] ?? 0) === 30) {
        $data['versionCode'] = 31;
    }
    json_out(200, $data);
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

/**
 * 云存储：文件落在站点目录的 storage/ 下，且该目录在 nginx 里被整段拒绝，
 * 因此只有持有令牌、且是文件所属账号的请求才能通过 PHP 取到字节。
 */
function storage_root(): string
{
    $configured = cfg('storage.root');
    $root = is_string($configured) && trim($configured) !== ''
        ? rtrim(trim($configured), '/')
        : rtrim(dirname(__DIR__) . '/storage', '/');
    if (!is_dir($root)) {
        @mkdir($root, 0700, true);
    }
    return $root;
}

function storage_owner_dir(string $phone): string
{
    return storage_root() . '/' . substr(hash('sha256', $phone), 0, 16);
}

function storage_quota_bytes(): int
{
    $value = (int) cfg('storage.quota_bytes', STORAGE_DEFAULT_QUOTA);
    return $value > 0 ? $value : STORAGE_DEFAULT_QUOTA;
}

function storage_global_quota_bytes(): int
{
    $value = (int) cfg('storage.global_quota_bytes', STORAGE_DEFAULT_GLOBAL_QUOTA);
    return $value > 0 ? $value : STORAGE_DEFAULT_GLOBAL_QUOTA;
}

function storage_usage(string $phone): array
{
    $stmt = db()->prepare('SELECT COUNT(*) AS files, COALESCE(SUM(size_bytes), 0) AS used
        FROM files WHERE phone = ? AND deleted = 0');
    $stmt->execute([$phone]);
    $row = $stmt->fetch();
    $global = (int) db()->query('SELECT COALESCE(SUM(size_bytes), 0) FROM files
        WHERE deleted = 0')->fetchColumn();
    return [
        'usedBytes' => (int) ($row['used'] ?? 0),
        'quotaBytes' => storage_quota_bytes(),
        'fileCount' => (int) ($row['files'] ?? 0),
        'globalUsedBytes' => $global,
        'globalQuotaBytes' => storage_global_quota_bytes(),
    ];
}

function require_auth(): string
{
    $phone = auth_phone();
    if ($phone === null) {
        fail(401, '缺少或无效的令牌');
    }
    return $phone;
}

function clean_display_name(string $name): string
{
    $value = preg_replace('/[\x00-\x1F\x7F]/u', '', $name) ?? '';
    $value = trim($value);
    if ($value === '') {
        $value = '未命名文件';
    }
    if (mb_strlen($value) > 120) {
        $value = mb_substr($value, 0, 120);
    }
    return $value;
}

function file_extension(string $name): string
{
    $extension = strtolower(pathinfo($name, PATHINFO_EXTENSION));
    if ($extension === '' || strlen($extension) > 8
        || preg_match('/^[a-z0-9]+$/', $extension) !== 1) {
        return '';
    }
    return $extension;
}

function category_of(string $name, string $given): string
{
    $allowed = ['excel', 'pdf', 'image', 'text', 'other'];
    $value = strtolower(trim($given));
    if (in_array($value, $allowed, true)) {
        return $value;
    }
    $extension = file_extension($name);
    if (in_array($extension, ['xlsx', 'xls', 'csv'], true)) {
        return 'excel';
    }
    if ($extension === 'pdf') {
        return 'pdf';
    }
    if (in_array($extension, ['png', 'jpg', 'jpeg', 'webp', 'bmp', 'gif'], true)) {
        return 'image';
    }
    if (in_array($extension, ['txt', 'md', 'json'], true)) {
        return 'text';
    }
    return 'other';
}

function file_json(array $row): array
{
    return [
        'remoteId' => $row['remote_id'],
        'displayName' => $row['display_name'],
        'sizeBytes' => (int) $row['size_bytes'],
        'mime' => $row['mime'] ?? '',
        'category' => $row['category'] ?? 'other',
        'contentSha256' => $row['content_sha256'],
        'classRemoteId' => $row['class_remote_id'] ?? '',
        'homeworkRemoteId' => $row['homework_remote_id'] ?? '',
        'className' => $row['class_name'] ?? '',
        'title' => $row['title'] ?? '',
        'deviceName' => $row['device_name'] ?? '',
        'source' => $row['source'] ?? '',
        'createdAt' => (int) $row['created_at'],
        'downloadCount' => (int) ($row['download_count'] ?? 0),
    ];
}

/**
 * 同账号、同内容只保留一条记录：两端的上传队列都会重试，不去重就会白占配额，
 * 列表里也会出现同名重复项。命中时复用磁盘文件，仅刷新展示信息。
 *
 * @return array|null 命中的记录行；未命中或原文件已丢失时返回 null
 */
function reuse_upload(string $phone, string $sha256, string $displayName, string $mime,
                      string $category, array $meta, string $deviceName,
                      string $source): ?array
{
    $statement = db()->prepare('SELECT * FROM files WHERE phone = ? AND content_sha256 = ?
        AND deleted = 0 ORDER BY created_at DESC LIMIT 1');
    $statement->execute([$phone, $sha256]);
    $row = $statement->fetch();
    if (!$row) {
        return null;
    }
    if (!is_file(storage_root() . '/' . (string) $row['storage_key'])) {
        // 记录还在但磁盘文件没了：作废旧记录，按新上传重新落盘
        db()->prepare('UPDATE files SET deleted = 1 WHERE remote_id = ?')
            ->execute([$row['remote_id']]);
        return null;
    }

    $classRemoteId = mb_substr(trim((string) ($meta['classRemoteId'] ?? '')), 0, 36);
    $homeworkRemoteId = mb_substr(trim((string) ($meta['homeworkRemoteId'] ?? '')), 0, 36);
    $className = mb_substr((string) ($meta['className'] ?? ''), 0, 128);
    $title = mb_substr((string) ($meta['title'] ?? ''), 0, 160);
    $device = mb_substr($deviceName, 0, 64);
    $from = mb_substr($source, 0, 16);

    db()->prepare('UPDATE files SET display_name = ?, mime = ?, category = ?,
        class_remote_id = COALESCE(?, class_remote_id),
        homework_remote_id = COALESCE(?, homework_remote_id),
        class_name = COALESCE(?, class_name), title = COALESCE(?, title),
        device_name = ?, source = ? WHERE remote_id = ?')
        ->execute([
            $displayName, $mime, $category,
            $classRemoteId === '' ? null : $classRemoteId,
            $homeworkRemoteId === '' ? null : $homeworkRemoteId,
            $className === '' ? null : $className,
            $title === '' ? null : $title,
            $device === '' ? null : $device,
            $from === '' ? null : $from,
            $row['remote_id'],
        ]);

    $row['display_name'] = $displayName;
    $row['mime'] = $mime;
    $row['category'] = $category;
    $row['class_remote_id'] = $classRemoteId !== '' ? $classRemoteId : $row['class_remote_id'];
    $row['homework_remote_id'] = $homeworkRemoteId !== ''
        ? $homeworkRemoteId : $row['homework_remote_id'];
    $row['class_name'] = $className !== '' ? $className : $row['class_name'];
    $row['title'] = $title !== '' ? $title : $row['title'];
    $row['device_name'] = $device;
    $row['source'] = $from;
    error_log('[wenshu-api] reused upload ' . $row['remote_id'] . ' for ' . $phone);
    return $row;
}

/**
 * 云存储里的落盘位置：账号哈希/YYYYMM/原文件名，重名自动加序号。
 *
 * 保留原名是为了直接在服务器目录里看懂、方便外部工具扫描；对外仍按 remoteId 访问，
 * 改名不影响已有下载链接。
 */
function storage_relative_path(string $phone, string $displayName): string
{
    $directory = substr(hash('sha256', $phone), 0, 16) . '/' . gmdate('Ym');
    $safe = preg_replace('/[\\\\\/\x00-\x1F\x7F]+/u', '_', $displayName) ?? '';
    $safe = trim($safe);
    if ($safe === '' || $safe === '.' || $safe === '..') {
        $safe = '未命名文件';
    }
    if (mb_strlen($safe) > 100) {
        $safe = mb_substr($safe, 0, 100);
    }

    $absoluteDirectory = storage_root() . '/' . $directory;
    if (!is_dir($absoluteDirectory) && !@mkdir($absoluteDirectory, 0700, true)
        && !is_dir($absoluteDirectory)) {
        fail(500, '无法创建存储目录');
    }

    $candidate = $safe;
    if (file_exists($absoluteDirectory . '/' . $candidate)) {
        $dot = strrpos($safe, '.');
        $stem = $dot === false ? $safe : substr($safe, 0, $dot);
        $extension = $dot === false ? '' : substr($safe, $dot);
        for ($index = 1; $index < 1000; $index++) {
            $candidate = $stem . ' (' . $index . ')' . $extension;
            if (!file_exists($absoluteDirectory . '/' . $candidate)) {
                break;
            }
        }
    }

    return $directory . '/' . $candidate;
}

function store_upload(string $phone, array $meta, string $bytes, string $deviceName,
                      string $source): array
{
    $length = strlen($bytes);
    if ($length <= 0) {
        fail(400, '文件内容为空');
    }
    if ($length > STORAGE_RAW_MAX_BYTES) {
        fail(413, '单个文件不能超过 ' . (int) round(STORAGE_RAW_MAX_BYTES / 1048576) . 'MB');
    }

    $displayName = clean_display_name((string) ($meta['displayName'] ?? '未命名文件'));
    $mime = mb_substr((string) ($meta['mime'] ?? 'application/octet-stream'), 0, 128);
    $category = category_of($displayName, (string) ($meta['category'] ?? ''));
    $sha256 = strtolower((string) ($meta['contentSha256'] ?? ''));
    $actual = hash('sha256', $bytes);
    if ($sha256 !== '' && !hash_equals($sha256, $actual)) {
        fail(400, '文件校验失败，请重新上传');
    }
    $reused = reuse_upload($phone, $actual, $displayName, $mime, $category, $meta,
        $deviceName, $source);
    if ($reused !== null) {
        return ['file' => file_json($reused), 'storage' => storage_usage($phone),
                'deduplicated' => true];
    }

    $usage = storage_usage($phone);
    if ($usage['usedBytes'] + $length > $usage['quotaBytes']) {
        fail(413, '云存储空间不足（已用 ' . round($usage['usedBytes'] / 1048576, 1)
            . 'MB，上限 ' . round($usage['quotaBytes'] / 1048576) . 'MB）');
    }
    if ($usage['globalUsedBytes'] + $length > $usage['globalQuotaBytes']) {
        fail(507, '服务器存储空间不足，请联系管理员');
    }

    $remoteId = uuid4();
    $relative = storage_relative_path($phone, $displayName);
    $target = storage_root() . '/' . $relative;
    $directory = dirname($target);
    if (!is_dir($directory) && !@mkdir($directory, 0700, true)) {
        fail(500, '无法创建存储目录');
    }
    $handle = @fopen($target, 'xb');
    if ($handle === false) {
        fail(500, '无法写入存储文件');
    }
    $written = fwrite($handle, $bytes);
    fclose($handle);
    if ($written !== $length) {
        @unlink($target);
        fail(500, '存储写入不完整');
    }
    @chmod($target, 0600);

    $now = (int) (microtime(true) * 1000);
    db()->prepare('INSERT INTO files (remote_id, phone, display_name, size_bytes, mime,
        category, content_sha256, storage_key, class_remote_id, homework_remote_id,
        class_name, title, device_name, source, created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)')
        ->execute([
            $remoteId, $phone, $displayName, $length, $mime, $category, $actual, $relative,
            mb_substr((string) ($meta['classRemoteId'] ?? ''), 0, 36) ?: null,
            mb_substr((string) ($meta['homeworkRemoteId'] ?? ''), 0, 36) ?: null,
            mb_substr((string) ($meta['className'] ?? ''), 0, 128) ?: null,
            mb_substr((string) ($meta['title'] ?? ''), 0, 160) ?: null,
            mb_substr($deviceName, 0, 64) ?: null,
            mb_substr($source, 0, 16) ?: null,
            $now,
        ]);

    $row = [
        'remote_id' => $remoteId, 'display_name' => $displayName, 'size_bytes' => $length,
        'mime' => $mime, 'category' => $category, 'content_sha256' => $actual,
        'class_remote_id' => $meta['classRemoteId'] ?? '', 'homework_remote_id' =>
            $meta['homeworkRemoteId'] ?? '', 'class_name' => $meta['className'] ?? '',
        'title' => $meta['title'] ?? '', 'device_name' => $deviceName, 'source' => $source,
        'created_at' => $now, 'download_count' => 0,
    ];
    return ['file' => file_json($row), 'storage' => storage_usage($phone),
            'deduplicated' => false];
}

function request_device_name(array $input): string
{
    $name = trim((string) ($input['deviceName'] ?? ''));
    if ($name === '') {
        $name = trim(rawurldecode((string) ($_SERVER['HTTP_X_DEVICE_NAME'] ?? '')));
    }
    if ($name === '') {
        $name = '未知设备';
    }
    return $name;
}

function handle_file_upload(): void
{
    $phone = require_auth();
    $input = body();
    if (!empty($input['encrypted'])) {
        try {
            $input = unseal_envelope($input);
        } catch (Throwable $error) {
            error_log('[wenshu-api] unseal export failed: ' . $error->getMessage());
            fail(400, '解密失败');
        }
    }
    $meta = is_array($input['export'] ?? null) ? $input['export'] : $input;
    $encoded = (string) ($input['file']['dataBase64'] ?? $input['dataBase64'] ?? '');
    if ($encoded === '') {
        fail(400, '缺少文件内容');
    }
    $bytes = base64_decode($encoded, true);
    if ($bytes === false) {
        fail(400, '文件内容不是合法的 Base64');
    }
    if (strlen($bytes) > STORAGE_JSON_MAX_BYTES) {
        fail(413, '单个文件不能超过 ' . (int) round(STORAGE_JSON_MAX_BYTES / 1048576) . 'MB');
    }
    $mime = (string) ($input['file']['mime'] ?? $meta['mime'] ?? 'application/octet-stream');
    $meta['mime'] = $mime;
    $device = request_device_name(array_merge($meta, $input));
    $result = store_upload($phone, $meta, $bytes, $device,
        (string) ($meta['source'] ?? 'android'));
    json_out(200, $result + ['ok' => true]);
}

function header_text(string $key, string $default = ''): string
{
    $value = $_SERVER[$key] ?? '';
    if ($value === '') {
        return $default;
    }
    return rawurldecode((string) $value);
}

function handle_file_upload_raw(): void
{
    $phone = require_auth();
    $bytes = file_get_contents('php://input');
    if ($bytes === false || $bytes === '') {
        fail(400, '请求体为空');
    }
    if (strlen($bytes) > STORAGE_RAW_MAX_BYTES) {
        fail(413, '单个文件不能超过 ' . (int) round(STORAGE_RAW_MAX_BYTES / 1048576) . 'MB');
    }
    $meta = [
        'displayName' => header_text('HTTP_X_FILE_NAME', '未命名文件'),
        'category' => header_text('HTTP_X_FILE_CATEGORY'),
        'contentSha256' => header_text('HTTP_X_FILE_SHA256'),
        'className' => header_text('HTTP_X_FILE_CLASS_NAME'),
        'title' => header_text('HTTP_X_FILE_TITLE'),
        'mime' => trim(explode(';', (string) ($_SERVER['CONTENT_TYPE'] ?? ''))[0])
            ?: 'application/octet-stream',
        'source' => header_text('HTTP_X_FILE_SOURCE', 'windows'),
    ];
    $result = store_upload($phone, $meta, $bytes, request_device_name([]),
        $meta['source']);
    json_out(200, $result + ['ok' => true]);
}

function handle_files_list(): void
{
    $phone = require_auth();
    $limit = (int) ($_GET['limit'] ?? 100);
    $limit = max(1, min(200, $limit));
    $before = (int) ($_GET['before'] ?? 0);
    $category = trim((string) ($_GET['category'] ?? ''));
    $keyword = trim((string) ($_GET['q'] ?? ''));

    $sql = 'SELECT * FROM files WHERE phone = ? AND deleted = 0';
    $params = [$phone];
    if ($before > 0) {
        $sql .= ' AND created_at < ?';
        $params[] = $before;
    }
    if (in_array($category, ['excel', 'pdf', 'image', 'text', 'other'], true)) {
        $sql .= ' AND category = ?';
        $params[] = $category;
    }
    if ($keyword !== '') {
        $sql .= ' AND (display_name LIKE ? OR title LIKE ? OR class_name LIKE ?)';
        $like = '%' . $keyword . '%';
        $params[] = $like;
        $params[] = $like;
        $params[] = $like;
    }
    $sql .= ' ORDER BY created_at DESC, remote_id LIMIT ' . $limit;
    $statement = db()->prepare($sql);
    $statement->execute($params);
    $files = array_map('file_json', $statement->fetchAll());
    json_out(200, ['files' => $files, 'storage' => storage_usage($phone)]);
}

function own_file(string $phone, string $remoteId): array
{
    if (preg_match('/^[A-Za-z0-9\-]{8,64}$/', $remoteId) !== 1) {
        fail(400, '文件 ID 不合法');
    }
    $statement = db()->prepare('SELECT * FROM files WHERE remote_id = ? AND phone = ?
        AND deleted = 0');
    $statement->execute([$remoteId, $phone]);
    $row = $statement->fetch();
    if ($row === false) {
        fail(404, '文件不存在或已被删除');
    }
    return $row;
}

function handle_file_download(string $remoteId): void
{
    $phone = require_auth();
    $row = own_file($phone, $remoteId);
    $path = storage_root() . '/' . $row['storage_key'];
    if (!is_file($path)) {
        fail(404, '文件内容已丢失');
    }
    db()->prepare('UPDATE files SET download_count = download_count + 1 WHERE remote_id = ?')
        ->execute([$remoteId]);

    $name = (string) $row['display_name'];
    $encoded = rawurlencode($name);
    header('Content-Type: application/octet-stream');
    header('Content-Length: ' . filesize($path));
    header('Content-Disposition: attachment; filename="' . preg_replace(
        '/[^\x20-\x7E]/', '_', $name) . '"; filename*=UTF-8\'\'' . $encoded);
    header('X-Content-Type-Options: nosniff');
    header('Cache-Control: private, no-store');
    readfile($path);
    exit;
}

function handle_file_delete(string $remoteId): void
{
    $phone = require_auth();
    $row = own_file($phone, $remoteId);
    $path = storage_root() . '/' . $row['storage_key'];
    if (is_file($path)) {
        @unlink($path);
    }
    db()->prepare('UPDATE files SET deleted = 1 WHERE remote_id = ? AND phone = ?')
        ->execute([$remoteId, $phone]);
    json_out(200, ['ok' => true, 'storage' => storage_usage($phone)]);
}

function handle_storage_info(): void
{
    $phone = require_auth();
    json_out(200, storage_usage($phone));
}

init_schema();
$method = $_SERVER['REQUEST_METHOD'] ?? 'GET';
$path = parse_url($_SERVER['REQUEST_URI'] ?? '/', PHP_URL_PATH) ?: '/';

if ($method === 'GET' && $path === '/api/v1/health') {
    handle_health();
}
if ($method === 'GET' && $path === '/api/v1/app/latest') {
    handle_app_latest();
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
if ($method === 'GET' && $path === '/api/v1/files') {
    handle_files_list();
}
if ($method === 'GET' && $path === '/api/v1/storage') {
    handle_storage_info();
}
if ($method === 'POST' && $path === '/api/v1/files') {
    handle_file_upload();
}
if ($method === 'POST' && $path === '/api/v1/files/raw') {
    handle_file_upload_raw();
}
if ($method === 'GET' && preg_match('#^/api/v1/files/([A-Za-z0-9\-]+)/download$#', $path, $match)) {
    handle_file_download($match[1]);
}
if ($method === 'POST' && preg_match('#^/api/v1/files/([A-Za-z0-9\-]+)/delete$#', $path, $match)) {
    handle_file_delete($match[1]);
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
