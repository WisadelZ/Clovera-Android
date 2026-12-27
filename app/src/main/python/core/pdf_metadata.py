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
"""PDF 元数据：生成 PDF 时把本子资料写进 DocInfo，并提供读回解析。

本模块只处理 PDF 文件，图片文件不做任何改动（不写 EXIF、不写侧车文件、不重新编码）。
模块导入时会向 jmcomic 注册插件，因此必须早于 ``create_option_by_str`` 被导入
（由 ``core.downloader`` 顶部触发）。

安卓端改造（第 3 步）：原桌面版用 ``pikepdf``，安卓无对应轮子，改用 ``pypdf``
（已在第 0 步验证等价：写 / 读 DocInfo、按页取图、取原始流）。
"""

import io
import os
import threading

import jmcomic
from pypdf import PdfReader, PdfWriter

from core.constants import APP_VERSION

# 插件 key：conf.yml 中 after_photo 的 plugin 项填这个值
PLUGIN_KEY = "jm2pdf_meta_pdf"

# 本次进程内「章节 → 生成的 PDF 路径」的登记表。
# 为什么需要：合并下载时要把各章 PDF 按**章节顺序**合并，而 PDF 路径由插件算出、
# 只有插件自己知道；这里让插件在生成成功后登记一份，下载任务据此按序取出。
_pdf_paths = {}
_pdf_lock = threading.Lock()


def remember_pdf_path(photo_id, pdf_path):
    """登记某章的 PDF 落盘路径（插件生成成功后调用）。"""
    with _pdf_lock:
        _pdf_paths[str(photo_id)] = str(pdf_path)


def take_pdf_paths(photo_ids):
    """按给定章节顺序取出并清掉这些章节的 PDF 路径（取不到的项跳过）。"""
    out = []
    with _pdf_lock:
        for photo_id in photo_ids:
            path = _pdf_paths.pop(str(photo_id), None)
            if path:
                out.append(path)
    return out


def clear_pdf_paths():
    """清空登记表（任务开始前调用，避免上一个任务留下的路径被复用）。"""
    with _pdf_lock:
        _pdf_paths.clear()


# Keywords 里的前缀
# 2026-12-27：按来源区分 ID 键（jm_album_id / pixiv_work_id / pixiv_novel_id）；
# 旧键 id 仅保留读取兼容（旧版本生成的 PDF）。
_KEY_ID = "id"
_KEY_JM_ID = "jm_album_id"
_KEY_PIXIV_WORK_ID = "pixiv_work_id"
_KEY_PIXIV_NOVEL_ID = "pixiv_novel_id"
_KEY_PAGES = "pages"
_KEY_CHAPTER = "chapter"
_KEY_SOURCE = "source"
_KEY_R18 = "r18"

# 来源缺省值：旧 PDF 没有 source: 关键字时按禁漫识别
DEFAULT_SOURCE = "jm"


def _norm_source(source):
    return str(source or "").strip().lower() or DEFAULT_SOURCE


def id_key_for(source, kind=""):
    """按来源（与媒体类型）取写入用的 ID 键名：禁漫→jm_album_id、Pixiv 插画/漫画→pixiv_work_id、Pixiv 小说→pixiv_novel_id。"""
    src = _norm_source(source)
    if src == "pixiv":
        media = str(kind or "").strip().lower()
        return _KEY_PIXIV_NOVEL_ID if media in ("novel", "novels") else _KEY_PIXIV_WORK_ID
    return _KEY_JM_ID


def build_docinfo(album, photo):
    """把 JmAlbumDetail / JmPhotoDetail 映射为 PDF DocInfo 字段。

    **本子 ID 取「当前章节的 ID」**（``photo.photo_id``）：单独下载时每一章各是一个
    PDF，书签要按**章节**归属（用户要求：单独下载的漫画用当前章节的 ID 作书签 ID）；
    单章节本子里章节 ID 就等于本子 ID，行为不变。整本合并出的 PDF 另用
    :func:`album_docinfo`（写**系列 ID**，通常是该系列第一章的 ID）。

    ``album`` 可能为 ``None``：单独下载一章时 ``photo`` 没有 ``from_album``（旧版本在这里
    直接抛属性错误，导致这类 PDF **完全没写元数据**，书签只能退回文件名）。这里改为
    用章节自身的字段兜底，元数据与书签归属因此都正确。
    """
    name = str(getattr(album, "name", "") or getattr(photo, "name", "") or "")
    if album is not None:
        authors = [str(author) for author in (getattr(album, "authors", None) or [])]
        tags = [str(tag) for tag in (getattr(album, "tags", None) or [])]
    else:
        author = str(getattr(photo, "author", "") or "").strip()
        authors = [author] if author else []
        tags = []
    docinfo = {
        "title": name,
        "author": ", ".join(authors),
        "creator": "Clovera %s" % APP_VERSION,
        # keywords 必须是 list，且元素内不能有逗号：img2pdf 内部用逗号拼接
        "keywords": [
            "%s:%s" % (_KEY_JM_ID, str(getattr(photo, "photo_id", "") or "")),
            "%s:%d" % (_KEY_PAGES, len(photo)),
            "%s:%d" % (_KEY_CHAPTER, photo.album_index),
            "%s:%s" % (_KEY_SOURCE, _norm_source(getattr(photo, "source", DEFAULT_SOURCE))),
        ],
    }
    if tags:
        # tags 为空时整项不传，img2pdf 会跳过 Subject 字段
        docinfo["subject"] = ", ".join(tags)
    return docinfo


def album_docinfo(title, author="", tags="", album_id="", pages=0, source=DEFAULT_SOURCE,
                  r18=False, kind=""):
    """整本（多章节合并）PDF 的 DocInfo：用**整本**的资料，而不是某一章的资料。

    字段直接给（作者 / 标签可为列表或已拼好的字符串），这样「合并失败后重试」时
    不必再联网取一次本子详情。合并出的 PDF 没有「章节序号」这一项，因此不写
    ``chapter:``，资源管理器的元数据面板会显示为「—」。``source`` 缺省 ``jm``；
    ``r18`` 为真时追加 ``r18:1`` 关键字（false 时输出与旧版完全一致）。
    ID 键按来源写入：禁漫 ``jm_album_id``、Pixiv 插画/漫画 ``pixiv_work_id``、Pixiv 小说 ``pixiv_novel_id``。
    """
    def joined(value):
        if isinstance(value, (list, tuple)):
            return ", ".join(str(item) for item in value)
        return str(value or "")

    keywords = [
        "%s:%s" % (id_key_for(source, kind), album_id),
        "%s:%d" % (_KEY_PAGES, int(pages)),
        "%s:%s" % (_KEY_SOURCE, _norm_source(source)),
    ]
    if r18:
        keywords.append("%s:1" % _KEY_R18)
    docinfo = {
        "title": str(title or "").strip(),
        "author": joined(author),
        "creator": "Clovera %s" % APP_VERSION,
        "keywords": keywords,
    }
    subject = joined(tags)
    if subject:
        docinfo["subject"] = subject
    return docinfo


def apply_docinfo(pdf_path, docinfo):
    """补写 DocInfo。

    与桌面版（pikepdf 原地补写、页数与体积不变）不同，pypdf 需要整体重写文件，
    因此先写临时文件再原子替换，避免中途失败留下半个 PDF；页数不变，
    体积可能有微小变化。
    """
    with open(pdf_path, "rb") as f:
        data = f.read()
    writer = PdfWriter(clone_from=PdfReader(io.BytesIO(data)))
    metadata = {}
    for key, value in docinfo.items():
        metadata["/" + key.capitalize()] = (
            value if isinstance(value, str) else ",".join(value))
    writer.add_metadata(metadata)
    tmp = pdf_path + ".tmp"
    with open(tmp, "wb") as f:
        writer.write(f)
    os.replace(tmp, pdf_path)


def read_metadata(pdf_path):
    """读回 PDF 里的漫画元数据，返回界面需要的字段字典。

    如果 PDF 里没有任何本工具写入的元数据则返回 None（例如旧版本生成的 PDF）。
    文件损坏、被加密无法读取等情况会抛出异常，由调用方处理。
    """
    reader = PdfReader(pdf_path)
    info = reader.metadata or {}
    docinfo = {str(key): value for key, value in info.items()}

    title = _text(docinfo.get("/Title"))
    author = _text(docinfo.get("/Author"))
    tags = _text(docinfo.get("/Subject"))
    fields = _parse_keywords(_text(docinfo.get("/Keywords")))
    if not any((title, author, tags, fields)):
        return None
    pages_value = fields.get(_KEY_PAGES)
    if not pages_value:
        # 只在元数据缺 pages 时才解析页树（生成 PDF 都写入了 pages，省掉一次页树解析）
        pages_value = str(len(reader.pages))
    # ID 键：优先按来源区分的新键（pixiv_work_id / pixiv_novel_id / jm_album_id），旧 PDF 回退 id
    id_key = ""
    for candidate in (_KEY_PIXIV_WORK_ID, _KEY_PIXIV_NOVEL_ID, _KEY_JM_ID, _KEY_ID):
        if fields.get(candidate):
            id_key = candidate
            break
    return {
        "title": title,
        "author": author,
        "tags": tags,
        "album_id": fields.get(id_key, "") if id_key else "",
        "id_key": id_key,
        "chapter": fields.get(_KEY_CHAPTER, ""),
        # 元数据里没有 pages 时退回 PDF 的实际页数
        "pages": pages_value,
        # 旧 PDF 没有 source: 关键字时按禁漫识别
        "source": _norm_source(fields.get(_KEY_SOURCE)),
        # 旧 PDF 没有 r18: 关键字时按 False（非 R18）
        "r18": _parse_flag(fields.get(_KEY_R18)),
    }


def _text(value):
    """把 DocInfo 里的值统一转成去空白的字符串。"""
    return str(value).strip() if value is not None else ""


def write_import_metadata(pdf_path, album_id, fallback_title=""):
    """给导入的 PDF 补写元数据：本子 ID（Keywords 的 ``id:``）+ 页数 + 章节序号。

    字段与「软件下载生成」的 PDF 完全一致（都在 DocInfo 的 Keywords 里），因此资源管理器
    的按 ID 搜索、元数据面板，以及基于本子 ID 的书签文件都能直接沿用。原有的标题 / 作者 /
    标签尽量保留，没有标题时用文件名兜底。
    """
    reader = PdfReader(pdf_path)
    info = reader.metadata or {}
    title = _text(info.get("/Title")) or str(fallback_title or "").strip()
    docinfo = {
        "title": title,
        "creator": "Clovera %s" % APP_VERSION,
        "keywords": [
            "%s:%s" % (_KEY_JM_ID, album_id),
            "%s:%d" % (_KEY_PAGES, len(reader.pages)),
            "%s:%d" % (_KEY_CHAPTER, 1),
            "%s:%s" % (_KEY_SOURCE, DEFAULT_SOURCE),
        ],
    }
    author = _text(info.get("/Author"))
    if author:
        docinfo["author"] = author
    subject = _text(info.get("/Subject"))
    if subject:
        docinfo["subject"] = subject
    apply_docinfo(pdf_path, docinfo)


def _parse_flag(value):
    """把 Keywords 里的布尔标记（如 ``r18:1``）解析成 bool；缺省 / 其它值按 False。"""
    return str(value or "").strip().lower() in ("1", "true", "yes")


def _parse_keywords(keywords):
    """解析 ``id:1,pages:2,chapter:3`` 形式的关键字。"""
    fields = {}
    for part in keywords.split(","):
        key, sep, value = part.partition(":")
        if sep:
            fields[key.strip()] = value.strip()
    return fields


class MetaImg2pdfPlugin(jmcomic.Img2pdfPlugin):
    """继承官方 img2pdf 插件：先正常生成 PDF，再补写本子元数据。"""

    plugin_key = PLUGIN_KEY
    plugin_dependencies = ("img2pdf",)

    def invoke(self, photo=None, album=None, downloader=None, pdf_dir=None,
               filename_rule="Pid", dir_rule=None, **kwargs):
        super().invoke(photo=photo, album=album, downloader=downloader, pdf_dir=pdf_dir,
                       filename_rule=filename_rule, dir_rule=dir_rule, **kwargs)

        # 本插件只用于 after_photo；album 模式下 photo 为 None，不做处理
        if photo is None:
            return
        try:
            # 与父类 invoke 用的是同一套参数，算出的路径完全一致
            pdf_path = self.decide_filepath(album, photo, filename_rule, "pdf", pdf_dir, dir_rule)
            if os.path.isfile(pdf_path):
                remember_pdf_path(photo.photo_id, pdf_path)
                apply_docinfo(pdf_path, build_docinfo(photo.from_album, photo))
        except Exception as exc:      # 元数据写入失败不能影响下载主流程
            self.log("写入 PDF 元数据失败：%s" % exc, "error")


jmcomic.JmModuleConfig.register_plugin(MetaImg2pdfPlugin)