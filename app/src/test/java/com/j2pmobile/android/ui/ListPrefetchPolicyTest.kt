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
package com.j2pmobile.android.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第四轮 H10-6：滚动自动加载状态机（阈值 18 条）与预取页数口径。 */
class ListPrefetchPolicyTest {

    @Test
    fun defaults_match_round4_policy() {
        assertEquals(18, AUTO_LOAD_MORE_THRESHOLD)
        assertEquals(5, PREFETCH_MAX_PAGES)
    }

    @Test
    fun triggers_only_within_tail_threshold() {
        // 24 条/页：最后可见项到末尾剩 19 条（index 4）不触发，剩 18 条（index 5）触发
        assertFalse(shouldAutoLoadMore(4, 24, hasMore = true, loading = false, loadingMore = false, hasError = false))
        assertTrue(shouldAutoLoadMore(5, 24, hasMore = true, loading = false, loadingMore = false, hasError = false))
        assertTrue(shouldAutoLoadMore(23, 24, hasMore = true, loading = false, loadingMore = false, hasError = false))
    }

    @Test
    fun short_page_triggers_from_first_screen() {
        // 18 条/页：首屏最后可见项 index 0 已进入 18 条阈值，立即预加载下一页
        assertTrue(shouldAutoLoadMore(0, 18, hasMore = true, loading = false, loadingMore = false, hasError = false))
        // 60 条/页：首屏只可见少量条目时不触发，滚到末尾前 18 条才触发
        assertFalse(shouldAutoLoadMore(5, 60, hasMore = true, loading = false, loadingMore = false, hasError = false))
        assertTrue(shouldAutoLoadMore(41, 60, hasMore = true, loading = false, loadingMore = false, hasError = false))
    }

    @Test
    fun blocking_states_suppress_auto_load() {
        val args = arrayOf(5, 24)
        assertFalse(shouldAutoLoadMore(args[0], args[1], hasMore = false, loading = false, loadingMore = false, hasError = false))
        assertFalse(shouldAutoLoadMore(args[0], args[1], hasMore = true, loading = true, loadingMore = false, hasError = false))
        assertFalse(shouldAutoLoadMore(args[0], args[1], hasMore = true, loading = false, loadingMore = true, hasError = false))
        assertFalse(shouldAutoLoadMore(args[0], args[1], hasMore = true, loading = false, loadingMore = false, hasError = true))
    }

    @Test
    fun empty_or_unlaid_out_list_never_triggers() {
        assertFalse(shouldAutoLoadMore(-1, 24, hasMore = true, loading = false, loadingMore = false, hasError = false))
        assertFalse(shouldAutoLoadMore(0, 0, hasMore = true, loading = false, loadingMore = false, hasError = false))
    }

    @Test
    fun custom_threshold_is_respected() {
        assertFalse(shouldAutoLoadMore(5, 10, hasMore = true, loading = false, loadingMore = false, hasError = false, threshold = 3))
        assertTrue(shouldAutoLoadMore(6, 10, hasMore = true, loading = false, loadingMore = false, hasError = false, threshold = 3))
    }
}
