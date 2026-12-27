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
"""浏览支持：把已下载的 PDF 或图片文件夹统一成「逐页取图」。

PDF 由本工具用 img2pdf 生成，每一页就是原图本身（JPEG 直接以 DCTDecode 内嵌），
所以不需要引入 PDF 渲染引擎，直接取出页面里的图片流即可：

- DCTDecode 的流本身就是 JPEG 字节，直接交给界面显示；
- 其它编码（例如内嵌 PNG 产生的 FlateDecode）用 Pillow 解出像素后重新编码成 PNG。

供资源管理器页的内置浏览功能使用。

安卓端改造（第 3 步）：``pikepdf`` → ``pypdf``（安卓无 pikepdf 轮子）。
取页图的两条路径与原实现一一对应：``read_raw_bytes()`` → 流对象的原始字节，
``read_bytes()`` → :meth:`pypdf.generic.StreamObject.get_data`（按 Filter 解压）。
"""

import io
import os
import re
import threading

from PIL import Image
from pypdf import PdfReader
from pypdf.generic import ArrayObject, NameObject

# 可浏览的图片后缀：图片文件夹里只挑这些文件
IMAGE_SUFFIXES = (".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp")

# 未压缩像素只处理 8 位深，其它位深不做转换
_BITS_PER_COMPONENT = 8

# PDF 色彩空间 -> Pillow 像素模式
_COLOR_MODES = {
    "/DeviceGray": "L",
    "/DeviceRGB": "RGB",
    "/DeviceCMYK": "CMYK",
}


class ReaderError(Exception):
    """打不开文件或取不出页面时抛出，由界面提示用户。"""


def is_pdf(path):
    """是否是 PDF 文件。"""
    return os.path.isfile(path) and path.lower().endswith(".pdf")


def list_images(folder):
    """列出文件夹里的图片（按名称中的数字自然排序），没有图片时返回空列表。"""
    if not os.path.isdir(folder):
        return []
    names = [name for name in os.listdir(folder)
             if name.lower().endswith(IMAGE_SUFFIXES)]
    return [os.path.join(folder, name) for name in sorted(names, key=_sort_key)]


def _sort_key(name):
    """名称里的数字段按数值比较：1.jpg 排在 10.jpg 前面。"""
    parts = re.split(r"(\d+)", name.lower())
    return [(0, int(part)) if part.isdigit() else (1, part) for part in parts]


def _is_cover_name(name):
    """文件名是不是封面（``cover.jpg`` / ``cover.png`` …）。"""
    return os.path.splitext(str(name or ""))[0].strip().lower() == "cover"


def _resolve(obj):
    """把 pypdf 的间接引用解开。"""
    if obj is None:
        return None
    getter = getattr(obj, "get_object", None)
    return getter() if callable(getter) else obj


def _raw_stream(obj):
    """流对象的原始（未解码）字节 —— DCTDecode 时就是 JPEG 本身。"""
    data = getattr(obj, "_data", None)
    if data is None:
        return bytes(obj.get_data())
    return bytes(data)


class Reader:
    """一次浏览会话：PDF 与图片文件夹统一成「逐页取图」。

    页面索引从 0 开始。``size(index)`` 给出图片的像素尺寸（竖式滚动定位当前页用），
    ``render(index)`` 返回可以直接显示的图片字节。pypdf 的 Reader 不是线程安全的，
    取页时加锁。
    """

    def __init__(self, path):
        self.path = path
        self.name = os.path.basename(path)
        self.kind = "pdf" if is_pdf(path) else "images"
        # PDF 元数据只读一次复用（此前 id / source / r18 各读一次 = 重复解析 3 遍）
        self._meta = self._load_pdf_meta()
        # 本子 ID：保存单页 / 书签归属时用来标识这一本（PDF 取元数据里的 id）
        self.album_id = self._resolve_album_id()
        # 来源：非禁漫书签 key 需要按来源加前缀（旧产物缺省禁漫）
        self.source = self._resolve_source()
        # 是否 R18（Pixiv 安全模式用）：PDF 取元数据、图片文件夹取 album.json，缺省 False
        self.r18 = self._resolve_r18()
        # PDF 每页没有名字，右下角显示「当前页/总页数」；图片文件夹显示文件名
        self.numbered_pages = self.kind == "pdf"
        self._files = []
        self._pdf = None
        self._sizes = {}
        self._lock = threading.Lock()
        if self.kind == "images":
            self._files = list_images(path)
            if self._is_own_folder(path):
                # 本工具自己的产物：`cover.*` 是封面而不是正文页，不能算进页码
                self._files = [p for p in self._files
                               if not _is_cover_name(os.path.basename(p))]
        else:
            try:
                self._pdf = PdfReader(path)
            except Exception as exc:
                raise ReaderError(exc)
        if not self.page_count:
            raise ReaderError("文件里没有可显示的页面")

    @property
    def page_count(self):
        return len(self._files) if self.kind == "images" else len(self._pdf.pages)

    def _load_pdf_meta(self):
        """PDF 元数据只读一次（失败不影响浏览，按空字典处理）。"""
        if self.kind != "pdf":
            return {}
        try:
            from core import pdf_metadata

            return pdf_metadata.read_metadata(self.path) or {}
        except Exception:
            return {}

    def _resolve_album_id(self):
        """本子 ID：PDF 优先取元数据里的 id，图片文件夹取内置标记 / 整本资料里的 id，
        都取不到才退回文件 / 文件夹名（旧产物只能这样兜底）。
        """
        if self.kind == "pdf":
            album = str(self._meta.get("album_id") or "").strip()
            if album:
                return album
            return os.path.splitext(self.name)[0]
        # 图片文件夹：合并下载的文件夹在标记文件里写了系列 ID；
        # 多章节总文件夹在自己的 album.json 里写了整本 ID；单独下载的章节目录写了章节 ID。
        try:
            from core import album_info
            folder = self.path
            if album_info.is_bundle_folder(folder):
                album = album_info.bundle_album_id(folder)
                if album:
                    return album
            album = album_info.read_image_folder_id(folder)
            if album:
                return album
        except Exception:
            pass
        return os.path.basename(self.path.rstrip("\\/")) or self.name

    def _resolve_source(self):
        """来源：PDF 取元数据里的 source，图片文件夹取 album.json / 标记文件，缺省 jm。"""
        try:
            from core import album_info
            if self.kind == "pdf":
                return str(self._meta.get("source") or album_info.DEFAULT_SOURCE)
            folder = self.path
            if album_info.is_bundle_folder(folder):
                return album_info.bundle_source(folder)
            return album_info.read_image_folder_source(folder)
        except Exception:
            return "jm"

    def _resolve_r18(self):
        """是否 R18：PDF 取元数据里的 r18，图片文件夹取 album.json 的 r18，缺省 False。"""
        try:
            from core import album_info
            if self.kind == "pdf":
                return bool(self._meta.get("r18"))
            meta = album_info.read_bundle_meta(self.path) or {}
            return bool(meta.get("r18"))
        except Exception:
            return False

    def chapters(self):
        """章节列表（标题 + 起始页号 + 页数 + 序号）；单章 / 读不到时返回空列表。

        - **PDF**：读文档大纲（书签）。合并下载时已按章节写入大纲，因此本地阅读也能切章；
        - **图片文件夹**：读内置的 ``.jm2pdf-chapters.json``（合并下载时写入）。

        两端都不依赖任何外部文件；旧版本产物没有这些信息，返回空列表（界面按单章处理）。
        """
        if self.kind == "images":
            return self._image_chapters()
        return self._pdf_chapters()

    def _pdf_chapters(self):
        """PDF 大纲 → 章节列表（大纲项顺序即章节顺序）。"""
        try:
            from pypdf.generic import Destination
            outline = self._pdf.outline
        except Exception:
            return []
        flat = []

        def visit(items):
            for item in items or []:
                if isinstance(item, list):
                    visit(item)
                elif isinstance(item, Destination):
                    flat.append(item)

        visit(outline)
        rows = []
        total = self.page_count
        for order, item in enumerate(flat):
            try:
                start = int(self._pdf.get_destination_page_number(item))
            except Exception:
                continue
            if start < 0:
                continue
            title = str(getattr(item, "title", "") or "")
            rows.append({"title": title, "start": start, "index": order + 1, "photo_id": ""})
        rows.sort(key=lambda row: row["start"])
        for index, row in enumerate(rows):
            end = rows[index + 1]["start"] if index + 1 < len(rows) else total
            row["pages"] = max(0, end - row["start"])
        return [row for row in rows if row["pages"] > 0]

    def _image_chapters(self):
        """图片文件夹内置的章节清单 → 章节列表。"""
        try:
            from core import album_info
            rows = album_info.read_chapters_meta(self.path)
        except Exception:
            return []
        out = []
        for order, row in enumerate(rows):
            out.append({"title": str(row.get("title") or ""),
                        "start": int(row.get("start") or 0),
                        "pages": int(row.get("pages") or 0),
                        "index": int(row.get("index") or (order + 1)),
                        "photo_id": ""})
        return out

    def page_name(self, index):
        """当前页的名称：图片是文件名；PDF 用不到（界面显示页码）。"""
        return os.path.basename(self._files[index]) if self.kind == "images" else self.name

    @staticmethod
    def _is_own_folder(folder):
        """是不是本工具自己下载出来的图片文件夹（带标记文件或章节清单）。

        只对这类文件夹把 ``cover.*`` 排除在页码之外；用户自己拷进来的图片文件夹
        里若真有一张 ``cover.jpg``（当作正文页），仍然照常计入。
        """
        try:
            from core import album_info
            return (os.path.isfile(os.path.join(str(folder), album_info.FOLDER_MARKER_NAME))
                    or os.path.isfile(os.path.join(str(folder),
                                                   album_info.CHAPTERS_META_NAME)))
        except Exception:
            return False

    def size(self, index):
        """该页图片的像素尺寸。"""
        cached = self._sizes.get(index)
        if cached is not None:
            return cached
        if self.kind == "images":
            with Image.open(self._files[index]) as image:
                size = image.size
        else:
            with self._lock:
                obj = self._page_image(index)
                size = (int(obj.get("/Width")), int(obj.get("/Height")))
        self._sizes[index] = size
        return size

    def render(self, index):
        """该页的图片字节（JPEG 或 PNG），可直接交给界面显示。

        PDF 页走内容磁盘缓存（7 天、读取续期、上限 1GB）：同一页重复打开不再重新解压 /
        重编码；文件变更（mtime/大小变化）时 key 变化自然失效。R18 落私有 r18 子目录。
        """
        if self.kind == "images":
            with open(self._files[index], "rb") as file:
                return file.read()
        cache = None
        cache_key = None
        try:
            from core import disk_cache
            cache = disk_cache.content_cache()
            try:
                stat = os.stat(self.path)
                stamp = "%d:%d" % (int(stat.st_mtime), int(stat.st_size))
            except OSError:
                stamp = "0"
            cache_key = "pdf|%s|%s|%d" % (os.path.abspath(self.path), stamp, int(index))
            hit = cache.get(cache_key, r18=bool(self.r18))
            if hit:
                return hit
        except Exception:
            cache = None
            cache_key = None
        with self._lock:
            obj = self._page_image(index)
            if str(obj.get("/Filter")) == "/DCTDecode":
                # 内嵌的 JPEG 原图：直接取原始流，不必重新编码，画质与体积都不变
                data = _raw_stream(obj)
            else:
                data = _encode_png(obj)
        if cache is not None and cache_key:
            try:
                cache.put(cache_key, data, r18=bool(self.r18))
            except Exception:
                pass
        return data

    def _page_image(self, index):
        """取出该页里的图片对象（本工具生成的 PDF 每页就是一张整页图）。"""
        try:
            page = self._pdf.pages[index]
            resources = _resolve(page.get("/Resources"))
            xobject = _resolve(resources.get("/XObject")) if resources is not None else None
            if xobject is not None:
                for _, ref in xobject.items():
                    obj = _resolve(ref)
                    if str(obj.get("/Subtype")) == "/Image":
                        return obj
        except ReaderError:
            raise
        except Exception as exc:
            raise ReaderError(exc)
        raise ReaderError("该页没有可显示的图片")


def _encode_png(obj):
    """非 JPEG 内嵌的图片：解码成像素后重新编码为 PNG（兼容 16bit、ICCBased、CalRGB、CMYK）。"""
    data = bytes(obj.get_data())            # pypdf 按 Filter 解压
    width, height = int(obj.get("/Width")), int(obj.get("/Height"))
    bits = int(obj.get("/BitsPerComponent", 8))
    mode, palette = _pixel_mode(obj.get("/ColorSpace"))
    if mode is None or bits not in (8, 16):
        raise ReaderError("不支持的图片编码，无法显示该页")
    if bits == 16:
        # 16 位大端样本：取每个样本的高字节降到 8 位（每 2 字节取 1 字节）
        data = data[::2]
    image = Image.frombytes(mode, (width, height), data)
    if palette is not None:
        image.putpalette(palette)
    if image.mode == "CMYK":
        image = image.convert("RGB")        # PNG 不支持 CMYK，转 RGB 再编码
    buffer = io.BytesIO()
    image.save(buffer, "PNG")
    return buffer.getvalue()


def _pixel_mode(space):
    """把 PDF 色彩空间映射成 Pillow 像素模式，返回 ``(模式, 调色板或 None)``。

    - ``/ICCBased``：按 ICC 流里的 ``/N`` 分量数取基础模式（此前误把流对象当名字解析导致失败）；
    - ``/CalRGB`` / ``/CalGray``：按 RGB / 灰度处理；
    - ``/Indexed``：取调色板返回 ``P``。
    """
    space = _resolve(space)
    if isinstance(space, NameObject) or isinstance(space, str):
        name = str(space)
        if name == "/CalRGB":
            return "RGB", None
        if name == "/CalGray":
            return "L", None
        return _COLOR_MODES.get(name), None
    if isinstance(space, ArrayObject) or isinstance(space, (list, tuple)):
        if len(space) >= 2:
            head = str(_resolve(space[0]))
            if head == "/Indexed" and len(space) >= 4:
                return "P", bytes(_resolve(space[3]))   # /Indexed [基础空间 上限 调色板]
            if head == "/ICCBased":
                icc = _resolve(space[1])
                try:
                    components = int(icc.get("/N") or 0) if icc is not None else 0
                except Exception:
                    components = 0
                return {1: "L", 3: "RGB", 4: "CMYK"}.get(components), None
            return _pixel_mode(space[1])
    return None, None