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
"""本地收藏层：tag 收藏（含本地收藏夹）与浏览历史。

官方没有 tag 收藏接口，因此 tag 收藏（以及它的收藏夹）完全存在本地；浏览历史同理。
两者都写进配置目录下的**同一个加密文件**（``collection.dat``，与 conf.yml /
account.dat 同级），加密方式复用 :mod:`core.account`（安卓优先 Keystore、桌面退回
内置密钥），磁盘上不出现任何明文。

约定：

- **不按账号隔离**：所有账号共用这一个文件；退出登录、切换账号都不影响它，
  只有卸载应用才会随应用数据一起消失。
- 解密后的结构：

  .. code-block:: json

     {
       "version": 1,
       "tag_folders": [{"id": "1", "name": "", "default": true, "created": 0}],
       "tags": [{"name": "巨乳", "folder_id": "1", "created": 0, "updated": 0}],
       "history": [{"id": "1462837", "name": "...", "author": "...", "created": 0}],
       "later": [{"id": "1462837", "name": "...", "author": "...",
                  "cover_url": "", "kind": "manga", "source": "jm", "created": 0}],
       "progress": [{"source": "jm", "kind": "manga", "id": "1462837",
                     "name": "...", "author": "...", "cover_url": "",
                     "page": 0, "total": 20, "percent": 0.0,
                     "finished": false, "online": true, "local_path": "",
                     "updated": 0}]
     }

- ``tags`` 与 ``history`` 都**按时间倒序**存（最新在最前）；超上限时从尾部
  （最早的一条）开始丢，即「覆盖最早的」。
- ``later``（待读/稍后看）按 ``(source, id)`` 去重，重复加入提到最前，上限
  :data:`LATER_LIMIT` 条；``progress``（继续阅读）按 ``(source, kind, id)`` 定位，
  漫画记页码/总页数、小说记百分比，读完的条目在列表接口排到末尾。
"""

import functools
import json
import os
import threading
import time

from core import account as secure
from core.config import config_dir

COLLECTION_FILENAME = "collection.dat"
COLLECTION_VERSION = 1
# 来源缺省值：旧 collection.dat 没有 source 字段时按禁漫识别
DEFAULT_SOURCE = "jm"


def _norm_source(source):
    return str(source or "").strip().lower() or DEFAULT_SOURCE

# 「全部」筛选项的 id（与收藏列表页的 FOLDER_ALL 一致）
FOLDER_ALL = "0"
# 标签收藏完整页的来源筛选项：全部来源（空串也视作全部）
TAG_SOURCE_ALL = "all"
# 首次使用自动建好的默认收藏夹
DEFAULT_FOLDER_ID = "1"
DEFAULT_FOLDER_NAME = "默认收藏夹"

# 上限与分页（界面按这些常量展示）
TAG_LIMIT = 100             # tag 收藏上限，超出覆盖最早的
HISTORY_LIMIT = 360         # 浏览历史上限
TAG_PREVIEW = 8             # 账号页 tag 收藏预览条数
HISTORY_PREVIEW = 9         # 账号页浏览历史预览条数
TAG_PAGE_SIZE = 10          # tag 收藏完整页每页条数
HISTORY_PAGE_SIZE = 18      # 浏览历史完整页每页条数
LATER_LIMIT = 200           # 待读上限（Task 2.17 主人裁决④），超出丢最早
LATER_PREVIEW = 4           # 账号页待读折叠菜单展开前 4 条（2×2 网格）
CONTINUE_PREVIEW = 4        # 账号页继续阅读折叠菜单展开前 4 条（2×2 网格）

# 所有对外函数都串行执行：本文件的操作都是「读整个文件 → 改 → 写回」，两个调用
# 并发时后写的会覆盖前写的（丢更新），甚至撞在同一个临时文件上而报文件不存在。
_LOCK = threading.RLock()


def _serialized(func):
    """给对外函数加同一把可重入锁（内部互相调用也不会自锁）。"""
    @functools.wraps(func)
    def wrapper(*args, **kwargs):
        with _LOCK:
            return func(*args, **kwargs)
    return wrapper


def collection_path():
    """本地收藏文件路径：config/ 目录下（与 conf.yml / account.dat 同级）。"""
    return os.path.join(config_dir(), COLLECTION_FILENAME)


def _now():
    return int(time.time())


def _empty():
    return {
        "version": COLLECTION_VERSION,
        "tag_folders": [],
        "tags": [],
        "history": [],
        "later": [],
        "progress": [],
    }


def _norm_kind(kind):
    """阅读进度类别：小说固定 ``novel``，其余漫画阅读器一律归 ``manga``。"""
    return "novel" if str(kind or "").strip().lower() == "novel" else "manga"


def _normalize(data):
    """把读到的内容整理成结构完整的字典，逐字段丢弃非法行。"""
    data = data if isinstance(data, dict) else {}
    out = _empty()

    folders = []
    seen_folders = set()
    for row in data.get("tag_folders") or []:
        if not isinstance(row, dict):
            continue
        folder_id = str(row.get("id") or "").strip()
        if not folder_id or folder_id in seen_folders:
            continue
        seen_folders.add(folder_id)
        folders.append({
            "id": folder_id,
            "name": str(row.get("name") or ""),
            "default": bool(row.get("default")),
            "created": int(row.get("created") or 0),
        })
    out["tag_folders"] = folders

    tags = []
    seen_tags = set()
    for row in data.get("tags") or []:
        if not isinstance(row, dict):
            continue
        name = str(row.get("name") or "").strip()
        source = _norm_source(row.get("source"))
        key = (source, name)
        if not name or key in seen_tags:
            continue
        seen_tags.add(key)
        tags.append({
            "name": name,
            "folder_id": str(row.get("folder_id") or DEFAULT_FOLDER_ID),
            "created": int(row.get("created") or 0),
            "updated": int(row.get("updated") or 0),
            "source": source,
        })
    out["tags"] = tags[:TAG_LIMIT]

    history = []
    seen_albums = set()
    for row in data.get("history") or []:
        if not isinstance(row, dict):
            continue
        album_id = str(row.get("id") or "").strip()
        source = _norm_source(row.get("source"))
        key = (source, album_id)
        if not album_id or key in seen_albums:
            continue
        seen_albums.add(key)
        history.append({
            "id": album_id,
            "name": str(row.get("name") or ""),
            "author": str(row.get("author") or ""),
            "created": int(row.get("created") or 0),
            "source": source,
            "cover_url": str(row.get("cover_url") or ""),
            "kind": str(row.get("kind") or ""),
            "r18": bool(row.get("r18")),
        })
    out["history"] = history[:HISTORY_LIMIT]

    later = []
    seen_later = set()
    for row in data.get("later") or []:
        if not isinstance(row, dict):
            continue
        album_id = str(row.get("id") or "").strip()
        source = _norm_source(row.get("source"))
        key = (source, album_id)
        if not album_id or key in seen_later:
            continue
        seen_later.add(key)
        later.append({
            "id": album_id,
            "name": str(row.get("name") or ""),
            "author": str(row.get("author") or ""),
            "cover_url": str(row.get("cover_url") or ""),
            "kind": str(row.get("kind") or ""),
            "source": source,
            "created": int(row.get("created") or 0),
            "r18": bool(row.get("r18")),
        })
    out["later"] = later[:LATER_LIMIT]

    progress = []
    seen_progress = set()
    for row in data.get("progress") or []:
        if not isinstance(row, dict):
            continue
        album_id = str(row.get("id") or "").strip()
        source = _norm_source(row.get("source"))
        kind = _norm_kind(row.get("kind"))
        key = (source, kind, album_id)
        if not album_id or key in seen_progress:
            continue
        seen_progress.add(key)
        progress.append({
            "source": source,
            "kind": kind,
            "id": album_id,
            "name": str(row.get("name") or ""),
            "author": str(row.get("author") or ""),
            "cover_url": str(row.get("cover_url") or ""),
            "page": max(0, int(row.get("page") or 0)),
            "total": max(0, int(row.get("total") or 0)),
            "percent": _clamp_percent(row.get("percent")),
            "finished": bool(row.get("finished")),
            "online": bool(row.get("online", True)),
            "local_path": str(row.get("local_path") or ""),
            "updated": int(row.get("updated") or 0),
            "r18": bool(row.get("r18")),
        })
    out["progress"] = progress
    return out


def _clamp_percent(value):
    try:
        number = float(value or 0)
    except (TypeError, ValueError):
        number = 0.0
    if number < 0.0:
        return 0.0
    if number > 1.0:
        return 1.0
    return number


def _ensure_default_folder(data):
    """确保默认收藏夹存在（首次使用时建一个）；返回是否有改动。"""
    if data["tag_folders"]:
        return False
    data["tag_folders"] = [{
        "id": DEFAULT_FOLDER_ID,
        "name": DEFAULT_FOLDER_NAME,
        "default": True,
        "created": _now(),
    }]
    return True


def _load():
    """读取并整理本地收藏；文件不存在时给一份空结构（并落默认收藏夹）。"""
    out = _normalize(secure.read_secure(collection_path()))
    if _ensure_default_folder(out):
        _save(out)
    return out


def _save(data):
    secure.write_secure(collection_path(), data)


def _next_folder_id(data):
    """分配一个没用过的收藏夹 id（从 "1" 起递增，不复用已删的）。"""
    used = {folder["id"] for folder in data["tag_folders"]}
    index = 1
    while str(index) in used:
        index += 1
    return str(index)


# ---------------------------------------------------------------------------
# 收藏夹
# ---------------------------------------------------------------------------

@_serialized
def folders():
    """全部 tag 收藏夹（含默认收藏夹）。"""
    return list(_load()["tag_folders"])


@_serialized
def create_folder(name):
    """新建 tag 收藏夹；同名直接复用已有的，返回该收藏夹。"""
    name = str(name or "").strip()
    if not name:
        raise ValueError("收藏夹名称不能为空")
    data = _load()
    for folder in data["tag_folders"]:
        if folder["name"] == name:
            return folder
    folder = {"id": _next_folder_id(data), "name": name, "default": False,
              "created": _now()}
    data["tag_folders"].append(folder)
    _save(data)
    return folder


# ---------------------------------------------------------------------------
# tag 收藏
# ---------------------------------------------------------------------------

def _folder_names(data):
    return {folder["id"]: folder["name"] for folder in data["tag_folders"]}


def _tag_json(data, tag):
    return {
        "name": tag["name"],
        "folder_id": tag["folder_id"],
        "folder_name": _folder_names(data).get(tag["folder_id"], ""),
        "source": tag.get("source") or DEFAULT_SOURCE,
        # 收藏时间（秒）：完整页「收藏于 yyyy-MM-dd」副信息用
        "created": int(tag.get("created") or 0),
    }


def _resolve_folder(data, folder_id):
    folder_id = str(folder_id or DEFAULT_FOLDER_ID)
    if folder_id not in {folder["id"] for folder in data["tag_folders"]}:
        return DEFAULT_FOLDER_ID
    return folder_id


@_serialized
def add_tag(name, folder_id=DEFAULT_FOLDER_ID, source=DEFAULT_SOURCE):
    """收藏一个 tag（重复收藏即更新所属收藏夹并提到最前）。

    去重键为 ``(source, name)``：禁漫与 Pixiv 的同名标签互不覆盖；
    超出 :data:`TAG_LIMIT` 时从尾部丢掉最早的一条（覆盖最早的）。
    """
    name = str(name or "").strip()
    if not name:
        raise ValueError("标签为空")
    source = _norm_source(source)
    data = _load()
    _ensure_default_folder(data)
    folder_id = _resolve_folder(data, folder_id)
    now = _now()
    data["tags"] = [tag for tag in data["tags"]
                    if not (tag["name"] == name and tag.get("source", DEFAULT_SOURCE) == source)]
    data["tags"].insert(0, {"name": name, "folder_id": folder_id,
                            "created": now, "updated": now, "source": source})
    del data["tags"][TAG_LIMIT:]
    _save(data)
    return True


@_serialized
def remove_tag(name, source=DEFAULT_SOURCE):
    """取消收藏一个 tag（按来源定位）；原本就不存在时返回 False。"""
    name = str(name or "")
    source = _norm_source(source)
    data = _load()
    remaining = [tag for tag in data["tags"]
                 if not (tag["name"] == name and tag.get("source", DEFAULT_SOURCE) == source)]
    if len(remaining) == len(data["tags"]):
        return False
    data["tags"] = remaining
    _save(data)
    return True


@_serialized
def move_tag(name, folder_id, source=DEFAULT_SOURCE):
    """把一个 tag 移到指定收藏夹（按来源定位）；收藏夹不存在时落到默认收藏夹。"""
    name = str(name or "")
    source = _norm_source(source)
    data = _load()
    folder_id = _resolve_folder(data, folder_id)
    changed = False
    for tag in data["tags"]:
        if tag["name"] == name and tag.get("source", DEFAULT_SOURCE) == source:
            tag["folder_id"] = folder_id
            tag["updated"] = _now()
            changed = True
    if changed:
        _save(data)
    return changed


@_serialized
def tag_preview(limit=TAG_PREVIEW):
    """账号页预览：最前面的若干条（默认 :data:`TAG_PREVIEW` 条）。"""
    data = _load()
    return [_tag_json(data, tag) for tag in data["tags"][:max(0, int(limit))]]


@_serialized
def tag_page(page=1, folder_id=FOLDER_ALL, source=TAG_SOURCE_ALL):
    """tag 收藏完整页的一页（可按收藏夹与来源过滤），附全部收藏夹供界面选择。"""
    data = _load()
    folder_id = str(folder_id or FOLDER_ALL)
    source = str(source or "").strip().lower()
    items = data["tags"]
    if folder_id != FOLDER_ALL:
        items = [tag for tag in items if tag["folder_id"] == folder_id]
    if source and source != TAG_SOURCE_ALL:
        wanted = _norm_source(source)
        items = [tag for tag in items
                 if (tag.get("source") or DEFAULT_SOURCE) == wanted]
    total = len(items)
    page = max(1, int(page))
    start = (page - 1) * TAG_PAGE_SIZE
    return {
        "items": [_tag_json(data, tag) for tag in items[start:start + TAG_PAGE_SIZE]],
        "total": total,
        "page": page,
        "page_size": TAG_PAGE_SIZE,
        "folders": list(data["tag_folders"]),
    }


# ---------------------------------------------------------------------------
# 浏览历史（只记本子）
# ---------------------------------------------------------------------------

@_serialized
def history_add(album_id, name="", author="", source=DEFAULT_SOURCE, cover_url="", kind="",
                r18=None):
    """记录一次本子浏览：同 ``(source, id)`` 已存在就更新信息并提到最前，超出上限丢最早的。

    ``cover_url`` / ``kind`` 可选：Task 2.17 起详情页顺手带上，供待读/继续阅读列表复用元数据。
    ``r18`` 为 None 时保留旧记录的值（旧调用方不会把 True 冲成 False）。
    """
    album_id = str(album_id or "").strip()
    if not album_id:
        return False
    source = _norm_source(source)
    data = _load()
    previous = next((row for row in data["history"]
                     if row["id"] == album_id
                     and row.get("source", DEFAULT_SOURCE) == source), None)
    name = str(name or "").strip() or (previous or {}).get("name", "")
    author = str(author or "").strip() or (previous or {}).get("author", "")
    cover_url = str(cover_url or "").strip() or (previous or {}).get("cover_url", "")
    kind = str(kind or "").strip() or (previous or {}).get("kind", "")
    row_r18 = (bool(r18) if r18 is not None
               else bool((previous or {}).get("r18", False)))
    data["history"] = [row for row in data["history"]
                       if not (row["id"] == album_id
                               and row.get("source", DEFAULT_SOURCE) == source)]
    data["history"].insert(0, {"id": album_id, "name": name, "author": author,
                               "created": _now(), "source": source,
                               "cover_url": cover_url, "kind": kind, "r18": row_r18})
    del data["history"][HISTORY_LIMIT:]
    _save(data)
    return True


@_serialized
def history_preview(limit=HISTORY_PREVIEW):
    """账号页预览：最近浏览的若干本（默认 :data:`HISTORY_PREVIEW` 本）。"""
    data = _load()
    return list(data["history"][:max(0, int(limit))])


@_serialized
def history_keys():
    """全部浏览历史的 ``source|id`` 键（本地状态标记「已读」用）。"""
    data = _load()
    return ["%s|%s" % (row.get("source", DEFAULT_SOURCE), row["id"])
            for row in data["history"] if row.get("id")]


@_serialized
def history_page(page=1, keyword="", source=""):
    """浏览历史完整页的一页；关键词按本子 ID / 名称 / 作者匹配，可按来源筛选（空=全部）。"""
    data = _load()
    keyword = str(keyword or "").strip().lower()
    source = str(source or "").strip().lower()
    items = data["history"]
    if source:
        items = [row for row in items
                 if row.get("source", DEFAULT_SOURCE) == _norm_source(source)]
    if keyword:
        items = [row for row in items
                 if keyword in row["name"].lower()
                 or keyword in row["author"].lower()
                 or keyword in row["id"]]
    total = len(items)
    page = max(1, int(page))
    start = (page - 1) * HISTORY_PAGE_SIZE
    return {
        "items": items[start:start + HISTORY_PAGE_SIZE],
        "total": total,
        "page": page,
        "page_size": HISTORY_PAGE_SIZE,
    }


# ---------------------------------------------------------------------------
# 待读 / 稍后看（Task 2.17 主人裁决③④⑤；本地存储，按 (source, id) 去重，上限 200）
# ---------------------------------------------------------------------------

@_serialized
def later_add(album_id, name="", author="", cover_url="", kind="", source=DEFAULT_SOURCE,
              r18=None):
    """加入待读：重复加入提到最前并补全元数据，超出 :data:`LATER_LIMIT` 丢最早的。

    ``r18`` 为 None 时保留旧记录的值（旧调用方不会把 True 冲成 False）。
    """
    album_id = str(album_id or "").strip()
    if not album_id:
        return False
    source = _norm_source(source)
    data = _load()
    previous = next((row for row in data["later"]
                     if row["id"] == album_id
                     and row.get("source", DEFAULT_SOURCE) == source), None)
    name = str(name or "").strip() or (previous or {}).get("name", "")
    author = str(author or "").strip() or (previous or {}).get("author", "")
    cover_url = str(cover_url or "").strip() or (previous or {}).get("cover_url", "")
    kind = str(kind or "").strip() or (previous or {}).get("kind", "")
    row_r18 = (bool(r18) if r18 is not None
               else bool((previous or {}).get("r18", False)))
    data["later"] = [row for row in data["later"]
                     if not (row["id"] == album_id
                             and row.get("source", DEFAULT_SOURCE) == source)]
    data["later"].insert(0, {"id": album_id, "name": name, "author": author,
                             "cover_url": cover_url, "kind": kind,
                             "source": source, "created": _now(), "r18": row_r18})
    del data["later"][LATER_LIMIT:]
    _save(data)
    return True


@_serialized
def later_remove(album_id, source=DEFAULT_SOURCE):
    """移出待读（按来源定位）；原本就不存在时返回 False。"""
    album_id = str(album_id or "").strip()
    if not album_id:
        return False
    source = _norm_source(source)
    data = _load()
    remaining = [row for row in data["later"]
                 if not (row["id"] == album_id
                         and row.get("source", DEFAULT_SOURCE) == source)]
    if len(remaining) == len(data["later"]):
        return False
    data["later"] = remaining
    _save(data)
    return True


@_serialized
def later_keys():
    """全部待读条目的 ``source|id`` 键（详情页双态按钮判定用）。"""
    data = _load()
    return ["%s|%s" % (row.get("source", DEFAULT_SOURCE), row["id"])
            for row in data["later"] if row.get("id")]


@_serialized
def later_list(limit=0):
    """待读列表（最新在前）；``limit>0`` 时只取前若干条（账号页预览 4 条）。"""
    data = _load()
    rows = list(data["later"])
    if int(limit) > 0:
        rows = rows[:int(limit)]
    return rows


# ---------------------------------------------------------------------------
# 阅读进度 / 继续阅读（Task 2.17 主人裁决⑥⑦）
#
# 漫画阅读器按 source|albumId 记页码（0 起）/ 总页数；小说阅读器记百分比（0..1）。
# 读完口径：漫画读到末页 / 小说达到 100%（显示四舍五入为 100%，即 >= 0.995）；
# 一旦标为已读完就不再回退，列表里排到末尾保留展示。
# ---------------------------------------------------------------------------

def _progress_done(kind, page, total, percent):
    if _norm_kind(kind) == "novel":
        return float(percent or 0.0) >= 0.995
    return int(total or 0) > 0 and int(page or 0) >= int(total) - 1


def _find_meta(data, source, album_id):
    """从待读 / 历史里取已有元数据（标题 / 作者 / 封面 / 类型），找不到返回空字典。"""
    for row in data.get("later") or []:
        if row.get("id") == album_id and row.get("source", DEFAULT_SOURCE) == source:
            return row
    for row in data.get("history") or []:
        if row.get("id") == album_id and row.get("source", DEFAULT_SOURCE) == source:
            return row
    return {}


@_serialized
def progress_save(source, kind, album_id, page=-1, total=-1, percent=-1.0,
                  name="", author="", cover_url="", online=True, local_path="",
                  r18=None):
    """写入 / 更新一条阅读进度（按 ``(source, kind, id)`` 定位）。

    ``page``/``total``/``percent`` 传负数表示保留原值；返回保存后的行（失败返回 None）。
    ``r18`` 为 None 时保留旧记录 / 待读 / 历史里的值（旧调用方不会把 True 冲成 False）。
    """
    album_id = str(album_id or "").strip()
    if not album_id:
        return None
    source = _norm_source(source)
    kind = _norm_kind(kind)
    data = _load()
    key = (source, kind, album_id)
    previous = next((row for row in data["progress"]
                     if (row["source"], _norm_kind(row["kind"]), row["id"]) == key), None)
    meta = _find_meta(data, source, album_id)

    row_page = int(previous["page"] if previous else 0)
    row_total = int(previous["total"] if previous else 0)
    row_percent = float(previous["percent"] if previous else 0.0)
    if int(page) >= 0:
        row_page = int(page)
    if int(total) >= 0:
        row_total = int(total)
    if float(percent) >= 0:
        row_percent = _clamp_percent(percent)
    if row_total > 0:
        row_page = min(row_page, row_total - 1)
    row_page = max(0, row_page)

    row_name = (str(name or "").strip()
                or (previous or {}).get("name", "")
                or meta.get("name", ""))
    row_author = (str(author or "").strip()
                  or (previous or {}).get("author", "")
                  or meta.get("author", ""))
    row_cover = (str(cover_url or "").strip()
                 or (previous or {}).get("cover_url", "")
                 or meta.get("cover_url", ""))
    row_local = (str(local_path or "").strip()
                 or (previous or {}).get("local_path", ""))
    row_r18 = (bool(r18) if r18 is not None
               else bool((previous or {}).get("r18", False) or meta.get("r18", False)))
    finished = bool((previous or {}).get("finished")) or _progress_done(
        kind, row_page, row_total, row_percent)
    row = {
        "source": source,
        "kind": kind,
        "id": album_id,
        "name": row_name,
        "author": row_author,
        "cover_url": row_cover,
        "page": row_page,
        "total": max(0, row_total),
        "percent": _clamp_percent(row_percent),
        "finished": finished,
        "online": bool(online) if local_path in (None, "") else False,
        "local_path": row_local,
        "updated": int(time.time() * 1000),
        "r18": row_r18,
    }
    data["progress"] = [r for r in data["progress"]
                        if (r["source"], _norm_kind(r["kind"]), r["id"]) != key]
    data["progress"].insert(0, row)
    _save(data)
    return row


@_serialized
def progress_remove(source, kind, album_id):
    """移除一条阅读进度（继续阅读里的移除按钮）；原本不存在返回 False。"""
    album_id = str(album_id or "").strip()
    if not album_id:
        return False
    source = _norm_source(source)
    kind = _norm_kind(kind)
    data = _load()
    remaining = [row for row in data["progress"]
                 if (row["source"], _norm_kind(row["kind"]), row["id"])
                 != (source, kind, album_id)]
    if len(remaining) == len(data["progress"]):
        return False
    data["progress"] = remaining
    _save(data)
    return True


@_serialized
def progress_list(limit=0):
    """继续阅读列表：未读完在前、已读完在末尾，两组内按最近阅读时间倒序。"""
    data = _load()
    rows = sorted(data["progress"],
                  key=lambda row: (1 if row.get("finished") else 0,
                                   -int(row.get("updated") or 0)))
    if int(limit) > 0:
        rows = rows[:int(limit)]
    return rows


# ---------------------------------------------------------------------------
# 导出 / 导入（设置页；导出为可移植的明文 JSON，导入整体覆盖）
# ---------------------------------------------------------------------------

@_serialized
def export_text():
    """把本地收藏导出成 JSON 文本（明文，便于跨安装迁移 / 备份）。"""
    return json.dumps(_load(), ensure_ascii=False, indent=2)


@_serialized
def import_text(text):
    """从 JSON 文本导入本地收藏，整体覆盖现有内容。"""
    if not (text or "").strip():
        raise ValueError("导入内容为空")
    try:
        data = json.loads(text)
    except ValueError:
        raise ValueError("不是有效的本地数据文件")
    if not isinstance(data, dict):
        raise ValueError("不是有效的本地数据文件")
    out = _normalize(data)
    _ensure_default_folder(out)
    _save(out)
    return True


# ---------------------------------------------------------------------------
# 云同步（与网站账号配合）
#
# 云端结构与本地结构的差异：
#   · 收藏夹：本地用自增 id，云端以**名字**为键（名字本地唯一，跨设备也稳定）；
#   · 收藏标签：本地用 folder_id，云端用 folder_name；
#   · 浏览记录：本地 id 即本子 ID，云端同样用本子 ID 作键。
# 两边都用「秒级时间戳」表示时间，合并时取更新的那条。
# ---------------------------------------------------------------------------

def _read_state():
    """返回 ``(data, corrupted)``。

    · 文件不存在 → 空结构（含默认收藏夹），``corrupted=False``；
    · 文件存在但解不开（换机 / 换安装 / 内容损坏）→ ``corrupted=True``，
      此时调用方应禁止一切本地操作，避免把损坏状态当成「空数据」覆盖掉。
    """
    path = collection_path()
    try:
        with open(path, "rb") as f:
            raw = f.read()
    except OSError:
        data = _empty()
        _ensure_default_folder(data)
        return data, False
    payload = secure.open_payload(raw)
    if payload is None:
        return _empty(), True
    data = _normalize(payload)
    _ensure_default_folder(data)
    return data, False


def _counts(data):
    return {"folders": len(data["tag_folders"]),
            "tags": len(data["tags"]),
            "history": len(data["history"])}


def _canon_local(data):
    """本地数据的规范化指纹（判断一次操作后是否真的发生变化）。"""
    return (
        tuple(sorted((f["name"], bool(f.get("default"))) for f in data["tag_folders"])),
        tuple(sorted((t["name"], t["folder_id"], t["updated"], t.get("source", DEFAULT_SOURCE))
                     for t in data["tags"])),
        tuple(sorted((h["id"], h["name"], h["author"], h["created"],
                      h.get("source", DEFAULT_SOURCE)) for h in data["history"])),
    )


def _to_cloud(data):
    """本地结构 → 云端结构（收藏夹 id 换成名字）。

    云端服务端不识别 ``source`` 字段，因此只同步禁漫（``jm``）的标签与历史，
    非禁漫条目只在本地保存，不会因为同步而被覆盖或丢失。
    """
    names = {f["id"]: f["name"] for f in data["tag_folders"]}
    default_name = next((f["name"] for f in data["tag_folders"] if f.get("default")),
                        DEFAULT_FOLDER_NAME)
    return {
        "folders": [{"name": f["name"], "is_default": bool(f.get("default")),
                     "created": int(f["created"] or 0), "updated": int(f["created"] or 0)}
                    for f in data["tag_folders"]],
        "tags": [{"name": t["name"],
                  "folder_name": names.get(t["folder_id"], default_name),
                  "created": int(t["created"] or 0), "updated": int(t["updated"] or 0)}
                 for t in data["tags"]
                 if t.get("source", DEFAULT_SOURCE) == DEFAULT_SOURCE],
        "history": [{"album_id": h["id"], "name": h["name"], "author": h["author"],
                     "created": int(h["created"] or 0)} for h in data["history"]
                    if h.get("source", DEFAULT_SOURCE) == DEFAULT_SOURCE],
    }


def _normalize_cloud(cloud):
    """把云端返回的数据整理成规范结构（逐字段丢弃非法行、按时间倒序、截断上限）。"""
    cloud = cloud if isinstance(cloud, dict) else {}

    folders = []
    seen_folders = set()
    for row in cloud.get("folders") or []:
        if not isinstance(row, dict):
            continue
        name = str(row.get("name") or "").strip()
        if not name or name in seen_folders:
            continue
        seen_folders.add(name)
        folders.append({"name": name, "is_default": bool(row.get("is_default")),
                        "created": int(row.get("created") or 0),
                        "updated": int(row.get("updated") or 0)})

    tags = []
    seen_tags = set()
    for row in cloud.get("tags") or []:
        if not isinstance(row, dict):
            continue
        name = str(row.get("name") or "").strip()
        if not name or name in seen_tags:
            continue
        seen_tags.add(name)
        tags.append({"name": name, "folder_name": str(row.get("folder_name") or "").strip(),
                     "created": int(row.get("created") or 0),
                     "updated": int(row.get("updated") or 0)})

    history = []
    seen_albums = set()
    for row in cloud.get("history") or []:
        if not isinstance(row, dict):
            continue
        album_id = str(row.get("album_id") or "").strip()
        if not album_id or album_id in seen_albums:
            continue
        seen_albums.add(album_id)
        history.append({"album_id": album_id, "name": str(row.get("name") or ""),
                        "author": str(row.get("author") or ""),
                        "created": int(row.get("created") or 0)})

    tags.sort(key=lambda t: t["updated"], reverse=True)
    history.sort(key=lambda h: h["created"], reverse=True)
    return {"folders": folders, "tags": tags[:TAG_LIMIT], "history": history[:HISTORY_LIMIT]}


def _merge_cloud(base, incoming):
    """把 incoming 合并进 base（同键取时间更新的那条；收藏夹取已存在的）。"""
    folders = {f["name"]: f for f in base["folders"]}
    for f in incoming["folders"]:
        folders.setdefault(f["name"], f)
    tags = {t["name"]: t for t in base["tags"]}
    for t in incoming["tags"]:
        cur = tags.get(t["name"])
        if cur is None or t["updated"] > cur["updated"]:
            tags[t["name"]] = t
    history = {h["album_id"]: h for h in base["history"]}
    for h in incoming["history"]:
        cur = history.get(h["album_id"])
        if cur is None or h["created"] > cur["created"]:
            history[h["album_id"]] = h
    return {"folders": list(folders.values()), "tags": list(tags.values()),
            "history": list(history.values())}


def _cloud_to_local(cloud):
    """云端结构 → 本地结构（收藏夹名 → 本地自增 id），并补齐默认收藏夹。"""
    names = []
    default_name = None
    for f in cloud["folders"]:
        name = f["name"]
        if name in names:
            continue
        names.append(name)
        if f.get("is_default") and default_name is None:
            default_name = name
    if not names:
        names = [DEFAULT_FOLDER_NAME]
    if default_name is None:
        default_name = names[0]
    id_of = {name: str(index + 1) for index, name in enumerate(names)}

    out = _empty()
    out["tag_folders"] = [{"id": id_of[name], "name": name,
                           "default": (name == default_name), "created": _now()}
                          for name in names]
    out["tags"] = []
    for t in cloud["tags"]:
        folder_id = id_of.get(t["folder_name"], id_of[default_name])
        out["tags"].append({"name": t["name"], "folder_id": folder_id,
                            "created": t["created"], "updated": t["updated"],
                            "source": DEFAULT_SOURCE})
    out["history"] = [{"id": h["album_id"], "name": h["name"], "author": h["author"],
                       "created": h["created"], "source": DEFAULT_SOURCE}
                      for h in cloud["history"]]
    out["tags"].sort(key=lambda t: t["updated"], reverse=True)
    out["history"].sort(key=lambda h: h["created"], reverse=True)
    return _normalize(out)


@_serialized
def snapshot():
    """同步用：返回本地全部数据（云端结构）+ 数量；本地损坏时 ``corrupted=True``。"""
    data, corrupted = _read_state()
    if corrupted:
        return {"corrupted": True, "folders": [], "tags": [], "history": [],
                "counts": {"folders": 0, "tags": 0, "history": 0}}
    cloud = _to_cloud(data)
    return {"corrupted": False, "folders": cloud["folders"], "tags": cloud["tags"],
            "history": cloud["history"], "counts": _counts(data)}


@_serialized
def apply_cloud(mode, cloud):
    """把云端数据合并 / 覆盖到本地。

    ``mode`` 为 ``"merge"``（合并，同键取更新的）或 ``"overwrite"``（整体覆盖）。
    返回 ``{"changed": bool, "counts": {...}}``；本地损坏时抛异常（禁止本地操作）。
    """
    data, corrupted = _read_state()
    if corrupted:
        raise ValueError("本地数据已损坏，已禁止本地操作")
    incoming = _normalize_cloud(cloud)
    before = _canon_local(data)
    # 云端只认识禁漫数据：本次同步只处理 jm 条目，本地非 jm（Pixiv 等）原样保留
    keep_tags = [t for t in data["tags"] if t.get("source", DEFAULT_SOURCE) != DEFAULT_SOURCE]
    keep_history = [h for h in data["history"]
                    if h.get("source", DEFAULT_SOURCE) != DEFAULT_SOURCE]
    # 待读 / 阅读进度是纯本地字段，云同步不认识也不改动：合并后原样保留
    keep_later = list(data["later"])
    keep_progress = list(data["progress"])
    local_jm = dict(data)
    local_jm["tags"] = [t for t in data["tags"]
                        if t.get("source", DEFAULT_SOURCE) == DEFAULT_SOURCE]
    local_jm["history"] = [h for h in data["history"]
                           if h.get("source", DEFAULT_SOURCE) == DEFAULT_SOURCE]
    if str(mode or "").strip().lower() == "overwrite":
        merged = incoming
    else:
        merged = _merge_cloud(_to_cloud(local_jm), incoming)
    out = _cloud_to_local(merged)
    out["tags"] = sorted(out["tags"] + keep_tags, key=lambda t: t["updated"], reverse=True)
    out["history"] = sorted(out["history"] + keep_history,
                            key=lambda h: h["created"], reverse=True)
    out["later"] = keep_later
    out["progress"] = keep_progress
    out = _normalize(out)
    _ensure_default_folder(out)
    _save(out)
    return {"changed": before != _canon_local(out), "counts": _counts(out)}


@_serialized
def clear_local():
    """清除本地的浏览记录与标签收藏（收藏夹一并重置为默认收藏夹）。"""
    data, corrupted = _read_state()
    if corrupted:
        raise ValueError("本地数据已损坏，已禁止本地操作")
    before = _canon_local(data)
    cleared = _counts(data)
    out = _empty()
    _ensure_default_folder(out)
    _save(out)
    return {"changed": before != _canon_local(out), "cleared": cleared,
            "counts": _counts(out)}