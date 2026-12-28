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

import com.j2pmobile.android.ui.PixivBookmarksState
import com.j2pmobile.android.ui.PixivCollectionState
import com.j2pmobile.android.ui.PixivNewWorksState
import com.j2pmobile.android.ui.PixivUserListState
import com.j2pmobile.android.ui.pixivActivePreviewIndex
import com.j2pmobile.android.ui.pixivPreviewDecodeOrder
import com.j2pmobile.android.ui.pixivPreviewDecodeWindow
import com.j2pmobile.android.ui.pixivPreviewPrefetchOrder
import org.junit.Assert.assertEquals
import org.junit.Test

/** 第 7 项逐页预览的可见页估算与第 23 项列表状态跨页复用。 */
class PixivPreviewStreamTest {

    @Test
    fun active_preview_index_walks_aspect_ratios() {
        // 宽 1000px：100×200（比例 0.5）每页高 2000px
        val metas = listOf(
            PreviewPageMeta(width = 100, height = 200),
            PreviewPageMeta(width = 100, height = 200),
        )
        assertEquals(0, pixivActivePreviewIndex(metas, widthPx = 1000, scrollY = 0))
        assertEquals(0, pixivActivePreviewIndex(metas, widthPx = 1000, scrollY = 1500))
        assertEquals(1, pixivActivePreviewIndex(metas, widthPx = 1000, scrollY = 2000))
        assertEquals(1, pixivActivePreviewIndex(metas, widthPx = 1000, scrollY = 9999))
        assertEquals(0, pixivActivePreviewIndex(emptyList(), widthPx = 1000, scrollY = 5000))
        assertEquals(0, pixivActivePreviewIndex(metas, widthPx = 0, scrollY = 5000))
    }

    @Test
    fun active_preview_index_handles_mixed_ratios() {
        // 页 0 方形（1000px 宽 → 高 1000），页 1 竖图（高 2000）
        val metas = listOf(
            PreviewPageMeta(width = 100, height = 100),
            PreviewPageMeta(width = 100, height = 200),
        )
        assertEquals(0, pixivActivePreviewIndex(metas, widthPx = 1000, scrollY = 500))
        assertEquals(1, pixivActivePreviewIndex(metas, widthPx = 1000, scrollY = 900))
    }

    @Test
    fun preview_decode_order_anchors_current_then_ahead_then_behind() {
        assertEquals(listOf(0, 1, 2), pixivPreviewDecodeOrder(0, 10))
        assertEquals(listOf(3, 4, 5, 2, 1), pixivPreviewDecodeOrder(3, 10))
        assertEquals(listOf(8, 9, 7, 6), pixivPreviewDecodeOrder(8, 10))
        assertEquals(emptyList<Int>(), pixivPreviewDecodeOrder(0, 0))
    }

    @Test
    fun preview_decode_window_keeps_up_to_five_pages() {
        assertEquals(-2..2, pixivPreviewDecodeWindow(0))
        assertEquals(3..7, pixivPreviewDecodeWindow(5))
    }

    @Test
    fun preview_prefetch_order_prefers_next_six_then_rest() {
        assertEquals(
            listOf(1, 2, 3, 4, 5, 6, 7, 8, 9),
            pixivPreviewPrefetchOrder(10, 0),
        )
        assertEquals(
            listOf(4, 5, 6, 7, 8, 9, 0, 1, 2),
            pixivPreviewPrefetchOrder(10, 3),
        )
        assertEquals(
            listOf(9, 0, 1, 2, 3, 4, 5, 6, 7),
            pixivPreviewPrefetchOrder(10, 8),
        )
        assertEquals(emptyList<Int>(), pixivPreviewPrefetchOrder(0, 0))
    }

    @Test
    fun bookmarks_state_open_reuses_same_entry_and_resets_on_failure() {
        val state = PixivBookmarksState()
        state.open(MediaKind.NOVEL)
        val first = state.openSeq
        state.loadedSeq = state.openSeq
        state.open(MediaKind.NOVEL)
        assertEquals(first, state.openSeq)
        state.open(MediaKind.ILLUST)
        assertEquals(MediaKind.ILLUST, state.kind)
        assertEquals(first + 1, state.openSeq)
        state.loadedSeq = state.openSeq
        state.error = "失败"
        state.open(MediaKind.ILLUST)
        assertEquals(first + 2, state.openSeq)
    }

    @Test
    fun new_works_state_open_reuses_loaded_result() {
        val state = PixivNewWorksState()
        state.open()
        val first = state.openSeq
        state.loadedSeq = state.openSeq
        state.open()
        assertEquals(first, state.openSeq)
        state.loggedOut = true
        state.open()
        assertEquals(first + 1, state.openSeq)
    }

    @Test
    fun user_list_state_open_matches_uid_and_kind() {
        val state = PixivUserListState()
        state.open(uid = "", kind = "following")
        val first = state.openSeq
        state.loadedSeq = state.openSeq
        state.open(uid = "", kind = "following")
        assertEquals(first, state.openSeq)
        state.open(uid = "", kind = "followers")
        assertEquals("followers", state.kind)
        assertEquals(first + 1, state.openSeq)
        state.loadedSeq = state.openSeq
        state.open(uid = "123", kind = "followers")
        assertEquals("123", state.uid)
        assertEquals(first + 2, state.openSeq)
    }

    @Test
    fun collection_state_open_reuses_loaded_result() {
        val state = PixivCollectionState()
        state.open()
        val first = state.openSeq
        state.loadedSeq = state.openSeq
        state.open()
        assertEquals(first, state.openSeq)
        state.error = "失败"
        state.open()
        assertEquals(first + 1, state.openSeq)
    }
}
