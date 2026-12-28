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
import com.j2pmobile.android.ui.recentBookmarkMonths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

/** 书签页状态（第三轮：bm 收藏时间 / 排序 / 标签重置与跨页复用）与近 24 个月生成。 */
class PixivBookmarksStateTest {

    @Test
    fun reset_defaults_and_clears_filters() {
        val state = PixivBookmarksState()
        state.kind = MediaKind.NOVEL
        state.tag = "旧标签"
        state.order = "oldest"
        state.bm = "202609"
        state.reset()
        assertEquals(MediaKind.ILLUST, state.kind)
        assertEquals("", state.tag)
        assertEquals("latest", state.order)
        assertEquals("", state.bm)
        assertEquals(1, state.openSeq)
    }

    @Test
    fun reset_with_novel_sets_novel_kind() {
        val state = PixivBookmarksState()
        state.reset(MediaKind.NOVEL)
        assertEquals(MediaKind.NOVEL, state.kind)
        assertFalse(state.loading)
        assertEquals(-1, state.loadedSeq)
        assertEquals(1, state.openSeq)
    }

    @Test
    fun open_reuses_loaded_same_kind() {
        val state = PixivBookmarksState()
        state.reset(MediaKind.ILLUST)
        state.loadedSeq = state.openSeq
        val seq = state.openSeq
        state.open(MediaKind.ILLUST)
        assertEquals(seq, state.openSeq)
        state.open(MediaKind.NOVEL)
        assertEquals(MediaKind.NOVEL, state.kind)
        assertEquals(seq + 1, state.openSeq)
    }

    @Test
    fun recent_months_lists_24_months_desc() {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
        cal.set(2026, Calendar.DECEMBER, 28, 12, 0, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val months = recentBookmarkMonths(24, cal)
        assertEquals(24, months.size)
        assertEquals("202612", months.first())
        assertEquals("202501", months.last())
    }
}
