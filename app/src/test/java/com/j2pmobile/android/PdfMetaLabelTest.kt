/*
 * Copyright (C) 2026 WisadelZ
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package com.j2pmobile.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** 元数据 ID 标签按来源区分：禁漫本子 ID、Pixiv 作品 ID / 小说 ID，旧 PDF 同样兼容。 */
class PdfMetaLabelTest {

    @Test
    fun jm_uses_album_label() {
        assertEquals(R.string.meta_album_id, metaIdLabelRes("jm"))
        assertEquals(R.string.meta_album_id, metaIdLabelRes("jm", MediaKind.MANGA, "jm_album_id"))
    }

    @Test
    fun pixiv_illust_and_manga_use_work_label() {
        assertEquals(R.string.meta_work_id, metaIdLabelRes("pixiv", MediaKind.ILLUST))
        assertEquals(R.string.meta_work_id, metaIdLabelRes("pixiv", MediaKind.MANGA))
        assertEquals(R.string.meta_work_id, metaIdLabelRes("pixiv", "", "pixiv_work_id"))
        // 旧 PDF：source=pixiv + 旧键 id 仍显示「作品 ID」
        assertEquals(R.string.meta_work_id, metaIdLabelRes("pixiv", "", "id"))
    }

    @Test
    fun pixiv_novel_uses_novel_label() {
        assertEquals(R.string.meta_novel_id, metaIdLabelRes("pixiv", MediaKind.NOVEL))
        assertEquals(R.string.meta_novel_id, metaIdLabelRes("pixiv", "", "pixiv_novel_id"))
    }
}
