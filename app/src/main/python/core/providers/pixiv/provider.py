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
"""Pixiv Provider：把 :class:`PixivClient` 的能力接进统一 Provider 抽象。

能力声明见调研方案 §6.1；统一参数映射：

- ``search``：``sort`` latest→``date_d`` / popular→``popular_d``；
  ``mode`` all|tag→``s_tag`` / title→``s_tc`` / tag_full→``s_tag_full``；
  ``time`` day|week|month|all 由 ``scd/ecd`` 实现（``date_range`` 可直接给起止日期）。
- ``ranking``：``kind`` day|week|month|rookie|original → daily|weekly|monthly|rookie|original；
  ``content`` illust|manga 走 ``ranking.php``，novel 走 ``/ajax/ranking/novel``。
"""

import datetime
import threading
from concurrent.futures import ThreadPoolExecutor

from core import config as config_mod
from core import disk_cache
from core import executors
from core import net
from core.net import KIND_NETWORK, KIND_NOT_FOUND, KIND_UNSUPPORTED, ProviderError
from core.providers.base import (
    LOGIN_WEBVIEW_COOKIE,
    Capabilities,
    DownloadPlan,
    DownloadUnit,
    KIND_ILLUST,
    KIND_MANGA,
    KIND_NOVEL,
    Provider,
    SearchPage,
    Tag,
    WorkDetail,
    WorkItem,
)
from core.providers.pixiv.client import (
    RANKING_PAGE_SIZE,
    SEARCH_PAGE_SIZE,
    REFERER,
    PixivClient,
    fetch_image_bytes,
)

# 预览图并发数与上限（与禁漫一致：详情页先看前几页）
# 详情预览：逐页流式（2026-12-27 第二轮真机反馈 #7）——先返回全部页元数据，
# 首屏 1–2 页优先取、其余按页序后台预取，单页失败仅占位；后台预取并发 6（主人裁决）。
PREVIEW_LIMIT = 5
PREVIEW_WORKERS = 6

# 统一排序 / 匹配模式 / 时间筛选 → Pixiv 参数
_SORT_MAP = {
    "latest": "date_d",
    "date_d": "date_d",
    "popular": "popular_d",
    "popular_d": "popular_d",
}
_SEARCH_MODE_MAP = {
    "all": "s_tag",
    "tag": "s_tag",
    "tag_full": "s_tag_full",
    "title": "s_tc",
    "tc": "s_tc",
}
_TIME_MAP = {
    "day": "day",
    "today": "day",
    "week": "week",
    "month": "month",
    "all": "all",
}
_RANKING_MODE_MAP = {
    "day": "daily",
    "daily": "daily",
    "week": "weekly",
    "weekly": "weekly",
    "month": "monthly",
    "monthly": "monthly",
    "rookie": "rookie",
    "original": "original",
}


def reading_quality(conf):
    """阅读画质（``providers.pixiv.reading.quality``）：``regular``（默认）或 ``original``。"""
    providers = (conf or {}).get("providers") if isinstance(conf, dict) else None
    section = (providers.get("pixiv") or {}).get("reading") if isinstance(providers, dict) else None
    quality = str((section or {}).get("quality") or "regular").strip().lower() if isinstance(section, dict) else "regular"
    return quality if quality in ("regular", "original") else "regular"


def _parse_date(value):
    text = str(value or "").strip()
    if not text:
        return None
    try:
        return datetime.datetime.strptime(text, "%Y-%m-%d").date()
    except ValueError:
        raise ValueError("日期格式应为 YYYY-MM-DD：%s" % text)


def _time_range(time_value):
    """把统一时间筛选（day/week/month/all）换算成 ``(scd, ecd)``。"""
    key = _TIME_MAP.get(str(time_value or "all").strip().lower())
    if key is None:
        raise ValueError("不支持的时间筛选：%s" % time_value)
    if key == "all":
        return None, None
    today = datetime.date.today()
    if key == "day":
        start = today
    elif key == "week":
        start = today - datetime.timedelta(days=today.weekday())
    else:
        start = today.replace(day=1)
    return start.strftime("%Y-%m-%d"), today.strftime("%Y-%m-%d")


def _date_range_parts(date_range):
    """解析统一的日期范围参数（``{"start","end"}`` / ``{"scd","ecd"}`` / 二元序列）。"""
    if not date_range:
        return None, None
    if isinstance(date_range, dict):
        start = date_range.get("start") or date_range.get("scd")
        end = date_range.get("end") or date_range.get("ecd")
    elif isinstance(date_range, (list, tuple)) and len(date_range) == 2:
        start, end = date_range[0], date_range[1]
    else:
        raise ValueError("日期范围参数不合法")
    start_date = _parse_date(start)
    end_date = _parse_date(end)
    if start_date and end_date and start_date > end_date:
        raise ValueError("开始日期不能晚于结束日期")
    return (start_date.strftime("%Y-%m-%d") if start_date else None,
            end_date.strftime("%Y-%m-%d") if end_date else None)


def _detail_illust_cover(urls):
    for key in ("regular", "small", "thumb", "original"):
        text = str((urls or {}).get(key) or "").strip()
        if text:
            return text
    return ""


def is_image_file(path):
    """按魔数判断常见图片格式（JPEG / PNG / GIF / WebP / BMP）；用于下载页校验。"""
    try:
        with open(path, "rb") as file:
            head = file.read(16)
    except OSError:
        return False
    if len(head) < 4:
        return False
    if head.startswith(b"\xff\xd8\xff") or head.startswith(b"\x89PNG\r\n\x1a\n"):
        return True
    if head[:6] in (b"GIF87a", b"GIF89a"):
        return True
    if head[:4] == b"RIFF" and head[8:12] == b"WEBP":
        return True
    return head.startswith(b"BM")


class PixivProvider(Provider):
    """Pixiv 内容源（匿名只读 + 登录态扩展点）。"""

    source = "pixiv"
    name = "Pixiv"

    search_page_size = SEARCH_PAGE_SIZE       # 搜索每页 60 条（小说接口单独为 30）
    ranking_page_size = RANKING_PAGE_SIZE     # 榜单每页 50 条

    def __init__(self):
        self._lock = threading.Lock()
        self._client = None
        self._key = None
        self._cookie_header = ""   # 登录态 Cookie 头串（Batch 3 由 auth 从账号记录/登录提交挂载）
        self._csrf_token = ""      # 登录写操作 CSRF token（Task 3.11，仅内存）
        self._user_id = ""         # 当前登录用户 ID（Task 3.11，写操作 x-user-id）
        self._auth_loaded = False

    # ---- 登录态挂载（Task 3.2 / 3.11） ----
    def _ensure_auth(self):
        """首次取客户端时从 ``account.dat`` 的 Pixiv 记录载入 Cookie/写凭据（只读一次，失败按匿名）。"""
        with self._lock:
            if self._auth_loaded:
                return
        header = ""
        csrf_token = ""
        user_id = ""
        try:
            from core import account as account_mod
            from . import auth as auth_mod
            record = account_mod.load_provider_record("pixiv")
            if record:
                header = auth_mod.cookie_header_from_record(record)
                csrf_token = str(record.get("csrf_token") or "")
                user_id = str(record.get("user_id") or "")
        except Exception:
            header = ""
        with self._lock:
            if not self._auth_loaded:
                self._auth_loaded = True
                if header and header != self._cookie_header:
                    self._cookie_header = header
                    self._key = None
                if header:
                    self._csrf_token = csrf_token
                    self._user_id = user_id

    def set_cookie(self, cookie_header):
        """设置/清除当前 Pixiv 登录 Cookie 头串（空串=退出登录）；下次取客户端时重建会话。"""
        header = str(cookie_header or "").strip()
        with self._lock:
            self._auth_loaded = True
            if header != self._cookie_header:
                self._cookie_header = header
                self._key = None
                if header:
                    # 重新挂 Cookie（登录提交 / verify）时从账号记录恢复写凭据，避免把 csrf/user_id 清空
                    csrf_token = ""
                    user_id = ""
                    try:
                        from core import account as account_mod
                        record = account_mod.load_provider_record("pixiv") or {}
                        csrf_token = str(record.get("csrf_token") or "")
                        user_id = str(record.get("user_id") or "")
                    except Exception:
                        pass
                    self._csrf_token = csrf_token
                    self._user_id = user_id
                else:
                    self._csrf_token = ""
                    self._user_id = ""

    # ---- 客户端（按代理配置 / Cookie / 写凭据变化重建） ----
    def client(self, conf=None):
        self._ensure_auth()
        conf = conf if conf is not None else config_mod.load_conf()
        try:
            proxy = net.proxy_url(conf) or ""
        except ValueError:
            proxy = ""
        key = (proxy, self._cookie_header, self._csrf_token, self._user_id)
        with self._lock:
            if self._client is None or self._key != key:
                self._client = PixivClient(
                    conf,
                    cookie_header=self._cookie_header,
                    csrf_token=self._csrf_token,
                    user_id=self._user_id,
                )
                self._key = key
            return self._client

    def lookup_client(self):
        """匿名探测用的客户端（不读配置，用于登录探针等）。"""
        return PixivClient(self.client().conf(), cookie_header=self._cookie_header)

    # ---- 能力声明 ----
    def capabilities(self):
        return Capabilities(
            id=self.source,
            name=self.name,
            enabled=True,
            login_mode=LOGIN_WEBVIEW_COOKIE,
            search={
                "modes": ["tag", "title"],
                "sorts": ["latest", "popular"],
                "times": ["day", "week", "month", "all"],
                "date_range": True,
                "page_size": SEARCH_PAGE_SIZE,
                "max_pages": 10,   # 单关键词最多 10 页（600 条）
            },
            ranking={"kinds": ["day", "week", "month", "rookie", "original"]},
            multi_chapter=False,
            preview=True,
            artist_page=True,
            media_kinds=[KIND_ILLUST, KIND_MANGA, KIND_NOVEL],
            favorite=True,
            like=True,
            comments=True,
            checkin=False,
            ugoira="play_on_tap",
            requires_auth_for=["r18", "bookmark", "follow", "artist_works_all"],
            image_headers={"Referer": REFERER},
            domains=False,
            download_modes=["merge", "separate"],
        )

    # ---- 搜索 / 榜单 ----
    def search(self, keyword, page=1, sort="latest", time="all", mode="all",
               date_range=None, conf=None):
        order = _SORT_MAP.get(str(sort or "latest").strip().lower())
        if order is None:
            raise ValueError("不支持的排序方式：%s" % sort)
        s_mode = _SEARCH_MODE_MAP.get(str(mode or "all").strip().lower())
        if s_mode is None:
            raise ValueError("不支持的搜索匹配方式：%s" % mode)
        scd, ecd = _date_range_parts(date_range)
        if not scd and not ecd:
            scd, ecd = _time_range(time)
        return self.client(conf).search_artworks(
            word=str(keyword or ""), order=order, mode="all", p=max(1, int(page)),
            s_mode=s_mode, scd=scd, ecd=ecd,
        )

    def search_by_category(self, keyword, category="artworks", page=1, sort="latest",
                           time="all", mode="tag", date_range=None, conf=None):
        """分类搜索：artworks（插画+漫画混合）/ manga（仅漫画）/ novels（小说）。"""
        cat = str(category or "artworks").strip().lower()
        order = _SORT_MAP.get(str(sort or "latest").strip().lower())
        if order is None:
            raise ValueError("不支持的排序方式：%s" % sort)
        s_mode = _SEARCH_MODE_MAP.get(str(mode or "all").strip().lower())
        if s_mode is None:
            raise ValueError("不支持的搜索匹配方式：%s" % mode)
        scd, ecd = _date_range_parts(date_range)
        if not scd and not ecd:
            scd, ecd = _time_range(time)
        client = self.client(conf)
        page = max(1, int(page))
        if cat in ("artworks", "illust", "all"):
            return client.search_artworks(word=str(keyword or ""), order=order, mode="all",
                                          p=page, s_mode=s_mode, scd=scd, ecd=ecd)
        if cat == "manga":
            return client.search_manga(word=str(keyword or ""), order=order, mode="all",
                                       p=page, s_mode=s_mode, scd=scd, ecd=ecd)
        if cat in ("novels", "novel"):
            return client.search_novels(word=str(keyword or ""), order=order, mode="all",
                                        p=page, s_mode=s_mode, scd=scd, ecd=ecd)
        raise ValueError("不支持的搜索分类：%s" % category)

    def search_users(self, nick, page=1, conf=None):
        """用户（画师）搜索：``/ajax/search/users?nick=...&p=...&lang=zh``（需登录）。"""
        return self.client(conf).search_users(str(nick or ""), p=max(1, int(page)))

    def ranking(self, kind="day", page=1, conf=None, content="illust", date=None):
        mode = _RANKING_MODE_MAP.get(str(kind or "day").strip().lower())
        if mode is None:
            raise ValueError("不支持的榜单类型：%s" % kind)
        cat = str(content or "illust").strip().lower()
        client = self.client(conf)
        if cat in ("illust", "manga"):
            return client.ranking(content=cat, mode=mode, p=max(1, int(page)), date=date)
        if cat == "novel":
            if mode == "original":
                raise ValueError("小说榜单不支持原创榜")
            return client.novel_ranking(mode=mode, p=max(1, int(page)), date=date)
        raise ValueError("不支持的榜单类别：%s" % content)

    # ---- 详情 ----
    def _author_avatar_url(self, client, user_id):
        """详情作者头像（170px 大档）：复用列表见过的作者头像缓存，缺失时按 uid 查一次 user_info 并缓存；失败留空。"""
        from core.providers.pixiv.client import cached_author_avatar, remember_author_avatar
        uid = str(user_id or "").strip()
        if not uid:
            return ""
        cached = cached_author_avatar(uid)
        if cached:
            return cached
        url = ""
        if client is not None:
            try:
                profile = client.user_info(uid)
                url = str((profile.extra or {}).get("image_big") or profile.avatar_url or "")
            except Exception:
                url = ""
        if url:
            remember_author_avatar(uid, url)
        return url

    def _illust_detail_from_body(self, body, work_id, client=None):
        from core.providers.pixiv.client import _tags_from_detail
        wid = str(body.get("illustId") or work_id)
        illust_type = int(body.get("illustType") or 0)
        kind = KIND_MANGA if illust_type == 1 else KIND_ILLUST
        urls = body.get("urls") if isinstance(body.get("urls"), dict) else {}
        user_id = str(body.get("userId") or "")
        author = str(body.get("userName") or "")
        bookmark_data = body.get("bookmarkData")
        bookmarked = bool(bookmark_data.get("isBookmarked")) if isinstance(bookmark_data, dict) else bool(bookmark_data)
        liked = body.get("likeData")
        return WorkDetail(
            source=self.source,
            id=wid,
            kind=kind,
            title=str(body.get("illustTitle") or body.get("title") or ""),
            author=author,
            author_id=user_id,
            author_url=("https://www.pixiv.net/users/%s" % user_id) if user_id else "",
            author_list=[author] if author else [],
            tags=_tags_from_detail(body.get("tags")),
            description=str(body.get("description") or ""),
            cover_url=_detail_illust_cover(urls),
            url="https://www.pixiv.net/artworks/%s" % wid,
            pages=int(body.get("pageCount") or 0),
            chapters=1,
            chapter_list=[],
            likes=int(body.get("likeCount") or 0),
            views=int(body.get("viewCount") or 0),
            bookmarks=int(body.get("bookmarkCount") or 0),
            comments=int(body.get("commentCount") or 0),
            illust_type=illust_type,
            is_r18=int(body.get("xRestrict") or 0) > 0,
            created_at=str(body.get("createDate") or ""),
            favorited=bookmarked,
            liked=bool(liked),
            capabilities={
                "favorite": True,
                "bookmark": True,
                "like": True,
                "comments": True,
                "download": True,
                "preview": True,
                "official_url": True,
                "artist": True,
                "ugoira": illust_type == 2,
                "novel": False,
            },
            extra={
                "media_type": "images",
                "urls": dict(urls),
                "series_nav": body.get("seriesNavData"),
                "bookmark_id": str(bookmark_data.get("id") or "") if isinstance(bookmark_data, dict) else "",
                "ai_type": body.get("aiType"),
                "is_original": bool(body.get("isOriginal")),
                "is_login_only": bool(body.get("isLoginOnly")),
                "sl": body.get("sl"),
                "x_restrict": int(body.get("xRestrict") or 0),
                "author_image": self._author_avatar_url(client, user_id),
            },
        )

    def _novel_detail_work(self, client, work_id):
        nd = client.novel_detail(work_id)
        extra = nd.extra or {}
        user_id = nd.author_id
        return WorkDetail(
            source=self.source,
            id=nd.id,
            kind=KIND_NOVEL,
            title=nd.title,
            author=nd.author,
            author_id=user_id,
            author_url=("https://www.pixiv.net/users/%s" % user_id) if user_id else "",
            author_list=[nd.author] if nd.author else [],
            tags=list(nd.tags or []),
            description=nd.description,
            cover_url=nd.cover_url,
            url="https://www.pixiv.net/novel/show.php?id=%s" % nd.id,
            pages=nd.pages,
            chapters=1,
            chapter_list=[],
            likes=int(extra.get("like_count") or 0),
            views=int(extra.get("view_count") or 0),
            bookmarks=int(extra.get("bookmark_count") or 0),
            comments=int(extra.get("comment_count") or 0),
            illust_type=None,
            is_r18=bool(nd.is_r18),
            created_at=nd.created_at,
            reading_time=int(nd.reading_time or 0),
            text_count=int(nd.text_count or 0),
            word_count=int(nd.word_count or 0),
            favorited=bool(extra.get("bookmarked")),
            liked=bool(extra.get("liked")),
            capabilities={
                "favorite": True,
                "bookmark": True,
                "like": True,
                "comments": True,
                "download": False,
                "preview": False,
                "official_url": True,
                "artist": True,
                "ugoira": False,
                "novel": True,
            },
            extra={
                "media_type": "text",
                "is_login_only": bool(nd.is_login_only),
                "bookmark_id": str(extra.get("bookmark_id") or ""),
                "genre": str(extra.get("genre") or ""),
                "language": str(extra.get("language") or ""),
                "is_bungei": bool(extra.get("is_bungei")),
                "is_original": bool(extra.get("is_original")),
                "series_nav": extra.get("series_nav"),
                "x_restrict": int(extra.get("restrict") or 0),
                "author_image": self._author_avatar_url(client, user_id),
            },
        )

    def detail(self, work_id, conf=None, media=None):
        """作品详情（插画/漫画优先；``/ajax/illust`` 404 时回退按小说解析）。"""
        wid = str(work_id or "").strip()
        if not wid:
            raise ValueError("作品 ID 为空")
        client = self.client(conf)
        if str(media or "").strip().lower() == "novel":
            return self._novel_detail_work(client, wid)
        try:
            body = client.illust_detail(wid)
        except ProviderError as exc:
            if exc.kind != KIND_NOT_FOUND:
                raise
            try:
                return self._novel_detail_work(client, wid)
            except ProviderError as novel_exc:
                if novel_exc.kind == KIND_NOT_FOUND:
                    raise exc
                raise
        return self._illust_detail_from_body(body, wid, client)

    def novel_detail(self, work_id, conf=None):
        client = self.client(conf)
        nd = client.novel_detail(work_id)
        extra = dict(nd.extra or {})
        extra["author_image"] = self._author_avatar_url(client, nd.author_id)
        nd.extra = extra
        return nd

    # ---- 封面 / 预览 / 阅读 ----
    def cover_url(self, work_id, variant="thumb", conf=None, media="illust"):
        if str(media or "").strip().lower() == "novel":
            return self.client(conf).novel_detail(work_id).cover_url
        body = self.client(conf).illust_detail(work_id)
        urls = body.get("urls") if isinstance(body.get("urls"), dict) else {}
        key = str(variant or "thumb").strip().lower()
        order = [key] + [item for item in ("thumb", "small", "regular", "original", "mini") if item != key]
        for name in order:
            text = str(urls.get(name) or "").strip()
            if text:
                return text
        return ""

    def cover_bytes(self, work_id, variant="thumb", conf=None):
        url = self.cover_url(work_id, variant=variant, conf=conf)
        if not url:
            raise ProviderError(KIND_NOT_FOUND, "没有可用的封面地址：%s" % work_id)
        return fetch_image_bytes(conf if conf is not None else config_mod.load_conf(), url)

    def preview_metas(self, work_id, conf=None):
        """详情预览元数据：全部页的宽高（不下载图）；``/pages`` 走 API 缓存（detail 30min）。"""
        conf = conf if conf is not None else config_mod.load_conf()
        client = self.client(conf)
        try:
            pages = client.illust_pages(work_id)
        except ProviderError as exc:
            # 真实 404（已删除/失效作品）给出明确提示，界面保留条目并允许用户手动移除
            if exc.kind == KIND_NOT_FOUND:
                raise ProviderError(KIND_NOT_FOUND, "作品已失效或已删除")
            raise
        if not pages:
            raise ProviderError(KIND_NOT_FOUND, "作品没有可预览的页面：%s" % work_id)
        return [
            {"width": int(page.get("width") or 0), "height": int(page.get("height") or 0)}
            for page in pages
        ]

    def preview_page_bytes(self, work_id, index, conf=None, r18=False):
        """按需取某页预览原图（original 优先）：命中内容磁盘缓存直接返回，否则下载并落盘。

        ``r18=True`` 时落 R18 独立子目录（退出登录 / 切号清空）；文件缓存保留 7 天、读取续期。
        """
        conf = conf if conf is not None else config_mod.load_conf()
        client = self.client(conf)
        try:
            pages = client.illust_pages(work_id)
        except ProviderError as exc:
            if exc.kind == KIND_NOT_FOUND:
                raise ProviderError(KIND_NOT_FOUND, "作品已失效或已删除")
            raise
        if not pages:
            raise ProviderError(KIND_NOT_FOUND, "作品没有可预览的页面：%s" % work_id)
        try:
            page_no = int(index)
        except (TypeError, ValueError):
            raise ProviderError(KIND_NOT_FOUND, "预览页号不合法")
        if not 0 <= page_no < len(pages):
            raise ProviderError(KIND_NOT_FOUND, "预览页号超出范围")
        page = pages[page_no]
        urls = page.get("urls") if isinstance(page.get("urls"), dict) else {}
        url = ""
        for key in ("original", "regular", "small", "thumb_mini"):
            url = str(urls.get(key) or "").strip()
            if url:
                break
        if not url:
            raise ProviderError(KIND_NOT_FOUND, "该页没有可用的图片地址")
        cache = disk_cache.content_cache()
        r18_flag = bool(r18)
        if not r18_flag:
            # 未显式指定时用详情（走 API 缓存，通常已由详情接口取回）判定是否 R18，
            # 保证 R18 预览原图落私有 r18 子目录、退出/切号可清空
            try:
                detail = client.illust_detail(work_id)
                r18_flag = int((detail or {}).get("xRestrict") or 0) > 0
            except Exception:
                r18_flag = False
        cache_key = "preview|pixiv|%s|%d|%s" % (str(work_id).strip(), page_no, url)
        cached = cache.get(cache_key, r18=r18_flag)
        if cached:
            return cached
        data = fetch_image_bytes(conf, url)
        if not data:
            raise ProviderError(KIND_NETWORK, "图片响应为空")
        cache.put(cache_key, data, r18=r18_flag)
        return data

    def preview_pages(self, work_id, conf=None, limit=PREVIEW_LIMIT):
        """详情页预览：前几页图片（**original 原图优先** + UA/Referer/代理），失败的页跳过。"""
        conf = conf if conf is not None else config_mod.load_conf()
        client = self.client(conf)
        try:
            pages = client.illust_pages(work_id)[:max(1, int(limit))]
        except ProviderError as exc:
            # 真实 404（已删除/失效作品）给出明确提示，界面保留条目并允许用户手动移除
            if exc.kind == KIND_NOT_FOUND:
                raise ProviderError(KIND_NOT_FOUND, "作品已失效或已删除")
            raise
        if not pages:
            raise ProviderError(KIND_NOT_FOUND, "作品没有可预览的页面：%s" % work_id)

        def _one(index):
            page = pages[index]
            urls = page.get("urls") if isinstance(page.get("urls"), dict) else {}
            url = ""
            for key in ("original", "regular", "small", "thumb_mini"):
                url = str(urls.get(key) or "").strip()
                if url:
                    break
            if not url:
                raise ProviderError(KIND_NOT_FOUND, "该页没有可用的图片地址")
            data = fetch_image_bytes(conf, url)
            size = (int(page.get("width") or 0), int(page.get("height") or 0))
            return {"data": data, "size": size}

        pool = executors.pool("pixiv-image")
        futures = [(i, pool.submit(_one, i)) for i in range(len(pages))]
        results = [None] * len(pages)
        errors = [None] * len(pages)
        for i, future in futures:
            try:
                results[i] = future.result()
            except Exception as exc:
                errors[i] = exc
        out = [row for row in results if row is not None]
        if not out:
            first_error = next((err for err in errors if err is not None), None)
            raise first_error if first_error is not None else ValueError("没有取到预览图片")
        return out

    def open_online(self, conf, work_id):
        from core.providers.pixiv.reader import PixivAlbum
        return PixivAlbum(conf if conf is not None else config_mod.load_conf(), work_id)

    def work_pages(self, work_id, conf=None):
        """作品各页下载信息：原图地址优先，附宽高（下标顺序即页序）。"""
        rows = self.client(conf).illust_pages(work_id)
        pages = []
        for row in rows:
            urls = row.get("urls") if isinstance(row.get("urls"), dict) else {}
            url = ""
            for key in ("original", "regular", "small", "thumb_mini", "thumb"):
                url = str(urls.get(key) or "").strip()
                if url:
                    break
            pages.append({
                "url": url,
                "width": int(row.get("width") or 0),
                "height": int(row.get("height") or 0),
            })
        return pages

    def is_valid_page(self, path):
        """Pixiv 原图不转码，接受 JPEG / PNG / GIF / WebP / BMP 等常见图片魔数。"""
        return is_image_file(path)

    # ---- 下载计划（Batch 4 由 PixivBackend 消费） ----
    def download_plan(self, detail, conf=None):
        if detail is None:
            raise ValueError("缺少作品详情")
        if str(detail.kind or "") == KIND_NOVEL:
            raise ProviderError(KIND_UNSUPPORTED, "Pixiv 小说暂不支持下载")
        unit = DownloadUnit(unit_id=str(detail.id), index=1, title=str(detail.title or ""))
        return DownloadPlan(
            source=self.source,
            id=str(detail.id),
            title=str(detail.title or ""),
            author=str(detail.author or ""),
            author_id=str(detail.author_id or ""),
            kind=str(detail.kind or KIND_ILLUST),
            tags=[tag.name for tag in (detail.tags or [])],
            cover_url=str(detail.cover_url or ""),
            page_count=int(detail.pages or 0),
            chapters=1,
            download_modes=["merge", "separate"],
            units=[unit],
        )
