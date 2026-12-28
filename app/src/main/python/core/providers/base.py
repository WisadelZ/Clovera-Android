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
"""Provider 统一抽象：数据结构、能力声明、错误类型与基类。

所有内容源（禁漫 / Pixiv / 以后的新源）都实现 :class:`Provider`，对外只暴露
统一的数据结构（本文件中的 dataclass），由 ``bridge.py`` 映射成界面用的 JSON。
字段取值约定见调研方案 §6.1 与 §9。
"""

from dataclasses import asdict, dataclass, field
from typing import Any, Dict, List, Optional

from core.net import (  # noqa: F401  (统一错误类型由 net 定义，这里转出给 Provider 实现使用)
    KIND_AUTH,
    KIND_CHALLENGE,
    KIND_NETWORK,
    KIND_NOT_FOUND,
    KIND_RATE_LIMITED,
    KIND_UNSUPPORTED,
    ProviderError,
)

# 作品类型（kind）取值
KIND_ILLUST = "illust"
KIND_MANGA = "manga"
KIND_NOVEL = "novel"

# 登录方式（login_mode）取值
LOGIN_PASSWORD = "password"          # 账号密码（禁漫）
LOGIN_WEBVIEW_COOKIE = "webview_cookie"  # 应用内 WebView 登录后取 Cookie（Pixiv）


def _as_dict(obj):
    """dataclass → JSON 友好的 dict（嵌套 dataclass 自动展开）。"""
    return asdict(obj)


@dataclass
class Tag:
    """标签：``name`` 为原文，``translated`` 为译名（没有则空串）。"""

    name: str = ""
    translated: str = ""

    def to_dict(self):
        return {"name": self.name, "translated": self.translated}


@dataclass
class WorkItem:
    """列表 / 搜索结果里的单个作品。"""

    source: str = ""
    id: str = ""
    kind: str = KIND_MANGA
    title: str = ""
    author: str = ""
    author_id: str = ""
    cover_url: str = ""
    tags: List[str] = field(default_factory=list)
    illust_type: Optional[int] = None   # Pixiv: -1 未指定 / 0 单图 / 1 多图 / 2 动图
    r18: bool = False
    aspect: Optional[float] = None      # 封面宽高比（缓存解码前用于占位）
    extra: Dict[str, Any] = field(default_factory=dict)

    def to_dict(self):
        return _as_dict(self)


@dataclass
class WorkDetail:
    """作品详情（比列表项多出简介、章节、计数与当前账号状态）。"""

    source: str = ""
    id: str = ""
    kind: str = KIND_MANGA
    title: str = ""
    author: str = ""
    author_id: str = ""
    author_url: str = ""
    author_list: List[str] = field(default_factory=list)
    actor_list: List[str] = field(default_factory=list)
    tags: List[Tag] = field(default_factory=list)
    description: str = ""
    cover_url: str = ""
    url: str = ""
    pages: int = 0
    chapters: int = 1
    chapter_list: List[Dict[str, Any]] = field(default_factory=list)
    likes: int = 0
    views: int = 0
    bookmarks: int = 0
    comments: int = 0
    illust_type: Optional[int] = None
    is_r18: bool = False
    created_at: str = ""
    reading_time: int = 0
    text_count: int = 0
    word_count: int = 0
    favorited: bool = False
    liked: bool = False
    capabilities: Dict[str, bool] = field(default_factory=dict)
    extra: Dict[str, Any] = field(default_factory=dict)

    def to_dict(self):
        data = _as_dict(self)
        data["tags"] = [tag.to_dict() for tag in self.tags]
        return data


@dataclass
class SearchPage:
    """一页搜索结果 / 榜单。

    ``capped`` 表示结果数被源侧上限截断（例如 Pixiv 最多 600 条）；
    ``last_page`` 是源侧能翻到的最后一页（未知为 0）；``has_more`` 为 None 表示由 ``total`` 推断。
    """

    items: List[WorkItem] = field(default_factory=list)
    total: int = 0
    page: int = 1
    page_size: int = 0
    last_page: int = 0
    accessible_total: Optional[int] = None
    has_more: Optional[bool] = None
    capped: bool = False
    extra: Dict[str, Any] = field(default_factory=dict)   # 页面级附加信息（如榜单日期/周期）

    def to_dict(self):
        return {
            "items": [item.to_dict() for item in self.items],
            "total": self.total,
            "page": self.page,
            "page_size": self.page_size,
            "last_page": self.last_page,
            "accessible_total": self.accessible_total,
            "has_more": self.has_more,
            "capped": self.capped,
            "extra": self.extra,
        }


@dataclass
class UserProfile:
    """画师 / 用户主页信息。"""

    source: str = ""
    id: str = ""
    name: str = ""
    account: str = ""            # Pixiv：pixivId；禁漫不适用
    avatar_url: str = ""
    background_url: str = ""
    comment: str = ""
    webpage: str = ""
    following: int = 0
    followers: Optional[int] = None
    works: int = 0
    premium: bool = False
    followed: bool = False
    followed_back: bool = False
    work_thumbs: List[Dict[str, Any]] = field(default_factory=list)
    extra: Dict[str, Any] = field(default_factory=dict)

    def to_dict(self):
        return _as_dict(self)


@dataclass
class UserListPage:
    """关注列表 / 画师作品列表等用户维度分页。"""

    items: List[UserProfile] = field(default_factory=list)
    total: int = 0
    offset: int = 0
    limit: int = 0
    has_more: bool = False

    def to_dict(self):
        return {
            "items": [item.to_dict() for item in self.items],
            "total": self.total,
            "offset": self.offset,
            "limit": self.limit,
            "has_more": self.has_more,
        }


@dataclass
class NovelDetail:
    """小说正文与段落结构（Pixiv 小说；禁漫不支持）。"""

    source: str = ""
    id: str = ""
    title: str = ""
    author: str = ""
    author_id: str = ""
    content: str = ""
    text_blocks: List[Dict[str, Any]] = field(default_factory=list)
    embedded_images: Dict[str, Any] = field(default_factory=dict)
    word_count: int = 0
    character_count: int = 0
    text_count: int = 0
    reading_time: int = 0
    pages: int = 0
    cover_url: str = ""
    description: str = ""
    tags: List[Tag] = field(default_factory=list)
    is_r18: bool = False
    is_login_only: bool = False
    created_at: str = ""
    extra: Dict[str, Any] = field(default_factory=dict)

    def to_dict(self):
        data = _as_dict(self)
        data["tags"] = [tag.to_dict() for tag in self.tags]
        return data


@dataclass
class DownloadUnit:
    """下载计划中的一个单元（一张图 / 一个章节 / 一篇小说）。"""

    unit_id: str = ""
    index: int = 1
    title: str = ""
    pages: List[Dict[str, Any]] = field(default_factory=list)

    def to_dict(self):
        return _as_dict(self)


@dataclass
class DownloadPlan:
    """统一下载计划：后端（DownloadBackend）按它落地目录、命名与元数据。"""

    source: str = ""
    id: str = ""
    title: str = ""
    author: str = ""
    author_id: str = ""
    kind: str = KIND_MANGA
    tags: List[str] = field(default_factory=list)
    cover_url: str = ""
    page_count: int = 0
    chapters: int = 1
    download_modes: List[str] = field(default_factory=lambda: ["merge", "separate"])
    units: List[DownloadUnit] = field(default_factory=list)
    extra: Dict[str, Any] = field(default_factory=dict)

    def to_dict(self):
        data = _as_dict(self)
        data["units"] = [unit.to_dict() for unit in self.units]
        return data


@dataclass
class Capabilities:
    """内容源能力声明：界面据此显示/隐藏入口与控件（``bridge.providers_state()`` 输出）。"""

    id: str = ""
    name: str = ""
    enabled: bool = True
    login_mode: str = "none"
    search: Dict[str, Any] = field(default_factory=dict)
    ranking: Dict[str, Any] = field(default_factory=dict)
    multi_chapter: bool = False
    preview: bool = False
    artist_page: bool = False
    media_kinds: List[str] = field(default_factory=list)
    favorite: bool = False
    like: bool = False
    comments: bool = False
    checkin: bool = False
    ugoira: str = "none"                 # 动图模式：none / play_on_tap
    requires_auth_for: List[str] = field(default_factory=list)
    image_headers: Dict[str, str] = field(default_factory=dict)
    domains: bool = False
    download_modes: List[str] = field(default_factory=lambda: ["merge", "separate"])

    def to_dict(self):
        return _as_dict(self)

    def to_entry(self):
        """``providers_state()`` 的单个源条目：§6.1 的扁平字段 + 嵌套 ``capabilities``。"""
        flat = self.to_dict()
        cap_keys = (
            "search", "ranking", "multi_chapter", "preview", "artist_page",
            "media_kinds", "favorite", "like", "comments", "checkin", "ugoira",
            "requires_auth_for", "image_headers", "domains", "download_modes",
        )
        entry = dict(flat)
        entry["capabilities"] = {key: flat[key] for key in cap_keys}
        return entry


class Provider(object):
    """内容源基类：子类声明 ``source`` / ``name`` 并实现 :meth:`capabilities` 与各能力方法。

    未实现的能力统一抛 ``ProviderError(KIND_UNSUPPORTED, ...)``，由 bridge 的 ``_fail`` 映射。
    """

    source = ""
    name = ""

    def capabilities(self):
        """返回 :class:`Capabilities`。"""
        raise NotImplementedError

    def _unsupported(self, action):
        return ProviderError(KIND_UNSUPPORTED, "%s 不支持%s" % (self.name or self.source, action))

    def search(self, keyword, page=1, sort="latest", time="all", mode="all", date_range=None):
        """搜索作品，返回 :class:`SearchPage`。"""
        raise self._unsupported("搜索")

    def ranking(self, kind="day", page=1):
        """榜单，返回 :class:`SearchPage`。"""
        raise self._unsupported("榜单")

    def detail(self, work_id, conf=None):
        """作品详情，返回 :class:`WorkDetail`。"""
        raise self._unsupported("作品详情")

    def work_pages(self, work_id, conf=None):
        """作品各页信息（原图 URL / 宽高），供下载后端使用。"""
        raise self._unsupported("页面列表")

    def is_valid_page(self, path):
        """这一页图片文件是否有效（下载完整性校验；各源按自己的落盘格式判断）。"""
        raise self._unsupported("页面校验")

    def novel_detail(self, work_id, conf=None):
        """小说详情与正文，返回 :class:`NovelDetail`。"""
        raise self._unsupported("小说")

    def preview_pages(self, work_id, conf=None):
        """第一话前几页预览，返回 ``[{"data": bytes, "size": (w, h)}, ...]``。"""
        raise self._unsupported("预览")

    def open_online(self, conf, work_id):
        """打开在线阅读会话（由各源返回对应文档对象，供 bridge 登记句柄）。"""
        raise self._unsupported("在线阅读")

    def download_plan(self, detail):
        """由详情生成 :class:`DownloadPlan`。"""
        raise self._unsupported("下载")


class DownloadBackend(object):
    """下载执行后端协议：把「取图/生成单元产物」与 ``jmcomic`` 解耦。

    任务的调度、状态机、产物整理（合并 / 搬移 / 元数据 / 清理）仍由
    :class:`core.task_queue.TaskQueue` 统一负责；后端只做两件事：

    - :meth:`plan`：准备元数据（标题 / 作者 / 标签 / 页数 / 章节 / 封面等），
      并把需要的信息挂到 ``task`` 上或写入返回值；
    - :meth:`run`：把图片与单元 PDF 落到暂存目录，返回 ``stage_entries``
      （形状 ``[[章节序号, 章节名, 图片目录, PDF 路径, 章节ID], ...]``）。
    """

    source = ""

    def plan(self, task, conf):
        """准备任务元数据并返回信息字典（缺省返回空字典）。"""
        return {}

    def run(self, task, stage_dir, conf, reporter, abort_check):
        """执行一次下载尝试，返回 ``stage_entries``（需在暂停/取消检查点前返回空列表）。"""
        raise NotImplementedError
