# -*- coding: utf-8 -*-
"""Pixiv 下载后端：原图并发下载、断点续传与单章 PDF 生成。

- ``plan(task, conf)``：取作品详情 → 页列表（original URL、扩展名、宽高）+ 封面字节（转 JPEG）；
- ``run(task, stage_dir, conf, reporter, abort_check)``：并发下载缺失页（已存在且魔数有效的页
  直接命中缓存）、校验完整性、按需生成 PDF，返回 ``stage_entries``。

单章结构：返回一条 ``[1, 标题, 章节目录, PDF 路径, 作品ID]``；后续合并 / 搬移 / 元数据 /
书签等由 ``TaskQueue`` 复用既有整理流程（``source=pixiv``）。
"""

import json
import logging
import os
import shutil
import threading
import time
import zipfile
from concurrent.futures import ThreadPoolExecutor

import img2pdf

from core import album_info, net, pdf_metadata, platform_bridge
from core.providers import registry
from core.providers.base import DownloadBackend

logger = logging.getLogger(__name__)

# 图片请求不共用 AJAX 的串行令牌桶（并发由配置控制），但仍复用重试退避与错误分类
_IMAGE_LIMITER = net.RateLimiter(0)
_IMAGE_HEADERS = {
    "Referer": net.PIXIV_REFERER,
    "Accept": "image/avif,image/webp,image/apng,image/*,*/*;q=0.8",
    "Accept-Language": "zh-CN,zh;q=0.9",
}
_IMAGE_EXTS = (".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp")
_PDF_DIRECT_EXTS = (".jpg", ".jpeg", ".png")
_PAGE_RETRIES = 2          # 单页失败最多重试 2 次（3 次尝试）


def _image_workers(conf):
    """图片并发数：``providers.pixiv.concurrency.images``（1~16，缺省 8）。"""
    section = ((conf or {}).get("providers") or {}).get("pixiv") or {}
    concurrency = section.get("concurrency") if isinstance(section, dict) else None
    try:
        value = int((concurrency or {}).get("images") or 8)
    except (TypeError, ValueError):
        value = 8
    return max(1, min(16, value))


def _page_extension(url):
    """按 URL 路径取扩展名（返回 ``.jpg`` / ``.png`` 等小写扩展名；认不出回退 ``.jpg``）。"""
    path = str(url or "").split("?", 1)[0].split("#", 1)[0]
    ext = os.path.splitext(path)[1].lower()
    return ext if ext in _IMAGE_EXTS else ".jpg"


def _remove_quietly(path):
    try:
        os.remove(path)
    except OSError:
        pass


def _clean_stale_tmp(folder):
    """清掉上次异常退出留下的临时文件（只删本后端命名的 ``*.tmp``）。"""
    try:
        names = os.listdir(folder)
    except OSError:
        return
    for name in names:
        if name.endswith(".tmp"):
            _remove_quietly(os.path.join(folder, name))


class PixivBackend(DownloadBackend):
    """Pixiv 作品下载后端（单章结构，复用 TaskQueue 的整理与清理流程）。"""

    source = "pixiv"

    def __init__(self, queue=None):
        self.queue = queue

    @staticmethod
    def _provider():
        return registry.get("pixiv")

    # -------------------------------------------------- 准备

    def plan(self, task, conf):
        """准备元数据：标题 / 作者 / 标签 / 页列表（原图 URL、扩展名、宽高）/ 封面字节；动图走原图 zip。"""
        provider = self._provider()
        work_id = str(task.album_id)
        detail = provider.detail(work_id, conf=conf)
        plan = provider.download_plan(detail, conf=conf)
        is_ugoira = int(getattr(detail, "illust_type", 0) or 0) == 2
        ugoira = None
        pages = []
        if is_ugoira:
            meta = provider.client(conf).ugoira_meta(work_id)
            frames = [
                {"file": str(row.get("file") or ""), "delay": max(0, int(row.get("delay") or 0))}
                for row in (meta.get("frames") or []) if isinstance(row, dict)
            ]
            url = str(meta.get("original_src") or meta.get("src") or "").strip()
            if not frames or not url:
                raise net.ProviderError(net.KIND_NOT_FOUND,
                                        "动图没有可下载的原图压缩包：%s" % work_id)
            ugoira = {
                "url": url,
                "frames": frames,
                "mime_type": str(meta.get("mime_type") or "image/jpeg"),
            }
            count = len(frames)
        else:
            rows = provider.work_pages(work_id, conf=conf)
            for index, row in enumerate(rows or []):
                url = str((row or {}).get("url") or "").strip()
                if not url:
                    raise net.ProviderError(net.KIND_NOT_FOUND,
                                            "作品第 %d 页没有可下载的原图地址" % (index + 1))
                ext = _page_extension(url)
                pages.append({
                    "index": index,
                    "url": url,
                    "ext": ext,
                    "name": "%05d%s" % (index + 1, ext),
                    "width": int((row or {}).get("width") or 0),
                    "height": int((row or {}).get("height") or 0),
                })
            if not pages:
                raise net.ProviderError(net.KIND_NOT_FOUND,
                                        "作品没有可下载的页面：%s" % work_id)
            count = len(pages)
        title = str(plan.title or detail.title or work_id).strip()
        author = str(plan.author or detail.author or "").strip()
        tag_names = []
        seen_tags = set()
        for tag in (detail.tags or []):
            name = str(getattr(tag, "translated", "") or getattr(tag, "name", "") or "").strip()
            if name and name not in seen_tags:
                seen_tags.add(name)
                tag_names.append(name)
        if not tag_names:
            tag_names = [str(name) for name in (plan.tags or []) if str(name).strip()]
        cover_jpeg = None
        try:
            cover = provider.cover_bytes(work_id, variant="regular", conf=conf)
            cover_jpeg = platform_bridge.to_jpeg_bytes(cover, quality=90) if cover else None
        except Exception:
            logger.debug("Pixiv 准备阶段取封面失败", exc_info=True)
        task.merge_title = title
        task.merge_author = author
        task.merge_tags = ", ".join(tag_names)
        task.is_r18 = bool(getattr(detail, "is_r18", False))
        task.album_chapters = 1
        task.album_pages = count
        task.album_first_id = str(getattr(detail, "id", "") or work_id)
        task.pages_total = count
        task.pages_from_album = True
        task.cover_jpeg = cover_jpeg
        if not task.name:
            task.name = title or work_id
        out = {
            "source": self.source,
            "id": work_id,
            "kind": getattr(detail, "kind", "") or "",
            "title": title,
            "author": author,
            "tags": tag_names,
            "r18": task.is_r18,
            "pages": pages,
            "page_count": count,
            "cover_jpeg": cover_jpeg,
        }
        if ugoira is not None:
            out["ugoira"] = ugoira
        return out

    def _run_ugoira(self, task, info, chapter_dir, conf, reporter, abort_check):
        """动图下载：原样保存 originalSrc 压缩包 + 解出的原帧 + meta.json（全部原图，不生成 PDF）。"""
        ugoira = info.get("ugoira") or {}
        frames = list(ugoira.get("frames") or [])
        title = str(task.merge_title or info.get("title") or task.album_id)
        unit_id = str(task.album_id)
        reporter.on_album_start_meta(title, len(frames), [chapter_dir])
        try:
            if abort_check():
                return []
            reporter.on_unit_start(chapter_dir, len(frames))
            if abort_check():
                return []
            zip_path = os.path.join(chapter_dir, "ugoira.zip")
            if not (os.path.isfile(zip_path) and zipfile.is_zipfile(zip_path)):
                session = net.make_session(conf, headers=_IMAGE_HEADERS)
                try:
                    response = net.request_with_retry(
                        session, "GET", ugoira["url"], source="pixiv", conf=conf,
                        limiter=_IMAGE_LIMITER, max_retries=_PAGE_RETRIES)
                    data = response.content or b""
                finally:
                    try:
                        session.close()
                    except Exception:
                        pass
                if not data:
                    raise ValueError("动图原图压缩包为空")
                tmp = zip_path + ".tmp"
                with open(tmp, "wb") as file:
                    file.write(data)
                if not zipfile.is_zipfile(tmp):
                    _remove_quietly(tmp)
                    raise ValueError("动图原图压缩包校验失败（不是有效 zip）")
                os.replace(tmp, zip_path)
            with zipfile.ZipFile(zip_path) as archive:
                by_name = {}
                by_base = {}
                for info_row in archive.infolist():
                    if info_row.is_dir():
                        continue
                    by_name[info_row.filename] = info_row
                    base = os.path.basename(info_row.filename.replace("\\", "/"))
                    by_base.setdefault(base, info_row)
                for frame in frames:
                    if abort_check():
                        return []
                    raw_name = str(frame.get("file") or "").strip()
                    base = os.path.basename(raw_name.replace("\\", "/"))
                    if not base or base in (".", "..") or base.startswith("."):
                        continue
                    entry = by_name.get(raw_name) or by_base.get(base)
                    if entry is None:
                        raise ValueError("动图压缩包缺少帧文件：%s" % raw_name)
                    target = os.path.join(chapter_dir, base)
                    reporter.on_page_start(target, exists=False)
                    tmp = target + ".tmp"
                    with archive.open(entry) as source, open(tmp, "wb") as output:
                        shutil.copyfileobj(source, output, length=256 * 1024)
                    os.replace(tmp, target)
                    reporter.on_page_done(target, is_new=True)
            meta = {
                "id": unit_id,
                "title": title,
                "mime_type": ugoira.get("mime_type") or "image/jpeg",
                "frames": frames,
                "frame_count": len(frames),
                "source": "pixiv",
            }
            with open(os.path.join(chapter_dir, "meta.json"), "w", encoding="utf-8") as file:
                json.dump(meta, file, ensure_ascii=False)
            reporter.on_unit_done(chapter_dir)
            return [[1, title, chapter_dir, "", unit_id]]
        finally:
            reporter.on_backend_end()

    # -------------------------------------------------- 下载

    def run(self, task, stage_dir, conf, reporter, abort_check):
        """一次下载尝试：动图走原图 zip 分支；静态作品并发补齐缺失页 → 完整性校验 → 按需生成 PDF → 返回 stage_entries。"""
        provider = self._provider()
        info = getattr(task, "plan_data", None) or {}
        if not (isinstance(info, dict) and (info.get("pages") or info.get("ugoira"))):
            info = self.plan(task, conf)
            task.plan_data = info
        title = str(task.merge_title or info.get("title") or task.album_id)
        unit_id = str(task.album_id)
        chapter_dir = os.path.join(stage_dir, album_info.safe_name(title) or unit_id)
        os.makedirs(chapter_dir, exist_ok=True)
        _clean_stale_tmp(chapter_dir)
        if info.get("ugoira"):
            return self._run_ugoira(task, info, chapter_dir, conf, reporter, abort_check)
        pages = list(info.get("pages") or [])
        reporter.on_album_start_meta(title, len(pages), [chapter_dir])
        try:
            if abort_check():
                return []
            reporter.on_unit_start(chapter_dir, len(pages))
            if abort_check():
                return []
            # 1) 命中缓存：上一轮已下好且魔数有效的页直接跳过，只补缺失 / 损坏的页
            pending = []
            for page in pages:
                path = os.path.join(chapter_dir, page["name"])
                if os.path.isfile(path) and provider.is_valid_page(path):
                    reporter.on_page_start(path, exists=True)
                    reporter.on_page_done(path, is_new=False)
                else:
                    if os.path.isfile(path):
                        _remove_quietly(path)      # 损坏页清掉重下，不留半成品
                    pending.append(page)
            if abort_check():
                return []
            # 2) 并发下载缺失页（每页单轮最多重试 2 次；失败页不落盘）
            failed = []
            workers = _image_workers(conf)
            if pending:
                local = threading.local()
                sessions = []
                sessions_lock = threading.Lock()

                def session_of():
                    session = getattr(local, "session", None)
                    if session is None:
                        session = net.make_session(conf, headers=_IMAGE_HEADERS)
                        local.session = session
                        with sessions_lock:
                            sessions.append(session)
                    return session

                def fetch_page(page):
                    if abort_check():
                        return ("aborted", page, None)
                    path = os.path.join(chapter_dir, page["name"])
                    tmp = "%s.%d.tmp" % (path, threading.get_ident())
                    reporter.on_page_start(path, exists=False)
                    if abort_check():
                        return ("aborted", page, None)
                    try:
                        with net.image_gate():
                            response = net.request_with_retry(
                                session_of(), "GET", page["url"], source="pixiv",
                                conf=conf, limiter=_IMAGE_LIMITER,
                                max_retries=_PAGE_RETRIES)
                            data = response.content or b""
                        if not data:
                            raise ValueError("图片内容为空")
                        with open(tmp, "wb") as file:
                            file.write(data)
                        if not provider.is_valid_page(tmp):
                            raise ValueError("图片内容校验失败（不是有效图片）")
                        os.replace(tmp, path)
                    except Exception as exc:
                        _remove_quietly(tmp)       # 本轮不落盘：失败页的半成品立即清掉
                        return ("failed", page, exc)
                    reporter.on_page_done(path, is_new=True, size=len(data))
                    return ("done", page, None)

                try:
                    with ThreadPoolExecutor(max_workers=workers,
                                            thread_name_prefix="pixiv-img") as pool:
                        for status, page, error in pool.map(fetch_page, pending):
                            if status == "failed":
                                failed.append((page, error))
                finally:
                    for session in sessions:
                        try:
                            session.close()
                        except Exception:
                            pass
            if abort_check():
                return []
            if failed:
                first_page, first_error = failed[0]
                raise ValueError(
                    "本轮有 %d 页下载失败（已清掉失败页的半成品；点「重试」只会重新下载这些，"
                    "已下好的不会重下）：第 %d 页 %s"
                    % (len(failed), int(first_page.get("index") or 0) + 1,
                       str(first_error)[:160]))
            # 3) 完整性硬校验：页数与每页魔数
            missing, broken = [], []
            for page in pages:
                path = os.path.join(chapter_dir, page["name"])
                if not os.path.isfile(path):
                    missing.append(path)
                elif not provider.is_valid_page(path):
                    broken.append(path)
            if broken:
                for path in broken:
                    _remove_quietly(path)
            if missing or broken:
                raise ValueError(
                    "下载完整性校验未通过：缺 %d 页、坏页 %d 张（坏页已清掉，点「重试」只会补这些页）"
                    % (len(missing), len(broken)))
            reporter.on_unit_done(chapter_dir)
            # 4) 生成单章 PDF（按需），写入标题 / 作者 / 标签 / 页数 / source:pixiv
            pdf_path = ""
            if task.to_pdf:
                pdf_path = self._build_pdf(task, stage_dir, chapter_dir, pages, title,
                                           unit_id)
            return [[1, title, chapter_dir, pdf_path, unit_id]]
        finally:
            reporter.on_backend_end()

    @staticmethod
    def _build_pdf(task, stage_dir, chapter_dir, pages, title, unit_id):
        """用 img2pdf 生成 PDF 并写入 DocInfo（含 ``source:pixiv``），登记暂存路径。"""
        source_files = []
        temp_files = []
        pdf_path = os.path.join(stage_dir, "%s.pdf"
                                % (album_info.safe_name(title) or unit_id))
        tmp_pdf = pdf_path + ".tmp"
        try:
            for page in pages:
                path = os.path.join(chapter_dir, page["name"])
                if os.path.splitext(path)[1].lower() in _PDF_DIRECT_EXTS:
                    source_files.append(path)
                    continue
                # 非 JPEG/PNG（少量特殊情况）先转成 JPEG 临时页再进 PDF
                with open(path, "rb") as file:
                    data = file.read()
                jpeg = platform_bridge.to_jpeg_bytes(data, quality=95)
                if not jpeg:
                    raise ValueError("第 %d 页无法转换为 PDF 可用的图片格式"
                                     % (int(page.get("index") or 0) + 1))
                temp = os.path.join(stage_dir, "%s-%05d.jpg"
                                    % (unit_id, int(page.get("index") or 0) + 1))
                with open(temp, "wb") as file:
                    file.write(jpeg)
                temp_files.append(temp)
                source_files.append(temp)
            data = img2pdf.convert(source_files)
            with open(tmp_pdf, "wb") as file:
                file.write(data)
            os.replace(tmp_pdf, pdf_path)
            docinfo = pdf_metadata.album_docinfo(
                title, task.merge_author, task.merge_tags, unit_id, len(pages),
                source="pixiv", r18=bool(getattr(task, "is_r18", False)))
            pdf_metadata.apply_docinfo(pdf_path, docinfo)
            pdf_metadata.remember_pdf_path(unit_id, pdf_path)
            return pdf_path
        except Exception:
            _remove_quietly(tmp_pdf)
            _remove_quietly(pdf_path)
            raise
        finally:
            for temp in temp_files:
                _remove_quietly(temp)
