from __future__ import annotations

import base64
import hashlib
import os
import secrets
from typing import NamedTuple

from cryptography.exceptions import InvalidTag
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC

from app.const import (
    KDF_ITERATIONS,
    KDF_KEY_BITS,
    QR_FORMAT_VERSION,
    QR_KDF_SALT_PREFIX,
    QR_KEY_ID,
    SYNC_ENVELOPE_VERSION,
    SYNC_KDF_SALT_PREFIX,
)


def b64url_encode(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).decode("ascii").rstrip("=")


def b64url_decode(text: str) -> bytes:
    value = (text or "").strip().replace(" ", "+").replace("-", "+").replace("_", "/")
    value += "=" * ((4 - len(value) % 4) % 4)
    return base64.b64decode(value)


def sha256_bytes(data: bytes) -> bytes:
    return hashlib.sha256(data).digest()


def sha256_hex(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def pbkdf2_sha256(secret: str, salt: str, iterations: int = KDF_ITERATIONS,
                  key_bits: int = KDF_KEY_BITS) -> bytes:
    kdf = PBKDF2HMAC(algorithm=hashes.SHA256(), length=key_bits // 8,
                     salt=salt.encode("utf-8"), iterations=iterations)
    return kdf.derive(secret.encode("utf-8"))


class InvalidQrError(Exception):
    """二维码内容无法还原成业务数据。"""

    EMPTY = "empty"
    NOT_BASE64 = "not_base64"
    TOO_SHORT = "too_short"
    BAD_VERSION = "bad_version"
    AUTH_FAILED = "auth_failed"
    BAD_PAYLOAD = "bad_payload"
    ISSUER_MISMATCH = "issuer_mismatch"

    MESSAGES = {
        EMPTY: "二维码内容为空",
        NOT_BASE64: "不是作业统计二维码（编码格式不符）",
        TOO_SHORT: "不是作业统计二维码（内容过短）",
        BAD_VERSION: "二维码版本不受支持，请升级客户端",
        AUTH_FAILED: "二维码校验失败，可能来自其他学校或已被篡改",
        BAD_PAYLOAD: "二维码内容损坏",
        ISSUER_MISMATCH: "二维码属于其他机构，无法在本校使用",
    }

    def __init__(self, reason: str):
        super().__init__(self.MESSAGES.get(reason, "二维码无效"))
        self.reason = reason


class QrPayload(NamedTuple):
    student_no: str
    issuer: str
    issued_at: int


class QrCrypto:
    """AES-256-GCM 二维码载荷，布局为 version(1) | keyId(1) | nonce(12) | 密文+tag。"""

    MAX_STUDENT_NO = 64
    MAX_ISSUER = 40

    def __init__(self, secret: str, issuer: str):
        self.secret = secret
        self.issuer = issuer or "DEFAULT"
        self._key = pbkdf2_sha256(secret, QR_KDF_SALT_PREFIX + secret)
        self._aad = bytes([QR_FORMAT_VERSION, QR_KEY_ID])

    def encrypt(self, student_no: str, epoch_second: int) -> str:
        student_no = (student_no or "").strip()
        if not student_no:
            raise ValueError("学号不能为空")
        if len(student_no) > self.MAX_STUDENT_NO:
            raise ValueError("学号过长")
        if "\t" in student_no:
            raise ValueError("学号不能包含制表符")
        plain = "\t".join([str(QR_FORMAT_VERSION), self.issuer, student_no,
                           str(epoch_second)]).encode("utf-8")
        nonce = os.urandom(12)
        cipher = AESGCM(self._key).encrypt(nonce, plain, self._aad)
        return b64url_encode(bytes([QR_FORMAT_VERSION, QR_KEY_ID]) + nonce + cipher)

    def decrypt(self, raw_text: str) -> QrPayload:
        text = self.normalize(raw_text)
        if not text:
            raise InvalidQrError(InvalidQrError.EMPTY)
        try:
            data = b64url_decode(text)
        except (ValueError, TypeError):
            raise InvalidQrError(InvalidQrError.NOT_BASE64) from None
        if len(data) < 2 + 12 + 16:
            raise InvalidQrError(InvalidQrError.TOO_SHORT)
        version, key_id = data[0], data[1]
        if version != QR_FORMAT_VERSION or key_id != QR_KEY_ID:
            raise InvalidQrError(InvalidQrError.BAD_VERSION)
        nonce = data[2:14]
        cipher = data[14:]
        try:
            plain = AESGCM(self._key).decrypt(nonce, cipher, self._aad)
        except InvalidTag:
            raise InvalidQrError(InvalidQrError.AUTH_FAILED) from None
        return self._parse(plain.decode("utf-8", "replace"))

    def _parse(self, plain: str) -> QrPayload:
        parts = plain.split("\t")
        if len(parts) != 4:
            raise InvalidQrError(InvalidQrError.BAD_PAYLOAD)
        try:
            version = int(parts[0])
            issued_at = int(parts[3])
        except ValueError:
            raise InvalidQrError(InvalidQrError.BAD_PAYLOAD) from None
        if version != QR_FORMAT_VERSION:
            raise InvalidQrError(InvalidQrError.BAD_VERSION)
        payload_issuer, student_no = parts[1], parts[2]
        if (not student_no or len(student_no) > self.MAX_STUDENT_NO
                or len(payload_issuer) > self.MAX_ISSUER):
            raise InvalidQrError(InvalidQrError.BAD_PAYLOAD)
        # 历史版本的二维码写着 CQJSZX，仍然允许，否则旧学生证要全部重印。
        if payload_issuer != self.issuer and payload_issuer != "CQJSZX":
            raise InvalidQrError(InvalidQrError.ISSUER_MISMATCH)
        return QrPayload(student_no, payload_issuer, issued_at)

    @staticmethod
    def normalize(raw_text: str | None) -> str:
        if not raw_text:
            return ""
        return (raw_text.replace("\ufeff", "").replace("\r", "")
                .replace("\n", "").strip())


class Encrypted(NamedTuple):
    iv: bytes
    cipher_text: bytes


class SyncEnvelope:
    """云端同步载荷的 AES-256-GCM 封装，与二维码密钥做 salt 域分离。"""

    VERSION = SYNC_ENVELOPE_VERSION
    ALGORITHM = "AES-256-GCM"

    def __init__(self, secret: str, key_id: str = "cqjszx-1"):
        self.key_id = (key_id or "").strip() or "cqjszx-1"
        self._key = pbkdf2_sha256(secret, SYNC_KDF_SALT_PREFIX + self.key_id)
        self._aad = f"wenshu.sync.v{SYNC_ENVELOPE_VERSION}|{self.key_id}".encode("utf-8")

    def encrypt(self, plaintext: bytes) -> Encrypted:
        nonce = secrets.token_bytes(12)
        return Encrypted(nonce, AESGCM(self._key).encrypt(nonce, plaintext, self._aad))

    def decrypt(self, iv: bytes, cipher_text: bytes) -> bytes:
        return AESGCM(self._key).decrypt(iv, cipher_text, self._aad)

    def seal_request(self, plain: dict, device_id: str) -> dict:
        import json
        import time

        payload = json.dumps(plain, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
        encrypted = self.encrypt(payload)
        return {
            "v": self.VERSION,
            "alg": self.ALGORITHM,
            "kid": self.key_id,
            "encrypted": True,
            "deviceId": device_id,
            "iv": b64url_encode(encrypted.iv),
            "ct": b64url_encode(encrypted.cipher_text),
            "sha256": sha256_hex(payload),
            "ts": int(time.time()),
        }
