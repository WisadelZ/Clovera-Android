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
"""在线浏览：把站点上的本子按「逐页取图」暴露出来，接口与 :class:`core.reader.Reader` 一致。

浏览层（``ui.reader_view``）只依赖 ``page_count`` / ``numbered_pages`` / ``name`` /
``page_name`` / ``size`` / ``render`` 这几项，因此在线本子与本地文件可以共用同一套界面：
横竖式切换、左右翻页、分段加载、相邻页预取全部直接复用。

页面按需取：只有浏览到某页时才请求该页图片并解密，取到的尺寸会缓存下来。
"""

import threading
from concurrent.futures import ThreadPoolExecutor

from core import account
from core.downloader import build_option, fetch_page_image, needs_login_to_view

# 还没取到的页按这个尺寸给个占位比例（竖式列宽、横式等比缩放都靠它先排出布局）
DEFAULT_PAGE_SIZE = (1000, 1414)

# 取章节标题 / 页数时的并发（每章一次 `check_photo`，串行时几十章要等几十个网络来回；
# 并发后总耗时≈最慢那一章。并发数不宜过大，避免触发站点的风控与限流）
CHAPTER_WORKERS = 10

# 章节列表（标题 / 起始页 / 页数）的**进程内缓存**：{本子ID: [行]}。
#
# 为什么要有：详情页已经为「补章节标题」逐章取过一次详情，阅读器再取一次就是重复联网
# （用户反馈「进过详情页，点开阅读器还是要重新加载章节列表，很慢」）。这里让两端共用
# 同一份结果：详情页算好后写入，阅读器直接命中。
_rows_cache = {}
_ROWS_CACHE_MAX = 8


def cached_rows(album_id):
    """取缓存里的章节列表（没有时返回空列表）。"""
    return list(_rows_cache.get(str(album_id)) or [])


def cache_rows(album_id, rows):
    """把章节列表放进缓存（最多留最近几本）。"""
    rows = [dict(row) for row in (rows or [])]
    if not rows:
        return
    _rows_cache[str(album_id)] = rows
    while len(_rows_cache) > _ROWS_CACHE_MAX:
        _rows_cache.pop(next(iter(_rows_cache)))


def clear_rows_cache():
    """清空章节列表内存缓存（设置页「清除缓存」时调用）。"""
    _rows_cache.clear()


class OnlineAlbumError(Exception):
    """打不开本子或定位不到页面时抛出，由界面提示用户。"""


def _open(conf, album_id, with_login):
    """建客户端并取本子详情；打不开时抛 OnlineAlbumError。"""
    client = build_option(conf, with_login=with_login).new_jm_client()
    try:
        album = client.get_album_detail(album_id)
    except Exception as exc:
        raise OnlineAlbumError(exc)
    return client, album


class OnlineAlbum:
    """在线本子：按全局页号（跨章节连续编号）逐页取图。"""

    kind = "images"
    numbered_pages = True          # 右下角显示「当前页/总页数」而不是图片名

    def __init__(self, conf, album_id):
        try:
            # 浏览也属于取图流程，默认不带登录态，避免白白消耗下载额度
            self._client, self._album = _open(conf, album_id, with_login=False)
        except OnlineAlbumError as exc:
            cause = exc.args[0] if exc.args else None
            # 只有服务端明确表示本子取不到时才用登录态重试，其余错误直接报错
            if not (needs_login_to_view(cause) and account.is_logged_in()):
                raise
            self._client, self._album = _open(conf, album_id, with_login=True)
        self.album_id = str(album_id)
        self.name = self._album.name
        self.page_count = int(self._album.page_count or 0)
        if not self.page_count:
            raise OnlineAlbumError("这个本子没有可浏览的页面")
        self._lock = threading.Lock()
        self._chapters = {}        # 章节序号 -> JmPhotoDetail（已补全图片 URL）
        self._pages = {}           # 全局页号 -> (章节序号, 章节内页号)
        self._sizes = {}           # 全局页号 -> (宽, 高)

    def page_name(self, index):
        return self.name

    def chapters(self):
        """章节列表：每章的标题、起始全局页号与页数（另带章节 ID 与序号，供选章下载用）。

        各章页数要先取一次章节详情（``check_photo``）才知道，因此首次调用会联网；
        **并发**取（见 :data:`CHAPTER_WORKERS`），结果缓存在会话里，阅读时本来也会取。
        若详情页已经算好过一份（:func:`cache_rows`），这里直接命中、**零联网**。
        """
        cached = cached_rows(self.album_id)
        if cached:
            return cached
        total = len(self._album)
        self._prefetch_chapters(range(total))
        result = []
        offset = 0
        for index in range(total):
            chapter = self._chapter(index)
            count = len(chapter)
            result.append({
                "title": str(getattr(chapter, "title", "") or ""),
                "start": offset,
                "pages": count,
                "photo_id": str(getattr(chapter, "photo_id", "") or ""),
                "index": int(getattr(chapter, "album_index", 0) or 0),
            })
            offset += count
        cache_rows(self.album_id, result)
        return result

    def _prefetch_chapters(self, indexes):
        """并发把若干章的详情取回并缓存（已缓存的跳过）；单章失败不影响其余章节。"""
        pending = []
        with self._lock:
            for index in indexes:
                if index not in self._chapters:
                    pending.append(index)
        if not pending:
            return
        with ThreadPoolExecutor(max_workers=min(CHAPTER_WORKERS, len(pending))) as pool:
            list(pool.map(self._try_chapter, pending))

    def _try_chapter(self, index):
        """取一章详情；失败时静默（后续 :meth:`_chapter` 还会再抛给调用方）。"""
        try:
            return self._chapter(index)
        except Exception:
            return None

    def size(self, index):
        """该页图片的像素尺寸；还没取到该页时先返回占位尺寸。"""
        return self._sizes.get(index, DEFAULT_PAGE_SIZE)

    def render(self, index):
        """取该页图片字节（已解密），只在内存中处理。"""
        chapter, local = self._locate(index)
        page = fetch_page_image(self._client, self._chapter(chapter).getindex(local))
        self._sizes[index] = page["size"]
        return page["data"]

    # ------------------------------------------------------------------
    # 章节 / 页码定位
    # ------------------------------------------------------------------
    def _chapter(self, index):
        """取某一章的详情（含图片 URL）并缓存。

        本子详情里只有章节列表，图片 URL 与各章页数都要再取一次章节详情才有。
        """
        with self._lock:
            chapter = self._chapters.get(index)
        if chapter is None:
            try:
                chapter = self._album[index]
                self._client.check_photo(chapter)
            except Exception as exc:
                raise OnlineAlbumError(exc)
            with self._lock:
                self._chapters[index] = chapter
        return chapter

    def _locate(self, index):
        """把全局页号定位成 (章节序号, 章节内页号)。

        章节详情有缓存，遍历只是累加各章页数，代价很小。
        """
        if not 0 <= index < self.page_count:
            raise OnlineAlbumError("页号超出范围")
        with self._lock:
            known = self._pages.get(index)
        if known is not None:
            return known
        offset = 0
        for chapter in range(len(self._album)):
            count = len(self._chapter(chapter))
            if index < offset + count:
                found = (chapter, index - offset)
                with self._lock:
                    self._pages[index] = found
                return found
            offset += count
        raise OnlineAlbumError("页号超出范围")
