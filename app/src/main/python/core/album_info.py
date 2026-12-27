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
"""整本漫画的目录布局与合并：命名规则、总文件夹资料、图片重编号、PDF 合并。

供下载任务（``core.task_queue``）整理下载产物、资源管理器（``core.library``）
识别「总文件夹」并读取整本资料使用。本模块只做纯文件 / 数据操作，不联网。

目录约定（v2.6.2 起）：

- **单独下载**（按章节）：多章节本子在下载目录根建一个**总文件夹**
  （名 = 整本名，内部含 ``cover.*`` 与 ``album.json``），章节产物按
  ``<位数序号>-<章节名>`` 命名并放入其中；只有一个章节的本子**不建总文件夹**，
  产物直接放下载目录根（与合并下载的形态一致）。
- **合并下载**：产物直接放下载目录根 —— ``<整本名>/``（各章图片按章节顺序
  重新从 00001 连续编号）与 ``<整本名>.pdf``（各章 PDF 按顺序合并）。
- 同名已存在时一律加 `` (1)``、`` (2)`` 序号，**绝不覆盖**已有文件。
- 两类文件夹靠**内容标记**区分（不看名字）：多章节的「总文件夹」里有 ``album.json``，
  普通「图片文件夹」里有空的 ``.jm2pdf-folder``（见 :func:`mark_image_folder`）。

关于「整本名」：站点返回的本子名对多章节本子是 ``系列名-章节名``（实测：
系列「破禁」的第 1 章返回 ``破禁-第1话``、第 8 章返回 ``破禁-第8话``），
并没有单独的系列名字段。这里优先剥掉结尾的「第一章章节名」，退化为按第一个
``-`` 取前缀；单章本子直接沿用本子名。
"""

import json
import os
import re

from pypdf import PdfReader, PdfWriter

# 两类文件夹的**内容标记**（不看名字，只看文件夹里有没有这个文件）：
# - 多章节本子的「总文件夹」：有 album.json（整本资料，非空）
# - 普通「图片文件夹」：有下面这个空标记文件
# 两者都没有的目录（旧版本产物、用户自己拷进来的）一律按普通图片文件夹处理。
BUNDLE_META_NAME = "album.json"
FOLDER_MARKER_NAME = ".jm2pdf-folder"
COVER_BASENAME = "cover"

# 图片文件夹内的**章节清单**（v2.6.2 起）：合并下载的图片文件夹里写一份，
# 本地阅读时据此切换章节（不依赖任何外部文件）。格式见 :func:`write_chapters_meta`。
CHAPTERS_META_NAME = ".jm2pdf-chapters.json"

# 可视为图片的后缀（与 core.reader.IMAGE_SUFFIXES 一致）
IMAGE_SUFFIXES = (".jpg", ".jpeg", ".png", ".webp", ".gif", ".bmp")

# 章节序号前缀与章节名之间的分隔符
INDEX_SEPARATOR = "-"

# 合并下载时图片的连续编号位数（00001 ~ 99999）
MERGED_INDEX_DIGITS = 5

# 同名后缀：`名字 (1)`、`名字 (2)` …（与导入 PDF 的命名保持一致）
_DUP_FORMAT = "%s (%d)"

# 来源缺省值（旧产物没有 source 字段时按禁漫识别）
DEFAULT_SOURCE = "jm"


def _norm_source(source):
    return str(source or "").strip().lower() or DEFAULT_SOURCE


def safe_name(text):
    """把章节名 / 本子名里的路径分隔符、控制字符与结尾点/空格去掉（Android 外置存储不允许）。"""
    cleaned = "".join(
        ch for ch in str(text or "")
        if ch not in '\\/:*?"<>|' and ord(ch) >= 32
    ).strip()
    return cleaned.rstrip(". ")


def series_name(album):
    """整本漫画的名字（总文件夹 / 合并产物的命名）。

    多章节本子的本子名是 ``系列名-章节名``，这里剥掉结尾的第一章章节名
    （最可靠：能正确处理系列名里本身含 ``-`` 的情况）；剥不掉时按第一个 ``-``
    取前缀；仍取不到就原样返回。单章本子直接返回本子名。
    """
    name = str(getattr(album, "name", "") or "").strip()
    if not name:
        return name
    try:
        total = len(album)
    except Exception:
        total = 1
    if total <= 1:
        return name
    try:
        first_title = str(getattr(album.getindex(0), "name", "") or "").strip()
    except Exception:
        first_title = ""
    if first_title and name.endswith(first_title):
        head = name[: len(name) - len(first_title)].rstrip()
        head = head.rstrip("-－—–_  ")
        if head:
            return head
    if "-" in name:
        head = name.split("-", 1)[0].strip()
        if head:
            return head
    return name


def prefix_width(chapters):
    """章节序号前缀的位数：以整本总章节数为准（14 章 → 2 位，99 章 → 2 位，100 章 → 3 位）。"""
    try:
        total = max(1, int(chapters))
    except (TypeError, ValueError):
        total = 1
    return len(str(total))


def chapter_stem(photo, width=None):
    """章节产物的名字：``<位数序号>-<章节名>``（序号取该章在本子中的序号，从 1 开始）。"""
    index = _photo_index(photo)
    name = safe_name(getattr(photo, "name", "")) or ("%d" % index)
    if width is None:
        width = len(str(index))
    return "%0*d%s%s" % (int(width), index, INDEX_SEPARATOR, name)


def _photo_index(photo):
    """章节在本子中的序号（1 起的 album_index），取不到时兜底为 1。"""
    for attr in ("album_index", "index", "sort"):
        try:
            value = int(getattr(photo, attr) or 0)
        except (TypeError, ValueError):
            value = 0
        if value > 0:
            return value
    return 1


def unique_path(base_path):
    """同名时返回 ``名字 (1)`` / ``名字 (2)`` …；已存在的名字一律不覆盖。"""
    if not os.path.exists(base_path):
        return base_path
    index = 1
    while True:
        candidate = _DUP_FORMAT % (base_path, index)
        if not os.path.exists(candidate):
            return candidate
        index += 1


def image_files(folder):
    """列出文件夹里的图片（按名称中的数字自然排序：1.jpg 排在 10.jpg 前面）。

    **排除 ``cover.*``**：封面是「封面」不是「正文页」，绝不能混进 PDF 或页码里
    （v2.6.2 第三轮的实测反馈里出现过「封面被当成某章的一页」）。
    """
    if not os.path.isdir(folder):
        return []
    names = [name for name in os.listdir(folder)
             if name.lower().endswith(IMAGE_SUFFIXES) and not _is_cover(name)]
    return [os.path.join(folder, name) for name in sorted(names, key=_natural_key)]


def _is_cover(name):
    """文件名是不是封面（``cover.jpg`` / ``cover.png`` …，不分大小写）。"""
    return os.path.splitext(str(name))[0].strip().lower() == COVER_BASENAME


def _natural_key(name):
    parts = re.split(r"(\d+)", name.lower())
    return [(0, int(part)) if part.isdigit() else (1, part) for part in parts]


def count_images(folder):
    """文件夹里的图片数（合并前估算总页数用）。"""
    return len(image_files(folder))


def merge_images(target_dir, chapter_dirs, chapters=None):
    """把各章图片按章节顺序搬进 ``target_dir`` 并重新从 00001 连续编号。

    只做同一文件系统内的改名搬移（``os.replace``），不复制、不重编码；
    ``chapters`` 给定时（形如 ``["第1话", "第2话"]``，与 ``chapter_dirs`` 同序），
    顺带写一份**章节清单**（``.jm2pdf-chapters.json``），本地阅读时据此切章。
    返回实际搬入的图片数。调用方需保证 ``target_dir`` 是一个全新的目录。
    """
    os.makedirs(target_dir, exist_ok=True)
    index = 0
    rows = []
    for order, folder in enumerate(chapter_dirs):
        start = index
        for path in image_files(folder):
            index += 1
            ext = os.path.splitext(path)[1].lower() or ".jpg"
            dest = os.path.join(target_dir, "%0*d%s" % (MERGED_INDEX_DIGITS, index, ext))
            os.replace(path, dest)
        title = ""
        if chapters is not None and order < len(chapters):
            title = str(chapters[order] or "")
        rows.append({"title": title, "start": start, "pages": index - start,
                     "index": order + 1})
    if chapters is not None:
        write_chapters_meta(target_dir, rows)
    return index


def write_chapters_meta(folder, rows):
    """把章节清单写进图片文件夹的 ``.jm2pdf-chapters.json``（原子写，失败静默）。

    ``rows`` 形如 ``[{"title", "start", "pages", "index"}]``；``start`` 是该章第一张图
    在文件夹里的**从 0 起**的序号。读回见 :func:`read_chapters_meta`。
    """
    data = {"version": 1, "chapters": [
        {"title": str(row.get("title") or ""),
         "start": int(row.get("start") or 0),
         "pages": int(row.get("pages") or 0),
         "index": int(row.get("index") or 0)}
        for row in (rows or [])
    ]}
    path = os.path.join(str(folder or ""), CHAPTERS_META_NAME)
    if not folder or not data["chapters"]:
        return ""
    tmp = path + ".tmp"
    try:
        with open(tmp, "w", encoding="utf-8") as file:
            json.dump(data, file, ensure_ascii=False, indent=2)
        os.replace(tmp, path)
    except OSError:
        return ""
    return path


def read_chapters_meta(folder):
    """读图片文件夹里的章节清单；没有 / 损坏时返回空列表。"""
    path = os.path.join(str(folder or ""), CHAPTERS_META_NAME)
    if not os.path.isfile(path):
        return []
    try:
        with open(path, "r", encoding="utf-8") as file:
            data = json.load(file)
    except (OSError, ValueError):
        return []
    rows = []
    for row in ((data or {}).get("chapters") or []):
        if not isinstance(row, dict):
            continue
        try:
            start = int(row.get("start") or 0)
            pages = int(row.get("pages") or 0)
        except (TypeError, ValueError):
            continue
        if pages <= 0:
            continue
        rows.append({"title": str(row.get("title") or ""), "start": start, "pages": pages,
                     "index": int(row.get("index") or (len(rows) + 1))})
    rows.sort(key=lambda item: item["start"])
    return rows


def merge_pdfs(target_path, sources, docinfo=None, chapters=None, cover_jpeg=None):
    """把若干章节 PDF 按顺序合并成一个 PDF，并写入整本元数据。

    合并只是把各章的页面原样追加进新文档（页面尺寸与内嵌的 JPEG 流都保持不变），
    因此不同尺寸的章节合并后**不缩放、不拉伸、不重新编码**。
    先写临时文件再原子替换，中途失败不会留下半个目标文件。

    ``cover_jpeg`` 给定时（JPEG 字节），把它作为**第一页**放在最前面（整本封面）；
    ``chapters`` 给定时（与 ``sources`` 同序的章节标题列表），为每一章写入一条
    **PDF 大纲（书签）**，本地阅读器据此列出章节并跳转（起始页自动算上封面那一页）。
    """
    if not sources:
        raise ValueError("没有可合并的 PDF")
    buffers = []
    writer = PdfWriter()
    try:
        offset = 0
        if cover_jpeg:
            cover_bytes = image_pdf_bytes(cover_jpeg)
            if cover_bytes:
                stream = _bytes_reader(cover_bytes)
                buffers.append(stream)
                writer.append(PdfReader(stream))
                offset = 1
        starts = []
        page_no = offset
        for path in sources:
            with open(path, "rb") as file:
                buffer = file.read()
            stream = _bytes_reader(buffer)
            buffers.append(stream)
            reader = PdfReader(stream)
            starts.append(page_no)
            page_no += len(reader.pages)
            writer.append(reader)
        if docinfo:
            writer.add_metadata({"/" + str(key).capitalize():
                                 (value if isinstance(value, str) else ",".join(value))
                                 for key, value in docinfo.items()})
        if chapters:
            for order, start in enumerate(starts):
                title = ""
                if order < len(chapters):
                    title = str(chapters[order] or "").strip()
                try:
                    writer.add_outline_item(title or ("#%d" % (order + 1)), start)
                except Exception:
                    continue
        tmp = target_path + ".tmp"
        with open(tmp, "wb") as file:
            writer.write(file)
        os.replace(tmp, target_path)
    finally:
        for stream in buffers:
            try:
                stream.close()
            except Exception:
                pass
    return target_path


def image_pdf_bytes(data):
    """把一张图片（JPEG / PNG 等）转成单页 PDF 的**字节**；失败返回 ``None``。

    优先用 img2pdf：JPEG 会以 DCTDecode **原样内嵌**，不重新编码、不损失画质，
    与各章 PDF 里的页完全同构。

    **全程只在内存里做**：v2.6.2 第三轮曾把封面先落成临时文件 ``<目标>.cover.pdf``，
    收尾时又漏删了（用户实测看到 ``标题.pdf.cover.pdf``）。改为不落任何临时文件。
    """
    try:
        import img2pdf
        return img2pdf.convert(data)
    except Exception:
        return None


def _bytes_reader(data):
    """把字节串包成可读流（合并期间必须保持打开，页面惰性引用它）。"""
    import io
    return io.BytesIO(data)


# ---------------------------------------------------------------------------
# 总文件夹：标记文件与整本资料
# ---------------------------------------------------------------------------


def is_bundle_folder(path):
    """该目录是不是「总文件夹」（内部有 album.json，即多章节本子的容器）。"""
    return os.path.isfile(os.path.join(str(path or ""), BUNDLE_META_NAME))


def is_image_folder(path):
    """该目录是不是「图片文件夹」（内部有标记文件；不看名字）。"""
    return os.path.isfile(os.path.join(str(path or ""), FOLDER_MARKER_NAME))


def mark_image_folder(folder, album_id="", source="jm"):
    """给一个普通图片文件夹打上标记（``.jm2pdf-folder``，可重复调用）。

    标记文件里**写入本子 ID**（可为空）：本地阅读时据此把书签归属到正确的本子
    （合并下载的图片文件夹写**系列 ID**，单独下载的章节目录写**该章节 ID**），
    不必依赖任何外部文件。写不进去也不影响功能。

    非禁漫来源写成 ``<source>:<id>``（如 ``pixiv:153634872``）；禁漫保持纯 ID 的旧格式，
    旧标记文件缺省按禁漫识别。

    只用于「直接摆在下载目录下」的图片文件夹（合并下载的图片目录、单章节本子的
    图片目录）：资源管理器据此把「图片文件夹」与「多章节主文件夹」区分开，
    不依赖文件夹名字。总文件夹自带 album.json，不需要这个标记。
    """
    path = os.path.join(str(folder or ""), FOLDER_MARKER_NAME)
    if not folder:
        return
    key = _norm_source(source)
    value = str(album_id or "").strip()
    text = "%s:%s" % (key, value) if key != DEFAULT_SOURCE else value
    try:
        if os.path.isfile(path):
            with open(path, "r", encoding="utf-8") as file:
                if file.read().strip() == text:
                    return          # 内容没变就不重写
        with open(path, "w", encoding="utf-8") as file:
            file.write(text)
    except OSError:
        pass


def _split_folder_mark(text):
    """解析标记文件内容 → ``(source, album_id)``；旧纯 ID 视作禁漫。"""
    raw = str(text or "").strip()
    if ":" in raw:
        prefix, value = raw.split(":", 1)
        prefix = prefix.strip().lower()
        if prefix and not prefix.isdigit():
            return prefix, value.strip()
    return DEFAULT_SOURCE, raw


def read_image_folder_id(folder):
    """读图片文件夹标记文件里记录的本子 ID（没有 / 为空时返回空串）。"""
    path = os.path.join(str(folder or ""), FOLDER_MARKER_NAME)
    try:
        with open(path, "r", encoding="utf-8") as file:
            return _split_folder_mark(file.read())[1]
    except OSError:
        return ""


def read_image_folder_source(folder):
    """读图片文件夹标记文件记录的来源（旧标记 / 读取失败返回 ``jm``）。"""
    path = os.path.join(str(folder or ""), FOLDER_MARKER_NAME)
    try:
        with open(path, "r", encoding="utf-8") as file:
            return _split_folder_mark(file.read())[0]
    except OSError:
        return DEFAULT_SOURCE


def bundle_album_id(folder):
    """读总文件夹里记录的整本 ID（``album.json`` 的 album_id；读不到返回空串）。"""
    meta = read_bundle_meta(folder)
    return str((meta or {}).get("album_id") or "")


def bundle_source(folder):
    """读总文件夹里记录的来源（``album.json`` 的 source；缺省 / 读不到返回 ``jm``）。"""
    meta = read_bundle_meta(folder)
    return _norm_source((meta or {}).get("source"))


def bundle_content(folder):
    """总文件夹里的内容构成 ``(是否有 PDF, 是否有子文件夹)``（最多看两层）。

    资源管理器据此决定这个总文件夹要不要出现在「仅 PDF / 仅文件夹」筛选里
    （例如「不保留图片」下载出来的总文件夹里只剩 PDF，就只在「仅 PDF」出现）。
    """
    has_pdf, has_dir = False, False
    root = os.path.abspath(str(folder or ""))
    if not os.path.isdir(root):
        return False, False
    root_depth = root.rstrip("\\/").count(os.sep)
    try:
        for current, dirs, files in os.walk(root):
            level = os.path.abspath(current).rstrip("\\/").count(os.sep) - root_depth
            if level >= 1:
                dirs[:] = []            # 只看「总文件夹」与「它里面的各章产物」两层
            elif dirs:
                has_dir = True          # 直接就有子文件夹（各章的图片目录）
            for name in files:
                if name.lower().endswith(".pdf"):
                    has_pdf = True
            if has_pdf and has_dir:
                break
    except OSError:
        pass
    return has_pdf, has_dir


def read_bundle_meta(folder):
    """读总文件夹的整本资料；不是总文件夹或内容损坏时返回 None。

    返回字段与 ``pdf_metadata.read_metadata`` 对齐（title / author / tags /
    album_id / pages / chapter），另外多带 ``chapters``（章节数）与 ``cover``（封面文件名）。
    """
    path = os.path.join(str(folder or ""), BUNDLE_META_NAME)
    if not os.path.isfile(path):
        return None
    try:
        with open(path, "r", encoding="utf-8") as file:
            data = json.load(file)
    except (OSError, ValueError):
        return None
    if not isinstance(data, dict):
        return None
    pages = data.get("pages")
    try:
        pages = int(pages) if pages is not None else None
    except (TypeError, ValueError):
        pages = None
    return {
        "title": str(data.get("title") or ""),
        "author": str(data.get("author") or ""),
        "tags": str(data.get("tags") or ""),
        "album_id": str(data.get("album_id") or ""),
        "pages": pages,
        "chapter": "",
        "chapters": int(data.get("chapters") or 0),
        "cover": str(data.get("cover") or ""),
        "source": _norm_source(data.get("source")),
        # 是否 R18（Pixiv 安全模式用）：旧数据缺字段按 False
        "r18": bool(data.get("r18")),
    }


def write_bundle_meta(folder, album_id, title, author="", tags="", pages=0,
                      chapters=0, cover="", source="jm", r18=False):
    """把整本资料写进总文件夹的 ``album.json``（原子写）。"""
    data = {
        "album_id": str(album_id or ""),
        "title": str(title or ""),
        "author": str(author or ""),
        "tags": str(tags or ""),
        "pages": int(pages or 0),
        "chapters": int(chapters or 0),
        "cover": str(cover or ""),
        "source": _norm_source(source),
        "r18": bool(r18),
    }
    path = os.path.join(folder, BUNDLE_META_NAME)
    tmp = path + ".tmp"
    os.makedirs(folder, exist_ok=True)
    with open(tmp, "w", encoding="utf-8") as file:
        json.dump(data, file, ensure_ascii=False, indent=2)
    os.replace(tmp, path)
    return path
