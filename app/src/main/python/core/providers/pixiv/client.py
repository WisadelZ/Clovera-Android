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
"""Pixiv 网页端 AJAX 客户端（匿名只读能力 + 登录态扩展点）。

接口契约来自调研方案 §3、§11.3 与附录 A（2026-12-24 实测）；所有请求：
Chrome UA（``core.net`` 统一注入）+ ``Referer: https://www.pixiv.net/`` +
``Accept: application/json`` + ``Accept-Language``；经 ``core.net`` 会话挂应用内代理、
每源限流、429/5xx 重试与统一错误分类。

约定：

- 成功响应统一是 ``{"error": false, "body": ...}``；``error: true`` 映射为
  :class:`ProviderError`（登录门禁 → ``auth_required``、不存在 → ``not_found``、其余 → ``network``）。
- Cookie 只在登录请求（``auth=True``）时附带，图片 CDN（``i.pximg.net``）永远不带 Cookie；
  默认匿名访问（Cookie 为空）。
- ``post`` 与 ``_headers`` 预留 CSRF / ``x-user-id`` 扩展点（Batch 3 登录写操作使用）。
- 分页类接口统一返回 :class:`SearchPage`（``extra`` 放页面级附加信息，如榜单日期）。
"""

import html
import json
import re
import threading
import urllib.parse
from dataclasses import replace

from core import config as config_mod
from core import disk_cache
from core import executors
from core import net
from core.net import (
    KIND_AUTH,
    KIND_BAD_REQUEST,
    KIND_NETWORK,
    KIND_NOT_FOUND,
    KIND_UNSUPPORTED,
    ProviderError,
)
from core.providers.base import (
    KIND_ILLUST,
    KIND_MANGA,
    KIND_NOVEL,
    NovelDetail,
    SearchPage,
    Tag,
    UserListPage,
    UserProfile,
    WorkItem,
)

BASE_URL = "https://www.pixiv.net"
REFERER = net.PIXIV_REFERER
ACCEPT_LANGUAGE = "zh-CN,zh;q=0.9"

# 各分页接口的每页条数（实测）
SEARCH_PAGE_SIZE = 60          # 插画/漫画搜索（artworks / manga）
NOVEL_SEARCH_PAGE_SIZE = 30    # 小说搜索
USER_SEARCH_PAGE_SIZE = 10     # 用户（画师）搜索（/ajax/search/users 每页 10 条）
RANKING_PAGE_SIZE = 50         # 榜单（ranking.php 与 ajax/ranking/novel）
SEARCH_MAX_PAGES = 10          # 单关键词最多翻 10 页（插画/漫画 600 条、小说 300 条）
USER_WORKS_PAGE_SIZE = 48      # 画师作品分页（illustmanga/tag 等）
BOOKMARK_PAGE_SIZE = 24        # 服务端书签分页（Task 3.7；官方 Web 同量级，待登录校准）
USER_FOLLOW_PAGE_SIZE = 24     # 关注 / 粉丝列表分页（Task 3.9；结构待登录校准）
COMMENT_PAGE_SIZE = 5          # 评论区根评论每页条数（官方前端默认 limit=5，Task 3.14）

# 图片请求不共用 AJAX 的串行限流桶（阅读器预取是并发的，由配置的图片并发数约束）
_IMAGE_LIMITER = net.RateLimiter(0)
# 每线程复用图片会话（keep-alive，避免每张图重新 TLS 握手）；代理变化时重建
_IMAGE_LOCAL = threading.local()


def _image_session(conf, headers, timeout):
    try:
        proxy = net.proxy_url(conf) or ""
    except Exception:
        proxy = ""
    session = getattr(_IMAGE_LOCAL, "session", None)
    key = getattr(_IMAGE_LOCAL, "key", None)
    if session is None or key != proxy:
        if session is not None:
            try:
                session.close()
            except Exception:
                pass
        session = net.make_session(conf, headers=headers, timeout=timeout)
        _IMAGE_LOCAL.session = session
        _IMAGE_LOCAL.key = proxy
    return session

_ID_RE = re.compile(r"^\d+$")
_BR_RE = re.compile(r"<br\s*/?>", re.IGNORECASE)
# 正文标记：`[pixivimage:ID]`（旧版引插画）/ `[uploadedimage:ID]`（新版上传图）/ `[newpage]`（分页）
_NOVEL_MARK_RE = re.compile(r"\[(pixivimage|uploadedimage):(\d+)\]|\[newpage\]", re.IGNORECASE)

# SWR 后台刷新在途去重（key: (identity_tag, bucket, cache_key)）
_refresh_lock = threading.Lock()
_refreshing = set()


def _canonical_params(params):
    """把请求参数规范化为稳定的缓存键片段（顺序无关，空参数统一为空串）。"""
    if not params:
        return ""
    try:
        return json.dumps(params, sort_keys=True, ensure_ascii=False, default=str)
    except Exception:
        return str(params)


def _cache_bucket(path):
    """按接口路径决定 API JSON 缓存分桶与 TTL（秒）；不可缓存的接口返回 ``(None, 0)``。

    口径：profile 60min、detail 30min、list/ranking/search 10min、bookmarks/following 5min；
    登录探针 ``bookmarkData`` 永不缓存（必须实时判登录态）。
    """
    text = str(path or "")
    if text.startswith("http://") or text.startswith("https://"):
        text = urllib.parse.urlsplit(text).path or ""
    low = text.lower().split("?", 1)[0]
    if not low.startswith("/"):
        low = "/" + low
    if "bookmarkdata" in low:
        return None, 0
    ttl = disk_cache.API_BUCKET_TTL
    if low == "/ajax/user/self":
        return "profile", ttl["profile"]
    if low.startswith("/ajax/user/"):
        segs = [seg for seg in low[len("/ajax/user/"):].strip("/").split("/") if seg]
        if len(segs) == 1 and segs[0].isdigit():
            return "profile", ttl["profile"]
        if "bookmarks" in segs or "bookmark" in segs:
            return "bookmarks", ttl["bookmarks"]
        if segs and segs[-1] in ("following", "followers"):
            return "following", ttl["following"]
        return "list", ttl["list"]
    if low.startswith("/ajax/illust/discovery") or low.startswith("/ajax/novel/discovery"):
        return "list", ttl["list"]
    if low.startswith("/ajax/illust/") or low.startswith("/ajax/novel/"):
        if "/comments/" in low:
            return "list", ttl["list"]
        if "/recommend/" in low:
            return "list", ttl["list"]
        if low.startswith("/ajax/novel/series"):
            return "list", ttl["list"]
        return "detail", ttl["detail"]
    if low.startswith("/ajax/follow_latest/"):
        return "following", ttl["following"]
    if low.startswith(("/ajax/series/", "/ajax/search/", "/ajax/ranking/", "/ajax/top/",
                       "/ajax/discovery/", "/ranking.php")):
        return "list", ttl["list"]
    return None, 0


# ---------------------------------------------------------------------------
# 基础工具
# ---------------------------------------------------------------------------

def _is_pixiv_host(url):
    """Cookie 只允许发给 ``.pixiv.net``（图片域 i.pximg.net 等永远不带登录凭据）。"""
    try:
        host = (urllib.parse.urlparse(str(url or "")).hostname or "").lower()
    except Exception:
        return False
    return host == "pixiv.net" or host.endswith(".pixiv.net")


def _require_id(value, label="作品 ID"):
    text = str(value if value is not None else "").strip()
    if not text:
        raise ValueError("%s为空" % label)
    if not _ID_RE.match(text):
        raise ValueError("%s不合法：%s" % (label, text))
    return text


def _int(value, default=0):
    try:
        if value is None or value == "":
            return default
        return int(value)
    except (TypeError, ValueError):
        try:
            return int(float(value))
        except (TypeError, ValueError):
            return default


def _translated(translation):
    """标签译名：优先中文，其次英文，再取第一个非空值。"""
    if not isinstance(translation, dict):
        return ""
    for key in ("zh", "zh_tw", "en", "ja"):
        text = str(translation.get(key) or "").strip()
        if text:
            return text
    for value in translation.values():
        text = str(value or "").strip()
        if text:
            return text
    return ""


def _tag_names(raw):
    """标签名列表：兼容搜索条目的 ``[str]`` 与详情的 ``{tags: [{tag, translation}]}``。"""
    rows = raw.get("tags") if isinstance(raw, dict) else raw
    names = []
    for row in (rows or []):
        if isinstance(row, dict):
            name = str(row.get("tag") or "").strip()
        else:
            name = str(row or "").strip()
        if name and name not in names:
            names.append(name)
    return names


def _tags_from_detail(raw):
    """详情里的 ``tags`` 对象 → ``[Tag]``（含译名）。"""
    rows = raw.get("tags") if isinstance(raw, dict) else raw
    out = []
    seen = set()
    for row in (rows or []):
        if isinstance(row, dict):
            name = str(row.get("tag") or "").strip()
            translated = _translated(row.get("translation"))
        else:
            name = str(row or "").strip()
            translated = ""
        if not name or name in seen:
            continue
        seen.add(name)
        out.append(Tag(name=name, translated=translated))
    return out


def _iter_works(raw):
    """兼容列表与 ``{id: work}`` 字典两种作品集合形态（保持响应顺序）。"""
    if isinstance(raw, list):
        return [row for row in raw if isinstance(row, dict)]
    if isinstance(raw, dict):
        return [row for row in raw.values() if isinstance(row, dict)]
    return []


def _big_avatar_url(url):
    """头像统一取官方最大档：``..._50.jpg|png|gif|webp`` → ``..._170.jpg|png|gif|webp``（2026-12-27 实测
    用户搜索 ``image``/``imageBig`` 与用户资料 ``image``/``imageBig`` 为同一路径的 50/170 两档）。"""
    text = str(url or "").strip()
    if not text:
        return ""
    for small, big in (
        ("_50.jpg", "_170.jpg"),
        ("_50.png", "_170.png"),
        ("_50.gif", "_170.gif"),
        ("_50.webp", "_170.webp"),
    ):
        if small in text:
            return text.replace(small, big)
    if text.endswith("_50"):
        return text[:-3] + "_170"
    return text


def _profile_image(row):
    return _big_avatar_url(row.get("profileImageUrl") or row.get("profile_img") or "")


# 进程内作者头像缓存（uid -> 官方最大档头像 URL）：列表项里见过的头像先记下，
# 详情页缺少头像字段时优先复用，未见过再按 uid 查一次 user_info 并回填。
_PROFILE_AVATAR_CACHE = {}
_PROFILE_AVATAR_CACHE_LIMIT = 256


def remember_author_avatar(user_id, url):
    uid = str(user_id or "").strip()
    text = _big_avatar_url(url)
    if not uid or not text:
        return
    if len(_PROFILE_AVATAR_CACHE) >= _PROFILE_AVATAR_CACHE_LIMIT:
        _PROFILE_AVATAR_CACHE.clear()
    _PROFILE_AVATAR_CACHE[uid] = text


def cached_author_avatar(user_id):
    return _PROFILE_AVATAR_CACHE.get(str(user_id or "").strip(), "")


def _user_work_thumbs(row, limit=4):
    """关注行内嵌作品（``illusts`` / ``novels``）→ 缩略图列表（最多 4 条：插画优先、小说补齐）。"""
    out = []
    for source_kind, raw in (("illust", row.get("illusts")), ("novel", row.get("novels"))):
        if not isinstance(raw, list):
            continue
        for item in raw:
            if len(out) >= limit:
                break
            if not isinstance(item, dict):
                continue
            wid = str(item.get("id") or "").strip()
            url = str(item.get("url") or item.get("cover") or "").strip()
            if not wid or not url:
                continue
            if source_kind == "novel":
                out.append({
                    "id": wid,
                    "kind": "novel",
                    "title": str(item.get("title") or "").strip(),
                    "url": url,
                    "r18": (_int(item.get("xRestrict")) > 0
                            or _int(item.get("restrict")) > 0 or bool(item.get("r18"))),
                    "page_count": 0,
                    "illust_type": None,
                })
            else:
                raw_type = item.get("illustType")
                out.append({
                    "id": wid,
                    "kind": "illust",
                    "title": str(item.get("title") or "").strip(),
                    "url": url,
                    "r18": _int(item.get("xRestrict")) > 0 or bool(item.get("r18")),
                    "page_count": _int(item.get("pageCount")),
                    "illust_type": _int(raw_type) if raw_type is not None else None,
                })
        if len(out) >= limit:
            break
    return out


def _user_item(row):
    """关注 / 粉丝列表行 → ``UserProfile``（2026-12-27 登录态实测校准字段口径）。

    关注列表行没有 ``isFollowed``：``following`` = 当前登录用户是否已关注该行，
    ``followed`` = 该行用户是否关注了当前登录用户（回关）；``userComment`` 为行简介。
    """
    image = ""
    for key in ("imageBig", "profileImageUrl", "profileImageSmallUrl", "profileImage",
                "avatar", "image", "userImage"):
        value = str(row.get(key) or "").strip()
        if value:
            image = _big_avatar_url(value)
            break
    followed_raw = row.get("isFollowed")
    if followed_raw is None:
        followed_raw = row.get("following")
    if followed_raw is None:
        followed_raw = row.get("followed")
    followed_back_raw = row.get("followedBack")
    if followed_back_raw is None:
        followed_back_raw = row.get("followed")
    comment = (row.get("userComment") or row.get("comment") or row.get("commentPlain")
               or row.get("comment_html") or "")
    return UserProfile(
        source="pixiv",
        id=str(row.get("userId") or row.get("user_id") or row.get("id") or "").strip(),
        name=str(row.get("userName") or row.get("name") or row.get("user_name") or "").strip(),
        account=str(row.get("pixivId") or row.get("account") or row.get("pixiv_id") or "").strip(),
        avatar_url=image,
        comment=str(comment).strip(),
        followed=bool(followed_raw) if followed_raw is not None else False,
        followed_back=bool(followed_back_raw) if followed_back_raw is not None else False,
        work_thumbs=_user_work_thumbs(row),
    )


def _illust_item(row, source="pixiv"):
    """插画/漫画条目（搜索、发现、画师作品、相关推荐、top 缩略图等共用）。"""
    illust_type = _int(row.get("illustType"), 0)
    kind = KIND_MANGA if illust_type == 1 else KIND_ILLUST
    bookmark_data = row.get("bookmarkData")
    bookmarked = bool(bookmark_data.get("isBookmarked")) if isinstance(bookmark_data, dict) else bool(bookmark_data)
    extra = {
        "page_count": _int(row.get("pageCount")),
        "width": _int(row.get("width")),
        "height": _int(row.get("height")),
        "create_date": str(row.get("createDate") or ""),
        "update_date": str(row.get("updateDate") or ""),
        "ai_type": row.get("aiType"),
        "is_original": bool(row.get("isOriginal")),
        "pixiv_id": str(row.get("pixivId") or ""),
        "profile_image_url": _profile_image(row),
        "description": str(row.get("description") or ""),
        "is_bookmarked": bookmarked,
    }
    if "bookmarkCount" in row:
        extra["bookmark_count"] = _int(row.get("bookmarkCount"))
    remember_author_avatar(row.get("userId"), extra["profile_image_url"])
    return WorkItem(
        source=source,
        id=str(row.get("id") or ""),
        kind=kind,
        title=str(row.get("title") or ""),
        author=str(row.get("userName") or ""),
        author_id=str(row.get("userId") or ""),
        cover_url=str(row.get("url") or ""),
        tags=_tag_names(row.get("tags")),
        illust_type=illust_type,
        r18=_int(row.get("xRestrict")) > 0,
        extra=extra,
    )


def _novel_item(row, source="pixiv"):
    """小说条目（搜索、发现、top 缩略图、相关小说等共用）。"""
    bookmark_data = row.get("bookmarkData")
    bookmarked = bool(bookmark_data.get("isBookmarked")) if isinstance(bookmark_data, dict) else bool(bookmark_data)
    text_count = _int(row.get("textCount"))
    if not text_count:
        text_count = _int(row.get("characterCount"))
    extra = {
        "page_count": _int(row.get("pageCount")),
        "text_count": text_count,
        "word_count": _int(row.get("wordCount")),
        "reading_time": _int(row.get("readingTime")),
        "create_date": str(row.get("createDate") or ""),
        "update_date": str(row.get("updateDate") or ""),
        "ai_type": row.get("aiType"),
        "is_original": bool(row.get("isOriginal")),
        "genre": str(row.get("genre") or ""),
        "pixiv_id": str(row.get("pixivId") or ""),
        "profile_image_url": _profile_image(row),
        "description": str(row.get("description") or ""),
        "is_bookmarked": bookmarked,
        "bookmark_count": _int(row.get("bookmarkCount")),
        "series_id": str(row.get("seriesId") or ""),
        "series_title": str(row.get("seriesTitle") or ""),
    }
    remember_author_avatar(row.get("userId"), extra["profile_image_url"])
    return WorkItem(
        source=source,
        id=str(row.get("id") or ""),
        kind=KIND_NOVEL,
        title=str(row.get("title") or ""),
        author=str(row.get("userName") or ""),
        author_id=str(row.get("userId") or ""),
        cover_url=str(row.get("url") or row.get("coverUrl") or ""),
        tags=_tag_names(row.get("tags")),
        illust_type=None,
        r18=_int(row.get("xRestrict")) > 0,
        extra=extra,
    )


def _ranking_illust_item(row):
    """``ranking.php?format=json`` 的条目 → WorkItem。

    注意：``illust_content_type.sexual`` 是「敏感内容」标记（大量普通 SFW 榜单项也为 1），
    不等同于 R18；R18 以 ``r18`` 标志为准（匿名榜不返回 R18 条目）。
    """
    illust_type = _int(row.get("illust_type"), 0)
    content_type = row.get("illust_content_type") if isinstance(row.get("illust_content_type"), dict) else {}
    series = row.get("illust_series") if isinstance(row.get("illust_series"), dict) else None
    upload_ts = _int(row.get("illust_upload_timestamp"))
    extra = {
        "rank": _int(row.get("rank")),
        "yes_rank": _int(row.get("yes_rank")),
        "page_count": _int(row.get("illust_page_count")),
        "width": _int(row.get("width")),
        "height": _int(row.get("height")),
        "view_count": _int(row.get("view_count")),
        "bookmark_count": _int(row.get("bookmark_count")),
        "rating_count": _int(row.get("rating_count")),
        "upload_timestamp": upload_ts,
        "date_text": str(row.get("date") or ""),
        "profile_image_url": str(row.get("profile_img") or ""),
        "series_title": str(series.get("illust_series_title") or "") if series else "",
    }
    return WorkItem(
        source="pixiv",
        id=str(row.get("illust_id") or ""),
        kind=KIND_MANGA if illust_type == 1 else KIND_ILLUST,
        title=str(row.get("title") or ""),
        author=str(row.get("user_name") or ""),
        author_id=str(row.get("user_id") or ""),
        cover_url=str(row.get("url") or ""),
        tags=_tag_names(row.get("tags")),
        illust_type=illust_type,
        r18=bool(content_type.get("r18")),
        extra=extra,
    )


def _ranking_novel_item(row):
    """``/ajax/ranking/novel`` 的条目 → WorkItem（小说）。"""
    extra = {
        "rank": _int(row.get("rank")),
        "page_count": 0,
        "text_count": _int(row.get("character_count")),
        "word_count": _int(row.get("word_count")),
        "reading_time": _int(row.get("reading_time")),
        "bookmark_count": _int(row.get("bookmark_count")),
        "create_date": str(row.get("create_date") or ""),
        "ai_type": row.get("ai_type"),
        "is_original": str(row.get("is_original") or "") in ("1", "True", "true"),
        "genre": str(row.get("genre") or ""),
        "pixiv_id": str(row.get("pixiv_id") or ""),
        "profile_image_url": str(row.get("profile_img") or ""),
        "description": str(row.get("comment") or ""),
        "language": str(row.get("language") or ""),
        "series_id": str(row.get("series_id") or ""),
        "series_title": str(row.get("series_title") or ""),
    }
    return WorkItem(
        source="pixiv",
        id=str(row.get("id") or ""),
        kind=KIND_NOVEL,
        title=str(row.get("title") or ""),
        author=str(row.get("user_name") or ""),
        author_id=str(row.get("user_id") or ""),
        cover_url=str(row.get("url") or ""),
        tags=_tag_names(row.get("tag_a")),
        illust_type=None,
        r18=_int(row.get("x_restrict")) > 0,
        extra=extra,
    )


def _normalize_rank_rows(raw):
    """小说榜 ``rank_a`` 可能是列表，也可能是按名次键排序的字典（如 rookie 榜缺号时）。"""
    if isinstance(raw, list):
        return [row for row in raw if isinstance(row, dict)]
    if isinstance(raw, dict):
        def _key(pair):
            try:
                return (0, int(pair[0]))
            except (TypeError, ValueError):
                return (1, str(pair[0]))
        return [row for _, row in sorted(raw.items(), key=_key) if isinstance(row, dict)]
    return []


def _search_page(block, page, page_size, item_fn, source="pixiv"):
    """把搜索响应里的 ``{data, total, lastPage}`` 块转成统一 :class:`SearchPage`。

    超出源侧可翻页上限（``lastPage``，如插画搜索 600 条）时返回空页并置 ``capped=True``，
    由界面给出上限提示；``accessible_total`` 为实际可达条数。
    """
    block = block if isinstance(block, dict) else {}
    rows = block.get("data") if isinstance(block.get("data"), list) else []
    total = _int(block.get("total"))
    last_page = _int(block.get("lastPage"))
    accessible = last_page * page_size if last_page > 0 else None
    capped = bool(last_page > 0 and total > accessible)
    if last_page > 0 and page > last_page:
        return SearchPage(items=[], total=total, page=page, page_size=page_size,
                          last_page=last_page, accessible_total=accessible,
                          has_more=False, capped=True,
                          extra={"over_limit": True, "max_pages": last_page})
    items = [item_fn(row, source) for row in rows if isinstance(row, dict)]
    if last_page > 0:
        has_more = page < last_page
    else:
        has_more = len(items) >= page_size
    return SearchPage(items=items, total=total, page=page, page_size=page_size,
                      last_page=last_page, accessible_total=accessible,
                      has_more=has_more, capped=capped,
                      extra={"max_pages": last_page or None})


def _bookmark_tag_rows(raw):
    """书签标签 / 作品标签响应 → ``[{tag, count}]``。

    响应结构待登录态抓包校准（Task 3.7）：容错数组、``{public, private}`` 分组、
    ``{tags/data/items/workTags}`` 包裹与纯字符串项；按首次出现顺序去重。
    """
    rows = []

    def _collect(value, depth=0):
        if depth > 3 or value is None:
            return
        if isinstance(value, list):
            for item in value:
                if isinstance(item, dict):
                    tag = item.get("tag")
                    if not isinstance(tag, str) or not tag.strip():
                        tag = item.get("name") if isinstance(item.get("name"), str) else ""
                    tag = str(tag or "").strip()
                    if tag:
                        rows.append({
                            "tag": tag,
                            "count": _int(item.get("cnt") if item.get("cnt") is not None
                                          else item.get("count") if item.get("count") is not None
                                          else item.get("total")),
                        })
                elif isinstance(item, str) and item.strip():
                    rows.append({"tag": item.strip(), "count": 0})
            return
        if isinstance(value, dict):
            tag = value.get("tag")
            if isinstance(tag, str) and tag.strip():
                rows.append({
                    "tag": tag.strip(),
                    "count": _int(value.get("cnt") if value.get("cnt") is not None
                                  else value.get("count") if value.get("count") is not None
                                  else value.get("total")),
                })
                return
            found = False
            for key in ("public", "private", "tags", "data", "items", "works",
                        "bookmarkTags", "workTags"):
                if key in value:
                    found = True
                    _collect(value.get(key), depth + 1)
            if not found:
                for val in value.values():
                    if isinstance(val, (list, dict)):
                        _collect(val, depth + 1)

    _collect(raw)
    out = []
    seen = set()
    for row in rows:
        if row["tag"] in seen:
            continue
        seen.add(row["tag"])
        out.append(row)
    return out


def _embedded_image_url(info):
    """从 ``textEmbeddedImages`` 条目里挑图片地址（上传图/插画嵌图共用优先级）。"""
    if not isinstance(info, dict):
        return ""
    urls = info.get("urls") if isinstance(info.get("urls"), dict) else {}
    for key in ("original", "1200x1200", "regular", "480mw", "small", "240mw", "128x128", "thumb_mini"):
        text = str(urls.get(key) or "").strip()
        if text:
            return text
    return str(info.get("url") or "").strip()


def parse_novel_content(content, embedded_images=None):
    """把小说正文（纯文本 + 换行 / ``<br />`` / 嵌图与分页标记）解析为渲染块。

    正文里实际出现过的标记（2026-12-24 实测）：``[uploadedimage:ID]``（作者上传图片，
    地址取自 ``textEmbeddedImages[ID]``）、``[newpage]``（分页）；同时兼容旧版
    ``[pixivimage:ID]`` 与历史 ``<br />``。

    返回块列表：

    - ``{"type": "text", "text": ...}``（空行保留为空串，供阅读器做段落间距）
    - ``{"type": "image", "id", "source": "uploadedimage"|"pixivimage", "illust_id", "url"}``
    - ``{"type": "page_break"}``（``[newpage]``）
    """
    images = embedded_images if isinstance(embedded_images, dict) else {}
    text = str(content or "")
    blocks = []
    for raw_line in text.replace("\r\n", "\n").replace("\r", "\n").split("\n"):
        parts = _BR_RE.split(raw_line)
        for part in parts:
            if not part:
                blocks.append({"type": "text", "text": ""})
                continue
            matches = list(_NOVEL_MARK_RE.finditer(part))
            if not matches:
                blocks.append({"type": "text", "text": part})
                continue
            pos = 0
            for match in matches:
                before = part[pos:match.start()]
                if before:
                    blocks.append({"type": "text", "text": before})
                kind = (match.group(1) or "").lower()
                if not kind:
                    blocks.append({"type": "page_break"})
                else:
                    image_id = match.group(2)
                    info = images.get(image_id) if isinstance(images.get(image_id), dict) else {}
                    blocks.append({
                        "type": "image",
                        "id": image_id,
                        "source": kind,
                        "illust_id": str(info.get("illustId") or ""),
                        "url": _embedded_image_url(info),
                    })
                pos = match.end()
            tail = part[pos:]
            if tail:
                blocks.append({"type": "text", "text": tail})
    return blocks


def fetch_image_bytes(conf, url, timeout=net.DEFAULT_TIMEOUT):
    """取 Pixiv 图片 / 压缩包字节（独立会话：UA + Referer + 应用内代理，不带 Cookie）。

    403（缺 Referer）、404、5xx/连接错误经 :func:`core.net.request_with_retry` 与
    :func:`core.net.classify_error` 统一分类；图片请求不共用 AJAX 的串行限流桶，
    但受全局图片并发闸（:func:`core.net.image_gate`，上限 16）约束。
    """
    target = str(url or "").strip()
    if not target:
        raise ValueError("图片地址为空")
    headers = {
        "Referer": REFERER,
        "Accept": "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
    }
    session = _image_session(conf, headers, timeout)
    with net.image_gate():
        resp = net.request_with_retry(session, "GET", target, source="pixiv", conf=conf,
                                      limiter=_IMAGE_LIMITER)
        return resp.content


def _sensitive_flag(row):
    """评论敏感标记（接口目前未提供该字段；兼容常见布尔键名，缺省 False，Task 3.14）。"""
    for key in ("sensitive", "isSensitive", "nsfw", "isNsfw", "r18", "isR18"):
        value = row.get(key)
        if isinstance(value, bool):
            return value
        if isinstance(value, (int, float)) and value == 1:
            return True
    return False


def _comment_item(row):
    """评论行 → 统一字典（Task 3.14；字段以 2026-12-27 官方 JS + 匿名实测为准，待真机校准）。"""
    if not isinstance(row, dict):
        return None
    return {
        "id": str(row.get("id") or ""),
        "user_id": str(row.get("userId") or ""),
        "user_name": str(row.get("userName") or ""),
        "pixiv_id": str(row.get("pixivId") or ""),
        "is_deleted_user": bool(row.get("isDeletedUser")),
        "img": _big_avatar_url(str(row.get("img") or "").replace("\\/", "/")),
        "comment": str(row.get("comment") or ""),
        "stamp_id": str(row.get("stampId") or ""),
        "stamp_link": str(row.get("stampLink") or ""),
        "comment_date": str(row.get("commentDate") or ""),
        "comment_parent_id": str(row.get("commentParentId") or ""),
        "comment_user_id": str(row.get("commentUserId") or ""),
        "root_id": str(row.get("commentRootId") or ""),
        "reply_to_user_id": str(row.get("replyToUserId") or ""),
        "reply_to_user_name": str(row.get("replyToUserName") or ""),
        "editable": bool(row.get("editable")),
        "has_replies": bool(row.get("hasReplies")),
        "sensitive": _sensitive_flag(row),
    }


def _thumbnail_rows(body, kind="illust"):
    """取 ``thumbnails.<kind>`` 作品行（2026-12-27 登录态实测：top/illust、discovery/artworks、
    follow_latest 的真实数据都在这里；``discovery/artworks`` 的 ``recommendedIllusts`` 只有 id）。"""
    if not isinstance(body, dict):
        return []
    thumbs = body.get("thumbnails")
    if not isinstance(thumbs, dict):
        return []
    rows = thumbs.get(kind)
    return [row for row in rows if isinstance(row, dict)] if isinstance(rows, list) else []


def _extract_illust_rows(body):
    """从 ``top/illust``、``discovery/artworks`` 的 body 中取插画作品行（优先 ``thumbnails.illust``）。"""
    if isinstance(body, dict):
        thumbs = _thumbnail_rows(body, "illust")
        if thumbs:
            return thumbs
    raw = None
    if isinstance(body, list):
        raw = body
    elif isinstance(body, dict):
        for key in ("illusts", "works", "items", "recommend", "artworks", "data",
                    "recommendIllusts", "illust"):
            value = body.get(key)
            if isinstance(value, list):
                raw = value
                if value:
                    break
            elif isinstance(value, dict):
                nested = _extract_illust_rows(value)
                if nested:
                    return nested
        if raw is None:
            mapped = [v for v in body.values()
                      if isinstance(v, dict) and (v.get("id") or v.get("illustId"))]
            if mapped:
                raw = mapped
    rows = []
    for row in (raw or []):
        if not isinstance(row, dict):
            continue
        if isinstance(row.get("illust"), dict):
            rows.append(row.get("illust"))
        elif row.get("id") or row.get("illustId"):
            rows.append(row)
    return rows


class PixivClient(object):
    """Pixiv 网页端 AJAX 客户端（默认匿名；Cookie/CSRF 为登录态扩展点）。"""

    def __init__(self, conf=None, cookie_header="", csrf_token="", user_id=""):
        self._conf = conf
        self.cookie_header = str(cookie_header or "")
        self.csrf_token = str(csrf_token or "")
        self.user_id = str(user_id or "")
        self._local = threading.local()
        self._sessions = []
        self._sessions_lock = threading.Lock()

    # ---- 会话与统一出口 ----
    def conf(self):
        if self._conf is None:
            self._conf = config_mod.load_conf()
        return self._conf

    def _session_or_create(self):
        """每线程一个 requests.Session（连接复用且避免多线程共用 Session 的竞态）。"""
        session = getattr(self._local, "session", None)
        if session is None:
            session = net.make_session(self.conf(), headers={
                "Referer": REFERER,
                "Accept": "application/json",
                "Accept-Language": ACCEPT_LANGUAGE,
            })
            self._local.session = session
            with self._sessions_lock:
                self._sessions.append(session)
        return session

    def close(self):
        with self._sessions_lock:
            sessions = list(self._sessions)
            self._sessions = []
        for session in sessions:
            try:
                session.close()
            except Exception:
                pass
        self._local.session = None

    def _headers(self, auth=False, csrf=None):
        """每次请求附带的头：``auth=True`` 且已挂 Cookie 时带 ``Cookie``；
        ``csrf``（默认跟随 ``auth``）时附带登录写操作所需的 CSRF / 用户头。"""
        headers = {}
        if auth and self.cookie_header:
            headers["Cookie"] = self.cookie_header
        if csrf is None:
            csrf = auth
        if csrf and self.cookie_header:
            if self.csrf_token:
                headers["x-csrf-token"] = self.csrf_token
                headers["x-pixiv-next"] = "1"
            if self.user_id:
                headers["x-user-id"] = self.user_id
        return headers

    def _url(self, path):
        text = str(path or "")
        if text.startswith("http://") or text.startswith("https://"):
            return text
        return BASE_URL + (text if text.startswith("/") else "/" + text)

    def _request_json(self, method, path, params=None, data=None, json_body=None,
                      auth=False, error_kind=None, allow_list=False, empty_list_body=False,
                      fresh=False, no_cache=False):
        method_up = str(method or "GET").upper()
        url = self._url(path)
        # 登录 Cookie / CSRF 头仅随 .pixiv.net 请求发出（Task 3.2/3.11）；图片域走独立 fetch_image_bytes
        pixiv_host = _is_pixiv_host(url)
        headers = self._headers(auth=bool(auth) and pixiv_host, csrf=bool(auth) and pixiv_host)
        kwargs = {"params": params, "headers": headers}
        if json_body is not None:
            kwargs["json"] = json_body
        if data is not None:
            kwargs["data"] = data

        def _fetch():
            session = self._session_or_create()
            resp = net.request_with_retry(session, method_up, url, source="pixiv",
                                          conf=self.conf(), **kwargs)
            return self._parse_payload(resp, allow_list=allow_list,
                                       empty_list_body=empty_list_body, error_kind=error_kind)

        bucket, ttl = (None, 0)
        if method_up == "GET" and not no_cache:
            bucket, ttl = _cache_bucket(url)
        if not bucket:
            return _fetch()

        identity = self.cookie_header or ""
        cache = disk_cache.api_cache()
        cache_key = "%s|%s" % (url, _canonical_params(params))
        if not fresh:
            hit = cache.get(identity, bucket, cache_key)
            if hit is not None:
                payload, age = hit
                if age < ttl:
                    return payload
                # SWR：过期先返回旧数据，同时后台静默刷新；刷新失败保留旧缓存
                self._schedule_refresh(identity, bucket, cache_key, _fetch)
                return payload
        payload = _fetch()
        cache.put(identity, bucket, cache_key, payload)
        return payload

    def _parse_payload(self, resp, allow_list=False, empty_list_body=False, error_kind=None):
        """统一解析响应 JSON 并做外壳校验（缓存命中与网络取回共用同一份数据形状）。"""
        try:
            payload = resp.json()
        except Exception:
            raise ProviderError(KIND_NETWORK, "Pixiv 返回内容无法解析（不是有效 JSON）", status=resp.status_code)
        if isinstance(payload, list):
            # /bookmark_add.php（关注）与 /rpc_group_setting.php（取关）返回 JSON 数组
            if allow_list:
                return payload
            raise ProviderError(KIND_NETWORK, "Pixiv 返回结构异常", status=resp.status_code)
        if not isinstance(payload, dict):
            raise ProviderError(KIND_NETWORK, "Pixiv 返回结构异常", status=resp.status_code)
        if payload.get("error") is True:
            # 评论 roots / replies 无内容时返回 `error:true + body:[]`（200）→ 按空结果处理（Task 3.14）
            if empty_list_body and isinstance(payload.get("body"), list):
                return {"error": False, "body": payload.get("body")}
            message = str(payload.get("message") or "").strip()
            lower = message.lower()
            kind = error_kind
            if not kind:
                if ("登录" in message) or ("login" in lower) or ("ログイン" in message):
                    kind = KIND_AUTH
                elif ("不存在" in message) or ("not found" in lower) or ("不是动图" in message):
                    kind = KIND_NOT_FOUND
                elif ("不正确" in message) or ("invalid" in lower) or ("bad request" in lower):
                    kind = KIND_BAD_REQUEST
                else:
                    kind = KIND_NETWORK
            raise ProviderError(kind, "Pixiv：%s" % (message or "请求失败"), status=resp.status_code)
        return payload

    def _schedule_refresh(self, identity, bucket, cache_key, fetch_fn):
        """SWR 后台刷新（同一 key 在途去重；失败静默保留旧缓存）。"""
        dedupe = (disk_cache.ApiCache.identity_tag(identity), bucket, cache_key)
        with _refresh_lock:
            if dedupe in _refreshing:
                return
            _refreshing.add(dedupe)

        def _job():
            try:
                payload = fetch_fn()
                disk_cache.api_cache().put(identity, bucket, cache_key, payload)
            except Exception:
                pass
            finally:
                with _refresh_lock:
                    _refreshing.discard(dedupe)

        try:
            executors.submit("pixiv-bg", _job)
        except Exception:
            with _refresh_lock:
                _refreshing.discard(dedupe)

    def _invalidate_cache(self, *buckets):
        """写操作成功后失效相关 API 缓存桶（bookmarks / detail / following / profile / list）。"""
        try:
            disk_cache.api_cache().invalidate(list(buckets))
        except Exception:
            pass

    def get(self, path, params=None, auth=False, error_kind=None, empty_list_body=False,
            fresh=False, no_cache=False):
        """GET 统一出口（自动限流/重试/错误分类/JSON 外壳校验 + API JSON 磁盘缓存 SWR）。"""
        return self._request_json("GET", path, params=params, auth=auth, error_kind=error_kind,
                                  empty_list_body=empty_list_body, fresh=fresh, no_cache=no_cache)

    def post(self, path, data=None, json_body=None, params=None, auth=True, error_kind=None,
             allow_list=False):
        """POST 统一出口（CSRF 头由 ``_headers`` 附带；登录写操作使用）。"""
        return self._request_json("POST", path, params=params, data=data, json_body=json_body,
                                  auth=auth, error_kind=error_kind, allow_list=allow_list)

    def _request_html(self, method, path, params=None, data=None, auth=True, csrf=None):
        """HTML 页面/表单统一出口（しおり等非 JSON 接口）：复用会话、Cookie、限流/重试与错误分类。

        ``auth=True`` 时附 Cookie（仅 ``.pixiv.net``）；跳转登录页按 ``auth_required`` 处理。
        """
        method_up = str(method or "GET").upper()
        url = self._url(path)
        pixiv_host = _is_pixiv_host(url)
        if auth and pixiv_host and not self.cookie_header:
            raise ProviderError(KIND_AUTH, "需要登录 Pixiv")
        headers = self._headers(auth=bool(auth) and pixiv_host, csrf=csrf)
        headers["Accept"] = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8"
        kwargs = {"params": params, "headers": headers}
        if data is not None:
            kwargs["data"] = data
        session = self._session_or_create()
        resp = net.request_with_retry(session, method_up, url, source="pixiv",
                                      conf=self.conf(), **kwargs)
        final_url = str(getattr(resp, "url", "") or url)
        if "accounts.pixiv.net" in final_url or "/login.php" in final_url or "/login?" in final_url:
            raise ProviderError(KIND_AUTH, "需要登录 Pixiv")
        return resp

    def _self_fields(self, lang="zh"):
        """``/ajax/user/self`` 解析：兼容顶层 fields、``body`` 包裹与 ``userData`` / 扁平结构。

        匿名时返回 ``userData=null`` 且顶层带 ``token``；登录后 ``userData`` 为当前用户信息。
        """
        payload = self.get("/ajax/user/self", params={"lang": lang}, auth=True,
                           error_kind=KIND_AUTH)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        data = payload.get("userData") if isinstance(payload.get("userData"), dict) else None
        if data is None and isinstance(body.get("userData"), dict):
            data = body.get("userData")
        if data is None:
            data = body if body else payload
        token = str(payload.get("token") or payload.get("csrf_token")
                    or body.get("token") or body.get("csrf_token") or "").strip()
        return body, data, token

    def user_self(self, lang="zh"):
        """当前登录用户摘要：``/ajax/user/self``（需登录 Cookie；未登录 userData=null）。

        响应结构以真机抓包为准，这里同时兼容顶层与 ``body.userData`` 包裹两种形态；
        CSRF token 不对外返回（由 :meth:`write_credentials` 内部使用）。
        """
        body, data, _token = self._self_fields(lang)
        image = _big_avatar_url(str(
            data.get("imageBig") or data.get("profileImgBig") or data.get("image")
            or data.get("profileImg") or data.get("profileImageUrl")
            or body.get("imageBig") or body.get("image") or "").replace("\\/", "/"))
        return {
            "user_id": str(data.get("userId") or data.get("id") or body.get("userId") or ""),
            "nickname": str(data.get("name") or data.get("nickname") or body.get("name") or ""),
            "image": image,
            "premium": bool(data.get("premium") or data.get("isPremium")),
        }

    def self_bundle(self, lang="zh"):
        """一次 ``/ajax/user/self`` 取全登录摘要 + 写凭据（user_id / nickname / avatar / premium / csrf）。"""
        body, data, token = self._self_fields(lang)
        uid = str(data.get("userId") or data.get("id") or body.get("userId") or "").strip()
        image = _big_avatar_url(str(
            data.get("imageBig") or data.get("profileImgBig") or data.get("image")
            or data.get("profileImg") or data.get("profileImageUrl")
            or body.get("imageBig") or body.get("image") or "").replace("\\/", "/"))
        if token and not self.csrf_token:
            self.csrf_token = token
        if uid and not self.user_id:
            self.user_id = uid
        return {
            "user_id": uid,
            "nickname": str(data.get("name") or data.get("nickname") or body.get("name") or ""),
            "image": image,
            "premium": bool(data.get("premium") or data.get("isPremium")),
            "csrf_token": self.csrf_token or token,
        }

    def write_credentials(self, lang="zh"):
        """读取登录写操作凭据（CSRF token 与用户 ID），仅保存在内存，不写日志/不外泄。"""
        body, data, token = self._self_fields(lang)
        uid = str(data.get("userId") or data.get("id") or body.get("userId") or "").strip()
        if token and not self.csrf_token:
            self.csrf_token = token
        if uid and not self.user_id:
            self.user_id = uid
        return {"csrf_token": self.csrf_token, "user_id": self.user_id}

    def _ensure_write_auth(self):
        """写操作前置：已挂 Cookie 且具备 CSRF token / 用户 ID（缺失时经 ``user/self`` 自动获取）。"""
        if not self.cookie_header:
            raise ProviderError(KIND_AUTH, "需要登录 Pixiv")
        if not self.csrf_token or not self.user_id:
            self.write_credentials()
        if not self.csrf_token or not self.user_id:
            raise ProviderError(KIND_AUTH, "无法获取 Pixiv 写操作凭据，请重新登录后再试")

    # ------------------------------------------------------------------
    # 2.1 作品详情 / 原图列表 / 动图
    # ------------------------------------------------------------------
    def illust_detail(self, work_id, lang="zh"):
        wid = _require_id(work_id, "作品 ID")
        payload = self.get("/ajax/illust/%s" % wid, params={"lang": lang},
                           error_kind=KIND_NOT_FOUND)
        body = payload.get("body")
        if not isinstance(body, dict) or not body:
            raise ProviderError(KIND_NOT_FOUND, "作品不存在：%s" % wid)
        return body

    def illust_pages(self, work_id, lang="zh"):
        """作品页面列表：``/ajax/illust/{id}/pages``。

        2026-12-27 登录态实测：R18 作品匿名请求 ``/pages`` 会 404，带登录 Cookie 才 200；
        因此统一附带登录态（未登录或非 pixiv 域名时 ``_headers`` 不会带 Cookie，CDN 图片仍不带）。
        """
        wid = _require_id(work_id, "作品 ID")
        payload = self.get("/ajax/illust/%s/pages" % wid, params={"lang": lang}, auth=True)
        body = payload.get("body")
        if not isinstance(body, list):
            raise ProviderError(KIND_NOT_FOUND, "作品页面列表不存在：%s" % wid)
        return [page for page in body if isinstance(page, dict)]

    def ugoira_meta(self, work_id, lang="zh"):
        """动图元数据（``/ajax/illust/{id}/ugoira_meta``）：src / originalSrc / frames。"""
        wid = _require_id(work_id, "动图 ID")
        payload = self.get("/ajax/illust/%s/ugoira_meta" % wid, params={"lang": lang},
                           auth=True, error_kind=KIND_NOT_FOUND)
        body = payload.get("body")
        if not isinstance(body, dict):
            raise ProviderError(KIND_NOT_FOUND, "动图元数据不存在：%s" % wid)
        frames = []
        for row in (body.get("frames") or []):
            if not isinstance(row, dict):
                continue
            frames.append({
                "file": str(row.get("file") or ""),
                "delay": _int(row.get("delay")),
            })
        return {
            "src": str(body.get("src") or ""),
            "original_src": str(body.get("originalSrc") or body.get("src") or ""),
            "mime_type": str(body.get("mime_type") or "image/jpeg"),
            "frames": frames,
        }

    def illust_recommend_init(self, work_id, limit=10, lang="zh"):
        wid = _require_id(work_id, "作品 ID")
        payload = self.get("/ajax/illust/%s/recommend/init" % wid,
                           params={"limit": max(1, int(limit)), "lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        items = [_illust_item(row) for row in (body.get("illusts") or []) if isinstance(row, dict)]
        return {
            "items": items,
            "next_ids": [str(x) for x in (body.get("nextIds") or [])],
            "details": body.get("details") if isinstance(body.get("details"), dict) else {},
        }

    def illust_recommend_batch(self, illust_ids, lang="zh"):
        ids = [str(x).strip() for x in (illust_ids or []) if str(x or "").strip()]
        if not ids:
            return []
        params = [("illust_ids[]", _require_id(x, "作品 ID")) for x in ids]
        params.append(("lang", lang))
        payload = self.get("/ajax/illust/recommend/illusts", params=params)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        raw = body.get("illusts")
        rows = _iter_works(raw)
        by_id = {}
        if isinstance(raw, dict):
            by_id = {str(k): v for k, v in raw.items() if isinstance(v, dict)}
        elif isinstance(rows, list):
            by_id = {str(row.get("id") or ""): row for row in rows}
        out = []
        for wid in ids:
            row = by_id.get(wid)
            if isinstance(row, dict):
                out.append(_illust_item(row))
        return out

    # ------------------------------------------------------------------
    # 2.2 搜索（分类端点 + 落地页/标签页头/联想）
    # ------------------------------------------------------------------
    def _search_params(self, word, order, mode, p, s_mode, lang, scd=None, ecd=None,
                       ai_type=None, type_value=None):
        params = {
            "word": word,
            "order": order,
            "mode": mode,
            "p": max(1, int(p)),
            "s_mode": s_mode,
            "lang": lang,
        }
        if type_value is not None:
            params["type"] = type_value
        if scd:
            params["scd"] = scd
        if ecd:
            params["ecd"] = ecd
        if ai_type is not None:
            params["ai_type"] = ai_type
        return params

    def search_artworks(self, word, order="date_d", mode="all", p=1, s_mode="s_tag",
                        type="all", scd=None, ecd=None, ai_type=None, lang="zh"):
        """关键词/标签搜索（插画+漫画+动图混合，60/页，最多 10 页）。"""
        params = self._search_params(word, order, mode, p, s_mode, lang, scd, ecd, ai_type,
                                     type_value=type)
        payload = self.get("/ajax/search/artworks/%s" % urllib.parse.quote(str(word or "")),
                           params=params)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        return _search_page(body.get("illustManga"), max(1, int(p)), SEARCH_PAGE_SIZE, _illust_item)

    def search_manga(self, word, order="date_d", mode="all", p=1, s_mode="s_tag",
                     scd=None, ecd=None, ai_type=None, lang="zh"):
        """漫画专属搜索（仅 illustType=1，60/页，最多 10 页）。"""
        params = self._search_params(word, order, mode, p, s_mode, lang, scd, ecd, ai_type)
        payload = self.get("/ajax/search/manga/%s" % urllib.parse.quote(str(word or "")),
                           params=params)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        return _search_page(body.get("manga"), max(1, int(p)), SEARCH_PAGE_SIZE, _illust_item)

    def search_novels(self, word, order="date_d", mode="all", p=1, s_mode="s_tag",
                      scd=None, ecd=None, ai_type=None, lang="zh"):
        """小说专属搜索（30/页，最多 10 页 → 300 条）。"""
        params = self._search_params(word, order, mode, p, s_mode, lang, scd, ecd, ai_type)
        payload = self.get("/ajax/search/novels/%s" % urllib.parse.quote(str(word or "")),
                           params=params)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        return _search_page(body.get("novel"), max(1, int(p)), NOVEL_SEARCH_PAGE_SIZE, _novel_item)

    def search_users(self, nick, p=1, lang="zh"):
        """用户（画师）搜索：``/ajax/search/users?nick=...&p=1&lang=zh``（需登录）。

        2026-12-27 登录态实测：``body.users`` 每页 10 条（无 total）；代表作缩略图在
        ``body.thumbnails.illust``（含 ``userId``，每位画师最多 4 条）。匿名请求返回 400，
        这里统一按需要登录处理，让界面走登录回退弹窗。
        """
        if not self.cookie_header:
            raise ProviderError(KIND_AUTH, "需要登录 Pixiv")
        page = max(1, int(p))
        keyword = str(nick or "").strip()
        if not keyword:
            return {"users": [], "page": page, "has_more": False}
        payload = self.get("/ajax/search/users",
                           params={"nick": keyword, "p": page, "lang": lang},
                           auth=True)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        rows = body.get("users") if isinstance(body.get("users"), list) else []
        works_by_user = {}
        for row in _thumbnail_rows(body, "illust"):
            uid = str(row.get("userId") or "").strip()
            if not uid:
                continue
            bucket = works_by_user.setdefault(uid, [])
            if len(bucket) < 4:
                bucket.append(_illust_item(row))
        users = []
        for row in rows:
            if not isinstance(row, dict):
                continue
            uid = str(row.get("userId") or "").strip()
            if not uid:
                continue
            users.append({
                "user_id": uid,
                "name": str(row.get("name") or ""),
                "account": str(row.get("pixivId") or ""),
                "avatar_url": _big_avatar_url(str(row.get("imageBig") or row.get("image") or "")),
                "comment": str(row.get("comment") or ""),
                "followed": bool(row.get("isFollowed")),
                "premium": bool(row.get("premium")),
                "works": works_by_user.get(uid, []),
            })
        return {"users": users, "page": page, "has_more": len(rows) >= USER_SEARCH_PAGE_SIZE}

    def search_top(self, word, lang="zh"):
        """搜索落地页：``/ajax/search/top/{word}``（插画/漫画/小说头部结果 + 热门/相关标签）。"""
        payload = self.get("/ajax/search/top/%s" % urllib.parse.quote(str(word or "")),
                           params={"lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}

        def _block(key, item_fn):
            block = body.get(key) if isinstance(body.get(key), dict) else {}
            rows = block.get("data") if isinstance(block.get("data"), list) else []
            return {
                "items": [item_fn(row) for row in rows if isinstance(row, dict)],
                "total": _int(block.get("total")),
            }

        popular = body.get("popular") if isinstance(body.get("popular"), dict) else {}
        return {
            "illust": _block("illust", _illust_item),
            "manga": _block("manga", _illust_item),
            "novel": _block("novel", _novel_item),
            "popular": {
                "recent": [_illust_item(row) for row in (popular.get("recent") or []) if isinstance(row, dict)],
                "permanent": [_illust_item(row) for row in (popular.get("permanent") or []) if isinstance(row, dict)],
            },
            "related_tags": [str(tag) for tag in (body.get("relatedTags") or []) if str(tag or "").strip()],
            "tag_translation": body.get("tagTranslation") if isinstance(body.get("tagTranslation"), dict) else {},
        }

    def search_tags(self, tag, lang="zh"):
        """标签页头：简介 / 面包屑 / 子标签。"""
        payload = self.get("/ajax/search/tags/%s" % urllib.parse.quote(str(tag or "")),
                           params={"lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        pixpedia = body.get("pixpedia") if isinstance(body.get("pixpedia"), dict) else None
        breadcrumbs = body.get("breadcrumbs") if isinstance(body.get("breadcrumbs"), dict) else {}

        def _crumbs(key):
            out = []
            for row in (breadcrumbs.get(key) or []):
                if not isinstance(row, dict):
                    continue
                out.append({
                    "tag": str(row.get("tag") or ""),
                    "translated": _translated(row.get("translation")),
                })
            return out

        return {
            "tag": str(body.get("tag") or tag or ""),
            "word": str(body.get("word") or ""),
            "pixpedia": {
                "abstract": str(pixpedia.get("abstract") or ""),
                "image": str(pixpedia.get("image") or ""),
                "id": pixpedia.get("id"),
                "yomigana": str(pixpedia.get("yomigana") or ""),
                "parent_tag": str(pixpedia.get("parentTag") or ""),
                "siblings_tags": [str(x) for x in (pixpedia.get("siblingsTags") or [])],
                "children_tags": [str(x) for x in (pixpedia.get("childrenTags") or [])],
                "tag": str(pixpedia.get("tag") or ""),
            } if pixpedia else None,
            "breadcrumbs": {"successor": _crumbs("successor"), "current": _crumbs("current")},
            "favorite_tags": [str(x) for x in (body.get("myFavoriteTags") or [])],
            "tag_translation": body.get("tagTranslation") if isinstance(body.get("tagTranslation"), dict) else {},
        }

    def search_suggestion(self, word="", lang="zh", fresh=False):
        """搜索联想：热门标签 / 推荐标签 / 推荐作品 / 缩略图表。"""
        payload = self.get("/ajax/search/suggestion",
                           params={"word": str(word or ""), "lang": lang}, fresh=fresh)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}

        def _tag_groups(key):
            block = body.get(key) if isinstance(body.get(key), dict) else {}
            out = {}
            for media in ("illust", "novel"):
                rows = block.get(media) if isinstance(block.get(media), list) else []
                out[media] = [{
                    "tag": str(row.get("tag") or ""),
                    "ids": [str(x) for x in (row.get("ids") or [])],
                } for row in rows if isinstance(row, dict)]
            return out

        thumbnails = [_illust_item(row) for row in (body.get("thumbnails") or [])
                      if isinstance(row, dict)]
        by_id = {item.id: item for item in thumbnails}
        recommended = body.get("recommendedIllusts") if isinstance(body.get("recommendedIllusts"), dict) else {}
        rec_ids = [str(x) for x in (recommended.get("ids") or [])]
        rec_items = [by_id[wid] for wid in rec_ids if wid in by_id]
        return {
            "popular_tags": _tag_groups("popularTags"),
            "recommend_tags": _tag_groups("recommendTags"),
            "recommend_by_tags": _tag_groups("recommendByTags"),
            "recommended_illusts": {"ids": rec_ids, "items": rec_items},
            "favorite_tags": [str(x) for x in (body.get("myFavoriteTags") or [])],
            "tag_translation": body.get("tagTranslation") if isinstance(body.get("tagTranslation"), dict) else {},
            "thumbnails": thumbnails,
        }

    # ------------------------------------------------------------------
    # 2.3 榜单与主页数据
    # ------------------------------------------------------------------
    def ranking(self, content="illust", mode="daily", p=1, date=None, lang="zh", fresh=False):
        """插画/漫画榜单：``/ranking.php?format=json``（50/页）。

        ``content``：``illust`` / ``manga``；``mode``：``daily|weekly|monthly|rookie|original``；
        ``date``（可选，``YYYYMMDD``）用于往期榜（Phase 4）。``original``（原创榜）为
        插画+漫画混合，始终按 ``content=all`` 请求。
        """
        content = str(content or "illust").strip().lower()
        if content not in ("illust", "manga"):
            raise ValueError("不支持的榜单类别：%s" % content)
        mode = str(mode or "daily").strip().lower()
        if mode not in ("daily", "weekly", "monthly", "rookie", "original"):
            raise ValueError("不支持的榜单周期：%s" % mode)
        page = max(1, int(p))
        # 实测：mode=original 时服务端只接受 content=all（传 illust/manga 会 404），
        # 且原创榜本身就是插画+漫画混合（50/页，rank_total=300）。
        params_content = "all" if mode == "original" else content
        params = {"mode": mode, "format": "json", "p": page, "lang": lang, "content": params_content}
        if date:
            params["date"] = str(date).strip()
        payload = self.get("/ranking.php", params=params, fresh=fresh)
        rows = payload.get("contents") if isinstance(payload.get("contents"), list) else []
        items = [_ranking_illust_item(row) for row in rows if isinstance(row, dict)]
        rank_total = _int(payload.get("rank_total"))
        last_page = (rank_total + RANKING_PAGE_SIZE - 1) // RANKING_PAGE_SIZE if rank_total else 0
        next_page = payload.get("next")
        has_more = bool(next_page)
        title = ""
        extra = {
            "content": str(payload.get("content") or content),
            "mode": str(payload.get("mode") or mode),
            "date": str(payload.get("date") or ""),
            "prev_date": str(payload.get("prev_date") or ""),
            "next_date": str(payload.get("next_date") or ""),
            "date_range_text": str(payload.get("date_range_text") or ""),
            "rank_total": rank_total,
            "prev": payload.get("prev") if payload.get("prev") is not False else None,
            "next": next_page if next_page is not False else None,
        }
        return SearchPage(items=items, total=rank_total, page=page, page_size=RANKING_PAGE_SIZE,
                          last_page=last_page, accessible_total=rank_total or None,
                          has_more=has_more, capped=False, extra=extra)

    def novel_ranking(self, mode="daily", p=1, date=None, lang="zh"):
        """小说榜单：``/ajax/ranking/novel``（50/页，日/周/月/新人）。"""
        mode = str(mode or "daily").strip().lower()
        if mode not in ("daily", "weekly", "monthly", "rookie"):
            raise ValueError("不支持的小说榜单周期：%s" % mode)
        page = max(1, int(p))
        params = {"mode": mode, "p": page, "lang": lang}
        if date:
            params["date"] = str(date).strip()
        payload = self.get("/ajax/ranking/novel", params=params, fresh=fresh)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        display = body.get("display_a") if isinstance(body.get("display_a"), dict) else {}
        if not display and isinstance(body.get("display_b"), dict):
            display = body.get("display_b")
        rows = _normalize_rank_rows(display.get("rank_a"))
        if not rows:
            rows = _normalize_rank_rows(display.get("rank_b"))
        items = [_ranking_novel_item(row) for row in rows]
        next_page = display.get("next")
        has_more = bool(next_page)
        extra = {
            "content": "novel",
            "mode": str(display.get("mode") or mode),
            "date": str(body.get("date") or ""),
            "start": str(body.get("start") or ""),
            "end": str(body.get("end") or ""),
            "h_title": str(body.get("h_title") or ""),
            "title": str(display.get("title") or ""),
            "prev_date": str(display.get("prev_date") or ""),
            "next_date": str(display.get("next_date") or ""),
            "next": next_page if next_page else None,
        }
        return SearchPage(items=items, total=0, page=page, page_size=RANKING_PAGE_SIZE,
                          last_page=0, accessible_total=None,
                          has_more=has_more, capped=False, extra=extra)

    # ------------------------------------------------------------------
    # 系列页（Task 5.3）：插画/漫画 `/ajax/series/{id}`、小说 `/ajax/novel/series/{id}`
    # + `/ajax/novel/series_content/{id}`；均匿名实测可用（2026-12-25）。
    # ------------------------------------------------------------------

    @staticmethod
    def _series_thumb_map(raw):
        """系列缩略图 → {作品 ID: {title,url,...}}；兼容 dict 与 list 两种形态。"""
        out = {}
        if isinstance(raw, dict):
            for key, value in raw.items():
                wid = str(key or "").strip()
                if not wid:
                    continue
                if isinstance(value, dict):
                    out[wid] = value
                elif isinstance(value, str):
                    out[wid] = {"url": value}
        elif isinstance(raw, list):
            for row in raw:
                if not isinstance(row, dict):
                    continue
                wid = str(row.get("id") or row.get("illustId") or row.get("novelId") or "").strip()
                if wid:
                    out[wid] = row
        return out

    def illust_series(self, series_id, p=1, lang="zh"):
        """插画 / 漫画系列：``/ajax/series/{seriesId}``（顺序 + 缩略图 + 标题，匿名可用）。"""
        sid = _require_id(series_id, "系列 ID")
        page_no = max(1, _int(p, 1))
        payload = self.get("/ajax/series/%s" % sid, params={"p": page_no, "lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        page = body.get("page") if isinstance(body.get("page"), dict) else {}
        meta_rows = body.get("illustSeries") if isinstance(body.get("illustSeries"), list) else []
        meta = meta_rows[0] if meta_rows and isinstance(meta_rows[0], dict) else {}
        users = body.get("users") if isinstance(body.get("users"), list) else []
        author = users[0] if users and isinstance(users[0], dict) else {}
        thumbs = body.get("thumbnails") if isinstance(body.get("thumbnails"), dict) else {}
        by_id = self._series_thumb_map(thumbs.get("illust"))
        works = []
        for row in page.get("series") or []:
            if not isinstance(row, dict):
                continue
            wid = str(row.get("workId") or "").strip()
            if not wid:
                continue
            item = by_id.get(wid) or {}
            sub = str(item.get("subCategory") or "").strip()
            works.append({
                "work_id": wid,
                "order": _int(row.get("order")),
                "title": str(item.get("title") or ""),
                "cover_url": str(item.get("url") or ""),
                "kind": "manga" if sub == "manga" or item.get("illustType") == 1 else "illust",
                "illust_type": _int(item.get("illustType")),
                "r18": _int(item.get("xRestrict")) > 0,
                "author": str(item.get("userName") or author.get("name") or ""),
                "author_id": str(item.get("userId") or meta.get("userId")
                                 or author.get("userId") or ""),
                "page_count": _int(item.get("pageCount") or item.get("page_count")),
            })
        works.sort(key=lambda row: row["order"] if row["order"] > 0 else 999999)
        cover_url = str(meta.get("url") or "")
        if not cover_url:
            cover_url = next((row["cover_url"] for row in works if row["cover_url"]), "")
        return {
            "series_id": sid,
            "title": str(meta.get("title") or ""),
            "description": str(meta.get("description") or meta.get("caption") or ""),
            "caption": str(meta.get("caption") or ""),
            "cover_url": cover_url,
            "author_id": str(meta.get("userId") or author.get("userId") or ""),
            "author_name": str(author.get("name") or ""),
            "author_image": str(_profile_image(author) or ""),
            "total": _int(page.get("total")) or len(works),
            "page": page_no,
            "is_watched": bool(page.get("isWatched")),
            "is_notifying": bool(page.get("isNotifying")),
            "works": works,
        }

    def novel_series(self, series_id, lang="zh"):
        """小说系列元数据：``/ajax/novel/series/{id}``（匿名可用）。"""
        sid = _require_id(series_id, "系列 ID")
        payload = self.get("/ajax/novel/series/%s" % sid, params={"lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        cover = body.get("cover")
        if isinstance(cover, dict):
            cover_url = str(cover.get("url") or "")
        else:
            cover_url = str(cover or "")
        return {
            "series_id": sid,
            "title": str(body.get("title") or ""),
            "description": str(body.get("caption") or ""),
            "caption": str(body.get("caption") or ""),
            "cover_url": cover_url,
            "author_id": str(body.get("userId") or ""),
            "author_name": str(body.get("userName") or ""),
            "author_image": str(body.get("profileImageUrl") or ""),
            "total": _int(body.get("publishedContentCount"))
            or _int(body.get("displaySeriesContentCount")),
            "r18": _int(body.get("xRestrict")) > 0,
            "is_original": bool(body.get("isOriginal")),
            "is_concluded": bool(body.get("isConcluded")),
            "is_watched": bool(body.get("isWatched")),
            "is_notifying": bool(body.get("isNotifying")),
            "tags": [str(tag) for tag in (body.get("tags") or []) if str(tag)],
            "works": [],
        }

    def novel_series_content(self, series_id, limit=10, last_order=0, order_by="asc", lang="zh"):
        """小说系列章节列表：``/ajax/novel/series_content/{id}``（匿名可用）。"""
        sid = _require_id(series_id, "系列 ID")
        size = max(1, min(30, _int(limit, 10)))
        order = order_by if order_by in ("asc", "desc") else "asc"
        payload = self.get("/ajax/novel/series_content/%s" % sid, params={
            "limit": size,
            "last_order": max(0, _int(last_order, 0)),
            "order_by": order,
            "lang": lang,
        })
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        page = body.get("page") if isinstance(body.get("page"), dict) else {}
        rows = page.get("seriesContents") if isinstance(page.get("seriesContents"), list) else []
        thumbs = body.get("thumbnails") if isinstance(body.get("thumbnails"), dict) else {}
        by_id = self._series_thumb_map(thumbs.get("novel"))
        works = []
        for row in rows:
            if not isinstance(row, dict):
                continue
            nid = str(row.get("id") or "").strip()
            if not nid:
                continue
            series_info = row.get("series") if isinstance(row.get("series"), dict) else {}
            thumb = by_id.get(nid) or {}
            works.append({
                "work_id": nid,
                "order": _int(series_info.get("contentOrder")),
                "title": str(row.get("title") or ""),
                "cover_url": str(thumb.get("url") or ""),
                "kind": "novel",
                "r18": _int(row.get("xRestrict")) > 0,
                "word_count": _int(row.get("wordCount")),
                "reading_time": _int(row.get("readingTime")),
                "bookmark_count": _int(row.get("bookmarkCount")),
                "create_date": str(row.get("createDate") or ""),
            })
        last_order = works[-1]["order"] if works else max(0, _int(last_order, 0))
        return {
            "works": works,
            "last_order": last_order,
            "has_more": len(works) >= size,
        }

    def top_manga(self, mode="all", lang="zh"):
        """漫画主页：``/ajax/top/manga`` 的 ranking/tags/genreTags/editorRecommend 等。"""
        payload = self.get("/ajax/top/manga", params={"mode": mode, "lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        page = body.get("page") if isinstance(body.get("page"), dict) else {}
        thumbs = body.get("thumbnails") if isinstance(body.get("thumbnails"), dict) else {}
        illust_rows = _iter_works(thumbs.get("illust"))
        by_id = {}
        for row in illust_rows:
            item = _illust_item(row)
            if item.id:
                by_id[item.id] = item

        def _resolve(ref_id, rank=None):
            item = by_id.get(str(ref_id or ""))
            if item is not None and rank is not None:
                extra = dict(item.extra or {})
                extra["rank"] = _int(rank)
                item = replace(item, extra=extra)
            return item

        ranking = page.get("ranking") if isinstance(page.get("ranking"), dict) else {}
        rank_items = []
        for ref in (ranking.get("items") or []):
            if not isinstance(ref, dict):
                continue
            wid = str(ref.get("id") or "")
            item = _resolve(wid, ref.get("rank"))
            if item is not None:
                rank_items.append(item)
            elif wid:
                rank_items.append(WorkItem(source="pixiv", id=wid, kind=KIND_MANGA,
                                           extra={"rank": _int(ref.get("rank"))}))

        tags = []
        for row in (page.get("tags") or []):
            if not isinstance(row, dict):
                continue
            ids = [str(x) for x in (row.get("ids") or [])]
            resolved = [item for item in (_resolve(wid) for wid in ids) if item is not None]
            tags.append({"tag": str(row.get("tag") or ""), "ids": ids, "items": resolved})

        genre_tags = []
        for row in (page.get("genreTags") or []):
            if not isinstance(row, dict):
                continue
            genre_tags.append({
                "primary": str(row.get("primary") or ""),
                "secondary": str(row.get("secondary") or ""),
                "word": str(row.get("word") or ""),
                "class": str(row.get("class") or ""),
            })

        editor = []
        for row in (page.get("editorRecommend") or []):
            if not isinstance(row, dict):
                continue
            wid = str(row.get("illustId") or "")
            editor.append({
                "work": _resolve(wid),
                "illust_id": wid,
                "comment": str(row.get("comment") or ""),
            })

        def _plain_list(key):
            out = []
            for row in (page.get(key) or []):
                if isinstance(row, dict) and ("illustType" in row or "pageCount" in row):
                    out.append(_illust_item(row))
                elif isinstance(row, dict) and row.get("id"):
                    item = _resolve(row.get("id"))
                    if item is not None:
                        out.append(item)
                elif isinstance(row, (str, int)):
                    item = _resolve(row)
                    if item is not None:
                        out.append(item)
            return out

        return {
            "ranking": {"date": str(ranking.get("date") or ""), "items": rank_items},
            "tags": tags,
            "genre_tags": genre_tags,
            "editor_recommend": editor,
            "recommend": _plain_list("recommend"),
            "follow": _plain_list("follow"),
            "mypixiv": _plain_list("mypixiv"),
        }

    def top_novel(self, mode="all", lang="zh"):
        """小说主页：``/ajax/top/novel`` 的 ranking/recommend/newNovels/tagList 等。"""
        payload = self.get("/ajax/top/novel", params={"mode": mode, "lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        page = body.get("page") if isinstance(body.get("page"), dict) else {}
        thumbs = body.get("thumbnails") if isinstance(body.get("thumbnails"), dict) else {}
        by_id = {}
        for row in _iter_works(thumbs.get("novel")):
            item = _novel_item(row)
            if item.id:
                by_id[item.id] = item

        def _resolve(ref_id, rank=None):
            wid = str(ref_id or "")
            item = by_id.get(wid)
            if item is None and wid:
                item = WorkItem(source="pixiv", id=wid, kind=KIND_NOVEL)
            if item is not None and rank is not None:
                extra = dict(item.extra or {})
                extra["rank"] = _int(rank)
                item = replace(item, extra=extra)
            return item

        ranking = page.get("ranking") if isinstance(page.get("ranking"), dict) else {}
        rank_items = []
        for ref in (ranking.get("items") or []):
            if not isinstance(ref, dict):
                continue
            item = _resolve(ref.get("id"), ref.get("rank"))
            if item is not None:
                rank_items.append(item)

        recommend = page.get("recommend") if isinstance(page.get("recommend"), dict) else {}
        rec_ids = [str(x) for x in (recommend.get("ids") or [])]
        rec_items = [item for item in (_resolve(wid) for wid in rec_ids) if item is not None]

        new_ids = [str(x) for x in (page.get("newNovels") or [])]
        new_items = [item for item in (_resolve(wid) for wid in new_ids) if item is not None]

        editor = []
        for row in (page.get("editorRecommend") or []):
            if not isinstance(row, dict):
                continue
            wid = str(row.get("novelId") or "")
            editor.append({
                "work": by_id.get(wid) or (WorkItem(source="pixiv", id=wid, kind=KIND_NOVEL) if wid else None),
                "novel_id": wid,
                "comment": str(row.get("comment") or ""),
            })

        tag_list = []
        for row in (page.get("tagList") or []):
            if not isinstance(row, dict):
                continue
            tag_list.append({
                "tag": str(row.get("tag") or ""),
                "translated_name": str(row.get("translatedName") or ""),
                "novel_count": _int(row.get("novelCount")),
            })

        tags = []
        for row in (page.get("tags") or []):
            if not isinstance(row, dict):
                continue
            ids = [str(x) for x in (row.get("ids") or [])]
            resolved = [item for item in (_resolve(wid) for wid in ids) if item is not None]
            tags.append({"tag": str(row.get("tag") or ""), "ids": ids, "items": resolved})

        return {
            "ranking": {"date": str(ranking.get("date") or ""), "items": rank_items},
            "recommend": {"ids": rec_ids, "items": rec_items},
            "new_novels": new_items,
            "tag_list": tag_list,
            "editor_recommend": editor,
            "gender_ranking": page.get("genderRanking") if isinstance(page.get("genderRanking"), dict) else {},
            "popular_series_ids": [str(x) for x in (page.get("popularSeriesIds") or [])],
            "tags": tags,
            "date_range": {"start": str(body.get("start") or ""), "end": str(body.get("end") or "")},
        }

    def illust_discovery(self, mode="all", limit=10, lang="zh", fresh=False):
        """插画发现流（匿名每次随机 10 条）：``/ajax/illust/discovery``。"""
        payload = self.get("/ajax/illust/discovery",
                           params={"mode": mode, "limit": max(1, int(limit)), "lang": lang},
                           fresh=fresh)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        rows = body.get("illusts") if isinstance(body.get("illusts"), list) else []
        return [_illust_item(row) for row in rows if isinstance(row, dict)]

    def top_illust(self, mode="all", lang="zh"):
        """登录后插画主页顶部流：``GET /ajax/top/illust``（匿名 400）。

        2026-12-27 登录态实测：数据在 ``body.thumbnails.illust``，但一次返回约 600+ 条、
        1.7MB 且耗时约 7 秒，移动端首页不直接拉取（见 ``bridge.pixiv_home_illust``）。
        """
        payload = self.get("/ajax/top/illust", params={"mode": mode, "lang": lang})
        rows = _extract_illust_rows(payload.get("body"))
        return [_illust_item(row) for row in rows]

    def discovery_artworks(self, mode="all", limit=10, lang="zh", fresh=False):
        """登录后个性化推荐：``GET /ajax/discovery/artworks``（匿名 401）。

        2026-12-27 登录态实测：数据在 ``body.thumbnails.illust``（条数 = ``limit``）。
        """
        payload = self.get("/ajax/discovery/artworks",
                           params={"mode": mode, "limit": max(1, int(limit)), "lang": lang},
                           fresh=fresh)
        rows = _extract_illust_rows(payload.get("body"))
        return [_illust_item(row) for row in rows]

    def novel_discovery(self, mode="all", limit=60, lang="zh"):
        """小说发现流（≤60 条）：``/ajax/novel/discovery``。"""
        payload = self.get("/ajax/novel/discovery",
                           params={"mode": mode, "limit": max(1, int(limit)), "lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        rows = body.get("novels") if isinstance(body.get("novels"), list) else []
        return [_novel_item(row) for row in rows if isinstance(row, dict)]

    # ------------------------------------------------------------------
    # 2.4 小说详情 / 相关推荐
    # ------------------------------------------------------------------
    def novel_detail(self, work_id, lang="zh"):
        wid = _require_id(work_id, "小说 ID")
        payload = self.get("/ajax/novel/%s" % wid, params={"lang": lang},
                           error_kind=KIND_NOT_FOUND)
        body = payload.get("body")
        if not isinstance(body, dict) or not body:
            raise ProviderError(KIND_NOT_FOUND, "小说不存在：%s" % wid)
        embedded = body.get("textEmbeddedImages")
        embedded = embedded if isinstance(embedded, dict) else {}
        content = str(body.get("content") or "")
        blocks = parse_novel_content(content, embedded)
        character_count = _int(body.get("characterCount"))
        word_count = _int(body.get("wordCount"))
        text_count = _int(body.get("textCount"), character_count) or character_count
        bookmark_data = body.get("bookmarkData")
        like_data = body.get("likeData")
        return NovelDetail(
            source="pixiv",
            id=str(body.get("id") or wid),
            title=str(body.get("title") or ""),
            author=str(body.get("userName") or ""),
            author_id=str(body.get("userId") or ""),
            content=content,
            text_blocks=blocks,
            embedded_images=embedded,
            word_count=word_count,
            character_count=character_count,
            text_count=text_count,
            reading_time=_int(body.get("readingTime")),
            pages=_int(body.get("pageCount")),
            cover_url=str(body.get("coverUrl") or ""),
            description=str(body.get("description") or ""),
            tags=_tags_from_detail(body.get("tags")),
            is_r18=_int(body.get("xRestrict")) > 0,
            is_login_only=bool(body.get("isLoginOnly")),
            created_at=str(body.get("createDate") or ""),
            extra={
                "restrict": _int(body.get("restrict")),
                "genre": str(body.get("genre") or ""),
                "language": str(body.get("language") or ""),
                "is_original": bool(body.get("isOriginal")),
                "is_bungei": bool(body.get("isBungei")),
                "bookmark_count": _int(body.get("bookmarkCount")),
                "like_count": _int(body.get("likeCount")),
                "view_count": _int(body.get("viewCount")),
                "comment_count": _int(body.get("commentCount")),
                "bookmarked": bool(bookmark_data.get("isBookmarked")) if isinstance(bookmark_data, dict) else bool(bookmark_data),
                "bookmark_id": str(bookmark_data.get("id") or "") if isinstance(bookmark_data, dict) else "",
                "liked": bool(like_data),
                "series_nav": body.get("seriesNavData"),
                "user_novels": body.get("userNovels") if isinstance(body.get("userNovels"), dict) else {},
                "ai_type": body.get("aiType"),
                "upload_date": str(body.get("uploadDate") or ""),
                "comment_off": bool(body.get("commentOff")),
            },
        )

    def novel_recommend_init(self, work_id, limit=10, lang="zh"):
        wid = _require_id(work_id, "小说 ID")
        payload = self.get("/ajax/novel/%s/recommend/init" % wid,
                           params={"limit": max(1, int(limit)), "lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        items = [_novel_item(row) for row in (body.get("novels") or []) if isinstance(row, dict)]
        return {
            "items": items,
            "next_ids": [str(x) for x in (body.get("nextIds") or [])],
            "details": body.get("details") if isinstance(body.get("details"), dict) else {},
        }

    def novel_recommend_batch(self, novel_ids, lang="zh"):
        ids = [str(x).strip() for x in (novel_ids or []) if str(x or "").strip()]
        if not ids:
            return []
        params = [("novelIds[]", _require_id(x, "小说 ID")) for x in ids]
        params.append(("lang", lang))
        payload = self.get("/ajax/novel/recommend/novels", params=params)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        raw = body.get("novels")
        rows = _iter_works(raw)
        by_id = {}
        if isinstance(raw, dict):
            by_id = {str(k): v for k, v in raw.items() if isinstance(v, dict)}
        elif isinstance(rows, list):
            by_id = {str(row.get("id") or ""): row for row in rows}
        out = []
        for wid in ids:
            row = by_id.get(wid)
            if isinstance(row, dict):
                out.append(_novel_item(row))
        return out

    # ------------------------------------------------------------------
    # 2.4 画师 / 用户数据
    # ------------------------------------------------------------------
    def user_info(self, uid, full=1, lang="zh"):
        """画师概览：``/ajax/user/{uid}?full=1``（粉丝数该接口未提供 → ``followers=None``）。"""
        user_id = _require_id(uid, "用户 ID")
        payload = self.get("/ajax/user/%s" % user_id,
                           params={"full": int(full), "lang": lang})
        body = payload.get("body")
        if not isinstance(body, dict) or not body:
            raise ProviderError(KIND_NOT_FOUND, "用户不存在：%s" % user_id)
        background_raw = body.get("background")
        background_url = (str(background_raw.get("url") or "")
                          if isinstance(background_raw, dict) else str(background_raw or ""))
        image_big = _big_avatar_url(str(body.get("imageBig") or body.get("image") or ""))
        return UserProfile(
            source="pixiv",
            id=str(body.get("userId") or user_id),
            name=str(body.get("name") or ""),
            account=str(body.get("pixivId") or ""),
            avatar_url=image_big,
            background_url=background_url,
            comment=str(body.get("comment") or ""),
            webpage=str(body.get("webpage") or ""),
            following=_int(body.get("following")),
            followers=None,
            works=0,
            premium=bool(body.get("premium")),
            followed=bool(body.get("isFollowed")),
            extra={
                "image_big": image_big,
                "comment_html": str(body.get("commentHtml") or ""),
                "social": body.get("social") if isinstance(body.get("social"), dict) else {},
                "mypixiv_count": _int(body.get("mypixivCount")),
                "followed_back": bool(body.get("followedBack")),
                "official": bool(body.get("official")),
                "partial": _int(body.get("partial")),
                "region": body.get("region") if isinstance(body.get("region"), dict) else {},
                "gender": str(((body.get("gender") or {}) if isinstance(body.get("gender"), dict) else {}).get("name") or ""),
                "birth_day": str(((body.get("birthDay") or {}) if isinstance(body.get("birthDay"), dict) else {}).get("name") or ""),
                "job": str(((body.get("job") or {}) if isinstance(body.get("job"), dict) else {}).get("name") or ""),
            },
        )

    def _user_works(self, uid, category, tag, offset, limit, item_fn, lang):
        user_id = _require_id(uid, "用户 ID")
        offset = max(0, int(offset))
        limit = max(1, min(int(limit or USER_WORKS_PAGE_SIZE), 200))
        params = {"tag": str(tag or ""), "offset": offset, "limit": limit, "lang": lang}
        payload = self.get("/ajax/user/%s/%s/tag" % (user_id, category), params=params)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        rows = _iter_works(body.get("works"))
        items = [item_fn(row) for row in rows]
        total = _int(body.get("total"))
        page = offset // limit + 1
        has_more = (offset + len(items)) < total if total else bool(items)
        return SearchPage(items=items, total=total, page=page, page_size=limit,
                          last_page=0, accessible_total=total or None,
                          has_more=has_more, capped=False,
                          extra={"offset": offset, "limit": limit, "tag": str(tag or ""),
                                 "category": category})

    def user_illustmanga_tag(self, uid, tag="", offset=0, limit=USER_WORKS_PAGE_SIZE, lang="zh"):
        """画师作品分页（插画+漫画；``tag`` 留空=全部）。匿名可用。"""
        return self._user_works(uid, "illustmanga", tag, offset, limit, _illust_item, lang)

    def user_illusts_tag(self, uid, tag="", offset=0, limit=USER_WORKS_PAGE_SIZE, lang="zh"):
        """画师插画分页（``/ajax/user/{uid}/illusts/tag``，仅插画）。匿名可用。"""
        return self._user_works(uid, "illusts", tag, offset, limit, _illust_item, lang)

    def user_manga_tag(self, uid, tag="", offset=0, limit=USER_WORKS_PAGE_SIZE, lang="zh"):
        """画师漫画分页（``/ajax/user/{uid}/manga/tag``，仅 illustType=1）。"""
        return self._user_works(uid, "manga", tag, offset, limit, _illust_item, lang)

    def user_novels_tag(self, uid, tag="", offset=0, limit=USER_WORKS_PAGE_SIZE, lang="zh"):
        """画师小说分页（``/ajax/user/{uid}/novels/tag``）。"""
        return self._user_works(uid, "novels", tag, offset, limit, _novel_item, lang)

    def user_tags(self, uid, lang="zh"):
        """画师标签云：``/ajax/user/{uid}/illustmanga/tags``。"""
        user_id = _require_id(uid, "用户 ID")
        payload = self.get("/ajax/user/%s/illustmanga/tags" % user_id, params={"lang": lang})
        rows = payload.get("body") if isinstance(payload.get("body"), list) else []
        out = []
        for row in rows:
            if not isinstance(row, dict):
                continue
            out.append({
                "tag": str(row.get("tag") or ""),
                "translated": str(row.get("tag_translation") or ""),
                "yomigana": str(row.get("tag_yomigana") or ""),
                "count": _int(row.get("cnt")),
            })
        return out

    def user_works_latest(self, uid, lang="zh"):
        """最新投稿：``/ajax/user/{uid}/works/latest``（响应里仅前几条带完整详情）。"""
        user_id = _require_id(uid, "用户 ID")
        payload = self.get("/ajax/user/%s/works/latest" % user_id, params={"lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        illusts = []
        raw_illusts = body.get("illusts")
        if isinstance(raw_illusts, dict):
            rows = [row for row in raw_illusts.values() if isinstance(row, dict)]
        elif isinstance(raw_illusts, list):
            rows = [row for row in raw_illusts if isinstance(row, dict)]
        else:
            rows = []
        illusts = [_illust_item(row) for row in rows]
        novels = [_novel_item(row) for row in _iter_works(body.get("novels"))]
        return {"illusts": illusts, "novels": novels}

    def user_profile_top(self, uid, lang="zh"):
        """画师首屏作品：``/ajax/user/{uid}/profile/top``（24 插画 + 2 漫画）。"""
        user_id = _require_id(uid, "用户 ID")
        payload = self.get("/ajax/user/%s/profile/top" % user_id, params={"lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        illust_rows = body.get("illusts")
        if isinstance(illust_rows, dict):
            illust_rows = [row for row in illust_rows.values() if isinstance(row, dict)]
        elif isinstance(illust_rows, list):
            illust_rows = [row for row in illust_rows if isinstance(row, dict)]
        else:
            illust_rows = []
        return {
            "illusts": [_illust_item(row) for row in illust_rows],
            "manga": [_illust_item(row) for row in _iter_works(body.get("manga"))],
            "novels": [_novel_item(row) for row in _iter_works(body.get("novels"))],
        }

    def user_profile_all(self, uid, lang="zh"):
        """画师全部作品 ID：``/ajax/user/{uid}/profile/all``。"""
        user_id = _require_id(uid, "用户 ID")
        payload = self.get("/ajax/user/%s/profile/all" % user_id, params={"lang": lang})
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        raw_illusts = body.get("illusts")
        illust_ids = list(raw_illusts.keys()) if isinstance(raw_illusts, dict) else [
            str(row.get("id") or row) for row in (raw_illusts or []) if row
        ]
        raw_manga = body.get("manga")
        manga_ids = list(raw_manga.keys()) if isinstance(raw_manga, dict) else [
            str(row.get("id") or row) for row in (raw_manga or []) if row
        ]
        raw_novels = body.get("novels")
        novel_ids = list(raw_novels.keys()) if isinstance(raw_novels, dict) else [
            str(row.get("id") or row) for row in (raw_novels or []) if row
        ]
        bookmark_count = body.get("bookmarkCount") if isinstance(body.get("bookmarkCount"), dict) else {}
        return {
            "illust_ids": [str(x) for x in illust_ids],
            "manga_ids": [str(x) for x in manga_ids],
            "novel_ids": [str(x) for x in novel_ids],
            "bookmark_count": {
                "public": _int(bookmark_count.get("public")),
                "private": _int(bookmark_count.get("private")),
            },
        }

    def user_illusts_batch(self, uid, illust_ids, lang="zh"):
        """批量取画师作品详情：``/ajax/user/{uid}/illusts?ids[]=``（数组参数）。"""
        user_id = _require_id(uid, "用户 ID")
        ids = [str(x).strip() for x in (illust_ids or []) if str(x or "").strip()]
        if not ids:
            return []
        params = [("ids[]", _require_id(x, "作品 ID")) for x in ids]
        params.append(("lang", lang))
        payload = self.get("/ajax/user/%s/illusts" % user_id, params=params)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        out = []
        for wid in ids:
            row = body.get(wid)
            if isinstance(row, dict):
                out.append(_illust_item(row))
        return out

    def user_profile_illusts(self, uid, illust_ids, work_category="illustManga", lang="zh"):
        """批量取画师作品（``profile/illusts``，数组参数 ``ids[]`` + ``work_category``）。"""
        user_id = _require_id(uid, "用户 ID")
        ids = [str(x).strip() for x in (illust_ids or []) if str(x or "").strip()]
        if not ids:
            return []
        params = [("ids[]", _require_id(x, "作品 ID")) for x in ids]
        params.append(("work_category", str(work_category or "illustManga")))
        params.append(("is_first_page", "1"))
        params.append(("lang", lang))
        payload = self.get("/ajax/user/%s/profile/illusts" % user_id, params=params)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        raw = body.get("works")
        by_id = {}
        if isinstance(raw, dict):
            by_id = {str(k): v for k, v in raw.items() if isinstance(v, dict)}
            for row in raw.values():
                if isinstance(row, dict) and row.get("id"):
                    by_id.setdefault(str(row.get("id")), row)
        else:
            for row in _iter_works(raw):
                by_id[str(row.get("id") or "")] = row
        out = []
        for wid in ids:
            row = by_id.get(wid)
            if isinstance(row, dict):
                out.append(_illust_item(row))
        return out

    # ------------------------------------------------------------------
    # 2.5 服务端书签（Task 3.7；均需登录 Cookie，响应结构与参数枚举待登录态抓包校准）
    # ------------------------------------------------------------------
    def _bookmark_category(self, kind):
        k = str(kind or "illust").strip().lower()
        if k in ("illust", "illusts", "artwork", "artworks", "manga"):
            return "illusts"
        if k in ("novel", "novels"):
            return "novels"
        raise ValueError("不支持的书签类型：%s" % kind)

    def user_bookmarks(self, uid, kind="illust", tag="", offset=0, limit=BOOKMARK_PAGE_SIZE,
                       work_tag="", order="", bm="", rest="show", lang="zh"):
        """服务端书签列表（需登录）：``/ajax/user/{uid}/illusts|novels/bookmarks``。

        2026-12-27 登录态实测确认：官方 Web 参数为 ``tag/offset/limit/rest=show/order=desc|asc/mode=all``
        （缺 ``mode=all`` 或 ``order=date_d`` 会 400；``rest=public|private`` 也 400）；
        周期筛选参数为官方 ``bm=YYYYMM``（收藏时间），原 ``start_date/end_date`` 被服务端忽略已移除。
        ``kind``：``illust``（插画+漫画）或 ``novel``。
        """
        user_id = _require_id(uid, "用户 ID")
        category = self._bookmark_category(kind)
        offset = max(0, int(offset))
        limit = max(1, min(int(limit or BOOKMARK_PAGE_SIZE), 200))
        order_raw = str(order or "").strip().lower()
        order_val = {
            "latest": "desc",
            "oldest": "asc",
            "desc": "desc",
            "asc": "asc",
            "date_d": "desc",
            "date_a": "asc",
        }.get(order_raw, order_raw or "desc")
        bm_text = str(bm or "").strip()
        if bm_text and not re.match(r"^\d{6}$", bm_text):
            raise ValueError("收藏时间格式应为 YYYYMM：%s" % bm_text)
        params = {
            "tag": str(tag or ""),
            "offset": offset,
            "limit": limit,
            "rest": "show",
            "order": order_val,
            "mode": "all",
            "lang": lang,
        }
        if str(work_tag or "").strip():
            params["work_tag"] = str(work_tag).strip()
        if bm_text:
            params["bm"] = bm_text
        payload = self.get("/ajax/user/%s/%s/bookmarks" % (user_id, category),
                           params=params, auth=True)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        raw = body.get(category)
        if raw is None:
            raw = body.get("works") if body.get("works") is not None else body.get("data")
        rows = _iter_works(raw)
        item_fn = _illust_item if category == "illusts" else _novel_item
        items = [item_fn(row) for row in rows if str(row.get("id") or "").strip()]
        total = _int(body.get("total"))
        has_more = (offset + len(items)) < total if total > 0 else len(items) >= limit
        return SearchPage(items=items, total=total, page=offset // limit + 1, page_size=limit,
                          last_page=0, accessible_total=total or None, has_more=has_more,
                          capped=False,
                          extra={"offset": offset, "limit": limit, "tag": str(tag or ""),
                                 "work_tag": str(work_tag or ""), "order": str(order or ""),
                                 "category": category, "rest": str(rest or "show"),
                                 "bm": bm_text})

    def bookmark_tags(self, uid, kind="illust", lang="zh"):
        """书签标签（需登录）：``/ajax/user/{uid}/illusts|novels/bookmark/tags``。"""
        user_id = _require_id(uid, "用户 ID")
        category = self._bookmark_category(kind)
        payload = self.get("/ajax/user/%s/%s/bookmark/tags" % (user_id, category),
                           params={"lang": lang}, auth=True)
        return _bookmark_tag_rows(payload.get("body"))

    # ------------------------------------------------------------------
    # 2.5.1 官方「しおり」书签（小说 marker，需登录；2026-12-28 登录态实测校准）
    # ------------------------------------------------------------------
    @staticmethod
    def _html_text(raw):
        return re.sub(r"\s+", " ", html.unescape(re.sub(r"<[^>]+>", "", str(raw or "")))).strip()

    def _parse_novel_markers(self, page):
        """解析 ``/novel/marker_all.php`` 的 ``ul.novel-items > li > section._novel-item``。"""
        items = []
        seen = set()
        for block in re.split(r"(?=<li\b)", str(page or "")):
            if "_novel-item" not in block and "/novel/show.php?id=" not in block:
                continue
            novel_m = re.search(r'href="/novel/show\.php\?id=(\d+)"', block)
            if not novel_m:
                continue
            novel_id = novel_m.group(1)
            if novel_id in seen:
                continue
            seen.add(novel_id)
            cover_m = re.search(r'data-src="([^"]+)"', block)
            cover_url = html.unescape(cover_m.group(1)) if cover_m else ""
            if not cover_url or cover_url.startswith("data:"):
                src_m = re.search(r'<img[^>]*\ssrc="(https?://[^"]+)"', block)
                cover_url = html.unescape(src_m.group(1)) if src_m else ""
            title_m = re.search(r'<h1[^>]*class="[^"]*title[^"]*"[^>]*>(.*?)</h1>', block, re.S)
            title = self._html_text(title_m.group(1)) if title_m else ""
            if not title:
                alt_m = re.search(r'<img[^>]*\salt="([^"]*)"', block)
                if alt_m:
                    alt = html.unescape(alt_m.group(1))
                    title = alt.split("/", 1)[0].strip() if "/" in alt else alt.strip()
            series_id = ""
            series_title = ""
            series_m = re.search(
                r'<a[^>]*class="[^"]*series-title[^"]*"[^>]*href="/novel/series/(\d+)"[^>]*>(.*?)</a>',
                block, re.S)
            if series_m:
                series_id = series_m.group(1)
                series_title = self._html_text(series_m.group(2))
            else:
                series_m = re.search(
                    r'<a[^>]*href="/novel/series/(\d+)"[^>]*class="[^"]*series-title[^"]*"[^>]*>(.*?)</a>',
                    block, re.S)
                if series_m:
                    series_id = series_m.group(1)
                    series_title = self._html_text(series_m.group(2))
            if not series_id:
                sid_m = re.search(r'href="/novel/series/(\d+)"', block)
                series_id = sid_m.group(1) if sid_m else ""
            chars_m = re.search(r'<div[^>]*class="[^"]*chars[^"]*"[^>]*>(.*?)</div>', block, re.S)
            char_text = self._html_text(chars_m.group(1)) if chars_m else ""
            digits = re.sub(r"[^\d]", "", char_text)
            char_count = int(digits) if digits else 0
            uid_m = re.search(r'data-user-id="(\d+)"', block)
            author_id = uid_m.group(1) if uid_m else ""
            delete_m = re.search(
                r'href="([^"]*novel/marker_all\.php\?[^"]*mode=delete[^"]*)"', block)
            delete_url = html.unescape(delete_m.group(1)) if delete_m else ""
            marker_id = novel_id
            tt = ""
            if delete_url:
                query = urllib.parse.urlsplit(delete_url).query
                qs = urllib.parse.parse_qs(query)
                marker_id = str((qs.get("marker_id") or [novel_id])[0])
                tt = str((qs.get("tt") or [""])[0])
            items.append({
                "novel_id": novel_id,
                "id": novel_id,
                "title": title,
                "series_title": series_title,
                "series_id": series_id,
                "cover_url": cover_url,
                "char_count": char_count,
                "author_id": author_id,
                "marker_id": marker_id,
                "tt": tt,
            })
        return items

    def novel_markers(self):
        """しおり列表（需登录）：``GET /novel/marker_all.php``（官方旧版服务端渲染 HTML）。"""
        resp = self._request_html("GET", "/novel/marker_all.php", auth=True, csrf=False)
        return self._parse_novel_markers(getattr(resp, "text", ""))

    def novel_marker_save(self, novel_id, page=1):
        """新增/更新しおり（需登录，2026-12-28 实测校准）：
        ``POST /novel/rpc_marker.php`` form ``mode=save&i_id={novel_id}&u_id={self_uid}&page={page}``。

        实测 ``page=1`` 新增成功并返回 ``{"page": 1}``；``page=0`` 疑似取消但未实测，
        移除统一走 :meth:`novel_marker_delete`（页面删除链接）。
        """
        wid = _require_id(novel_id, "小说 ID")
        self._ensure_write_auth()
        page_num = max(1, _int(page, 1))
        payload = self.post("/novel/rpc_marker.php", data={
            "mode": "save", "i_id": wid, "u_id": str(self.user_id), "page": str(page_num),
        }, auth=True)
        body = self._body_dict(payload)
        return {"saved": True, "novel_id": wid, "page": _int(body.get("page"), page_num)}

    def novel_marker_delete(self, marker_id, tt=""):
        """删除しおり（需登录，2026-12-28 实测校准）：
        ``GET /novel/marker_all.php?mode=delete&marker_id=&tt=&rp=1``（需页面删除链接的 tt）。
        """
        mid = str(marker_id or "").strip()
        if not mid:
            raise ValueError("书签 ID 为空")
        if not self.cookie_header:
            raise ProviderError(KIND_AUTH, "需要登录 Pixiv")
        token = str(tt or "").strip()
        if not token:
            raise ValueError("书签删除参数缺失")
        self._request_html("GET", "/novel/marker_all.php", params={
            "mode": "delete", "marker_id": mid, "tt": token, "rp": 1,
        }, auth=True, csrf=False)
        return {"deleted": True, "marker_id": mid}

    # ------------------------------------------------------------------
    # 2.6 服务端收藏（Task 3.8；候选 Collection 口径，需登录，真实口径与响应结构待登录态抓包校准）
    # ------------------------------------------------------------------
    def user_collection_bookmarks(self, uid, kind="illust", offset=0, limit=BOOKMARK_PAGE_SIZE, lang="zh"):
        """服务端收藏列表（需登录，候选 Collection 口径）：``/ajax/user/{uid}/collections/bookmarks``。

        ``work_category``：插画/漫画 ``illustManga``、小说 ``novel``。官方「收藏」真实口径
        （Collection 或 like 列表）与返回结构待登录态抓包校准（Task 3.8）。
        """
        user_id = _require_id(uid, "用户 ID")
        k = str(kind or "illust").strip().lower()
        is_novel = k in ("novel", "novels")
        offset = max(0, int(offset))
        limit = max(1, min(int(limit or BOOKMARK_PAGE_SIZE), 200))
        params = {
            "work_category": "novel" if is_novel else "illustManga",
            "offset": offset,
            "limit": limit,
            "lang": lang,
        }
        payload = self.get("/ajax/user/%s/collections/bookmarks" % user_id,
                           params=params, auth=True)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        raw = body.get("novels" if is_novel else "illusts")
        if raw is None:
            for key in ("works", "items", "data", "bookmarks"):
                if body.get(key) is not None:
                    raw = body.get(key)
                    break
        rows = _iter_works(raw)
        item_fn = _novel_item if is_novel else _illust_item
        items = [item_fn(row) for row in rows if str(row.get("id") or "").strip()]
        total = _int(body.get("total"))
        has_more = (offset + len(items)) < total if total > 0 else len(items) >= limit
        return SearchPage(items=items, total=total, page=offset // limit + 1, page_size=limit,
                          last_page=0, accessible_total=total or None, has_more=has_more,
                          capped=False,
                          extra={"offset": offset, "limit": limit,
                                 "work_category": "novel" if is_novel else "illustManga"})

    # ------------------------------------------------------------------
    # 2.7 关注 / 粉丝列表（Task 3.9；均需登录 Cookie，响应结构与字段待登录态抓包校准）
    # ------------------------------------------------------------------
    def _user_relation_list(self, kind, uid, offset, limit, extra):
        user_id = _require_id(uid, "用户 ID")
        offset = max(0, int(offset))
        limit = max(1, min(int(limit or USER_FOLLOW_PAGE_SIZE), 200))
        params = {"offset": offset, "limit": limit, "lang": "zh"}
        params.update(extra or {})
        payload = self.get("/ajax/user/%s/%s" % (user_id, kind), params=params, auth=True)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        raw = None
        for key in ("users", "list", "items", "data"):
            if body.get(key) is not None:
                raw = body.get(key)
                break
        users = [_user_item(row) for row in _iter_works(raw)]
        users = [user for user in users if user.id]
        total = _int(body.get("total"))
        has_more = (offset + len(users)) < total if total > 0 else len(users) >= limit
        return UserListPage(items=users, total=total, offset=offset, limit=limit, has_more=has_more)

    def user_following(self, uid, offset=0, limit=USER_FOLLOW_PAGE_SIZE, rest="show",
                       tag="", accepting_requests=""):
        """关注列表（需登录）：``/ajax/user/{uid}/following``。

        2026-12-27 登录态实测：``tag`` / ``acceptingRequests`` 为空时**必须省略**（带空值会 400
        「不正确的请求。」）；官方 Web 仅带 ``rest=show&offset=&limit=&lang=``。
        """
        params = {"rest": str(rest or "show")}
        tag_text = str(tag or "").strip()
        if tag_text:
            params["tag"] = tag_text
        accepting = str(accepting_requests or "").strip()
        if accepting:
            params["acceptingRequests"] = accepting
        return self._user_relation_list("following", uid, offset, limit, params)

    def user_followers(self, uid, offset=0, limit=USER_FOLLOW_PAGE_SIZE):
        """粉丝列表（需登录）：``/ajax/user/{uid}/followers``。"""
        return self._user_relation_list("followers", uid, offset, limit, {})

    # ------------------------------------------------------------------
    # 2.8 新作关注流（Task 3.10；需登录 Cookie，响应结构与 tag/mode 枚举待登录态抓包校准）
    # ------------------------------------------------------------------
    def follow_latest(self, kind="illust", page=1, tag="", mode="", lang="zh"):
        """新作关注流（需登录）：``/ajax/follow_latest/illust|novel``。

        2026-12-27 登录态实测：``p`` 从 1 起，每页 60 条、无 ``total``；数据在
        ``body.thumbnails.illust|novel``；``tag``/``mode`` 为空串时**必须省略参数**（带空值会 400），
        ``mode=r18`` 可用。
        """
        k = str(kind or "illust").strip().lower()
        category = "novels" if k in ("novel", "novels") else "illusts"
        page = max(1, int(page or 1))
        params = {"p": page, "lang": lang}
        if str(tag or "").strip():
            params["tag"] = str(tag).strip()
        if str(mode or "").strip():
            params["mode"] = str(mode).strip()
        endpoint = "novel" if category == "novels" else "illust"
        payload = self.get("/ajax/follow_latest/%s" % endpoint, params=params, auth=True)
        body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
        # 2026-12-27 登录态实测：数据在 body.thumbnails.illust|novel（每页约 60 条，无 total）
        rows = _thumbnail_rows(body, "novel" if category == "novels" else "illust")
        if not rows:
            raw = body.get(category)
            if raw is None:
                for key in ("works", "items", "data"):
                    if body.get(key) is not None:
                        raw = body.get(key)
                        break
            rows = _iter_works(raw)
        item_fn = _novel_item if category == "novels" else _illust_item
        items = [item_fn(row) for row in rows if str(row.get("id") or "").strip()]
        total = _int(body.get("total"))
        if total > 0:
            has_more = bool(items) and page * len(items) < total
        else:
            # 无 total 时按本页非空推断（Kotlin 侧还会在「合并后无新增去重项」时停止）
            has_more = bool(items)
        return SearchPage(items=items, total=total, page=page, page_size=len(items) or 24,
                          last_page=0, accessible_total=total or None, has_more=has_more,
                          capped=False,
                          extra={"p": page, "tag": str(tag or ""), "mode": str(mode or ""),
                                 "category": category})

    # ------------------------------------------------------------------
    # 3.14 评论区（只读；匿名可读，2026-12-27 官方 JS + 匿名实测，字段待真机校准）
    # ------------------------------------------------------------------
    def comments_roots(self, kind, work_id, offset=0, limit=COMMENT_PAGE_SIZE, lang="zh"):
        """根评论列表：插画 ``/ajax/illusts/comments/roots``，小说 ``/ajax/novels/comments/roots``。

        响应 ``body={comments[], hasNext}``；无评论时兼容 ``error:true + body:[]`` 按空处理。
        返回 ``{items, has_next, raw_count}``（``raw_count`` 为过滤前原始条数，用于翻页 offset）。
        """
        wid = _require_id(work_id, "作品 ID")
        is_novel = str(kind or "").strip().lower() in ("novel", "novels")
        params = {
            ("novel_id" if is_novel else "illust_id"): wid,
            "offset": max(0, int(offset or 0)),
            "limit": max(1, int(limit or COMMENT_PAGE_SIZE)),
            "lang": lang,
        }
        payload = self.get(
            "/ajax/%s/comments/roots" % ("novels" if is_novel else "illusts"),
            params=params, auth=True, empty_list_body=True,
        )
        body = payload.get("body")
        if isinstance(body, list):
            rows, has_next = body, False
        elif isinstance(body, dict):
            rows = body.get("comments") if isinstance(body.get("comments"), list) else []
            has_next = bool(body.get("hasNext"))
        else:
            rows, has_next = [], False
        items = [item for item in (_comment_item(row) for row in rows) if item is not None]
        return {"items": items, "has_next": has_next, "raw_count": len(rows)}

    def comments_replies(self, kind, comment_id, page=1, lang="zh"):
        """回复列表：插画 ``/ajax/illusts/comments/replies``，小说 ``/ajax/novels/comments/replies``。

        ``page`` 从 1 起；响应 ``body={comments[], hasNext}``；无回复时 ``error:true + body:[]`` 按空处理。
        """
        cid = _require_id(comment_id, "评论 ID")
        is_novel = str(kind or "").strip().lower() in ("novel", "novels")
        payload = self.get(
            "/ajax/%s/comments/replies" % ("novels" if is_novel else "illusts"),
            params={"comment_id": cid, "page": max(1, int(page or 1)), "lang": lang},
            auth=True, empty_list_body=True,
        )
        body = payload.get("body")
        if isinstance(body, list):
            rows, has_next = body, False
        elif isinstance(body, dict):
            rows = body.get("comments") if isinstance(body.get("comments"), list) else []
            has_next = bool(body.get("hasNext"))
        else:
            rows, has_next = [], False
        items = [item for item in (_comment_item(row) for row in rows) if item is not None]
        return {"items": items, "has_next": has_next, "raw_count": len(rows)}

    # ------------------------------------------------------------------
    # 3.11 写操作（收藏/书签/点赞/关注/Collection；官方前端 JS 口径，响应结构待真机抓包校准）
    # ------------------------------------------------------------------
    @staticmethod
    def _body_dict(payload):
        body = payload.get("body") if isinstance(payload, dict) else None
        if isinstance(body, dict):
            return body
        return payload if isinstance(payload, dict) else {}

    @staticmethod
    def _bool_flag(raw, *keys):
        if not isinstance(raw, dict):
            return None
        for key in keys:
            if key in raw:
                return bool(raw.get(key))
        return None

    def illust_bookmark_add(self, illust_id, restrict=0, comment="", tags=None):
        """插画/漫画添加书签：``POST /ajax/illusts/bookmarks/add``（JSON 对象）。

        ``restrict``：0 公开 / 1 私密；官方前端表达式 ``+!!r``。返回 ``{last_bookmark_id}``
        （响应结构待真机校准，字段缺失时容错返回空串）。
        """
        wid = _require_id(illust_id, "作品 ID")
        self._ensure_write_auth()
        payload = self.post("/ajax/illusts/bookmarks/add", json_body={
            "illust_id": wid,
            "restrict": 1 if restrict else 0,
            "comment": str(comment or ""),
            "tags": [str(tag) for tag in (tags or []) if str(tag or "").strip()],
        }, auth=True)
        body = self._body_dict(payload)
        bookmark_id = str(body.get("last_bookmark_id") or body.get("bookmark_id")
                          or body.get("id") or payload.get("last_bookmark_id") or "")
        self._invalidate_cache("bookmarks", "detail")
        return {"bookmarked": True, "bookmark_id": bookmark_id}

    def illust_bookmark_delete(self, bookmark_id):
        """插画/漫画删除书签：``POST /ajax/illusts/bookmarks/delete``（form ``bookmark_id=``）。"""
        bid = str(bookmark_id or "").strip()
        if not bid:
            raise ValueError("书签 ID 为空")
        self._ensure_write_auth()
        self.post("/ajax/illusts/bookmarks/delete", data={"bookmark_id": bid}, auth=True)
        self._invalidate_cache("bookmarks", "detail")
        return {"bookmarked": False, "bookmark_id": bid}

    def illust_like(self, illust_id):
        """插画/漫画点赞：``POST /ajax/illusts/like``（JSON ``{illust_id}``；官方前端单向不可取消）。"""
        wid = _require_id(illust_id, "作品 ID")
        self._ensure_write_auth()
        payload = self.post("/ajax/illusts/like", json_body={"illust_id": wid}, auth=True)
        body = self._body_dict(payload)
        flag = self._bool_flag(body, "is_liked", "liked", "isLiked")
        raw_count = body.get("like_count") if body.get("like_count") is not None else body.get("likeCount")
        self._invalidate_cache("detail")
        return {"liked": True if flag is None else flag, "like_count": _int(raw_count)}

    def novel_bookmark_add(self, novel_id, restrict=0, comment="", tags=None):
        """小说添加书签：``POST /ajax/novels/bookmarks/add``（JSON 对象）。"""
        wid = _require_id(novel_id, "小说 ID")
        self._ensure_write_auth()
        payload = self.post("/ajax/novels/bookmarks/add", json_body={
            "novel_id": wid,
            "restrict": 1 if restrict else 0,
            "comment": str(comment or ""),
            "tags": [str(tag) for tag in (tags or []) if str(tag or "").strip()],
        }, auth=True)
        body = self._body_dict(payload)
        bookmark_id = str(body.get("last_bookmark_id") or body.get("bookmark_id")
                          or body.get("book_id") or body.get("id") or "")
        self._invalidate_cache("bookmarks", "detail")
        return {"bookmarked": True, "bookmark_id": bookmark_id}

    def novel_bookmark_delete(self, bookmark_id):
        """小说删除书签：``POST /ajax/novels/bookmarks/delete``（form ``del=1&book_id=``）。"""
        bid = str(bookmark_id or "").strip()
        if not bid:
            raise ValueError("书签 ID 为空")
        self._ensure_write_auth()
        self.post("/ajax/novels/bookmarks/delete", data={"del": "1", "book_id": bid}, auth=True)
        self._invalidate_cache("bookmarks", "detail")
        return {"bookmarked": False, "bookmark_id": bid}

    def novel_like(self, novel_id):
        """小说点赞：``POST /ajax/novels/like``（JSON ``{novel_id}``；官方前端单向不可取消）。"""
        wid = _require_id(novel_id, "小说 ID")
        self._ensure_write_auth()
        payload = self.post("/ajax/novels/like", json_body={"novel_id": wid}, auth=True)
        body = self._body_dict(payload)
        flag = self._bool_flag(body, "is_liked", "liked", "isLiked")
        raw_count = body.get("like_count") if body.get("like_count") is not None else body.get("likeCount")
        self._invalidate_cache("detail")
        return {"liked": True if flag is None else flag, "like_count": _int(raw_count)}

    def collection_bookmark_add(self, collection_id, restrict=0):
        """Collection 收藏：``POST /ajax/collections/bookmarks/add``（``{collectionId, restrict}``）。"""
        cid = str(collection_id or "").strip()
        if not cid:
            raise ValueError("收藏夹 ID 为空")
        self._ensure_write_auth()
        payload = self.post("/ajax/collections/bookmarks/add", json_body={
            "collectionId": cid, "restrict": 1 if restrict else 0,
        }, auth=True)
        body = self._body_dict(payload)
        bookmark_id = str(body.get("last_bookmark_id") or body.get("bookmark_id")
                          or body.get("id") or "")
        self._invalidate_cache("bookmarks")
        return {"bookmarked": True, "bookmark_id": bookmark_id, "collection_id": cid}

    def collection_bookmark_remove(self, bookmark_ids):
        """Collection 取消收藏：``POST /ajax/collections/bookmarks/remove``（``{bookmarkIds:[id]}``）。"""
        if isinstance(bookmark_ids, str):
            ids = [bookmark_ids.strip()] if bookmark_ids.strip() else []
        else:
            ids = [str(x).strip() for x in (bookmark_ids or []) if str(x or "").strip()]
        if not ids:
            raise ValueError("收藏记录 ID 为空")
        self._ensure_write_auth()
        self.post("/ajax/collections/bookmarks/remove", json_body={"bookmarkIds": ids}, auth=True)
        self._invalidate_cache("bookmarks")
        return {"removed": ids}

    def bookmark_rename_tag(self, kind, old_tag, new_tag):
        """重命名书签标签（Task 3.11，需登录）：``POST /ajax/illusts|novels/bookmarks/rename_tag``。"""
        category = self._bookmark_category(kind)
        old_name = str(old_tag or "").strip()
        new_name = str(new_tag or "").strip()
        if not old_name:
            raise ValueError("原标签名为空")
        if not new_name:
            raise ValueError("新标签名为空")
        self._ensure_write_auth()
        self.post("/ajax/%s/bookmarks/rename_tag" % category, json_body={
            "oldTagName": old_name, "newTagName": new_name,
        }, auth=True)
        self._invalidate_cache("bookmarks")
        return {"renamed": True, "old_tag": old_name, "new_tag": new_name}

    def bookmark_remove_tags(self, kind, tags, bookmark_ids):
        """从书签批量移除标签（Task 3.11，需登录）：``POST /ajax/illusts|novels/bookmarks/remove_tags``。"""
        category = self._bookmark_category(kind)
        tag_list = [str(t).strip() for t in (tags if isinstance(tags, (list, tuple)) else [tags])
                    if str(t or "").strip()]
        ids = [str(x).strip() for x in (bookmark_ids or []) if str(x or "").strip()]
        if not tag_list:
            raise ValueError("标签为空")
        if not ids:
            raise ValueError("书签 ID 为空")
        self._ensure_write_auth()
        self.post("/ajax/%s/bookmarks/remove_tags" % category, json_body={
            "removeTags": tag_list, "bookmarkIds": ids,
        }, auth=True)
        self._invalidate_cache("bookmarks")
        return {"removed_tags": tag_list, "count": len(ids)}

    def bookmark_tag_bookmark_ids(self, uid, kind, tag, max_pages=50, limit=50):
        """按标签翻页收集书签记录 ID（Task 3.11 删除标签前用；字段口径待真机校准）。

        只从每行的 ``bookmarkData.id`` / ``bookmarkId`` / ``bookmark_id`` 取书签记录 ID；
        不做作品 id 兜底（避免把作品 id 误当书签记录 id 提交给 remove_tags）。
        """
        user_id = _require_id(uid, "用户 ID")
        category = self._bookmark_category(kind)
        label = str(tag or "").strip()
        ids = []
        seen = set()
        offset = 0
        page_size = max(1, int(limit))
        for _ in range(max(1, int(max_pages))):
            payload = self.get("/ajax/user/%s/%s/bookmarks" % (user_id, category), params={
                "tag": label, "offset": offset, "limit": page_size,
                "rest": "show", "work_tag": "", "order": "", "lang": "zh",
            }, auth=True)
            body = payload.get("body") if isinstance(payload.get("body"), dict) else {}
            raw = body.get(category)
            if raw is None:
                raw = body.get("works") if body.get("works") is not None else body.get("data")
            rows = [row for row in _iter_works(raw) if isinstance(row, dict)]
            if not rows:
                break
            for row in rows:
                bookmark_data = row.get("bookmarkData")
                bid = ""
                if isinstance(bookmark_data, dict):
                    bid = str(bookmark_data.get("id") or "")
                if not bid:
                    bid = str(row.get("bookmarkId") or row.get("bookmark_id") or "")
                if bid and bid not in seen:
                    seen.add(bid)
                    ids.append(bid)
            total = _int(body.get("total"))
            offset += len(rows)
            if len(rows) < page_size or (total > 0 and offset >= total):
                break
        return ids

    def follow_user(self, user_id, restrict=0):
        """关注用户：``POST /bookmark_add.php``（form；官方前端返回 JSON 数组，空数组=成功）。"""
        uid = _require_id(user_id, "用户 ID")
        self._ensure_write_auth()
        payload = self.post("/bookmark_add.php", data={
            "mode": "add", "type": "user", "user_id": uid, "tag": "",
            "restrict": 1 if restrict else 0, "format": "json",
        }, auth=True, allow_list=True)
        if isinstance(payload, list):
            ok = len(payload) == 0
            detail = "" if ok else str(payload[0])[:200]
        else:
            ok = payload.get("error") is not True
            detail = str(payload.get("message") or "")
        if not ok:
            raise ProviderError(KIND_NETWORK,
                                "Pixiv：关注失败%s" % ("（%s）" % detail if detail else ""))
        self._invalidate_cache("following", "profile", "list")
        return {"followed": True, "user_id": uid}

    def unfollow_user(self, user_id):
        """取消关注用户：``POST /rpc_group_setting.php``（form ``mode=del&type=bookuser&id=``）。"""
        uid = _require_id(user_id, "用户 ID")
        self._ensure_write_auth()
        payload = self.post("/rpc_group_setting.php", data={
            "mode": "del", "type": "bookuser", "id": uid,
        }, auth=True, allow_list=True)
        body = self._body_dict(payload)
        ok = str(body.get("user_id") or "") == uid
        if not ok and isinstance(payload, dict):
            ok = str(payload.get("user_id") or "") == uid
        if not ok:
            raise ProviderError(KIND_NETWORK, "Pixiv：取消关注失败")
        self._invalidate_cache("following", "profile", "list")
        return {"followed": False, "user_id": uid}
