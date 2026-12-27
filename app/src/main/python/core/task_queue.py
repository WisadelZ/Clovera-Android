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
"""下载任务队列：任务状态机、调度线程、进度聚合与持久化。

设计要点：

- **一个任务 = 一个章节（单独下载）或一个本子（合并下载）**：v2.6.2 起，单章下载
  让「每个章节各占一条任务」，合并下载则整本只占一条任务；两种都先下到**暂存目录**，
  下载完成后再整理到最终位置（见 :mod:`core.album_info`）。
- **暂存目录按任务 ID 固定**（``<下载目录>/.jm2pdf-stage-<任务ID>``）：暂停 / 取消后
  再次继续时落在**同一目录**，jmcomic 命中 ``download.cache`` 会跳过已下好的图片，
  因此「断点续传」是真的从中断处接着下，而不是整本重下。
- **进度来自插件钩子**：见 :mod:`core.progress_plugin`，本模块只做聚合、节流与落盘。
  合并下载在开跑前会**并发预取各章页数与标题**（见 :func:`_prefetch_merge_info`），
  总页数因此一开始就已知，进度条不会长期停在「页数未知」。
- **暂停 / 取消 = 给实体置 skip**：剩余章节 / 图片被优雅跳过，已下载的图片保留
  （见上一条），未下完的半成品会被清掉；继续时接着下即可。
- **合并失败可无限次重试或跳过**：合并 PDF 失败时任务停在「合并失败」，由用户选择
  「重试」（只重跑合并，不重新下载）或「跳过」（保留各章自己的产物）。
- **关窗可恢复**：队列落盘到 config/ 目录下的 ``queue.json``，下次启动把未完成任务恢复为
  已暂停，由用户决定何时继续；启动时顺手清掉不属于未完成任务的暂存 / 临时目录
  （见 :meth:`TaskQueue.cleanup_stale_dirs`），下载目录里不会留下「幽灵文件夹」。
"""

import json
import logging
import os
import shutil
import threading
import time
from collections import deque

from core import account, album_info, pdf_metadata, progress_plugin
from core import config as conf_mod
from core import library
from core.config import config_dir
from core.downloader import (JOB_DIR_RULE, STAGE_PREFIX, build_option,
                             cover_jpeg_bytes, download_chapters, download_failures,
                             download_one_chapter, fetch_chapter_infos,
                             needs_login_to_view, send_mail)
from core.providers.base import DownloadBackend

logger = logging.getLogger(__name__)

# ---------------------------------------------------------------- 状态

STATUS_WAITING = "waiting"
STATUS_RUNNING = "running"
STATUS_PAUSED = "paused"
STATUS_DONE = "done"
STATUS_FAILED = "failed"
STATUS_MERGE_FAILED = "merge_failed"
STATUS_CANCELED = "canceled"

# 界面筛选顺序
TASK_STATUSES = (STATUS_WAITING, STATUS_RUNNING, STATUS_PAUSED,
                 STATUS_DONE, STATUS_FAILED, STATUS_MERGE_FAILED, STATUS_CANCELED)

# 需要调度线程操心的状态（未结束）
UNFINISHED_STATUSES = (STATUS_WAITING, STATUS_RUNNING, STATUS_PAUSED)
# 视为「队列有活动任务」（供界面置灰按钮）
ACTIVE_STATUSES = (STATUS_WAITING, STATUS_RUNNING)
# 已结束（含「合并失败」：它同样不再由调度线程推进，等用户决定重试或跳过）
FINISHED_STATUSES = (STATUS_DONE, STATUS_FAILED, STATUS_CANCELED, STATUS_MERGE_FAILED)

# 下载模式
MODE_SEPARATE = "separate"      # 单独下载：一个任务一个章节
MODE_MERGE = "merge"            # 合并下载：一个任务一个本子

# 筛选菜单里的「全部」
FILTER_ALL = "all"

# ---------------------------------------------------------------- 排序 / 持久化

TASK_SORT_KEYS = ("added", "id", "name", "progress")
DEFAULT_SORT_KEY = "added"
# 进度默认从高到低更有参考价值，其余按升序
SORT_DESC_DEFAULT = {"added": False, "id": False, "name": False, "progress": True}

QUEUE_FILENAME = "queue.json"
QUEUE_VERSION = 4
DEFAULT_SOURCE = "jm"
# 已结束的任务最多保留多少条，避免 queue.json 无限增长
QUEUE_HISTORY_LIMIT = 200

# 临时「垃圾暂存」目录前缀（清理取消任务时把零散文件先集中到它，再整目录删除）
TRASH_PREFIX = ".jm2pdf-trash-"

# 启动时清理的「幽灵目录」前缀：下载暂存目录、整理用的临时目录
_STALE_DIR_PREFIXES = (STAGE_PREFIX, TRASH_PREFIX, ".jm2pdf-")


class MergeFailedError(Exception):
    """合并 PDF 失败（下载本身已成功）：任务停在「合并失败」，由用户选择重试或跳过。"""


# ---------------------------------------------------------------- 进度

# 速度滑窗（秒）与采样上限
SPEED_WINDOW = 10.0
MAX_SPEED_SAMPLES = 600
# 界面刷新节流间隔（秒）：钩子来自多个下载线程，必须收敛刷新频率
NOTIFY_INTERVAL = 0.4
# 进度落盘间隔（秒）
SAVE_INTERVAL = 2.0
# 调度线程空转等待（秒）
WORKER_WAIT = 0.25


def queue_path():
    """队列文件路径：config/ 目录下（与 conf.yml 同级，打包后为 exe 所在目录）。"""
    return os.path.join(config_dir(), QUEUE_FILENAME)


def format_size(value):
    """把字节数格式化成 "2.4 MB" 这样的短文本（界面上再补 "/s"）。"""
    try:
        value = float(value)
    except (TypeError, ValueError):
        value = 0.0
    if value < 1024:
        return "%.0f B" % max(0.0, value)
    for unit in ("KB", "MB"):
        value /= 1024.0
        if value < 1024:
            return "%.1f %s" % (value, unit)
    return "%.1f GB" % (value / 1024.0)


def format_duration(seconds):
    """把秒数格式化成 mm:ss / hh:mm:ss。"""
    try:
        total = int(max(0.0, float(seconds)))
    except (TypeError, ValueError):
        return "--:--"
    hours, remain = divmod(total, 3600)
    minutes, secs = divmod(remain, 60)
    if hours:
        return "%d:%02d:%02d" % (hours, minutes, secs)
    return "%02d:%02d" % (minutes, secs)


def _as_int(value):
    try:
        return max(0, int(value))
    except (TypeError, ValueError):
        return 0


def _as_float(value):
    try:
        return max(0.0, float(value))
    except (TypeError, ValueError):
        return 0.0


def _error_text(error):
    """把异常整理成一行短文本（完整内容仍会进日志区）。"""
    text = str(error).strip().replace("\n", " ")
    if not text:
        text = error.__class__.__name__
    return text[:300]


def _file_size(path):
    try:
        return os.path.getsize(path)
    except OSError:
        return 0


# ---------------------------------------------------------------- 任务


class DownloadTask:
    """一个下载任务：单独下载时是**一个章节**，合并下载时是**一个本子**。"""

    def __init__(self, seq, album_id, mode=MODE_SEPARATE, photo_ids=None,
                 photo_id="", to_pdf=True, discard_images=False,
                 chapter_index=0, chapter_title="", source="jm",
                 illust_type=None):
        self.seq = int(seq)
        self.id = "t-%04d" % self.seq
        self.album_id = str(album_id)
        # 来源（jm / pixiv / ...）：任务身份与后端选择都带来源，同 ID 异源互不覆盖
        self.source = str(source or DEFAULT_SOURCE).strip().lower() or DEFAULT_SOURCE
        # 作品类型（Pixiv：illustType=2 为动图；禁漫/未知为 None）：任务卡据此显示「动图」角标
        if illust_type is None or str(illust_type).strip() == "":
            self.illust_type = None
        else:
            value = _as_int(illust_type)
            self.illust_type = value if value >= 0 else None
        # ---- 任务形态（入队时快照，运行期不再读配置）
        self.mode = mode if mode in (MODE_SEPARATE, MODE_MERGE) else MODE_SEPARATE
        self.photo_id = str(photo_id or "")      # 单独下载：这一条任务负责的章节
        self.photo_ids = [str(item) for item in (photo_ids or [])]   # 合并下载：选中的章节（空 = 整本）
        self.to_pdf = bool(to_pdf)
        # 「不保留图片」：生成了 PDF 就把对应的图片目录清掉（入队时快照，与 to_pdf 绑定）
        self.discard_images = bool(discard_images) and self.to_pdf
        self.chapter_index = _as_int(chapter_index)   # 章节在本子中的序号（1 起，展示用）
        self.chapter_title = str(chapter_title or "")
        self.name = ""
        self.pages_total = 0        # 未拿到前为 0（界面显示「页数未知」）
        self.pages_done = 0         # after_image 计数（含命中缓存而跳过的图片）
        self.bytes_done = 0
        self.status = STATUS_WAITING
        self.error = ""
        self.interrupted = False    # 上次退出时还在下载
        self.output_dir = ""
        self.pdfs = []
        self.created_at = time.time()
        self.started_at = 0.0
        self.finished_at = 0.0
        self.duration = 0.0
        # ---- 产物整理（合并失败后可重试 / 跳过，因此要落盘）
        self.stage_dir = ""         # 本次下载的暂存目录
        # 暂存里的章节条目 [[章节序号, 章节名, 图片目录, PDF 路径, 章节ID], ...]，按章节顺序
        self.stage_entries = []
        self.merge_target = ""      # 合并产物的基名（`<整本名>`；重试时沿用）
        self.merge_pdfs = []        # 待合并 / 已合并的各章 PDF（按章节顺序）
        self.merge_title = ""       # 合并 PDF 要用的整本元数据
        self.merge_author = ""
        self.merge_tags = ""
        self.merge_pages = 0        # 合并后的实际页数（合并 PDF 的元数据用它）
        self.album_chapters = 0     # 本子总章节数（章节序号前缀的位数按它定）
        self.album_pages = 0        # 整本总页数（总文件夹里的整本资料用它）
        self.album_first_id = ""    # 第一章的章节 ID（整本封面 / 完整资料按它取）
        # 作品是否 R18（Pixiv 安全模式用；旧队列数据缺字段按 False）：运行期 + 落盘
        self.is_r18 = False
        # 章节标题表 {章节ID: 标题}：合并下载开跑前并发取回（PDF 大纲 / 进度预取共用），
        # 运行期字段（不落盘）
        self.chapter_titles = {}
        # 本次计划下载的章节 ID（准备阶段一次算好：用于绑定进度接收器与预取页数），运行期
        self.chapter_ids = []
        # 单独下载（多章节）的总文件夹路径：**准备阶段就建好**，运行期字段
        self.bundle_dir = ""
        # 整本封面（JPEG 字节）：准备阶段取回，供总文件夹封面 / 合并 PDF 首页用，运行期
        self.cover_jpeg = None
        self.prepared = False       # 准备工作是否已完成（避免重复做）
        # 本轮是否真的把成品落到了最终位置（决定「暂停请求晚到」时按已完成处理），运行期
        self.product_placed = False
        # 本轮「命中缓存、没重新下载」的图片数（续传进度的实感来源），运行期
        self.cache_hits = 0
        # 运行期字段（不落盘）
        self.album = None           # 本次下载取回的本子实体（整理产物时用）
        self.plan_data = {}         # Provider 后端的准备信息（页列表/封面等），运行期不落盘
        self.pages_from_album = False   # 本轮总页数是否已由本子详情给出（否则按章累加）
        self.cancel_requested = False
        self.pause_requested = False
        self.skipped = False        # 本次运行是否有章节 / 图片被跳过（决定能不能算「已完成」）
        self.inflight = False       # 本次下载调用是否还在跑（暂停 / 取消后会在后台收尾）
        # 这个任务写下过的图片路径（跨轮累积）：取消时只清这些，既有的下载（一直命中
        # 缓存、从没被本任务写过）不碰。跨轮累积是必须的：暂停 → 继续会在新一轮里把
        # 上一轮写下的图片当成「已存在」跳过，若按轮记录就会漏清、留下半个文件夹。
        self.new_files = set()
        # 这个任务碰过的文件夹（章节文件夹 / 本子根目录，跨轮累积）：jmcomic 会先把
        # 文件夹建出来再逐张下图，所以「还没写入任何图片就被取消」时会留下空文件夹，
        # 只有记下文件夹本身才能在取消时把它清掉
        self.work_dirs = set()
        self.state_version = 0      # 用户意图版本：暂停 / 取消 / 继续都会 +1，用来防止
        #                             收尾时把用户刚改过的状态覆盖回去
        self.samples = deque(maxlen=MAX_SPEED_SAMPLES)

    # ---- 任务身份

    def key(self):
        """任务去重用的身份：同来源 + 同一本子 + 同一模式 + 同一批章节才算重复。"""
        return "%s|%s|%s|%s|%s" % (self.source, self.album_id, self.mode,
                                   self.photo_id, ",".join(sorted(self.photo_ids)))

    def chapter_label(self):
        """展示用的章节标签（如「第3话」）；整本（合并）任务返回空串。"""
        if self.chapter_title:
            return self.chapter_title
        if self.chapter_index:
            return "#%d" % self.chapter_index
        return ""

    # ---- 进度指标

    def progress(self):
        """已完成比例；总页数未知时返回 None（界面显示不定态进度条）。"""
        if not self.pages_total:
            return None
        return max(0.0, min(1.0, self.pages_done / float(self.pages_total)))

    @property
    def page_rate(self):
        """页 / 秒（滑窗）；采样不足时返回 0。"""
        return self._rate(1)

    @property
    def byte_rate(self):
        """字节 / 秒（滑窗）。"""
        return self._rate(2)

    @property
    def eta(self):
        """预计剩余秒数；页数或速度未知时返回 None。"""
        rate = self.page_rate
        if not rate or not self.pages_total:
            return None
        remain = max(0, self.pages_total - self.pages_done)
        return remain / rate

    def _rate(self, index):
        samples = self.samples
        if len(samples) < 2:
            return 0.0
        first, last = samples[0], samples[-1]
        span = last[0] - first[0]
        if span <= 0.5:
            return 0.0
        return max(0.0, (last[index] - first[index]) / span)

    # ---- 落盘

    def to_dict(self):
        return {
            "seq": self.seq,
            "id": self.id,
            "album_id": self.album_id,
            "source": self.source,
            "illust_type": self.illust_type,
            "mode": self.mode,
            "photo_id": self.photo_id,
            "photo_ids": list(self.photo_ids),
            "to_pdf": self.to_pdf,
            "discard_images": self.discard_images,
            "chapter_index": self.chapter_index,
            "chapter_title": self.chapter_title,
            "name": self.name,
            "pages_total": self.pages_total,
            "pages_done": self.pages_done,
            "bytes_done": self.bytes_done,
            "status": self.status,
            "error": self.error,
            "interrupted": self.interrupted,
            "output_dir": self.output_dir,
            "pdfs": list(self.pdfs),
            "created_at": self.created_at,
            "started_at": self.started_at,
            "finished_at": self.finished_at,
            "duration": self.duration,
            "stage_dir": self.stage_dir,
            "stage_entries": [list(entry) for entry in self.stage_entries],
            "merge_target": self.merge_target,
            "merge_pdfs": list(self.merge_pdfs),
            "merge_title": self.merge_title,
            "merge_author": self.merge_author,
            "merge_tags": self.merge_tags,
            "is_r18": self.is_r18,
            "merge_pages": self.merge_pages,
            "album_chapters": self.album_chapters,
            "album_pages": self.album_pages,
            "album_first_id": self.album_first_id,
        }

    @classmethod
    def from_dict(cls, data):
        """从落盘数据还原任务；缺少本子 ID 的坏数据返回 None。"""
        if not isinstance(data, dict):
            return None
        album_id = str(data.get("album_id") or "").strip()
        if not album_id:
            return None
        task = cls(_as_int(data.get("seq")), album_id,
                   mode=str(data.get("mode") or MODE_SEPARATE),
                   photo_ids=data.get("photo_ids") or [],
                   photo_id=str(data.get("photo_id") or ""),
                   to_pdf=bool(data.get("to_pdf", True)),
                   discard_images=bool(data.get("discard_images", False)),
                   chapter_index=_as_int(data.get("chapter_index")),
                   chapter_title=str(data.get("chapter_title") or ""),
                   source=str(data.get("source") or DEFAULT_SOURCE),
                   illust_type=data.get("illust_type"))
        task.id = str(data.get("id") or task.id)
        task.name = str(data.get("name") or "")
        task.pages_total = _as_int(data.get("pages_total"))
        task.pages_done = _as_int(data.get("pages_done"))
        task.bytes_done = _as_int(data.get("bytes_done"))
        status = str(data.get("status") or STATUS_WAITING)
        task.status = status if status in TASK_STATUSES else STATUS_WAITING
        task.error = str(data.get("error") or "")
        task.interrupted = bool(data.get("interrupted"))
        task.output_dir = str(data.get("output_dir") or "")
        task.pdfs = [str(path) for path in (data.get("pdfs") or [])]
        task.created_at = _as_float(data.get("created_at"))
        task.started_at = _as_float(data.get("started_at"))
        task.finished_at = _as_float(data.get("finished_at"))
        task.duration = _as_float(data.get("duration"))
        task.pages_done = min(task.pages_done, task.pages_total) if task.pages_total else task.pages_done
        task.stage_dir = str(data.get("stage_dir") or "")
        task.stage_entries = [list(entry) for entry in (data.get("stage_entries") or [])]
        task.merge_target = str(data.get("merge_target") or "")
        task.merge_pdfs = [str(path) for path in (data.get("merge_pdfs") or [])]
        task.merge_title = str(data.get("merge_title") or "")
        task.merge_author = str(data.get("merge_author") or "")
        task.merge_tags = str(data.get("merge_tags") or "")
        task.is_r18 = bool(data.get("is_r18"))
        task.merge_pages = _as_int(data.get("merge_pages"))
        task.album_chapters = _as_int(data.get("album_chapters"))
        task.album_pages = _as_int(data.get("album_pages"))
        task.album_first_id = str(data.get("album_first_id") or "")
        return task


# ---------------------------------------------------------------- 过滤 / 排序（纯函数）


def filter_tasks(tasks, keyword, status):
    """按关键词（本子 ID / 名称）与状态过滤任务。"""
    keyword = (keyword or "").strip().lower()
    result = []
    for task in tasks:
        if status and status != FILTER_ALL and task.status != status:
            continue
        if keyword and keyword not in task.album_id.lower() \
                and keyword not in (task.name or "").lower():
            continue
        result.append(task)
    return result


def sort_tasks(tasks, key, desc):
    """排序：加入顺序 / 本子 ID / 名称 / 进度。"""
    if key == "id":
        ordered = sorted(tasks, key=lambda task: task.album_id)
    elif key == "name":
        ordered = sorted(tasks, key=lambda task: (task.name or "").lower())
    elif key == "progress":
        ordered = sorted(tasks, key=lambda task: (
            task.progress() if task.progress() is not None else -1.0))
    else:
        ordered = sorted(tasks, key=lambda task: task.seq)
    if desc:
        ordered.reverse()
    return ordered


# ---------------------------------------------------------------- 进度接收器


class _TaskReporter(progress_plugin.ProgressSink):
    """把插件钩子转成任务进度。

    钩子运行在 jmcomic 的下载线程里，这里只做「加锁累加 + 节流通知」，
    绝不碰任何界面控件（界面刷新由队列回调转交会话事件循环执行）。
    """

    def __init__(self, queue, task):
        self._queue = queue
        self._task = task
        self._album = None          # before_album 拿到的本子实体（用于「把剩下的一起掐掉」）

    def _aborted(self):
        task = self._task
        return bool(task.cancel_requested or task.pause_requested)

    def _request_abort(self):
        """请求跳过时打上标记，并**把还没开始的章节与图片统统置 skip**。

        被跳过过的本子一定有页面没下（jmcomic 会把跳过的实体当作成功，不报失败），
        因此这一标记用来保证它只能停在「已暂停 / 已取消」，不会被误判成「已完成」。

        【为什么要一次性置 skip】暂停 / 取消时，jmcomic 的各章图片线程池里可能还排着
        成百上千张待下图片，逐张等它们走到钩子再跳过就要等很久（用户反馈「收尾时间过长」）。
        这里在察觉停下意图的第一时间，把专辑里**所有**章节（以及已加载出图片列表的章节内
        所有图片）都置 skip —— 还没开始的活儿当场作废，剩下的只有真正在途的几十个请求。
        「该掐的就掐」，不心疼这一点流量。
        """
        with self._queue.lock:
            self._task.skipped = True
        self._skip_remaining()
        return True

    def _skip_remaining(self):
        """把本子上还没开始的章节 / 图片全部置 skip（异常一律吞掉，只为加速收尾）。"""
        album = self._album
        if album is None:
            return
        try:
            for index in range(len(album)):
                photo = album.getindex(index)
                photo.skip = True
                try:
                    for image in photo:          # page_arr 已加载时才有图片实体
                        image.skip = True
                except Exception:
                    pass
        except Exception:
            pass

    def _record_dirs(self, dirs):
        """记下本任务碰过的文件夹（取消时用来清掉空文件夹）。"""
        with self._queue.lock:
            for path in dirs:
                if path:
                    self._task.work_dirs.add(path)

    # ---- 实体无关的进度入口（Provider 后端与旧钩子共用同一套累加语义） ----

    def on_album_start_meta(self, name="", pages=0, dirs=None):
        """整本 / 作品开始：登记名称、整本总页数与碰过的目录。返回是否已请求停下。"""
        if dirs:
            self._record_dirs(dirs)
        task = self._task
        with self._queue.lock:
            if name and not task.name:
                task.name = str(name)
            count = _as_int(pages)
            # 整本合并：总页数直接取详情；其余情况（单章 / 部分章节合并）按单元累加
            if count and task.mode == MODE_MERGE and not task.photo_ids:
                task.pages_total = count
                task.pages_from_album = True
            task.samples.clear()
            task.samples.append((time.time(), task.pages_done, task.bytes_done))
        self._queue.notify(force=True)
        return self._aborted()

    def on_unit_start(self, directory="", pages=0):
        """一个下载单元（章节 / 单篇作品）开始：登记目录与页数。返回是否已请求停下。"""
        if directory:
            self._record_dirs([directory])
        task = self._task
        with self._queue.lock:
            if task.pages_from_album:
                pass
            elif _as_int(pages):
                task.pages_total += _as_int(pages)
        self._queue.touch(task)
        return self._aborted()

    def on_page_start(self, path="", exists=False):
        """一页图片开始处理；``exists=True`` 表示命中缓存（无需重新下载）。"""
        if exists:
            with self._queue.lock:
                self._task.cache_hits += 1
        return self._aborted()

    def on_page_done(self, path="", is_new=False, size=None):
        """一页图片处理完成：累加页数 / 字节数；``is_new=True`` 记入取消清理清单。"""
        task = self._task
        with self._queue.lock:
            task.pages_done += 1
            if size is None:
                size = _file_size(path)
            if size:
                task.bytes_done += size
            if path and is_new:
                task.new_files.add(path)
        self._queue.touch(task)

    def on_unit_done(self, directory=""):
        """一个下载单元完成。"""
        if directory:
            self._record_dirs([directory])
        self._queue.touch(self._task, force=True)

    def on_backend_end(self):
        """本轮下载后端结束（落一次进度盘）。"""
        self._queue.touch(self._task, force=True)

    # ---- jmcomic 钩子：转发到上面的实体无关入口，行为与改造前一致 ----

    def on_album_start(self, album):
        self._album = album
        aborted = self.on_album_start_meta(
            str(getattr(album, "name", "") or ""),
            _as_int(getattr(album, "page_count", 0)),
            [getattr(album, "save_path", "")])
        return self._request_abort() if aborted else False

    def on_photo(self, photo):
        # photo.save_path 是这一章的图片文件夹：jmcomic 在 before_photo 之前就已建好，
        # 因此哪怕一张图都还没下完，取消时也能把它清掉
        try:
            count = len(photo)
        except Exception:
            count = 0
        aborted = self.on_unit_start(getattr(photo, "save_path", "") or "", count)
        return self._request_abort() if aborted else False

    def on_image_start(self, image):
        # 命中缓存（这张图上一轮已下好）的图不计入「新下载」，单独计数用于日志说明
        aborted = self.on_page_start(getattr(image, "save_path", "") or "",
                                     bool(getattr(image, "exists", False)))
        return self._request_abort() if aborted else False

    def on_image_done(self, image):
        save_path = getattr(image, "save_path", "") or ""
        self.on_page_done(save_path, is_new=bool(save_path) and not getattr(image, "exists", False))

    def on_photo_done(self, photo):
        self.on_unit_done(getattr(photo, "save_path", "") or "")

    def on_album_end(self, album):
        self.on_backend_end()


# ---------------------------------------------------------------- 队列


class TaskQueue:
    """下载任务队列：调度、进度、暂停 / 取消 / 重试与持久化。"""

    def __init__(self, conf_provider, log=None, t=None, on_change=None,
                 on_finished=None):
        self._conf_provider = conf_provider
        self._log = log or (lambda message: None)
        self._t = t or (lambda key, **kwargs: key)
        self._on_change = on_change
        # 任务收尾回调（下载完成 / 失败 / 取消 / 合并失败跳过后触发一次）：界面据此刷新本地状态角标
        self._on_finished = on_finished

        self.lock = threading.RLock()
        self._cond = threading.Condition(self.lock)
        self._tasks = []
        self._seq = 0
        self._workers = []
        self._pause_all = False
        self._stopping = False
        # 「按本子」的串行锁：建总文件夹、往总文件夹里搬章节时用（同一本子的多个
        # 章节任务是并发跑的，必须串行化这几步，否则会出现两个主文件夹）
        self._bundle_locks = {}
        self._bundle_lock_guard = threading.Lock()
        # 已在内存里「预定」的合并产物基名（归一化路径）。
        # 为什么不用「先建空目录占位」：那样一旦产物不需要图片文件夹（例如「不保留图片」），
        # 占位目录就会永远空着留在下载目录里（用户实测：合并完成后根目录多出一个以本子
        # 标题命名的空文件夹，重启也不会被清理）。这里改成**纯内存预定**，不落任何目录。
        self._reserved_targets = set()

        self._last_notify = 0.0
        self._last_save = 0.0
        # 本次会话统计（队列由闲转忙时清零），用于收尾状态提示
        self._session = {"done": 0, "failed": 0, "pdfs": 0}
        self._session_active = False
        self._session_logged = False
        # 本次会话新生成的 PDF，队列彻底空闲时统一发一次邮件
        self._pending_pdfs = []
        self._mail_sent = False
        # 下载后端按来源复用（jm 走原 jmcomic 包装，pixiv 等走 Provider 后端）
        self._backends_lock = threading.Lock()
        self._jm_backend = JmBackend(self)
        self._backends = {"jm": self._jm_backend}

    # -------------------------------------------------- 读取（界面用）

    def tasks(self):
        with self.lock:
            return list(self._tasks)

    def find(self, task_id):
        with self.lock:
            for task in self._tasks:
                if task.id == task_id:
                    return task
        return None

    def stats(self):
        """各状态计数 + 总数。"""
        with self.lock:
            counts = {status: 0 for status in TASK_STATUSES}
            for task in self._tasks:
                if task.status in counts:
                    counts[task.status] += 1
            counts["total"] = len(self._tasks)
        return counts

    def session(self):
        with self.lock:
            return dict(self._session)

    def has_active(self):
        """是否存在排队中 / 下载中的任务（界面据此置灰按钮）。

        「已暂停但上一轮还在收尾」的任务也算活动：它仍在写文件，退出前应当提醒。
        """
        with self.lock:
            return any(task.status in ACTIVE_STATUSES or task.inflight
                       for task in self._tasks)

    def unfinished_count(self):
        with self.lock:
            return sum(1 for task in self._tasks if task.status in UNFINISHED_STATUSES)

    def is_paused(self):
        return self._pause_all

    # -------------------------------------------------- 入队与调度

    def enqueue(self, jobs):
        """把一批任务加入队列，返回 ``(新增的本子 ID 列表, 重复的本子 ID 列表)``。

        ``jobs`` 由调用方（bridge）**展开成具体任务**后再交进来，每项形如::

            {"album_id": "123", "mode": "separate"|"merge", "photo_id": "456",
             "photo_ids": [...], "name": "...", "chapter_index": 1,
             "chapter_title": "第1话", "pages_total": 0, "to_pdf": true,
             "discard_images": false}

        - ``mode="separate"``：一项 = 一个章节任务（``photo_id`` 必填）；
        - ``mode="merge"``：一项 = 整本任务（``photo_ids`` 空表示整本都下）。

        已在队列里且还没结束（等待 / 下载中 / 已暂停）的**同形态任务**视为重复。
        """
        added, duplicated = [], []
        with self.lock:
            pending = {task.key() for task in self._tasks
                       if task.status in UNFINISHED_STATUSES}
            for job in jobs:
                if not isinstance(job, dict):
                    continue
                album_id = str(job.get("album_id") or "").strip()
                if not album_id:
                    continue
                task = DownloadTask(
                    self._seq + 1, album_id,
                    mode=str(job.get("mode") or MODE_SEPARATE),
                    photo_ids=job.get("photo_ids") or [],
                    photo_id=str(job.get("photo_id") or ""),
                    to_pdf=bool(job.get("to_pdf", True)),
                    discard_images=bool(job.get("discard_images", False)),
                    chapter_index=job.get("chapter_index") or 0,
                    chapter_title=str(job.get("chapter_title") or ""),
                    source=str(job.get("source") or DEFAULT_SOURCE),
                    illust_type=job.get("illust_type"),
                )
                key = task.key()
                if key in pending:
                    duplicated.append(album_id)
                    continue
                self._seq += 1
                task.name = str(job.get("name") or "")
                pages = _as_int(job.get("pages_total"))
                if pages and task.mode == MODE_MERGE and not task.photo_ids:
                    task.pages_total = pages
                # 整本章节数（入队时界面已取过本子详情，直接带上）：决定「多章节」的
                # 整理方式（总文件夹 / 序号位数 / 是否用整本封面），不必等下载时再查。
                chapters = _as_int(job.get("album_chapters"))
                if chapters:
                    task.album_chapters = chapters
                self._tasks.append(task)
                pending.add(key)
                added.append(album_id)
        if added:
            with self.lock:
                # 入队是明确的「我要下」动作：顺手解除队列级暂停，否则新任务会一直
                # 停在「等待中」；已经处于「已暂停」的旧任务保持暂停，不会被带起来
                self._pause_all = False
        if added:
            self.notify(force=True)
            self.save()
            self.start()
        return added, duplicated

    def _desired_workers(self):
        """当前配置期望的调度线程数（1~4）。

        取 ``app.task_concurrency`` 与**非禁漫**来源 ``providers[source].concurrency.tasks`` 的最大值：
        调度线程数若只按全局值分配，Pixiv 任务并发调到 3 也会被 2 个线程卡住；
        禁漫不参与抬高线程数，保持「全局并发调小对 JM 仍生效」的既有语义。
        实际同时运行的任务数仍由 :meth:`_source_task_limit` 分源约束。
        """
        conf = self._conf_provider() or {}
        value = _as_int((conf.get("app") or {}).get("task_concurrency", 2)) or 2
        providers = conf.get("providers") or {}
        if isinstance(providers, dict):
            for source, section in providers.items():
                if str(source or "").strip().lower() == DEFAULT_SOURCE:
                    continue
                concurrency = section.get("concurrency") if isinstance(section, dict) else None
                if isinstance(concurrency, dict):
                    tasks = _as_int(concurrency.get("tasks"))
                    if tasks > value:
                        value = tasks
        return max(1, min(4, value))

    @staticmethod
    def _source(task):
        """任务来源名（旧任务缺 source 时按禁漫处理）。"""
        return str(getattr(task, "source", "") or DEFAULT_SOURCE).strip().lower() or DEFAULT_SOURCE

    def _source_task_limit(self, source):
        """某来源允许同时下载的任务数：``providers[source].concurrency.tasks``，缺省回退全局并发。"""
        conf = self._conf_provider() or {}
        section = (conf.get("providers") or {}).get(source) or {}
        concurrency = section.get("concurrency") if isinstance(section, dict) else None
        value = _as_int((concurrency or {}).get("tasks")) if isinstance(concurrency, dict) else 0
        if value <= 0:
            value = self._desired_workers()
        elif source == DEFAULT_SOURCE and value == 2:
            # 兼容旧配置：老用户只改过 app.task_concurrency，providers.jm 是新增默认段（默认 2）；
            # 全局并发被调大时不被默认值误卡（显式改成其它值的仍按来源上限生效）
            global_value = _as_int((conf.get("app") or {}).get("task_concurrency", 2))
            if global_value > value:
                value = global_value
        return max(1, min(4, value))

    def _backend_for(self, task):
        """按任务来源取下载后端；未知来源直接报不支持。"""
        source = self._source(task)
        if source == "jm":
            return self._jm_backend
        with self._backends_lock:
            backend = self._backends.get(source)
            if backend is None:
                if source == "pixiv":
                    from core.providers.pixiv.downloader import PixivBackend
                    backend = PixivBackend(self)
                else:
                    from core.net import KIND_UNSUPPORTED, ProviderError
                    raise ProviderError(KIND_UNSUPPORTED, "暂不支持这个来源的下载：%s" % source)
                self._backends[source] = backend
            return backend

    def start(self):
        """确保调度线程数与当前配置一致（并发数取 ``app.task_concurrency``）。

        只增不减会把「调小并发数」变成永远不生效：这里**同时**支持增减 ——
        多出来的线程会在跑完手上这一轮后自行退出（不打断正在下载的任务），
        因此界面上改完并发数点「保存」后，立刻重新分配线程数，无需重启。
        另外只统计还活着的线程：万一某个线程因意外异常退出，这里会补一个新的，
        否则队列会永久卡在「等待中」再也不动。
        """
        with self.lock:
            self._workers = [worker for worker in self._workers if worker.is_alive()]
            wanted = self._desired_workers()
            while len(self._workers) < wanted:
                worker = threading.Thread(target=self._worker_loop,
                                          name="jm2pdf-queue-%d" % len(self._workers),
                                          daemon=True)
                self._workers.append(worker)
                worker.start()
            self._cond.notify_all()

    def reconfigure(self):
        """配置改动后重新分配调度线程数（界面按下「保存」时调用）。"""
        self.start()

    def _retire_if_surplus(self):
        """本线程是否属于「多出来的」：是则从线程表摘掉自己并让出（返回 False）。

        只在两轮任务之间调用，绝不会打断正在下载的任务。
        """
        with self.lock:
            if self._stopping:
                return False
            me = threading.current_thread()
            if me not in self._workers:
                return False
            surplus = len(self._workers) - self._desired_workers()
            if surplus > 0 and self._workers.index(me) >= len(self._workers) - surplus:
                self._workers.remove(me)
                return False
        return True

    def _release_pause_if_idle(self):
        """没有未完成任务时解除「暂停全部」。

        队列被暂停、任务又被取消 / 清空之后，会剩下一个「暂停着但没有任何任务可以
        继续」的状态：新任务进不来，界面上的「继续全部」也因为找不到已暂停任务而
        置灰，用户就卡死了。这里保证队列不会停在这种死角。调用方需持有 self.lock。
        """
        if self._pause_all and not any(task.status in UNFINISHED_STATUSES
                                      for task in self._tasks):
            self._pause_all = False
            return True
        return False

    def pause_all(self):
        """暂停整个队列：全部立刻变为「已暂停」，正在下载的会在后台收尾。

        正在下载的任务不能凭空打断 jmcomic 已经发出的网络请求，所以这里**先把状态
        切成已暂停**（界面立刻有反馈），同时下发跳过请求让它在章节 / 图片边界停住；
        收尾结束后状态仍然是「已暂停」，随时可以继续。
        """
        with self.lock:
            self._pause_all = True
            for task in self._tasks:
                if task.status == STATUS_RUNNING:
                    task.pause_requested = True
                    task.state_version += 1
                    task.status = STATUS_PAUSED
                elif task.status == STATUS_WAITING:
                    task.status = STATUS_PAUSED
                    task.interrupted = False
        self.notify(force=True)
        self.save()

    def resume_all(self):
        """继续整个队列：把已暂停的任务重新排队。

        「上一轮还在收尾」的任务也会回到等待队列，调度线程会等它收尾结束后再开新的一轮
        （不会与正在收尾的那一轮抢同一批文件）。
        """
        with self.lock:
            self._pause_all = False
            for task in self._tasks:
                if task.status == STATUS_PAUSED:
                    task.status = STATUS_WAITING
                    task.interrupted = False
                    task.state_version += 1
            self._cond.notify_all()
        self.notify(force=True)
        self.save()

    # -------------------------------------------------- 单条操作

    def pause_task(self, task_id):
        """暂停单个任务：状态立刻变为已暂停，正在跑的那一轮在后台收尾。"""
        task = self.find(task_id)
        if task is None:
            return False
        with self.lock:
            if task.status == STATUS_RUNNING:
                task.pause_requested = True
            elif task.status == STATUS_WAITING:
                pass
            else:
                return False
            task.state_version += 1
            task.status = STATUS_PAUSED
        self.notify(force=True)
        self.save()
        return True

    def resume_task(self, task_id):
        """继续单个任务：回到等待队列，已下载的图片会自动跳过。"""
        return self._requeue(task_id, (STATUS_PAUSED,))

    def retry_task(self, task_id):
        """重试失败 / 已取消的任务。"""
        return self._requeue(task_id, (STATUS_FAILED, STATUS_CANCELED))

    def _requeue(self, task_id, allowed):
        task = self.find(task_id)
        if task is None or task.status not in allowed:
            return False
        with self.lock:
            # 用户明确要求跑这一条：顺带解除「暂停全部」，否则调度线程不会取任务，
            # 任务会一直停在「等待中」不动
            self._pause_all = False
            task.status = STATUS_WAITING
            task.error = ""
            task.interrupted = False
            task.cancel_requested = False
            task.pause_requested = False
            task.skipped = False
            # 重试 / 继续一律**重新下载**：清掉上一轮的产物登记（保留 merge_target，
            # 它标记的那份残留会在整理时清掉，不会与新产物混在一起）
            task.stage_entries = []
            task.merge_pdfs = []
            task.state_version += 1
            self._cond.notify_all()
        self.notify(force=True)
        self.save()
        self.start()
        return True

    def cancel_task(self, task_id):
        """取消任务：状态立刻变为已取消，并清掉本轮写下的未完成内容。

        正在下载的任务不能立刻掐断已发出的请求，所以先切状态、让它在后台收尾，
        收尾结束后再清理；没有在跑的任务（等待 / 已暂停）则当场清理。
        """
        task = self.find(task_id)
        if task is None:
            return False
        clean_now = False
        with self.lock:
            if task.status == STATUS_RUNNING:
                task.cancel_requested = True
                task.state_version += 1
                task.status = STATUS_CANCELED
            elif task.status in (STATUS_WAITING, STATUS_PAUSED, STATUS_FAILED):
                task.status = STATUS_CANCELED
                task.error = ""
                task.interrupted = False
                task.state_version += 1
                # 上一轮若还在收尾，交给收尾流程清理；否则现在就能清理
                clean_now = not task.inflight
            else:
                return False
            # 取消掉最后一个未完成任务之后，别把队列留在「暂停着又没得继续」的死角
            self._release_pause_if_idle()
        self.notify(force=True)
        self.save()
        if clean_now:
            images, pdfs, dirs = self._take_cancel_targets(task)
            self._cleanup_canceled_files(task, images, pdfs, dirs)
        return True

    def remove_task(self, task_id):
        """把任务从列表里移除（只对已结束的任务开放）。"""
        with self.lock:
            for index, task in enumerate(self._tasks):
                if task.id != task_id:
                    continue
                if task.status not in FINISHED_STATUSES:
                    return False
                del self._tasks[index]
                break
            else:
                return False
            self._release_pause_if_idle()
        self.notify(force=True)
        self.save()
        return True

    def clear_finished(self):
        """清空已完成 / 已取消的任务（失败项保留，等用户重试）。"""
        with self.lock:
            before = len(self._tasks)
            self._tasks = [task for task in self._tasks
                           if task.status not in (STATUS_DONE, STATUS_CANCELED)]
            removed = before - len(self._tasks)
            if removed:
                self._release_pause_if_idle()
        if removed:
            self.notify(force=True)
            self.save()
        return removed

    # -------------------------------------------------- 批量操作

    def pause_many(self, task_ids):
        """批量暂停（任务中心的多选操作）；返回实际生效的条数。"""
        return sum(1 for task_id in task_ids if self.pause_task(task_id))

    def resume_many(self, task_ids):
        """批量继续；返回实际生效的条数。"""
        count = sum(1 for task_id in task_ids if self.resume_task(task_id))
        if count:
            self.start()
        return count

    def cancel_many(self, task_ids):
        """批量取消（会清掉各自本轮写下的半成品）；返回实际生效的条数。"""
        return sum(1 for task_id in task_ids if self.cancel_task(task_id))

    def cancel_all(self):
        """取消全部还没结束的任务（任务中心的「取消全部」）。

        已结束的任务（完成 / 失败 / 已取消）不动 —— 「清空已完成」负责那部分。
        """
        with self.lock:
            targets = [task.id for task in self._tasks
                       if task.status in UNFINISHED_STATUSES]
        return self.cancel_many(targets)

    # -------------------------------------------------- 启动清理

    def cleanup_stale_dirs(self):
        """清掉下载目录里**不属于任何未完成任务**的暂存 / 临时目录（启动时调用）。

        下载与整理都会用「.」开头的临时目录（暂存目录、集中回收用的垃圾目录）；
        程序被强制杀掉时它们可能残留下来，资源管理器虽然会跳过它们，
        但下载目录里堆着一堆「幽灵文件夹」既占地方也让用户困惑。
        这里只删「确实没人用」的那些：未完成任务的暂存目录会被保留，
        继续下载时正好落在里面接着下（见 :meth:`_download_and_layout`）。

        返回删除的目录数。
        """
        conf = self._conf_provider() or {}
        try:
            base = conf_mod.resolve_path((conf.get("app") or {}).get("download_dir"))
        except Exception:
            return 0
        if not os.path.isdir(base):
            return 0
        keep = set()
        with self.lock:
            for task in self._tasks:
                if task.status in UNFINISHED_STATUSES:
                    keep.add(os.path.normcase(os.path.join(base, STAGE_PREFIX + task.id)))
        removed = 0
        try:
            names = os.listdir(base)
        except OSError:
            return 0
        for name in names:
            if not name.startswith(_STALE_DIR_PREFIXES):
                continue
            path = os.path.join(base, name)
            if not os.path.isdir(path) or os.path.normcase(path) in keep:
                continue
            try:
                shutil.rmtree(path, ignore_errors=True)
                removed += 1
            except OSError:
                continue
        if removed:
            logger.info("已清理 %d 个残留的临时目录", removed)
        return removed

    # -------------------------------------------------- 通知与落盘

    def notify(self, force=False):
        """节流通知界面（force=True 时立即通知）。"""
        if self._on_change is None:
            return
        now = time.time()
        with self.lock:
            if not force and now - self._last_notify < NOTIFY_INTERVAL:
                return
            self._last_notify = now
        if self._on_change is None:
            return
        try:
            self._on_change()
        except Exception:
            pass

    def touch(self, task, force=False):
        """记录一次进度采样并通知界面（钩子线程调用）。"""
        with self.lock:
            task.samples.append((time.time(), task.pages_done, task.bytes_done))
            while len(task.samples) > 1 and time.time() - task.samples[0][0] > SPEED_WINDOW:
                task.samples.popleft()
        self.notify(force=force)
        self.maybe_save(force=force)

    def maybe_save(self, force=False):
        now = time.time()
        with self.lock:
            if not force and now - self._last_save < SAVE_INTERVAL:
                return
            self._last_save = now
        self.save()

    def save(self):
        """把队列写盘（原子写，避免中途退出留下半个文件）。"""
        with self.lock:
            data = {
                "version": QUEUE_VERSION,
                "seq": self._seq,
                "tasks": [task.to_dict() for task in self._tasks],
            }
        path = queue_path()
        tmp = path + ".tmp"
        try:
            with open(tmp, "w", encoding="utf-8") as f:
                json.dump(data, f, ensure_ascii=False, indent=1)
            os.replace(tmp, path)
        except OSError:
            pass

    def load(self):
        """读取队列文件，返回恢复的未完成任务数。

        上次退出时正在下载的任务一律恢复为「已暂停」并标记中断，等用户点继续。
        """
        path = queue_path()
        if not os.path.isfile(path):
            return 0
        try:
            with open(path, "r", encoding="utf-8") as f:
                data = json.load(f)
        except (OSError, ValueError):
            self._backup_broken(path)
            return 0
        if not isinstance(data, dict):
            self._backup_broken(path)
            return 0

        tasks = []
        for item in (data.get("tasks") or []):
            task = DownloadTask.from_dict(item)
            if task is None:
                continue
            if task.status == STATUS_RUNNING:
                task.status = STATUS_PAUSED
                task.interrupted = True
            tasks.append(task)
        tasks = self._trim_history(tasks)
        with self.lock:
            self._tasks = tasks
            self._seq = max([_as_int(data.get("seq"))] + [task.seq for task in tasks] + [0])
            restored = sum(1 for task in tasks if task.status in UNFINISHED_STATUSES)
        # 启动清理：删掉不属于未完成任务的暂存 / 临时目录（下载目录保持整洁）
        try:
            self.cleanup_stale_dirs()
        except Exception:
            logger.debug("清理残留临时目录失败", exc_info=True)
        self.notify(force=True)
        return restored

    @staticmethod
    def _trim_history(tasks):
        """只保留最近的若干条已结束任务（未结束的一律保留）。"""
        finished = [task for task in tasks if task.status in FINISHED_STATUSES]
        if len(finished) <= QUEUE_HISTORY_LIMIT:
            return tasks
        keep = {id(task) for task in finished[-QUEUE_HISTORY_LIMIT:]}
        return [task for task in tasks
                if task.status not in FINISHED_STATUSES or id(task) in keep]

    @staticmethod
    def _backup_broken(path):
        """队列文件损坏时备份一份，避免下次启动又踩同一个坑。"""
        try:
            os.replace(path, path + ".bad")
        except OSError:
            pass

    def shutdown(self):
        """退出前调用：落盘并停止调度线程。"""
        with self.lock:
            self._stopping = True
            self._cond.notify_all()
        self.save()

    # -------------------------------------------------- 调度线程

    def _worker_loop(self):
        while not self._stopping:
            try:
                if not self._retire_if_surplus():
                    return                # 并发数被调小：多余的线程自行退出
                task = self._next_task()
                if task is not None:
                    self._run_task(task)
                else:
                    self._on_idle_tick()
            except Exception:
                # 单个任务出意外不能让调度线程退出，否则队列会永久停在「等待中」
                logger.exception("下载队列调度线程异常")
                time.sleep(WORKER_WAIT)

    def _next_task(self):
        """取一个等待中的任务并置为下载中；没有就短暂等待。"""
        with self._cond:
            if self._stopping:
                return None
            if not self._pause_all:
                # 分源并发：每个来源同时最多跑 providers[source].concurrency.tasks 个；
                # 达到上限的来源跳过，后面的其它来源任务照常启动（互不阻塞）
                running_by_source = {}
                for running in self._tasks:
                    if running.status == STATUS_RUNNING:
                        source = self._source(running)
                        running_by_source[source] = running_by_source.get(source, 0) + 1
                for task in self._tasks:
                    if task.status != STATUS_WAITING:
                        continue
                    if task.inflight:
                        # 上一轮（被暂停 / 取消的那一轮）还在收尾：等它结束再开新的一轮，
                        # 否则两轮会同时写同一批文件、进度也会互相污染
                        continue
                    source = self._source(task)
                    if running_by_source.get(source, 0) >= self._source_task_limit(source):
                        continue
                    running_by_source[source] = running_by_source.get(source, 0) + 1
                    task.status = STATUS_RUNNING
                    task.error = ""
                    task.interrupted = False
                    task.cancel_requested = False
                    task.pause_requested = False
                    task.skipped = False
                    task.inflight = True
                    task.started_at = time.time()
                    task.finished_at = 0.0
                    task.duration = 0.0
                    # 每次**重新下载**都从 0 重新计页数：一轮会把选定内容重新走一遍
                    # （已下好的图片跳过但也算「这页已就绪」），若沿用上一轮的计数，
                    # 取消 / 暂停后重试就会把两次的页数叠加 —— 进度超过总页数、进度条也卡住不动。
                    # 「合并失败重试」不重新下载，因此保留上一轮已经统计好的进度。
                    if not (task.stage_entries and task.merge_target):
                        task.pages_done = 0
                        task.bytes_done = 0
                        task.pages_total = 0
                        task.samples.clear()
                    task.pages_from_album = False
                    # 每轮都要重新「准备」：暂停后继续时总页数 / 章节标题要重新算一次
                    # （上一轮的值在上面被清零了），否则进度条会一直停在 0
                    task.prepared = False
                    task.cache_hits = 0
                    if not self._session_active:
                        # 队列由闲转忙：开始新的一次会话统计
                        self._session = {"done": 0, "failed": 0, "pdfs": 0}
                        self._session_active = True
                        self._session_logged = False
                        self._mail_sent = False
                    return task
            self._cond.wait(WORKER_WAIT)
            return None

    def _run_task(self, task):
        """执行一个任务（在调度线程里跑，不持锁）。"""
        with self.lock:
            # 记下本轮开始时的用户意图版本：收尾时若版本变了，说明用户中途暂停 /
            # 取消 / 继续过，状态以用户的最新意图为准，不再被本轮结果覆盖
            version = task.state_version
        conf = self._conf_provider() or {}
        try:
            download_dir = conf_mod.resolve_path((conf.get("app") or {}).get("download_dir"))
            os.makedirs(download_dir, exist_ok=True)
            task.output_dir = download_dir
        except OSError as exc:
            self._finish_task(task, [], exc, version)
            return
        if not self._session_logged:
            self._session_logged = True
            self._log(self._t("log_download_dir", path=download_dir))
        self._log(self._t("log_task_start", id=self._task_log_id(task),
                          name=task.name or task.album_id))
        self.notify(force=True)

        # **准备阶段先做完**（整本资料 / 输出目录 / 封面 / 章节页数与标题），
        # 再绑定进度接收器 —— 顺序很重要：绑定要拿到「本次要下的章节 ID」，
        # 而它们是准备阶段算出来的（这样进度钩子无论带整本 ID 还是章节 ID 都能命中）。
        try:
            self._prepare(task, conf, download_dir)
        except Exception:
            logger.debug("准备阶段失败（按单章节兜底继续）", exc_info=True)

        reporter = _TaskReporter(self, task)
        sink_keys = [task.photo_id if task.mode == MODE_SEPARATE else task.album_id]
        sink_keys.extend(task.chapter_ids or [])
        sink_keys = [key for key in dict.fromkeys(sink_keys) if key]
        for key in sink_keys:
            progress_plugin.bind_sink(key, reporter)
        pdfs, error = [], None
        try:
            pdfs = self._download_and_layout(task, conf, download_dir, reporter)
        except Exception as exc:
            error = exc
        finally:
            for key in sink_keys:
                progress_plugin.unbind_sink(key)
        self._finish_task(task, pdfs, error, version)

    @staticmethod
    def _task_log_id(task):
        """日志里的任务标识：单章任务带上章节，便于一眼分清是哪一章。"""
        label = task.chapter_label()
        return "%s %s" % (task.album_id, label) if label else task.album_id

    def _download_and_layout(self, task, conf, download_dir, reporter=None):
        """下载 → 整理产物，返回最终 PDF 路径列表。

        流程**严格分三段**（用户要求：不要边下载图片边做准备）：

        1. **准备**（:meth:`_prepare`）：整本资料 → 输出命名 + 建好总文件夹与内置资料
           → 整本封面 → 章节页数 / 标题预取。全部做完才开始下图片；
        2. **下载**：只下图片（jmcomic）；
        3. **整理 + 清理**（:meth:`_finalize`）：合并 / 搬移 → 写大纲与元数据 →
           **立刻**删掉暂存目录（不拖到下次启动）。

        「合并失败」后重试时下载已完成、产物都在暂存目录里，这里直接跳到整理阶段
        （不再重新下载，因此也不需要联网）。
        """
        if task.stage_entries and task.merge_target:
            self._log(self._t("log_merge_retry", id=self._task_log_id(task)))
            return self._finalize(task)
        # 暂存目录**按任务 ID 固定**（不带时间戳）：暂停 / 取消后继续时落在同一目录，
        # jmcomic 的 `download.cache` 会跳过已存在的图片，断点续传因此真的从中断处接着下。
        stage = os.path.join(download_dir, "%s%s" % (STAGE_PREFIX, task.id))
        os.makedirs(stage, exist_ok=True)
        task.stage_dir = stage
        self._prepare(task, conf, download_dir)
        # ---- 下载图片：只补缺失 / 失败的页，自动补轮最多 3 次，再不行才判失败 ----
        #
        # 为什么敢自动补轮：补轮里**已下好的图片全部命中 jmcomic 缓存**，只有失败或缺失的
        # 那几页会真正联网（几十 KB 的小请求）。用户反馈「少数页面失败导致整个任务重启」
        # 很折磨 —— 自动补轮 + 精确清理把「整本重来」去掉了，同时保证**绝不静默缺页**。
        reporter = reporter if reporter is not None else _TaskReporter(self, task)
        backend = self._backend_for(task)
        entries = []
        attempts = 3
        for attempt in range(attempts):
            try:
                entries = backend.run(task, stage, conf, reporter,
                                      lambda: self._abort_requested(task)) or []
                break
            except Exception as exc:
                if isinstance(exc, _NonRetryableRunError):
                    # 后端明确要求不自动补轮（如 JM 下载启动失败）：原样抛出
                    raise (exc.__cause__ or exc)
                if self._abort_requested(task):
                    # 已请求停下：跳过 / 未下完的页不算失败，直接走「不整理产物」的收尾
                    break
                if attempt + 1 < attempts:
                    self._log(self._t("log_auto_retry_gaps", id=self._task_log_id(task),
                                      error=exc))
                    time.sleep(1.0)          # 稍等再补，给抽风的网络一点恢复时间
                    continue
                raise
        if task.cache_hits:
            self._log(self._t("log_resume_cache_hits", id=self._task_log_id(task),
                              count=task.cache_hits))
        # 已经请求停下（暂停 / 取消）就**不再整理产物**：合并 / 搬移都要花时间，
        # 而且一整理就等于「落下了一个成品」—— 用户暂停后继续时便会多出一个「(1)」
        # 副本。这里直接返回，暂存目录原样保留（继续时接着下，已下好的图片还在）。
        if self._abort_requested(task):
            self._log(self._t("log_abort_skip_finalize", id=self._task_log_id(task)))
            return []
        if self._source(task) != DEFAULT_SOURCE:
            # Provider 后端返回 stage_entries（JM 后端在 run 内沿用原登记逻辑）
            if not entries:
                raise ValueError("下载后端没有返回任何产物")
            task.stage_entries = [list(entry) for entry in entries]
            task.merge_pdfs = [str(entry[3]) for entry in task.stage_entries
                               if len(entry) > 3 and entry[3]]
            pages = 0
            for entry in task.stage_entries:
                folder = str(entry[2] or "") if len(entry) > 2 else ""
                if folder and os.path.isdir(folder):
                    pages += len(album_info.image_files(folder))
            task.merge_pages = pages or task.pages_total or task.merge_pages
            if not task.album_pages:
                task.album_pages = task.merge_pages
        return self._finalize(task)

    @staticmethod
    def _abort_requested(task):
        """本轮是否已被要求停下（暂停 / 取消）。"""
        return bool(task.cancel_requested or task.pause_requested)

    def _prepare(self, task, conf, download_dir):
        """下载图片之前的**全部准备工作**（按固定顺序做完）。

        为什么必须前置：这些动作里有「取整本资料」「决定并创建输出目录」「取封面」
        「逐章取页数」——它们原先散落在下载后（甚至与下载并行），于是出现两类实测问题：

        - 同一本子的多个章节任务是**并发**跑的，两个任务同时发现「总文件夹还不存在」
          就各建一个 → 下载目录里出现两个主文件夹、章节被分散存放；
        - 封面在下载之后才写，位置一旦算错就会混进某章的图片目录（从而进到那章的 PDF）。

        现在改成：**先按顺序准备，再统一下载图片**。输出目录（总文件夹 / 合并基名）
        在这里就定下来并**立刻建好**（并发安全），封面与章节页数 / 标题也在这里取好，
        进度条因此一开始就有准确的总页数。
        """
        if task.prepared:
            return
        task.prepared = True
        source = self._source(task)
        backend = self._backend_for(task)
        if source == DEFAULT_SOURCE:
            info = backend.plan(task, conf) or {}
        else:
            try:
                info = backend.plan(task, conf) or {}
            except Exception:
                task.prepared = False      # 准备失败：允许后续重来，并把错误抛给收尾
                raise
            task.plan_data = info
            if not task.pages_total:
                count = _as_int(info.get("page_count")) or len(info.get("pages") or [])
                if count:
                    task.pages_total = count
                    task.pages_from_album = True
        multiple = self._is_multi_chapter(task)
        # 「多章节」才需要整本封面：单章节（以及章节数未知）沿用「第一页当封面」，
        # 不生成封面文件、也不给 PDF 加封面页 —— 这是用户明确要求的。
        cover_needed = multiple
        title = album_info.safe_name(task.merge_title) or task.album_id
        # ---- 输出位置：此刻就定好并建好（并发安全，见 :meth:`_ensure_bundle`）----
        if task.mode == MODE_MERGE:
            if not task.merge_target:
                task.merge_target = self._merge_target_for(task, download_dir, title)
        elif cover_needed:
            task.bundle_dir = self._ensure_bundle(task, download_dir, title)
        # ---- 整本封面（只取一次，供总文件夹 / 合并 PDF 首页共用）----
        if cover_needed and task.cover_jpeg is None:
            if source == DEFAULT_SOURCE:
                try:
                    task.cover_jpeg = cover_jpeg_bytes(task.album_first_id or task.album_id)
                except Exception:
                    logger.debug("准备阶段取整本封面失败", exc_info=True)
            else:
                task.cover_jpeg = info.get("cover_jpeg")
            if task.cover_jpeg and task.bundle_dir:
                self._write_cover_file(task.bundle_dir, task.cover_jpeg)
                # 资料里的封面字段补上（第一次写资料时只为了让标记文件尽早落地）
                self._write_bundle_meta(task, task.bundle_dir,
                                        album_info.COVER_BASENAME + ".jpg")
        # ---- 章节页数 / 标题（进度条与 PDF 大纲都要）----
        if source == DEFAULT_SOURCE:
            task.chapter_ids = self._plan_photo_ids(task, task.album)
            self._prefetch_chapter_info(task)
        else:
            task.chapter_ids = [str(task.album_id)]
        self.notify(force=True)

    def _prepare_jm_meta(self, task, conf):
        """禁漫准备阶段：取本子详情并填充标题 / 作者 / 标签 / 章节等字段。"""
        client = build_option(conf, with_login=False).new_jm_client()
        album = None
        try:
            album = client.get_album_detail(task.album_id)
            album = self._refresh_album(client, album)
        except Exception:
            logger.debug("准备阶段取本子详情失败", exc_info=True)
        if album is not None:
            task.album = album
            task.album_chapters = len(album)
            task.album_pages = _as_int(getattr(album, "page_count", 0))
            task.album_first_id = self._first_photo_id(album) or task.album_id
            task.merge_title = album_info.series_name(album)
            task.merge_author = ", ".join(
                str(name) for name in (getattr(album, "authors", None) or []))
            task.merge_tags = ", ".join(
                str(tag) for tag in (getattr(album, "tags", None) or []))
            if not task.name:
                task.name = task.merge_title or task.album_id
        return {"album": album, "title": task.merge_title, "pages": task.album_pages,
                "chapters": task.album_chapters}

    @staticmethod
    def _plan_photo_ids(task, album):
        """本次计划下载的章节 ID 列表（单独下载只有一个）。"""
        if task.mode == MODE_SEPARATE:
            return [task.photo_id] if task.photo_id else []
        if task.photo_ids:
            return [str(item) for item in task.photo_ids]
        if album is None:
            return []
        ids = []
        try:
            for index in range(len(album)):
                photo_id = str(getattr(album.getindex(index), "photo_id", "") or "")
                if photo_id:
                    ids.append(photo_id)
        except Exception:
            pass
        return ids

    def _prefetch_chapter_info(self, task):
        """并发预取「本次要下的章节」的页数与标题 → ``pages_total`` / ``chapter_titles``。

        - 合并下载且未选集、且本子详情已给出总页数时**跳过**（省掉逐章请求）；
        - 其余情况（选集 / 总页数为 0）都预取一次：进度条因此一开始就有总数，
          章节标题也用于 PDF 大纲。
        """
        if task.mode != MODE_MERGE:
            return
        need_pages = bool(task.photo_ids) or not task.album_pages
        if not need_pages and task.pages_total:
            return
        try:
            infos = fetch_chapter_infos(task.chapter_ids) if task.chapter_ids else {}
        except Exception:
            logger.debug("预取章节页数失败", exc_info=True)
            infos = {}
        with self.lock:
            if infos:
                task.chapter_titles = {pid: str(info.get("title") or "")
                                       for pid, info in infos.items()}
                total = sum(int(info.get("pages") or 0) for info in infos.values())
                if total:
                    task.pages_total = total
                    task.pages_from_album = True
            if not task.pages_total and task.album_pages:
                task.pages_total = task.album_pages
                task.pages_from_album = True
        self.notify(force=True)

    def _merge_target_for(self, task, download_dir, title):
        """定下合并产物的基名（**不落任何目录**，只在内存里预定）。

        预定是为了并发安全：同一个本子的两个合并任务（选集不同）并发跑时，
        ``unique_path`` 会因为「目录还不存在」而给出同一个名字。预定后第二个任务
        会自动拿到 ``标题 (1)``，不会互相覆盖；而**不建空目录**则避免了
        「产物只用 PDF 时留下一个永远空着、重启也清不掉的文件夹」。
        """
        base = os.path.join(download_dir, title)
        with self._bundle_lock_guard:
            candidate = album_info.unique_path(base)
            index = 1
            while os.path.normcase(candidate) in self._reserved_targets:
                candidate = "%s (%d)" % (base, index)
                index += 1
            self._reserved_targets.add(os.path.normcase(candidate))
        return candidate

    def _release_target(self, task):
        """释放本任务预定的合并产物基名（任务结束 / 整理完成时调用）。"""
        target = getattr(task, "merge_target", "")
        if not target:
            return
        with self._bundle_lock_guard:
            self._reserved_targets.discard(os.path.normcase(target))

    def _download_job(self, task, conf, stage):
        """按任务模式下载（先不带登录态；服务端明确表示取不到时才用登录态重试）。

        **合并下载必须显式包一层 jmcomic 的任务上下文**：官方 ``api.download_album``
        会设置 ``jm_id=本子ID``，而成品里是直接调 downloader 的 ``download_album``，
        绕过了那一步 —— 于是进度插件的钩子在合并下载里**找不到接收器**，
        表现就是「网速在跑、进度条却一直不动、最后直接跳到完成」。
        这里补上 ``jm_task_context(download_type="album", jm_id=本子ID)``。
        """
        import jmcomic as jm

        def run(with_login):
            option = build_option(conf, with_login=with_login, progress=True, save_dir=stage,
                                  dir_rule_dsl=JOB_DIR_RULE, to_pdf=task.to_pdf)
            if task.mode == MODE_MERGE:
                with jm.jm_task_context(download_type="album", jm_id=str(task.album_id)):
                    album, downloader = download_chapters(task.album_id, option, task.photo_ids)
                return option, album, downloader
            if not task.photo_id:
                raise ValueError("任务缺少章节 ID")
            chapter, downloader = download_one_chapter(task.photo_id, option)
            return option, chapter, downloader

        try:
            return run(False)
        except Exception as exc:
            if task.cancel_requested or task.pause_requested:
                raise
            if not (needs_login_to_view(exc) and account.is_logged_in()):
                raise
            self._log(self._t("log_retry_with_login", ids=task.album_id))
            return run(True)

    def _settle_download_failures(self, task, downloader):
        """清掉「本轮失败的图片」半成品，并按失败数量决定是否让任务失败。

        只有**这几张**会被删掉：已下好的图片原样保留 → 下一次「重试」只重下这几张
        （断点续传；几千页的本子不会因为一张图失败而整本重来）。

        失败清单**两张表都看**（单张图片失败 + 整章失败），否则「整章没下成」会被漏掉，
        任务却显示已完成 —— 那就是用户最怕的**静默缺页**。
        """
        if downloader is None:
            return
        failed_images, failed_chapters = download_failures(downloader)
        if not failed_images and not failed_chapters:
            return
        if failed_images:
            try:
                library.delete_paths(failed_images)
            except Exception:
                logger.debug("清理失败图片的半成品时出错", exc_info=True)
        parts = []
        if failed_images:
            parts.append("%d 张图片" % len(failed_images))
        if failed_chapters:
            parts.append("%d 个章节（%s）" % (len(failed_chapters),
                                          "、".join(failed_chapters[:3])))
        raise ValueError(
            "本轮有 %s 下载失败（已清掉失败图片的半成品；点「重试」只会重新下载这些，"
            "已下好的不会重下）" % "、".join(parts))

    def _verify_pages(self, task, option, detail):
        """硬校验：逐章比对「盘上有效页数」与「站点给出的页数」，不合就判失败。

        为什么要两步校验（用户最担心的就是**静默缺页**）：jmcomic 在「章节详情取不到」
        「图片被跳过」等情况下会把整轮当作**成功**返回，于是任务可能显示「已完成」而实际
        缺页或缺页内容是坏的。这里在整理产物**之前**核账：

        1. **页数**：盘上图片数 < 站点页数 → 缺页；
        2. **完整性**：每一页都必须是 JPEG（我们自己的转码插件会把每张完好的页面写成
           JPEG）—— 凡不是 JPEG 的，就是**转码失败的坏页**，删掉并算作缺失。

        失败后重试只会补这些页（其余全部走缓存），不会整本重来。
        """
        if option is None or detail is None:
            return
        if task.mode == MODE_SEPARATE:
            chapters = [detail]
        else:
            wanted = {str(item) for item in (task.chapter_ids or [])}
            chapters = [chapter for chapter in (list(detail) if detail is not None else [])
                        if not wanted or str(getattr(chapter, "photo_id", "")) in wanted]
        broken = []
        missing = []
        for chapter in chapters:
            try:
                expected = len(chapter)
            except Exception:
                expected = 0
            if expected <= 0:
                continue          # 详情都没取到：交给失败清单去报，这里不重复
            try:
                folder = option.decide_image_save_dir(chapter)
            except Exception:
                continue
            pages = album_info.image_files(folder)
            from core.providers import registry
            provider = registry.get(self._source(task))
            bad = [path for path in pages if not provider.is_valid_page(path)]
            if bad:
                broken.extend(bad)
            if len(pages) - len(bad) < expected:
                label = str(getattr(chapter, "name", "")
                            or getattr(chapter, "photo_id", "") or "?")
                missing.append("%s（应有 %d 页，有效 %d 页）"
                               % (label, expected, len(pages) - len(bad)))
        if broken:
            try:
                library.delete_paths(broken)
            except Exception:
                logger.debug("清理坏页时出错", exc_info=True)
        if broken or missing:
            detail_text = "；".join(missing[:5]) if missing else "%d 张坏页" % len(broken)
            raise ValueError(
                "下载完整性校验未通过：%s。坏页与缺失页已清掉，点「重试」只会补这些页"
                % detail_text)

    # -------------------------------------------------- 产物登记与整理

    def _register_stage(self, task, option, detail, downloader):
        """把暂存目录里的产物登记到任务上（合并失败重试 / 跳过时都要用）。

        顺带补齐**整本**资料：站点对系列本子的资料是逐章返回的，只有按第一章的 ID
        查一次才有完整标签与整本封面，因此这里重取一次（单章本子不需要）。
        """
        album = getattr(detail, "from_album", None) if task.mode == MODE_SEPARATE else detail
        album = self._refresh_album(getattr(downloader, "client", None), album)

        def entry_of(chapter):
            folder = option.decide_image_save_dir(chapter)
            return [int(getattr(chapter, "album_index", 0) or 0),
                    str(getattr(chapter, "name", "") or ""),
                    folder, self._take_pdf(chapter.photo_id),
                    str(getattr(chapter, "photo_id", "") or "")]

        if task.mode == MODE_SEPARATE:
            task.stage_entries = [entry_of(detail)]
        else:
            chapters = list(album) if album is not None else []
            if task.photo_ids:
                selected = {str(item) for item in task.photo_ids}
                chapters = [chapter for chapter in chapters
                            if str(chapter.photo_id) in selected]
            task.stage_entries = [entry_of(chapter) for chapter in chapters]

        task.album = album
        task.album_chapters = len(album) if album is not None else _as_int(task.album_chapters)
        task.album_pages = _as_int(getattr(album, "page_count", 0)) or task.album_pages
        task.album_first_id = self._first_photo_id(album) or task.album_first_id or task.album_id
        task.merge_title = (album_info.series_name(album) if album is not None
                            else task.merge_title)
        task.merge_author = ", ".join(str(name) for name in (getattr(album, "authors", None) or []))
        task.merge_tags = ", ".join(str(tag) for tag in (getattr(album, "tags", None) or []))
        task.merge_pdfs = [entry[3] for entry in task.stage_entries if entry[3]]
        task.merge_pages = sum(album_info.count_images(entry[2]) for entry in task.stage_entries)

    @staticmethod
    def _first_photo_id(album):
        """本子第一章的章节 ID（整本封面 / 完整资料按它取）。"""
        try:
            return str(album.getindex(0).photo_id)
        except Exception:
            return ""

    def _refresh_album(self, client, album):
        """按第一章的章节 ID 重取本子详情（拿完整的标签与整本名）。

        站点对系列本子是按章返回资料的：实测查第 1 章标签齐全、查第 8 章标签为空。
        取不到时退回用手头这份，不影响下载（日志里留一条 debug）。
        """
        if album is None:
            return None
        first_id = self._first_photo_id(album)
        if not first_id or first_id == str(getattr(album, "album_id", "")):
            return album
        try:
            if client is None:
                return album
            return client.get_album_detail(first_id)
        except Exception:
            logger.debug("按第一章补取整本资料失败，改用当前这份", exc_info=True)
            return album

    @staticmethod
    def _take_pdf(photo_id):
        """取出某章在暂存目录里生成的 PDF 路径（不存在时返回空串）。"""
        paths = pdf_metadata.take_pdf_paths([photo_id])
        if paths and os.path.isfile(paths[0]):
            return paths[0]
        return ""

    def _finalize(self, task):
        """按任务模式把暂存产物整理成最终布局，返回最终 PDF 路径列表。"""
        if task.mode == MODE_MERGE:
            pdfs = self._finalize_merge(task)
        else:
            pdfs = self._finalize_separate(task)
        self._cleanup_stage(task)
        self._clear_stage(task)
        return pdfs

    def _finalize_merge(self, task):
        """合并下载：直接放下载目录根 —— ``<整本名>/``（图片连续编号）+ ``<整本名>.pdf``。

        - **多章节**才加整本封面：图片文件夹里放 ``cover.jpg``，PDF 的**第一页**就是它
          （封面全程在内存里转成单页 PDF，**不会**再落出 ``xxx.pdf.cover.pdf`` 这种临时文件）；
          单章节沿用「第一页就是第一页」，不加封面页也不生成封面文件；
        - **章节**：各章标题写进 PDF 大纲（书签）与图片文件夹的章节清单，
          本地阅读时因此能列出章节并跳转；
        - 「不保留图片」时只留合并出来的 PDF：各章图片目录随暂存目录一并清掉。
        """
        download_dir = task.output_dir or conf_mod.app_dir()
        if not task.merge_target:
            title = album_info.safe_name(task.merge_title) or task.album_id
            task.merge_target = self._merge_target_for(task, download_dir, title)
        series_id = task.album_first_id or task.album_id
        multiple = self._is_multi_chapter(task)
        chapters = [self._entry_title(task, entry) for entry in task.stage_entries]
        cover_jpeg = task.cover_jpeg if multiple else None
        pdfs = []
        if task.to_pdf and task.merge_pdfs:
            target_pdf = task.merge_target + ".pdf"
            if not os.path.isfile(target_pdf):
                docinfo = pdf_metadata.album_docinfo(
                    task.merge_title, task.merge_author, task.merge_tags,
                    series_id, task.merge_pages, source=task.source,
                    r18=bool(getattr(task, "is_r18", False)))
                try:
                    album_info.merge_pdfs(target_pdf, task.merge_pdfs, docinfo,
                                          chapters=chapters, cover_jpeg=cover_jpeg)
                except Exception as exc:
                    raise MergeFailedError(str(exc)) from exc
            pdfs.append(target_pdf)
        if task.discard_images and pdfs:
            # PDF 已生成 → 不保留图片：暂存目录里的各章图片目录随 _cleanup_stage 一并清理
            for path in pdfs:
                if not os.path.isfile(path):
                    raise MergeFailedError("PDF 未落盘：%s" % path)
            self._record_output(task, "", pdfs)
            self._log("下载输出已落盘（仅 PDF）：%s" % "、".join(pdfs))
            return pdfs
        target_dir = task.merge_target
        # 只有「上一轮残留、已有内容」的目录才清掉再重搬（避免编号错乱）。
        # 本轮不再预建空占位目录（见 :meth:`_merge_target_for`），因此这里不会误删自己的目录。
        if os.path.isdir(target_dir) and os.listdir(target_dir):
            shutil.rmtree(target_dir, ignore_errors=True)
        folders = [entry[2] for entry in task.stage_entries]
        if not album_info.merge_images(target_dir, folders, chapters=chapters):
            # 没有可搬的图片：把刚建出来的空目录收走，别留一个空文件夹
            try:
                if os.path.isdir(target_dir) and not os.listdir(target_dir):
                    os.rmdir(target_dir)
            except OSError:
                pass
            raise MergeFailedError("合并后的图片文件夹里没有任何图片")
        # 非图片附带文件（动图原图 zip / meta.json 等）一并搬到目标目录
        for folder in folders:
            try:
                names = os.listdir(folder)
            except OSError:
                continue
            for name in names:
                src = os.path.join(folder, name)
                dest = os.path.join(target_dir, name)
                if os.path.isfile(src) and not os.path.exists(dest):
                    try:
                        shutil.move(src, dest)
                    except Exception:
                        pass
        if cover_jpeg:
            self._write_cover_file(target_dir, cover_jpeg)
        album_info.mark_image_folder(target_dir, series_id, source=task.source)
        if not os.path.isdir(target_dir) or not os.listdir(target_dir):
            raise MergeFailedError("整理后的图片目录未落盘：%s" % target_dir)
        for path in pdfs:
            if not os.path.isfile(path):
                raise MergeFailedError("PDF 未落盘：%s" % path)
        self._log("下载输出已落盘：目录=%s%s" % (
            target_dir, ("；PDF=%s" % "、".join(pdfs)) if pdfs else ""))
        self._record_output(task, target_dir, pdfs)
        return pdfs

    @staticmethod
    def _is_multi_chapter(task):
        """本子是不是「明确的多章节」（章节数 > 1）。

        章节数来自入队快照（界面展开任务时已知）或准备阶段的整本资料；
        为 0（未知）时按「单章节」处理 —— 单章节沿用「第一页当封面」，
        不会给 PDF 平白多加一页封面。
        """
        return _as_int(getattr(task, "album_chapters", 0)) > 1

    @staticmethod
    def _entry_title(task, entry):
        """一条章节条目的展示标题：优先用预取到的真实章节名，其次用本子详情里的名字。"""
        photo_id = str(entry[4]) if len(entry) > 4 else ""
        title = task.chapter_titles.get(photo_id) or ""
        return str(title or (entry[1] if len(entry) > 1 else "") or "")

    @staticmethod
    def _write_cover_file(folder, jpeg_bytes):
        """把整本封面写进图片文件夹的 ``cover.jpg``（失败静默，不影响产物）。"""
        if not jpeg_bytes or not folder:
            return ""
        path = os.path.join(folder, album_info.COVER_BASENAME + ".jpg")
        try:
            with open(path, "wb") as file:
                file.write(jpeg_bytes)
        except OSError:
            return ""
        return path

    def _finalize_separate(self, task):
        """单独下载：多章节本子放进总文件夹（带序号前缀），单章本子直接放下载目录根。

        「不保留图片」时：某一章只要成功生成了 PDF，就丢掉这一章的图片目录，
        最终只留 PDF（多章节总文件夹里就只剩各章 PDF）。
        """
        download_dir = task.output_dir or conf_mod.app_dir()
        title = album_info.safe_name(task.merge_title) or task.album_id
        multiple = self._is_multi_chapter(task)
        if multiple:
            # 总文件夹在准备阶段就建好了；这里再取一次（幂等）以兼容旧队列数据
            bundle = task.bundle_dir or self._ensure_bundle(task, download_dir, title)
            task.bundle_dir = bundle
        else:
            bundle = ""
        width = album_info.prefix_width(task.album_chapters)
        pdfs = []
        moved_folders = []
        # 往同一个总文件夹里搬章节必须**串行**：同一本子的多个章节任务是并发跑的，
        # 若各算各的 `unique_path` 会撞名（一个覆盖另一个），所以按本子加锁。
        lock = self._album_lock(task.album_id, task.source) if multiple else None
        if lock is not None:
            lock.acquire()
        try:
            for entry in task.stage_entries:
                index = _as_int(entry[0]) or 1
                name = str(entry[1] or "")
                folder = str(entry[2] or "")
                pdf = str(entry[3] or "")
                photo_id = str(entry[4]) if len(entry) > 4 else ""
                if multiple:
                    stem = "%0*d-%s" % (width, index, album_info.safe_name(name) or "chapter")
                    base = os.path.join(bundle, stem)
                else:
                    base = os.path.join(download_dir, title)
                target = album_info.unique_path(base)
                pdf_target = ""
                if pdf and os.path.isfile(pdf):
                    pdf_target = album_info.unique_path(target + ".pdf")
                    os.replace(pdf, pdf_target)
                    pdfs.append(pdf_target)
                keep_images = not (task.discard_images and pdf_target)
                if keep_images and folder and os.path.isdir(folder) and not os.path.exists(target):
                    os.replace(folder, target)
                    moved_folders.append(target)
                    # 章节目录写进**该章节的 ID**：本地阅读时书签按章节归属
                    # （总文件夹里各章产物不参与资源管理器的类型筛选，标记只用于书签归属）
                    album_info.mark_image_folder(target, photo_id, source=task.source)
        finally:
            if lock is not None:
                lock.release()
        for path in pdfs:
            if not os.path.isfile(path):
                raise ValueError("PDF 未落盘：%s" % path)
        for path in moved_folders:
            if not os.path.isdir(path):
                raise ValueError("图片目录未落盘：%s" % path)
        if pdfs or moved_folders:
            self._log("下载输出已落盘：%s" % "、".join(list(moved_folders) + list(pdfs)))
        self._record_output(task, bundle or (moved_folders[0] if moved_folders else ""), pdfs)
        return pdfs

    def _ensure_bundle(self, task, download_dir, title):
        """取（必要时建）总文件夹，并在首次创建时写入整本资料（``album.json``）。

        **按本子加锁**（:meth:`_album_lock`）：同一本子的多个章节任务并发跑时，
        只有一个真正创建目录，其余会等它把 ``album.json`` 写完再复用 ——
        绝不会因为「对方还没写完标记文件」而另起一个 ``标题 (1)``
        （这正是实测里「根目录出现多个主文件夹、章节被分散」的原因）。

        封面单独由 :meth:`_prepare` 在本函数之后写入（先让标记文件落地，越早越安全）。
        """
        with self._album_lock(task.album_id, task.source):
            path = os.path.join(download_dir, title)
            index = 1
            while os.path.isdir(path) and not album_info.is_bundle_folder(path):
                path = "%s (%d)" % (os.path.join(download_dir, title), index)
                index += 1
            os.makedirs(path, exist_ok=True)
            if not album_info.is_bundle_folder(path):
                self._write_bundle_meta(task, path)
            return path

    def _album_lock(self, album_id, source=DEFAULT_SOURCE):
        """同来源同本子共用的一把锁（用于串行化「建总文件夹 / 往总文件夹里搬章节」）。"""
        key = "%s|%s" % (str(source or DEFAULT_SOURCE).strip().lower() or DEFAULT_SOURCE,
                         str(album_id or ""))
        with self._bundle_lock_guard:
            lock = self._bundle_locks.get(key)
            if lock is None:
                lock = threading.Lock()
                self._bundle_locks[key] = lock
            return lock

    def _write_bundle_meta(self, task, folder, cover_name=""):
        """往总文件夹里写整本资料（``album.json``）。

        ``album_id`` 写**系列 ID**（第一章的章节 ID）：本地阅读时总文件夹的书签因此
        归属于整个系列（与合并 PDF 一致）。
        """
        try:
            album_info.write_bundle_meta(
                folder, task.album_first_id or task.album_id, task.merge_title,
                task.merge_author, task.merge_tags,
                task.album_pages or task.merge_pages, task.album_chapters, cover_name,
                source=task.source, r18=bool(getattr(task, "is_r18", False)))
        except OSError:
            logger.warning("整本资料写入失败：%s", folder)

    def _record_output(self, task, folder, pdfs):
        """把最终产物登记到任务上（取消时按它清理、汇总邮件时按它发附件）。"""
        with self.lock:
            if folder or pdfs:
                # 确实落下了成品：暂停请求若「晚到」就不再让用户重下一遍
                task.product_placed = True
            if folder:
                task.work_dirs.add(folder)
            if pdfs:
                task.pdfs = list(dict.fromkeys(list(task.pdfs) + list(pdfs)))

    @staticmethod
    def _cleanup_stage(task):
        """清掉暂存目录（产物都已搬走；残留的空目录一并删掉）。"""
        stage = task.stage_dir
        if stage and os.path.isdir(stage):
            shutil.rmtree(stage, ignore_errors=True)

    def _clear_stage(self, task):
        """整理完成后清掉产物登记（下次重试就是一次全新的下载）。"""
        with self.lock:
            task.stage_dir = ""
            task.stage_entries = []
            task.merge_pdfs = []
        self._release_target(task)

    # -------------------------------------------------- 合并失败：重试 / 跳过

    def merge_retry(self, task_id):
        """合并失败后重试：**只重跑合并与整理**，不重新下载。"""
        task = self.find(task_id)
        if task is None or task.status != STATUS_MERGE_FAILED:
            return False
        if not (task.stage_entries and task.merge_target):
            return False          # 暂存已被清掉，无法只重跑合并
        with self.lock:
            self._pause_all = False
            task.status = STATUS_WAITING
            task.error = ""
            task.interrupted = False
            task.cancel_requested = False
            task.pause_requested = False
            task.skipped = False
            task.state_version += 1
            self._cond.notify_all()
        self.notify(force=True)
        self.save()
        self.start()
        return True

    def merge_skip(self, task_id):
        """合并失败后跳过：不再合并，把各章产物按「单独下载」的形态整理保留。"""
        task = self.find(task_id)
        if task is None or task.status != STATUS_MERGE_FAILED:
            return False
        try:
            pdfs = self._finalize_separate(task)
            self._cleanup_stage(task)
            self._clear_stage(task)
        except Exception as exc:      # 整理也失败就退回失败态（仍可重试 / 移除）
            with self.lock:
                task.status = STATUS_FAILED
                task.error = _error_text(exc)
            self.notify(force=True)
            self.save()
            return False
        with self.lock:
            task.status = STATUS_DONE
            task.error = ""
            task.pages_done = max(task.pages_done, task.pages_total)
            self._session["done"] += 1
            self._session["pdfs"] += len(pdfs)
            for path in pdfs:
                if path not in self._pending_pdfs:
                    self._pending_pdfs.append(path)
        self._log(self._t("log_merge_skipped", id=self._task_log_id(task)))
        self.notify(force=True)
        self.save()
        self._notify_finished()
        return True

    def _notify_finished(self):
        """任务进入终态后通知外部（回调异常不得影响队列线程）。"""
        callback = self._on_finished
        if callback is None:
            return
        try:
            callback()
        except Exception:
            pass

    def _finish_task(self, task, pdfs, error, version):
        """收敛任务终态、记日志、统计会话并落盘。

        三条规则：

        - 被暂停 / 取消而跳过的章节不会出现在 jmcomic 的失败里（它把跳过当成功），
          所以终态必须由我们自己的标记决定，跳过的本子绝不判为「已完成」；
        - 本轮运行期间用户若暂停 / 取消 / 继续过（意图版本变了），状态以用户为准，
          这里只收尾，不覆盖，也不计入会话统计；
        - 取消掉的任务要把本轮写下的半成品清理掉（见 :meth:`_cleanup_canceled_files`）。
        """
        cleanup = False
        purge_partial = False
        with self.lock:
            task.inflight = False
            task.finished_at = time.time()
            task.duration = task.finished_at - (task.started_at or task.finished_at)
            if pdfs:
                # PDF 按任务累积（不是按轮覆盖）：暂停过一轮再取消时，上一轮生成的
                # PDF 也要能一并清掉
                task.pdfs = list(dict.fromkeys(list(task.pdfs) + list(pdfs)))
            if task.state_version != version:
                # 用户已经决定了状态（已暂停 / 已取消 / 已继续）：状态不动，
                # 但如果最终是「已取消」，本轮写下的半成品仍要清掉
                cleanup = task.status == STATUS_CANCELED
                purge_partial = task.status == STATUS_PAUSED
            elif task.cancel_requested:
                task.status = STATUS_CANCELED
                task.error = ""
                cleanup = True
            elif (task.pause_requested or task.skipped) and not task.product_placed:
                # 兜底：有跳过却没人改过意图时，只能停在已暂停
                task.pause_requested = False
                task.interrupted = False
                task.status = STATUS_PAUSED
                task.error = ""
                purge_partial = True
            elif error is not None:
                if isinstance(error, MergeFailedError):
                    # 下载本身成功、只是合并失败：停在「合并失败」等用户决定（重试 / 跳过）
                    task.status = STATUS_MERGE_FAILED
                    task.error = _error_text(error)
                else:
                    task.status = STATUS_FAILED
                    task.error = _error_text(error)
                    self._session["failed"] += 1
            else:
                task.status = STATUS_DONE
                task.error = ""
                if task.pages_total:
                    task.pages_done = max(task.pages_done, task.pages_total)
                self._session["done"] += 1
                self._session["pdfs"] += len(pdfs)
                for path in pdfs:
                    if path not in self._pending_pdfs:
                        self._pending_pdfs.append(path)
            if task.status == STATUS_DONE:
                # 下完了就不再需要留着清理清单
                task.new_files = set()
                task.work_dirs = set()
            self._release_pause_if_idle()
            status = task.status

        if status == STATUS_DONE:
            self._log(self._t("log_task_done", id=self._task_log_id(task), pdfs=len(pdfs)))
        elif status == STATUS_FAILED:
            self._log(self._t("log_download_failed", id=self._task_log_id(task), error=error))
        elif status == STATUS_MERGE_FAILED:
            self._log(self._t("log_merge_failed", id=self._task_log_id(task),
                              error=task.error))
        self.notify(force=True)
        self.maybe_save(force=True)
        if status in (STATUS_FAILED, STATUS_CANCELED, STATUS_DONE, STATUS_MERGE_FAILED):
            self._release_target(task)
        if status in (STATUS_FAILED, STATUS_CANCELED):
            # 任务没成事：把「只建了壳、没装内容」的产物目录收走，别在下载目录里留空文件夹
            self._drop_empty_products(task)
        if purge_partial:
            # 暂停：保留已下好的图片（下一轮接着下），只清掉没下完的半成品
            self._purge_partial_files(task)
        if cleanup:
            images, cleanup_pdfs, dirs = self._take_cancel_targets(task)
            self._cleanup_canceled_files(task, images, cleanup_pdfs, dirs)
        if status in FINISHED_STATUSES:
            self._notify_finished()

    def _drop_empty_products(self, task):
        """任务失败 / 被取消时，收走「只有壳、没有内容」的产物目录。

        - 合并基名目录：历史版本曾用空目录占位，这里兜住遗留；
        - 单独下载的总文件夹：里面只剩 ``album.json`` / ``cover.*`` / 标记文件时，
          说明这一本什么都没下成，整个收走（按本子加锁，避免影响同本子在跑的任务）。
        """
        target = getattr(task, "merge_target", "")
        if target and os.path.isdir(target):
            try:
                if not os.listdir(target):
                    os.rmdir(target)
            except OSError:
                pass
        bundle = getattr(task, "bundle_dir", "")
        if not bundle or not os.path.isdir(bundle):
            return
        with self._album_lock(task.album_id, task.source):
            try:
                names = set(os.listdir(bundle))
            except OSError:
                return
            allowed = {album_info.BUNDLE_META_NAME, album_info.FOLDER_MARKER_NAME}
            allowed |= {name for name in names
                        if name.startswith(album_info.COVER_BASENAME + ".")}
            if names and names <= allowed:
                shutil.rmtree(bundle, ignore_errors=True)

    def _take_cancel_targets(self, task):
        """取出取消时要清理的本任务产物（图片 / PDF / 碰过的文件夹），并清空记录。"""
        with self.lock:
            images = sorted(task.new_files)
            task.new_files = set()
            pdfs = [path for path in task.pdfs if os.path.isfile(path)]
            task.pdfs = []
            dirs = set(task.work_dirs) | {os.path.dirname(path) for path in images}
            task.work_dirs = set()
        return images, pdfs, dirs

    def _delete_files(self, task, paths):
        """直接删掉零散文件（v2.6.2 起不再走回收站，删一个文件就是删一个文件）。"""
        existing = [path for path in paths if os.path.isfile(path)]
        if existing:
            library.delete_paths(existing)

    def _purge_partial_files(self, task):
        """只清掉**确定没下完**的残file：**零字节**的图片。

        【历史教训】这里原先按「不在 ``new_files`` 里就删」来做，而那时转码会把图片
        改名（``.webp`` → ``.jpg``），于是**所有已下好的图片都不在 new_files 里**
        → 一暂停就被清空 → 继续时整本重下。现在转码保持原名、失败图片由
        :meth:`_settle_download_failures` 精确清理，这里只兜「0 字节」这种铁定坏掉的文件。
        已下好的图片**一律保留**，断点续传因此永远有效。
        """
        stage = task.stage_dir
        if not stage or not os.path.isdir(stage):
            return 0
        removed = []
        for current, _dirs, files in os.walk(stage):
            for name in files:
                if not name.endswith(album_info.IMAGE_SUFFIXES):
                    continue
                path = os.path.join(current, name)
                try:
                    if os.path.getsize(path) == 0:
                        removed.append(path)
                except OSError:
                    continue
        if removed:
            library.delete_paths(removed)
            logger.info("已清掉 %d 个 0 字节的残file", len(removed))
        return len(removed)

    @staticmethod
    def _folder_belongs_to_run(folder, paths):
        """该文件夹里是否只有本任务写下的这些文件（是的话可以整个文件夹一次删掉）。"""
        try:
            names = set(os.listdir(folder))
        except OSError:
            return False
        mine = {os.path.basename(path) for path in paths}
        return bool(names) and names == mine

    def _cleanup_canceled_files(self, task, images, pdfs, dirs):
        """把取消任务留下的内容**直接删除**，并清掉本任务建过、现已空的文件夹。

        只动本任务写过的文件：一直命中缓存、从没被本任务写过的旧文件一律不碰；
        非空的章节文件夹会保留，并记一行日志说明原因。半成品（残file）也在这里一并清掉。
        """
        images = list(dict.fromkeys(images))
        pdfs = list(dict.fromkeys(pdfs))
        by_folder = {}
        for path in images:
            by_folder.setdefault(os.path.dirname(path), []).append(path)
        whole_dirs, loose = [], list(pdfs)
        for folder, paths in by_folder.items():
            if self._folder_belongs_to_run(folder, paths):
                whole_dirs.append(folder)     # 整个文件夹都是本任务的：一次删掉
            else:
                loose.extend(paths)
        try:
            for folder in whole_dirs:
                library.delete_paths([folder])
            self._delete_files(task, loose)
        except Exception as exc:      # 删除失败也不能让调度线程崩掉
            self._log(self._t("log_cancel_clean_failed", id=task.album_id, error=exc))
        else:
            self._log(self._t("log_cancel_cleaned", id=task.album_id,
                              images=len(images), pdfs=len(pdfs)))
        self._purge_partial_files(task)
        self._cleanup_empty_dirs(task, dirs)
        self.notify(force=True)

    def _cleanup_empty_dirs(self, task, dirs):
        """清掉本任务建过、现在已空的文件夹。

        jmcomic 会先建文件夹再逐张下图，所以「刚开始下就取消」时会留下空文件夹；
        这里把空的收走。下载根目录本身绝不动，非空文件夹保留（里面有不属于本任务的
        文件）并记一行日志说明。
        """
        root = os.path.normcase(os.path.abspath(task.output_dir)) if task.output_dir else ""
        for folder in sorted(dirs, key=len, reverse=True):
            folder_abs = os.path.abspath(folder)
            if not os.path.isdir(folder_abs):
                continue
            if not root or not folder_abs:
                continue
            current = os.path.normcase(folder_abs)
            if current == root or not current.startswith(root + os.sep):
                continue                  # 只处理下载目录内部的文件夹
            try:
                if not os.listdir(folder_abs):
                    library.delete_paths([folder_abs])
                else:
                    self._log(self._t("log_cancel_kept_folder", path=folder_abs))
            except Exception:
                continue

    def _on_idle_tick(self):
        """没有可跑的任务时：队列彻底空闲则把本次积累的 PDF 汇总发一次邮件。

        顺带做一次**残留临时目录清理**（不要去等下次启动）：程序被强杀时可能留下
        `.jm2pdf-stage-*` 这类目录，队列一空闲就收走，下载目录始终干净。
        """
        with self.lock:
            if any(task.status in UNFINISHED_STATUSES for task in self._tasks):
                self._mail_sent = False       # 还有未完成的任务，不算结束
                return
            if self._mail_sent:
                return
            pdfs = list(self._pending_pdfs)
            self._mail_sent = True
            self._session_active = False
        try:
            self.cleanup_stale_dirs()
        except Exception:
            logger.debug("空闲时清理残留临时目录失败", exc_info=True)
        if not pdfs:
            return
        conf = self._conf_provider() or {}
        mail_conf = conf.get("mail") or {}
        if not mail_conf.get("enable"):
            with self.lock:
                self._pending_pdfs = []
            return
        self._log(self._t("log_sending_mail"))
        try:
            send_mail(mail_conf, pdfs, self._log, self._t)
            self._log(self._t("log_mail_sent"))
        except Exception as exc:
            self._log(self._t("log_mail_failed", error=exc))
        with self.lock:
            self._pending_pdfs = [path for path in self._pending_pdfs
                                  if path not in pdfs]


class _NonRetryableRunError(Exception):
    """后端包装标记：这类异常不参与自动补轮（保持 JM 启动失败的旧行为）。"""


class JmBackend(DownloadBackend):
    """禁漫下载后端：原样包装 :class:`TaskQueue` 里的 jmcomic 逻辑。

    ``plan`` 走准备阶段的详情获取；``run`` 负责一轮下载、失败清单结算与完整性校验，
    通过后沿用原有 ``_register_stage`` 登记产物。自动补轮 / 取消 / 暂停的判断仍由
    :meth:`TaskQueue._download_and_layout` 统一调度，语义与改造前一致。
    """

    source = DEFAULT_SOURCE

    def __init__(self, queue):
        self.queue = queue

    def plan(self, task, conf):
        return self.queue._prepare_jm_meta(task, conf)

    def run(self, task, stage_dir, conf, reporter, abort_check):
        queue = self.queue
        try:
            option, detail, downloader = queue._download_job(task, conf, stage_dir)
        except Exception as exc:
            raise _NonRetryableRunError(str(exc)) from exc
        queue._settle_download_failures(task, downloader)
        queue._verify_pages(task, option, detail)
        if abort_check():
            return []
        queue._register_stage(task, option, detail, downloader)
        return [list(entry) for entry in (task.stage_entries or [])]
