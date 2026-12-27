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
"""分层磁盘缓存（2026-12-27 第二轮真机反馈 #23 口径）。

- **内容/页缓存** [:class:`ContentCache`]：上限 1GB，保留 7 天（读取即续期），LRU 淘汰；
  用于详情预览原图、Pixiv 在线页、PDF 页缓存。R18 内容落独立 ``r18/`` 子目录
  （退出登录 / 切号时清空），全部位于应用内部私有目录（``filesDir/cache``）。
- **API JSON 缓存** [:class:`ApiCache`]：上限 64MB；按用途分桶 TTL（profile 60min、
  detail 30min、list/ranking/search 10min、bookmarks/following 5min）；按身份隔离
  （Cookie 只存 SHA-256 摘要，不落明文）；写操作 / 退出 / 切号按桶或整体失效。

目录根：Android 为 ``filesDir/cache``（``config_dir()`` 的父目录即 ``filesDir``），
桌面源码运行回退到项目根 ``cache/``。
"""

import hashlib
import json
import os
import shutil
import threading
import time
from collections import OrderedDict

# 内容/页缓存：1GB / 7 天
CONTENT_LIMIT_BYTES = 1024 * 1024 * 1024
CONTENT_TTL_SECONDS = 7 * 24 * 3600

# API JSON 缓存：64MB
API_LIMIT_BYTES = 64 * 1024 * 1024

# API 缓存分桶与 TTL（秒）
API_BUCKET_TTL = {
    "profile": 60 * 60,
    "detail": 30 * 60,
    "list": 10 * 60,
    "bookmarks": 5 * 60,
    "following": 5 * 60,
}


def private_cache_root():
    """应用内部私有缓存根目录（Android ``filesDir/cache``；桌面 ``app_dir/cache``）。"""
    from core import config as config_mod
    try:
        base = os.path.dirname(config_mod.config_dir())
    except Exception:
        base = config_mod.app_dir()
    root = os.path.join(base, "cache")
    try:
        os.makedirs(root, exist_ok=True)
    except OSError:
        pass
    return root


def _sha256(text):
    return hashlib.sha256(str(text).encode("utf-8")).hexdigest()


def _atomic_write(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = "%s.%d.tmp" % (path, os.getpid())
    with open(tmp, "wb") as handle:
        handle.write(data)
    os.replace(tmp, path)


def _dir_size(path):
    total = 0
    for current, _dirs, files in os.walk(path):
        for name in files:
            try:
                total += os.path.getsize(os.path.join(current, name))
            except OSError:
                pass
    return total


def _evict_oldest(root, limit_bytes):
    """在 ``root`` 下按 mtime（纳秒精度，同 tick 写入也能区分先后）从旧到新删除，直到不超上限。"""
    entries = []
    total = 0
    for current, _dirs, files in os.walk(root):
        for name in files:
            path = os.path.join(current, name)
            try:
                stat = os.stat(path)
            except OSError:
                continue
            stamp = getattr(stat, "st_mtime_ns", None) or int(stat.st_mtime * 1e9)
            entries.append((stamp, stat.st_size, path))
            total += stat.st_size
    if total <= limit_bytes:
        return
    entries.sort()
    for _stamp, size, path in entries:
        if total <= limit_bytes:
            break
        try:
            os.remove(path)
            total -= size
        except OSError:
            pass


class ContentCache(object):
    """内容/页缓存：LRU + TTL（读取即续期）；R18 独立子目录。"""

    def __init__(self, root=None, limit_bytes=CONTENT_LIMIT_BYTES, ttl=CONTENT_TTL_SECONDS, name="content"):
        self.root = root or os.path.join(private_cache_root(), name)
        self.limit_bytes = max(1, int(limit_bytes))
        self.ttl = max(1, int(ttl))
        self._lock = threading.RLock()

    def _path(self, key, r18=False):
        sub = "r18" if r18 else "items"
        return os.path.join(self.root, sub, _sha256(key)[:40] + ".bin")

    def get(self, key, r18=False):
        """命中返回字节；过期 / 不存在返回 ``None``。命中会刷新访问时间（LRU + TTL 续期）。"""
        path = self._path(key, r18)
        with self._lock:
            try:
                if not os.path.isfile(path):
                    return None
                now = time.time()
                if now - os.path.getmtime(path) > self.ttl:
                    try:
                        os.remove(path)
                    except OSError:
                        pass
                    return None
                with open(path, "rb") as handle:
                    data = handle.read()
                if not data:
                    return None
                try:
                    ns = time.time_ns()
                    os.utime(path, ns=(ns, ns))
                except (OSError, OverflowError, ValueError):
                    pass
                return data
            except OSError:
                return None

    def put(self, key, data, r18=False):
        """写入缓存（空数据忽略）并按上限 LRU 淘汰；返回是否写入成功。"""
        if not data:
            return False
        path = self._path(key, r18)
        with self._lock:
            try:
                _atomic_write(path, data)
                try:
                    ns = time.time_ns()
                    os.utime(path, ns=(ns, ns))
                except (OSError, OverflowError, ValueError):
                    pass
            except OSError:
                return False
            try:
                _evict_oldest(self.root, self.limit_bytes)
            except Exception:
                pass
            return True

    def clear(self, r18=None):
        """清空：``r18=None`` 清全部（含 R18）；``True`` 只清 R18；``False`` 只清普通。"""
        with self._lock:
            targets = []
            if r18 is None or r18 is False:
                targets.append(os.path.join(self.root, "items"))
            if r18 is None or r18 is True:
                targets.append(os.path.join(self.root, "r18"))
            for path in targets:
                shutil.rmtree(path, ignore_errors=True)

    def size_bytes(self):
        """当前缓存占用字节数（统计用）。"""
        return _dir_size(self.root)


class ApiCache(object):
    """API JSON 磁盘缓存：按身份 + 分桶隔离，上限 64MB，按 mtime 做 LRU 淘汰。"""

    def __init__(self, root=None, limit_bytes=API_LIMIT_BYTES, name="api"):
        self.root = root or os.path.join(private_cache_root(), name)
        self.limit_bytes = max(1, int(limit_bytes))
        self._lock = threading.RLock()
        # 进程内小热缓存：最多 128 条，失效/清空时整体丢弃
        self._mem = OrderedDict()
        self._mem_cap = 128

    @staticmethod
    def identity_tag(identity):
        """身份 → 目录名（Cookie 等凭据只取 SHA-256 摘要，不落明文）。"""
        text = str(identity or "").strip()
        if not text:
            return "anon"
        return _sha256(text)[:16]

    def _path(self, identity, bucket, key):
        return os.path.join(
            self.root, self.identity_tag(identity), str(bucket), _sha256(key)[:40] + ".json"
        )

    def get(self, identity, bucket, key):
        """返回 ``(payload, age_seconds)``；未命中返回 ``None``（命中会刷新 LRU 时间）。"""
        cache_key = (self.identity_tag(identity), str(bucket), str(key))
        now = time.time()
        with self._lock:
            cached = self._mem.get(cache_key)
            if cached is not None:
                self._mem.move_to_end(cache_key)
                payload, fetched_at = cached
                return payload, max(0.0, now - fetched_at)
        path = self._path(identity, bucket, key)
        try:
            if not os.path.isfile(path):
                return None
            with open(path, "r", encoding="utf-8") as handle:
                entry = json.load(handle)
            if not isinstance(entry, dict) or "d" not in entry:
                return None
            fetched_at = float(entry.get("t") or 0.0)
            payload = entry.get("d")
            try:
                ns = time.time_ns()
                os.utime(path, ns=(ns, ns))
            except (OSError, OverflowError, ValueError):
                pass
            with self._lock:
                self._mem[cache_key] = (payload, fetched_at)
                self._mem.move_to_end(cache_key)
                while len(self._mem) > self._mem_cap:
                    self._mem.popitem(last=False)
            return payload, max(0.0, now - fetched_at)
        except (OSError, ValueError):
            return None

    def put(self, identity, bucket, key, payload):
        """写入缓存（JSON 化失败则忽略）；按总大小 LRU 淘汰。"""
        now = time.time()
        path = self._path(identity, bucket, key)
        with self._lock:
            try:
                data = json.dumps({"t": now, "d": payload}, ensure_ascii=False).encode("utf-8")
                _atomic_write(path, data)
                try:
                    ns = time.time_ns()
                    os.utime(path, ns=(ns, ns))
                except (OSError, OverflowError, ValueError):
                    pass
            except (OSError, TypeError, ValueError):
                return False
            cache_key = (self.identity_tag(identity), str(bucket), str(key))
            self._mem[cache_key] = (payload, now)
            self._mem.move_to_end(cache_key)
            while len(self._mem) > self._mem_cap:
                self._mem.popitem(last=False)
            try:
                _evict_oldest(self.root, self.limit_bytes)
            except Exception:
                pass
            return True

    def invalidate(self, buckets, identity=None):
        """按分桶失效（``identity=None`` 表示全部身份）；桶名可为字符串或列表。"""
        if isinstance(buckets, str):
            buckets = [buckets]
        with self._lock:
            self._mem.clear()
            for bucket in buckets:
                name = str(bucket or "").strip()
                if not name:
                    continue
                try:
                    if identity is None:
                        for ident in os.listdir(self.root):
                            shutil.rmtree(os.path.join(self.root, ident, name), ignore_errors=True)
                    else:
                        shutil.rmtree(
                            os.path.join(self.root, self.identity_tag(identity), name),
                            ignore_errors=True,
                        )
                except OSError:
                    pass

    def clear(self):
        """清空全部 API 缓存（含进程内热缓存）。"""
        with self._lock:
            self._mem.clear()
            shutil.rmtree(self.root, ignore_errors=True)

    def size_bytes(self):
        return _dir_size(self.root)


_content_cache = None
_api_cache = None
_cache_lock = threading.Lock()


def content_cache():
    """全局内容/页缓存单例。"""
    global _content_cache
    with _cache_lock:
        if _content_cache is None:
            _content_cache = ContentCache()
        return _content_cache


def api_cache():
    """全局 API JSON 缓存单例。"""
    global _api_cache
    with _cache_lock:
        if _api_cache is None:
            _api_cache = ApiCache()
        return _api_cache
