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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** 书签页状态：按入口锁定类型（收藏=插画·漫画，书签=小说）重置筛选并触发新一次加载。 */
class PixivBookmarksStateTest {

    @Test
    fun reset_defaults_to_illust() {
        val state = PixivBookmarksState()
        state.kind = MediaKind.NOVEL
        state.tag = "旧标签"
        state.reset()
        assertEquals(MediaKind.ILLUST, state.kind)
        assertEquals("", state.tag)
        assertEquals(1, state.openSeq)
    }

    @Test
    fun reset_with_novel_locks_novel_kind() {
        val state = PixivBookmarksState()
        state.reset(MediaKind.NOVEL)
        assertEquals(MediaKind.NOVEL, state.kind)
        assertFalse(state.loading)
        assertEquals(-1, state.loadedSeq)
        assertEquals(1, state.openSeq)
    }
}
