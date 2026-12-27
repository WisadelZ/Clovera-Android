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
"""统一网络层：应用内代理与内容请求会话工厂。

设计约定（见调研方案 §7.2）：

- 仅作用于**内容请求**（Pixiv / 禁漫的 AJAX、图片、封面、下载）；WebView 登录、
  更新器、云同步、公告、邮件都保持直连，不走这里。
- 代理来自配置 ``network.proxy``（``enabled / type / host / port``）：
  ``http`` → ``http://host:port``；``socks5`` → ``socks5h://host:port``
  （``socks5h`` 让域名由代理端解析，避免本地 DNS 泄漏/污染）。
- 关闭代理时返回**显式直连**策略（空字符串覆盖），配合 ``trust_env = False``
  确保不会被系统代理或环境变量意外接管。
- 请求默认带桌面 Chrome UA（Pixiv 站点与 ``i.pximg.net`` 都要求）；
  图片请求另须带 ``Referer: https://www.pixiv.net/``（调用方通过 ``headers`` 传入）。
"""

import email.utils
import random
import socket
import struct
import threading
import time

import requests

# 桌面 Chrome UA：Pixiv 网页端与图片 CDN（i.pximg.net）都要求
CHROME_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)

# Pixiv 图片防盗链要求的 Referer
PIXIV_REFERER = "https://www.pixiv.net/"

# 统一请求头注入点：默认只放 UA，Referer / Accept 等由各 Provider 追加
DEFAULT_HEADERS = {"User-Agent": CHROME_UA}

# 默认超时（连接, 读取）；直接调 requests 时可传元组
DEFAULT_TIMEOUT = (10, 30)

# 显式直连策略：用空字符串覆盖，避免 requests 回退到系统/环境代理
DIRECT_PROXIES = {"http": "", "https": ""}

# 支持的代理协议
PROXY_TYPES = ("http", "socks5")


def proxy_settings(conf):
    """取 ``network.proxy`` 原样字典；缺失或类型异常时返回空字典（视作未启用）。"""
    network = (conf or {}).get("network") or {}
    proxy = network.get("proxy") or {}
    return proxy if isinstance(proxy, dict) else {}


def proxy_target(conf):
    """把启用的代理配置规范化为 ``(type, host, port)``。

    - 未启用返回 ``None``；
    - 配置非法（协议不支持 / 地址为空或带协议前缀、路径、凭据 / 端口越界）
      抛 ``ValueError``，由调用方（设置页校验、``proxy_test``）转成可读提示。
    """
    proxy = proxy_settings(conf)
    if not proxy.get("enabled"):
        return None
    kind = str(proxy.get("type") or "http").strip().lower()
    if kind not in PROXY_TYPES:
        raise ValueError("不支持的代理协议：%s" % kind)
    host = str(proxy.get("host") or "").strip()
    if not host or "://" in host or "/" in host or "@" in host or " " in host:
        raise ValueError("代理地址不合法：%s" % (host or "<空>"))
    try:
        port = int(proxy.get("port"))
    except (TypeError, ValueError):
        raise ValueError("代理端口必须是 1-65535 的整数")
    if not 1 <= port <= 65535:
        raise ValueError("代理端口必须是 1-65535 的整数")
    return kind, host, port


def proxy_url(conf):
    """当前生效的代理 URL；未启用返回 ``None``。"""
    target = proxy_target(conf)
    if target is None:
        return None
    kind, host, port = target
    if kind == "socks5":
        return "socks5h://%s:%d" % (host, port)
    return "http://%s:%d" % (host, port)


def proxy_for_requests(conf):
    """把配置映射成 requests 的 ``proxies`` 字典。

    启用时 ``{"http": url, "https": url}``；未启用返回显式直连策略
    :data:`DIRECT_PROXIES`（空字符串，请求直连且不受环境变量影响）。
    """
    url = proxy_url(conf)
    if not url:
        return dict(DIRECT_PROXIES)
    return {"http": url, "https": url}


class NetSession(requests.Session):
    """带默认超时的 requests.Session（调用方可按请求单独覆盖 timeout）。"""

    default_timeout = DEFAULT_TIMEOUT

    def request(self, method, url, **kwargs):
        kwargs.setdefault("timeout", self.default_timeout)
        return super().request(method, url, **kwargs)


def make_session(conf, headers=None, timeout=DEFAULT_TIMEOUT):
    """创建统一的内容请求会话。

    - ``trust_env = False``：忽略系统/环境代理与 ``.netrc``；
    - 按配置挂应用内代理（关闭时为显式直连）；
    - 默认头带 Chrome UA，``headers`` 追加/覆盖（如 Pixiv 的 Referer、Accept）。
    """
    session = NetSession()
    session.trust_env = False
    session.proxies.update(proxy_for_requests(conf))
    session.headers.update(DEFAULT_HEADERS)
    if headers:
        session.headers.update(headers)
    session.default_timeout = timeout or DEFAULT_TIMEOUT
    return session


# ---------------------------------------------------------------------------
# 错误分类（Provider 统一错误类型）
# ---------------------------------------------------------------------------

KIND_AUTH = "auth_required"            # 401 / 登录门禁
KIND_CHALLENGE = "challenge_required"  # 403/503 HTML 验证页（Cloudflare 等）
KIND_RATE_LIMITED = "rate_limited"     # 429
KIND_NOT_FOUND = "not_found"           # 404 / 内容不存在
KIND_NETWORK = "network"               # 5xx / 连接失败 / 超时
KIND_BAD_REQUEST = "bad_request"       # 400 请求参数/语义错误（不重试、不弹网络异常）
KIND_UNSUPPORTED = "unsupported"       # 能力未实现

# 403/503 响应体里出现这些特征时视为验证挑战页（Cloudflare 等）
_CHALLENGE_MARKERS = (
    "cloudflare", "cf-browser-verification", "cf_challenge", "cf-challenge",
    "challenge-platform", "__cf_chl", "just a moment", "attention required",
    "captcha", "verify you are human",
)

# 429 退避等待的上限（秒）
MAX_RETRY_AFTER = 30.0


class ProviderError(Exception):
    """Provider 层的统一错误。

    - ``kind``：上面 ``KIND_*`` 之一；
    - ``message``：可直接展示给用户的中文提示；
    - ``retry_after``：服务端建议的重试等待秒数（429/503 且带 Retry-After 时有值）；
    - ``status``：HTTP 状态码（连接/超时等无响应时为 None）。
    """

    def __init__(self, kind, message="", retry_after=None, status=None):
        super(ProviderError, self).__init__(message or kind)
        self.kind = kind
        self.message = message or ""
        self.retry_after = retry_after
        self.status = status

    def to_dict(self):
        return {
            "kind": self.kind,
            "message": self.message,
            "retry_after": self.retry_after,
            "status": self.status,
        }

    def __str__(self):
        return "%s: %s" % (self.kind, self.message) if self.message else str(self.kind)


def parse_retry_after(value):
    """解析 ``Retry-After``（秒数或 HTTP 日期）为秒数；无法解析返回 ``None``。"""
    if value is None:
        return None
    text = str(value).strip()
    if not text:
        return None
    try:
        return max(0.0, float(text))
    except ValueError:
        pass
    try:
        when = email.utils.parsedate_to_datetime(text)
    except (TypeError, ValueError):
        return None
    if when is None:
        return None
    try:
        return max(0.0, when.timestamp() - time.time())
    except (OverflowError, OSError, ValueError):
        return None


def _header(resp, name):
    try:
        return str(resp.headers.get(name, "") or "")
    except Exception:
        return ""


def _body_sample(resp, limit=4000):
    try:
        return (resp.text or "")[:limit]
    except Exception:
        return ""


def _is_challenge_response(resp):
    """403/503 是否为验证/门禁 HTML 页：HTML 类型、``cf-mitigated: challenge`` 或 CF 特征文本。"""
    if "challenge" in _header(resp, "cf-mitigated").lower():
        return True
    if "text/html" in _header(resp, "Content-Type").lower():
        return True
    body = _body_sample(resp).lower()
    return any(marker in body for marker in _CHALLENGE_MARKERS)


def classify_error(resp):
    """按状态码与响应内容把失败响应映射为 :class:`ProviderError`；2xx 返回 ``None``。

    - 401 → ``auth_required``
    - 403 / 503 且为 HTML（或 CF 特征）→ ``challenge_required``（不重试，交界面引导验证）
    - 403 非 HTML → ``challenge_required``（访问被拒同样按风控/门禁处理）
    - 429 → ``rate_limited``（带 Retry-After 时解析进 ``retry_after``）
    - 404 → ``not_found``
    - 400 → ``bad_request``（请求参数错误，不归网络、不重试）
    - 其他 5xx / 4xx → ``network``
    """
    status = int(getattr(resp, "status_code", 0) or 0)
    if 200 <= status < 300:
        return None
    try:
        retry_after = parse_retry_after(resp.headers.get("Retry-After"))
    except Exception:
        retry_after = None
    if status == 401:
        return ProviderError(KIND_AUTH, "需要登录（401）", status=status)
    if status in (403, 503):
        if _is_challenge_response(resp):
            return ProviderError(KIND_CHALLENGE, "需要完成验证（%d）" % status, status=status)
        if status == 403:
            return ProviderError(KIND_CHALLENGE, "访问被拒绝（403）", status=status)
        return ProviderError(KIND_NETWORK, "服务暂不可用（503）", retry_after=retry_after, status=status)
    if status == 429:
        return ProviderError(KIND_RATE_LIMITED, "请求过于频繁（429）", retry_after=retry_after, status=status)
    if status == 404:
        return ProviderError(KIND_NOT_FOUND, "内容不存在（404）", status=status)
    if status == 400:
        return ProviderError(KIND_BAD_REQUEST, "请求参数错误（400）", status=status)
    if status >= 500:
        return ProviderError(KIND_NETWORK, "服务端错误（%d）" % status, retry_after=retry_after, status=status)
    return ProviderError(KIND_NETWORK, "请求失败（%d）" % status, status=status)


# ---------------------------------------------------------------------------
# 每源限流与重试
# ---------------------------------------------------------------------------

# 每源限流/重试默认值（conf.providers[source].rate_limit 可覆盖；取值与 config 模板一致）
_RATE_DEFAULTS = {
    "jm": {"min_interval_ms": 0, "max_retries": 3, "base_delay_ms": 800, "max_delay_ms": 20000, "burst": 1},
    "pixiv": {"min_interval_ms": 200, "max_retries": 3, "base_delay_ms": 800, "max_delay_ms": 15000, "burst": 8},
}

# 全局图片并发上限（Pixiv 下载 / 详情预览 / 在线阅读共用）：多路并行时防瞬时尖峰触发 429。
GLOBAL_IMAGE_CONCURRENCY = 16
_image_gate = threading.BoundedSemaphore(GLOBAL_IMAGE_CONCURRENCY)


def image_gate():
    """全局图片并发闸（``with net.image_gate():``）：所有 Pixiv 图片请求共用，上限 16。"""
    return _image_gate


def rate_limit_conf(conf, source):
    """取某源生效的限流/重试参数（默认值 + 配置覆盖，做类型与边界钳制）。"""
    source = str(source or "jm")
    defaults = _RATE_DEFAULTS.get(source, _RATE_DEFAULTS["jm"])
    providers = (conf or {}).get("providers") or {}
    section = ((providers.get(source) or {}).get("rate_limit") or {}) if isinstance(providers, dict) else {}
    if not isinstance(section, dict):
        section = {}
    out = {}
    for key, fallback in defaults.items():
        try:
            value = int(section.get(key, fallback))
        except (TypeError, ValueError):
            value = fallback
        out[key] = max(0, value)
    if out["max_delay_ms"] <= 0:
        out["max_delay_ms"] = defaults["max_delay_ms"]
    if out["burst"] <= 0:
        out["burst"] = 1
    return out


class RateLimiter(object):
    """每源限流器（线程安全）：令牌桶，允许最多 ``burst`` 个突发请求，之后按 ``min_interval`` 匀速放行。

    ``burst=1`` 时与旧行为完全一致（严格间隔序列）；多线程并发时按预约时间片排队。
    """

    def __init__(self, min_interval_ms=0, burst=1):
        self.min_interval = max(0.0, float(min_interval_ms or 0) / 1000.0)
        self.burst = max(1, int(burst or 1))
        self._lock = threading.Lock()
        self._next_at = 0.0
        self._tokens = float(self.burst)
        self._last = 0.0

    def acquire(self, sleep_fn=time.sleep, monotonic_fn=time.monotonic):
        """阻塞到可以发请求为止；返回本次等待秒数。"""
        if self.min_interval <= 0:
            return 0.0
        with self._lock:
            now = monotonic_fn()
            if self._last <= 0.0:
                self._last = now
                self._tokens = float(self.burst)
            base = max(now, self._last)
            elapsed = base - self._last
            self._tokens = min(float(self.burst), self._tokens + elapsed / self.min_interval)
            self._last = base
            if self._tokens >= 1.0:
                self._tokens -= 1.0
                wait = 0.0
            else:
                need = 1.0 - self._tokens
                wait = need * self.min_interval
                self._last = base + wait
                self._tokens = 0.0
            self._next_at = self._last + self.min_interval
        if wait > 0:
            sleep_fn(wait)
        return wait

    def reset(self):
        with self._lock:
            self._next_at = 0.0
            self._last = 0.0
            self._tokens = float(self.burst)


_limiters_lock = threading.Lock()
_limiters = {}      # source -> RateLimiter


def get_limiter(conf, source):
    """取某源的限流器（按配置的 ``min_interval_ms`` / ``burst`` 复用，配置变了自动重建）。"""
    source = str(source or "jm")
    rate = rate_limit_conf(conf, source)
    interval = rate["min_interval_ms"]
    burst = rate["burst"]
    with _limiters_lock:
        limiter = _limiters.get(source)
        if limiter is None or int(round(limiter.min_interval * 1000)) != interval \
                or int(getattr(limiter, "burst", 1)) != burst:
            limiter = RateLimiter(interval, burst=burst)
            _limiters[source] = limiter
        return limiter


def reset_limiters():
    """清空限流器（代理/配置切换或测试时用）。"""
    with _limiters_lock:
        _limiters.clear()


def backoff_delay(attempt, rate, rng=None, retry_after=None):
    """计算第 ``attempt`` 次重试（从 0 起）的等待秒数。

    - ``retry_after`` 有值（429 的 Retry-After）时优先采用，并钳制到上限；
    - 否则指数退避 ``base * 2^attempt`` + 25% 以内抖动，上限取配置的 ``max_delay_ms``
      （再与 :data:`MAX_RETRY_AFTER` 取小）。
    """
    cap = max(0.0, min(float(rate["max_delay_ms"]), MAX_RETRY_AFTER * 1000.0) / 1000.0)
    if retry_after is not None:
        return max(0.0, min(float(retry_after), cap))
    base = max(0.0, float(rate["base_delay_ms"]) / 1000.0)
    delay = min(cap, base * (2 ** attempt))
    if rng is None:
        rng = random
    jitter = delay * 0.25 * rng.random()
    return min(cap, delay + jitter)


# 可自动重试的错误类型：429 与 5xx/连接/超时（400、401、403 挑战、404 一律不重试）
_RETRYABLE_KINDS = (KIND_RATE_LIMITED, KIND_NETWORK)

# 429 全局降速冷却：某源收到 429 后，所有线程/客户端的同源请求都先等到冷却结束；
# 连续 429 时冷却逐次翻倍（1s 起，上限 MAX_RETRY_AFTER），任意成功请求后清零连击。
_cooldown_lock = threading.Lock()
_cooldowns = {}          # source -> 单调时钟截止时刻
_cooldown_streaks = {}   # source -> 连续 429 次数

# 429 首次冷却基数（秒）
_RATE_LIMIT_BASE_COOLDOWN = 1.0


def _cooldown_remaining(source, monotonic_fn=time.monotonic):
    with _cooldown_lock:
        until = _cooldowns.get(source, 0.0)
    return max(0.0, until - monotonic_fn())


def note_rate_limited(source, retry_after=None, monotonic_fn=time.monotonic, sleep_fn=None):
    """记录一次 429：延长该源全局冷却并返回本次冷却秒数（不清零，只会往后推）。"""
    source = str(source or "jm")
    with _cooldown_lock:
        streak = int(_cooldown_streaks.get(source, 0)) + 1
        _cooldown_streaks[source] = streak
        delay = min(MAX_RETRY_AFTER, _RATE_LIMIT_BASE_COOLDOWN * (2 ** (streak - 1)))
        if retry_after is not None:
            try:
                delay = max(delay, min(float(retry_after), MAX_RETRY_AFTER))
            except (TypeError, ValueError):
                pass
        jitter = delay * 0.25 * random.random()
        wait = min(MAX_RETRY_AFTER, delay + jitter)
        until = monotonic_fn() + wait
        if until > _cooldowns.get(source, 0.0):
            _cooldowns[source] = until
        return wait


def note_success(source):
    """一次成功请求：清零该源的 429 连续计数（保留仍在生效的冷却截止时间）。"""
    with _cooldown_lock:
        _cooldown_streaks[str(source or "jm")] = 0


def reset_cooldowns():
    """清空 429 全局冷却（配置/代理切换或测试时用）。"""
    with _cooldown_lock:
        _cooldowns.clear()
        _cooldown_streaks.clear()


def request_with_retry(session, method, url, source="pixiv", conf=None,
                       limiter=None, sleep_fn=None, rng=None, max_retries=None, **kwargs):
    """带每源限流与重试的请求出口。

    - 每次尝试前先过限流器（``providers[source].rate_limit.min_interval_ms``），并等待 429 全局冷却；
    - 仅 429 与 5xx/连接/超时重试；429 优先 ``Retry-After``，否则指数退避 + 抖动，同时触发该源全局降速；
    - 最大重试数取 ``providers[source].rate_limit.max_retries``（默认 3 次），
      可用 ``max_retries`` 显式覆盖（如单页下载固定最多重试 2 次）；
    - 400 / 401 / 403-html / 404 不重试，立刻抛对应 :class:`ProviderError`；
    - 2xx 返回响应对象，重试耗尽抛最后的 :class:`ProviderError`。
    """
    rate = rate_limit_conf(conf, source)
    if max_retries is None:
        max_retries = rate["max_retries"]
    else:
        max_retries = max(0, int(max_retries))
    if limiter is None and conf is not None:
        limiter = get_limiter(conf, source)
    if sleep_fn is None:
        sleep_fn = time.sleep
    if rng is None:
        rng = random.Random()
    method_up = str(method or "GET").upper()
    last_error = None
    for attempt in range(max_retries + 1):
        remaining = _cooldown_remaining(source)
        if remaining > 0:
            sleep_fn(remaining)
        if limiter is not None:
            limiter.acquire(sleep_fn=sleep_fn)
        try:
            resp = session.request(method_up, url, **kwargs)
        except requests.RequestException as exc:
            last_error = ProviderError(KIND_NETWORK, "网络请求失败：%s" % exc)
            resp = None
        if resp is not None:
            err = classify_error(resp)
            if err is None:
                note_success(source)
                return resp
            last_error = err
            if err.kind not in _RETRYABLE_KINDS:
                raise err
            if err.kind == KIND_RATE_LIMITED:
                note_rate_limited(source, retry_after=err.retry_after)
        if attempt >= max_retries:
            break
        delay = backoff_delay(attempt, rate, rng=rng, retry_after=last_error.retry_after)
        if delay > 0:
            sleep_fn(delay)
    raise last_error


# ---------------------------------------------------------------------------
# 代理连通性测试
# ---------------------------------------------------------------------------

# proxy_test 默认超时（秒）
PROXY_TEST_TIMEOUT = 5.0

# SOCKS5 CONNECT 应答码 -> 可读原因
_SOCKS5_REPLY_REASONS = {
    1: "通用 SOCKS 服务器故障",
    2: "代理规则不允许连接",
    3: "网络不可达",
    4: "目标主机不可达",
    5: "目标连接被拒绝",
    6: "TTL 过期",
    7: "不支持的命令",
    8: "不支持的地址类型",
}


def _recv_exact(sock, size):
    data = b""
    while len(data) < size:
        chunk = sock.recv(size - len(data))
        if not chunk:
            raise OSError("连接被对端关闭")
        data += chunk
    return data


def _probe_http_proxy(host, port, timeout):
    """HTTP 代理：发一条轻量明文 GET（绝对 URI），读回状态行即算连通。"""
    with socket.create_connection((host, port), timeout=timeout) as sock:
        sock.settimeout(timeout)
        sock.sendall(
            b"GET http://www.pixiv.net/ HTTP/1.1\r\n"
            b"Host: www.pixiv.net\r\n"
            b"User-Agent: " + CHROME_UA.encode("ascii") + b"\r\n"
            b"Connection: close\r\n\r\n"
        )
        line = sock.makefile("rb").readline(1024)
        if not line:
            return False, "HTTP 代理未返回任何响应"
        head = line.decode("latin1", "replace").strip()
        parts = head.split(" ")
        if not head.startswith("HTTP/") or len(parts) < 2:
            return False, "代理响应异常（不是 HTTP 代理？）"
        return True, "HTTP 代理连通（HTTP %s）" % parts[1]


def _probe_socks5_proxy(host, port, timeout):
    """SOCKS5：无认证握手 + CONNECT 到 www.pixiv.net:443，区分握手/鉴权/连接失败原因。"""
    with socket.create_connection((host, port), timeout=timeout) as sock:
        sock.settimeout(timeout)
        sock.sendall(b"\x05\x01\x00")
        reply = _recv_exact(sock, 2)
        if reply[0] != 5:
            return False, "不是 SOCKS5 代理（握手版本不符）"
        if reply[1] != 0:
            return False, "SOCKS5 代理要求认证（本应用不支持带账号密码的代理）"
        target = b"www.pixiv.net"
        sock.sendall(b"\x05\x01\x00\x03" + bytes([len(target)]) + target + struct.pack(">H", 443))
        head = _recv_exact(sock, 4)
        if head[0] != 5 or head[1] != 0:
            reason = _SOCKS5_REPLY_REASONS.get(head[1], "错误码 %d" % head[1])
            return False, "SOCKS5 代理无法连接目标：%s" % reason
        return True, "SOCKS5 代理连通"


def proxy_test(conf, timeout=None):
    """测试当前代理配置的连通性。

    返回 ``{"ok": bool, "type": "http"|"socks5", "host": host, "port": port, "message": ...}``。
    本应用不支持带认证的代理，返回结果不含任何凭据；未启用或配置非法时 ``ok=False`` 并说明原因。
    """
    proxy = proxy_settings(conf)
    kind = str(proxy.get("type") or "http").strip().lower()
    host = str(proxy.get("host") or "").strip()
    port = proxy.get("port")
    try:
        target = proxy_target(conf)
    except ValueError as exc:
        return {"ok": False, "type": kind, "host": host, "port": port, "message": str(exc)}
    if target is None:
        return {"ok": False, "type": kind, "host": host, "port": port, "message": "代理未启用"}
    kind, host, port = target
    wait = float(timeout or PROXY_TEST_TIMEOUT)
    try:
        if kind == "socks5":
            ok, message = _probe_socks5_proxy(host, port, wait)
        else:
            ok, message = _probe_http_proxy(host, port, wait)
    except socket.timeout:
        ok, message = False, "连接代理超时"
    except ConnectionRefusedError:
        ok, message = False, "代理端口不可达（连接被拒绝）"
    except OSError as exc:
        ok, message = False, "连接代理失败：%s" % exc
    return {"ok": bool(ok), "type": kind, "host": host, "port": port, "message": message}
