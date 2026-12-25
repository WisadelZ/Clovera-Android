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
"""下载层：把界面配置翻译成 jmcomic 选项，处理下载产物与邮件推送，
并提供「需要登录态」的接口（收藏 / 签到）所用的会话级登录客户端。

安卓端改造（第 3 步）：

1. **HTTP 后端固定为 requests** —— 安卓没有可用的 ``curl_cffi``（只有占位模块），
   桌面实证站点不校验 TLS 指纹，因此也不需要 ``impersonate``。
2. **图片交给原生解码 / 解扰** —— 站点下发打乱存放的 WebP，而 Chaquopy 的 Pillow
   没有 WebP 支持，jmcomic 默认的「Pillow 解码 + 分条还原」在安卓上不可用：
   - 关掉 ``download.image.decode`` 并保持原后缀，让下载阶段纯字节落盘、不过 Pillow；
   - 挂一个 ``after_image`` 插件，在每张图落盘后用 Kotlin 原生
     ``ImageBridge`` 完成「解码 + 解扰 → JPEG」，**写回同一个文件名**（不改名！），
     后续 img2pdf 插件按内容识别、照样合成 PDF。

   ⚠️ **不要**把落盘文件改名成 ``.jpg``：jmcomic 的「已下好」判定用**原后缀**算路径
   （``00001.webp``），一改名缓存就永远命中不了，暂停继续 / 失败重试会整本重下。
3. **取封面改用 requests** —— 安卓上 ``urllib`` 的 CA 信任链不稳，改用自带
   certifi 的 requests，取不到封面只是降级，不影响主流程。
4. **网络请求统一走 ``core/net.py``** —— jmcomic 选项注入应用内代理，
   封面 / 评论探活 / 就绪探测等直连辅助函数统一改用 ``net.make_session``，
   关闭代理时显式直连，不被系统/环境代理接管。
"""

import copy
import os
import re
import smtplib
import threading
from concurrent.futures import ThreadPoolExecutor

import jmcomic
import yaml

from core import account, net, pdf_metadata, platform_bridge, progress_plugin  # noqa: F401  (导入即注册插件)
from core.config import load_conf, resolve_path
from utils.helpers import clamp

# 本子网页链接固定使用 18comic.vip：其余镜像域名只支持下载，浏览器直接访问会被拦截
SITE_DOMAIN = "18comic.vip"

# dir_rule 未配置时的兜底规则（与 jmcomic 默认一致：图片存放在 base_dir/<章节名>）
DEFAULT_FILENAME_RULE = "Pname"

# PDF 插件 key：本工具插件会把元数据写进 PDF；img2pdf 为旧配置里的 key，一并识别并替换
PDF_PLUGIN_KEYS = (pdf_metadata.PLUGIN_KEY, "img2pdf")

# 封面缩略图尺寸后缀：与网站搜索列表一致，3:4 竖版
COVER_SIZE = "_3x4"

# 图片 CDN 会拒绝空 User-Agent（返回 403），取图时显式带一个
COVER_HEADERS = {"User-Agent": "Mozilla/5.0"}

# 批量取封面图时的并发线程数
COVER_WORKERS = 8

# 详情页「预览前 5 页」最多取几张
PREVIEW_LIMIT = 5

# 预览页的取图并发（详情页首屏速度的主要来源：串行时 5 页要等 5 个网络来回）
PREVIEW_WORKERS = 5

# jmcomic 请求的超时（秒）。
#
# 【为什么必须显式给】jmcomic 的 requests 后端默认不传 ``timeout``，requests 收到
# ``timeout=None`` 就是「永不超时」。实测站点的网页域名与「永久网域」都会出现
# 连接被重置 / 无响应的情况，一旦碰上，整条请求链会**永久挂住**——界面上就是
# 「按钮一直灰着，既不成功也不报错」。
#
# 【为什么必须是数字而不是 (连接, 读取) 元组】jmcomic 的 option 会经 YAML 序列化一轮，
# 元组会被变成 list，而 requests 只认「元组」或「数字」，收到 list 会直接抛
#   ValueError: Timeout value connect was [10, 30], but it must be an int, float or None.
# 于是**所有**请求（连 /setting 都发不出去）全部失败 —— v2.6.1 曾因此整包不可用，
# 务必不要再写成元组。
#
# 取值说明：同一个数字会同时用作连接超时与读取超时。15 秒既能让不通的域名较快跳过，
# 也远大于正常下载时「两次数据之间」的间隔（正常是毫秒级），不会误伤大图下载。
REQUEST_TIMEOUT = 15

# 网页端（HTML）域名：jmcomic 的永久网域解析（jm365.work）实测不稳，改从发布页取列表
_PUB_URL = "https://jmcomicgo.org"
_PUB_HEADERS = {"User-Agent": "Mozilla/5.0"}

# 探测网页域名用的「评论接口」与空数据（未登录 + 不存在的本子，服务端只会回 JSON 提示）
_COMMENT_PATH = "/ajax/album_comment"
_COMMENT_PROBE_DATA = {"video_id": "0", "comment": "", "originator": "", "status": "true"}
# 探测用的短超时（探不动的域名要尽快跳过，别把首次发评论拖到几十秒）。
# 这里是**直接调 requests**，所以 (连接, 读取) 元组是合法的；只有经 jmcomic option
# 下发的超时才必须是数字（见 REQUEST_TIMEOUT 的说明）。
_PROBE_TIMEOUT = (3, 6)

# 本会话的网页域名：候选列表（取自发布页）与「实测能发评论」的可用列表（顺序可被调整）
_web_candidates_cache = None
_web_usable_cache = None

# 预览图重新编码时的 JPEG 质量（站点图片本身是打乱的，必须重排后重编码）
PREVIEW_QUALITY = 92

# 原生转码插件的 key（after_image 分组）
NATIVE_IMAGE_PLUGIN_KEY = "jm2pdf_native_image"
# 原生转码输出的 JPEG 质量（与原桌面版 download.image.suffix: .jpg 的落盘质量一致）
NATIVE_JPEG_QUALITY = 90


def album_url(album_id, domain=SITE_DOMAIN):
    """拼接本子在网站上的链接，便于在界面里跳转查看。"""
    return jmcomic.JmcomicText.format_album_url(str(album_id), domain)


def _image_domain_for(album_id):
    """按本子 ID **稳定地**挑一个图片 CDN 域名（同一个本子永远得到同一个域名）。

    不能沿用 jmcomic 的默认行为：它在 ``DOMAIN_IMAGE_LIST`` 里 ``random.choice``，同一个本子
    每次拿到的封面 URL 都不一样。Kotlin 侧的封面缓存是按 URL 作键的，于是**永远命中不了** ——
    每次进榜单 / 收藏 / 浏览记录 / 详情页都要把满屏封面重新下一遍（表现为「满屏占位底框」），
    也白白多耗流量。这里按 ID 取模选域名：URL 稳定可缓存，同时仍把负载分散到各个 CDN。
    """
    # 排序后再取模：jmcomic 的域名列表在导入时是打乱过的，排一下序能让「本子 → 域名」
    # 的映射跨进程也稳定（否则重启后同一本子的封面 URL 会变，缓存又白费一次）。
    domains = sorted(getattr(jmcomic.JmModuleConfig, "DOMAIN_IMAGE_LIST", None) or [])
    if not domains:
        return None
    try:
        index = int(str(album_id).strip()) % len(domains)
    except (TypeError, ValueError):
        index = 0
    return domains[index]


def cover_url(album_id, size=COVER_SIZE):
    """拼接封面图 URL（只拼地址，不下载）。

    必须显式传入确定的图片域名，理由见 :func:`_image_domain_for`。
    """
    return jmcomic.JmcomicText.get_album_cover_url(
        str(album_id), image_domain=_image_domain_for(album_id), size=size
    )


def fetch_image_bytes(url, conf=None):
    """按 URL 取图片字节，供界面控件直接显示（只在内存中，不落盘）；失败返回 None。

    走统一网络层（``core/net.make_session``：应用内代理 + trust_env=False，关闭代理时显式直连）；
    ``conf`` 为空时读取当前配置。
    """
    if not url:
        return None
    session = None
    try:
        if conf is None:
            conf = load_conf()
        session = net.make_session(conf, headers=COVER_HEADERS, timeout=15)
        resp = session.get(url)
        if resp.status_code != 200:
            return None
        # 不存在的资源会返回 200 + 空响应，这里按失败处理
        return resp.content or None
    except Exception:      # 图片只是界面的点缀，任何异常都不应影响主流程
        return None
    finally:
        if session is not None:
            session.close()


def fetch_cover(album_id, size=COVER_SIZE, conf=None):
    """取封面图字节，供界面控件直接显示（只在内存中，不落盘）；失败返回 None。"""
    return fetch_image_bytes(cover_url(album_id, size), conf=conf)


# 图片字节的魔数 → 后缀（封面落盘时按真实格式命名，避免扩展名与内容不符）
_IMAGE_MAGIC = (
    (b"\xff\xd8\xff", ".jpg"),
    (b"\x89PNG\r\n\x1a\n", ".png"),
    (b"GIF8", ".gif"),
    (b"BM", ".bmp"),
)


def image_suffix(data):
    """按字节魔数判断图片后缀（认不出时按 JPEG 处理）。"""
    if not data:
        return ".jpg"
    for magic, suffix in _IMAGE_MAGIC:
        if data.startswith(magic):
            return suffix
    if data[:4] == b"RIFF" and data[8:12] == b"WEBP":
        return ".webp"
    return ".jpg"


def fetch_full_cover(album_id, conf=None):
    """取**整本**封面图字节（站点完整封面，不是列表用的 3:4 缩略图）；失败返回 None。"""
    return fetch_image_bytes(cover_url(album_id, size=""), conf=conf)


def cover_jpeg_bytes(album_id, quality=NATIVE_JPEG_QUALITY, conf=None):
    """取整本封面并重编码成 JPEG 字节（站点封面可能是 WebP）；失败返回 None。

    供「合并下载」把封面写进 PDF 第一页与图片文件夹的 ``cover.*`` ——
    详情页、资源管理器与 PDF 首页因此看到的是**同一张**封面。
    """
    data = fetch_full_cover(album_id, conf=conf)
    if not data:
        return None
    return platform_bridge.to_jpeg_bytes(data, quality)


# 并发取章节详情时的工作线程数（响应很小，并发只为省网络来回）
CHAPTER_INFO_WORKERS = 8

# 章节详情（标题 + 页数）的**进程内缓存**：{章节ID: {"title", "pages"}}。
#
# 为什么要有：详情页要它补章节标题、阅读器的章节列表要它、合并下载要它算总页数 ——
# 三处各取一次就是三倍请求。缓存后第二处起零开销（用户反馈「进详情页看过之后，
# 阅读器里还要重新加载章节列表」正是缺了这个共享缓存）。
_chapter_info_cache = {}
_CHAPTER_INFO_CACHE_MAX = 800


def cached_chapter_info(photo_id):
    """读缓存里某一章的标题与页数；没有则返回 None。"""
    return _chapter_info_cache.get(str(photo_id))


def fetch_chapter_infos(photo_ids, workers=CHAPTER_INFO_WORKERS):
    """并发取若干章节的详情，返回 ``{章节ID: {"title": 章节名, "pages": 页数}}``。

    站点对本子的章节列表**常常只给序号**（真正的章节名要查一次章节详情才有），
    而合并下载的总页数也要逐章查。这里一次性并发取回，供三处复用：

    - 详情页：把「只有序号」的章节列表补上标题（选章弹窗因此显示章节名）；
    - 阅读器：章节列表（标题 + 页数）一次取好，之后打开不再联网；
    - 合并下载：提前算出总页数（进度条因此不会长期「页数未知」）。

    结果**按章节 ID 缓存**（见 :data:`_chapter_info_cache`），重复调用直接命中。
    取不到的章节跳过，绝不影响主流程。
    """
    ids = []
    for item in (photo_ids or []):
        key = str(item).strip()
        if key and key not in ids:
            ids.append(key)
    if not ids:
        return {}
    cached = {pid: _chapter_info_cache[pid] for pid in ids
              if pid in _chapter_info_cache}
    missing = [pid for pid in ids if pid not in cached]
    if not missing:
        return cached

    from core import config as config_mod
    client = build_option(config_mod.load_conf(), with_login=False).new_jm_client()

    def load(photo_id):
        try:
            photo = client.get_photo_detail(photo_id, fetch_album=False,
                                            fetch_scramble_id=False)
            return photo_id, {
                "title": str(getattr(photo, "name", "") or ""),
                "pages": int(len(photo) or 0),
            }
        except Exception:
            return photo_id, None

    infos = dict(cached)
    with ThreadPoolExecutor(max_workers=max(1, min(workers, len(missing)))) as pool:
        for photo_id, info in pool.map(load, missing):
            if info:
                infos[photo_id] = info
                _chapter_info_cache[photo_id] = info
                while len(_chapter_info_cache) > _CHAPTER_INFO_CACHE_MAX:
                    _chapter_info_cache.pop(next(iter(_chapter_info_cache)))
    return infos


def fetch_full_album(album_id):
    """按「第一章的章节 ID」重取一次本子详情。

    站点对系列本子的资料是**逐章**返回的：实测查第 1 章标签齐全
    （``['韩漫','女性向','连载中','中文']``），查第 8 章标签为空。
    因此要拿「整本」的完整资料（标签 / 作者 / 总页数 / 章节列表）时，
    必须按第一章的 ID 再查一次。
    """
    client = build_option(config.load_conf(), with_login=False).new_jm_client()
    return client.get_album_detail(str(album_id))


def fetch_covers(items, workers=COVER_WORKERS, conf=None):
    """并发给条目列表补上封面字节（只在内存中，不落盘）；取不到的项保持 None。"""
    pending = [item for item in items if not item.get("cover")]
    if not pending:
        return
    if conf is None:
        conf = load_conf()
    with ThreadPoolExecutor(max_workers=workers) as pool:
        covers = list(pool.map(lambda item: fetch_cover(item["id"], conf=conf), pending))
    for item, cover in zip(pending, covers):
        item["cover"] = cover


def needs_login_to_view(error):
    """服务端是否明确表示「本子取不到」——这种本子可能只对登录用户可见。

    这是唯一值得用登录态重试的情况；网络抖动等其它错误一律交给用户重试，
    避免无谓地消耗下载额度。
    """
    return isinstance(error, jmcomic.MissingAlbumPhotoException)


def fetch_preview_images(conf, album_id, limit=PREVIEW_LIMIT):
    """取本子第一话的前几页图片，供详情页预览。

    返回 ``[{"data": 图片字节, "size": (宽, 高)}, ...]``；站点上的图片是打乱存放的，
    这里按 jmcomic 的分条规则还原（未打乱的直接用原始字节），全程只在内存中处理。
    单页取不到就跳过，一页都没取到时抛出异常，由调用方提示。

    预览属于取图流程，默认不带登录态，避免白白消耗下载额度；只有服务端明确
    表示本子取不到时，才用登录态再试一次。
    """
    try:
        return _fetch_preview_images(conf, album_id, limit, with_login=False)
    except Exception as exc:
        if not (needs_login_to_view(exc) and account.is_logged_in()):
            raise
    return _fetch_preview_images(conf, album_id, limit, with_login=True)


def _fetch_preview_images(conf, album_id, limit, with_login):
    client = build_option(conf, with_login=with_login).new_jm_client()
    photo = client.get_album_detail(album_id)[0]
    client.check_photo(photo)              # 补全图片 URL 等信息

    # 前几页**并发**取：原先是一页一页串行，详情页要等 limit 个网络来回；并发后总耗时≈最慢那一页。
    # 完成顺序是乱的，所以按下标回填、最后仍按页号输出。
    indexes = list(range(min(limit, len(photo))))
    pages = [None] * len(indexes)
    errors = [None] * len(indexes)
    if indexes:
        with ThreadPoolExecutor(max_workers=min(PREVIEW_WORKERS, len(indexes))) as pool:
            futures = [(i, pool.submit(fetch_page_image, client, photo.getindex(i)))
                       for i in indexes]
            for i, future in futures:
                try:
                    pages[i] = future.result()
                except Exception as exc:   # 个别页失败不影响其余几页
                    errors[i] = exc
    result = [page for page in pages if page is not None]
    if not result:
        first_error = next((err for err in errors if err is not None), None)
        raise first_error if first_error is not None else ValueError("没有取到预览图片")
    return result


def fetch_page_image(client, detail):
    """取一页图片并解密，返回 ``{"data": 字节, "size": (宽, 高)}``。

    供详情页预览与在线浏览共用；只在内存中处理，不落盘。
    解码与解扰都交给 :mod:`core.platform_bridge`（安卓走 Kotlin 原生）。
    """
    content = client.get_jm_image(detail.download_url).content
    if not content:
        raise ValueError("图片响应为空")
    num = jmcomic.JmImageTool.get_num_by_detail(detail)
    return platform_bridge.decode_image_bytes(content, num, PREVIEW_QUALITY)


# ---------------------------------------------------------------------------
# 原生图片转码插件：下载落盘后立刻把原始图片（含 WebP、且是打乱的）换成标准 JPEG
# ---------------------------------------------------------------------------

def is_jpeg_page(path):
    """这一页是不是**已转码好的 JPEG**（下载完整性校验用：完好的页面必定是 JPEG）。"""
    return _is_jpeg_file(path)


def _is_jpeg_file(path):
    """文件内容是不是 JPEG（只看魔数，读 3 个字节，代价可忽略）。"""
    try:
        with open(path, "rb") as file:
            return file.read(3) == b"\xff\xd8\xff"
    except OSError:
        return False


def _transcode_downloaded_image(image):
    """把一张刚下载的图片**就地**换成「解码 + 解扰」后的 JPEG（**文件名保持不变**）。

    - 站点图片是横向切条打乱的，切块数由 jmcomic 的 ``get_num_by_detail`` 算出；
    - 写进同目录的临时文件再原子替换，保证不会留下半个文件。

    【为什么**不能**改成 ``同名 .jpg``】jmcomic 判断「这张图已下好」用的是
    ``decide_image_filepath``（按**原后缀**算路径，例如 ``00001.webp``）。
    早前的实现把文件改名成了 ``00001.jpg``，于是下一轮 ``image.exists`` 永远是 False
    —— 暂停继续 / 失败重试时**整本重新下载**（几千页的漫画尤其致命）。
    这里保持原文件名、只替换内容：缓存照常命中，img2pdf 也按**内容**识别（已实测：
    ``.webp`` 名字里装 JPEG，img2pdf 照样正确合成一页）。
    """
    path = getattr(image, "save_path", "") or ""
    if not path or not os.path.isfile(path):
        return False
    if _is_jpeg_file(path):
        return True                     # 内容已是 JPEG（含续传时的缓存命中）：不必再转
    num = jmcomic.JmImageTool.get_num_by_detail(image)
    tmp = path + ".jm2pdf-native"
    if not platform_bridge.transcode_and_descramble(path, tmp, NATIVE_JPEG_QUALITY, num):
        _remove_quietly(tmp)
        return False
    os.replace(tmp, path)               # 同名替换：路径不变，缓存因此仍然有效
    return True


def _remove_quietly(path):
    try:
        os.remove(path)
    except OSError:
        pass


class _NativeImagePlugin(jmcomic.JmOptionPlugin):
    """after_image 钩子：用平台层把刚下载的图片转成标准 JPEG。"""

    plugin_key = NATIVE_IMAGE_PLUGIN_KEY
    plugin_dependencies = ()

    def invoke(self, image=None, **kwargs):
        if image is None:
            return
        try:
            _transcode_downloaded_image(image)
        except Exception:      # 单张图失败不能影响下载主流程
            self.log("原生转码失败：%s" % getattr(image, "save_path", ""), "error")


jmcomic.JmModuleConfig.register_plugin(_NativeImagePlugin)


# ---------------------------------------------------------------------------
# 章节级下载（v2.6.2 起）：本子可以只下选中的章节，产物先落「暂存目录」再整理
# ---------------------------------------------------------------------------

# 任务下载统一使用的目录规则：一章节一文件夹（天然布局，便于下载完成后统一改名 / 合并）
JOB_DIR_RULE = "Bd_Pname"

# 暂存目录前缀（点号开头：资源管理器扫描时跳过，不打扰用户）
STAGE_PREFIX = ".jm2pdf-stage-"


class SelectiveAlbumDownloader(jmcomic.JmDownloader):
    """只下载本子里被选中的章节。

    jmcomic 默认会把整个本子的章节都走一遍（未选中的章节也会各打一次章节详情接口）。
    这里重写 ``do_filter``：章节仍按 ``thread_photo`` 并发下载，但只对选中的章节开跑，
    既省请求也不改变并发策略。
    """

    def __init__(self, option, photo_ids=None):
        super().__init__(option)
        self._selected = {str(item) for item in (photo_ids or [])}

    def do_filter(self, detail):
        if not self._selected or not detail.is_album():
            return detail
        return [photo for photo in detail if str(photo.photo_id) in self._selected]

    def download_by_album_detail(self, album):
        album.save_path = self.option.dir_rule.decide_album_root_dir(album)
        self.before_album(album)
        if album.skip:
            return
        self.execute_on_condition(
            iter_objs=album,
            apply=self.download_by_photo_detail,
            count_batch=self.option.decide_photo_batch_count(album),
        )
        self.after_album(album)


def download_chapters(album_id, option, photo_ids=None):
    """按「先整本取详情、再只下选中章节」的方式下载，返回 ``(album, downloader)``。

    ``photo_ids`` 为空表示整本都要。这条路径与 ``jmcomic.download_album`` 等价，
    只是把章节过滤交给 :class:`SelectiveAlbumDownloader`。

    **不在这里抛「部分失败」异常**（官方 ``api.download_album`` 会抛）：失败清单要留给
    调用方先取出、清掉那几张半成品，再决定怎么报错 —— 这样「重试」只会重新下载失败的
    那几张，而不是整本重来。
    """
    downloader = SelectiveAlbumDownloader(option, photo_ids)
    album = downloader.download_album(str(album_id))
    return album, downloader


def download_one_chapter(photo_id, option):
    """下载单个章节，返回 ``(photo, downloader)``（单独下载时一个任务就一个章节）。

    这里把官方的 ``check_exception`` 关掉：同样是为了先拿到 ``download_failed_image``
    （失败的那几张图片），清掉它们的半成品文件后再由任务队列统一报错。
    """
    result = option.download_photo(str(photo_id), check_exception=False)
    return result.detail, result.downloader


def download_failures(downloader):
    """汇总本轮下载的失败：``(失败图片的落盘路径, 失败章节的展示名)``。

    jmcomic 把失败记在两个清单里：
    - ``download_failed_image``：单张图片失败（多半留下一个写坏的残file）；
    - ``download_failed_photo``：整章失败（章节详情取不到等），这一章一页都没下。

    **两个都要报**：只报图片会漏掉整章失败，任务就可能「看似成功、实则整章缺页」。
    """
    images, chapters = [], []
    try:
        for item in (getattr(downloader, "download_failed_image", None) or []):
            image = item[0] if isinstance(item, (tuple, list)) else item
            path = str(getattr(image, "save_path", "") or "")
            if path and os.path.isfile(path) and path not in images:
                images.append(path)
    except Exception:
        pass
    try:
        for item in (getattr(downloader, "download_failed_photo", None) or []):
            photo = item[0] if isinstance(item, (tuple, list)) else item
            label = str(getattr(photo, "name", "") or getattr(photo, "photo_id", "") or "?")
            if label not in chapters:
                chapters.append(label)
    except Exception:
        pass
    return images, chapters


def failed_image_paths(downloader):
    """只取「本轮失败图片」的落盘路径（``download_failures`` 的简化版）。"""
    return download_failures(downloader)[0]


def stage_pdf_path(folder):
    """章节暂存目录对应的 PDF 路径（插件把 PDF 写在图片文件夹的同级、同名）。"""
    folder = str(folder or "")
    return os.path.join(os.path.dirname(folder), os.path.basename(folder) + ".pdf")


def pdf_filename_rule(dir_rule_dsl):
    """由下载目录规则推导 PDF 文件名规则，取目录规则的最后一段。

    dir_rule 的最后一段就是图片文件夹的名字，PDF 用同一规则命名后，
    按名称排序时 PDF 与其图片文件夹会紧挨在一起。
    """
    segments = [seg.strip() for seg in re.split(r"[/_]", (dir_rule_dsl or "").strip())]
    segments = [seg for seg in segments if seg]
    if not segments or segments[-1] == "Bd":
        return DEFAULT_FILENAME_RULE
    return segments[-1]


def build_option(conf, with_login=True, progress=False, impl=None,
                 save_dir=None, dir_rule_dsl=None, to_pdf=None):
    """根据界面配置构建 jmcomic Option。

    app 段的下载目录、并发数、是否生成 PDF 会覆盖 option 段中的同名项；
    登录信息由 :mod:`core.account` 加密保存，``with_login=True`` 时取运行时凭据
    注入登录插件（读元数据、收藏等需要身份的场景）。

    ``with_login=False`` 用于取图流程（下载 / 预览 / 在线浏览）：站点会按登录
    身份统计下载额度，因此这些流程默认不带登录态，只有本子确实需要登录时才改用它。

    ``progress=True`` 时额外注入 :mod:`core.progress_plugin` 的进度插件
    （任务队列用它统计每个任务的页数进度）。

    ``impl`` 指定客户端实现（``api`` / ``html``）；为 None 时沿用配置里的默认值。
    发布评论等只有网页端实现支持的接口需要传 ``"html"``。

    下面三个参数供**下载任务**按任务覆盖（不改用户配置，只影响这一次调用）：

    - ``save_dir``：图片与 PDF 的落盘根目录（任务用「暂存目录」，下载完再整理到最终位置）；
    - ``dir_rule_dsl``：强制目录规则（任务固定用 ``Bd_Pname``，保证「一章节一文件夹」的
      天然布局，便于下载完成后统一改名 / 合并）；
    - ``to_pdf``：是否生成 PDF（按任务入队时的开关快照走，而不是运行时再读配置）。
    """
    app_conf = conf.get("app") or {}
    download_dir = os.path.normpath(save_dir) if save_dir else \
        resolve_path(app_conf.get("download_dir"))
    data = copy.deepcopy(conf.get("option") or {})

    # 安卓端固定 requests 后端（没有可用的 curl_cffi）
    data.setdefault("client", {}).setdefault("postman", {})["type"] = "requests"
    if impl:
        data.setdefault("client", {})["impl"] = impl

    # 所有 jmcomic 请求都必须带上超时，否则一旦连接被静默丢弃就会永久挂住（见 REQUEST_TIMEOUT）
    meta_data = data.setdefault("client", {}).setdefault("postman", {}).setdefault("meta_data", {})
    meta_data.setdefault("timeout", REQUEST_TIMEOUT)

    # 应用内代理（core/net.py）：启用时让 jmcomic 的请求走指定代理（http:// 或 socks5h://）；
    # 关闭时写显式直连策略，覆盖 jmcomic 默认探测到的系统代理（ProxyBuilder.system_proxy()）。
    # 配置非法时同样退回直连，避免把坏代理传进 jmcomic（设置页保存前会先校验并拒绝）。
    try:
        proxies = net.proxy_for_requests(conf)
    except ValueError:
        proxies = dict(net.DIRECT_PROXIES)

    download_conf = data.setdefault("download", {})
    threading_conf = download_conf.setdefault("threading", {})
    threading_conf["image"] = clamp(app_conf.get("thread_image", 30), 1, 50)
    threading_conf["photo"] = clamp(app_conf.get("thread_photo", 16), 1, 64)

    # 下载阶段不做 Pillow 解码 / 转码：保持站点原后缀，落盘后由原生插件统一转 JPEG
    image_conf = download_conf.setdefault("image", {})
    image_conf["decode"] = False
    image_conf["suffix"] = None

    dir_rule = data.setdefault("dir_rule", {})
    dir_rule["base_dir"] = download_dir
    if dir_rule_dsl:
        dir_rule["rule"] = dir_rule_dsl
    # PDF 文件名跟随图片文件夹名（取 dir_rule 最后一段），便于按名称归在一起
    filename_rule = pdf_filename_rule(dir_rule.get("rule"))

    plugins = data.setdefault("plugins", {})
    # 每张图落盘后立刻做「原生解码 + 解扰 → JPEG」
    after_image = plugins.setdefault("after_image", [])
    if not any(isinstance(item, dict) and item.get("plugin") == NATIVE_IMAGE_PLUGIN_KEY
               for item in after_image):
        after_image.append({"plugin": NATIVE_IMAGE_PLUGIN_KEY, "kwargs": {}})

    if progress:
        for group, key in progress_plugin.PLUGIN_KEYS.items():
            plugins.setdefault(group, []).append({"plugin": key, "kwargs": {}})
    username, password = account.get_credentials()
    if with_login and username and password:
        plugins.setdefault("after_init", []).insert(0, {
            "plugin": "login",
            "kwargs": {"username": username, "password": password},
        })

    want_pdf = app_conf.get("to_pdf", True) if to_pdf is None else bool(to_pdf)
    after_photo = plugins.setdefault("after_photo", [])
    if want_pdf:
        for item in after_photo:
            if isinstance(item, dict) and item.get("plugin") in PDF_PLUGIN_KEYS:
                # 旧配置里的 img2pdf 一并改写成带元数据的插件
                item["plugin"] = pdf_metadata.PLUGIN_KEY
                kwargs = item.setdefault("kwargs", {})
                kwargs["pdf_dir"] = download_dir
                kwargs["filename_rule"] = filename_rule
                break
        else:
            after_photo.append({
                "plugin": pdf_metadata.PLUGIN_KEY,
                "kwargs": {"pdf_dir": download_dir, "filename_rule": filename_rule},
            })
    else:
        plugins["after_photo"] = [
            item for item in after_photo
            if not (isinstance(item, dict) and item.get("plugin") in PDF_PLUGIN_KEYS)
        ]
    option = jmcomic.create_option_by_str(yaml.safe_dump(data, allow_unicode=True))
    # 注意：jmcomic 的 merge_default_dict 会把 dict 型 proxies 就地合并进全局
    # JmModuleConfig.DEFAULT_PROXIES，之后创建/使用的 option 会共享同一个字典并互相覆盖代理设置。
    # 这里不把 proxies 放进 YAML，而是在创建后给每个 option 挂一份独立副本。
    option.client.postman.meta_data["proxies"] = dict(proxies)
    return option


# ---------------------------------------------------------------------------
# 会话级登录客户端：收藏 / 签到这类「必须带登录态」的接口用它
# ---------------------------------------------------------------------------

# 未登录时服务端的表现：收藏接口返回 code 401 的 JSON 原文，签到接口返回 data 为列表
_NOT_LOGGED_IN_HINTS = ("請先登入會員", "请先登入会员", "請先登入", "请先登入")

# 本会话复用的登录客户端及其对应的凭据（换账号后自动重建）
_session_lock = threading.Lock()
_session_client = None
_session_credentials = None

# 网页端（HTML）实现的登录客户端及其凭据：发布评论等只有网页端支持的接口用它
_web_session_client = None
_web_session_credentials = None


def reset_jm_session():
    """丢弃 jmcomic 的全局登录会话。

    jmcomic 把首次请求 ``/setting`` 拿到的 cookies（含会话标识 ``AVS``）缓存到
    ``JmModuleConfig.APP_COOKIES``，并把它直接赋给之后创建的每一个客户端；登录成功后
    服务端会把该 ``AVS`` 绑定的会话升级为登录态。因此换账号时必须丢弃这份 cookies，
    否则新客户端仍带着上一个账号的会话——登录接口会直接返回旧账号的信息，界面也就
    一直显示旧账号的数据（手动刷新、清缓存都无效，因为它们只是拿旧会话重拉一遍）。
    """
    jmcomic.JmModuleConfig.APP_COOKIES = None


def fresh_login_client(conf, impl=None):
    """建一个「不带任何历史会话」的客户端，供登录 / 校验身份使用。

    先清掉全局 cookies 缓存，再让客户端重建：``new_jm_client`` 的初始化会重新请求
    ``/setting``，拿到一个全新的 ``AVS``（未被绑定到任何账号），登录请求因此不会命中
    上一个账号的会话。

    ``impl`` 指定客户端实现（``api`` / ``html``）；为 None 时用配置默认值。
    """
    reset_jm_session()
    return build_option(conf, with_login=False, impl=impl).new_jm_client()


def logged_in_client(conf, relogin=False):
    """取本会话用于「需要登录态」请求的客户端，没有（或 ``relogin``）时重新登录。

    这里不走 jmcomic 的 login 插件：插件挂在 option 的 after_init 上，而 jmcomic
    调用该阶段时是 safe=True（异常只记日志、不往外抛）。登录一旦失败，调用方拿到的
    就是「看着正常、其实未登录」的客户端，请求会被服务端当游客处理——收藏报 401
    「請先登入會員」，签到则因为响应 data 是列表而在解 base64 时抛出 TypeError。

    另外禁漫的登录态是按域名隔离的：在 A 域名登录后，用同样的 cookies 请求 B 域名
    同样会被当成未登录；而 jmcomic 会在请求连续失败后自动切到下一个域名，所以
    「登录用的域名」和「请求用的域名」可能不是同一个（域名顺序还是进程启动时随机
    打乱的，重启后又变一个样）。这正是「刚登录首次加载偶发报错、重启就恢复」的原因。
    因此这里逐个域名试登录，把客户端锁定在登录成功的那个域名上，本会话所有请求
    都走它，从结构上避免域名漂移。
    """
    global _session_client, _session_credentials
    username, password = account.get_credentials()
    if not (username and password):
        raise jmcomic.JmcomicException("未登录：请先在「账号」页登录后再试", {})

    credentials = (username, password)
    with _session_lock:
        if (not relogin and _session_client is not None
                and _session_credentials == credentials):
            return _session_client
        client = _login_new_client(conf, username, password)
        _session_client, _session_credentials = client, credentials
        return client


def reset_session_client():
    """丢弃当前登录会话（退出登录、换账号时调用）。

    除了本模块缓存的登录客户端，还要清掉 jmcomic 的全局 cookies（见
    :func:`reset_jm_session`），否则下一个账号登录时仍会命中上一个账号的会话。
    网页端（HTML）登录客户端一并丢弃。
    """
    global _session_client, _session_credentials, _web_session_client, _web_session_credentials
    with _session_lock:
        _session_client, _session_credentials = None, None
        _web_session_client, _web_session_credentials = None, None
    reset_jm_session()


def run_with_login(conf, action):
    """在登录态下执行 ``action(client)``；若仍被当成游客，重新登录一次再试。

    重试覆盖的是「登录态没能生效」这种偶发情况；重试后依旧失败，就把异常抛给调用方。
    """
    client = logged_in_client(conf)
    try:
        return action(client)
    except Exception as exc:
        if not needs_relogin(exc):
            raise
    client = logged_in_client(conf, relogin=True)
    return action(client)


def needs_relogin(error):
    """判断异常是否表示「服务端把这次请求当成游客处理了」。"""
    if isinstance(error, TypeError):
        # 未登录时签到接口的 data 是列表，jmcomic 拿它去 base64 解码会抛这个 TypeError
        return "bytes-like object" in str(error)
    text = str(error)
    return any(hint in text for hint in _NOT_LOGGED_IN_HINTS)


def _login_new_client(conf, username, password):
    """建客户端并登录，返回锁定在「登录成功域名」上的客户端。

    用 :func:`fresh_login_client` 建客户端：每次登录都从一个全新的会话开始，
    避免新客户端继承上一个账号已登录的 cookies。
    """
    client = fresh_login_client(conf)
    domains = list(client.domain_list)
    last_error = None
    for domain in domains:
        # 一次只留一个域名：登录和后续请求都只能走它，请求重试也不会漂到别的域名上
        client.domain_list = [domain]
        try:
            resp = client.login(username, password)
            data = getattr(resp, "res_data", None)
            if not isinstance(data, dict) or not data.get("uid"):
                raise jmcomic.JmcomicException("登录失败：服务端没有返回账号信息", {})
            return client
        except jmcomic.RequestRetryAllFailException as exc:
            last_error = exc            # 这个域名不通（或被挡），换下一个再试
    raise last_error or jmcomic.JmcomicException("登录失败：禁漫接口域名都不可用", {})


def _web_candidates(conf):
    """候选的「网页端（HTML）」域名（缓存一次）。

    为什么不用 ``JmModuleConfig.get_html_domain()`` 那一条：它依赖永久网域
    ``jm365.work`` 的重定向，实测在 requests 后端下会**连接被重置**，解析结果还可能
    是完全无关的域名（实测曾解析成 google.com）。发布页 ``jmcomicgo.org`` 实测可达，
    从中取全部网页域名要稳得多。
    """
    global _web_candidates_cache
    if _web_candidates_cache is not None:
        return list(_web_candidates_cache)

    domains = []
    session = None
    try:
        session = net.make_session(conf, headers=_PUB_HEADERS, timeout=REQUEST_TIMEOUT)
        resp = session.get(_PUB_URL)
        from jmcomic.jm_toolkit import JmcomicText
        domains.extend(JmcomicText.analyse_jm_pub_html(resp.text))
    except Exception:
        pass
    finally:
        if session is not None:
            session.close()
    # 兜底：发布页取不到（或一个域名都没解析出来）时，才试一次 jmcomic 的永久网域解析。
    # 它依赖 jm365.work 的重定向，实测既不稳（连接重置）又可能给出无关域名（曾解析成
    # google.com），所以只在没有候选时才走它，别让它拖慢正常路径。
    if not domains:
        try:
            fallback = jmcomic.JmModuleConfig.get_html_domain()
            if fallback:
                domains.append(fallback)
        except Exception:
            pass

    # 去重，并丢掉带路径 / 不像漫画站（域名里既无 jm 也无 comic）的项：
    # 发布页里混着「APP 下载」之类的条目，永久网域解析也可能给出无关域名。
    cleaned = []
    for item in domains:
        text = str(item or "").strip().strip("/").lower()
        if not text or "/" in text or "." not in text:
            continue
        if "jm" not in text and "comic" not in text:
            continue
        if text not in cleaned:
            cleaned.append(text)
    _web_candidates_cache = cleaned
    return list(cleaned)


def _probe_web_domain(domain, conf=None):
    """这个网页域名是否真的**能发评论**：用空数据打一次 ``/ajax/album_comment``。

    为什么探评论接口而不是探 ``/login``：实测 ``/login`` 能通的域名
    （例如 ``comic18j-guta.site``）在 ``/ajax/album_comment`` 上会被连接重置 ——
    只探 ``/login`` 会挑出一个「登录得了、评论发不出去」的域名。
    未登录 + 不存在的本子，服务端只会回「请先登录 / 参数错误」这类 JSON，没有任何副作用。
    """
    session = None
    try:
        if conf is None:
            conf = load_conf()
        session = net.make_session(conf, headers=_PUB_HEADERS, timeout=_PROBE_TIMEOUT)
        resp = session.post(
            "https://%s%s" % (domain, _COMMENT_PATH),
            data=_COMMENT_PROBE_DATA,
            allow_redirects=False,
        )
        if resp.status_code != 200:
            return False
        payload = resp.json()
        return isinstance(payload, dict) and "status" in payload
    except Exception:
        return False
    finally:
        if session is not None:
            session.close()


def _usable_web_domains(conf):
    """本会话真正能发评论的网页域名（**并发探测一次**后缓存，按发布页顺序）。

    并发而不是串行：串行时个别域名会卡到连接超时，把首次发评论拖到几十秒。
    探测本身用空数据打评论接口，不产生任何副作用（见 :func:`_probe_web_domain`）。
    """
    global _web_usable_cache
    if _web_usable_cache:
        return list(_web_usable_cache)

    domains = _web_candidates(conf)
    if not domains:
        raise jmcomic.JmcomicException("找不到可用的禁漫网页域名，请稍后重试", {})
    with ThreadPoolExecutor(max_workers=min(8, len(domains))) as pool:
        flags = list(pool.map(lambda domain: _probe_web_domain(domain, conf), domains))
    usable = [domain for domain, ok in zip(domains, flags) if ok]
    if not usable:
        raise jmcomic.JmcomicException("禁漫网页域名都不可用，请检查网络后重试", {})
    _web_usable_cache = usable
    return list(usable)


def _login_new_web_client(conf, username, password):
    """建网页端（HTML）客户端并登录，返回锁定在「登录成功域名」上的客户端。

    与 :func:`_login_new_client` 的差别：网页端 ``login()`` 自带成功校验（返回的是
    原始响应，没有 ``res_data``），因此这里只兜「域名不通」并换下一个；登录被服务端
    明确拒绝（如密码错误）时异常直接上抛，不再无谓地试其它域名。

    域名来自 :func:`_usable_web_domains`（已实测能发评论），按顺序登录，第一个成功即返回。
    """
    domains = _usable_web_domains(conf)

    reset_jm_session()
    option = build_option(conf, with_login=False, impl="html")
    option.client.retry_times = 2      # 每个域名最多试 3 次，别耗在重试上
    client = option.new_jm_client(domain_list=[domains[0]])

    last_error = None
    for domain in domains:
        client.domain_list = [domain]
        try:
            client.login(username, password)
            return client
        except jmcomic.RequestRetryAllFailException as exc:
            last_error = exc            # 这个域名不通（或被挡），换下一个再试
    raise last_error or jmcomic.JmcomicException("登录失败：禁漫网页域名都不可用", {})


def web_login_client(conf):
    """取本会话用于「网页端（HTML）实现」接口的登录客户端（发布评论等）。

    移动端 API 客户端不支持评论发布（jmcomic 直接抛 ``NotImplementedError``），
    必须走网页端实现。与 :func:`logged_in_client` 一样按凭据缓存并锁定域名，
    换账号后自动重建。
    """
    global _web_session_client, _web_session_credentials
    username, password = account.get_credentials()
    if not (username and password):
        raise jmcomic.JmcomicException("未登录：请先在「账号」页登录后再试", {})
    credentials = (username, password)
    with _session_lock:
        if _web_session_client is not None and _web_session_credentials == credentials:
            return _web_session_client
        client = _login_new_web_client(conf, username, password)
        _web_session_client, _web_session_credentials = client, credentials
        return client


def collect_pdfs(result):
    """从下载结果中收集实际存在的 PDF 路径（去重）。"""
    items = list(result) if hasattr(result, "__iter__") and not isinstance(result, tuple) else [result]
    pdfs = []
    for item in items:
        try:
            pdfs.extend(item.manifest.export_filepath_dict.get("pdf", []))
        except Exception:
            continue
    return [p for p in dict.fromkeys(pdfs) if os.path.isfile(p)]


def send_mail(cfg, files, log, t):
    """把指定文件作为附件发送邮件；log 为日志回调，t 为多语言取值函数。"""
    from email import encoders
    from email.header import Header
    from email.mime.base import MIMEBase
    from email.mime.multipart import MIMEMultipart
    from email.mime.text import MIMEText

    sender = cfg["sender"]
    receiver = cfg.get("receiver") or sender
    msg = MIMEMultipart()
    msg["From"] = sender
    msg["To"] = receiver
    msg["Subject"] = Header(cfg.get("subject") or "downloaded comic", "utf-8")
    msg.attach(MIMEText(cfg.get("body") or "jmcomic download successfully.", "plain", "utf-8"))

    for path in files:
        try:
            with open(path, "rb") as f:
                part = MIMEBase("application", "octet-stream")
                part.set_payload(f.read())
        except OSError as e:
            log(t("log_attach_failed", path=path, error=e))
            continue
        part.add_header("Content-Disposition", "attachment",
                        filename=Header(os.path.basename(path), "utf-8").encode())
        encoders.encode_base64(part)
        msg.attach(part)
        log(t("log_attach_added", name=os.path.basename(path)))

    port = clamp(cfg.get("port", 465), 1, 65535)
    if port == 465:
        server = smtplib.SMTP_SSL(cfg["server"], port, timeout=60)
    else:
        server = smtplib.SMTP(cfg["server"], port, timeout=60)
        server.starttls()
    with server:
        server.login(sender, cfg["password"])
        server.sendmail(sender, receiver, msg.as_string())