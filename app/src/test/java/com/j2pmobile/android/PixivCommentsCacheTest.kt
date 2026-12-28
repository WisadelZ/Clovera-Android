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

import com.j2pmobile.android.ui.PageCache
import com.j2pmobile.android.ui.PixivCommentsCache
import com.j2pmobile.android.ui.cachedPixivCommentsState
import com.j2pmobile.android.ui.mergePixivCommentsFirstPage
import com.j2pmobile.android.ui.pixivCommentCacheKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** H10-7：Pixiv 评论 PageCache（key pixiv|kind|id、48 条、清缓存失效）与状态转换纯函数。 */
class PixivCommentsCacheTest {

    private fun item(id: String) = PixivCommentItem(id = id, userName = "u$id", comment = "c$id")

    private fun entry(vararg ids: String, hasNext: Boolean = true, nextOffset: Int = ids.size) =
        PixivCommentsCache(ids.map(::item), hasNext, nextOffset)

    @Test
    fun cache_key_uses_pixiv_prefix_and_normalizes_kind() {
        assertEquals("pixiv|illust|153634872", pixivCommentCacheKey("illust", " 153634872 "))
        assertEquals("pixiv|novel|29999726", pixivCommentCacheKey(" NOVEL ", "29999726"))
    }

    @Test
    fun put_and_get_round_trip_and_empty_key_is_ignored() {
        val cache = PageCache()
        val key = pixivCommentCacheKey("illust", "1")
        cache.putPixivComments(key, entry("a", "b"))
        assertEquals(listOf("a", "b"), cache.pixivComments(key)?.items?.map { it.id })
        assertNull(cache.pixivComments(""))
        cache.putPixivComments("", entry("a"))
        assertNull(cache.pixivComments(""))
    }

    @Test
    fun lru_capacity_is_48_and_evicts_oldest() {
        val cache = PageCache()
        for (i in 0 until 49) {
            cache.putPixivComments(pixivCommentCacheKey("illust", i.toString()), entry(i.toString()))
        }
        assertNull(cache.pixivComments(pixivCommentCacheKey("illust", "0")))
        assertEquals(49 - 1, cache.pixivComments(pixivCommentCacheKey("illust", "48"))?.items?.first()?.id?.toInt())
        // 访问旧条目会更新 LRU 顺序
        cache.putPixivComments(pixivCommentCacheKey("illust", "48"), entry("48"))
        cache.putPixivComments(pixivCommentCacheKey("illust", "49"), entry("49"))
        assertNull(cache.pixivComments(pixivCommentCacheKey("illust", "1")))
        assertTrue(cache.pixivComments(pixivCommentCacheKey("illust", "48")) != null)
    }

    @Test
    fun clear_removes_pixiv_comments() {
        val cache = PageCache()
        val key = pixivCommentCacheKey("novel", "29999726")
        cache.putPixivComments(key, entry("x"))
        cache.clear()
        assertNull(cache.pixivComments(key))
    }

    @Test
    fun cached_state_truncates_for_detail_and_keeps_more_flag() {
        val full = cachedPixivCommentsState(entry("0", "1", "2", "3", "4", hasNext = false, nextOffset = 5))
        assertEquals(listOf("0", "1", "2", "3", "4"), full?.items?.map { it.id })
        assertFalse(full!!.hasNext)
        assertEquals(5, full.nextOffset)

        val detail = cachedPixivCommentsState(entry("0", "1", "2", "3", "4", hasNext = false, nextOffset = 5), limit = 3)
        assertEquals(listOf("0", "1", "2"), detail?.items?.map { it.id })
        assertTrue(detail!!.hasNext)
        assertEquals(3, detail.nextOffset)
        assertTrue(detail.loaded)
        assertFalse(detail.loading)

        val page = cachedPixivCommentsState(entry("0", "1"), limit = 3)
        assertEquals(2, page?.items?.size)
        assertTrue(page!!.hasNext)
        assertNull(cachedPixivCommentsState(null))
    }

    @Test
    fun merge_first_page_keeps_extra_cached_pages_when_ids_match() {
        val existing = listOf(item("0"), item("1"), item("2"), item("3"), item("4"))
        val page = PixivCommentsPageData(items = listOf(item("0"), item("1"), item("2")), hasNext = true, offset = 3)
        val (merged, offset) = mergePixivCommentsFirstPage(existing, page, existingNextOffset = 5)
        assertEquals(listOf("0", "1", "2", "3", "4"), merged.map { it.id })
        assertEquals(5, offset)

        val changed = PixivCommentsPageData(items = listOf(item("9")), hasNext = true, offset = 1)
        val (reset, resetOffset) = mergePixivCommentsFirstPage(existing, changed, existingNextOffset = 5)
        assertEquals(listOf("9"), reset.map { it.id })
        assertEquals(1, resetOffset)
    }
}
