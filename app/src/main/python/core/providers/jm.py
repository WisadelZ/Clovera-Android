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
"""禁漫 Provider：包装现有 ``explore`` / ``downloader`` / ``online_reader``，
把结果转成 Provider 统一数据结构；同时是 JM 客户端的唯一持有者（按加载源代次复用）。
"""

import threading

from core import config, explore
from core.net import KIND_UNSUPPORTED, ProviderError
from core.providers.base import (
    LOGIN_PASSWORD,
    Capabilities,
    DownloadPlan,
    DownloadUnit,
    Provider,
    SearchPage,
    Tag,
    WorkDetail,
    WorkItem,
)

# 解析 "200,000" / "1.2k" / "3m" / 数字 为整数（仅用于统一结构里的计数；未知返回 0）
_COUNT_UNITS = {"k": 1000, "m": 1000000}


def _count_int(value):
    text = str(value or "").strip().replace(",", "").replace(" ", "")
    if not text:
        return 0
    if text.isdigit():
        return int(text)
    unit = text[-1:].lower()
    if len(text) > 1 and unit in _COUNT_UNITS:
        try:
            return int(float(text[:-1]) * _COUNT_UNITS[unit])
        except ValueError:
            return 0
    return 0


def _count_text(value):
    """与 bridge._count_text 相同的格式化规则（保留在 Provider 里便于生成 WorkDetail.extra）。"""
    units = {"k": 1000, "m": 1000000}
    text = str(value or "").strip().replace(",", "").replace(" ", "")
    if text.isdigit():
        return format(int(text), ",")
    unit = text[-1:].lower()
    if len(text) > 1 and unit in units:
        try:
            return format(int(float(text[:-1]) * units[unit]), ",")
        except ValueError:
            return ""
    return ""


def _items_from_page(page_obj):
    """explore 的分页对象 → ``(List[WorkItem], total)``。"""
    items = []
    for album_id, info in (page_obj.content or []):
        info = info or {}
        items.append(WorkItem(
            source="jm",
            id=str(album_id),
            kind="manga",
            title=str(info.get("name") or ""),
            author=str(info.get("author") or ""),
        ))
    return items, int(getattr(page_obj, "total", 0) or 0)


class JmProvider(Provider):
    """禁漫（JM）内容源。"""

    source = "jm"
    name = "禁漫"

    def __init__(self):
        self._client = None
        self._epoch = -1
        self._lock = threading.Lock()

    # ---- 客户端 ----
    def reset_client(self):
        """丢弃缓存的匿名客户端（代理等网络配置变更后重建，确保新请求立即生效）。"""
        with self._lock:
            self._client = None
            self._epoch = -1

    def jm_client(self):
        """复用同一个 jmcomic 客户端（每次新建都要先请求 ``/setting``）；切加载源后按代次重建。"""
        from core import sources
        with self._lock:
            if self._client is None or self._epoch != sources.epoch():
                self._client = explore.new_client(config.load_conf())
                self._epoch = sources.epoch()
            return self._client

    def _client_for(self, conf):
        """显式传入配置（测试/临时配置）时新建客户端；否则用复用的那一个。"""
        if conf is None:
            return self.jm_client()
        return explore.new_client(conf)

    def get_album(self, work_id, conf=None):
        """取 jmcomic 原生本子详情对象（兼容旧接口用）。"""
        aid = str(work_id or "").strip()
        if not aid:
            raise ValueError("本子 ID 为空")
        return self._client_for(conf).get_album_detail(aid)

    # ---- 能力声明 ----
    def capabilities(self):
        return Capabilities(
            id=self.source,
            name=self.name,
            enabled=True,
            login_mode=LOGIN_PASSWORD,
            search={
                "modes": list(explore.SEARCH_MODES.keys()),
                "sorts": list(explore.SORT_MODES.keys()),
                "times": list(explore.TIME_MODES.keys()),
                "date_range": False,
                "page_size": explore.LIB_PAGE_SIZE,
                "max_pages": None,   # None 表示源侧不设固定上限（按 total 翻页）
            },
            ranking={"kinds": list(explore.RANKING_KINDS.keys())},
            multi_chapter=True,
            preview=True,
            artist_page=False,
            media_kinds=["manga"],
            favorite=True,
            like=True,
            comments=True,
            checkin=True,
            ugoira="none",
            requires_auth_for=["favorite", "comments", "checkin"],
            image_headers={},
            domains=True,
            download_modes=["merge", "separate"],
        )

    # ---- 统一能力 ----
    def search(self, keyword, page=1, sort=None, time=None, mode=None, date_range=None, conf=None):
        if date_range:
            raise ProviderError(KIND_UNSUPPORTED, "禁漫不支持按日期范围筛选")
        mode = str(mode or explore.DEFAULT_MODE)
        sort = str(sort or explore.DEFAULT_SORT)
        time = str(time or explore.DEFAULT_TIME)
        page_obj = explore.search(self._client_for(conf), mode, keyword, int(page), sort, time)
        items, total = _items_from_page(page_obj)
        return SearchPage(items=items, total=total, page=int(page), page_size=explore.LIB_PAGE_SIZE)

    def ranking(self, kind=None, page=1, conf=None):
        kind = str(kind or explore.DEFAULT_RANKING)
        page_obj = explore.ranking(self._client_for(conf), kind, int(page))
        items, total = _items_from_page(page_obj)
        return SearchPage(items=items, total=total, page=int(page), page_size=explore.LIB_PAGE_SIZE)

    def detail(self, work_id, conf=None):
        """禁漫本子详情 → WorkDetail。

        ``extra`` 里附带旧版界面使用的文本型字段（``likes_text/views_text``），
        让 bridge 的旧 ``album_detail`` 输出与改造前逐字节一致。
        """
        from core.downloader import album_url, cover_url
        album = self.get_album(work_id, conf=conf)
        aid = str(getattr(album, "album_id", "") or "")
        chapter_list = []
        for index in range(len(album)):
            try:
                photo = album.getindex(index)
            except Exception:
                continue
            photo_id = str(getattr(photo, "photo_id", "") or "")
            if not photo_id:
                continue
            chapter_list.append({
                "index": int(getattr(photo, "album_index", 0) or (index + 1)),
                "photo_id": photo_id,
                "title": str(getattr(photo, "name", "") or ""),
            })
        return WorkDetail(
            source=self.source,
            id=aid,
            kind="manga",
            title=str(getattr(album, "name", "") or ""),
            author=", ".join(str(a) for a in (getattr(album, "authors", None) or [])),
            author_list=list(getattr(album, "authors", None) or []),
            actor_list=list(getattr(album, "actors", None) or []),
            tags=[Tag(name=str(t)) for t in (getattr(album, "tags", None) or [])],
            cover_url=cover_url(aid),
            url=album_url(aid),
            pages=int(getattr(album, "page_count", 0) or 0),
            chapters=len(album),
            chapter_list=chapter_list,
            likes=_count_int(getattr(album, "likes", 0)),
            views=_count_int(getattr(album, "views", 0)),
            comments=int(getattr(album, "comment_count", 0) or 0),
            favorited=bool(getattr(album, "is_favorite", False)),
            liked=bool(getattr(album, "liked", False)),
            extra={
                "likes_text": _count_text(getattr(album, "likes", 0)),
                "views_text": _count_text(getattr(album, "views", 0)),
            },
        )

    def cover_url(self, work_id, variant="thumb"):
        """封面地址：``thumb`` 列表缩略图 / ``full`` 整本封面。"""
        from core import downloader
        size = "" if str(variant or "").lower() in ("full", "original") else downloader.COVER_SIZE
        return downloader.cover_url(str(work_id), size=size)

    def cover_bytes(self, work_id, variant="thumb", conf=None):
        from core import downloader
        if str(variant or "").lower() in ("full", "original"):
            return downloader.fetch_full_cover(str(work_id), conf=conf)
        return downloader.fetch_cover(str(work_id), conf=conf)

    def preview_pages(self, work_id, conf=None):
        from core import downloader
        aid = str(work_id or "").strip()
        if not aid:
            raise ValueError("本子 ID 为空")
        return downloader.fetch_preview_images(conf or config.load_conf(), aid)

    def open_online(self, conf, work_id):
        from core.online_reader import OnlineAlbum
        aid = str(work_id or "").strip()
        if not aid:
            raise ValueError("本子 ID 为空")
        return OnlineAlbum(conf or config.load_conf(), aid)

    def is_valid_page(self, path):
        """禁漫页面下载后统一由原生插件转成 JPEG，因此校验 JPEG 魔数。"""
        from core.downloader import is_jpeg_page
        return is_jpeg_page(path)

    def download_plan(self, detail, conf=None):
        if detail is None:
            raise ValueError("缺少作品详情")
        units = []
        rows = detail.chapter_list or []
        if rows:
            for index, row in enumerate(rows, start=1):
                units.append(DownloadUnit(
                    unit_id=str(row.get("photo_id") or ""),
                    index=int(row.get("index") or index),
                    title=str(row.get("title") or ""),
                ))
        else:
            units.append(DownloadUnit(unit_id=str(detail.id), index=1, title=str(detail.title or "")))
        return DownloadPlan(
            source=self.source,
            id=str(detail.id),
            title=str(detail.title or ""),
            author=str(detail.author or ""),
            author_id="",
            kind=str(detail.kind or "manga"),
            tags=[tag.name for tag in (detail.tags or [])],
            cover_url=str(detail.cover_url or ""),
            page_count=int(detail.pages or 0),
            chapters=max(1, int(detail.chapters or len(rows) or 1)),
            download_modes=["merge", "separate"],
            units=units,
        )
