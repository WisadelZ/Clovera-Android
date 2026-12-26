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
"""画师订阅与更新追踪（Task 4.9 增强 D）。

- 存储在 ``config/subscriptions.dat``（与 ``collection.dat`` 同级，复用 Keystore 加密）。
- 新作检查匿名可用：``/ajax/user/{uid}/illustmanga/tag?offset=0&limit=24``；
  每个画师 30 分钟节流一次（``CHECK_INTERVAL_SEC``），失败静默保留上次结果。
- 首次检查只建基线（``primed``），不把画师已有投稿全算成新作。
"""

import os
import threading
import time

from core import account as secure
from core.config import config_dir

SUBSCRIPTIONS_FILENAME = "subscriptions.dat"
SUBSCRIPTIONS_VERSION = 1
# 每个画师两次检查之间的最小间隔（秒）
CHECK_INTERVAL_SEC = 30 * 60
# 每次检查拉取的最新投稿条数（与调研稿一致）
NEW_LIMIT = 24
# 已见作品 ID 记忆上限（防止列表无限增长）
SEEN_LIMIT = 200

_LOCK = threading.RLock()


def _locked(func):
    def wrapper(*args, **kwargs):
        with _LOCK:
            return func(*args, **kwargs)
    return wrapper


def subscriptions_path():
    """本地订阅文件路径：config/ 目录下。"""
    return os.path.join(config_dir(), SUBSCRIPTIONS_FILENAME)


def _now():
    return int(time.time())


def _empty():
    return {"version": SUBSCRIPTIONS_VERSION, "artists": []}


def _to_int(value, default=0):
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def _str_list(value, limit=None):
    if not isinstance(value, (list, tuple)):
        return []
    out = []
    for item in value:
        text = str(item or "").strip()
        if text and text not in out:
            out.append(text)
            if limit is not None and len(out) >= limit:
                break
    return out


def _norm_row(row):
    """新作预览行只保留界面渲染所需的最小字段（来自 _row_from_item）。"""
    if not isinstance(row, dict):
        return None
    wid = str(row.get("id") or "").strip()
    if not wid:
        return None
    out = {
        "id": wid,
        "name": str(row.get("name") or ""),
        "author": str(row.get("author") or ""),
        "author_id": str(row.get("author_id") or ""),
        "cover_url": str(row.get("cover_url") or ""),
        "source": str(row.get("source") or "pixiv"),
        "kind": str(row.get("kind") or "illust"),
        "r18": bool(row.get("r18")),
    }
    for key in ("illust_type", "page_count", "create_date", "update_date"):
        if row.get(key) is not None:
            out[key] = row[key]
    return out


def _norm_artist(row):
    if not isinstance(row, dict):
        return None
    uid = str(row.get("uid") or "").strip()
    if not uid:
        return None
    source = str(row.get("source") or "pixiv").strip().lower() or "pixiv"
    new_items = []
    seen_new = set()
    raw_items = row.get("new_items")
    if isinstance(raw_items, list):
        for raw in raw_items:
            item = _norm_row(raw)
            if item and item["id"] not in seen_new:
                seen_new.add(item["id"])
                new_items.append(item)
    return {
        "source": source,
        "uid": uid,
        "name": str(row.get("name") or ""),
        "image": str(row.get("image") or ""),
        "subscribed_at": _to_int(row.get("subscribed_at")),
        "last_checked_at": _to_int(row.get("last_checked_at")),
        "primed": bool(row.get("primed")),
        "seen_ids": _str_list(row.get("seen_ids"), SEEN_LIMIT),
        "new_items": new_items,
        "new_ids": [item["id"] for item in new_items],
    }


def _normalize(data):
    out = _empty()
    if not isinstance(data, dict):
        return out
    rows = data.get("artists")
    if not isinstance(rows, list):
        return out
    seen = set()
    for raw in rows:
        artist = _norm_artist(raw)
        if not artist:
            continue
        key = (artist["source"], artist["uid"])
        if key in seen:
            continue
        seen.add(key)
        out["artists"].append(artist)
    return out


def _load():
    return _normalize(secure.read_secure(subscriptions_path()))


def _save(data):
    secure.write_secure(subscriptions_path(), data)


def _find(data, uid, source="pixiv"):
    uid = str(uid or "").strip()
    source = str(source or "pixiv").strip().lower() or "pixiv"
    for artist in data.get("artists") or []:
        if artist.get("uid") == uid and artist.get("source") == source:
            return artist
    return None


@_locked
def list_artists():
    """订阅列表（按订阅时间倒序，新订阅在前）。"""
    return _load()["artists"]


@_locked
def is_subscribed(uid, source="pixiv"):
    data = _load()
    return _find(data, uid, source) is not None


@_locked
def subscribe(uid, name="", image="", source="pixiv"):
    """订阅画师（已存在则补齐昵称/头像并返回原记录，不改动新作状态）。"""
    uid = str(uid or "").strip()
    if not uid or not uid.isdigit():
        raise ValueError("画师用户 ID 不合法：%s" % uid)
    source = str(source or "pixiv").strip().lower() or "pixiv"
    data = _load()
    artist = _find(data, uid, source)
    if artist is not None:
        if name:
            artist["name"] = str(name)
        if image:
            artist["image"] = str(image)
    else:
        artist = {
            "source": source,
            "uid": uid,
            "name": str(name or ""),
            "image": str(image or ""),
            "subscribed_at": _now(),
            "last_checked_at": 0,
            "primed": False,
            "seen_ids": [],
            "new_items": [],
            "new_ids": [],
        }
        data["artists"].insert(0, artist)
    _save(data)
    return artist


@_locked
def unsubscribe(uid, source="pixiv"):
    """取消订阅；返回是否真的删掉了记录。"""
    uid = str(uid or "").strip()
    source = str(source or "pixiv").strip().lower() or "pixiv"
    data = _load()
    before = len(data["artists"])
    data["artists"] = [
        a for a in data["artists"]
        if not (a.get("uid") == uid and a.get("source") == source)
    ]
    removed = len(data["artists"]) != before
    if removed:
        _save(data)
    return removed


@_locked
def clear_new(uid="", source="pixiv"):
    """清掉「有新作」标记（``uid`` 为空 = 清掉全部画师）；返回清掉的画师数。"""
    uid = str(uid or "").strip()
    source = str(source or "pixiv").strip().lower() or "pixiv"
    data = _load()
    changed = 0
    for artist in data.get("artists") or []:
        if uid and not (artist.get("uid") == uid and artist.get("source") == source):
            continue
        if artist.get("new_items") or artist.get("new_ids"):
            artist["new_items"] = []
            artist["new_ids"] = []
            changed += 1
    if changed:
        _save(data)
    return changed


def _row_from_item(item):
    """``WorkItem`` → 新作预览行（字段口径与 bridge._work_json 一致，避免循环导入）。"""
    extra = getattr(item, "extra", None) or {}
    out = {
        "id": str(getattr(item, "id", "") or ""),
        "name": str(getattr(item, "title", "") or ""),
        "author": str(getattr(item, "author", "") or ""),
        "author_id": str(getattr(item, "author_id", "") or ""),
        "cover_url": str(getattr(item, "cover_url", "") or ""),
        "source": str(getattr(item, "source", "") or "pixiv"),
        "kind": str(getattr(item, "kind", "") or "illust"),
        "r18": bool(getattr(item, "r18", False)),
    }
    illust_type = getattr(item, "illust_type", None)
    if illust_type is not None:
        out["illust_type"] = int(illust_type)
    for key in ("page_count", "create_date", "update_date"):
        if extra.get(key) is not None:
            out[key] = extra[key]
    return out


def _check_artist(artist, conf, now, force=False):
    """检查单个画师；返回 (状态, 新增条数)：updated / skipped / failed。"""
    last = _to_int(artist.get("last_checked_at"))
    if not force and last and now - last < CHECK_INTERVAL_SEC:
        return "skipped", 0
    artist["last_checked_at"] = now
    try:
        from core.providers import registry
        provider = registry.get("pixiv")
        client = provider.client(conf)
        page = client.user_illustmanga_tag(
            artist.get("uid"), tag="", offset=0, limit=NEW_LIMIT, lang="zh")
    except Exception:
        # 静默降级：保留上次的新作与已见记录，不阻塞订阅页其它画师
        return "failed", 0
    rows = []
    for item in getattr(page, "items", None) or []:
        row = _norm_row(_row_from_item(item))
        if row:
            rows.append(row)
    old_items = list(artist.get("new_items") or [])
    old_ids = set(artist.get("seen_ids") or [])
    already_new = {row["id"] for row in old_items}
    fetched_ids = [row["id"] for row in rows]
    if not artist.get("primed"):
        fresh = []
        artist["primed"] = True
    else:
        fresh = [
            row for row in rows
            if row["id"] not in old_ids and row["id"] not in already_new
        ]
    fresh_ids = {row["id"] for row in fresh}
    # 新发现的排在前面；旧的未读新作保留（去重）
    artist["new_items"] = fresh + [row for row in old_items if row["id"] not in fresh_ids]
    artist["new_ids"] = [row["id"] for row in artist["new_items"]]
    artist["seen_ids"] = _str_list(fetched_ids + list(artist.get("seen_ids") or []), SEEN_LIMIT)
    if not artist.get("name") and rows and rows[0].get("author"):
        artist["name"] = rows[0]["author"]
    return "updated", len(fresh)


@_locked
def check_all(conf=None, force=False, now=None):
    """按节流检查全部订阅画师的新作；返回 {checked, skipped, failed, new_count}。

    失败静默：单个画师请求失败不影响其它画师，也不抛异常给界面。
    """
    from core import config as config_mod
    conf = conf if conf is not None else config_mod.load_conf()
    now = _now() if now is None else int(now)
    data = _load()
    summary = {"checked": 0, "skipped": 0, "failed": 0, "new_count": 0}
    touched = False
    for artist in data.get("artists") or []:
        status, fresh = _check_artist(artist, conf, now, force=force)
        touched = True
        if status == "updated":
            summary["checked"] += 1
            summary["new_count"] += fresh
        elif status == "skipped":
            summary["skipped"] += 1
        else:
            summary["failed"] += 1
    if touched:
        _save(data)
    return summary
