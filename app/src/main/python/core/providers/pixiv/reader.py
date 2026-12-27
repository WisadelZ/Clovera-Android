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
"""Pixiv 在线阅读与动图（ugoira）托管。

- :class:`PixivAlbum` 实现与 :class:`core.online_reader.OnlineAlbum` 相同的鸭子接口
  （``page_count / numbered_pages / kind / name / album_id / size / render / chapters``），
  阅读器无需区分来源即可逐页取图；尺寸来自 ``/pages``，取图默认 ``regular``（≤1200），
  可由 ``providers.pixiv.reading.quality`` 切 ``original``。
- 动图（ugoira）：取 ``/ajax/illust/{id}/ugoira_meta``，下载 ``originalSrc`` 压缩包到
  应用缓存目录（``<app_dir>/cache/ugoira/<作品ID>/``），按帧清单安全解压并建立索引；
  缓存按作品数上限（最近最少使用淘汰）管理，帧字节按需读取（不一次性全量回传）。
"""

import io
import json
import os
import re
import shutil
import threading
import time
import zipfile

from core import config as config_mod
from core import disk_cache
from core.net import KIND_NETWORK, KIND_NOT_FOUND, KIND_UNSUPPORTED, ProviderError
from core.providers.pixiv.client import (
    PixivClient,
    _tag_names,
    fetch_image_bytes,
)
from core.providers.pixiv.provider import reading_quality

# 动图缓存：最多保留最近使用的若干个作品（每个作品的 original 帧压包解压后通常在 10 MB 量级）
UGOIRA_CACHE_MAX = 3

# 帧文件名只允许安全的基础文件名（不含路径分隔符 / 盘符 / 穿越）
_SAFE_FRAME_RE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.\-]*$")

_ugoira_lock = threading.RLock()


# ---------------------------------------------------------------------------
# 在线阅读（静态插画/漫画；动图默认渲染首帧静态图）
# ---------------------------------------------------------------------------

class PixivAlbum(object):
    """Pixiv 作品在线阅读：按全局页号逐页取图（每页独立请求、线程安全）。"""

    kind = "images"
    numbered_pages = True
    source = "pixiv"
    media_type = "images"

    def __init__(self, conf, album_id):
        from core.online_reader import DEFAULT_PAGE_SIZE, OnlineAlbumError
        from core import executors
        self._conf = conf if conf is not None else config_mod.load_conf()
        wid = str(album_id or "").strip()
        if not wid:
            raise ValueError("作品 ID 为空")
        self.album_id = wid
        client = PixivClient(self._conf)
        # 详情与页面列表并行（均为独立 GET，可同时发出）
        pool = executors.pool("pixiv-api")
        f_detail = pool.submit(client.illust_detail, wid)
        f_pages = pool.submit(client.illust_pages, wid)
        detail = f_detail.result()
        pages = f_pages.result()
        self.name = str(detail.get("illustTitle") or detail.get("title") or "")
        self.illust_type = int(detail.get("illustType") or 0)
        self.is_animated = self.illust_type == 2
        # 是否 R18（安全模式用）：复用本次已取回的详情（xRestrict > 0），不额外联网
        self.is_r18 = int(detail.get("xRestrict") or 0) > 0
        page_count = int(detail.get("pageCount") or len(pages))
        if pages and len(pages) < page_count:
            page_count = len(pages)
        self.page_count = page_count if pages else 0
        if not self.page_count:
            raise OnlineAlbumError("这个作品没有可浏览的页面")
        self._pages = pages[:self.page_count]
        self._quality = reading_quality(self._conf)
        author = str(detail.get("userName") or "")
        self.meta = {
            "title": self.name,
            "author": author,
            "tags": ", ".join(_tag_names(detail.get("tags"))),
        }
        self._sizes = {}
        for index, page in enumerate(self._pages):
            width = int(page.get("width") or 0)
            height = int(page.get("height") or 0)
            if width > 0 and height > 0:
                self._sizes[index] = (width, height)
        self._default_size = DEFAULT_PAGE_SIZE
        self._lock = threading.Lock()

    def page_name(self, index):
        return self.name

    def chapters(self):
        """章节列表（纯本地，单章）。"""
        return [{
            "title": self.name,
            "start": 0,
            "pages": self.page_count,
            "photo_id": self.album_id,
            "index": 1,
        }]

    def size(self, index):
        """该页原始像素尺寸（来自 ``/pages``；未知时给占位尺寸）。"""
        try:
            idx = int(index)
        except (TypeError, ValueError):
            return self._default_size
        with self._lock:
            known = self._sizes.get(idx)
        if known:
            return known
        if 0 <= idx < len(self._pages):
            page = self._pages[idx]
            width = int(page.get("width") or 0)
            height = int(page.get("height") or 0)
            if width > 0 and height > 0:
                return width, height
        return self._default_size

    def render(self, index):
        """取该页图片字节（默认 regular、可切 original；带 UA + Referer + 代理，不带 Cookie）。"""
        from core.online_reader import OnlineAlbumError
        try:
            idx = int(index)
        except (TypeError, ValueError):
            raise OnlineAlbumError("页号超出范围")
        if not 0 <= idx < len(self._pages):
            raise OnlineAlbumError("页号超出范围")
        page = self._pages[idx]
        urls = page.get("urls") if isinstance(page.get("urls"), dict) else {}
        order = [self._quality] + [key for key in ("regular", "original", "small", "thumb_mini")
                                   if key != self._quality]
        url = ""
        for key in order:
            url = str(urls.get(key) or "").strip()
            if url:
                break
        if not url:
            raise ProviderError(KIND_NOT_FOUND, "该页没有可用的图片地址")
        # 在线页缓存：命中内容磁盘缓存（7 天、读取续期）直接返回；R18 落独立私有子目录
        cache = disk_cache.content_cache()
        cache_key = "online|pixiv|%s|%d|%s|%s" % (
            self.album_id, idx, str(self._quality or "regular"), url)
        cached = cache.get(cache_key, r18=bool(self.is_r18))
        if cached:
            data = cached
        else:
            data = fetch_image_bytes(self._conf, url)
            if not data:
                raise ProviderError(KIND_NETWORK, "图片响应为空")
            cache.put(cache_key, data, r18=bool(self.is_r18))
        # ``/pages`` 缺尺寸时，用实际图片补齐（Pillow 在 Chaquopy 依赖内）
        if idx not in self._sizes:
            try:
                from PIL import Image
                with Image.open(io.BytesIO(data)) as image:
                    width, height = image.size
                if width > 0 and height > 0:
                    with self._lock:
                        self._sizes[idx] = (int(width), int(height))
            except Exception:
                pass
        return data


# ---------------------------------------------------------------------------
# 动图（ugoira）：元数据、zip 缓存、安全解帧与按需取帧
# ---------------------------------------------------------------------------

def _need_id(value, label="动图 ID"):
    text = str(value if value is not None else "").strip()
    if not text:
        raise ValueError("%s为空" % label)
    if not text.isdigit():
        raise ValueError("%s不合法：%s" % (label, text))
    return text


def ugoira_cache_root():
    """普通动图缓存根目录（``<app_dir>/cache/ugoira``，应用数据目录下，不污染下载目录）。"""
    root = os.path.join(config_mod.app_dir(), "cache", "ugoira")
    os.makedirs(root, exist_ok=True)
    return root


def ugoira_r18_cache_root():
    """R18 动图缓存根目录：应用内部私有目录 ``filesDir/cache/r18/ugoira``，退出/切号清空。"""
    root = os.path.join(disk_cache.private_cache_root(), "r18", "ugoira")
    os.makedirs(root, exist_ok=True)
    return root


def ugoira_dir(album_id, r18=False):
    root = ugoira_r18_cache_root() if r18 else ugoira_cache_root()
    return os.path.join(root, _need_id(album_id))


def _find_ugoira_dir(album_id):
    """按 id 在普通与 R18 两个根目录里找已准备好的动图目录；找不到返回 ``None``。"""
    for r18 in (False, True):
        directory = ugoira_dir(album_id, r18)
        if _read_prepared(directory, album_id) is not None:
            return directory
    return None


def _check_frame_name(name):
    text = str(name or "").strip()
    if not text or not _SAFE_FRAME_RE.match(text) or ".." in text:
        raise ProviderError(KIND_NETWORK, "动图帧文件名不合法：%s" % text)
    return text


def _inside(base_real, target_path):
    """确认目标路径仍在基准目录内（防路径穿越）。"""
    real_target = os.path.realpath(target_path)
    try:
        return os.path.commonpath([base_real, real_target]) == base_real
    except ValueError:
        return False


def _touch(path):
    try:
        now = time.time()
        os.utime(path, (now, now))
    except OSError:
        pass


def _read_prepared(directory, album_id):
    """读已准备好的动图元数据；缓存不完整或帧缺失时返回 ``None``（触发重建）。"""
    meta_path = os.path.join(directory, "meta.json")
    if not os.path.isfile(meta_path):
        return None
    try:
        with open(meta_path, "r", encoding="utf-8") as handle:
            meta = json.load(handle)
    except (OSError, ValueError):
        return None
    if not isinstance(meta, dict) or str(meta.get("id") or "") != str(album_id):
        return None
    frames = meta.get("frames") if isinstance(meta.get("frames"), list) else []
    if not frames:
        return None
    frames_dir = os.path.realpath(os.path.join(directory, "frames"))
    for frame in frames:
        try:
            name = _check_frame_name(frame.get("file"))
        except ProviderError:
            return None
        path = os.path.join(frames_dir, name)
        if not _inside(frames_dir, path) or not os.path.isfile(path):
            return None
    return meta


def _evict(keep_id, max_items=None, root=None):
    """按最近使用（目录 mtime）淘汰超过上限的动图缓存目录。"""
    if max_items is None:
        max_items = UGOIRA_CACHE_MAX
    if root is None:
        root = ugoira_cache_root()
    keep = None
    entries = []
    try:
        names = os.listdir(root)
    except OSError:
        return
    for name in names:
        path = os.path.join(root, name)
        if not os.path.isdir(path):
            continue
        try:
            mtime = os.path.getmtime(path)
        except OSError:
            mtime = 0
        entries.append((mtime, name, path))
        if name == str(keep_id):
            keep = path
    if keep is not None:
        _touch(keep)
    entries.sort(reverse=True)
    keep_names = set()
    for _, name, _path in entries:
        if name == str(keep_id):
            keep_names.add(name)
    for _, name, path in entries:
        if name in keep_names:
            continue
        if len(keep_names) < max_items:
            keep_names.add(name)
            continue
        shutil.rmtree(path, ignore_errors=True)


def ugoira_clear_cache(album_id=None):
    """清动图缓存：传 ``album_id`` 只清该作品，否则清空全部（含 R18 私有目录）；返回清掉的目录数。"""
    with _ugoira_lock:
        roots = [ugoira_cache_root(), ugoira_r18_cache_root()]
        removed = 0
        if album_id is not None:
            for root in roots:
                target = os.path.join(root, _need_id(album_id))
                if os.path.isdir(target):
                    shutil.rmtree(target, ignore_errors=True)
                    removed += 1
            return removed
        for root in roots:
            try:
                names = os.listdir(root)
            except OSError:
                continue
            for name in names:
                path = os.path.join(root, name)
                if os.path.isdir(path):
                    shutil.rmtree(path, ignore_errors=True)
                    removed += 1
        return removed


def ugoira_prepare(conf, album_id):
    """准备动图缓存：校验 illustType=2、取元数据、下载 originalSrc zip、安全解帧并写索引。"""
    wid = _need_id(album_id)
    conf = conf if conf is not None else config_mod.load_conf()
    with _ugoira_lock:
        existing = _find_ugoira_dir(wid)
        if existing is not None:
            cached = _read_prepared(existing, wid)
            _touch(existing)
            _evict(wid, root=os.path.dirname(existing))
            return cached
        client = PixivClient(conf)
        detail = client.illust_detail(wid)
        illust_type = int(detail.get("illustType") or 0)
        if illust_type != 2:
            raise ProviderError(KIND_UNSUPPORTED, "该作品不是动图：%s" % wid)
        is_r18 = int(detail.get("xRestrict") or 0) > 0
        directory = ugoira_dir(wid, is_r18)
        cache_root = ugoira_r18_cache_root() if is_r18 else ugoira_cache_root()
        meta = client.ugoira_meta(wid)
        frames = []
        for row in (meta.get("frames") or []):
            name = _check_frame_name(row.get("file"))
            frames.append({"file": name, "delay": max(0, int(row.get("delay") or 0))})
        if not frames:
            raise ProviderError(KIND_NETWORK, "动图没有帧数据：%s" % wid)
        url = str(meta.get("original_src") or meta.get("src") or "").strip()
        if not url:
            raise ProviderError(KIND_NETWORK, "动图没有可下载的压缩包：%s" % wid)
        payload_bytes = fetch_image_bytes(conf, url)
        if os.path.isdir(directory):
            shutil.rmtree(directory, ignore_errors=True)
        frames_dir = os.path.join(directory, "frames")
        os.makedirs(frames_dir, exist_ok=True)
        frames_real = os.path.realpath(frames_dir)
        try:
            with zipfile.ZipFile(io.BytesIO(payload_bytes)) as archive:
                by_name = {}
                by_base = {}
                for info in archive.infolist():
                    if info.is_dir():
                        continue
                    by_name[info.filename] = info
                    base = os.path.basename(info.filename.replace("\\", "/"))
                    by_base.setdefault(base, info)
                for frame in frames:
                    name = frame["file"]
                    info = by_name.get(name) or by_base.get(name)
                    if info is None:
                        raise ProviderError(KIND_NETWORK, "动图压缩包缺少帧文件：%s" % name)
                    target = os.path.join(frames_real, name)
                    if not _inside(frames_real, target):
                        raise ProviderError(KIND_NETWORK, "动图帧路径不合法：%s" % name)
                    with archive.open(info) as source, open(target, "wb") as output:
                        shutil.copyfileobj(source, output, length=256 * 1024)
        except zipfile.BadZipFile:
            shutil.rmtree(directory, ignore_errors=True)
            raise ProviderError(KIND_NETWORK, "动图压缩包已损坏：%s" % wid)
        except ProviderError:
            shutil.rmtree(directory, ignore_errors=True)
            raise
        except Exception as exc:
            shutil.rmtree(directory, ignore_errors=True)
            raise ProviderError(KIND_NETWORK, "动图解帧失败：%s" % exc)
        payload = {
            "id": wid,
            "title": str(detail.get("illustTitle") or detail.get("title") or ""),
            "mime_type": str(meta.get("mime_type") or "image/jpeg"),
            "width": int(detail.get("width") or 0),
            "height": int(detail.get("height") or 0),
            "frames": frames,
            "frame_count": len(frames),
        }
        tmp_path = os.path.join(directory, "meta.json.tmp")
        meta_path = os.path.join(directory, "meta.json")
        with open(tmp_path, "w", encoding="utf-8") as handle:
            json.dump(payload, handle, ensure_ascii=False)
        os.replace(tmp_path, meta_path)
        _touch(directory)
        _evict(wid, root=cache_root)
        return payload


def ugoira_open(album_id, conf=None):
    """打开动图：返回帧清单与尺寸（首次调用会下载并解压缓存）。"""
    return ugoira_prepare(conf, album_id)


def ugoira_gif(album_id, conf=None):
    """把缓存中的原始帧按每帧延迟拼成动画 GIF（原图 zip/原帧保留不变）；返回字节供相册保存。"""
    import io
    from PIL import Image
    wid = _need_id(album_id)
    with _ugoira_lock:
        directory = _find_ugoira_dir(wid)
        if directory is None:
            meta = ugoira_prepare(conf, wid)
            directory = _find_ugoira_dir(wid) or ugoira_dir(wid)
        else:
            meta = _read_prepared(directory, wid)
            if meta is None:
                meta = ugoira_prepare(conf, wid)
                directory = _find_ugoira_dir(wid) or directory
        frames = meta.get("frames") or []
        frames_real = os.path.realpath(os.path.join(directory, "frames"))
        images = []
        durations = []
        for frame in frames:
            name = _check_frame_name(frame.get("file"))
            path = os.path.join(frames_real, name)
            if not _inside(frames_real, path) or not os.path.isfile(path):
                raise ProviderError(KIND_NOT_FOUND, "动图帧文件不存在：%s" % name)
            with Image.open(path) as img:
                images.append(img.convert("RGB"))
            durations.append(max(20, int(frame.get("delay") or 0)))
        if not images:
            raise ProviderError(KIND_NOT_FOUND, "动图没有可拼接的帧")
        buffer = io.BytesIO()
        images[0].save(
            buffer,
            format="GIF",
            save_all=True,
            append_images=images[1:],
            duration=durations,
            loop=0,
            disposal=2,
        )
        return {
            "data": buffer.getvalue(),
            "frame_count": len(images),
            "mime_type": "image/gif",
        }


def ugoira_frame(album_id, index, conf=None):
    """读取缓存中的某一帧字节 + 该帧延迟；未准备时抛错（先调 :func:`ugoira_open`）。"""
    wid = _need_id(album_id)
    with _ugoira_lock:
        directory = _find_ugoira_dir(wid)
        if directory is None:
            raise ProviderError(KIND_NOT_FOUND, "动图尚未加载，请先打开动图")
        meta = _read_prepared(directory, wid)
        if meta is None:
            raise ProviderError(KIND_NOT_FOUND, "动图尚未加载，请先打开动图")
        frames = meta.get("frames") or []
        try:
            idx = int(index)
        except (TypeError, ValueError):
            raise ValueError("动图帧号不合法")
        if not 0 <= idx < len(frames):
            raise ValueError("动图帧号超出范围")
        frame = frames[idx]
        name = _check_frame_name(frame.get("file"))
        frames_real = os.path.realpath(os.path.join(directory, "frames"))
        path = os.path.join(frames_real, name)
        if not _inside(frames_real, path) or not os.path.isfile(path):
            raise ProviderError(KIND_NOT_FOUND, "动图帧文件不存在：%s" % name)
        with open(path, "rb") as handle:
            data = handle.read()
        _touch(directory)
        return {
            "index": idx,
            "file": name,
            "delay": int(frame.get("delay") or 0),
            "mime_type": str(meta.get("mime_type") or "image/jpeg"),
            "frame_count": len(frames),
            "data": data,
        }
