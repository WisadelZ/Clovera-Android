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
"""Kotlin ↔ Python 的统一调用入口（第 1 步桥接层）。

调用方向：

- **Kotlin → Python**：Kotlin 侧统一走
  ``Python.getInstance().getModule("bridge").callAttr(func, ...)``（见 ``PythonBridge``）。
- **Python → Kotlin**：日志经 ``java.jclass("com.j2pmobile.android.LogBridge")`` 回流
  （见 :func:`core.logging_bridge.install_kotlin_sink`）。

返回约定：本模块每个函数都返回 **JSON 字符串**，结构固定为

    成功: {"ok": true, ...}
    失败: {"ok": false, "error": "...", "traceback": "..."}

这样 Kotlin 侧用 ``org.json`` 解析即可，无需处理 Python 异常对象。
"""

import base64
import json
import logging
import os
import re
import shutil
import sys
import threading
import time
import traceback
import uuid

import core.config as config
from core import constants, logging_bridge

_logger = logging.getLogger("jm2pdf")


def _ok(**kwargs):
    payload = {"ok": True}
    payload.update(kwargs)
    return json.dumps(payload, ensure_ascii=False)


def _fail(exc):
    payload = {
        "ok": False,
        "error": "%s: %s" % (type(exc).__name__, exc),
        "traceback": traceback.format_exc(),
    }
    # Provider 统一错误分类随 JSON 回传给界面（code：auth_required / challenge_required /
    # rate_limited / not_found / bad_request / network / unsupported；429 另带 retry_after 秒数）
    try:
        from core.net import ProviderError
        if isinstance(exc, ProviderError):
            payload["code"] = exc.kind
            payload["retry_after"] = exc.retry_after
            payload["status"] = exc.status
            if exc.message:
                payload["message"] = exc.message
    except Exception:
        pass
    return json.dumps(payload, ensure_ascii=False)


def _remove_quietly(path):
    """删掉一个临时文件，失败不理会（清理动作不该把主流程带崩）。"""
    try:
        os.remove(path)
    except OSError:
        pass


# ---------------------------------------------------------------------------
# Python 侧少量「用户可见日志文案」的本地化
#
# 界面文案已整体迁到 Kotlin 资源；只有 TaskQueue / send_mail 会自己产出的十几条
# 日志行留在 Python 侧，这里给它们配一份三语简表（键与桌面版 utils/i18n.py 同名）。
# 语言取自 conf.yml 并缓存，避免每条日志都解析一次 YAML。
# ---------------------------------------------------------------------------

_LOG_TEXTS = {
    "zh_cn": {
        "log_download_dir": "下载目录：{path}",
        "log_task_start": "开始下载 [{id}] {name}",
        "log_task_done": "已完成 [{id}]：{pdfs} 个 PDF",
        "log_download_failed": "下载失败 [{id}]：{error}",
        "log_retry_with_login": "以下本子需要登录才能查看，正用登录状态重试：{ids}",
        "log_merge_retry": "重新合并 [{id}]（不重新下载）",
        "log_merge_failed": "合并失败 [{id}]：{error}（可在任务中心选择重试或跳过）",
        "log_merge_skipped": "已跳过合并 [{id}]，各章产物按单独下载保留",
        "log_abort_skip_finalize": "已按暂停 / 取消要求停下 [{id}]：不再整理产物，暂存内容留待继续",
        "log_resume_cache_hits": "[{id}] 本轮复用已下好的图片 {count} 张（命中缓存，不重复下载）",
        "log_auto_retry_gaps": "[{id}] 有页面没下成（{error}），自动再补一轮：已下好的走缓存，只补缺失的页",
        "log_enqueued_merge": "已加入下载队列：合并整本 [{ids}]（整本 1 条任务）",
        "log_enqueued_separate": "已加入下载队列：按章节单独下载 [{ids}]（共 {count} 条任务）",
        "log_cancel_cleaned": "已取消 [{id}]，并清理本任务未完成的文件：{images} 张图片、{pdfs} 个 PDF（已删除）",
        "log_cancel_kept_folder": "以下文件夹里还有本任务没写过、属于既有下载的文件，已保留：{path}",
        "log_cancel_clean_failed": "清理取消任务的未完成文件失败（可到资源管理器手动删除）：{error}",
        "log_sending_mail": "正在发送邮件...",
        "log_mail_sent": "邮件发送成功！",
        "log_mail_failed": "邮件发送失败：{error}",
        "log_attach_added": "已添加附件：{name}",
        "log_attach_failed": "警告：附件 {path} 读取失败，已跳过（{error}）",
        "log_queue_restored": "已恢复 {count} 个未完成任务，可在任务中心继续",
        "log_search_result": "搜索结果：{text}",
    },
    "zh_tw": {
        "log_download_dir": "下載目錄：{path}",
        "log_task_start": "開始下載 [{id}] {name}",
        "log_task_done": "已完成 [{id}]：{pdfs} 個 PDF",
        "log_download_failed": "下載失敗 [{id}]：{error}",
        "log_retry_with_login": "以下本子需要登入才能查看，正用登入狀態重試：{ids}",
        "log_merge_retry": "重新合併 [{id}]（不重新下載）",
        "log_merge_failed": "合併失敗 [{id}]：{error}（可在任務中心選擇重試或略過）",
        "log_merge_skipped": "已略過合併 [{id}]，各章產物按單獨下載保留",
        "log_abort_skip_finalize": "已依暫停 / 取消要求停下 [{id}]：不再整理產物，暫存內容留待繼續",
        "log_resume_cache_hits": "[{id}] 本輪重用已下好的圖片 {count} 張（命中快取，不重複下載）",
        "log_auto_retry_gaps": "[{id}] 有頁面沒下成（{error}），自動再補一輪：已下好的走快取，只補缺失的頁",
        "log_enqueued_merge": "已加入下載佇列：合併整本 [{ids}]（整本 1 條任務）",
        "log_enqueued_separate": "已加入下載佇列：按章節單獨下載 [{ids}]（共 {count} 條任務）",
        "log_cancel_cleaned": "已取消 [{id}]，並清理本任務未完成的檔案：{images} 張圖片、{pdfs} 個 PDF（已刪除）",
        "log_cancel_kept_folder": "以下資料夾裡還有本任務沒寫過、屬於既有下載的檔案，已保留：{path}",
        "log_cancel_clean_failed": "清理取消任務的未完成檔案失敗（可到資源管理器手動刪除）：{error}",
        "log_sending_mail": "正在傳送郵件...",
        "log_mail_sent": "郵件傳送成功！",
        "log_mail_failed": "郵件傳送失敗：{error}",
        "log_attach_added": "已加入附件：{name}",
        "log_attach_failed": "警告：附件 {path} 讀取失敗，已跳過（{error}）",
        "log_queue_restored": "已恢復 {count} 個未完成任務，可在任務中心繼續",
        "log_search_result": "搜尋結果：{text}",
    },
    "en": {
        "log_download_dir": "Download directory: {path}",
        "log_task_start": "Start downloading [{id}] {name}",
        "log_task_done": "Finished [{id}]: {pdfs} PDF(s)",
        "log_download_failed": "Download failed [{id}]: {error}",
        "log_retry_with_login": "These comics need sign-in, retrying with your account: {ids}",
        "log_merge_retry": "Re-merging [{id}] (no re-download)",
        "log_merge_failed": "Merge failed [{id}]: {error} (retry or skip it in the Task Center)",
        "log_merge_skipped": "Skipped merging [{id}]; chapter outputs kept as separate downloads",
        "log_abort_skip_finalize": "Stopped [{id}] as requested (pause/cancel): no finalizing, partial content kept for resuming",
        "log_resume_cache_hits": "[{id}] reused {count} already-downloaded image(s) from the cache (no re-download)",
        "log_auto_retry_gaps": "[{id}] some pages failed ({error}); retrying once more — cached pages are reused, only the missing ones are fetched",
        "log_enqueued_merge": "Queued: merge whole album [{ids}] (1 task for the album)",
        "log_enqueued_separate": "Queued: download chapter by chapter [{ids}] ({count} tasks)",
        "log_cancel_cleaned": "Canceled [{id}] and deleted this task's unfinished files: {images} image(s), {pdfs} PDF(s)",
        "log_cancel_kept_folder": "Kept a folder that still holds files not written by this task (previously downloaded): {path}",
        "log_cancel_clean_failed": "Failed to clean unfinished files of the canceled task (delete them manually in the Explorer): {error}",
        "log_sending_mail": "Sending email...",
        "log_mail_sent": "Email sent successfully!",
        "log_mail_failed": "Failed to send email: {error}",
        "log_attach_added": "Attached: {name}",
        "log_attach_failed": "Warning: failed to read attachment {path}, skipped ({error})",
        "log_queue_restored": "Restored {count} unfinished task(s); continue them in the Task Center",
        "log_search_result": "Search result: {text}",
    },
}

_language = None


def _lang():
    """当前界面语言（取自 conf.yml，带缓存）。"""
    global _language
    if _language is None:
        try:
            _language = str((config.load_conf().get("app") or {}).get("language") or "zh_cn")
        except Exception:
            _language = "zh_cn"
    return _language


def _t(key, **kwargs):
    """取一条本地化的 Python 侧日志文案。"""
    table = _LOG_TEXTS.get(_lang()) or _LOG_TEXTS["en"]
    template = table.get(key) or _LOG_TEXTS["en"].get(key) or key
    try:
        return template.format(**kwargs)
    except Exception:
        return template


def init(base_dir, config_dir, log_level="INFO"):
    """应用启动时调用一次：注入目录、接通日志、准备配置文件、恢复下载队列。"""
    global _language
    try:
        config.set_dirs(base_dir=base_dir, config_dir=config_dir)
        level = getattr(logging, str(log_level).upper(), logging.INFO)
        logging_bridge.install_kotlin_sink(level)
        config.ensure_conf_file()
        _language = None

        # 兼容补丁与热更补丁：都只做运行时 monkeypatch，任何问题都**不影响启动**
        # （失败只体现在下面的返回值里，由 Kotlin 侧决定是否提示用户）。
        try:
            from core import jmcompat
            jmcompat.install()
        except Exception:
            _logger.exception("兼容补丁安装失败（不影响启动）")
        try:
            from core import hotfix
            hotfix_status, hotfix_error = hotfix.load_at_startup()
            hotfix_res = hotfix.res_version()
            hotfix_fail = hotfix.failure_count()
        except Exception as exc:
            hotfix_status = "error"
            hotfix_error = "%s: %s" % (type(exc).__name__, exc)
            hotfix_res = constants.RES_VERSION_BASE
            hotfix_fail = 0

        python_version = sys.version.split()[0]
        _logger.info("Python %s 就绪", python_version)
        _logger.info("配置目录：%s", config.config_dir())
        # 配置文件格式自动升级（旧版配置补齐新字段）在 config.load_conf() 里完成，
        # 这里先读一次触发升级，避免首次用到配置的时机过晚。
        try:
            config.load_conf()
        except Exception:
            _logger.debug("配置读取失败", exc_info=True)
        # 旧版本把书签写在下载目录根，这里自动迁进 .bookmark/（失败不影响启动）
        try:
            migrate_bookmarks()
        except Exception:
            _logger.debug("书签目录迁移失败", exc_info=True)
        # 队列在首次用到时惰性创建（见 _queue_instance），这里提前建好以便启动即恢复
        _queue_instance()
        # 把已保存账号的凭据装进内存：否则重启后界面显示「已登录」，实际请求却是游客
        _restore_account()
        return _ok(version=constants.APP_VERSION,
                   python=python_version,
                   config_path=config.conf_path(),
                   hotfix_status=hotfix_status,
                   hotfix_error=hotfix_error,
                   hotfix_res_version=hotfix_res,
                   hotfix_fail_count=hotfix_fail,
                   config=config.load_conf())
    except Exception as exc:
        return _fail(exc)


def load_config():
    """读取当前配置。"""
    try:
        return _ok(config=config.load_conf(), config_path=config.conf_path())
    except Exception as exc:
        return _fail(exc)


def update_config(partial_json):
    """把局部配置（JSON 对象字符串）深度合并进 conf.yml 并保存。"""
    global _language
    try:
        partial = json.loads(partial_json) if partial_json else {}
        if not isinstance(partial, dict):
            raise ValueError("partial config must be a JSON object")
        conf = config.update_conf(partial)
        _language = None            # 语言可能变了，让日志文案重新取
        _logger.info("配置已保存：%s", config.conf_path())
        return _ok(config=conf, config_path=config.conf_path())
    except Exception as exc:
        return _fail(exc)


def proxy_test():
    """测试当前 ``network.proxy`` 配置的连通性。

    结果放在 ``result`` 子对象里（``{ok, type, host, port, message}``）；
    外层 ``ok=True`` 只表示调用成功，避免与代理连通与否的 ``ok`` 混淆。
    """
    try:
        from core import net
        result = net.proxy_test(config.load_conf())
        return _ok(result=result, config_path=config.conf_path())
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 探索页（检索）
# ---------------------------------------------------------------------------

_search_cache = {}              # (key, lib_page) -> (items, total)：检索库页缓存
_ranking_cache = {}             # (key, lib_page) -> (items, total)：榜单库页缓存
_SEARCH_CACHE_MAX = 12          # 检索库页缓存上限（一库页 80 条）
                                # 桌面版只留 2 页；安卓端翻页更频繁（一屏只放得下十几条），
                                # 留 2 页会让「翻回上一页」几乎必然重新联网，故放宽到 12 页
                                # （约 960 条，只存元数据与封面 URL，内存代价很小）。
                                # 上限之外的仍按先进先出淘汰，不会无限增长。
_SEARCH_PER_UI_PAGE = 18        # 界面每页条数（库每页 80 条，非整除，需跨库页拼接）


def _provider(source="jm"):
    """按内容源取 Provider（未知来源抛 ``ProviderError``，由调用方的 ``_fail`` 映射）。"""
    from core.providers import registry
    return registry.get(source)


def _search_client_instance():
    """复用同一个检索客户端（禁漫 Provider 持有的那个）。

    每次 ``new_jm_client`` 都要先请求一次 ``/setting``（还要维护域名与 cookies），
    逐页新建的代价不小；检索只读，复用一个是安全的。切换加载源后按代次重建，
    否则新请求仍会走旧域名。
    """
    return _provider("jm").jm_client()


def _cached_lib_page(cache, key, lib_page, loader, max_size=_SEARCH_CACHE_MAX):
    """按 (key, 库页号) 缓存一页 80 条；超出上限时丢最早的（先进先出）。"""
    entry = cache.get((key, lib_page))
    if entry is None:
        entry = loader(lib_page)
        cache[(key, lib_page)] = entry
        while len(cache) > max_size:
            cache.pop(next(iter(cache)))
    return entry


def _ui_window(cache, key, ui_page, loader, lib_page_size, per=_SEARCH_PER_UI_PAGE):
    """把「源每页 ``lib_page_size`` 条」切成界面第 ``ui_page`` 页（每页 ``per`` 条）。

    ``loader(lib_page)`` 返回统一的 ``SearchPage``（items/total/last_page/has_more/capped）。
    库页大小不是 18 的整数倍时，界面窗口可能跨两个库页，因此按全局偏移取、必要时拼接下一库页。

    **必须去重**：结果很少的检索（例如某个角色全站只有 1 本）在越界库页上，
    站点会把同一本又返回一次；若原样拼进窗口，界面就会拿到两条 id 相同的条目，
    而网格按 id 作 key —— 重复 key 会让 Compose 直接抛异常闪退。
    这里按 id 去重，并在某页没有新条目时立即停止，避免无谓请求与死循环。

    返回 ``(items, meta)``；``meta`` 含 total / last_page / accessible_total / capped /
    has_more / max_pages / extra（最后一个库页的页面级附加信息，如榜单日期）。
    """
    lib_page_size = max(1, int(lib_page_size or 1))
    global_start = (ui_page - 1) * per
    lib_page = global_start // lib_page_size + 1
    offset = global_start % lib_page_size

    window = []
    seen = set()
    probe = lib_page
    meta = {
        "total": 0,
        "last_page": 0,
        "accessible_total": None,
        "capped": False,
        "has_more": False,
        "max_pages": None,
        "extra": {},
    }
    reached_end = False
    while len(window) < offset + per:
        page = _cached_lib_page(cache, key, probe, loader)
        if page is None:
            reached_end = True
            break
        meta["total"] = int(getattr(page, "total", 0) or 0)
        meta["last_page"] = int(getattr(page, "last_page", 0) or 0)
        if getattr(page, "accessible_total", None) is not None:
            meta["accessible_total"] = page.accessible_total
        meta["capped"] = bool(getattr(page, "capped", False))
        page_extra = getattr(page, "extra", None) or {}
        if page_extra:
            meta["extra"] = dict(page_extra)
        if page_extra.get("max_pages"):
            meta["max_pages"] = int(page_extra["max_pages"])
        elif meta["last_page"]:
            meta["max_pages"] = meta["last_page"]
        fresh = []
        for item in (getattr(page, "items", None) or []):
            item_id = str(getattr(item, "id", "") or "")
            if item_id in seen:
                continue
            seen.add(item_id)
            fresh.append(item)
        if not fresh:
            reached_end = True
            break
        window.extend(fresh)
        last_page = meta["last_page"]
        has_more_flag = getattr(page, "has_more", None)
        if last_page and probe >= last_page:
            reached_end = True
            break
        if has_more_flag is False:
            reached_end = True
            break
        probe += 1
    out = window[offset:offset + per]
    limit_total = meta["accessible_total"] if meta["accessible_total"] is not None else meta["total"]
    if len(out) < per:
        has_more = False
    elif limit_total:
        has_more = (global_start + per) < limit_total
    else:
        has_more = not reached_end
    meta["has_more"] = bool(has_more)
    return out, meta


def _work_json(item):
    """统一 ``WorkItem`` → 界面条目 dict（带来源/类型/封面与卡片所需字段）。"""
    extra = item.extra or {}
    data = {
        "id": str(item.id or ""),
        "name": item.title or "",
        "author": item.author or "",
        "author_id": item.author_id or "",
        "cover_url": item.cover_url or "",
        "source": item.source or "",
        "kind": item.kind or "",
    }
    if item.illust_type is not None:
        data["illust_type"] = int(item.illust_type)
    data["r18"] = bool(item.r18)
    if item.tags:
        data["tags"] = list(item.tags)
    for key in (
        "rank", "yes_rank", "page_count", "width", "height", "view_count",
        "bookmark_count", "rating_count", "text_count", "word_count",
        "reading_time", "create_date", "update_date", "date_text",
        "series_title", "genre", "series_id", "is_original", "ai_type",
        "description", "profile_image_url", "is_bookmarked", "upload_timestamp",
    ):
        if key in extra and extra[key] is not None:
            data[key] = extra[key]
    return data


def _legacy_search_items(page):
    """``SearchPage.items``（统一 WorkItem）→ 检索条目 dict（``_item_json`` 消费）。

    禁漫保持旧结构（id/name/author/cover），其它源带来源与卡片字段。
    """
    rows = []
    for item in page.items:
        if str(getattr(item, "source", "") or "jm") == "jm":
            rows.append({"id": item.id, "name": item.title, "author": item.author, "cover": None})
        else:
            rows.append(_work_json(item))
    return rows


def _search_page_meta_json(meta):
    """``_ui_window`` 的 meta → 界面附加字段（仅非禁漫返回，避免改动 JM 旧输出）。"""
    return {
        "capped": bool(meta.get("capped")),
        "accessible_total": meta.get("accessible_total"),
        "last_page": int(meta.get("last_page") or 0),
        "max_pages": meta.get("max_pages"),
        "has_more": bool(meta.get("has_more")),
    }


def explore_search(mode, keyword, ui_page, sort, time, source="jm", date_start="", date_end=""):
    """探索页检索：按「源库页 / 界面页 18 条」取一页。

    **封面只回传 URL**，由 Kotlin 侧原生取图并缓存 —— 图片处理优先原生，
    也避免把图片字节来回跨 JNI。``source`` 缺省 ``jm``（兼容旧调用方）。
    ``date_start``/``date_end``（``YYYY-MM-DD``，可选）用于支持日期范围筛选的源（Pixiv）。
    """
    try:
        from core import explore as explore_mod

        provider = _provider(source)
        ui_page = max(1, int(ui_page))
        date_range = None
        if str(date_start or "").strip() or str(date_end or "").strip():
            date_range = {"start": str(date_start or "").strip(), "end": str(date_end or "").strip()}
        key = (str(source), str(mode), str(keyword), str(sort), str(time),
               str(date_start or ""), str(date_end or ""))
        lib_page_size = int(getattr(provider, "search_page_size", explore_mod.LIB_PAGE_SIZE))

        def loader(lib_page):
            return provider.search(keyword=keyword, page=lib_page, sort=sort, time=time,
                                   mode=mode, date_range=date_range)

        window, meta = _ui_window(_search_cache, key, ui_page, loader, lib_page_size)
        payload = dict(items=[_item_json_from_work(item) for item in window],
                       total=meta["total"], ui_page=ui_page)
        if str(getattr(provider, "source", "") or "jm") != "jm":
            payload.update(_search_page_meta_json(meta))
            payload["source"] = provider.source
        return _ok(**payload)
    except Exception as exc:
        return _fail(exc)


def ranking(kind, ui_page=1, source="jm", content="illust", date=""):
    """榜单：取一页（界面每页 18 条；禁漫库每页 80 条、Pixiv 每页 50 条）。

    ``source`` 缺省 ``jm``；``content``（``illust``/``manga``/``novel``）与 ``date``
    仅对支持多类别/往期日期的源（Pixiv）生效，禁漫忽略。
    """
    try:
        from core import explore as explore_mod

        provider = _provider(source)
        is_jm = str(getattr(provider, "source", "") or "jm") == "jm"
        kind = str(kind or explore_mod.DEFAULT_RANKING)
        ui_page = max(1, int(ui_page))
        lib_page_size = int(getattr(provider, "ranking_page_size", explore_mod.LIB_PAGE_SIZE))
        cache_key = (str(source), kind) if is_jm else (
            str(source), kind, str(content), str(date or ""))

        def loader(lib_page):
            if is_jm:
                return provider.ranking(kind=kind, page=lib_page)
            return provider.ranking(kind=kind, page=lib_page, content=content,
                                    date=(str(date).strip() or None))

        window, meta = _ui_window(_ranking_cache, cache_key, ui_page, loader, lib_page_size)
        payload = dict(items=[_item_json_from_work(item) for item in window],
                       total=meta["total"], ui_page=ui_page)
        if not is_jm:
            payload.update(_search_page_meta_json(meta))
            payload["source"] = provider.source
            page_extra = meta.get("extra") or {}
            for key in ("content", "mode", "date", "prev_date", "next_date",
                        "date_range_text", "rank_total", "start", "end",
                        "h_title", "title"):
                if page_extra.get(key) not in (None, ""):
                    payload[key] = page_extra[key]
        return _ok(**payload)
    except Exception as exc:
        return _fail(exc)


def providers_state():
    """内容源能力清单（界面据此渲染源切换与控件显隐）；字段见 core/providers/base.py Capabilities。"""
    try:
        from core.providers import registry
        return _ok(providers=registry.providers_state())
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# Pixiv 登录态（Task 3.2）：Cookie 提交 / 状态刷新验证 / 退出；Cookie 不落日志不回显
# ---------------------------------------------------------------------------

def pixiv_login_commit(cookie_header):
    """提交 WebView 或手动导入取得的 Cookie 串：探针校验通过后加密写入 account.dat。"""
    try:
        from core.providers.pixiv import auth as pixiv_auth
        result = pixiv_auth.login_commit(str(cookie_header or ""))
        # 重新提交登录后清掉上一个账号的服务端书签缓存与 R18 / API 缓存（Task 3.7.3）
        _clear_server_bookmark_cache()
        _clear_pixiv_session_caches(all_api=True)
        return _ok(**result)
    except Exception as exc:
        return _fail(exc)


def pixiv_login_state(verify=True):
    """读取 Pixiv 登录态；默认联网探针刷新验证（valid 时刷新 last_ok_at）。"""
    try:
        from core.providers.pixiv import auth as pixiv_auth
        return _ok(**pixiv_auth.login_state(verify=bool(verify)))
    except Exception as exc:
        return _fail(exc)


def pixiv_logout():
    """退出 Pixiv 登录（删除加密账号记录 + 清除运行时 Cookie；不影响 JM 账号）。"""
    try:
        from core.providers.pixiv import auth as pixiv_auth
        result = pixiv_auth.logout()
        # 退出登录同时清掉服务端书签缓存与 R18 / API 缓存（Task 3.7.3，防换号串数据）
        _clear_server_bookmark_cache()
        _clear_pixiv_session_caches(all_api=True)
        return _ok(**result)
    except Exception as exc:
        return _fail(exc)


# Pixiv 个人首页 / 插画主页的进程内 SWR 缓存与在途去重（2026-12-27 #19/#20）
_SELF_HOME_TTL_SECONDS = 60
_SELF_HOME_LOCK = threading.Lock()
_self_home_cache = {}       # uid -> (fetched_at, data_dict)
_self_home_inflight = {}    # uid -> (future_me, future_profile)

_HOME_ILLUST_TTL_SECONDS = 300   # 推荐流 SWR TTL 2–5min（口径取 5min）
_HOME_ILLUST_LOCK = threading.Lock()
_home_illust_cache = {}     # identity -> (fetched_at, data_dict)
_home_illust_refreshing = set()  # identity 在途后台刷新去重


def _clear_pixiv_session_caches(all_api=False):
    """退出登录 / 切号：清 R18 私有缓存与（可选）全部 Pixiv 内存/磁盘缓存。"""
    try:
        from core import disk_cache
        disk_cache.content_cache().clear(r18=True)
    except Exception:
        pass
    try:
        from core.providers.pixiv import reader as pixiv_reader
        import shutil as _shutil
        _shutil.rmtree(pixiv_reader.ugoira_r18_cache_root(), ignore_errors=True)
    except Exception:
        pass
    if all_api:
        try:
            from core import disk_cache
            disk_cache.api_cache().clear()
        except Exception:
            pass
        with _SELF_HOME_LOCK:
            _self_home_cache.clear()
            _self_home_inflight.clear()
        with _HOME_ILLUST_LOCK:
            _home_illust_cache.clear()
            _home_illust_refreshing.clear()
        try:
            _preview_cache.clear()
        except Exception:
            pass


def pixiv_self_home(fresh=False):
    """Pixiv 个人首页资料（Task 3.6）：``/ajax/user/self`` 摘要 + 自己的 ``user/{self}?full=1``。

    未登录或登录失效由 ``_pixiv_uid`` 判定；用户摘要与完整资料并行请求（常驻线程池），
    进程内 60s TTL 缓存并做在途去重（并发调用只发一轮请求）；``fresh=True`` 跳过缓存强制联网。
    """
    try:
        from core import executors
        from core.net import ProviderError, KIND_AUTH
        client = _provider("pixiv").client(config.load_conf())
        uid = _pixiv_uid(client)
        if not uid:
            raise ProviderError(KIND_AUTH, "需要登录 Pixiv")
        if not fresh:
            with _SELF_HOME_LOCK:
                cached = _self_home_cache.get(uid)
                if cached and (time.time() - cached[0]) <= _SELF_HOME_TTL_SECONDS:
                    return _ok(**cached[1])
        with _SELF_HOME_LOCK:
            pair = _self_home_inflight.get(uid)
            if pair is None:
                f_me = executors.submit("pixiv-api", client.user_self)
                f_profile = executors.submit("pixiv-api", client.user_info, uid, 1)
                pair = (f_me, f_profile)
                _self_home_inflight[uid] = pair
        try:
            try:
                me = pair[0].result() or {}
            except Exception:
                me = {}
            profile = pair[1].result()
            data = {"user": me, "profile": _jsonable(profile), "source": "pixiv"}
        finally:
            with _SELF_HOME_LOCK:
                if _self_home_inflight.get(uid) is pair:
                    _self_home_inflight.pop(uid, None)
        with _SELF_HOME_LOCK:
            _self_home_cache[uid] = (time.time(), data)
        return _ok(**data)
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# Pixiv 服务端书签（Task 3.7）：列表 / 标签 / 作品标签 / 时间段 + 已书签本地缓存
# ---------------------------------------------------------------------------

PIXIV_BOOKMARK_CACHE = "pixiv_bookmarked.json"


def _pixiv_bookmark_cache_path():
    return os.path.join(config.config_dir(), PIXIV_BOOKMARK_CACHE)


def _load_server_bookmark_keys():
    """读取服务端已书签作品键缓存（``pixiv|<id>``；仅作品键，不含 Cookie/凭据）。"""
    try:
        with open(_pixiv_bookmark_cache_path(), "r", encoding="utf-8") as file:
            data = json.load(file)
    except Exception:
        return []
    keys = data.get("keys") if isinstance(data, dict) else data
    if not isinstance(keys, list):
        return []
    return [str(key) for key in keys if isinstance(key, str) and key.strip()]


def _save_server_bookmark_keys(keys):
    """原子写入服务端已书签作品键缓存（临时文件 + 替换，失败静默保留旧缓存）。"""
    path = _pixiv_bookmark_cache_path()
    tmp = path + ".tmp"
    try:
        with open(tmp, "w", encoding="utf-8") as file:
            json.dump({"updated": int(time.time()), "keys": sorted(set(keys))},
                      file, ensure_ascii=False)
        os.replace(tmp, path)
    except Exception:
        try:
            if os.path.exists(tmp):
                os.remove(tmp)
        except OSError:
            pass


def _merge_server_bookmark_keys(items):
    """把一批服务端书签作品并入缓存（累加去重；取消书签由后续写操作刷新）。"""
    new_keys = ["pixiv|%s" % str(getattr(item, "id", "") or "").strip()
                for item in (items or []) if str(getattr(item, "id", "") or "").strip()]
    if not new_keys:
        return
    merged = set(_load_server_bookmark_keys())
    before = len(merged)
    merged.update(new_keys)
    if len(merged) != before:
        _save_server_bookmark_keys(merged)


def _merge_server_bookmark_ids(work_ids):
    """按作品 ID 把服务端书签并入本地已书签缓存（Task 3.11 写操作成功后调用）。"""
    new_keys = ["pixiv|%s" % str(wid).strip() for wid in (work_ids or []) if str(wid or "").strip()]
    if not new_keys:
        return
    merged = set(_load_server_bookmark_keys())
    before = len(merged)
    merged.update(new_keys)
    if len(merged) != before:
        _save_server_bookmark_keys(merged)


def _remove_server_bookmark_ids(work_ids):
    """按作品 ID 从本地已书签缓存移除（Task 3.11 删除书签成功后调用，保持缓存一致）。"""
    remove = {"pixiv|%s" % str(wid).strip() for wid in (work_ids or []) if str(wid or "").strip()}
    if not remove:
        return
    current = _load_server_bookmark_keys()
    kept = [key for key in current if key not in remove]
    if len(kept) != len(current):
        _save_server_bookmark_keys(kept)


def _clear_server_bookmark_cache():
    """清空服务端已书签缓存（退出登录 / 重新提交登录时调用，防换号串数据）。"""
    try:
        os.remove(_pixiv_bookmark_cache_path())
    except OSError:
        pass


def _pixiv_uid(client):
    """当前登录 Pixiv 用户 ID：优先用账号记录缓存（登录/校验时已保存），缺失再查 ``/ajax/user/self``。"""
    from core.net import ProviderError, KIND_AUTH
    try:
        from core import account as account_store
        record = account_store.load_provider_record("pixiv") or {}
        uid = str(record.get("user_id") or "").strip()
    except Exception:
        uid = ""
    if uid:
        try:
            if not getattr(client, "user_id", ""):
                client.user_id = uid
        except Exception:
            pass
        return uid
    me = client.user_self()
    uid = str(me.get("user_id") or "").strip()
    if not uid:
        raise ProviderError(KIND_AUTH, "需要登录 Pixiv")
    return uid


def _bookmark_period_range(period, start_date="", end_date=""):
    """时间段 → ``(start_date, end_date)``（``YYYY-MM-DD``；all 返回空串）。

    本周 = 本周一至今天、本月 = 本月 1 日至今天、自定义 = 调用方传入；
    服务端真实时间段参数枚举待登录态抓包校准（Task 3.7）。
    """
    import datetime
    p = str(period or "all").strip().lower()
    if p in ("", "all"):
        return "", ""
    if p == "custom":
        return str(start_date or "").strip(), str(end_date or "").strip()
    today = datetime.date.today()
    if p == "week":
        start = today - datetime.timedelta(days=today.weekday())
    elif p == "month":
        start = today.replace(day=1)
    else:
        raise ValueError("不支持的时间段：%s" % period)
    return start.strftime("%Y-%m-%d"), today.strftime("%Y-%m-%d")


def _bookmark_kind_key(kind):
    k = str(kind or "illust").strip().lower()
    return "novels" if k in ("novel", "novels") else "illusts"


def pixiv_bookmarks(kind="illust", tag="", offset=0, limit=24, work_tag="",
                    order="latest", period="all", start_date="", end_date=""):
    """服务端书签分页（Task 3.7）：``/ajax/user/{self}/illusts|novels/bookmarks``。

    返回与 ``pixiv_artist_works`` 同构（``items/total/offset/limit/has_more/...``）；
    加载到的作品键同时并入服务端已书签本地缓存（供 ``local_work_states`` 的
    ``bookmarked`` 键联动，Task 3.7.3）。
    """
    try:
        client = _provider("pixiv").client(config.load_conf())
        uid = _pixiv_uid(client)
        k = _bookmark_kind_key(kind)
        order_key = {"latest": "date_d", "oldest": "date_a"}.get(
            str(order or "").strip().lower(), str(order or "").strip())
        sd, ed = _bookmark_period_range(period, start_date, end_date)
        page = client.user_bookmarks(
            uid, kind=k, tag=tag, offset=offset, limit=limit, work_tag=work_tag,
            order=order_key, start_date=sd, end_date=ed)
        payload = _jsonable(page)
        payload["items"] = [_work_json(item) for item in page.items]
        payload["source"] = "pixiv"
        payload["kind"] = k
        extra = page.extra or {}
        payload["offset"] = int(extra.get("offset") or offset or 0)
        payload["limit"] = int(extra.get("limit") or limit or 24)
        payload["tag"] = str(extra.get("tag") or tag or "")
        payload["work_tag"] = str(extra.get("work_tag") or work_tag or "")
        payload["order"] = str(order or "latest")
        payload["period"] = str(period or "all")
        payload["start_date"] = sd
        payload["end_date"] = ed
        _merge_server_bookmark_keys(page.items)
        return _ok(**payload)
    except Exception as exc:
        return _fail(exc)


def pixiv_bookmark_tags(kind="illust"):
    """服务端书签标签（Task 3.7）：当前登录用户插画/小说书签的标签 chips。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        uid = _pixiv_uid(client)
        k = _bookmark_kind_key(kind)
        tags = client.bookmark_tags(uid, kind=k)
        return _ok(tags=_jsonable(tags), kind=k, source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_bookmark_work_tags(kind="illust", word=""):
    """书签作品标签候选（Task 3.7）：``/ajax/user/{self}/bookmarks/illusts|novels/work_tags?word=``。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        uid = _pixiv_uid(client)
        k = _bookmark_kind_key(kind)
        tags = client.bookmark_work_tags(uid, kind=k, word=word)
        return _ok(tags=_jsonable(tags), kind=k, source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_bookmark_periods(kind="illust"):
    """书签时间段（Task 3.7）：``/ajax/user/{self}/illusts|novels/bookmarks/periods``（结构待登录校准）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        uid = _pixiv_uid(client)
        k = _bookmark_kind_key(kind)
        periods = client.bookmark_periods(uid, kind=k)
        return _ok(periods=_jsonable(periods), kind=k, source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_collections(kind="illust", offset=0, limit=24):
    """服务端收藏分页（Task 3.8，候选 Collection 口径，真实口径与结构待登录抓包校准）：
    ``/ajax/user/{self}/collections/bookmarks?work_category=illustManga|novel``。
    """
    try:
        client = _provider("pixiv").client(config.load_conf())
        uid = _pixiv_uid(client)
        k = _bookmark_kind_key(kind)
        page = client.user_collection_bookmarks(uid, kind=k, offset=offset, limit=limit)
        payload = _jsonable(page)
        payload["items"] = [_work_json(item) for item in page.items]
        payload["source"] = "pixiv"
        payload["kind"] = k
        extra = page.extra or {}
        payload["offset"] = int(extra.get("offset") or offset or 0)
        payload["limit"] = int(extra.get("limit") or limit or 24)
        payload["work_category"] = str(
            extra.get("work_category") or ("novel" if k == "novels" else "illustManga"))
        return _ok(**payload)
    except Exception as exc:
        return _fail(exc)


def pixiv_following(uid="", offset=0, limit=24, rest="show", tag="", accepting_requests=""):
    """关注列表（Task 3.9，需登录，结构与字段待登录抓包校准）：``/ajax/user/{uid}/following``。

    ``uid`` 留空 = 当前登录用户（个人首页入口）；非空 = 指定用户（画师页「N 已关注」入口）。
    """
    try:
        client = _provider("pixiv").client(config.load_conf())
        target = str(uid or "").strip() or _pixiv_uid(client)
        page = client.user_following(
            target, offset=offset, limit=limit, rest=rest, tag=tag,
            accepting_requests=accepting_requests)
        payload = _jsonable(page)
        payload["source"] = "pixiv"
        payload["uid"] = target
        payload["kind"] = "following"
        return _ok(**payload)
    except Exception as exc:
        return _fail(exc)


def pixiv_followers(uid="", offset=0, limit=24):
    """粉丝列表（Task 3.9，需登录，结构与字段待登录抓包校准）：``/ajax/user/{uid}/followers``。

    ``uid`` 留空 = 当前登录用户（个人首页入口）；非空 = 指定用户（画师页切换 tab）。
    """
    try:
        client = _provider("pixiv").client(config.load_conf())
        target = str(uid or "").strip() or _pixiv_uid(client)
        page = client.user_followers(target, offset=offset, limit=limit)
        payload = _jsonable(page)
        payload["source"] = "pixiv"
        payload["uid"] = target
        payload["kind"] = "followers"
        return _ok(**payload)
    except Exception as exc:
        return _fail(exc)


def pixiv_new_works(kind="illust", page=1, tag="", mode=""):
    """新作关注流（Task 3.10，需登录，结构与 ``tag``/``mode`` 枚举待登录抓包校准）：
    ``/ajax/follow_latest/illust|novel?p=&tag=&mode=``（``全部`` 不传 tag/mode，``关注`` 传 ``tag=follow``）。
    """
    try:
        client = _provider("pixiv").client(config.load_conf())
        _pixiv_uid(client)
        k = _bookmark_kind_key(kind)
        result = client.follow_latest(kind=k, page=page, tag=tag, mode=mode)
        payload = _jsonable(result)
        payload["items"] = [_work_json(item) for item in result.items]
        payload["source"] = "pixiv"
        payload["kind"] = k
        extra = result.extra or {}
        payload["page"] = int(extra.get("p") or page or 1)
        payload["tag"] = str(extra.get("tag") or "")
        payload["mode"] = str(extra.get("mode") or "")
        return _ok(**payload)
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# Pixiv 写操作（Task 3.11）：书签 / 点赞 / 关注 / Collection（官方 JS 口径，待真机抓包校准）
# ---------------------------------------------------------------------------

def _as_tag_list(tags):
    """标签参数容错：列表/元组，或 JSON 数组串 / 逗号分隔串。"""
    if isinstance(tags, (list, tuple)):
        return [str(tag).strip() for tag in tags if str(tag or "").strip()]
    text = str(tags or "").strip()
    if not text:
        return []
    if text.startswith("["):
        try:
            parsed = json.loads(text)
            if isinstance(parsed, list):
                return [str(tag).strip() for tag in parsed if str(tag or "").strip()]
        except Exception:
            pass
    return [part.strip() for part in text.split(",") if part.strip()]


def pixiv_bookmark_add(kind="illust", work_id="", restrict=0, comment="", tags=""):
    """添加书签（Task 3.11，需登录）：插画/漫画 ``/ajax/illusts/bookmarks/add``，小说 ``/ajax/novels/bookmarks/add``。

    成功后同步本地已书签缓存（``pixiv_bookmarked.json``）。
    """
    try:
        client = _provider("pixiv").client(config.load_conf())
        wid = str(work_id or "").strip()
        if not wid:
            raise ValueError("作品 ID 为空")
        is_novel = _bookmark_kind_key(kind) == "novels"
        tag_list = _as_tag_list(tags)
        if is_novel:
            result = client.novel_bookmark_add(
                wid, restrict=int(restrict or 0), comment=str(comment or ""), tags=tag_list)
        else:
            result = client.illust_bookmark_add(
                wid, restrict=int(restrict or 0), comment=str(comment or ""), tags=tag_list)
        _merge_server_bookmark_ids([wid])
        return _ok(
            kind="novel" if is_novel else "illust",
            id=wid,
            bookmarked=True,
            bookmark_id=str(result.get("bookmark_id") or ""),
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


def pixiv_bookmark_delete(kind="illust", work_id="", bookmark_id=""):
    """删除书签（Task 3.11，需登录）：插画需 ``bookmark_id``、小说需 ``book_id``（来自详情 bookmarkData.id）。

    成功后从本地已书签缓存移除该作品键。
    """
    try:
        client = _provider("pixiv").client(config.load_conf())
        wid = str(work_id or "").strip()
        bid = str(bookmark_id or "").strip()
        if not bid:
            raise ValueError("书签 ID 为空")
        is_novel = _bookmark_kind_key(kind) == "novels"
        if is_novel:
            client.novel_bookmark_delete(bid)
        else:
            client.illust_bookmark_delete(bid)
        if wid:
            _remove_server_bookmark_ids([wid])
        return _ok(
            kind="novel" if is_novel else "illust",
            id=wid,
            bookmarked=False,
            bookmark_id=bid,
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


def pixiv_like(kind="illust", work_id=""):
    """点赞（Task 3.11，需登录；官方前端单向不可取消）：插画/漫画 ``/ajax/illusts/like``，小说 ``/ajax/novels/like``。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        wid = str(work_id or "").strip()
        if not wid:
            raise ValueError("作品 ID 为空")
        is_novel = _bookmark_kind_key(kind) == "novels"
        result = client.novel_like(wid) if is_novel else client.illust_like(wid)
        return _ok(
            kind="novel" if is_novel else "illust",
            id=wid,
            liked=bool(result.get("liked", True)),
            like_count=int(result.get("like_count") or 0),
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


def pixiv_collection_add(collection_id, restrict=0):
    """Collection 收藏（Task 3.11，需登录；口径待真机校准）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        result = client.collection_bookmark_add(collection_id, restrict=int(restrict or 0))
        return _ok(**result, source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_collection_remove(ids=""):
    """Collection 取消收藏（Task 3.11，需登录；``ids`` 支持列表或逗号分隔串）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        if isinstance(ids, (list, tuple)):
            values = [str(x).strip() for x in ids if str(x or "").strip()]
        else:
            values = [part.strip() for part in str(ids or "").split(",") if part.strip()]
        result = client.collection_bookmark_remove(values)
        return _ok(**result, source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_follow(user_id, restrict=0):
    """关注用户（Task 3.11，需登录）：``POST /bookmark_add.php``（mode=add&type=user）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        result = client.follow_user(user_id, restrict=int(restrict or 0))
        return _ok(user_id=str(result.get("user_id") or ""), followed=True, source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_unfollow(user_id):
    """取消关注用户（Task 3.11，需登录）：``POST /rpc_group_setting.php``（mode=del&type=bookuser）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        result = client.unfollow_user(user_id)
        return _ok(user_id=str(result.get("user_id") or ""), followed=False, source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_bookmark_rename_tag(kind="illust", old_tag="", new_tag=""):
    """重命名书签标签（Task 3.11，需登录；口径待真机校准）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        result = client.bookmark_rename_tag(kind, old_tag, new_tag)
        return _ok(**result, source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_bookmark_delete_tag(kind="illust", tag=""):
    """删除书签标签（Task 3.11，需登录）：先翻页收集该标签下书签 ID 再 ``remove_tags``（口径待真机校准）。"""
    try:
        from core.net import ProviderError, KIND_NETWORK
        client = _provider("pixiv").client(config.load_conf())
        uid = _pixiv_uid(client)
        label = str(tag or "").strip()
        if not label:
            raise ValueError("标签为空")
        ids = client.bookmark_tag_bookmark_ids(uid, kind, label)
        if not ids:
            raise ProviderError(KIND_NETWORK, "未找到该书签标签下的书签记录 ID（响应结构待真机校准）")
        client.bookmark_remove_tags(kind, [label], ids)
        return _ok(
            kind="novel" if _bookmark_kind_key(kind) == "novels" else "illust",
            tag=label,
            removed=len(ids),
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 书签 / 收藏备份导出（Task 3.12，H）：本地阅读书签清单 + 服务端书签/收藏（登录后）
# ---------------------------------------------------------------------------

PIXIV_EXPORT_MAX_PAGES = 50


def _export_work_row(item):
    """导出用作品行：仅 source / id / kind / 标题 / 标签 / 时间，不含封面 URL 与任何凭据。"""
    extra = getattr(item, "extra", None) or {}
    return {
        "source": str(getattr(item, "source", "pixiv") or "pixiv"),
        "id": str(getattr(item, "id", "") or ""),
        "kind": str(getattr(item, "kind", "") or ""),
        "title": str(getattr(item, "title", "") or ""),
        "tags": list(getattr(item, "tags", None) or []),
        "created_at": str(extra.get("create_date") or ""),
    }


def _export_local_bookmarks():
    """本地阅读书签清单（下载目录 ``.bookmark/*.json`` 只读导出，不修改任何文件）。"""
    path = _bookmarks_dir()
    rows = []
    if not path or not os.path.isdir(path):
        return rows
    try:
        names = sorted(os.listdir(path))
    except OSError:
        return rows
    for name in names:
        if not name.endswith(".json"):
            continue
        file_path = os.path.join(path, name)
        if not os.path.isfile(file_path):
            continue
        try:
            with open(file_path, "r", encoding="utf-8") as file:
                data = json.load(file)
        except Exception:
            continue
        if not isinstance(data, dict):
            continue
        items = _read_bookmarks(file_path)
        if not items:
            continue
        album_id = str(data.get("album_id") or "").strip()
        source = str(data.get("source") or "").strip().lower()
        stem = os.path.splitext(name)[0]
        if not album_id:
            if "-" in stem:
                prefix, rest = stem.split("-", 1)
                if prefix and not prefix.isdigit() and rest:
                    source = source or prefix.lower()
                    album_id = rest
            if not album_id:
                album_id = stem
        rows.append({
            "source": source or "jm",
            "id": album_id,
            "items": items,
        })
    return rows


def _export_pixiv_pages(fetch_page):
    """服务端列表全量翻页导出（安全上限 ``PIXIV_EXPORT_MAX_PAGES`` 页；同键去重）。"""
    rows = []
    seen = set()
    offset = 0
    for _ in range(PIXIV_EXPORT_MAX_PAGES):
        page = fetch_page(offset)
        items = list(getattr(page, "items", None) or [])
        added = 0
        for item in items:
            row = _export_work_row(item)
            key = "%s|%s" % (row["source"], row["id"])
            if not row["id"] or key in seen:
                continue
            seen.add(key)
            rows.append(row)
            added += 1
        offset += len(items)
        if not items or not getattr(page, "has_more", False) or added == 0:
            break
    return rows


def pixiv_export_backup():
    """导出书签与收藏（Task 3.12）：本地书签清单 + 服务端书签/收藏（登录后全量翻页）。

    - 合并为单个 JSON（``exported_at`` / ``local_bookmarks`` / ``pixiv_bookmarks`` / ``pixiv_collections``）；
    - 不含 Cookie、凭据、封面 URL；本地书签文件无标题/标签，仅含来源、ID 与页书签条目；
    - 未登录时只导出本地书签，服务端两部分为 ``null``、``pixiv_included=False``；
    - 任一服务端请求失败整体失败（不返回半截导出内容，由调用方决定不落盘）。
    """
    try:
        import datetime
        from core.net import ProviderError, KIND_AUTH
        exported_at = datetime.datetime.now().isoformat(timespec="seconds")
        local_rows = _export_local_bookmarks()
        client = _provider("pixiv").client(config.load_conf())
        uid = ""
        try:
            me = client.user_self()
            uid = str(me.get("user_id") or "").strip()
        except ProviderError as exc:
            if exc.kind == KIND_AUTH:
                uid = ""
            else:
                raise
        pixiv_bookmarks = None
        pixiv_collections = None
        if uid:
            pixiv_bookmarks = {
                "illusts": _export_pixiv_pages(
                    lambda off: client.user_bookmarks(
                        uid, kind="illusts", offset=off, limit=24)),
                "novels": _export_pixiv_pages(
                    lambda off: client.user_bookmarks(
                        uid, kind="novels", offset=off, limit=24)),
            }
            pixiv_collections = {
                "illusts": _export_pixiv_pages(
                    lambda off: client.user_collection_bookmarks(
                        uid, kind="illusts", offset=off, limit=24)),
                "novels": _export_pixiv_pages(
                    lambda off: client.user_collection_bookmarks(
                        uid, kind="novels", offset=off, limit=24)),
            }
        counts = {
            "local_bookmarks": len(local_rows),
            "pixiv_bookmarks": sum(len(v) for v in (pixiv_bookmarks or {}).values()),
            "pixiv_collections": sum(len(v) for v in (pixiv_collections or {}).values()),
        }
        doc = {
            "exported_at": exported_at,
            "local_bookmarks": local_rows,
            "pixiv_bookmarks": pixiv_bookmarks,
            "pixiv_collections": pixiv_collections,
        }
        return _ok(
            json=json.dumps(doc, ensure_ascii=False, indent=2),
            exported_at=exported_at,
            pixiv_included=bool(uid),
            counts=counts,
        )
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# Pixiv 数据层接口（探索主页 / 搜索 / 排行榜 / 详情相关推荐 / 画师页；
# 由 core/providers/pixiv/client.py 的 AJAX 能力映射为 JSON，供 UI 任务调用）
# ---------------------------------------------------------------------------

def _jsonable(value):
    """把统一数据结构（WorkItem / Tag / dataclass / dict / list）转成 JSON 友好对象。"""
    from core.providers.base import Tag, WorkItem
    if isinstance(value, WorkItem):
        return _work_json(value)
    if isinstance(value, Tag):
        return value.to_dict()
    if hasattr(value, "to_dict"):
        return _jsonable(value.to_dict())
    if isinstance(value, dict):
        return {str(key): _jsonable(val) for key, val in value.items()}
    if isinstance(value, (list, tuple)):
        return [_jsonable(val) for val in value]
    return value


def _item_json_from_work(item):
    """Provider ``WorkItem`` → 界面条目 dict（禁漫走旧结构，其它源带扩展字段）。"""
    if str(getattr(item, "source", "") or "jm") == "jm":
        return _item_json({"id": item.id, "name": item.title, "author": item.author})
    return _item_json(_work_json(item))


def _parse_id_list(value):
    """解析 ID 列表参数：JSON 数组字符串 / 逗号分隔字符串 / 列表。"""
    if isinstance(value, (list, tuple)):
        return [str(x).strip() for x in value if str(x or "").strip()]
    text = str(value or "").strip()
    if not text:
        return []
    if text.startswith("["):
        try:
            data = json.loads(text)
            if isinstance(data, list):
                return [str(x).strip() for x in data if str(x or "").strip()]
        except ValueError:
            pass
    return [part.strip() for part in text.split(",") if part.strip()]


def pixiv_search(keyword, category="artworks", ui_page=1, sort="latest", time="all",
                 mode="tag", date_start="", date_end=""):
    """Pixiv 分类搜索（artworks 插画+漫画混合 / manga 仅漫画 / novels 小说）。

    界面每页 18 条；源侧每页 60（小说 30）、最多 10 页。返回附带 ``capped``
    （是否还有超出源侧上限的结果）与 ``accessible_total``（实际可达条数）及
    ``has_more``，用于 600 条（小说 300 条）上限提示。
    """
    try:
        provider = _provider("pixiv")
        cat = str(category or "artworks").strip().lower()
        if cat not in ("artworks", "illust", "manga", "novels", "novel"):
            raise ValueError("不支持的搜索分类：%s" % category)
        ui_page = max(1, int(ui_page))
        date_range = None
        if str(date_start or "").strip() or str(date_end or "").strip():
            date_range = {"start": str(date_start or "").strip(), "end": str(date_end or "").strip()}
        lib_page_size = 30 if cat in ("novels", "novel") else 60
        key = ("pixiv-search", cat, str(keyword), str(sort), str(time), str(mode),
               str(date_start or ""), str(date_end or ""))

        def loader(lib_page):
            return provider.search_by_category(
                keyword=keyword, category=cat, page=lib_page, sort=sort, time=time,
                mode=mode, date_range=date_range)

        window, meta = _ui_window(_search_cache, key, ui_page, loader, lib_page_size)
        payload = dict(items=[_item_json_from_work(item) for item in window],
                       total=meta["total"], ui_page=ui_page, source="pixiv",
                       category=cat)
        payload.update(_search_page_meta_json(meta))
        return _ok(**payload)
    except Exception as exc:
        return _fail(exc)


def pixiv_search_suggestion(word=""):
    """搜索联想：热门/推荐标签组、推荐作品（经缩略图表映射）与缩略图表。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        return _ok(**(_jsonable(client.search_suggestion(word=word))))
    except Exception as exc:
        return _fail(exc)


def pixiv_search_top(word):
    """搜索落地页：插画/漫画/小说头部结果 + 热门/相关标签 + 标签译名。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        return _ok(**(_jsonable(client.search_top(word=word))))
    except Exception as exc:
        return _fail(exc)


def pixiv_search_tags(tag):
    """标签页头：pixipedia 简介、面包屑相关标签、译名。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        return _ok(**(_jsonable(client.search_tags(tag=tag))))
    except Exception as exc:
        return _fail(exc)


def _home_illust_identity(client):
    """插画主页缓存身份：登录态取 uid（账号隔离），匿名返回空串。"""
    if getattr(client, "cookie_header", ""):
        try:
            return _pixiv_uid(client)
        except Exception:
            return ""
    return ""


def _home_illust_ranking(client, fresh=False):
    """榜单区块：失败静默返回 ``None``（由上层拼成空区块）。"""
    try:
        return client.ranking(content="illust", mode="daily", p=1, fresh=fresh)
    except Exception:
        return None


def _home_illust_recommend(client, identity, fresh=False):
    """推荐流：登录态优先官方个性化流，失败 / 匿名回退 ``illust/discovery``。"""
    if identity:
        try:
            got = client.discovery_artworks(mode="all", limit=10, fresh=fresh) or None
            if got is not None:
                return got, True
        except Exception:
            pass
    try:
        return client.illust_discovery(mode="all", limit=10, fresh=fresh) or [], False
    except Exception:
        return [], False


def _home_illust_suggestion(client, fresh=False):
    try:
        return client.search_suggestion("", fresh=fresh) or {}
    except Exception:
        return {}


def _home_illust_payload(ranking, recommend, suggestion, personalized, identity):
    ranking_block = {
        "date": str(((ranking.extra if ranking else None) or {}).get("date") or ""),
        "date_range_text": str(((ranking.extra if ranking else None) or {}).get("date_range_text") or ""),
        "items": [_work_json(item) for item in (ranking.items if ranking else [])],
        "total": int((ranking.total if ranking else 0) or 0),
    }
    popular_tags = [row["tag"] for row in (suggestion.get("popular_tags", {}).get("illust") or []) if row.get("tag")]
    recommend_tags = [row["tag"] for row in (suggestion.get("recommend_tags", {}).get("illust") or []) if row.get("tag")]
    return {
        "ranking": ranking_block,
        "recommend": [_work_json(item) for item in recommend],
        "tags": {"popular": popular_tags, "recommend": recommend_tags},
        "personalized": bool(personalized),
        "identity": identity,
        "source": "pixiv",
    }


def _schedule_home_illust_refresh(client, identity):
    """内存缓存过期后的后台 SWR 刷新（在途去重；失败保留旧数据）。"""
    from core import executors
    with _HOME_ILLUST_LOCK:
        if identity in _home_illust_refreshing:
            return
        _home_illust_refreshing.add(identity)

    def _job():
        try:
            pool = executors.pool("pixiv-api")
            f_ranking = pool.submit(_home_illust_ranking, client, False)
            f_recommend = pool.submit(_home_illust_recommend, client, identity, True)
            f_suggest = pool.submit(_home_illust_suggestion, client, False)
            recommend, personalized = f_recommend.result()
            payload = _home_illust_payload(
                f_ranking.result(), recommend, f_suggest.result(), personalized, identity)
            with _HOME_ILLUST_LOCK:
                _home_illust_cache[identity] = (time.time(), payload)
        except Exception:
            pass
        finally:
            with _HOME_ILLUST_LOCK:
                _home_illust_refreshing.discard(identity)

    try:
        executors.submit("pixiv-bg", _job)
    except Exception:
        with _HOME_ILLUST_LOCK:
            _home_illust_refreshing.discard(identity)


def pixiv_home_illust(fresh=False, only_recommend=False):
    """探索页插画主页数据：日榜（前 50）+ 推荐 10 条 + 热门/推荐标签（2026-12-27 #19）。

    - 常驻线程池并行：榜单 / 推荐 / 搜索建议同时发出；匿名 ``illust/discovery`` 并入同一批次，
      不再等其它请求结束后串行回退；
    - 进程内 SWR 缓存（TTL 5min）按登录身份隔离：过期先返回旧数据并后台静默刷新，
      刷新失败保留旧缓存；``fresh=True`` 同步强制联网（失败抛出，由界面保留旧数据并提示）；
    - ``only_recommend=True``（点「换一批」）：只请求推荐流并更新缓存中的推荐与身份，
      榜单与标签沿用缓存，返回完整缓存载荷。
    """
    try:
        from core import executors
        client = _provider("pixiv").client(config.load_conf())
        identity = _home_illust_identity(client)
        now = time.time()
        with _HOME_ILLUST_LOCK:
            cached = _home_illust_cache.get(identity)
        if cached is not None and not fresh:
            if (now - cached[0]) <= _HOME_ILLUST_TTL_SECONDS:
                return _ok(**cached[1])
            _schedule_home_illust_refresh(client, identity)
            return _ok(**cached[1])
        if only_recommend and cached is not None:
            recommend, personalized = _home_illust_recommend(client, identity, fresh=True)
            payload = dict(cached[1])
            payload["recommend"] = [_work_json(item) for item in recommend]
            payload["personalized"] = bool(personalized)
            payload["identity"] = identity
            with _HOME_ILLUST_LOCK:
                _home_illust_cache[identity] = (time.time(), payload)
            return _ok(**payload)
        pool = executors.pool("pixiv-api")
        f_ranking = pool.submit(_home_illust_ranking, client, bool(fresh))
        f_recommend = pool.submit(_home_illust_recommend, client, identity, bool(fresh))
        f_suggest = pool.submit(_home_illust_suggestion, client, False)
        ranking = f_ranking.result()
        recommend, personalized = f_recommend.result()
        suggestion = f_suggest.result()
        payload = _home_illust_payload(ranking, recommend, suggestion, personalized, identity)
        with _HOME_ILLUST_LOCK:
            _home_illust_cache[identity] = (time.time(), payload)
        return _ok(**payload)
    except Exception as exc:
        return _fail(exc)


def pixiv_home_manga():
    """探索页漫画主页数据：``/ajax/top/manga``（榜单/标签/分类/编辑推荐 + 缩略图映射）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        return _ok(**(_jsonable(client.top_manga(mode="all"))), source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_home_novel():
    """探索页小说主页数据：``/ajax/top/novel``（榜单/推荐/新作/标签/编辑推荐等）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        return _ok(**(_jsonable(client.top_novel(mode="all"))), source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_artist_info(uid):
    """画师主页资料：昵称/头像/横幅/签名/外链/关注数/会员标志/关注状态。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        profile = client.user_info(uid, full=1)
        return _ok(profile=_jsonable(profile))
    except Exception as exc:
        return _fail(exc)


def pixiv_artist_works(uid, category="illustmanga", tag="", offset=0, limit=48):
    """画师作品分页（illustmanga / illust / manga / novels；``tag`` 留空=全部；匿名可用）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        cat = str(category or "illustmanga").strip().lower()
        if cat == "illust":
            page = client.user_illusts_tag(uid, tag=tag, offset=offset, limit=limit)
        elif cat == "illustmanga":
            page = client.user_illustmanga_tag(uid, tag=tag, offset=offset, limit=limit)
        elif cat == "manga":
            page = client.user_manga_tag(uid, tag=tag, offset=offset, limit=limit)
        elif cat in ("novels", "novel"):
            page = client.user_novels_tag(uid, tag=tag, offset=offset, limit=limit)
        else:
            raise ValueError("不支持的画师作品分类：%s" % category)
        payload = _jsonable(page)
        payload["items"] = [_work_json(item) for item in page.items]
        payload["source"] = "pixiv"
        payload["category"] = cat
        extra = page.extra or {}
        payload["offset"] = int(extra.get("offset") or offset or 0)
        payload["limit"] = int(extra.get("limit") or limit or 48)
        payload["tag"] = str(extra.get("tag") or tag or "")
        return _ok(**payload)
    except Exception as exc:
        return _fail(exc)


def pixiv_artist_tags(uid):
    """画师标签云（标签 / 译名 / 假名 / 作品数）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        return _ok(tags=_jsonable(client.user_tags(uid)), source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_artist_latest(uid):
    """画师最新投稿（插画/漫画 + 小说，仅含详情完整的条目）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        latest = client.user_works_latest(uid)
        return _ok(
            illusts=[_work_json(item) for item in latest["illusts"]],
            novels=[_work_json(item) for item in latest["novels"]],
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


def pixiv_artist_profile_top(uid):
    """画师首屏作品（profile/top：插画 24 + 漫画 2 + 小说）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        top = client.user_profile_top(uid)
        return _ok(
            illusts=[_work_json(item) for item in top["illusts"]],
            manga=[_work_json(item) for item in top["manga"]],
            novels=[_work_json(item) for item in top["novels"]],
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


def pixiv_artist_all_ids(uid):
    """画师全部作品 ID（profile/all：插画/漫画/小说 + 书签数）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        return _ok(**(_jsonable(client.user_profile_all(uid))), source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_artist_batch(uid, ids, mode="illusts", work_category="illustManga"):
    """按 ID 批量取画师作品：``mode="illusts"``（user/{uid}/illusts）或 ``"profile"``（profile/illusts）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        id_list = _parse_id_list(ids)
        if str(mode or "illusts").strip().lower() == "profile":
            items = client.user_profile_illusts(uid, id_list, work_category=work_category)
        else:
            items = client.user_illusts_batch(uid, id_list)
        return _ok(items=[_work_json(item) for item in items], source="pixiv")
    except Exception as exc:
        return _fail(exc)


def pixiv_recommend(kind, work_id, limit=10):
    """详情页相关推荐：``kind="illust"``（插画/漫画相关）或 ``"novel"``（小说相关）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        k = str(kind or "illust").strip().lower()
        if k in ("illust", "artwork", "manga"):
            data = client.illust_recommend_init(work_id, limit=limit)
        elif k in ("novel", "novels"):
            data = client.novel_recommend_init(work_id, limit=limit)
        else:
            raise ValueError("不支持的推荐类型：%s" % kind)
        return _ok(
            items=[_work_json(item) for item in data["items"]],
            next_ids=list(data.get("next_ids") or []),
            details=_jsonable(data.get("details") or {}),
            kind=k,
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


def pixiv_recommend_batch(kind, ids):
    """批量取相关推荐（按 ``pixiv_recommend`` 返回的 ``next_ids`` 续批）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        id_list = _parse_id_list(ids)
        k = str(kind or "illust").strip().lower()
        if k in ("illust", "artwork", "manga"):
            items = client.illust_recommend_batch(id_list)
        elif k in ("novel", "novels"):
            items = client.novel_recommend_batch(id_list)
        else:
            raise ValueError("不支持的推荐类型：%s" % kind)
        return _ok(items=[_work_json(item) for item in items], kind=k, source="pixiv")
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 评论区（Task 3.14，只读；匿名可读，2026-12-27 官方 JS + 匿名实测，真实响应待真机校准）
# ---------------------------------------------------------------------------

def pixiv_comments(kind="illust", work_id="", offset=0, limit=5):
    """作品根评论：插画/漫画 ``/ajax/illusts/comments/roots``，小说 ``/ajax/novels/comments/roots``。

    返回 ``items``、``has_next``、``offset``（下一次请求的 offset = 本次 offset + 原始条数）。
    """
    try:
        client = _provider("pixiv").client(config.load_conf())
        wid = str(work_id or "").strip()
        if not wid:
            raise ValueError("作品 ID 为空")
        k = "novel" if str(kind or "").strip().lower() in ("novel", "novels") else "illust"
        start = max(0, int(offset or 0))
        size = max(1, int(limit or 5))
        result = client.comments_roots(k, wid, offset=start, limit=size)
        return _ok(
            kind=k,
            id=wid,
            items=result["items"],
            has_next=bool(result["has_next"]),
            offset=start + int(result["raw_count"]),
            limit=size,
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


def pixiv_comment_replies(kind="illust", comment_id="", page=1):
    """评论回复：``/ajax/illusts|novels/comments/replies``，``page`` 从 1 起。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        cid = str(comment_id or "").strip()
        if not cid:
            raise ValueError("评论 ID 为空")
        k = "novel" if str(kind or "").strip().lower() in ("novel", "novels") else "illust"
        current = max(1, int(page or 1))
        result = client.comments_replies(k, cid, page=current)
        return _ok(
            kind=k,
            comment_id=cid,
            items=result["items"],
            has_next=bool(result["has_next"]),
            page=current,
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 设置页：配置导入导出 / 清缓存 / 启动自动签到（第 4 步切片 4b）
# ---------------------------------------------------------------------------

def export_config_text():
    """把当前配置序列化成 YAML 文本（供安卓端写进 SAF 选定的文件）。

    安卓端拿到的是 ``content://`` URI，Python 打不开，所以由 Kotlin 负责读写文件、
    这里只产出 / 消费文本；桌面端仍可直接用 ``core.config.export_conf``。
    """
    try:
        from core import config as config_mod
        tmp = os.path.join(config_mod.config_dir(), "export.tmp.yml")
        try:
            config_mod.export_conf(config_mod.load_conf(), tmp)
            with open(tmp, "r", encoding="utf-8") as f:
                return _ok(text=f.read())
        finally:
            _remove_quietly(tmp)
    except Exception as exc:
        return _fail(exc)


def import_config_text(text):
    """从 YAML 文本导入配置并覆盖 conf.yml。

    只影响配置本身 —— 不改登录态、不动下载队列，与桌面版一致。
    """
    global _language
    try:
        from core import config as config_mod
        if not (text or "").strip():
            raise ValueError("导入内容为空")
        tmp = os.path.join(config_mod.config_dir(), "import.tmp.yml")
        try:
            with open(tmp, "w", encoding="utf-8") as f:
                f.write(text)
            imported = config_mod.read_conf_file(tmp)
        finally:
            _remove_quietly(tmp)
        config_mod.save_conf(imported)
        _language = None            # 语言可能变了，让日志文案重新取
        return _ok(config=config_mod.load_conf())
    except Exception as exc:
        return _fail(exc)


def clear_cache():
    """清掉运行期与磁盘缓存的所有层（设置页「清除缓存」入口）。

    覆盖：检索 / 榜单库页缓存、详情预览、章节标题、在线章节列表、动图缓存、
    API JSON 磁盘缓存（64MB）与内容/页磁盘缓存（1GB，含 R18 子目录）。
    不影响登录状态、配置与下载任务；Kotlin 侧的封面 / 头像 / 页面缓存由界面自己清。
    """
    try:
        _search_cache.clear()
        _ranking_cache.clear()
        _preview_cache.clear()
        _chapter_title_cache.clear()
        try:
            from core.online_reader import clear_rows_cache
            clear_rows_cache()
        except Exception:
            pass
        try:
            from core.providers.pixiv import reader as pixiv_reader
            pixiv_reader.ugoira_clear_cache()
        except Exception:
            pass
        try:
            from core import disk_cache
            disk_cache.api_cache().clear()
            disk_cache.content_cache().clear()
        except Exception:
            pass
        with _SELF_HOME_LOCK:
            _self_home_cache.clear()
            _self_home_inflight.clear()
        with _HOME_ILLUST_LOCK:
            _home_illust_cache.clear()
            _home_illust_refreshing.clear()
        return _ok()
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 热更补丁（清单检查 / 资源版本）
#
# 补丁的清单拉取、下载、sha256 校验与本地安装全部在 Python 侧完成（见 core.hotfix），
# 界面只负责「要不要提示用户重启」。任何失败都**静默**，不影响原有「已是最新版本」提示。
# ---------------------------------------------------------------------------

def hotfix_check():
    """拉补丁清单并在命中时下载安装；无命中 / 网络失败 / 403 / JSON 非法 / 校验失败都静默。"""
    try:
        from core import hotfix
        return _ok(**hotfix.check_for_update())
    except Exception:
        return _ok(found=False)


def hotfix_res_version():
    """当前资源版本（整数；无补丁为基线），供设置页「关于」展示。"""
    try:
        from core import hotfix
        return _ok(res_version=hotfix.res_version())
    except Exception:
        return _ok(res_version=constants.RES_VERSION_BASE)


def auto_checkin():
    """启动时的自动签到：设置里开了「自动登录并签到」且本机已登录时才做。

    今天已签到、未登录、请求失败都**静默**（回 `signed=False`），只有真正签到成功
    才 `signed=True`。安卓端不弹对话框 —— 启动瞬间没有界面上下文，硬弹一个反而突兀；
    用户可在账号页点「签到」看到「今天已经签到过了」。
    """
    try:
        if not bool((config.load_conf().get("app") or {}).get("auto_login")):
            return _ok(signed=False)
        from core import checkin
        result = checkin.check_in(config.load_conf())
        if result.get("code") != checkin.CODE_SUCCESS:
            return _ok(signed=False)
        _logger.info("自动签到成功（%s）", result.get("msg") or "")
        return _ok(signed=True, result=result)
    except Exception:
        return _ok(signed=False)


# ---------------------------------------------------------------------------
# 本子 ID 搜索（下载页「搜索 ID」）
# ---------------------------------------------------------------------------

_PIXIV_PREFIX_RE = re.compile(r"^pixiv\s*[:：]\s*(\d+)$", re.IGNORECASE)
_PIXIV_ARTWORK_URL_RE = re.compile(r"pixiv\.net/(?:[a-z]{2}/)?artworks/(\d+)", re.IGNORECASE)
_PIXIV_NOVEL_URL_RE = re.compile(r"pixiv\.net/(?:[a-z]{2}/)?novel/show\.php\?(?:[^#]*&)?id=(\d+)", re.IGNORECASE)


def _parse_pixiv_ref(text):
    """解析 Pixiv 输入引用：``pixiv:ID`` / 作品 URL / 小说 URL → ``(media, id)``。

    ``media`` 为 ``"illust"`` / ``"novel"`` 或 ``None``（未指定，按插画优先再回退小说）。
    纯数字不在这里处理（由调用方按当前 source 决定）。
    """
    value = str(text or "").strip()
    if not value:
        return None
    match = _PIXIV_PREFIX_RE.match(value)
    if match:
        return None, match.group(1)
    match = _PIXIV_NOVEL_URL_RE.search(value)
    if match:
        return "novel", match.group(1)
    match = _PIXIV_ARTWORK_URL_RE.search(value)
    if match:
        return "illust", match.group(1)
    return None


def album_search(album_id, source="jm"):
    """按 ID 取本子详情：返回名称、页数、章节数、标签、官网链接与封面 URL。

    **封面只回传 URL**（由 Kotlin 原生取图），与探索页保持一致。``source`` 缺省 ``jm``。
    ``album_id`` 支持 Pixiv 引用：``pixiv:ID``、``https://www.pixiv.net/artworks/ID``、
    ``https://www.pixiv.net/novel/show.php?id=ID``（带这些前缀/链接时自动按 Pixiv 解析）。
    """
    try:
        query = str(album_id or "").strip()
        if not query:
            raise ValueError("请先输入本子 ID")
        source_key = str(source or "jm").strip().lower() or "jm"
        media = None
        aid = query
        pixiv_ref = None
        if source_key == "pixiv":
            pixiv_ref = _parse_pixiv_ref(query) if not query.isdigit() else (None, query)
            if pixiv_ref is None:
                aid = query
            else:
                media, aid = pixiv_ref
        elif "pixiv" in query.lower():
            pixiv_ref = _parse_pixiv_ref(query)
            if pixiv_ref is not None:
                source_key = "pixiv"
                media, aid = pixiv_ref
        provider = _provider(source_key)
        if str(getattr(provider, "source", "") or "jm") == "pixiv":
            detail = provider.detail(aid, media=media)
        else:
            detail = provider.detail(aid)
        tag_names = [tag.name for tag in detail.tags]
        result = {
            "id": str(detail.id),
            "name": detail.title,
            "pages": int(detail.pages or 0),
            "chapters": int(detail.chapters or 0),
            "tags": _tags_text(tag_names, limit=10),
            "url": detail.url,
            "cover_url": detail.cover_url,
        }
        if str(detail.source or "jm") != "jm":
            extra = detail.extra or {}
            result.update({
                "source": detail.source,
                "kind": detail.kind,
                "media_type": extra.get("media_type") or ("text" if detail.kind == "novel" else "images"),
                "illust_type": detail.illust_type,
                "is_animated": detail.illust_type == 2,
                "is_r18": bool(detail.is_r18),
                "reading_time": int(detail.reading_time or 0),
                "text_count": int(detail.text_count or 0),
                "downloadable": bool((detail.capabilities or {}).get("download", True)),
            })
        _logger.info(_t("log_search_result", text="%s %s" % (result["id"], result["name"])))
        return _ok(**result)
    except Exception as exc:
        return _fail(exc)


def _extract_tags(detail):
    """把本子的标签拼成一行短文本（最多 10 个）。"""
    try:
        return _tags_text(getattr(detail, "tags", None), limit=10)
    except Exception:
        return ""


def _tags_text(tags, limit=None):
    """把标签（列表或 ``{分组: [标签]}`` 字典）拼成一行文本。"""
    if isinstance(tags, dict):
        flat = []
        for value in tags.values():
            flat.extend(value if isinstance(value, list) else [value])
        tags = flat
    items = list(tags or [])
    if limit is not None and len(items) > limit:
        return ", ".join(str(item) for item in items[:limit]) + " ..."
    return ", ".join(str(item) for item in items)


def _str_list(value):
    """把标签 / 作者 / 角色统一成去重的字符串列表（兼容 ``{分组: [值]}`` 字典）。"""
    if isinstance(value, dict):
        flat = []
        for item in value.values():
            flat.extend(item if isinstance(item, list) else [item])
        value = flat
    out = []
    for item in (value or []):
        text = str(item or "").strip()
        if text and text not in out:
            out.append(text)
    return out


# ---------------------------------------------------------------------------
# 本子详情页
# ---------------------------------------------------------------------------

# 预览图缓存：按本子 ID 留最近几本的几页（字节留在 Python 内存里，逐页 base64 回传，
# 避免一次调用把几 MB 塞进同一个 JSON）。留 3 本是「切回上一本不用重下预览」与
# 「不常驻太多字节」之间的折中；真正的长期缓存由 Kotlin 侧的页面缓存承担。
_PREVIEW_CACHE_MAX = 3
_preview_cache = {}


def _cache_preview(cache_key, pages):
    """把一本本子的预览放进缓存（最近使用排最后），超出上限时丢掉最久没用的那本。"""
    _preview_cache.pop(cache_key, None)
    _preview_cache[cache_key] = pages
    while len(_preview_cache) > _PREVIEW_CACHE_MAX:
        _preview_cache.pop(next(iter(_preview_cache)))


def _preview_key(source, album_id):
    """预览缓存键：禁漫保持旧键（仅本子 ID），其它源加前缀避免与禁漫 ID 撞车。"""
    return album_id if str(source or "jm") == "jm" else "%s:%s" % (source, album_id)


def album_detail(album_id, source="jm"):
    """本子详情：标题 / 作者 / 标签 / 角色 / 点赞数 / 观看数 / 页数 / 章节数 / 收藏与点赞状态 + 链接。

    标签、作者、角色都回**字符串列表**（供界面渲染成可点击的圆角标签并跳转对应检索）；
    另外保留 ``author``（拼成一行的作者名）与 ``tags``（拼成一行的标签）以兼容旧调用方。
    **封面只回传 URL**（由 Kotlin 原生取图），与探索页、下载页的「搜索 ID」一致。
    ``source`` 缺省 ``jm``。
    """
    try:
        aid = str(album_id or "").strip()
        if not aid:
            raise ValueError("本子 ID 为空")
        provider = _provider(source)
        detail = provider.detail(aid)
        tags = _str_list([tag.name for tag in detail.tags])
        authors = _str_list(detail.author_list)
        actors = _str_list(detail.actor_list)
        cached = _chapter_title_cache.get(str(detail.id)) or {}
        chapter_list = [
            {
                "index": row["index"],
                "photo_id": row["photo_id"],
                "title": row.get("title") or cached.get(row["photo_id"], ""),
            }
            for row in (detail.chapter_list or [])
        ]
        result = dict(
            id=str(detail.id),
            title=detail.title or "",
            author=", ".join(authors),
            tags=", ".join(tags),
            tag_list=tags,
            author_list=authors,
            actor_list=actors,
            likes=detail.extra.get("likes_text", _count_text(detail.likes)),
            views=detail.extra.get("views_text", _count_text(detail.views)),
            liked=bool(detail.liked),
            comment_count=int(detail.comments or 0),
            pages=int(detail.pages or 0),
            chapters=int(detail.chapters or 0),
            chapter_list=chapter_list,
            favorited=bool(detail.favorited),
            cover_url=detail.cover_url,
            url=detail.url,
        )
        if str(detail.source or "jm") != "jm":
            result.update(_detail_extra_json(detail))
        return _ok(**result)
    except Exception as exc:
        return _fail(exc)


def _detail_extra_json(detail):
    """非禁漫详情附加字段：统一输出（kind / mediaType / 阅读时长 / 字数 / 能力标志 等）。"""
    extra = detail.extra or {}
    media_type = extra.get("media_type") or ("text" if detail.kind == "novel" else "images")
    return {
        "source": detail.source,
        "kind": detail.kind,
        "media_type": media_type,
        "author_id": detail.author_id or "",
        "author_url": detail.author_url or "",
        "author_image": str(extra.get("author_image") or ""),
        "description": detail.description or "",
        "tags_detail": [tag.to_dict() for tag in (detail.tags or [])],
        "bookmarks": int(detail.bookmarks or 0),
        "likes_count": int(detail.likes or 0),
        "views_count": int(detail.views or 0),
        "illust_type": detail.illust_type,
        "is_animated": detail.illust_type == 2,
        "is_r18": bool(detail.is_r18),
        "created_at": detail.created_at or "",
        "reading_time": int(detail.reading_time or 0),
        "text_count": int(detail.text_count or 0),
        "word_count": int(detail.word_count or 0),
        "is_login_only": bool(extra.get("is_login_only")),
        "series_nav": extra.get("series_nav"),
        "bookmark_id": str(extra.get("bookmark_id") or ""),
        "capabilities": dict(detail.capabilities or {}),
        "urls": extra.get("urls"),
    }


def novel_detail(album_id, source="pixiv"):
    """小说详情与正文（含段落块与内嵌图清单）：Pixiv 专用，禁漫不支持。

    返回 ``content``（原文）、``blocks``（换行/``<br />``/``[pixivimage:ID]`` 解析后的
    渲染块）、``embedded_images`` 与字数/阅读时长/分级/登录门控标志。
    """
    try:
        aid = str(album_id or "").strip()
        if not aid:
            raise ValueError("小说 ID 为空")
        provider = _provider(source or "pixiv")
        nd = provider.novel_detail(aid)
        tags = _str_list([tag.name for tag in (nd.tags or [])])
        result = {
            "id": str(nd.id),
            "title": nd.title or "",
            "author": nd.author or "",
            "author_id": nd.author_id or "",
            "author_url": ("https://www.pixiv.net/users/%s" % nd.author_id) if nd.author_id else "",
            "author_image": str((nd.extra or {}).get("author_image") or ""),
            "url": "https://www.pixiv.net/novel/show.php?id=%s" % nd.id,
            "content": nd.content or "",
            "blocks": list(nd.text_blocks or []),
            "embedded_images": dict(nd.embedded_images or {}),
            "word_count": int(nd.word_count or 0),
            "character_count": int(nd.character_count or 0),
            "text_count": int(nd.text_count or 0),
            "reading_time": int(nd.reading_time or 0),
            "pages": int(nd.pages or 0),
            "cover_url": nd.cover_url or "",
            "description": nd.description or "",
            "tags": tags,
            "tag_list": tags,
            "tags_detail": [tag.to_dict() for tag in (nd.tags or [])],
            "is_r18": bool(nd.is_r18),
            "is_login_only": bool(nd.is_login_only),
            "created_at": nd.created_at or "",
            "source": nd.source or source or "pixiv",
            "kind": "novel",
            "media_type": "text",
            "extra": dict(nd.extra or {}),
        }
        return _ok(**result)
    except Exception as exc:
        return _fail(exc)


def _chapter_rows(album, selected=()):
    """本子的章节列表 ``[(章节 ID, 章节序号, 标题), ...]``（可按选中的 ID 过滤）。

    **不联网**：章节列表本来就在本子详情里（jmcomic 的 ``episode_list``）。
    """
    if album is None:
        return []
    wanted = {str(item) for item in (selected or [])}
    rows = []
    try:
        total = len(album)
    except Exception:
        total = 0
    for index in range(total):
        try:
            photo = album.getindex(index)
        except Exception:
            continue
        photo_id = str(getattr(photo, "photo_id", "") or "")
        if not photo_id or (wanted and photo_id not in wanted):
            continue
        rows.append((photo_id, int(getattr(photo, "album_index", 0) or (index + 1)),
                     str(getattr(photo, "name", "") or "")))
    return rows


def _chapter_list(album):
    """章节列表（界面选章弹窗用）：序号 / 章节 ID / 标题。

    标题优先用 :func:`album_chapter_titles` 并发取回并缓存的那一份（站点对本子的
    章节列表常常只给序号，真正的章节名要查一次章节详情才有）。
    """
    cached = _chapter_title_cache.get(str(getattr(album, "album_id", ""))) or {}
    return [{"index": index, "photo_id": photo_id,
             "title": title or cached.get(photo_id, "")}
            for photo_id, index, title in _chapter_rows(album)]


# 章节标题缓存：album_id -> {photo_id: title}（最近几本，避免无上限增长）
_chapter_title_cache = {}
_CHAPTER_TITLE_MAX = 6


def _cache_chapter_titles(album_id, titles):
    cache = _chapter_title_cache.setdefault(str(album_id), {})
    cache.update(titles or {})
    while len(_chapter_title_cache) > _CHAPTER_TITLE_MAX:
        _chapter_title_cache.pop(next(iter(_chapter_title_cache)))


def album_chapter_titles(album_id):
    """并发取本子各章的**真实标题**，返回 ``{章节ID: 标题}``。

    站点对本子的章节列表常常只给序号（真正的章节名要逐章查一次章节详情才有），
    详情页因此先显示「#序号」。界面在进入详情页时后台调一次，把标题补上 ——
    并发取（见 ``core.downloader.fetch_chapter_infos``，结果按章节 ID 缓存），
    几十章也只等最慢那一章。

    顺带把**完整章节列表**（标题 / 起始页 / 页数）写进 :mod:`core.online_reader` 的共享
    缓存：之后在阅读器里点「章节」或「下载本子」直接命中，**不再重新联网**
    （用户反馈的「进过详情页，阅读器里还要重新加载章节列表」）。
    只有全部章节都拿到页数时才写缓存，避免起始页算错。取不到的章节跳过。
    """
    try:
        from core import downloader as downloader_mod
        from core import online_reader
        aid = str(album_id or "").strip()
        if not aid:
            raise ValueError("本子 ID 为空")
        album = _search_client_instance().get_album_detail(aid)
        rows = _chapter_rows(album)
        infos = downloader_mod.fetch_chapter_infos([row[0] for row in rows])
        titles = {photo_id: str(info.get("title") or "")
                  for photo_id, info in infos.items()}
        titles = {photo_id: title for photo_id, title in titles.items() if title}
        _cache_chapter_titles(aid, titles)
        if rows and all(row[0] in infos and infos[row[0]].get("pages") for row in rows):
            full = []
            offset = 0
            for photo_id, index, name in rows:
                pages = int(infos[photo_id].get("pages") or 0)
                full.append({
                    "title": titles.get(photo_id) or name,
                    "start": offset,
                    "pages": pages,
                    "photo_id": photo_id,
                    "index": index,
                })
                offset += pages
            online_reader.cache_rows(aid, full)
        return _ok(titles=titles)
    except Exception as exc:
        return _fail(exc)


def _resp_data(resp):
    """把一次 ``req_api`` 的响应体读成 dict（非 JSON / 解析失败时回空 dict）。"""
    try:
        data = resp.model_data
    except Exception:
        return {}
    return data if isinstance(data, dict) else {}


def album_like(album_id):
    """本子点赞 / 取消点赞。

    站点没有公开的「取消赞」文档，移动端接口也没有封装；这里调站点 ``/like`` 路由
    （Toggle 语义），随后**重新拉一次详情**，以服务端的 ``liked`` 为准回传，
    避免界面自己猜测状态。未登录时服务端通常不会改变状态，界面据回传值如实显示。
    """
    try:
        aid = str(album_id or "").strip()
        if not aid:
            raise ValueError("本子 ID 为空")
        client = _search_client_instance()
        resp = client.req_api("/like", get=False, require_success=False,
                              data={"id": aid})
        data = _resp_data(resp)
        status = str((data or {}).get("status") or "").strip().lower()
        accepted = status in ("success", "ok", "true", "1")
        album = client.get_album_detail(aid)
        return _ok(liked=bool(getattr(album, "liked", False)),
                   likes=_count_text(album.likes),
                   accepted=accepted,
                   msg=str((data or {}).get("msg") or ""))
    except Exception as exc:
        return _fail(exc)


def album_comments(album_id, page=1):
    """本子评论一页（只读）：主评论 + 每条的回复，均按层级拍平回传。"""
    try:
        aid = str(album_id or "").strip()
        if not aid:
            raise ValueError("本子 ID 为空")
        page_obj = _search_client_instance().album_pagination(aid, page=max(1, int(page)))
        items = [_comment_json(comment) for comment in page_obj]
        return _ok(
            items=items,
            total=int(getattr(page_obj, "total", 0) or 0),
            comment_count=int(getattr(page_obj, "comment_count", 0) or 0),
            page=int(page),
        )
    except Exception as exc:
        return _fail(exc)


def _comment_json(comment):
    """一条评论转成界面字段（回复递归展开）。"""
    replies = []
    for reply in (getattr(comment, "replies", None) or []):
        try:
            replies.append(_comment_json(reply))
        except Exception:
            continue
    return {
        "id": str(getattr(comment, "comment_id", "") or ""),
        "user": str(getattr(comment, "nickname", "")
                    or getattr(comment, "username", "") or ""),
        "content": str(getattr(comment, "content", "") or ""),
        "spoiler": bool(getattr(comment, "is_spoiler", False)),
        "likes": int(getattr(comment, "likes", 0) or 0),
        "created": str(getattr(comment, "created_at", "") or ""),
        "replies": replies,
    }


def _clean_message(exc):
    """把异常 / 服务端原文清成一行可读提示（去掉 HTML 标签、类名前缀与多余空白）。

    站点拒绝评论时回的是 ``{"status":"0","msg":"<div class=\\"alert ...\\">…</div>"}``，
    直接丢给界面就是一大串 HTML；这里统一清一下，界面只显示人话。
    """
    text = str(exc or "").strip()
    text = re.sub(r"<[^>]+>", " ", text)
    text = re.sub(r"\s+", " ", text).strip()
    # 异常文本常带「JmcomicException: 」这类类名前缀，去掉更好读
    head, sep, tail = text.partition(":")
    if sep and head.endswith("Exception") and tail.strip():
        text = tail.strip()
    return text or "未知错误"


def album_comment_post(album_id, content, spoiler=False):
    """发表评论（需登录）。

    评论发布只有**网页端**实现支持：移动端 API 客户端（``JmApiClient``）的
    ``album_comment`` 会直接抛 ``NotImplementedError``，之前直连 ``/comment``
    路由的做法在 API 域名上并不存在（实测 API 域名对 ``/ajax/*`` 一律回
    ``Not legal.ajax``），服务端只会回一个解析不了的响应，于是界面得到
    「发布评论失败：HTTP」这种看不出原因的错误。

    这里改用网页端（HTML）登录客户端调 ``album_comment``（内部 POST
    ``/ajax/album_comment``，参数 ``video_id / comment / originator / status``），
    成功与否由响应里的 ``err`` 字段判定；失败时把服务端的原文提示带出来。

    【重要】网页端域名不能用 jmcomic 默认的「永久网域解析」结果：实测它解析出的
    域名在 requests 后端下会连接重置，整条请求会一直卡住（界面表现为按钮一直灰着、
    既不成功也不报错）。域名探测与超时见 :func:`core.downloader._login_new_web_client`
    与 ``REQUEST_TIMEOUT``。
    """
    try:
        from core import account as account_store
        from core import downloader as downloader_mod
        aid = str(album_id or "").strip()
        text = str(content or "").strip()
        if not aid:
            raise ValueError("本子 ID 为空")
        if not text:
            raise ValueError("评论内容不能为空")
        if not account_store.is_logged_in():
            return _ok(success=False, msg="请先登录后再发表评论")
        client = downloader_mod.web_login_client(config.load_conf())
        client.album_comment(aid, text, originator="", status="true" if spoiler else "false")
        return _ok(success=True, msg="")
    except Exception as exc:
        return _ok(success=False, msg=_clean_message(exc))


def comment_warmup():
    """预热「网页端」评论会话：解析可达的网页域名并完成登录握手。

    评论只有网页端实现支持，首次要现拉网页域名再登录（实测数秒）。界面在进入本子详情页
    时后台调一次，用户真点「发表评论」就几乎即时返回，不会再出现「按钮灰很久」。
    未登录 / 网络不通都**静默**（回 ``warmed=False``），不影响任何界面状态。
    """
    try:
        from core import account as account_store
        from core import downloader as downloader_mod
        if not account_store.is_logged_in():
            return _ok(warmed=False)
        downloader_mod.web_login_client(config.load_conf())
        return _ok(warmed=True)
    except Exception:
        return _ok(warmed=False)


def album_preview(album_id, source="jm"):
    """取本子第一话的预览元数据（每页尺寸）。

    禁漫（旧口径）：前几页图片字节缓存在 Python 内存里，由 :func:`album_preview_page` 逐页取回。
    Pixiv（2026-12-27 #7 逐页流式）：本接口只返回**全部页**的宽高（不下载图），
    :func:`album_preview_page` 按页按需取原图并落内容磁盘缓存；首屏优先、其余由界面后台预取。
    ``source`` 缺省 ``jm``。
    """
    try:
        aid = str(album_id or "").strip()
        if not aid:
            raise ValueError("本子 ID 为空")
        provider = _provider(source)
        if str(source or "").strip().lower() == "pixiv":
            metas = provider.preview_metas(aid, conf=config.load_conf())
            _cache_preview(_preview_key(source, aid), {
                "lazy": True, "source": "pixiv", "id": aid, "metas": metas,
            })
            return _ok(pages=[
                {"width": int(meta.get("width") or 0), "height": int(meta.get("height") or 0)}
                for meta in metas
            ])
        pages = provider.preview_pages(aid, conf=config.load_conf())
        _cache_preview(_preview_key(source, aid), pages)
        return _ok(pages=[
            {"width": int(page["size"][0]), "height": int(page["size"][1])}
            for page in pages
        ])
    except Exception as exc:
        return _fail(exc)


def album_preview_page(album_id, index, source="jm", r18=False):
    """回传第 index 页预览图的 base64 与尺寸（逐页取，调用方负责解码）。``source`` 缺省 ``jm``。

    Pixiv 为逐页懒取：命中内容磁盘缓存直接返回，否则按需下载原图并落盘（``r18`` 指定落 R18 子目录）；
    禁漫沿用内存预览缓存。
    """
    try:
        aid = str(album_id or "").strip()
        key = _preview_key(source, aid)
        entry = _preview_cache.get(key)
        pages = entry
        if isinstance(entry, dict) and entry.get("lazy"):
            metas = entry.get("metas") or []
            provider = _provider(source)
            data = provider.preview_page_bytes(
                aid, int(index), conf=config.load_conf(), r18=bool(r18))
            meta = metas[int(index)] if 0 <= int(index) < len(metas) else {}
            return _ok(
                data=base64.b64encode(data).decode("ascii"),
                width=int(meta.get("width") or 0),
                height=int(meta.get("height") or 0),
            )
        if str(source or "").strip().lower() == "pixiv" and not pages:
            # 进程重启或预览描述被淘汰后仍可按需取 Pixiv 单页（尺寸以界面已缓存的元数据为准）
            provider = _provider(source)
            data = provider.preview_page_bytes(
                aid, int(index), conf=config.load_conf(), r18=bool(r18))
            return _ok(data=base64.b64encode(data).decode("ascii"), width=0, height=0)
        if not pages:
            raise ValueError("预览尚未加载")
        # 读一次就当成「最近使用」：把它挪到末尾，淘汰时不会先丢它
        _cache_preview(key, pages)
        page = pages[int(index)]
        return _ok(
            data=base64.b64encode(page["data"]).decode("ascii"),
            width=int(page["size"][0]),
            height=int(page["size"][1]),
        )
    except Exception as exc:
        return _fail(exc)


def favorite_folders():
    """当前登录账号的收藏夹列表（不含「全部」——那一项由界面自己补，便于本地化）。"""
    try:
        from core import favorite
        folders = favorite.fetch_folders(config.load_conf())
        return _ok(folders=[{"id": str(fid), "name": name} for fid, name in folders])
    except Exception as exc:
        return _fail(exc)


def favorite_add(album_id, folder_id="0"):
    """把本子加入收藏夹；``folder_id`` 为 "0" 表示默认收藏夹。"""
    try:
        from core import favorite
        favorite.add_to_folder(config.load_conf(), str(album_id), str(folder_id or "0"))
        return _ok()
    except Exception as exc:
        return _fail(exc)


def favorite_remove(album_id):
    """取消收藏本子。"""
    try:
        from core import favorite
        favorite.remove_from_favorites(config.load_conf(), str(album_id))
        return _ok()
    except Exception as exc:
        return _fail(exc)


def _count_text(value):
    """把观看数 / 点赞数格式化成 "200,000" 这样的纯数字文本（与桌面版一致）。"""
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


# ---------------------------------------------------------------------------
# 账号（登录 / 切换 / 退出 / 账号状态 / 签到）
#
# 账号记录由 core.account 加密保存在 config/ 目录（account.dat），磁盘上不出现明文；
# 运行时凭据只留在内存里，供下载 / 收藏 / 签到使用。安卓端与桌面版的唯一差别是
# 机器因子改成了本机随机 ID（见 core/account.py 的改造说明）。
# ---------------------------------------------------------------------------

# 账号状态字段：登录响应里就有，登录时一并加密保存
_PROFILE_KEYS = ("level", "level_name", "exp", "next_level_exp", "exp_percent",
                 "favorites", "favorites_max", "coin")


def _avatar_url(photo, uid=""):
    """把头像字段规范成完整地址（域名用 jmcomic 运行时维护的那一组）。

    接口返回的头像只是文件名，挂在移动端域名的 ``/media/users/`` 下
    （网页域名 18comic.hk 上取不到）。
    """
    import jmcomic
    photo = (photo or "").strip()
    if photo.startswith(("http://", "https://")):
        return photo
    if not photo and uid:
        photo = "%s.jpg" % uid
    domains = jmcomic.JmModuleConfig.DOMAIN_API_LIST or []
    if not photo or not domains:
        return ""
    domain = str(domains[0]).rstrip("/")
    if not domain.startswith(("http://", "https://")):
        domain = "https://" + domain
    return "%s/media/users/%s" % (domain, photo)


def _account_record(username, password, profile, previous=None):
    """把登录响应的账号信息整理成待加密保存的记录（字段与桌面版一致）。"""
    if not isinstance(profile, dict):
        profile = {}
    prev = previous or {}
    uid = str(profile.get("uid") or prev.get("uid") or "")
    record = dict(prev)
    record.update({
        "username": username,
        "password": password,
        "uid": uid,
        "nickname": (profile.get("fname") or profile.get("nickname")
                     or profile.get("username") or username),
        "avatar_url": _avatar_url(profile.get("photo"), uid),
        "level": profile.get("level"),
        "level_name": profile.get("level_name"),
        "exp": profile.get("exp"),
        "next_level_exp": profile.get("nextLevelExp"),
        "exp_percent": profile.get("expPercent"),
        "favorites": profile.get("album_favorites"),
        "favorites_max": profile.get("album_favorites_max"),
        "coin": profile.get("coin"),
    })
    return record


def _public_account(record):
    """回给界面的账号资料（不含密码）。"""
    record = record or {}
    return {
        "username": record.get("username") or "",
        "nickname": record.get("nickname") or record.get("username") or "",
        "uid": str(record.get("uid") or ""),
        "avatar_url": record.get("avatar_url") or "",
        "level": record.get("level"),
        "level_name": record.get("level_name") or "",
        "exp": record.get("exp"),
        "next_level_exp": record.get("next_level_exp"),
        "exp_percent": record.get("exp_percent"),
        "favorites": record.get("favorites"),
        "favorites_max": record.get("favorites_max"),
        "coin": record.get("coin"),
    }


def _restore_account():
    """启动时把已保存账号的凭据装进内存，供下载 / 收藏 / 签到使用。

    没有这一步，重启后「记住的登录态」只在界面上显示，实际请求会被当成游客。
    """
    try:
        from core import account as account_store
        record = account_store.load_account()
        if record:
            account_store.set_credentials(record.get("username"), record.get("password"))
    except Exception:
        pass


def account_state():
    """账号页初始状态：是否已登录 + 账号资料（不含密码）+ 已保存账号的用户名列表。"""
    try:
        from core import account as account_store
        record = account_store.load_account()
        usernames = [
            (item.get("username") or "").strip()
            for item in account_store.load_accounts()
        ]
        return _ok(
            logged_in=bool(record),
            profile=_public_account(record) if record else None,
            accounts=[name for name in usernames if name],
        )
    except Exception as exc:
        return _fail(exc)


def account_login(username, password):
    """用**全新会话**登录并加密保存账号；返回账号资料。

    必须新建会话：复用旧客户端的 cookies 会被服务端当成「已登录」，
    直接返回上一个账号的信息（换账号时会串号）。
    """
    try:
        from core import account as account_store
        from core.downloader import fresh_login_client, reset_session_client
        username = str(username or "").strip()
        password = password or ""
        if not username or not password:
            raise ValueError("请输入账号和密码")
        reset_session_client()
        client = fresh_login_client(config.load_conf())
        resp = client.login(username, password)
        record = _account_record(username, password, getattr(resp, "res_data", None))
        account_store.save_account(record)
        return _ok(profile=_public_account(record))
    except Exception as exc:
        return _fail(exc)


def account_switch(username):
    """用已保存的凭据登录指定账号（切换账号）。"""
    try:
        from core import account as account_store
        record = account_store.get_account(str(username or ""))
        if not record:
            raise ValueError("未找到账号：%s" % username)
        return account_login(record.get("username"), record.get("password") or "")
    except Exception as exc:
        return _fail(exc)


def account_remove(username):
    """清除指定的已保存账号；一并告知它是不是当前账号（是的话界面要退出登录）。"""
    try:
        from core import account as account_store
        from core.downloader import reset_session_client
        username = str(username or "").strip()
        record = account_store.get_account(username)
        if record is None:
            return _ok(removed=False, was_current=False)
        was_current = bool(record.get("current"))
        account_store.remove_account(username)
        if was_current:
            reset_session_client()
        return _ok(removed=True, was_current=was_current)
    except Exception as exc:
        return _fail(exc)


def account_logout():
    """退出当前账号：只删当前账号的凭证，其它已保存账号原样保留。"""
    try:
        from core import account as account_store
        from core.downloader import reset_session_client
        account_store.remove_current_account()
        reset_session_client()
        return _ok()
    except Exception as exc:
        return _fail(exc)


def account_clear_all():
    """清除全部登录：删掉所有凭证并回到登录界面。"""
    try:
        from core import account as account_store
        from core.downloader import reset_session_client
        account_store.clear_all_accounts()
        reset_session_client()
        return _ok()
    except Exception as exc:
        return _fail(exc)


def account_refresh_profile():
    """重新登录一次取最新账号状态（等级 / 经验 / 收藏数 / J 币）。

    签到会改变 J 币与经验，签到成功后用它刷新；旧记录缺字段时也用它在启动后补一次。
    """
    try:
        from core import account as account_store
        from core.downloader import fresh_login_client
        username, password = account_store.get_credentials()
        if not (username and password):
            raise ValueError("未登录")
        resp = fresh_login_client(config.load_conf()).login(username, password)
        previous = account_store.get_account(username) or {}
        record = _account_record(username, password,
                                 getattr(resp, "res_data", None), previous=previous)
        account_store.save_account(record)
        return _ok(profile=_public_account(record))
    except Exception as exc:
        return _fail(exc)


def account_checkin():
    """执行每日签到，返回签到结果（含当月 / 连续天数与当天奖励）。"""
    try:
        from core import checkin
        return _ok(result=checkin.check_in(config.load_conf()))
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 收藏（账号页预览 + 收藏列表页）
# ---------------------------------------------------------------------------

def _item_json(item):
    """搜索 / 收藏条目：封面只回 URL，由 Kotlin 原生取图。

    禁漫输出保持旧结构（id/name/author/cover_url）；其它来源附带
    ``source/kind/author_id/...`` 等卡片字段（见 :func:`_work_json`）。
    ``r18`` 一律以 bool 输出（缺字段按 False），供 Pixiv 安全模式过滤。
    """
    from core.downloader import cover_url
    source = str(item.get("source") or "jm")
    album_id = str(item.get("id") or "")
    if source == "jm":
        try:
            cover = cover_url(album_id)
        except Exception:
            cover = ""
        return {
            "id": album_id,
            "name": item.get("name") or "",
            "author": item.get("author") or "",
            "cover_url": cover,
            "source": source,
            "kind": str(item.get("kind") or ""),
            "r18": bool(item.get("r18")),
        }
    payload = {
        "id": album_id,
        "name": item.get("name") or "",
        "author": item.get("author") or "",
        "cover_url": item.get("cover_url") or "",
        "source": source,
        "kind": str(item.get("kind") or ""),
        "r18": bool(item.get("r18")),
    }
    for key, value in item.items():
        if key in ("id", "name", "author", "cover_url", "source", "kind", "r18"):
            continue
        payload[key] = value
    return payload


def favorite_preview(limit=0):
    """账号页预览：「全部」收藏夹最前面的若干本（封面给 URL）。"""
    try:
        from core import favorite as favorite_mod
        conf = config.load_conf()
        if int(limit) > 0:
            items = favorite_mod.preview_items(conf, limit=int(limit))
        else:
            items = favorite_mod.preview_items(conf)
        return _ok(items=[_item_json(item) for item in items])
    except Exception as exc:
        return _fail(exc)


def favorite_page(page=1, folder_id="0"):
    """收藏列表页一页：条目 + 该账号的全部收藏夹 + 总数（收藏夹按库页一起返回）。"""
    try:
        from core import explore as explore_mod
        from core import favorite as favorite_mod
        page_obj = favorite_mod.fetch_page(config.load_conf(), int(page),
                                           str(folder_id or favorite_mod.FOLDER_ALL))
        return _ok(
            items=[_item_json(item) for item in explore_mod.to_items(page_obj)],
            folders=[{"id": str(fid), "name": name}
                     for fid, name in favorite_mod.folders_of(page_obj)],
            total=int(getattr(page_obj, "total", 0) or 0),
            page=int(page),
            page_size=int(favorite_mod.LIB_PAGE_SIZE),
        )
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# tag 收藏（本地存储 + 本地收藏夹）
#
# 官方没有 tag 收藏接口，因此全部落在本地（见 core.collection），与浏览历史共用
# 同一个加密文件，且**不按账号隔离**。收藏夹同样只在本地，交互对齐「本子收藏」。
# ---------------------------------------------------------------------------

def _folder_json(folder):
    return {"id": folder["id"], "name": folder["name"],
            "default": bool(folder.get("default"))}


def tag_folders():
    """本地 tag 收藏夹列表（不含「全部」——那一项由界面自己补，便于本地化）。"""
    try:
        from core import collection
        return _ok(folders=[_folder_json(folder) for folder in collection.folders()])
    except Exception as exc:
        return _fail(exc)


def tag_folder_create(name):
    """新建一个本地 tag 收藏夹，返回它（同名直接复用）。"""
    try:
        from core import collection
        return _ok(folder=_folder_json(collection.create_folder(name)))
    except Exception as exc:
        return _fail(exc)


def tag_preview(limit=0):
    """账号页预览：最前面的若干条 tag 收藏。"""
    try:
        from core import collection
        count = int(limit) if int(limit) > 0 else collection.TAG_PREVIEW
        return _ok(items=collection.tag_preview(count))
    except Exception as exc:
        return _fail(exc)


def tag_add(name, folder_id="1", source="jm"):
    """收藏一个 tag（可指定收藏夹与来源；同名异源互不覆盖）。"""
    try:
        from core import collection
        collection.add_tag(str(name or ""), str(folder_id or collection.DEFAULT_FOLDER_ID),
                           source=str(source or collection.DEFAULT_SOURCE))
        return _ok()
    except Exception as exc:
        return _fail(exc)


def tag_remove(name, source="jm"):
    """取消收藏一个 tag（按来源定位）。"""
    try:
        from core import collection
        return _ok(removed=collection.remove_tag(str(name or ""),
                                                 source=str(source or collection.DEFAULT_SOURCE)))
    except Exception as exc:
        return _fail(exc)


def tag_move(name, folder_id, source="jm"):
    """把一个 tag 移到指定收藏夹（按来源定位）。"""
    try:
        from core import collection
        return _ok(moved=collection.move_tag(str(name or ""), str(folder_id or ""),
                                             source=str(source or collection.DEFAULT_SOURCE)))
    except Exception as exc:
        return _fail(exc)


def tag_page(page=1, folder_id="0", source="all"):
    """tag 收藏完整页一页：条目 + 全部收藏夹 + 总数（folder_id / source 可叠加筛选）。"""
    try:
        from core import collection
        result = collection.tag_page(int(page), str(folder_id or collection.FOLDER_ALL),
                                     str(source or collection.TAG_SOURCE_ALL))
        return _ok(
            items=result["items"],
            folders=[_folder_json(folder) for folder in result["folders"]],
            total=result["total"],
            page=result["page"],
            page_size=result["page_size"],
        )
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 浏览历史（本地存储，只记本子）
# ---------------------------------------------------------------------------

def history_add(album_id, name="", author="", source="jm", cover_url="", kind="",
                r18=None):
    """记录一次本子浏览（详情页加载成功时调用）；同来源同 ID 重复浏览提到最前。"""
    try:
        from core import collection
        return _ok(added=collection.history_add(
            str(album_id or ""), name, author,
            source=str(source or collection.DEFAULT_SOURCE),
            cover_url=cover_url, kind=kind, r18=r18))
    except Exception as exc:
        return _fail(exc)


def history_preview(limit=0):
    """账号页预览：最近浏览的若干本（带封面 URL）。"""
    try:
        from core import collection
        count = int(limit) if int(limit) > 0 else collection.HISTORY_PREVIEW
        return _ok(items=[_item_json(row) for row in collection.history_preview(count)])
    except Exception as exc:
        return _fail(exc)


def history_page(page=1, keyword="", source=""):
    """浏览历史完整页一页（支持按本子 ID / 名称 / 作者搜索；source 为空=全部来源）。"""
    try:
        from core import collection
        result = collection.history_page(int(page), str(keyword or ""), str(source or ""))
        return _ok(
            items=[_item_json(row) for row in result["items"]],
            total=result["total"],
            page=result["page"],
            page_size=result["page_size"],
        )
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 待读 / 继续阅读（Task 2.17；纯本地，随 collection.dat 导出 / 导入 / 清空）
# ---------------------------------------------------------------------------

def _shelf_cover(source, album_id, cover_url):
    """本地列表条目的封面 URL：已存则复用，禁漫缺失时按本子 ID 兜底生成。"""
    cover = str(cover_url or "").strip()
    if cover:
        return cover
    if str(source or "jm") == "jm" and album_id:
        try:
            from core.downloader import cover_url as jm_cover_url
            return jm_cover_url(album_id)
        except Exception:
            return ""
    return ""


def _shelf_progress_json(row):
    """把一条 progress 行转成界面用的条目（含进度/读完/本地路径）。"""
    source = str(row.get("source") or "jm")
    album_id = str(row.get("id") or "")
    return {
        "id": album_id,
        "name": row.get("name") or "",
        "author": row.get("author") or "",
        "cover_url": _shelf_cover(source, album_id, row.get("cover_url")),
        "source": source,
        "kind": row.get("kind") or "manga",
        "created": 0,
        "updated": int(row.get("updated") or 0),
        "has_progress": True,
        "page": int(row.get("page") or 0),
        "total": int(row.get("total") or 0),
        "percent": float(row.get("percent") or 0.0),
        "finished": bool(row.get("finished")),
        "online": bool(row.get("online", True)),
        "local_path": row.get("local_path") or "",
        "r18": bool(row.get("r18")),
    }


def _later_with_progress_json(row, progress_rows):
    """待读条目 + 对应阅读进度（有进度时显示第 x/y 页或百分比）。"""
    source = str(row.get("source") or "jm")
    album_id = str(row.get("id") or "")
    kind = str(row.get("kind") or "")
    target_kind = "novel" if kind == "novel" else "manga"
    matched = next(
        (p for p in progress_rows
         if p.get("source") == source and p.get("id") == album_id
         and p.get("kind") == target_kind),
        None,
    )
    payload = {
        "id": album_id,
        "name": row.get("name") or "",
        "author": row.get("author") or "",
        "cover_url": _shelf_cover(source, album_id, row.get("cover_url")),
        "source": source,
        "kind": kind,
        "created": int(row.get("created") or 0),
        "updated": 0,
        "has_progress": matched is not None,
        "page": 0,
        "total": 0,
        "percent": 0.0,
        "finished": False,
        "online": True,
        "local_path": "",
        "r18": bool(row.get("r18")) or (bool(matched.get("r18")) if matched is not None else False),
    }
    if matched is not None:
        payload.update({
            "page": int(matched.get("page") or 0),
            "total": int(matched.get("total") or 0),
            "percent": float(matched.get("percent") or 0.0),
            "finished": bool(matched.get("finished")),
            "online": bool(matched.get("online", True)),
            "local_path": matched.get("local_path") or "",
        })
    return payload


def later_add(album_id, name="", author="", cover_url="", kind="", source="jm",
              r18=None):
    """加入待读（按 (source, id) 去重，重复加入提到最前，上限 200）。"""
    try:
        from core import collection
        added = collection.later_add(
            str(album_id or ""), name=name, author=author, cover_url=cover_url,
            kind=kind, source=str(source or collection.DEFAULT_SOURCE), r18=r18)
        return _ok(added=bool(added))
    except Exception as exc:
        return _fail(exc)


def later_remove(album_id, source="jm"):
    """移出待读。"""
    try:
        from core import collection
        return _ok(removed=collection.later_remove(
            str(album_id or ""), source=str(source or collection.DEFAULT_SOURCE)))
    except Exception as exc:
        return _fail(exc)


def later_keys():
    """全部待读条目的 source|id 键（详情页双态按钮初始态用）。"""
    try:
        from core import collection
        return _ok(keys=collection.later_keys())
    except Exception as exc:
        return _fail(exc)


def later_list(limit=0):
    """待读列表（带已有阅读进度）；limit>0 时只取前若干条（账号页预览 4 条）。"""
    try:
        from core import collection
        progress_rows = collection.progress_list()
        rows = collection.later_list(int(limit) if int(limit) > 0 else 0)
        return _ok(items=[_later_with_progress_json(row, progress_rows) for row in rows])
    except Exception as exc:
        return _fail(exc)


def progress_save(source, kind, album_id, page=-1, total=-1, percent=-1.0,
                  name="", author="", cover_url="", online=True, local_path="",
                  r18=None):
    """写入 / 更新阅读进度（漫画记页码/总页数，小说记百分比）。"""
    try:
        from core import collection
        row = collection.progress_save(
            str(source or collection.DEFAULT_SOURCE), kind, str(album_id or ""),
            page=int(page), total=int(total), percent=float(percent),
            name=name, author=author, cover_url=cover_url,
            online=bool(online), local_path=local_path, r18=r18)
        if row is None:
            return _ok(saved=False)
        return _ok(saved=True, item=_shelf_progress_json(row))
    except Exception as exc:
        return _fail(exc)


def progress_list(limit=0):
    """继续阅读列表（未读完在前、已读完排末尾，混排漫画与小说）。"""
    try:
        from core import collection
        rows = collection.progress_list(int(limit) if int(limit) > 0 else 0)
        return _ok(items=[_shelf_progress_json(row) for row in rows])
    except Exception as exc:
        return _fail(exc)


def progress_remove(source, kind, album_id):
    """移除一条阅读进度（继续阅读的移除按钮）。"""
    try:
        from core import collection
        return _ok(removed=collection.progress_remove(str(source or ""), kind,
                                                       str(album_id or "")))
    except Exception as exc:
        return _fail(exc)


def local_work_states():
    """统一本地状态查询：返回已下载 / 已读 / 已收藏的 ``source|id`` 键集合。

    已下载 = 实时扫描下载目录（library 索引键）；已读 = 浏览历史；
    已收藏 = 本地阅读书签（``.bookmark/`` 下文件存在且至少有一条书签）
    ∪ 服务端已书签作品缓存（Task 3.7.3，书签页加载时写入的 ``pixiv|<id>``）。
    """
    try:
        from core import collection, library
        conf = config.load_conf()
        base_dir = config.resolve_path((conf.get("app") or {}).get("download_dir"))
        bookmarked = set(_bookmark_state_keys()) | set(_load_server_bookmark_keys())
        return _ok(
            downloaded=library.downloaded_keys(base_dir),
            read=collection.history_keys(),
            bookmarked=sorted(bookmarked),
        )
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 本地收藏数据的导出 / 导入（设置页；与配置导入导出并列）
# ---------------------------------------------------------------------------

def local_data_export_text():
    """把本地收藏（tag 收藏 + 收藏夹 + 浏览历史）导出成 JSON 文本。"""
    try:
        from core import collection
        return _ok(text=collection.export_text())
    except Exception as exc:
        return _fail(exc)


def local_data_import_text(text):
    """从 JSON 文本导入本地收藏，整体覆盖现有内容。"""
    try:
        from core import collection
        collection.import_text(text)
        return _ok()
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 资源管理器（下载目录扫描 / 搜索 / 排序 / 元数据 / 删除）
#
# 扫描与过滤排序都在 core.library 里（纯内存，不重新读盘）；这里只做三件事：
# 把下载目录解析出来、在需要时把 PDF 元数据一起读完、把结果转成界面要的 JSON。
# ---------------------------------------------------------------------------

def library_list(keyword="", mode="all", sort_key="name", desc=None, subdir=""):
    """扫描下载目录（或它里面的某个子目录），按「搜索方式 + 关键词 + 排序」返回条目。

    ``subdir`` 用于「进入总文件夹」后看里面的章节产物：只接受下载目录**内部**的路径，
    其它一律退回下载目录本身（界面只可能把扫描出来的路径传进来）。

    **需要元数据时在同一次调用里读完**（按作者 / 标签 / 本子 ID / 全部搜索，
    或按页数排序）：桌面版是丢到后台线程分批判读、界面先显示原列表；安卓端一次
    JNI 往返更省事，界面在等待期间显示「正在读取元数据…」即可。
    """
    try:
        from core import library
        conf = config.load_conf()
        base_dir = config.resolve_path((conf.get("app") or {}).get("download_dir"))
        target = _subdir_of(base_dir, subdir)
        entries = library.scan_library(target)
        info = {}
        if _library_needs_info(library, keyword, mode, sort_key):
            for entry in entries:
                key = library.info_key(entry)
                if key and key not in info:
                    info[key] = library.read_entry_info(entry)
        visible = library.sort_entries(
            library.filter_entries(entries, keyword, mode, info), sort_key, desc, info)
        # 读过元数据的条目把来源同步到列表项（PDF 的来源在元数据里；未读时缺省 jm）
        for entry in visible:
            meta = info.get(library.info_key(entry))
            if meta and meta.get("source"):
                entry["source"] = meta["source"]
            entry["r18"] = library.entry_r18(entry, info)
        return _ok(
            dir=target,
            total=len(entries),
            shown=len(visible),
            needs_metadata=bool(info),
            entries=[_library_entry_json(entry) for entry in visible],
        )
    except Exception as exc:
        return _fail(exc)


def _subdir_of(base_dir, subdir):
    """把界面传来的子目录路径收敛到「下载目录内部」；不合法就退回下载目录本身。"""
    text = str(subdir or "").strip()
    if not text:
        return base_dir
    root = os.path.abspath(base_dir)
    candidate = os.path.abspath(text)
    if os.path.normcase(candidate).startswith(os.path.normcase(root) + os.sep) \
            and os.path.isdir(candidate):
        return candidate
    return base_dir


def _library_needs_info(library, keyword, mode, sort_key):
    """是否需要读 PDF 元数据（与桌面版 `explorer_page._needs_info` 一致）。"""
    if sort_key == "pages":
        return True
    return library.mode_needs_metadata(mode) and bool((keyword or "").strip())


def _library_entry_json(entry):
    """一条扫描结果：同一本漫画的 PDF 与图片文件夹归为一项。

    ``bundle`` 为真表示这是多章节本子的**总文件夹**（内部还有各章产物）：
    资源管理器据此「进入」它查看内部章节，而不是直接当图片文件夹打开。
    ``has_pdf`` / ``has_folder`` 描述总文件夹内部的构成，供「仅 PDF / 仅文件夹」筛选。
    """
    return {
        "name": entry.get("name") or "",
        "pdf": entry.get("pdf") or "",
        "folder": entry.get("folder") or "",
        "bundle": bool(entry.get("bundle")),
        "has_pdf": bool(entry.get("has_pdf")),
        "has_folder": bool(entry.get("has_folder")),
        "size": int(entry.get("size") or 0),
        "source": str(entry.get("source") or "jm"),
        "r18": bool(entry.get("r18")),
    }


def library_pdf_meta(pdf_path):
    """读一个 PDF（或总文件夹）的漫画元数据；没有元数据时 ``meta`` 为 null。"""
    try:
        from core import library
        path = str(pdf_path or "").strip()
        if not path:
            raise ValueError("路径为空")
        return _ok(meta=library.read_meta(path))
    except Exception as exc:
        return _fail(exc)


def library_delete(paths_json):
    """把选中的文件 / 文件夹**直接删除**（不再有回收站）。

    删 PDF 时顺手清掉它的书签文件（同一本子还有其它 PDF 时保留）。
    """
    try:
        from core import library
        paths = json.loads(paths_json) if paths_json else []
        if not isinstance(paths, list):
            raise ValueError("paths must be a JSON array")
        paths = [str(path) for path in paths if str(path).strip()]
        if not paths:
            raise ValueError("请先勾选要删除的项目")
        # 书签要在删除前按 PDF 元数据定位（删掉后就读不到了）
        album_ids = _pdf_album_ids(paths)
        library.delete_paths(paths)
        _drop_orphan_bookmarks(album_ids)
        return _ok(count=len(paths))
    except Exception as exc:
        return _fail(exc)


def _pdf_album_ids(paths):
    """待删除路径里 PDF 对应的 ``(source, 本子ID)`` 集合（读不到元数据的忽略）。"""
    ids = set()
    try:
        from core import pdf_metadata
    except Exception:
        return ids
    for path in paths:
        if not str(path).lower().endswith(".pdf"):
            continue
        try:
            meta = pdf_metadata.read_metadata(path) or {}
            album_id = str(meta.get("album_id") or "").strip()
            if album_id:
                source = str(meta.get("source") or "jm").strip().lower() or "jm"
                ids.add((source, album_id))
        except Exception:
            continue
    return ids


def _drop_orphan_bookmarks(album_ids):
    """PDF 删除后，下载目录里已无同一来源同一本子的 PDF 时，删掉它的书签文件。"""
    if not album_ids:
        return
    try:
        from core import pdf_metadata
        base = config.resolve_path((config.load_conf().get("app") or {}).get("download_dir"))
    except Exception:
        return
    remaining = set()
    try:
        names = os.listdir(base)
    except OSError:
        return
    for name in names:
        if not name.lower().endswith(".pdf"):
            continue
        try:
            meta = pdf_metadata.read_metadata(os.path.join(base, name)) or {}
            album_id = str(meta.get("album_id") or "").strip()
            if album_id:
                source = str(meta.get("source") or "jm").strip().lower() or "jm"
                remaining.add((source, album_id))
        except Exception:
            continue
    bookmark_dir = os.path.join(base, BOOKMARKS_DIRNAME)
    for source, album_id in album_ids - remaining:
        safe = _bookmark_filename(source, album_id)
        if safe:
            _remove_quietly(os.path.join(bookmark_dir, "%s.json" % safe))


# ---------------------------------------------------------------------------
# 导入外部 PDF（资源管理器右上角的「+」）
#
# 复制进下载目录 → 分配一个新的八位本子 ID（从 10000000 起递增，删掉 PDF 也不复用）
# → 把 ID 写进 PDF 元数据（DocInfo 的 Keywords，与下载生成的 PDF 一致）。
# 因为 ID 的位置一致，后续打开该书签页时会自然以这个 ID 命名书签文件。
# ---------------------------------------------------------------------------

_IMPORT_ID_START = 10000000


def import_pdf(temp_path, display_name=""):
    """把外部 PDF 复制进下载目录并写入新的本子 ID；回落盘文件名、路径与 ID。"""
    try:
        source = str(temp_path or "").strip()
        if not source or not os.path.isfile(source):
            raise ValueError("导入文件不存在")
        if not source.lower().endswith(".pdf"):
            raise ValueError("只支持导入 PDF 文件")
        from core import pdf_metadata

        base = config.resolve_path((config.load_conf().get("app") or {}).get("download_dir"))
        os.makedirs(base, exist_ok=True)
        target = _unique_import_path(base, _import_name(display_name or os.path.basename(source)))
        shutil.copyfile(source, target)
        try:
            album_id = _next_import_id(base)
            pdf_metadata.write_import_metadata(
                target, album_id, os.path.splitext(os.path.basename(target))[0])
        except Exception:
            # 元数据写不进去就别在下载目录里留一个「没身份」的半成品
            _remove_quietly(target)
            raise
        return _ok(name=os.path.basename(target), path=target, album_id=album_id)
    except Exception as exc:
        return _fail(exc)


def _import_name(name):
    """导入文件的落盘名：去掉路径成分与非法字符，并补上 .pdf 后缀。"""
    cleaned = _safe_filename(os.path.basename(str(name or "")))
    if not cleaned:
        cleaned = "imported"
    if not cleaned.lower().endswith(".pdf"):
        cleaned += ".pdf"
    return cleaned


def _unique_import_path(base_dir, name):
    """同名时加「 (2)」「 (3)」后缀，绝不覆盖下载目录里已有的文件。"""
    stem, ext = os.path.splitext(name)
    candidate = os.path.join(base_dir, name)
    index = 2
    while os.path.exists(candidate):
        candidate = os.path.join(base_dir, "%s (%d)%s" % (stem, index, ext))
        index += 1
    return candidate


def _import_seq_path():
    """导入 ID 的计数器文件（放配置目录，不随下载目录清理而丢）。"""
    return os.path.join(config.config_dir(), "import_seq.json")


def _existing_album_ids(base_dir):
    """下载目录里现有 PDF 的本子 ID（导入前避让用，防止计数器丢失后撞号）。"""
    ids = set()
    try:
        names = os.listdir(base_dir)
    except OSError:
        return ids
    from core import pdf_metadata
    for name in names:
        if not name.lower().endswith(".pdf"):
            continue
        try:
            meta = pdf_metadata.read_metadata(os.path.join(base_dir, name)) or {}
            album_id = str(meta.get("album_id") or "").strip()
            if album_id:
                ids.add(album_id)
        except Exception:
            continue
    return ids


def _next_import_id(base_dir):
    """分配下一个八位本子 ID：从 10000000 起递增，**用过的号不再复用**。

    计数器落在配置目录（删掉 PDF 也不会回退）；即便计数器被清掉，也会避让下载目录
    里现有的 ID，尽量不撞号。
    """
    last = _IMPORT_ID_START - 1
    path = _import_seq_path()
    try:
        with open(path, "r", encoding="utf-8") as file:
            data = json.load(file)
        last = max(last, int((data or {}).get("last") or last))
    except Exception:
        pass
    used = _existing_album_ids(base_dir)
    candidate = last + 1
    while str(candidate) in used:
        candidate += 1
    try:
        with open(path, "w", encoding="utf-8") as file:
            json.dump({"last": candidate}, file)
    except Exception:
        pass
    return str(candidate)


# ---------------------------------------------------------------------------
# 加载源（禁漫移动端 API 域名节点）
#
# 测速要在后台线程里跑（单源最多 3 秒），界面只拿序号与延迟，不接触域名。
# ---------------------------------------------------------------------------


def source_state():
    """当前加载源节点的快照（只读，不联网）：节点序号 + 延迟 + 当前节点。"""
    try:
        from core import sources
        return _ok(**sources.snapshot())
    except Exception as exc:
        return _fail(exc)


def source_refresh():
    """测一次所有候选源并按延迟排序，延迟最低的设为当前节点。"""
    try:
        from core import sources
        return _ok(**sources.refresh(config.load_conf()))
    except Exception as exc:
        return _fail(exc)


def source_select(index):
    """按节点序号切换加载源（只影响之后的新请求）。"""
    try:
        from core import sources
        switched = sources.select(index)
        return _ok(switched=bool(switched), **sources.snapshot())
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 阅读器（切片 5b：浏览本地 PDF / 图片文件夹与在线本子）
#
# 会话对象（core.reader.Reader / core.online_reader.OnlineAlbum）本身带缓存与状态，
# 用句柄登记在进程内，Kotlin 侧只持有句柄；图片字节逐页 base64 回传
# （同切片 3 预览的做法，避免一次把几 MB 塞进同一个 JSON）。
# ---------------------------------------------------------------------------

_reader_sessions = {}
_reader_lock = threading.Lock()
_reader_seq = 0

# 量不到首页尺寸时的兜底（与 core.online_reader.DEFAULT_PAGE_SIZE 一致）
_READER_FALLBACK_SIZE = (1000, 1414)


def _reader_register(doc):
    """登记一个浏览会话，返回给它分配的句柄。"""
    global _reader_seq
    with _reader_lock:
        _reader_seq += 1
        handle = "r%d" % _reader_seq
        _reader_sessions[handle] = doc
    return handle


def _reader_first_size(doc):
    """首页的像素尺寸（界面先按它排出宽高比，取不到就给兜底值）。"""
    try:
        width, height = doc.size(0)
        if int(width) > 0 and int(height) > 0:
            return int(width), int(height)
    except Exception:
        pass
    return _READER_FALLBACK_SIZE


def _reader_chapter_count(doc):
    """会话里的章节数（本地合并产物读内置章节清单 / PDF 大纲，在线本子取章节列表长度）。

    只用来决定底栏「章节」按钮是否可用，**不能触发任何联网请求**：
    在线本子的 ``chapters()`` 会逐章取详情（较慢），因此这里只对本地产物调用它
    （纯读盘），在线本子仍用本子详情里的章节数；无 ``_album`` 的 Provider 在线对象
    （如 Pixiv 单章本地章节表）可直接用 ``chapter_count`` 属性或纯本地 ``chapters()``。
    """
    album = getattr(doc, "_album", None)
    if album is None:
        known = getattr(doc, "chapter_count", None)
        if known is not None:
            try:
                return max(1, int(known))
            except (TypeError, ValueError):
                pass
        try:
            chapters = doc.chapters() if hasattr(doc, "chapters") else None
            if chapters:
                return max(1, len(chapters))
        except Exception:
            pass
        return 1
    try:
        return max(1, len(album))
    except Exception:
        return 1


def _reader_session(handle):
    """按句柄取浏览会话，已结束时报错（由界面提示用户）。"""
    doc = _reader_sessions.get(str(handle))
    if doc is None:
        raise ValueError("浏览会话已结束")
    return doc


def reader_open_local(path):
    """打开本地 PDF 或图片文件夹，返回会话句柄与页面信息。

    图片文件夹里没有图片时回 ``empty_folder=True``（界面据此提示「文件夹内无图片」），
    不建立会话。
    """
    try:
        from core import reader as reader_mod
        target = str(path or "").strip()
        if not target:
            raise ValueError("路径为空")
        if os.path.isdir(target) and not reader_mod.list_images(target):
            return _ok(empty_folder=True)
        doc = reader_mod.Reader(target)
        width, height = _reader_first_size(doc)
        return _ok(
            handle=_reader_register(doc),
            name=doc.name,
            album_id=str(getattr(doc, "album_id", "") or ""),
            online=False,
            page_count=int(doc.page_count),
            numbered_pages=bool(doc.numbered_pages),
            chapters=_reader_chapter_count(doc),
            width=width,
            height=height,
            source=str(getattr(doc, "source", "") or "jm") or "jm",
            r18=bool(getattr(doc, "r18", False)),
            path=target,
        )
    except Exception as exc:
        return _fail(exc)


def reader_open_online(album_id, source="jm"):
    """打开在线本子（按需取页，逐页解密），返回会话句柄与总页数。``source`` 缺省 ``jm``。"""
    try:
        aid = str(album_id or "").strip()
        if not aid:
            raise ValueError("本子 ID 为空")
        doc = _provider(source).open_online(config.load_conf(), aid)
        width, height = _reader_first_size(doc)
        result = dict(
            handle=_reader_register(doc),
            name=doc.name or "",
            album_id=str(getattr(doc, "album_id", "") or aid),
            online=True,
            page_count=int(doc.page_count),
            numbered_pages=True,
            chapters=_reader_chapter_count(doc),
            width=width,
            height=height,
        )
        if str(getattr(doc, "source", "") or "jm") != "jm":
            result.update({
                "source": doc.source,
                "kind": str(getattr(doc, "kind", "images") or "images"),
                "media_type": str(getattr(doc, "media_type", "images") or "images"),
                "illust_type": getattr(doc, "illust_type", None),
                "is_animated": bool(getattr(doc, "is_animated", False)),
                "is_r18": bool(getattr(doc, "is_r18", False)),
            })
        return _ok(**result)
    except Exception as exc:
        return _fail(exc)


def reader_page(handle, index):
    """取某页图片字节（base64）+ 该页原始像素尺寸；图片文件夹另回文件名。"""
    try:
        doc = _reader_sessions.get(str(handle))
        if doc is None:
            raise ValueError("浏览会话已结束")
        position = int(index)
        data = doc.render(position)
        try:
            width, height = doc.size(position)
        except Exception:
            width, height = 0, 0
        name = ""
        if not getattr(doc, "numbered_pages", False):
            try:
                name = doc.page_name(position)
            except Exception:
                name = ""
        return _ok(
            data=base64.b64encode(data).decode("ascii"),
            width=int(width),
            height=int(height),
            name=name,
        )
    except Exception as exc:
        return _fail(exc)


def reader_close(handle):
    """结束浏览会话（释放 Python 侧的缓存与句柄）。"""
    try:
        with _reader_lock:
            _reader_sessions.pop(str(handle), None)
        return _ok()
    except Exception as exc:
        return _fail(exc)


def reader_meta(handle):
    """阅读器标题点击后的资料弹窗：三种来源统一成与资源管理器一致的一组字段。"""
    try:
        doc = _reader_session(handle)
        title = str(getattr(doc, "name", "") or "")
        album_id = str(getattr(doc, "album_id", "") or "")
        author = ""
        tags = ""
        chapter = ""
        pages = str(int(getattr(doc, "page_count", 0) or 0))
        source = str(getattr(doc, "source", "") or "")
        kind = str(getattr(doc, "kind", "") or "")
        id_key = ""
        if getattr(doc, "kind", "") == "pdf":
            from core import pdf_metadata
            meta = pdf_metadata.read_metadata(getattr(doc, "path", "")) or {}
            title = meta.get("title") or title
            album_id = str(meta.get("album_id") or album_id)
            author = meta.get("author") or ""
            tags = meta.get("tags") or ""
            pages = str(meta.get("pages") or pages)
            chapter = str(meta.get("chapter") or "")
            source = str(meta.get("source") or source or "jm")
            id_key = str(meta.get("id_key") or "")
            if id_key == pdf_metadata._KEY_PIXIV_NOVEL_ID:
                kind = "novel"
            elif id_key == pdf_metadata._KEY_PIXIV_WORK_ID:
                kind = "illust"
        else:
            source = source or "jm"
            album = getattr(doc, "_album", None)
            if album is not None:
                title = str(getattr(album, "name", "") or title)
                author = ", ".join(str(name) for name in (getattr(album, "authors", None) or []))
                tags = _tags_text(getattr(album, "tags", None))
            else:
                # 无 _album 的 Provider 在线对象（如 PixivAlbum）：优先读 Provider 元数据
                meta = getattr(doc, "meta", None)
                if isinstance(meta, dict):
                    title = str(meta.get("title") or title)
                    author = str(meta.get("author") or "")
                    tags = str(meta.get("tags") or "")
        return _ok(meta={
            "title": title,
            "album_id": album_id,
            "author": author,
            "tags": tags,
            "pages": pages,
            "chapter": chapter,
            "source": source,
            "kind": kind,
            "id_key": id_key,
        })
    except Exception as exc:
        return _fail(exc)


def reader_chapters(handle):
    """章节列表（标题 + 起始全局页号 + 页数）；本地单章文件回空列表。"""
    try:
        doc = _reader_session(handle)
        if hasattr(doc, "chapters"):
            return _ok(chapters=doc.chapters())
        return _ok(chapters=[])
    except Exception as exc:
        return _fail(exc)


def reader_source(handle):
    """阅读会话的来源/媒体信息：来源、类型、插图类型与是否动图（供阅读器状态机判定）。"""
    try:
        doc = _reader_session(handle)
        source = str(getattr(doc, "source", "") or "jm")
        illustrator_type = getattr(doc, "illust_type", None)
        return _ok(
            source=source,
            mediaType=str(getattr(doc, "media_type", "images") or "images"),
            kind=str(getattr(doc, "kind", "images") or "images"),
            illustType=illustrator_type,
            isAnimated=bool(getattr(doc, "is_animated", False)),
        )
    except Exception as exc:
        return _fail(exc)


def ugoira_open(album_id, source="pixiv"):
    """打开动图（Pixiv ugoira）：首次下载并解压帧缓存，返回帧清单/延迟/尺寸。

    不一次性回传帧字节；播放时由 :func:`ugoira_frame` 按需逐帧取。
    """
    try:
        if str(source or "pixiv").strip().lower() != "pixiv":
            raise ValueError("仅 Pixiv 支持动图")
        from core.providers.pixiv import reader as pixiv_reader
        meta = pixiv_reader.ugoira_open(album_id, conf=config.load_conf())
        return _ok(
            id=str(meta.get("id") or ""),
            title=str(meta.get("title") or ""),
            mime_type=str(meta.get("mime_type") or "image/jpeg"),
            width=int(meta.get("width") or 0),
            height=int(meta.get("height") or 0),
            frames=[{"file": f["file"], "delay": int(f["delay"])} for f in (meta.get("frames") or [])],
            frame_count=int(meta.get("frame_count") or len(meta.get("frames") or [])),
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


def ugoira_gif(album_id, source="pixiv"):
    """把动图原始帧按延迟本地拼成动画 GIF（原图 zip 不变），回传 base64。"""
    try:
        if str(source or "pixiv").strip().lower() != "pixiv":
            raise ValueError("仅 Pixiv 支持动图")
        from core.providers.pixiv import reader as pixiv_reader
        result = pixiv_reader.ugoira_gif(album_id, conf=config.load_conf())
        return _ok(
            data=base64.b64encode(result["data"]).decode("ascii"),
            frame_count=int(result.get("frame_count") or 0),
            mime_type=str(result.get("mime_type") or "image/gif"),
            source="pixiv",
        )
    except Exception as exc:
        return _fail(exc)


def ugoira_frame(album_id, index, source="pixiv"):
    """按需取动图某一帧（base64 字节 + 该帧延迟）；需先调 :func:`ugoira_open` 准备缓存。"""
    try:
        if str(source or "pixiv").strip().lower() != "pixiv":
            raise ValueError("仅 Pixiv 支持动图")
        from core.providers.pixiv import reader as pixiv_reader
        frame = pixiv_reader.ugoira_frame(album_id, index, conf=config.load_conf())
        return _ok(
            index=int(frame["index"]),
            file=str(frame.get("file") or ""),
            delay=int(frame.get("delay") or 0),
            mime_type=str(frame.get("mime_type") or "image/jpeg"),
            frame_count=int(frame.get("frame_count") or 0),
            data=base64.b64encode(frame["data"]).decode("ascii"),
        )
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 书签（在线阅读页与本地浏览共用；按本子 ID 落一个 JSON 到下载目录的 .bookmark/）
#
# 文件形如 ``<下载目录>/.bookmark/<本子ID>.json``：``{"album_id": "...", "items": [...]}``，
# 每条书签记录 ``id / page（0 起的页号）/ note / created / updated``（时间戳为秒）。
# 首次新增书签时才创建文件；删到没有书签时把文件一并删掉。
#
# 【为什么收进 .bookmark/】旧版本把书签直接写在下载目录根，与漫画产物混在一起；
# v2.6.2 起统一放进 ``.bookmark/``（点号开头 → 资源管理器自动跳过，下载目录保持整洁）。
# 启动时会把旧版本留在根目录的书签**自动迁入**该文件夹（见 :func:`migrate_bookmarks`）。
# ---------------------------------------------------------------------------

BOOKMARKS_DIRNAME = ".bookmark"


def _bookmarks_dir(create=False):
    """书签目录（下载目录下的 ``.bookmark``）。"""
    base = config.resolve_path((config.load_conf().get("app") or {}).get("download_dir"))
    path = os.path.join(base, BOOKMARKS_DIRNAME)
    if create:
        try:
            os.makedirs(path, exist_ok=True)
        except OSError:
            pass
    return path


def _reader_doc_source(doc):
    """当前阅读文档的来源：PDF 取元数据 source，其余取文档的 source 属性，缺省 jm。"""
    source = ""
    if getattr(doc, "kind", "") == "pdf":
        try:
            from core import pdf_metadata
            meta = pdf_metadata.read_metadata(getattr(doc, "path", "")) or {}
            source = str(meta.get("source") or "").strip().lower()
        except Exception:
            source = ""
    if not source:
        source = str(getattr(doc, "source", "") or "").strip().lower()
    return source or "jm"


def _bookmark_filename(source, album_id):
    """书签文件名（不含 .json）：禁漫用 ``<id>``，非禁漫用 ``<source>-<id>``，避免同 ID 串书签。"""
    source = str(source or "jm").strip().lower() or "jm"
    key = str(album_id or "").strip()
    if not key:
        return ""
    value = "%s-%s" % (source, key) if source != "jm" else key
    return _safe_filename(value)


def _bookmark_key(doc):
    """书签文件名用的标识：优先本子 ID，取不到退回文件 / 文件夹名；非禁漫带来源前缀。

    合并下载（整本一个 PDF / 一个图片文件夹）与总文件夹都用**系列 ID**，
    单独下载的章节用**该章节 ID** —— 编号来源见 :mod:`core.task_queue`
    （``album_docinfo`` 写系列 ID；章节 PDF 的 DocInfo 与图片文件夹标记写章节 ID）。
    """
    source = _reader_doc_source(doc)
    key = ""
    if getattr(doc, "kind", "") == "pdf":
        try:
            from core import pdf_metadata
            meta = pdf_metadata.read_metadata(getattr(doc, "path", "")) or {}
            key = str(meta.get("album_id") or "").strip()
        except Exception:
            key = ""
    else:
        key = str(getattr(doc, "album_id", "") or "").strip()
    if not key:
        name = os.path.basename(str(getattr(doc, "path", "") or "")) \
            or str(getattr(doc, "name", "") or "")
        key = os.path.splitext(name)[0]
    return _bookmark_filename(source, key) or "bookmarks"


def _safe_filename(name):
    """把标识里的路径分隔符与非法字符去掉（避免拼出目录穿越的文件名）。"""
    return "".join(ch for ch in str(name or "") if ch not in '\\/:*?"<>|').strip()


def _bookmark_file(doc):
    """书签文件路径（下载目录的 .bookmark/ 下、以本子 ID 命名）。"""
    return os.path.join(_bookmarks_dir(create=True), "%s.json" % _bookmark_key(doc))


def migrate_bookmarks():
    """把旧版本留在下载目录根的书签 JSON 迁进 ``.bookmark/``（启动时调用一次）。

    只有「看起来像书签文件」的 JSON 才搬（内容里有 items 列表，或文件名是纯数字 ID），
    其它 JSON（用户自己放的东西）一律不动，避免误迁。已在 ``.bookmark/`` 里有同名文件时
    以已存在的那份为准（不覆盖），只把根目录的副本删掉。
    """
    base = config.resolve_path((config.load_conf().get("app") or {}).get("download_dir"))
    if not os.path.isdir(base):
        return 0
    target_dir = os.path.join(base, BOOKMARKS_DIRNAME)
    moved = 0
    try:
        names = os.listdir(base)
    except OSError:
        return 0
    for name in names:
        if not name.lower().endswith(".json") or name.startswith("."):
            continue
        path = os.path.join(base, name)
        if not os.path.isfile(path) or not _looks_like_bookmarks(path, name):
            continue
        try:
            os.makedirs(target_dir, exist_ok=True)
        except OSError:
            return moved
        target = os.path.join(target_dir, name)
        try:
            if os.path.exists(target):
                _remove_quietly(path)        # 已迁过：删掉根目录的旧副本
            else:
                os.replace(path, target)
            moved += 1
        except OSError:
            continue
    if moved:
        _logger.info("已把 %d 个旧书签文件迁入 %s", moved, BOOKMARKS_DIRNAME)
    return moved


def _looks_like_bookmarks(path, name):
    """判断下载目录根的一个 JSON 是不是旧版书签文件。"""
    stem = os.path.splitext(name)[0]
    if stem.isdigit() or stem.startswith("1"):
        return True                       # 本子 ID：纯数字（导入的 PDF 也是八位数字）
    try:
        with open(path, "r", encoding="utf-8") as file:
            data = json.load(file)
    except Exception:
        return False
    return isinstance(data, dict) and isinstance(data.get("items"), list)


def _read_bookmarks(path):
    """读书签文件；文件不存在或损坏时回空列表（不让坏文件挡住阅读）。"""
    if not os.path.isfile(path):
        return []
    try:
        with open(path, "r", encoding="utf-8") as file:
            data = json.load(file)
    except Exception:
        return []
    if isinstance(data, dict):
        data = data.get("items")
    items = []
    for row in (data or []):
        if not isinstance(row, dict) or not row.get("id"):
            continue
        items.append({
            "id": str(row.get("id")),
            "page": int(row.get("page") or 0),
            "note": str(row.get("note") or ""),
            "created": int(row.get("created") or 0),
            "updated": int(row.get("updated") or 0),
        })
    return items


def _bookmark_state_keys(directory=None):
    """本地阅读书签目录里出现过的作品键（``source|id``；items 非空才算已收藏）。"""
    path = directory if directory is not None else _bookmarks_dir()
    if not path or not os.path.isdir(path):
        return []
    keys = set()
    try:
        names = os.listdir(path)
    except OSError:
        return []
    for name in names:
        if not name.endswith(".json"):
            continue
        file_path = os.path.join(path, name)
        if not os.path.isfile(file_path):
            continue
        try:
            with open(file_path, "r", encoding="utf-8") as file:
                data = json.load(file)
        except Exception:
            continue
        if not isinstance(data, dict):
            continue
        items = data.get("items")
        if not isinstance(items, list) or not items:
            continue
        album_id = str(data.get("album_id") or "").strip()
        source = str(data.get("source") or "").strip().lower()
        stem = os.path.splitext(name)[0]
        if not album_id:
            # 旧文件缺 album_id 时按文件名兜底：非禁漫 <source>-<id>，禁漫纯 <id>
            if "-" in stem:
                prefix, rest = stem.split("-", 1)
                if prefix and not prefix.isdigit() and rest:
                    source = source or prefix.lower()
                    album_id = rest
            if not album_id:
                album_id = stem
                source = source or "jm"
        if not source:
            source = "jm"
        if album_id:
            keys.add("%s|%s" % (source, album_id))
    return sorted(keys)


def _write_bookmarks(path, album_id, items, source="jm"):
    """原子写回书签文件（先写临时文件再替换，避免中途失败留下半个文件）。

    禁漫保持旧载荷 ``{"album_id", "items"}``；非禁漫额外写 ``source`` 字段。
    """
    base_dir = os.path.dirname(path)
    if base_dir and not os.path.isdir(base_dir):
        os.makedirs(base_dir, exist_ok=True)
    payload = {"album_id": album_id, "items": items}
    source = str(source or "jm").strip().lower() or "jm"
    if source != "jm":
        payload["source"] = source
    tmp = path + ".tmp"
    with open(tmp, "w", encoding="utf-8") as file:
        json.dump(payload, file, ensure_ascii=False, indent=2)
    os.replace(tmp, path)


def bookmark_load(handle):
    """读取当前本子的全部书签（打开书签页时调用，每次都以文件为准）。"""
    try:
        doc = _reader_session(handle)
        return _ok(items=_read_bookmarks(_bookmark_file(doc)))
    except Exception as exc:
        return _fail(exc)


def bookmark_add(handle, page, note=""):
    """新增一条书签（首次会创建 ``<本子ID>.json``）。"""
    try:
        doc = _reader_session(handle)
        path = _bookmark_file(doc)
        items = _read_bookmarks(path)
        now = int(time.time())
        item = {
            "id": uuid.uuid4().hex,
            "page": max(0, int(page)),
            "note": str(note or ""),
            "created": now,
            "updated": now,
        }
        items.append(item)
        _write_bookmarks(path, str(getattr(doc, "album_id", "") or ""), items,
                         _reader_doc_source(doc))
        return _ok(item=item)
    except Exception as exc:
        return _fail(exc)


def bookmark_update(handle, bookmark_id, note=""):
    """修改一条书签的备注（更新时间一并刷新）。"""
    try:
        doc = _reader_session(handle)
        path = _bookmark_file(doc)
        items = _read_bookmarks(path)
        now = int(time.time())
        found = False
        for item in items:
            if item["id"] == str(bookmark_id):
                item["note"] = str(note or "")
                item["updated"] = now
                found = True
        if found:
            _write_bookmarks(path, str(getattr(doc, "album_id", "") or ""), items,
                             _reader_doc_source(doc))
        return _ok(updated=found)
    except Exception as exc:
        return _fail(exc)


def bookmark_delete(handle, bookmark_id):
    """删除一条书签；删空后把书签文件一并删掉。"""
    try:
        doc = _reader_session(handle)
        path = _bookmark_file(doc)
        items = [item for item in _read_bookmarks(path) if item["id"] != str(bookmark_id)]
        if items:
            _write_bookmarks(path, str(getattr(doc, "album_id", "") or ""), items,
                             _reader_doc_source(doc))
        else:
            _remove_quietly(path)
        return _ok()
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 下载队列（下载页 + 任务页）
#
# 队列本体是 core.task_queue.TaskQueue（桌面版原样搬运），这里只做三件事：
#   1. 惰性建一个进程级单例，配置实时从 conf.yml 取（入队前界面已落盘）；
#   2. 入队后后台线程补任务名称 / 总页数；
#   3. 状态变化时通知 Kotlin（UI 刷新）与安卓下载前台服务（进度通知）。
# ---------------------------------------------------------------------------

_queue = None
_queue_lock = threading.Lock()

# 通知节流：Kotlin 侧 QueueBridge 会做合并，这里只管前台服务
_NOTIFY_MIN_INTERVAL = 1.0
_last_notify = 0.0
_notification_active = False


def _queue_instance():
    """取（必要时创建）进程级下载队列，创建时恢复上次未完成的任务。"""
    global _queue
    with _queue_lock:
        if _queue is None:
            from core import task_queue as tq
            queue = tq.TaskQueue(
                conf_provider=config.load_conf,
                log=lambda message: _logger.info("%s", message),
                t=_t,
                on_change=_queue_changed,
                on_finished=_queue_finished,
            )
            _queue = queue
            restored = queue.load()
            if restored:
                _logger.info(_t("log_queue_restored", count=restored))
            # 不在此启动调度线程：恢复出来的任务一律是「已暂停」，等用户点继续或
            # 直接入队时再启动（与桌面版一致，避免开屏就自动联网下载）
        return _queue


def _queue_changed():
    """队列变化回调（可能来自下载线程）：通知界面刷新，并同步前台服务通知。"""
    try:
        from java import jclass
        jclass("com.j2pmobile.android.QueueBridge").notifyChanged()
    except Exception:
        pass
    _sync_download_notification()


def _queue_finished():
    """任务进入终态（下载 / 合并 / 失败 / 取消）：通知界面刷新本地状态角标。"""
    try:
        from java import jclass
        jclass("com.j2pmobile.android.QueueBridge").notifyLibraryChanged()
    except Exception:
        pass



def _sync_download_notification():
    """把队列总体进度推给安卓下载前台服务（桌面无此能力，非安卓环境直接返回）。

    任何异常都不能往外冒：前台服务在后台启动受限（Android 12+ 抛
    ``ForegroundServiceStartNotAllowedException``）属于可预期情况，失败就等下一轮再试。
    """
    global _last_notify, _notification_active
    try:
        from java import jclass
    except ImportError:
        return
    try:
        queue = _queue
        if queue is None:
            return
        stats = queue.stats()
        busy = bool(stats.get("waiting") or stats.get("running"))
        service = jclass("com.j2pmobile.android.DownloadService")
        if not busy:
            if _notification_active:
                # 先清标记再停服务：停失败（后台限制）也不至于永远卡在「已激活」
                _notification_active = False
                try:
                    service.stop()
                except Exception:
                    pass
            return
        now = time.time()
        if _notification_active and now - _last_notify < _NOTIFY_MIN_INTERVAL:
            return
        _last_notify = now
        total = max(1, int(stats.get("total") or 0))
        ended = int(stats.get("done") or 0) + int(stats.get("failed") or 0) \
            + int(stats.get("canceled") or 0)
        percent = int(ended * 100 / total)
        text = "%d/%d · %d%%" % (ended, total, percent)
        try:
            if _notification_active:
                service.update(text, percent, 100)
            else:
                service.start("Clovera", text, 100)
                _notification_active = True
        except Exception:
            _notification_active = False
    except Exception:
        pass


def _task_json(task):
    """把一条任务转成界面要的字段（进度 / 速度 / 剩余时间由 Python 侧算好）。"""
    progress = task.progress()
    eta = task.eta
    return {
        "id": task.id,
        "seq": task.seq,
        "album_id": task.album_id,
        "source": getattr(task, "source", "jm") or "jm",
        "illust_type": getattr(task, "illust_type", None),
        "name": task.name or "",
        "mode": task.mode,
        "chapter": task.chapter_label(),
        "to_pdf": bool(task.to_pdf),
        "status": task.status,
        "pages_done": task.pages_done,
        "pages_total": task.pages_total,
        "progress": progress,
        "byte_rate": task.byte_rate,
        "bytes_done": task.bytes_done,
        "eta": eta,
        "error": task.error or "",
        "pdf_count": len(task.pdfs),
        "inflight": bool(task.inflight),
        "output_dir": task.output_dir or "",
    }


def queue_snapshot(keyword="", status="all", sort_key="added", desc=None, source="all"):
    """任务页快照：按关键词 / 状态 / 来源过滤并排序后的任务列表 + 各状态计数。"""
    try:
        from core import task_queue as tq
        queue = _queue_instance()
        tasks = queue.tasks()
        visible = tq.filter_tasks(tasks, keyword, status)
        source_key = str(source or "all").strip().lower()
        if source_key in ("jm", "pixiv"):
            visible = [
                task for task in visible
                if str(getattr(task, "source", "jm") or "jm").strip().lower() == source_key
            ]
        if desc is None:
            desc = tq.SORT_DESC_DEFAULT.get(sort_key, False)
        visible = tq.sort_tasks(visible, sort_key, bool(desc))
        return _ok(
            tasks=[_task_json(task) for task in visible],
            stats=queue.stats(),
            paused=queue.is_paused(),
            shown=len(visible),
            total=len(tasks),
        )
    except Exception as exc:
        return _fail(exc)


def _fetch_album(album_id):
    """取本子详情（含章节列表）；取不到时返回 None（由调用方决定报错还是兜底）。"""
    try:
        return _search_client_instance().get_album_detail(str(album_id))
    except Exception:
        return None


def _album_title(album, fallback=""):
    """任务的展示名称：多章节本子用「整本名」（系列名），单章就是本子名。"""
    if album is None:
        return ""
    from core import album_info
    try:
        return album_info.series_name(album)
    except Exception:
        return str(getattr(album, "name", "") or fallback)


def _expand_jobs(jobs, to_pdf, discard_images=False):
    """把界面给的任务描述展开成队列任务（单独下载按章节拆成多条）。

    单独下载必须先拿到章节列表（本子详情里就有），取不到时直接报错让用户重试；
    合并下载只有一条任务，取不到详情也能照常入队（下载时会再取一次）。
    """
    from core import task_queue as tq

    expanded = []
    for job in jobs:
        if not isinstance(job, dict):
            continue
        album_id = str(job.get("album_id") or "").strip()
        if not album_id:
            continue
        source = str(job.get("source") or "jm").strip().lower() or "jm"
        mode = tq.MODE_MERGE if str(job.get("mode") or "") == tq.MODE_MERGE else tq.MODE_SEPARATE
        if source != "jm":
            # 非禁漫：取 Provider 准备信息（详情 + 下载计划），恒定 1 个单元
            from core.providers import registry
            provider = registry.get(source)
            media = None
            target_id = album_id
            if source == "pixiv":
                ref = _parse_pixiv_ref(album_id)
                if ref is not None:
                    media, target_id = ref
            detail = provider.detail(target_id, media=media) if source == "pixiv" else provider.detail(target_id)
            plan = provider.download_plan(detail)
            title = str(plan.title or detail.title or target_id)
            expanded.append({
                "album_id": str(plan.id or target_id),
                "source": source,
                "mode": mode,
                "photo_ids": [],
                "photo_id": "",
                "name": title,
                "pages_total": int(plan.page_count or getattr(detail, "pages", 0) or 0),
                "album_chapters": 1,
                "illust_type": getattr(detail, "illust_type", None),
                "to_pdf": to_pdf,
                "discard_images": discard_images,
            })
            continue
        selected = [str(item).strip() for item in (job.get("photo_ids") or [])
                    if str(item).strip()]
        album = _fetch_album(album_id)
        # 整本章节数（入队时已取到本子详情）：任务据此决定「多章节」的整理方式，
        # 不必等下载时再查一次；取不到时留 0（按单章节处理）。
        chapters_total = len(album) if album is not None else 0

        if mode == tq.MODE_MERGE:
            expanded.append({
                "album_id": album_id,
                "source": "jm",
                "mode": tq.MODE_MERGE,
                "photo_ids": selected,
                "name": _album_title(album, album_id),
                "pages_total": int(getattr(album, "page_count", 0) or 0) if album else 0,
                "album_chapters": chapters_total,
                "to_pdf": to_pdf,
                "discard_images": discard_images,
            })
            continue

        chapters = _chapter_rows(album, selected)
        if not chapters:
            if album is None:
                raise ValueError("取本子章节列表失败，请检查网络后重试：%s" % album_id)
            raise ValueError("这个本子没有可下载的章节：%s" % album_id)
        title = _album_title(album, album_id)
        for photo_id, index, chapter_title in chapters:
            expanded.append({
                "album_id": album_id,
                "source": "jm",
                "mode": tq.MODE_SEPARATE,
                "photo_id": photo_id,
                "chapter_index": index,
                "chapter_title": chapter_title,
                "name": title,
                "album_chapters": chapters_total,
                "to_pdf": to_pdf,
                "discard_images": discard_images,
            })
    return expanded


def queue_enqueue(jobs_json):
    """把一批下载任务加入队列，返回真正新增与重复的本子 ID 列表。

    ``jobs_json`` 是任务描述的 JSON 数组，每项形如::

        {"album_id": "1482803", "mode": "merge"|"separate", "photo_ids": ["1482805"]}

    - ``mode="separate"``：按章节各建一条任务（``photo_ids`` 空 = 整本都下）；
    - ``mode="merge"``：整本只建一条任务（``photo_ids`` 空 = 整本都下）。

    是否生成 PDF 按**入队时** conf.yml 里的 ``app.to_pdf`` 快照（界面在入队前已落盘）；
    「不保留图片」（``app.discard_images``）同样在此快照 —— 它只在生成了 PDF 的前提下
    才会真的把图片目录清掉（见 core.task_queue），因此与「生成 PDF」是绑定的。
    """
    try:
        jobs = json.loads(jobs_json) if jobs_json else []
        if not isinstance(jobs, list):
            raise ValueError("jobs must be a JSON array")
        conf = config.load_conf()
        app_conf = conf.get("app") or {}
        to_pdf = bool(app_conf.get("to_pdf", True))
        discard_images = bool(app_conf.get("discard_images", False)) and to_pdf
        expanded = _expand_jobs(jobs, to_pdf, discard_images)
        if not expanded:
            raise ValueError("请先输入至少一个本子 ID")
        from core import task_queue as tq_mod
        queue = _queue_instance()
        added, duplicated = queue.enqueue(expanded)
        # 入队后立刻把「实际入队的形态」写进日志：合并整本 1 条 / 按章节单独 N 条。
        # 用户一眼就能看出这次到底排了什么（也便于发现模式判断出岔子的情况）。
        if added:
            merged = [job for job in expanded if job.get("mode") == tq_mod.MODE_MERGE]
            if merged:
                _logger.info(_t("log_enqueued_merge", ids="、".join(added)))
            else:
                _logger.info(_t("log_enqueued_separate", ids="、".join(added),
                               count=len(expanded)))
        return _ok(added=added, duplicated=duplicated)
    except Exception as exc:
        return _fail(exc)


def queue_control(action, task_id=""):
    """队列操作：暂停 / 继续 / 重试 / 取消 / 移除单条，以及暂停全部 / 继续全部 / 取消全部 / 清空已完成。"""
    try:
        queue = _queue_instance()
        action = str(action or "")
        task_id = str(task_id or "")
        if action == "pause_all":
            queue.pause_all()
            return _ok(applied=True)
        if action == "resume_all":
            queue.resume_all()
            queue.start()          # 若此前没有调度线程（例如刚恢复队列），这里补上
            return _ok(applied=True)
        if action == "cancel_all":
            return _ok(applied=True, count=queue.cancel_all())
        if action == "clear_finished":
            return _ok(removed=queue.clear_finished())
        if action == "reconfigure":
            # 并发数等配置刚改过：立刻重新分配调度线程数（无需重启）
            queue.reconfigure()
            return _ok(applied=True)
        handlers = {
            "pause": queue.pause_task,
            "resume": queue.resume_task,
            "retry": queue.retry_task,
            "cancel": queue.cancel_task,
            "remove": queue.remove_task,
            # 合并失败后的两个专属动作：只重跑合并 / 放弃合并保留分章产物
            "merge_retry": queue.merge_retry,
            "merge_skip": queue.merge_skip,
        }
        handler = handlers.get(action)
        if handler is None:
            raise ValueError("unknown queue action: %s" % action)
        return _ok(applied=bool(handler(task_id)))
    except Exception as exc:
        return _fail(exc)


def queue_batch(action, ids_json):
    """对多选的一批任务统一执行动作（任务中心的批量暂停 / 继续 / 取消）。

    ``action`` 取 ``pause`` / ``resume`` / ``cancel``；``ids_json`` 是任务 ID 的
    JSON 数组。返回实际生效的条数。
    """
    try:
        queue = _queue_instance()
        ids = json.loads(ids_json) if ids_json else []
        if not isinstance(ids, list):
            raise ValueError("ids must be a JSON array")
        ids = [str(item) for item in ids if str(item).strip()]
        handler = {
            "pause": queue.pause_many,
            "resume": queue.resume_many,
            "cancel": queue.cancel_many,
        }.get(str(action or ""))
        if handler is None:
            raise ValueError("unknown batch action: %s" % action)
        return _ok(count=handler(ids))
    except Exception as exc:
        return _fail(exc)


def open_path(path):
    """用系统默认方式打开文件 / 文件夹（任务卡片「打开文件夹」）。"""
    try:
        from core import platform_bridge
        target = str(path or "").strip()
        if not target:
            raise ValueError("路径为空")
        if not platform_bridge.open_path(target):
            raise OSError("没有可用来打开该文件的应用")
        return _ok()
    except Exception as exc:
        return _fail(exc)


def queue_shutdown():
    """退出前落盘并停止调度线程（由 Kotlin 在合适时机调用）。"""
    try:
        if _queue is not None:
            _queue.shutdown()
        return _ok()
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 云同步（移动端「同步」页）
#
# 本地数据仍在 core.collection 的加密文件里；这里只提供三件事：
#   1. 导出本地快照（含「是否损坏」标记，供界面禁用本地操作）；
#   2. 把云端数据合并 / 覆盖到本地；
#   3. 清除本地数据。
# 同步账号（网站账号）的登录态单独加密存于 config/sync.dat，与 jmcomic 账号无关。
# ---------------------------------------------------------------------------

_SYNC_SESSION_FILENAME = "sync.dat"


def _sync_session_path():
    return os.path.join(config.config_dir(), _SYNC_SESSION_FILENAME)


def sync_local_snapshot():
    """本地应用数据快照（云端结构）+ 数量 + 是否损坏。"""
    try:
        from core import collection
        return _ok(**collection.snapshot())
    except Exception as exc:
        return _fail(exc)


def sync_apply_cloud(mode, cloud_json):
    """把云端数据合并 / 覆盖到本地（mode: merge / overwrite）。"""
    try:
        from core import collection
        cloud = json.loads(cloud_json) if cloud_json else {}
        return _ok(**collection.apply_cloud(str(mode or "merge"), cloud))
    except Exception as exc:
        return _fail(exc)


def sync_clear_local():
    """清除本地的浏览记录与标签收藏。"""
    try:
        from core import collection
        return _ok(**collection.clear_local())
    except Exception as exc:
        return _fail(exc)


def sync_session_load():
    """读取同步账号（网站账号）的登录态；未登录时 ``logged_in=False``。"""
    try:
        from core import account as secure
        data = secure.read_secure(_sync_session_path()) or {}
        if not isinstance(data, dict):
            data = {}
        token = str(data.get("token") or "")
        return _ok(logged_in=bool(token), token=token, user=data.get("user") or None)
    except Exception as exc:
        return _fail(exc)


def sync_session_save(token, user_json):
    """保存同步账号的登录态（token + 用户资料，加密落盘）。"""
    try:
        from core import account as secure
        user = json.loads(user_json) if user_json else None
        secure.write_secure(_sync_session_path(), {"token": str(token or ""), "user": user})
        return _ok()
    except Exception as exc:
        return _fail(exc)


def sync_session_clear():
    """清除同步账号的登录态（退出登录）。"""
    try:
        try:
            os.remove(_sync_session_path())
        except OSError:
            pass
        return _ok()
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# 画师订阅与更新追踪（Task 4.9 增强 D）
# ---------------------------------------------------------------------------

def subscriptions_list():
    """已订阅画师列表（含未读新作预览）。"""
    try:
        from core import subscriptions
        return _ok(artists=_jsonable(subscriptions.list_artists()), source="pixiv")
    except Exception as exc:
        return _fail(exc)


def subscriptions_subscribe(uid, name="", image="", source="pixiv"):
    """订阅一个画师（已订阅则补齐昵称/头像）。"""
    try:
        from core import subscriptions
        artist = subscriptions.subscribe(uid, name=name, image=image, source=source)
        return _ok(artist=_jsonable(artist), source="pixiv")
    except Exception as exc:
        return _fail(exc)


def subscriptions_unsubscribe(uid, source="pixiv"):
    """取消订阅一个画师。"""
    try:
        from core import subscriptions
        removed = subscriptions.unsubscribe(uid, source=source)
        return _ok(removed=removed, source="pixiv")
    except Exception as exc:
        return _fail(exc)


def subscriptions_clear_new(uid="", source="pixiv"):
    """清除「有新作」标记（``uid`` 为空 = 全部画师）。"""
    try:
        from core import subscriptions
        cleared = subscriptions.clear_new(uid=uid, source=source)
        return _ok(cleared=cleared, source="pixiv")
    except Exception as exc:
        return _fail(exc)


def subscriptions_check(force=False):
    """按节流检查全部订阅画师的新作（失败静默），返回最新列表与摘要。"""
    try:
        from core import subscriptions
        summary = subscriptions.check_all(conf=config.load_conf(), force=bool(force))
        return _ok(artists=_jsonable(subscriptions.list_artists()),
                   summary=summary, source="pixiv")
    except Exception as exc:
        return _fail(exc)


# ---------------------------------------------------------------------------
# Pixiv 系列页（Task 5.3）：插画/漫画系列与小说系列
# ---------------------------------------------------------------------------

def pixiv_series(kind, series_id, page=1, last_order=0):
    """系列页数据：``kind=illust`` 用 ``/ajax/series/{id}``；
    ``kind=novel`` 用 ``/ajax/novel/series/{id}`` 元数据 + ``series_content`` 章节（10/页）。"""
    try:
        client = _provider("pixiv").client(config.load_conf())
        source_kind = str(kind or "illust").strip().lower()
        sid = str(series_id or "").strip()
        if source_kind in ("illust", "illusts", "manga", "artwork"):
            data = client.illust_series(sid, p=page)
            data["kind"] = "illust"
        elif source_kind in ("novel", "novels"):
            data = client.novel_series(sid)
            content = client.novel_series_content(sid, limit=10, last_order=last_order)
            data.update(content)
            data["kind"] = "novel"
        else:
            raise ValueError("不支持的系列类型：%s" % kind)
        return _ok(**(_jsonable(data)), source="pixiv")
    except Exception as exc:
        return _fail(exc)


