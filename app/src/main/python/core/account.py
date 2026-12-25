# -*- coding: utf-8 -*-
# Copyright (C) 2026 WisadelZ
#
# This program is free software: you can redistribute it and/or modify
# it under the terms of the GNU General Public License as published by
# the Free Software Foundation, either version 3 of the License, or
# (at your option) any later version.
#
# This program is distributed in the hope that it will be useful,
# but WITHOUT ANY WARRANTY; without even the implied warranty of
# MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
# GNU General Public License for more details.
#
# You should have received a copy of the GNU General Public License
# along with this program.  If not, see <https://www.gnu.org/licenses/>.
"""账号层：登录信息的本地加密存储与运行时凭据。

登录信息（账号 / 密码 / 昵称 / 头像地址）统一加密后写入配置目录下的单个文件
（account.dat），磁盘上与 conf.yml 里都不出现任何明文；密钥由内置常量结合本机
标识派生，文件拷到其它机器上无法解密。

文件解密后的内容是一个「账号记录列表」，以支持多账号；列表中被标记
``current=True`` 的那条即当前登录账号。运行时的账号 / 密码只留在内存里
（:data:`_credentials`），供下载层登录使用。

多源存储（schema 3）：密文载荷为 ``{"schema": 3, "accounts": [{provider: ...}, ...]}``，
按 ``provider`` 区分来源；禁漫记录保持原有字段（username/password/current/...），
Pixiv 等来源记录只存 ``user_id/nickname/cookies/cookie_header/saved_at/last_ok_at``。
读取旧版 list / 单 dict 载荷时自动视作 schema 2 且全部归属 ``jm``，下次写入即升级为 v3；
旧禁漫接口（load_accounts/load_account/...）默认只读写 ``jm`` 记录，不干扰其它来源。

安卓端改造（第 3 步）：机器因子不再取「主机名 + 系统用户 + 架构 + 系统名」
（在安卓上这些字段要么为空、要么恒为固定值，起不到绑定作用），改为**首次运行时
生成一个随机 ID、存进配置目录**（``device.id``）。语义与桌面一致 —— 账号文件与
该 ID 一起绑定本机安装，拷到别处无法解密。
"""

import base64
import hashlib
import json
import os
import threading
import time
import uuid

from Crypto.Cipher import AES
from Crypto.Random import get_random_bytes

from core.config import config_dir

ACCOUNT_FILENAME = "account.dat"
# 本机 / 本次安装的随机标识（首次使用时生成）
INSTALL_ID_FILENAME = "device.id"

# 文件头：标记加密格式与版本，解密前先校验
_MAGIC = b"JM2PDF-ACCOUNT-V1"
# 安卓端 V2 格式：文件头之后是 Android Keystore 硬件密钥加密的 base64 密文
_MAGIC_V2 = b"J2P-MOBILE-ACCOUNT-V2\n"
# 内置主密钥：与机器标识一起参与密钥派生，本身不出现在磁盘上
_APP_SECRET = "jm2pdf::account::v1::3f9a1c7e5b2d48a6"
# 密钥派生与分组加密参数
_KDF_ROUNDS = 200_000
_SALT_SIZE = 16
_NONCE_SIZE = 12
_TAG_SIZE = 16
_KEY_SIZE = 32

# 运行时凭据：只在内存里，供下载层登录使用
_credentials = {"username": "", "password": ""}

# 首装标识（device.id）只允许一个线程去创建：并发创建会各写各的随机值，
# 后写的那次替换掉前一次，两次派生出不同密钥 —— 先写下去的数据就再也解不开了。
_INSTALL_ID_LOCK = threading.Lock()


def account_path():
    """账号文件路径：config/ 目录下（与 conf.yml 同级）。"""
    return os.path.join(config_dir(), ACCOUNT_FILENAME)


def install_id_path():
    return os.path.join(config_dir(), INSTALL_ID_FILENAME)


def _machine_factor():
    """本机标识：让加密文件绑定本机，换机器或换安装后无法解密。"""
    with _INSTALL_ID_LOCK:
        path = install_id_path()
        try:
            with open(path, "r", encoding="utf-8") as f:
                value = f.read().strip()
            if value:
                return hashlib.sha256(value.encode("utf-8")).digest()
        except OSError:
            pass
        value = uuid.uuid4().hex
        tmp = path + ".tmp"
        try:
            with open(tmp, "w", encoding="utf-8") as f:
                f.write(value)
            os.replace(tmp, path)
        except OSError:
            pass
        return hashlib.sha256(value.encode("utf-8")).digest()


def _derive_key(salt):
    material = _APP_SECRET.encode("utf-8") + _machine_factor()
    return hashlib.pbkdf2_hmac("sha256", material, salt, _KDF_ROUNDS, dklen=_KEY_SIZE)


def _encrypt(payload):
    """明文 JSON -> 文件头 + 盐 + 随机数 + 认证标签 + 密文。"""
    salt = get_random_bytes(_SALT_SIZE)
    cipher = AES.new(_derive_key(salt), AES.MODE_GCM, nonce=get_random_bytes(_NONCE_SIZE))
    ciphertext, tag = cipher.encrypt_and_digest(
        json.dumps(payload, ensure_ascii=False).encode("utf-8"))
    return _MAGIC + salt + cipher.nonce + tag + ciphertext


def _decrypt(raw):
    """还原 _encrypt 的产物；密钥不符或内容被改动时抛异常。"""
    offset = len(_MAGIC) + _SALT_SIZE + _NONCE_SIZE
    salt = raw[len(_MAGIC):len(_MAGIC) + _SALT_SIZE]
    nonce = raw[len(_MAGIC) + _SALT_SIZE:offset]
    tag = raw[offset:offset + _TAG_SIZE]
    cipher = AES.new(_derive_key(salt), AES.MODE_GCM, nonce=nonce)
    return json.loads(cipher.decrypt_and_verify(raw[offset + _TAG_SIZE:], tag).decode("utf-8"))


def seal_payload(payload):
    """把任意可 JSON 序列化的对象加密成落盘字节。

    安卓端优先用 **Android Keystore 的硬件密钥**加密（V2 格式）：密钥在系统密钥库内生成、
    不可导出，也不依赖任何写在源码里的常量；桌面端或 Keystore 不可用时，退回下面的
    内置密钥派生方案（V1 格式）。

    账号文件（account.dat）与本地收藏文件（collection.dat）共用这一套加解密，
    便于 :mod:`core.collection` 复用同一份实现。
    """
    from core import platform_bridge
    plain = base64.b64encode(
        json.dumps(payload, ensure_ascii=False).encode("utf-8")).decode("ascii")
    token = platform_bridge.keystore_encrypt(plain)
    if token:
        return _MAGIC_V2 + token.encode("ascii")
    return _encrypt(payload)


def open_payload(raw):
    """还原 :func:`seal_payload` 的产物；文件头不符或解不开时返回 None。"""
    try:
        if raw.startswith(_MAGIC_V2):
            from core import platform_bridge
            plain = platform_bridge.keystore_decrypt(raw[len(_MAGIC_V2):].decode("ascii"))
            if not plain:
                return None
            return json.loads(base64.b64decode(plain).decode("utf-8"))
        if raw.startswith(_MAGIC):
            return _decrypt(raw)
    except Exception:
        return None
    return None


def read_secure(path):
    """读取并解密一个加密文件；不存在 / 损坏 / 换机换安装时返回 None。"""
    try:
        with open(path, "rb") as f:
            raw = f.read()
    except OSError:
        return None
    return open_payload(raw)


def write_secure(path, payload):
    """把对象加密后原子写入文件（先写临时文件再替换，避免半截文件）。

    临时文件名**带上线程号**：界面可能同时发起多个「先读、发现没有文件、再写」的调用
    （账号页的两个预览就是并发的），若共用同一个 ``path + ".tmp"``，先完成的那次把
    临时文件替换走后，后一次再去替换就会找不到文件而报
    ``FileNotFoundError: No such file or directory``。带上线程号后各写各的，互不影响。
    """
    directory = os.path.dirname(path)
    if directory:
        try:
            os.makedirs(directory, exist_ok=True)
        except OSError:
            pass
    tmp = "%s.%d.%d.tmp" % (path, os.getpid(), threading.get_ident())
    try:
        with open(tmp, "wb") as f:
            f.write(seal_payload(payload))
        os.replace(tmp, path)
    except BaseException:
        try:
            os.remove(tmp)
        except OSError:
            pass
        raise


ACCOUNT_SCHEMA = 3
DEFAULT_PROVIDER = "jm"


def _normalize_provider(provider):
    """来源名规范化：空值/None 回退 ``jm``，大小写不敏感。"""
    return str(provider or "").strip().lower() or DEFAULT_PROVIDER


def _normalize_record(record, provider=None):
    """补齐记录的 ``provider`` 字段（旧记录缺省视作 ``jm``）。"""
    item = dict(record)
    item["provider"] = _normalize_provider(item.get("provider") or provider)
    return item


def _parse_cookie_header(header):
    """把 Cookie 头字符串解析为 ``{name: value}``（仅用于补齐记录字段）。"""
    cookies = {}
    for part in str(header or "").split(";"):
        text = part.strip()
        if not text or "=" not in text:
            continue
        name, value = text.split("=", 1)
        name = name.strip()
        if name:
            cookies[name] = value.strip()
    return cookies


def _cookie_header_from_dict(cookies):
    return "; ".join("%s=%s" % (key, value) for key, value in cookies.items())


def _normalize_provider_cookies(record):
    """Pixiv 等来源记录：``cookies`` 字典与 ``cookie_header`` 串互相补齐（只留两者之一有值也可）。"""
    cookies = record.get("cookies")
    if not isinstance(cookies, dict):
        cookies = {}
    clean = {}
    for key, value in cookies.items():
        name = str(key or "").strip()
        if name:
            clean[name] = str(value if value is not None else "").strip()
    header = str(record.get("cookie_header") or "").strip()
    if not clean and header:
        clean = _parse_cookie_header(header)
    record["cookies"] = clean
    # 有解析出的 Cookie 字典时以它为准重建规范头串，保证两字段一致
    record["cookie_header"] = _cookie_header_from_dict(clean) if clean else header
    return record


def _seal(accounts):
    """把账号列表封装为 schema 3 载荷并加密成落盘字节。"""
    return seal_payload({"schema": ACCOUNT_SCHEMA, "accounts": accounts})


def _read_state():
    """读取解密后的账号状态 → ``(source_schema, accounts)``。

    兼容三种历史形态：旧单账号 ``dict``、旧账号记录 ``list``（均视作 schema 2 / 全部 jm）、
    以及 schema 3 的 ``{"schema": 3, "accounts": [...]}``。文件不存在/损坏时返回 ``(3, [])``。
    读取时所有记录都会补齐 ``provider`` 字段（缺省 ``jm``）。
    """
    data = read_secure(account_path())
    if data is None:
        return ACCOUNT_SCHEMA, []
    # 旧版本只存单个账号（dict）：迁移成列表，并把它标记为当前账号
    if isinstance(data, dict) and not isinstance(data.get("accounts"), list):
        data = [dict(data, current=True)]
        source_schema = 2
    elif isinstance(data, list):
        source_schema = 2
    elif isinstance(data, dict) and isinstance(data.get("accounts"), list):
        try:
            source_schema = int(data.get("schema") or ACCOUNT_SCHEMA)
        except (TypeError, ValueError):
            source_schema = ACCOUNT_SCHEMA
        data = data.get("accounts")
    else:
        return ACCOUNT_SCHEMA, []
    accounts = []
    for record in data:
        if isinstance(record, dict):
            accounts.append(_normalize_record(record, "jm"))
    return source_schema, accounts


def _write_state(accounts):
    """加密写入 schema 3 载荷；没有任何记录时直接删掉文件，不在磁盘上留空壳。

    先写临时文件再原子替换：直接以 ``wb`` 覆盖会先截断文件，若此刻另一个
    线程正在读取（例如界面重建时读账号列表），就会读到空文件而误判为「没有
    已保存账号」。
    """
    records = [_normalize_record(record) for record in accounts if isinstance(record, dict)]
    if not records:
        _remove_file()
        return
    write_secure(account_path(), {"schema": ACCOUNT_SCHEMA, "accounts": records})


def _read_payload(provider=DEFAULT_PROVIDER):
    """指定来源的账号记录列表（默认 jm）；旧 list 兼容读取。"""
    key = _normalize_provider(provider)
    return [dict(record) for record in _read_state()[1] if record.get("provider") == key]


def _write_payload(records, provider=DEFAULT_PROVIDER):
    """按来源局部写回：保留其它来源的记录，仅替换该来源的记录集。"""
    key = _normalize_provider(provider)
    _schema, accounts = _read_state()
    others = [record for record in accounts if record.get("provider") != key]
    merged = others + [_normalize_record(record, key) for record in records]
    _write_state(merged)


def _remove_file():
    try:
        os.remove(account_path())
    except FileNotFoundError:
        pass


def _same_username(record, username):
    return (record.get("username") or "").strip() == username


# ---------------------------------------------------------------------------
# 禁漫账号（旧接口，默认 provider="jm"；保持旧签名与行为不变）
# ---------------------------------------------------------------------------

def load_accounts(provider=DEFAULT_PROVIDER):
    """指定来源的全部账号记录（默认禁漫，按加入顺序），供登录页列表展示。"""
    return _read_payload(provider)


def load_account(provider=DEFAULT_PROVIDER):
    """当前登录账号的记录；没有（或文件损坏）时返回 None。"""
    records = _read_payload(provider)
    for record in records:
        if record.get("current"):
            return record
    return None


def get_account(username, provider=DEFAULT_PROVIDER):
    """按用户名取一条已保存的账号记录；不存在时返回 None。"""
    username = (username or "").strip()
    for record in _read_payload(provider):
        if _same_username(record, username):
            return record
    return None


def save_account(data, provider=DEFAULT_PROVIDER):
    """把一个账号写入列表并标记为当前账号，同时同步运行时凭据。

    同名的旧记录就地替换（保持原有顺序），不存在则追加到末尾；
    只影响同一来源（默认禁漫）的 ``current`` 标记，不干扰其它来源的记录。
    """
    key = _normalize_provider(provider)
    username = (data.get("username") or "").strip()
    record = _normalize_record(data, key)
    record["username"] = username
    records = _read_payload(key)
    for item in records:
        item["current"] = False
    record["current"] = True
    for index, item in enumerate(records):
        if _same_username(item, username):
            records[index] = record
            break
    else:
        records.append(record)
    _write_payload(records, key)
    if key == DEFAULT_PROVIDER:
        set_credentials(username, record.get("password"))


def remove_account(username, provider=DEFAULT_PROVIDER):
    """清除指定账号：从列表中删掉它的全部凭证；账号不存在时返回 False。

    删掉的若正是当前账号，则同时清空运行时凭据。
    """
    key = _normalize_provider(provider)
    username = (username or "").strip()
    records = _read_payload(key)
    target = next((record for record in records if _same_username(record, username)), None)
    if target is None:
        return False
    remaining = [record for record in records if not _same_username(record, username)]
    _write_payload(remaining, key)
    if key == DEFAULT_PROVIDER and target.get("current"):
        set_credentials("", "")
    return True


def clear_all_accounts(provider=DEFAULT_PROVIDER):
    """清除指定来源的全部账号（默认禁漫；``provider=None`` 时清空所有来源）。

    只清理目标来源的记录，其它来源（如已登录的 Pixiv）原样保留；
    全部清空后账号文件会被删掉。
    """
    if provider is None:
        _remove_file()
        set_credentials("", "")
        return
    key = _normalize_provider(provider)
    _write_payload([], key)
    if key == DEFAULT_PROVIDER:
        set_credentials("", "")


def remove_current_account(provider=DEFAULT_PROVIDER):
    """退出指定来源的当前账号（默认禁漫）：只删当前记录，其它已保存账号原样保留。"""
    key = _normalize_provider(provider)
    records = _read_payload(key)
    remaining = [record for record in records if not record.get("current")]
    if len(remaining) != len(records):
        _write_payload(remaining, key)
    if key == DEFAULT_PROVIDER:
        set_credentials("", "")


# ---------------------------------------------------------------------------
# 通用来源记录（Pixiv 等：每个来源一条记录，Keystore/加密落盘）
# ---------------------------------------------------------------------------

def load_provider_record(provider):
    """读取来源记录（默认不含禁漫账号语义：禁漫走 load_account/load_accounts）。

    - ``pixiv`` 等来源：返回该来源保存的唯一记录副本（无则 ``None``）；
    - ``jm``：返回当前禁漫账号记录（便于统一读取接口）。
    """
    key = _normalize_provider(provider)
    records = _read_payload(key)
    if not records:
        return None
    if key == DEFAULT_PROVIDER:
        for record in records:
            if record.get("current"):
                return record
        return records[0]
    return records[0]


def save_provider_record(provider, data=None):
    """保存来源记录（加密落盘）并返回写入后的记录副本。

    调用方式：``save_provider_record("pixiv", {...})`` 或直接传带 ``provider`` 的记录 dict。
    非禁漫来源：同来源旧记录被整体替换（每个来源只保留一条，字段
    ``user_id/nickname/cookies/cookie_header/saved_at/last_ok_at`` 自动补齐，
    ``cookies`` 字典与 ``cookie_header`` 串互为补充）；``jm`` 则委托 ``save_account``
    按用户名保存并标记当前账号。
    """
    if isinstance(provider, dict) and data is None:
        data = dict(provider)
        provider = data.get("provider")
    key = _normalize_provider(provider)
    if not isinstance(data, dict):
        raise ValueError("来源记录格式不正确")
    if key == DEFAULT_PROVIDER:
        record = dict(data)
        record["provider"] = DEFAULT_PROVIDER
        save_account(record, provider=DEFAULT_PROVIDER)
        return load_account(DEFAULT_PROVIDER)
    record = _normalize_record(data, key)
    for field, default in (("user_id", ""), ("nickname", ""), ("cookie_header", "")):
        record[field] = str(record.get(field) or default)
    record = _normalize_provider_cookies(record)
    now = int(time.time())
    if not record.get("saved_at"):
        record["saved_at"] = now
    if record.get("last_ok_at") in (None, ""):
        record["last_ok_at"] = 0
    _write_payload([record], key)
    return dict(record)


def remove_provider_record(provider):
    """删除来源记录（全部该来源记录）；成功删除返回 True，本来就没有返回 False。"""
    key = _normalize_provider(provider)
    records = _read_payload(key)
    if not records:
        return False
    _write_payload([], key)
    if key == DEFAULT_PROVIDER:
        set_credentials("", "")
    return True


def set_credentials(username, password):
    _credentials["username"] = (username or "").strip()
    _credentials["password"] = password or ""


def get_credentials():
    """下载层登录用的 (账号, 密码)；未登录时均为空串。"""
    return _credentials["username"], _credentials["password"]


def is_logged_in():
    """是否已有可用的登录凭据（用于「必要时才用登录态」的判断）。"""
    username, password = get_credentials()
    return bool(username and password)