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
"""Pixiv 登录态：Cookie 解析/规范化、登录态探针、登录提交/状态/退出（Task 3.2）。

设计依据：``开发文档/Pixiv接入与多源架构调研方案.md`` §3.6、§6.5、§11.3。

- Cookie 只作为凭据保存进 ``account.dat``（Keystore 加密，见 ``core.account``），
  不写日志、不出现在返回值或异常消息里；
- 登录态判据用固定作品的书签接口探针 ``/ajax/illust/{id}/bookmarkData``：
  匿名 401（``auth_required``）→ 未登录/已失效；200 → 登录有效；
- 真实登录 Cookie 需主人真机 WebView 登录后复核（探针路径与 ``/ajax/user/self``
  的用户信息字段均按调研方案预留，响应结构以真机抓包为准，解析保持容错）。
"""

import re
import time

from core import account as account_mod
from core.net import KIND_AUTH, ProviderError
from .client import PixivClient

PROVIDER = "pixiv"

# 登录态探针用的固定公开作品（与 Batch 2 详情/下载验证样例一致）
PROBE_ILLUST_ID = "153634872"

# 登出/失效后需要清掉的会话 Cookie 名（Pixiv 登录会话）
SESSION_COOKIE = "PHPSESSID"

_COOKIE_NAME_RE = re.compile(r"^[A-Za-z0-9_\-.]+$")
_COOKIE_PREFIX_RE = re.compile(r"^\s*cookie\s*:\s*", re.IGNORECASE)
# Set-Cookie 属性名（用户从浏览器复制多行 Cookie 时可能混入，按属性忽略而非当 Cookie）
_COOKIE_ATTRS = frozenset({
    "path", "domain", "expires", "max-age", "samesite", "secure", "httponly",
    "priority", "partitioned", "version", "comment",
})


# ---------------------------------------------------------------------------
# Cookie 串解析与规范化
# ---------------------------------------------------------------------------

def _clean_value(value):
    """Cookie 值去掉控制字符与分隔符（避免拼接请求头时注入换行/分号）。"""
    text = str(value if value is not None else "")
    return text.replace("\r", "").replace("\n", "").replace(";", "").strip()


def _header_from_dict(cookies):
    return "; ".join("%s=%s" % (name, value) for name, value in cookies.items())


def parse_cookie_header(raw):
    """把各种形态的 Cookie 串解析为 ``{name: value}``（保序，同名后者覆盖前者）。

    兼容：浏览器/WebView 复制的 ``a=b; c=d``、多行 ``name=value``、带 ``Cookie:`` 前缀、
    换行或分号分隔；也接受现成的 ``{name: value}`` 字典。非法名字丢弃，值去控制字符。
    """
    cookies = {}
    if isinstance(raw, dict):
        items = list(raw.items())
    else:
        text = str(raw or "").replace("\r", "\n")
        items = []
        for line in text.split("\n"):
            line = _COOKIE_PREFIX_RE.sub("", line).strip()
            if not line:
                continue
            for part in line.split(";"):
                part = part.strip()
                if not part or "=" not in part:
                    continue
                name, value = part.split("=", 1)
                items.append((name.strip(), value))
    for raw_name, raw_value in items:
        name = str(raw_name or "").strip()
        if not name or not _COOKIE_NAME_RE.match(name):
            continue
        if name.lower() in _COOKIE_ATTRS:
            continue
        value = _clean_value(raw_value).strip('"')
        if name in cookies:
            del cookies[name]
        cookies[name] = value
    return cookies


def normalize_cookie_header(raw):
    """Cookie 串/字典 → 规范请求头串（``a=b; c=d``）；无有效键值时返回空串。"""
    return _header_from_dict(parse_cookie_header(raw))


def cookie_header_from_record(record):
    """从 ``account.dat`` 的 Pixiv 记录取规范 Cookie 头串（优先 ``cookies`` 字典）。"""
    if not isinstance(record, dict):
        return ""
    cookies = record.get("cookies")
    if isinstance(cookies, dict) and cookies:
        parsed = parse_cookie_header(cookies)
        if parsed:
            return _header_from_dict(parsed)
    return normalize_cookie_header(record.get("cookie_header"))


def is_login_cookie(raw):
    """Cookie 是否带有登录会话（``PHPSESSID``）；仅作前置检查，是否有效需探针确认。"""
    return bool(parse_cookie_header(raw).get(SESSION_COOKIE))


# ---------------------------------------------------------------------------
# 运行时 Cookie 挂载
# ---------------------------------------------------------------------------

def _apply_provider_cookie(header):
    """把 Cookie 头串（空串=清除）挂到已注册的 Pixiv Provider，下次请求即生效。"""
    try:
        from core.providers import registry
        if registry.has(PROVIDER):
            registry.get(PROVIDER).set_cookie(header or "")
    except Exception:
        pass


# ---------------------------------------------------------------------------
# 登录态探针与用户信息
# ---------------------------------------------------------------------------

def probe_login(client, illust_id=PROBE_ILLUST_ID, lang="zh"):
    """确认客户端所带 Cookie 的登录态：``True``=有效，``False``=未登录/已失效。

    ``challenge_required`` / ``network`` / ``rate_limited`` 等其它错误原样抛出，
    交由界面走统一错误回退（不误判成「登录失效」）。
    """
    wid = str(illust_id or PROBE_ILLUST_ID).strip() or PROBE_ILLUST_ID
    try:
        payload = client.get(
            "/ajax/illust/%s/bookmarkData" % wid,
            params={"lang": lang},
            auth=True,
            error_kind=KIND_AUTH,
        )
    except ProviderError as exc:
        if exc.kind == KIND_AUTH:
            return False
        raise
    return isinstance(payload.get("body"), dict)


def fetch_self_user(client, lang="zh"):
    """尽量读取当前登录用户信息（``user_id`` / ``nickname``）；失败时返回空字段。

    用户信息只作展示摘要，取不到不影响登录态判定（真机抓包后可再校准字段）。
    """
    try:
        info = client.user_self(lang=lang)
    except Exception:
        return {"user_id": "", "nickname": ""}
    if not isinstance(info, dict):
        return {"user_id": "", "nickname": ""}
    return {
        "user_id": str(info.get("user_id") or ""),
        "nickname": str(info.get("nickname") or ""),
    }


def fetch_write_credentials(client, lang="zh"):
    """读取登录写操作凭据（``/ajax/user/self`` 的 CSRF token / 用户 ID）；失败返回空字段。

    只落加密账号记录并交给 Provider 挂到客户端内存，不回传界面、不写日志。
    """
    try:
        if hasattr(client, "write_credentials"):
            creds = client.write_credentials(lang=lang)
        else:
            payload = client.get("/ajax/user/self", params={"lang": lang}, auth=True)
            body = payload.get("body") if isinstance(payload.get("body"), dict) else payload
            user_data = body.get("userData") if isinstance(body.get("userData"), dict) else {}
            creds = {
                "csrf_token": str(payload.get("token") or body.get("token") or ""),
                "user_id": str(user_data.get("userId") or body.get("userId") or ""),
            }
    except Exception:
        return {"csrf_token": "", "user_id": ""}
    if not isinstance(creds, dict):
        return {"csrf_token": "", "user_id": ""}
    return {
        "csrf_token": str(creds.get("csrf_token") or ""),
        "user_id": str(creds.get("user_id") or ""),
    }


def fetch_self_bundle(client, lang="zh"):
    """一次 ``/ajax/user/self`` 取全登录摘要 + 写凭据；失败时退回旧的两步取法。"""
    if hasattr(client, "self_bundle"):
        try:
            data = client.self_bundle(lang=lang)
            if isinstance(data, dict):
                return {
                    "user_id": str(data.get("user_id") or ""),
                    "nickname": str(data.get("nickname") or ""),
                    "avatar": str(data.get("image") or ""),
                    "premium": bool(data.get("premium")),
                    "csrf_token": str(data.get("csrf_token") or ""),
                }
        except Exception:
            pass
    user = fetch_self_user(client, lang=lang)
    creds = fetch_write_credentials(client, lang=lang)
    return {
        "user_id": user.get("user_id") or creds.get("user_id") or "",
        "nickname": user.get("nickname") or "",
        "avatar": "",
        "premium": False,
        "csrf_token": creds.get("csrf_token") or "",
    }


def _verify_and_bundle(client, illust_id=PROBE_ILLUST_ID):
    """登录态校验与用户摘要并行：探针与 ``/ajax/user/self`` 同时发出，省掉一个串行 RTT。"""
    from core import executors
    pool = executors.pool("pixiv-api")
    f_probe = pool.submit(probe_login, client, illust_id)
    f_bundle = pool.submit(fetch_self_bundle, client)
    valid = f_probe.result()
    if not valid:
        return False, None
    try:
        bundle = f_bundle.result()
    except Exception:
        bundle = fetch_self_bundle(client)
    return True, bundle


def _make_client(conf, header, client_factory=None):
    maker = client_factory or PixivClient
    return maker(conf, header)


def _close_quietly(client):
    try:
        client.close()
    except Exception:
        pass


# ---------------------------------------------------------------------------
# 对外接口：登录提交 / 状态（刷新验证）/ 退出
# ---------------------------------------------------------------------------

def login_commit(cookie_header, conf=None, client_factory=None, illust_id=PROBE_ILLUST_ID):
    """提交 Cookie 串（WebView 登录或手动导入）：探针校验通过后加密写入账号记录。

    - Cookie 为空/无效：``ValueError``；
    - 无登录会话或探针判定未登录：``ProviderError(auth_required)``（不会写盘）；
    - 成功：写 ``account.dat``（``cookies`` + ``cookie_header`` + 用户摘要 + 时间戳），
      并立即把 Cookie 挂到 Pixiv Provider；返回 ``{logged_in, user_id, nickname, saved_at, last_ok_at}``。
    """
    cookies = parse_cookie_header(cookie_header)
    if not cookies:
        raise ValueError("Cookie 为空或格式不正确")
    header = _header_from_dict(cookies)
    if SESSION_COOKIE not in cookies:
        raise ProviderError(KIND_AUTH, "Cookie 中缺少 %s，请先在网页完成登录" % SESSION_COOKIE)
    client = _make_client(conf, header, client_factory)
    try:
        valid, bundle = _verify_and_bundle(client, illust_id=illust_id)
        if not valid:
            raise ProviderError(KIND_AUTH, "Cookie 无效或已过期，请重新登录后再试")
    finally:
        _close_quietly(client)
    now = int(time.time())
    record = {
        "user_id": bundle.get("user_id") or "",
        "nickname": bundle.get("nickname") or "",
        "avatar": bundle.get("avatar") or "",
        "premium": bool(bundle.get("premium")),
        "cookies": cookies,
        "cookie_header": header,
        "csrf_token": bundle.get("csrf_token") or "",
        "saved_at": now,
        "last_ok_at": now,
    }
    saved = account_mod.save_provider_record(PROVIDER, record) or record
    _apply_provider_cookie(header)
    return {
        "logged_in": True,
        "user_id": str(saved.get("user_id") or ""),
        "nickname": str(saved.get("nickname") or ""),
        "avatar": str(saved.get("avatar") or ""),
        "premium": bool(saved.get("premium")),
        "saved_at": int(saved.get("saved_at") or now),
        "last_ok_at": int(saved.get("last_ok_at") or now),
    }


def login_state(conf=None, verify=True, client_factory=None, illust_id=PROBE_ILLUST_ID):
    """读取并（默认）联网验证 Pixiv 登录态。

    ``verify=True`` 时用保存的 Cookie 打探针：有效则刷新 ``last_ok_at``（并尽量补用户摘要）、
    挂载 Cookie 到 Provider；判定失效则标记 ``expired=True``、清掉 Provider 的运行时 Cookie
    （保留账号记录，等用户重新登录覆盖）。其它错误（风控/网络）原样抛出走错误回退。
    """
    record = account_mod.load_provider_record(PROVIDER)
    header = cookie_header_from_record(record) if record else ""
    state = {
        "logged_in": False,
        "verified": False,
        "has_record": bool(record),
        "expired": False,
        "user_id": str((record or {}).get("user_id") or ""),
        "nickname": str((record or {}).get("nickname") or ""),
        "avatar": str((record or {}).get("avatar") or ""),
        "premium": bool((record or {}).get("premium")),
        "saved_at": int((record or {}).get("saved_at") or 0),
        "last_ok_at": int((record or {}).get("last_ok_at") or 0),
    }
    if not header:
        _apply_provider_cookie("")
        return state
    if not verify:
        _apply_provider_cookie(header)
        state["logged_in"] = True
        return state
    client = _make_client(conf, header, client_factory)
    try:
        valid, bundle = _verify_and_bundle(client, illust_id=illust_id)
        if not valid:
            _apply_provider_cookie("")
            state["expired"] = True
            return state
    finally:
        _close_quietly(client)
    now = int(time.time())
    updated = dict(record or {})
    updated["cookie_header"] = header
    if bundle.get("user_id"):
        updated["user_id"] = bundle["user_id"]
    if bundle.get("nickname"):
        updated["nickname"] = bundle["nickname"]
    if bundle.get("avatar"):
        updated["avatar"] = bundle["avatar"]
    updated["premium"] = bool(bundle.get("premium"))
    if bundle.get("csrf_token"):
        updated["csrf_token"] = bundle["csrf_token"]
    updated["last_ok_at"] = now
    try:
        saved = account_mod.save_provider_record(PROVIDER, updated) or updated
    except Exception:
        saved = updated
    _apply_provider_cookie(header)
    state.update({
        "logged_in": True,
        "verified": True,
        "user_id": str(saved.get("user_id") or state["user_id"]),
        "nickname": str(saved.get("nickname") or state["nickname"]),
        "avatar": str(saved.get("avatar") or state.get("avatar") or ""),
        "premium": bool(saved.get("premium")),
        "saved_at": int(saved.get("saved_at") or state["saved_at"]),
        "last_ok_at": int(saved.get("last_ok_at") or now),
    })
    return state


def logout():
    """退出 Pixiv：删除加密账号记录并清除 Provider 运行时 Cookie（不触碰 JM 账号）。"""
    had_record = False
    try:
        had_record = bool(account_mod.remove_provider_record(PROVIDER))
    except Exception:
        had_record = False
    _apply_provider_cookie("")
    return {"logged_out": True, "had_record": had_record}
