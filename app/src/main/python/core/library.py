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
"""下载目录管理：扫描分组、搜索过滤、排序、系统打开、删除。

供资源管理器页使用。扫描只遍历下载目录的第一层：本子 PDF 与其图片文件夹
都直接位于该层下（由 ``dir_rule`` 决定）。v2.6.2 起，多章节本子「单独下载」时
会多出一层**总文件夹**（内含 ``cover.*`` / ``album.json`` 与各章产物），
扫描把它当作一个条目（可进入查看内部章节），内部的章节产物不在这一层展示。

过滤与排序都在扫描结果上做纯内存运算，不重新读盘；只有按作者 / 标签 /
本子 ID 搜索或按页数排序时才需要读元数据（由界面按需触发并缓存，
见 :func:`read_pdf_info`）。

安卓端改造（第 3 步）：
- ``os.startfile`` → :func:`core.platform_bridge.open_path`（Intent + FileProvider）；
- 删除一律**直接删掉**（v2.6.2 起不再有回收站），见 :func:`delete_paths`。

以「.」开头的条目（下载暂存目录、``.bookmark`` 书签目录等）在扫描时被跳过，
下载目录因此始终保持整洁。
"""

import os
import threading

from core import album_info, pdf_metadata, platform_bridge

PDF_SUFFIX = ".pdf"

# 搜索方式：名称按文件 / 文件夹名匹配，其余四种按元数据匹配
SEARCH_MODES = ("all", "name", "author", "tag", "id")
DEFAULT_SEARCH_MODE = "all"

# 需要读元数据的搜索方式（只有「名称」不需要）
_META_MODES = ("all", "author", "tag", "id")

# 排序字段与各自的默认方向（名称升序，其余降序更符合直觉）
SORT_KEYS = ("name", "time", "size", "pages")
DEFAULT_SORT_KEY = "name"
SORT_DESC_DEFAULT = {"name": False, "time": True, "size": True, "pages": True}

# 递归统计体积时最多往下走几层（总文件夹 → 章节文件夹 → 图片）
_SIZE_DEPTH = 3


def _folder_size(path, recursive=False):
    """统计文件夹内文件的大小合计。

    默认只看第一层（图片文件夹的图片都在第一层，递归统计大目录会明显变慢）；
    **总文件夹**（多章节本子的容器）里的产物分散在各章的子文件夹里，必须递归统计，
    否则体积会少算掉所有图片。
    """
    total = 0
    if recursive:
        root_depth = str(path).rstrip("\\/").count(os.sep)
        for current, _dirs, files in os.walk(path):
            if current.count(os.sep) - root_depth > _SIZE_DEPTH:
                continue
            for name in files:
                try:
                    total += os.path.getsize(os.path.join(current, name))
                except OSError:
                    continue
        return total
    try:
        with os.scandir(path) as children:
            for child in children:
                try:
                    if child.is_file():
                        total += child.stat().st_size
                except OSError:
                    continue
    except OSError:
        pass
    return total


def scan_library(base_dir):
    """扫描下载目录，把同名的 PDF 与图片文件夹归为同一本漫画。

    返回列表，每项形如 ``{"name": 名称, "pdf": PDF 绝对路径或空串,
    "folder": 图片文件夹绝对路径或空串, "bundle": 是否总文件夹,
    "has_pdf": 总文件夹里是否有 PDF, "has_folder": 总文件夹里是否有子文件夹,
    "size": 占用字节数, "mtime": 最近修改时间}``，按名称不区分大小写排序。

    以「.」开头的条目（下载暂存目录）不展示。
    """
    entries = {}
    if not os.path.isdir(base_dir):
        return []
    for item in os.scandir(base_dir):
        if item.name.startswith("."):
            continue                # 下载暂存目录等隐藏条目
        name = None
        bundle = False
        if item.is_dir():
            name = item.name
            bundle = os.path.isfile(os.path.join(item.path, album_info.BUNDLE_META_NAME))
        elif item.is_file() and item.name.lower().endswith(PDF_SUFFIX):
            name = item.name[: -len(PDF_SUFFIX)]
        if name is None:
            continue
        entry = entries.setdefault(
            name, {"name": name, "pdf": "", "folder": "", "bundle": False,
                   "has_pdf": False, "has_folder": False,
                   "size": 0, "mtime": 0.0, "source": album_info.DEFAULT_SOURCE})
        if item.is_dir():
            entry["folder"] = item.path
            entry["bundle"] = bundle
            if bundle:
                has_pdf, has_folder = album_info.bundle_content(item.path)
                entry["has_pdf"] = has_pdf
                entry["has_folder"] = has_folder
                entry["source"] = album_info.bundle_source(item.path)
            else:
                entry["source"] = album_info.read_image_folder_source(item.path)
            entry["size"] += _folder_size(item.path, recursive=bundle)
        else:
            entry["pdf"] = item.path
            entry["has_pdf"] = True
            # PDF 条目也要能正确判来源（此前默认 jm，Pixiv 产物在来源筛选下会被隐藏）
            try:
                meta = _cached_pdf_info(item.path) or {}
                src = str(meta.get("source") or "").strip().lower()
                if src:
                    entry["source"] = src
            except Exception:
                pass
            try:
                entry["size"] += item.stat().st_size
            except OSError:
                pass
        try:
            entry["mtime"] = max(entry["mtime"], item.stat().st_mtime)
        except OSError:
            pass
    return sorted(entries.values(), key=lambda entry: entry["name"].lower())


# 本地状态标记用：PDF 元数据按 (路径, mtime, size) 在内存中缓存，避免每次刷新都重读
_PDF_INFO_CACHE = {}
_PDF_INFO_LOCK = threading.Lock()


def _cached_pdf_info(pdf_path):
    try:
        stat = os.stat(pdf_path)
    except OSError:
        return None
    stamp = (stat.st_mtime_ns, stat.st_size)
    with _PDF_INFO_LOCK:
        cached = _PDF_INFO_CACHE.get(pdf_path)
        if cached and cached[0] == stamp:
            return cached[1]
    try:
        info = read_pdf_info(pdf_path)
    except Exception:
        info = None
    with _PDF_INFO_LOCK:
        _PDF_INFO_CACHE[pdf_path] = (stamp, info)
    return info


def _entry_source_id(entry):
    """一条扫描结果对应的 (source, album_id)；读不到时返回空串对。

    优先读总文件夹的 ``album.json``、图片文件夹标记（都是小文件）；
    只有拿不到 ID 且有 PDF 时才解析 PDF 元数据。
    """
    folder = entry.get("folder") or ""
    if folder:
        if entry.get("bundle") or album_info.is_bundle_folder(folder):
            meta = album_info.read_bundle_meta(folder) or {}
            album_id = str(meta.get("album_id") or "").strip()
            source = str(meta.get("source") or "").strip().lower() \
                or album_info.DEFAULT_SOURCE
            if album_id:
                return source, album_id
        else:
            album_id = album_info.read_image_folder_id(folder)
            if album_id:
                return album_info.read_image_folder_source(folder), album_id
    pdf = entry.get("pdf") or ""
    if pdf:
        info = _cached_pdf_info(pdf)
        album_id = str((info or {}).get("album_id") or "").strip()
        if album_id:
            source = str((info or {}).get("source") or "").strip().lower() \
                or album_info.DEFAULT_SOURCE
            return source, album_id
    return "", ""


def entry_r18(entry, info=None):
    """一条扫描结果是否 R18：总文件夹读 ``album.json``、有 PDF 读元数据（带缓存）。

    ``info`` 为已读到的 ``{info_key(entry): 元数据}``，给定时直接复用避免重复读盘；
    两处都取不到按 False（旧产物 / 禁漫恒为 False）。
    """
    info = info or {}
    folder = entry.get("folder") or ""
    if folder and (entry.get("bundle") or album_info.is_bundle_folder(folder)):
        meta = info.get(folder)
        if not (isinstance(meta, dict) and "r18" in meta):
            meta = album_info.read_bundle_meta(folder) or {}
        return bool(meta.get("r18"))
    pdf = entry.get("pdf") or ""
    if pdf:
        meta = info.get(pdf)
        if not isinstance(meta, dict):
            meta = _cached_pdf_info(pdf) or {}
        return bool(meta.get("r18"))
    return False


def downloaded_keys(base_dir):
    """下载目录里所有已下载作品的 ``source|id`` 键（实时扫描，不落盘索引）。"""
    keys = set()
    for entry in scan_library(base_dir):
        source, album_id = _entry_source_id(entry)
        if source and album_id:
            keys.add("%s|%s" % (source, album_id))
    return sorted(keys)


def mode_needs_metadata(mode):
    """该搜索方式是否需要元数据（不需要时界面省掉一次读盘）。"""
    return mode in _META_MODES


def info_key(entry):
    """一条扫描结果在元数据表里的键：优先 PDF，其次图片文件夹（总文件夹读 album.json）。"""
    return entry.get("pdf") or entry.get("folder") or ""


def read_pdf_info(pdf_path):
    """读取一个 PDF 里的漫画资料，供搜索与排序使用；读不到返回 None。

    返回 ``{"title", "author", "tags", "album_id", "pages", "source"}``，其中 pages 为
    int 或 None（旧版本生成的 PDF 没有元数据、文件损坏等都会走到 None）；
    ``source`` 缺省 ``jm``（旧 PDF 没有 ``source:`` 关键字时按禁漫识别）。
    """
    if not pdf_path:
        return None
    try:
        meta = pdf_metadata.read_metadata(pdf_path)
    except Exception:      # 读元数据只是锦上添花，任何异常都不应影响列表展示
        return None
    if not meta:
        return None
    pages = str(meta.get("pages") or "").strip()
    return {
        "title": meta.get("title") or "",
        "author": meta.get("author") or "",
        "tags": meta.get("tags") or "",
        "album_id": meta.get("album_id") or "",
        "pages": int(pages) if pages.isdigit() else None,
        "source": meta.get("source") or album_info.DEFAULT_SOURCE,
        "r18": bool(meta.get("r18")),
    }


def read_entry_info(entry):
    """读一条扫描结果的元数据：PDF 读 DocInfo；总文件夹读 album.json。"""
    pdf = entry.get("pdf") or ""
    if pdf:
        return read_pdf_info(pdf)
    folder = entry.get("folder") or ""
    if folder and (entry.get("bundle") or album_info.is_bundle_folder(folder)):
        return album_info.read_bundle_meta(folder)
    return None


def read_meta(path):
    """读一个 PDF / 总文件夹的漫画资料（资源管理器的元数据面板）；没有时返回 None。"""
    if os.path.isdir(path):
        return album_info.read_bundle_meta(path)
    return pdf_metadata.read_metadata(path)


def _matches(entry, text, mode, info):
    """判断一条扫描结果是否命中关键词；text 已转为小写。"""
    name = (entry.get("name") or "").casefold()
    if mode == "name":
        return text in name
    meta = (info or {}).get(info_key(entry)) or {}
    fields = {
        "title": (meta.get("title") or "").casefold(),
        "author": (meta.get("author") or "").casefold(),
        "tags": (meta.get("tags") or "").casefold(),
        "album_id": (meta.get("album_id") or "").casefold(),
        "source": (meta.get("source") or album_info.DEFAULT_SOURCE).casefold(),
    }
    if mode == "author":
        return text in fields["author"]
    if mode == "tag":
        return text in fields["tags"]
    if mode == "id":
        return text in fields["album_id"]
    # 全部：名称 + 元数据各项，任一命中即可
    return any(text in value for value in [name] + list(fields.values()))


def filter_entries(entries, keyword, mode=DEFAULT_SEARCH_MODE, info=None):
    """按关键词与搜索方式过滤扫描结果；info 为 ``{info_key(entry): 元数据}``。"""
    text = (keyword or "").strip().casefold()
    if not text:
        return list(entries)
    info = info or {}
    return [entry for entry in entries if _matches(entry, text, mode, info)]


def sort_entries(entries, key=DEFAULT_SORT_KEY, desc=None, info=None):
    """在内存里排序扫描结果；页数取不到（非 PDF / 无元数据）的排到末尾。

    ``desc`` 为 None 时按该字段的默认方向排（见 :data:`SORT_DESC_DEFAULT`）。
    """
    if key not in SORT_KEYS:
        key = DEFAULT_SORT_KEY
    if desc is None:
        desc = SORT_DESC_DEFAULT[key]
    if key == "name":
        return sorted(entries, key=lambda entry: entry["name"].casefold(), reverse=desc)
    if key in ("time", "size"):
        return sorted(entries, key=lambda entry: entry.get(key) or 0, reverse=desc)
    # 页数：先把取不到页数的挑出来，避免它们按 0 混进正常排序里
    info = info or {}

    def pages_of(entry):
        pages = ((info or {}).get(info_key(entry)) or {}).get("pages")
        return pages if isinstance(pages, int) else None

    known = sorted((e for e in entries if pages_of(e) is not None),
                   key=pages_of, reverse=desc)
    return known + [e for e in entries if pages_of(e) is None]


def open_path(path):
    """用系统默认方式打开文件或文件夹。"""
    if not platform_bridge.open_path(path):
        raise OSError("没有可用来打开该文件的应用")


def delete_paths(paths):
    """直接删除文件 / 文件夹（不再走回收站）。

    删除失败时抛出 OSError，由调用方提示用户。
    """
    failed = platform_bridge.delete_paths(paths)
    if failed:
        raise OSError("删除失败：%s" % ", ".join(failed))