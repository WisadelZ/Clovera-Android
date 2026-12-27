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

import com.j2pmobile.android.ui.NovelRenderItem
import com.j2pmobile.android.ui.fractionToIndex
import com.j2pmobile.android.ui.novelJumpInfo
import org.junit.Assert.assertEquals
import org.junit.Test

/** 小说阅读器进度跳转：百分比→列表项映射与拖动气泡的段落估算。 */
class NovelReaderJumpTest {

    private fun sampleItems() = listOf(
        NovelRenderItem.Para("第一段"),
        NovelRenderItem.Gap,
        NovelRenderItem.Para("第二段"),
        NovelRenderItem.Image("https://example.invalid/a.png"),
        NovelRenderItem.Para("第三段"),
    )

    @Test
    fun fraction_to_index_clamps_and_maps_ends() {
        assertEquals(0, fractionToIndex(0f, 5))
        assertEquals(4, fractionToIndex(1f, 5))
        assertEquals(2, fractionToIndex(0.5f, 5))
        assertEquals(0, fractionToIndex(0.8f, 1))
    }

    @Test
    fun jump_info_counts_paragraph_position() {
        val items = sampleItems()
        val start = novelJumpInfo(0f, items)
        assertEquals(0, start.percent)
        assertEquals(1, start.paragraph)
        assertEquals(3, start.paragraphs)
        val mid = novelJumpInfo(0.5f, items)
        assertEquals(50, mid.percent)
        assertEquals(2, mid.paragraph)
        val end = novelJumpInfo(1f, items)
        assertEquals(100, end.percent)
        assertEquals(3, end.paragraph)
    }

    @Test
    fun jump_info_handles_empty_items() {
        val info = novelJumpInfo(0.3f, emptyList())
        assertEquals(30, info.percent)
        assertEquals(0, info.paragraph)
        assertEquals(0, info.paragraphs)
    }
}
