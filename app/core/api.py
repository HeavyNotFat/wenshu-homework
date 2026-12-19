from __future__ import annotations

import hashlib
import json
import urllib.parse
from pathlib import Path
from typing import TYPE_CHECKING, Any, Iterable, Optional

from app.const import CLIENT_VERSION, SYNC_KEY_ID, category_for_name, mime_for_name

if TYPE_CHECKING:
    import requests
    from app.core.crypto import SyncEnvelope


class ApiError(Exception):
    """接口返回非 2xx，或网络层失败。"""

    def __init__(self, message: str, status: int = 0):
        super().__init__(message)
        self.status = status

    @property
    def is_auth_failure(self) -> bool:
        return self.status in (401, 403)


class WenshuApi:
    """云端接口客户端，封装的字段约定见 docs/API.md。"""

    CONNECT_TIMEOUT = 12
    READ_TIMEOUT = 30

    def __init__(self, settings, session: Optional[requests.Session] = None):
        self.settings = settings
        if session is None:
            from requests import Session

            session = Session()
        self.session = session

    def _envelope(self) -> SyncEnvelope:
        from app.core.crypto import SyncEnvelope

        return SyncEnvelope(self.settings.effective_secret(), SYNC_KEY_ID)

    @property
    def base_url(self) -> str:
        return self.settings.base_url

    def _headers(self, authorized: bool, extra: Optional[dict] = None) -> dict:
        headers = {
            "Accept": "application/json",
            "X-Device-Id": self.settings.device_id,
            "X-Device-Name": urllib.parse.quote(self.settings.device_name),
            "X-Client-Version": CLIENT_VERSION,
            "User-Agent": f"WenShu-Windows/{CLIENT_VERSION}",
        }
        if authorized and self.settings.token:
            headers["Authorization"] = f"Bearer {self.settings.token}"
        if extra:
            headers.update(extra)
        return headers

    def request(self, method: str, path: str, *, json_body: Any = None,
                data: Optional[bytes] = None, params: Optional[dict] = None,
                authorized: bool = True, extra_headers: Optional[dict] = None,
                raw: bool = False, timeout: Optional[int] = None):
        import requests

        url = f"{self.base_url}{path}"
        headers = self._headers(authorized, extra_headers)
        body: Any = data
        if json_body is not None:
            body = json.dumps(json_body, ensure_ascii=False).encode("utf-8")
            headers["Content-Type"] = "application/json; charset=utf-8"
        try:
            response = self.session.request(
                method, url, data=body, params=params, headers=headers,
                timeout=(self.CONNECT_TIMEOUT, timeout or self.READ_TIMEOUT),
                verify=True)
        except requests.exceptions.SSLError as error:
            raise ApiError(f"HTTPS 证书校验失败：{error}") from None
        except requests.exceptions.Timeout:
            raise ApiError("请求超时，请检查网络或云端地址") from None
        except requests.exceptions.ConnectionError as error:
            raise ApiError(f"无法连接服务器：{error}") from None
        except requests.exceptions.RequestException as error:
            raise ApiError(f"网络请求失败：{error}") from None

        if raw and 200 <= response.status_code < 300:
            return response.content
        if response.status_code < 200 or response.status_code >= 300:
            raise ApiError(self._error_message(response), response.status_code)
        if not response.content:
            return {}
        try:
            return response.json()
        except ValueError:
            if raw:
                return response.content
            raise ApiError("服务器返回了无法解析的数据", response.status_code) from None

    @staticmethod
    def _error_message(response: requests.Response) -> str:
        text = response.text or ""
        server_message = ""
        try:
            payload = json.loads(text)
            if isinstance(payload, dict):
                server_message = str(payload.get("message") or payload.get("error") or "")
        except ValueError:
            server_message = text[:200]
        parts = [f"服务器返回 {response.status_code}"]
        if response.status_code in (401, 403):
            parts.append("（登录已失效）")
        elif response.status_code >= 500:
            parts.append("（服务端异常，请稍后重试）")
        if server_message:
            parts.append(f"：{server_message}")
        return "".join(parts)

    # ------------------------------------------------------------------ 认证

    def sms_send(self, phone: str) -> dict:
        return self.request("POST", "/api/v1/auth/sms/send",
                            json_body={"phone": phone, "deviceId": self.settings.device_id},
                            authorized=False)

    def sms_verify(self, phone: str, code: str, device_name: str) -> dict:
        return self.request(
            "POST", "/api/v1/auth/sms/verify",
            json_body={"phone": phone, "code": code, "deviceId": self.settings.device_id,
                       "deviceName": device_name},
            authorized=False)

    def health(self) -> dict:
        return self.request("GET", "/api/v1/health", authorized=False)

    # ------------------------------------------------------------------ 同步

    def push(self, changes: dict) -> dict:
        plain = {"deviceId": self.settings.device_id, "changes": changes}
        body = self._envelope().seal_request(plain, self.settings.device_id)
        return self.request("POST", "/api/v1/sync/push", json_body=body)

    def pull(self, since: int) -> dict:
        response = self.request(
            "GET", "/api/v1/sync/pull",
            params={"since": int(since), "deviceId": self.settings.device_id})
        return self._unseal(response)

    def _unseal(self, response: dict) -> dict:
        if not isinstance(response, dict) or not response.get("encrypted"):
            return response
        try:
            from app.core.crypto import b64url_decode

            iv = b64url_decode(response.get("iv") or "")
            cipher = b64url_decode(response.get("ct") or "")
            plain = self._envelope().decrypt(iv, cipher)
            return json.loads(plain.decode("utf-8"))
        except Exception as error:
            raise ApiError(f"无法解密服务器返回的数据（共享口令不一致？）：{error}") from None

    def presets_get(self) -> dict:
        return self.request("GET", "/api/v1/presets")

    def presets_post(self, subjects: Iterable[str], homework_names: Iterable[str]) -> dict:
        return self.request("POST", "/api/v1/presets",
                            json_body={"subjects": list(subjects),
                                       "homeworkNames": list(homework_names)})

    # ------------------------------------------------------------------ 云存储

    def storage_info(self) -> dict:
        return self.request("GET", "/api/v1/storage")

    def list_files(self, limit: int = 200, before: int = 0, category: str = "",
                   query: str = "") -> dict:
        params: dict[str, Any] = {"limit": int(limit)}
        if before:
            params["before"] = int(before)
        if category:
            params["category"] = category
        if query:
            params["q"] = query
        return self.request("GET", "/api/v1/files", params=params)

    def upload_bytes(self, path: Path, display_name: str = "", category: str = "",
                     class_name: str = "", title: str = "",
                     source: str = "windows") -> dict:
        """大文件走裸二进制通道，避免 Base64 带来的 4/3 体积与内存放大。"""
        path = Path(path)
        data = path.read_bytes()
        name = display_name or path.name
        headers = {
            "Content-Type": mime_for_name(name),
            "X-File-Name": urllib.parse.quote(name),
            "X-File-Category": category or category_for_name(name),
            "X-File-Sha256": hashlib.sha256(data).hexdigest(),
            "X-File-Source": source,
            "X-File-Class-Name": urllib.parse.quote(class_name or ""),
            "X-File-Title": urllib.parse.quote(title or ""),
        }
        return self.request("POST", "/api/v1/files/raw", data=data,
                            authorized=True, extra_headers=headers,
                            timeout=max(self.READ_TIMEOUT, int(len(data) / 200_000) + 30))

    def upload_export(self, data: bytes, display_name: str, category: str = "",
                      class_remote_id: str = "", homework_remote_id: str = "",
                      title: str = "", source: str = "windows") -> dict:
        """导出文件走加密信封通道，与 Android 端上传格式完全一致。"""
        name = display_name
        mime = mime_for_name(name)
        trimmed = data if len(data) <= 3 * 1024 * 1024 else data
        import base64

        plain = {
            "deviceId": self.settings.device_id,
            "export": {
                "displayName": name,
                "sizeBytes": len(trimmed),
                "mime": mime,
                "category": category or category_for_name(name),
                "classRemoteId": class_remote_id,
                "homeworkRemoteId": homework_remote_id,
                "title": title,
                "createdAt": int(__import__("time").time() * 1000),
                "contentSha256": hashlib.sha256(trimmed).hexdigest(),
                "source": source,
            },
            "file": {"mime": mime,
                     "dataBase64": base64.b64encode(trimmed).decode("ascii")},
        }
        body = self._envelope().seal_request(plain, self.settings.device_id)
        return self.request("POST", "/api/v1/files", json_body=body,
                            timeout=max(self.READ_TIMEOUT, int(len(data) / 100_000) + 30))

    def download_file(self, remote_id: str) -> bytes:
        data = self.request("GET", f"/api/v1/files/{urllib.parse.quote(remote_id)}/download",
                            raw=True, timeout=120)
        return data if isinstance(data, bytes) else b""

    def delete_file(self, remote_id: str) -> dict:
        return self.request("POST", f"/api/v1/files/{urllib.parse.quote(remote_id)}/delete",
                            json_body={})

    def share_file(self, remote_id: str) -> dict:
        return self.request("POST", f"/api/v1/files/{urllib.parse.quote(remote_id)}/share",
                            json_body={})
