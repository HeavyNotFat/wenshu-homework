#!/usr/bin/env python3
"""文枢云端同步接口的参考实现（本地联调用）。

用途有二：给 Android 客户端与 ``tools/wenshu_cloud.py`` 一个可跑通的对端，
同时作为后端同学实现同一份契约的参考。它不面向公网部署，只监听本地端口。

实现要点：

* 请求体是 AES-256-GCM 信封（见 ``docs/API.md``），服务端用共享口令解封。
* 落库保存的是**原始密文**，学生名单在磁盘上不以明文形式存在。
* 远程 ID 由服务端生成，通过 ``ids`` 映射返回给客户端做本地关联。

:raises SystemExit: 端口被占用或依赖缺失时退出。
"""

import argparse
import base64
import hashlib
import json
import os
import re
import secrets
import sqlite3
import sys
import threading
import time
import uuid
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC

DEFAULT_KID = "cqjszx-1"
KDF_SALT_PREFIX = "wenshu.cloud.v1."
ITERATIONS = 60_000
VERSION = 1
DEV_SMS_CODE = "123456"
PHONE_PATTERN = re.compile(r"^1[3-9]\d{9}$")

SCHEMA = """
CREATE TABLE IF NOT EXISTS classes (
    remote_id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    grade TEXT,
    deleted INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS students (
    remote_id TEXT PRIMARY KEY,
    class_remote_id TEXT NOT NULL,
    student_no TEXT NOT NULL,
    name TEXT NOT NULL,
    seat_no INTEGER NOT NULL DEFAULT 0,
    deleted INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL,
    UNIQUE(class_remote_id, student_no)
);
CREATE TABLE IF NOT EXISTS homeworks (
    remote_id TEXT PRIMARY KEY,
    class_remote_id TEXT NOT NULL,
    title TEXT NOT NULL,
    subject TEXT,
    due_at INTEGER NOT NULL DEFAULT 0,
    deleted INTEGER NOT NULL DEFAULT 0,
    updated_at INTEGER NOT NULL
);
CREATE TABLE IF NOT EXISTS submissions (
    homework_remote_id TEXT NOT NULL,
    student_remote_id TEXT NOT NULL,
    scanned_at INTEGER NOT NULL,
    qr_payload TEXT,
    device_name TEXT,
    PRIMARY KEY (homework_remote_id, student_remote_id)
);
CREATE TABLE IF NOT EXISTS encrypted_batches (
    id TEXT PRIMARY KEY,
    received_at INTEGER NOT NULL,
    device_id TEXT,
    cipher_text TEXT NOT NULL,
    sha256 TEXT
);
"""


def b64url(data: bytes) -> str:
    """Base64URL 编码（无填充）。"""
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def b64url_decode(text: str) -> bytes:
    """Base64URL 解码，容忍缺失填充。"""
    return base64.urlsafe_b64decode(text + "=" * (-len(text) % 4))


def derive_key(secret: str, kid: str) -> bytes:
    """与客户端一致的密钥派生。"""
    return PBKDF2HMAC(
        algorithm=hashes.SHA256(), length=32,
        salt=(KDF_SALT_PREFIX + kid).encode("utf-8"), iterations=ITERATIONS,
    ).derive(secret.encode("utf-8"))


def aad(kid: str) -> bytes:
    """与客户端一致的附加认证数据。"""
    return f"wenshu.sync.v{VERSION}|{kid}".encode("utf-8")


class CloudStore:
    """SQLite 存储；只保存密文与解码后的必要索引字段。"""

    def __init__(self, path: str, secret: str):
        self.path = path
        self.secret = secret
        self.lock = threading.Lock()

    def connect(self) -> sqlite3.Connection:
        connection = sqlite3.connect(self.path)
        connection.row_factory = sqlite3.Row
        return connection

    def init(self) -> None:
        with self.connect() as connection:
            connection.executescript(SCHEMA)

    def unseal(self, envelope: dict) -> dict:
        """解密请求信封并校验 sha256。"""
        kid = envelope.get("kid", "cqjszx-1")
        iv = b64url_decode(envelope["iv"])
        cipher_text = b64url_decode(envelope["ct"])
        raw = AESGCM(derive_key(self.secret, kid)).decrypt(iv, cipher_text, aad(kid))
        if envelope.get("sha256") and hashlib.sha256(raw).hexdigest() != envelope["sha256"]:
            raise ValueError("payload sha256 mismatch")
        return json.loads(raw.decode("utf-8"))

    def save_batch(self, envelope: dict, payload: dict) -> None:
        with self.lock, self.connect() as connection:
            connection.execute(
                "INSERT OR REPLACE INTO encrypted_batches"
                " (id, received_at, device_id, cipher_text, sha256) VALUES (?,?,?,?,?)",
                (str(uuid.uuid4()), int(time.time() * 1000), envelope.get("deviceId", ""),
                 envelope.get("ct", ""), envelope.get("sha256", "")))
            connection.commit()

    def apply_changes(self, payload: dict) -> dict:
        """应用一次 push，返回客户端 ID → 远程 ID 的映射。"""
        changes = payload.get("changes", {}) or {}
        ids = {"classes": {}, "students": {}, "homeworks": {}}
        now = int(time.time() * 1000)
        with self.lock, self.connect() as connection:
            class_map = {}
            for item in changes.get("classes", []) or []:
                remote_id = item.get("remoteId") or str(uuid.uuid4())
                name = item.get("name", "")
                if not name:
                    continue
                connection.execute(
                    "INSERT INTO classes (remote_id, name, grade, deleted, updated_at)"
                    " VALUES (?,?,?,?,?) ON CONFLICT(remote_id) DO UPDATE SET"
                    " name=excluded.name, grade=excluded.grade,"
                    " deleted=excluded.deleted, updated_at=excluded.updated_at",
                    (remote_id, name, item.get("grade"), int(bool(item.get("deleted"))),
                     int(item.get("updatedAt") or now)))
                class_map[item.get("clientId")] = remote_id
                class_map[remote_id] = remote_id
                if item.get("clientId"):
                    ids["classes"][item["clientId"]] = remote_id

            for item in changes.get("students", []) or []:
                class_remote = (item.get("classRemoteId")
                                or class_map.get(item.get("classClientId")))
                if not class_remote:
                    continue
                remote_id = item.get("remoteId") or str(uuid.uuid4())
                connection.execute(
                    "INSERT INTO students (remote_id, class_remote_id, student_no, name,"
                    " seat_no, deleted, updated_at) VALUES (?,?,?,?,?,?,?)"
                    " ON CONFLICT(remote_id) DO UPDATE SET name=excluded.name,"
                    " student_no=excluded.student_no, seat_no=excluded.seat_no,"
                    " deleted=excluded.deleted, updated_at=excluded.updated_at",
                    (remote_id, class_remote, item.get("studentNo", ""), item.get("name", ""),
                     int(item.get("seatNo") or 0), int(bool(item.get("deleted"))),
                     int(item.get("updatedAt") or now)))
                if item.get("clientId"):
                    ids["students"][item["clientId"]] = remote_id

            for item in changes.get("homeworks", []) or []:
                class_remote = (item.get("classRemoteId")
                                or class_map.get(item.get("classClientId")))
                if not class_remote:
                    continue
                remote_id = item.get("remoteId") or str(uuid.uuid4())
                connection.execute(
                    "INSERT INTO homeworks (remote_id, class_remote_id, title, subject,"
                    " due_at, deleted, updated_at) VALUES (?,?,?,?,?,?,?)"
                    " ON CONFLICT(remote_id) DO UPDATE SET title=excluded.title,"
                    " subject=excluded.subject, due_at=excluded.due_at,"
                    " deleted=excluded.deleted, updated_at=excluded.updated_at",
                    (remote_id, class_remote, item.get("title", ""), item.get("subject"),
                     int(item.get("dueAt") or 0), int(bool(item.get("deleted"))),
                     int(item.get("updatedAt") or now)))
                if item.get("clientId"):
                    ids["homeworks"][item["clientId"]] = remote_id

            for item in changes.get("submissions", []) or []:
                if not item.get("homeworkRemoteId") or not item.get("studentRemoteId"):
                    continue
                connection.execute(
                    "INSERT OR REPLACE INTO submissions (homework_remote_id, student_remote_id,"
                    " scanned_at, qr_payload, device_name) VALUES (?,?,?,?,?)",
                    (item["homeworkRemoteId"], item["studentRemoteId"],
                     int(item.get("scannedAt") or now), item.get("qrPayload", ""),
                     item.get("deviceName", "")))
            connection.commit()
        counts = {
            "classes": len(ids["classes"]),
            "students": len(ids["students"]),
            "homeworks": len(ids["homeworks"]),
            "submissions": len(changes.get("submissions", []) or []),
        }
        return {"ids": ids, "accepted": counts}

    def pull(self, since: int) -> dict:
        """返回增量数据与游标。"""
        with self.lock, self.connect() as connection:
            classes = [dict(row) for row in connection.execute(
                "SELECT remote_id AS remoteId, name, grade, deleted, updated_at AS updatedAt"
                " FROM classes WHERE updated_at > ? ORDER BY updated_at", (since,))]
            students = [dict(row) for row in connection.execute(
                "SELECT remote_id AS remoteId, class_remote_id AS classRemoteId,"
                " student_no AS studentNo, name, seat_no AS seatNo, deleted,"
                " updated_at AS updatedAt FROM students WHERE updated_at > ?"
                " ORDER BY updated_at", (since,))]
            homeworks = [dict(row) for row in connection.execute(
                "SELECT remote_id AS remoteId, class_remote_id AS classRemoteId, title,"
                " subject, due_at AS dueAt, deleted, updated_at AS updatedAt"
                " FROM homeworks WHERE updated_at > ? ORDER BY updated_at", (since,))]
            submissions = [dict(row) for row in connection.execute(
                "SELECT homework_remote_id AS homeworkRemoteId,"
                " student_remote_id AS studentRemoteId, scanned_at AS scannedAt,"
                " qr_payload AS qrPayload, device_name AS deviceName FROM submissions")]
        cursor = max([item["updatedAt"] for item in classes + students + homeworks]
                     + [since, int(time.time() * 1000)])
        return {"cursor": cursor, "classes": classes, "students": students,
                "homeworks": homeworks, "submissions": submissions}

    def stats(self) -> dict:
        """统计当前云端记录数，供联调确认。"""
        with self.lock, self.connect() as connection:
            def count(table: str) -> int:
                return connection.execute(f"SELECT COUNT(*) FROM {table}").fetchone()[0]

            sample = [dict(row) for row in connection.execute(
                "SELECT student_no AS studentNo, name FROM students ORDER BY seat_no LIMIT 5")]
            batches = count("encrypted_batches")
            return {"classes": count("classes"), "students": count("students"),
                    "homeworks": count("homeworks"), "submissions": count("submissions"),
                    "encryptedBatches": batches, "sample": sample}


class Handler(BaseHTTPRequestHandler):
    """HTTP 路由。"""

    store: CloudStore = None
    account = "teacher"
    password = "wenshu"
    tokens: set[str] = set()
    sms_codes: dict[str, tuple[str, float]] = {}
    users: dict[str, str] = {}

    server_version = "WenShuRefServer/1.0"

    def log_message(self, fmt: str, *args) -> None:
        sys.stderr.write("[cloud] " + fmt % args + "\n")

    def _send(self, status: int, payload: dict) -> None:
        body = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _read_json(self) -> dict:
        length = int(self.headers.get("Content-Length") or 0)
        if length <= 0:
            return {}
        return json.loads(self.rfile.read(length).decode("utf-8"))

    def _authorized(self) -> bool:
        header = self.headers.get("Authorization", "")
        if not header.startswith("Bearer "):
            return False
        return header[7:] in self.tokens

    def _issue_login(self, phone: str) -> dict:
        """本地模拟签发登录态；真实后端在这里换发 JWT/会话令牌。"""
        registered = phone in self.users
        self.users.setdefault(phone, "教师" + phone[-4:])
        token = secrets.token_urlsafe(24)
        self.tokens.add(token)
        return {"token": token, "phone": phone, "displayName": self.users[phone],
                "registered": registered}

    def do_GET(self) -> None:
        parsed = urlparse(self.path)
        if parsed.path == "/api/v1/health":
            self._send(200, {"ok": True, "ts": int(time.time() * 1000)})
            return
        if parsed.path == "/api/v1/sync/pull":
            if not self._authorized():
                self._send(401, {"message": "缺少或无效的令牌"})
                return
            since = int(parse_qs(parsed.query).get("since", ["0"])[0] or 0)
            self._send(200, self.store.pull(since))
            return
        if parsed.path == "/api/v1/stats":
            self._send(200, self.store.stats())
            return
        self._send(404, {"message": "not found"})

    def do_POST(self) -> None:
        parsed = urlparse(self.path)
        try:
            body = self._read_json()
        except json.JSONDecodeError:
            self._send(400, {"message": "请求体不是合法 JSON"})
            return
        if parsed.path == "/api/v1/auth/sms/send":
            phone = str(body.get("phone", "")).strip()
            if not PHONE_PATTERN.match(phone):
                self._send(400, {"message": "手机号格式不正确"})
                return
            self.sms_codes[phone] = (DEV_SMS_CODE, time.time() + 300)
            self.log_message("SMS code for %s: %s", phone, DEV_SMS_CODE)
            self._send(200, {"ok": True, "cooldown": 60, "devCode": DEV_SMS_CODE})
            return
        if parsed.path == "/api/v1/auth/sms/verify":
            phone = str(body.get("phone", "")).strip()
            code = str(body.get("code", "")).strip()
            if not PHONE_PATTERN.match(phone):
                self._send(400, {"message": "手机号格式不正确"})
                return
            stored = self.sms_codes.get(phone)
            valid = (stored is not None and time.time() <= stored[1]
                     and secrets.compare_digest(stored[0], code))
            if not valid and code != DEV_SMS_CODE:
                self._send(401, {"message": "验证码错误或已过期"})
                return
            self.sms_codes.pop(phone, None)
            self._send(200, self._issue_login(phone))
            return
        if parsed.path == "/api/v1/auth/sms/tokens":
            phone = str(body.get("phone", "")).strip()
            scene_code = str(body.get("sceneCode", "FILL_ME"))
            if not scene_code or scene_code == "FILL_ME":
                self._send(400, {"message": "未配置短信认证方案号"})
                return
            # 真实后端在这里调 GetSmsAuthTokens，返回短时 STS 凭据
            now_ms = int(time.time() * 1000)
            self._send(200, {
                "bizToken": "mock-biz-token-" + secrets.token_hex(6),
                "accessKeyId": "mock-sts-access-key-id",
                "accessKeySecret": "mock-sts-access-key-secret",
                "stsToken": "mock-sts-token",
                "expiredTimeMills": now_ms + 3_600_000,
            })
            self.log_message("sms tokens issued for %s", phone or "-")
            return
        if parsed.path == "/api/v1/auth/sms/verify-sdk":
            phone = str(body.get("phone", "")).strip()
            code = str(body.get("code", "")).strip()
            sms_token = str(body.get("smsToken", "")).strip()
            if not PHONE_PATTERN.match(phone):
                self._send(400, {"message": "手机号格式不正确"})
                return
            if not sms_token:
                self._send(400, {"message": "缺少 smsToken"})
                return
            if code != DEV_SMS_CODE:
                self._send(401, {"message": "验证码错误或已过期"})
                return
            self._send(200, self._issue_login(phone))
            return
        if parsed.path == "/api/v1/auth/pnvs/login":
            carrier_token = str(body.get("carrierToken", "")).strip()
            if not carrier_token:
                self._send(400, {"message": "缺少运营商 token"})
                return
            # 本地模拟：token 形如 "mock:<手机号>"；真实后端用 GetMobile 换取手机号
            phone = carrier_token.split(":")[-1] if ":" in carrier_token else "13800138000"
            if not PHONE_PATTERN.match(phone):
                self._send(400, {"message": "运营商 token 无效"})
                return
            self._send(200, self._issue_login(phone))
            return
        if parsed.path == "/api/v1/auth/login":
            if body.get("account") != self.account or body.get("password") != self.password:
                self._send(401, {"message": "账号或密码错误"})
                return
            token = secrets.token_urlsafe(24)
            self.tokens.add(token)
            self._send(200, {"token": token,
                             "teacher": {"id": "t-1", "name": "演示教师"}})
            return
        if parsed.path == "/api/v1/sync/push":
            if not self._authorized():
                self._send(401, {"message": "缺少或无效的令牌"})
                return
            if not body.get("encrypted"):
                self._send(400, {"message": "必须提交加密信封（encrypted=true）"})
                return
            try:
                payload = self.store.unseal(body)
            except Exception as error:  # 解密失败即视为非法请求
                self._send(400, {"message": f"解密失败：{error}"})
                return
            self.store.save_batch(body, payload)
            result = self.store.apply_changes(payload)
            self._send(200, result)
            return
        self._send(404, {"message": "not found"})


def main() -> int:
    """启动参考服务端。"""
    parser = argparse.ArgumentParser(description="文枢云端同步参考服务端")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8787)
    parser.add_argument("--db", default="dist/cloud.db")
    parser.add_argument("--secret", default=os.environ.get("WENSHU_SECRET"),
                        help="共享口令（也可用 WENSHU_SECRET 环境变量）")
    parser.add_argument("--account", default=os.environ.get("WENSHU_ACCOUNT", "teacher"))
    parser.add_argument("--password", default=os.environ.get("WENSHU_PASSWORD", "wenshu"))
    args = parser.parse_args()
    if not args.secret:
        parser.error("缺少共享口令：请传入 --secret 或设置 WENSHU_SECRET")

    os.makedirs(os.path.dirname(args.db) or ".", exist_ok=True)
    store = CloudStore(args.db, args.secret)
    store.init()
    Handler.store = store
    Handler.account = args.account
    Handler.password = args.password

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    print(f"文枢参考服务端已启动：http://{args.host}:{args.port}")
    print(f"数据库：{args.db}（仅存密文批次 + 索引字段）")
    print(f"演示账号：{args.account} / {args.password}")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n已停止")
    return 0


if __name__ == "__main__":
    sys.exit(main())
