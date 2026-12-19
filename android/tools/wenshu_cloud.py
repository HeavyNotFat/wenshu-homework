#!/usr/bin/env python3
"""文枢学生名单加密上云工具。

读取本地 .xlsx 学生名单，按与 Android 端完全一致的算法做 AES-256-GCM 封装，
再推送到云端同步接口。默认只做本地封装（dry-run），加 ``--push`` 才真正发送。

算法约定（必须与 App 的 SyncEnvelope/ApiClient 保持一致）：

* 密钥：PBKDF2-HMAC-SHA256(secret, salt="wenshu.cloud.v1."+kid, 60000, 32B)
* AAD：``wenshu.sync.v1|<kid>``
* 每个信封随机 12 字节 IV，密文尾部附 16 字节 GCM tag
* 信封字段：v / alg / kid / encrypted / deviceId / iv / ct / sha256 / ts

:raises SystemExit: 参数或数据错误时以非零码退出，便于脚本化调用。
"""

import argparse
import base64
import hashlib
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

import openpyxl
from cryptography.hazmat.primitives import hashes
from cryptography.hazmat.primitives.ciphers.aead import AESGCM
from cryptography.hazmat.primitives.kdf.pbkdf2 import PBKDF2HMAC

DEFAULT_KID = "cqjszx-1"
DEFAULT_BASE_URL = "https://wenshu.cqjszx.cn"
KDF_SALT_PREFIX = "wenshu.cloud.v1."
ITERATIONS = 60_000
VERSION = 1
ALGORITHM = "AES-256-GCM"
DEFAULT_XLSX = "12班学生信息-清理.xlsx"


def b64url(data: bytes) -> str:
    """Base64URL 编码并去掉填充，与 Android 端一致。"""
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def derive_key(secret: str, kid: str) -> bytes:
    """派生同步密钥。"""
    kdf = PBKDF2HMAC(
        algorithm=hashes.SHA256(),
        length=32,
        salt=(KDF_SALT_PREFIX + kid).encode("utf-8"),
        iterations=ITERATIONS,
    )
    return kdf.derive(secret.encode("utf-8"))


def aad(kid: str) -> bytes:
    """附加认证数据，绑定协议版本与密钥编号。"""
    return f"wenshu.sync.v{VERSION}|{kid}".encode("utf-8")


def seal(secret: str, plaintext: object, kid: str, device_id: str) -> dict:
    """把明文对象封装成加密信封字典。

    :param secret: 与 App 共享的口令
    :param plaintext: 可 JSON 序列化的业务数据
    :param kid: 密钥编号
    :param device_id: 设备标识，写入信封便于服务端审计
    :returns: 信封字典
    """
    raw = json.dumps(plaintext, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    key = derive_key(secret, kid)
    iv = os.urandom(12)
    cipher_text = AESGCM(key).encrypt(iv, raw, aad(kid))
    return {
        "v": VERSION,
        "alg": ALGORITHM,
        "kid": kid,
        "encrypted": True,
        "deviceId": device_id,
        "iv": b64url(iv),
        "ct": b64url(cipher_text),
        "sha256": hashlib.sha256(raw).hexdigest(),
        "ts": int(time.time()),
    }


def unseal(secret: str, envelope: dict) -> dict:
    """解封信封，用于自检与调试。"""
    kid = envelope.get("kid", DEFAULT_KID)
    iv = base64.urlsafe_b64decode(envelope["iv"] + "=" * (-len(envelope["iv"]) % 4))
    ct = base64.urlsafe_b64decode(envelope["ct"] + "=" * (-len(envelope["ct"]) % 4))
    raw = AESGCM(derive_key(secret, kid)).decrypt(iv, ct, aad(kid))
    plain = json.loads(raw.decode("utf-8"))
    if envelope.get("sha256") and hashlib.sha256(raw).hexdigest() != envelope["sha256"]:
        raise ValueError("sha256 校验不一致，信封可能被篡改")
    return plain


def read_students(path: str) -> tuple[list[dict], str]:
    """解析 xlsx，返回学生列表与表头说明。

    在首行寻找包含「学号」「姓名」的列；找不到时退回前两列，并给出警告说明。

    :param path: xlsx 文件路径
    :returns: (学生列表, 表头描述)
    :raises SystemExit: 文件不存在或表中没有数据行
    """
    if not os.path.exists(path):
        raise SystemExit(f"找不到学生名单文件：{path}")
    workbook = openpyxl.load_workbook(path, data_only=True, read_only=True)
    sheet = workbook.worksheets[0]
    rows = [[("" if cell is None else str(cell).strip()) for cell in row]
            for row in sheet.iter_rows(values_only=True)]
    if not rows:
        raise SystemExit("表格为空")

    header = rows[0]
    no_index, name_index = -1, -1
    for index, title in enumerate(header):
        if "学号" in title or "编号" in title:
            no_index = index
        if "姓名" in title or "名字" in title:
            name_index = index
    header_note = "按表头识别列"
    if no_index < 0 or name_index < 0:
        no_index, name_index = 0, 1
        header_note = "未识别到表头，退回首两列（学号, 姓名）"

    students = []
    for row in rows[1:]:
        if max(no_index, name_index) >= len(row):
            continue
        student_no = row[no_index]
        name = row[name_index]
        if not student_no and not name:
            continue
        students.append({"studentNo": student_no, "name": name})
    if not students:
        raise SystemExit("表中没有可用数据行")
    return students, header_note


def build_payload(class_name: str, grade: str | None, students: list[dict],
                  device_id: str) -> tuple[dict, dict]:
    """构造 push 请求的两段式载荷：先班级，再学生。

    :returns: (changes 字典, 客户端 ID 映射)
    """
    now_ms = int(time.time() * 1000)
    class_client_id = f"{device_id}:1"
    class_change = {
        "clientId": class_client_id,
        "name": class_name,
        "deleted": False,
        "updatedAt": now_ms,
    }
    if grade:
        class_change["grade"] = grade

    student_changes = []
    for index, student in enumerate(students):
        student_changes.append({
            "clientId": f"{device_id}:{1000 + index}",
            "classClientId": class_client_id,
            "studentNo": student["studentNo"],
            "name": student["name"],
            "seatNo": index + 1,
            "deleted": False,
            "updatedAt": now_ms,
        })
    changes = {"classes": [class_change], "students": student_changes}
    return changes, {"classClientId": class_client_id}


def http_json(method: str, url: str, body: dict | None, token: str,
              timeout: int = 20) -> tuple[int, dict | str]:
    """发送 JSON 请求，返回 (状态码, 解析结果或原始文本)。"""
    data = None
    headers = {
        "Accept": "application/json",
        "X-Client-Version": "wenshu-cli/1.0",
    }
    if body is not None:
        data = json.dumps(body, ensure_ascii=False).encode("utf-8")
        headers["Content-Type"] = "application/json; charset=utf-8"
    if token:
        headers["Authorization"] = f"Bearer {token}"
    request = urllib.request.Request(url, data=data, headers=headers, method=method)
    try:
        with urllib.request.urlopen(request, timeout=timeout) as response:
            text = response.read().decode("utf-8", "replace")
            return response.status, _try_json(text)
    except urllib.error.HTTPError as error:
        text = error.read().decode("utf-8", "replace")
        return error.code, _try_json(text)
    except urllib.error.URLError as error:
        return 0, f"网络错误：{error.reason}"


def _try_json(text: str) -> dict | str:
    try:
        return json.loads(text) if text else {}
    except json.JSONDecodeError:
        return text


def probe(base_url: str) -> dict:
    """探测服务端可用性，便于判断是否具备部署好的接口。"""
    targets = ["/", "/api/v1/sync/pull?since=0", "/api/v1/auth/login"]
    result = {}
    for path in targets:
        url = base_url.rstrip("/") + path
        status, payload = http_json("GET", url, None, "", timeout=12)
        result[path] = {"status": status,
                        "body": payload if isinstance(payload, str) else "json"}
    return result


def main(argv: list[str]) -> int:
    """命令行入口。"""
    parser = argparse.ArgumentParser(description="文枢学生名单加密上云")
    parser.add_argument("--xlsx", default=DEFAULT_XLSX, help="学生名单 xlsx 路径")
    parser.add_argument("--class-name", default="12班", help="班级名称")
    parser.add_argument("--grade", default=None, help="年级（可选）")
    parser.add_argument("--base-url", default=os.environ.get("WENSHU_BASE_URL", DEFAULT_BASE_URL))
    parser.add_argument("--secret", default=os.environ.get("WENSHU_SECRET"),
                        help="共享口令（也可用 WENSHU_SECRET 环境变量）")
    parser.add_argument("--kid", default=DEFAULT_KID, help="密钥编号")
    parser.add_argument("--device-id", default="wenshu-cli", help="设备标识")
    parser.add_argument("--token", default=os.environ.get("WENSHU_TOKEN", ""))
    parser.add_argument("--account", default=os.environ.get("WENSHU_ACCOUNT", ""))
    parser.add_argument("--password", default=os.environ.get("WENSHU_PASSWORD", ""))
    parser.add_argument("--out", default="dist", help="输出目录")
    parser.add_argument("--push", action="store_true", help="真正推送到云端（默认只封装）")
    parser.add_argument("--probe", action="store_true", help="只探测服务端可用性")
    parser.add_argument("--allow-plaintext", action="store_true",
                        help="额外落盘明文用于排错（默认不写）")
    args = parser.parse_args(argv)
    if not args.secret:
        parser.error("缺少共享口令：请传入 --secret 或设置 WENSHU_SECRET")

    os.makedirs(args.out, exist_ok=True)
    timestamp = time.strftime("%Y%m%d-%H%M%S")

    if args.probe:
        report = probe(args.base_url)
        print(json.dumps(report, ensure_ascii=False, indent=2))
        return 0

    students, header_note = read_students(args.xlsx)
    changes, meta = build_payload(args.class_name, args.grade, students, args.device_id)
    plain = {"deviceId": args.device_id, "intent": "student_import", "changes": changes}
    envelope = seal(args.secret, plain, args.kid, args.device_id)

    envelope_path = os.path.join(args.out, f"students.encrypted.{timestamp}.json")
    latest_path = os.path.join(args.out, "students.encrypted.json")
    for path in (envelope_path, latest_path):
        with open(path, "w", encoding="utf-8") as handle:
            json.dump(envelope, handle, ensure_ascii=False, indent=2)

    if args.allow_plaintext:
        with open(os.path.join(args.out, "students.plaintext.json"), "w",
                  encoding="utf-8") as handle:
            json.dump(plain, handle, ensure_ascii=False, indent=2)

    # 自检：解封后必须与原始数据完全一致
    verified = unseal(args.secret, envelope)
    assert verified == plain, "解封自检失败"

    cipher_bytes = len(envelope["ct"])
    print(f"已读取学生 {len(students)} 人（{header_note}），班级「{args.class_name}」")
    print(f"信封已写入：{latest_path}")
    print(f"密文长度：{cipher_bytes} 字节，sha256={envelope['sha256'][:16]}…")
    print("解封自检：通过")

    if not args.push:
        print("未加 --push，仅完成本地加密封装。")
        return 0

    token = args.token
    if not token and args.account and args.password:
        status, payload = http_json("POST", args.base_url.rstrip("/") + "/api/v1/auth/login",
                                    {"account": args.account, "password": args.password,
                                     "deviceId": args.device_id}, "", timeout=20)
        if status == 200 and isinstance(payload, dict) and payload.get("token"):
            token = payload["token"]
            print("登录成功。")
        else:
            print(f"登录失败：HTTP {status} {payload}")
            return 2

    report = {"baseUrl": args.base_url, "class": args.class_name,
              "students": len(students), "envelope": envelope_path, "steps": []}

    status, payload = http_json("POST", args.base_url.rstrip("/") + "/api/v1/sync/push",
                                envelope, token, timeout=30)
    report["steps"].append({"step": "push_students", "status": status,
                            "response": payload if isinstance(payload, str) else "json"})
    report["response"] = payload
    report_path = os.path.join(args.out, f"upload-report.{timestamp}.json")
    with open(report_path, "w", encoding="utf-8") as handle:
        json.dump(report, handle, ensure_ascii=False, indent=2)

    if 200 <= status < 300:
        print(f"上传成功（HTTP {status}）：{json.dumps(payload, ensure_ascii=False)[:300]}")
        return 0
    print(f"上传失败（HTTP {status}）：{payload}")
    print(f"上传报告：{report_path}")
    return 3


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
