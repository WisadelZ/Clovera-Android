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

import com.j2pmobile.android.ui.PIXIV_SEARCH_CATEGORY_USERS
import com.j2pmobile.android.ui.PixivSearchFilter
import com.j2pmobile.android.ui.PixivSearchResultsState
import com.j2pmobile.android.ui.PixivSearchState
import com.j2pmobile.android.ui.SettingsCategory
import com.j2pmobile.android.ui.isPixivIdKeyword
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 第二轮反馈第三批（信息架构与搜索）：ID 直达判断、筛选默认值、用户搜索状态与设置 6 分类。 */
class PixivSearchUsersTest {

    @Test
    fun id_keyword_only_digits() {
        assertTrue(isPixivIdKeyword("131219336"))
        assertTrue(isPixivIdKeyword(" 12345 "))
        assertFalse(isPixivIdKeyword(""))
        assertFalse(isPixivIdKeyword("   "))
        assertFalse(isPixivIdKeyword("123a"))
        assertFalse(isPixivIdKeyword("初音ミク"))
        assertFalse(isPixivIdKeyword("123 456"))
        assertFalse(isPixivIdKeyword("-1"))
    }

    @Test
    fun search_state_filter_defaults_and_resets() {
        val state = PixivSearchState()
        assertEquals(PixivSearchFilter.ILLUST_MANGA, state.filter)
        state.filter = PixivSearchFilter.USER
        state.input = "123"
        state.reset()
        assertEquals(PixivSearchFilter.ILLUST_MANGA, state.filter)
        assertEquals("", state.input)
    }

    @Test
    fun results_open_accepts_users_category_and_resets() {
        val state = PixivSearchResultsState()
        state.users = listOf(PixivUserCard(userId = "1", name = "a"))
        state.usersPage = 3
        state.usersHasMore = true
        state.open("初音", PIXIV_SEARCH_CATEGORY_USERS, fromTagValue = false)
        assertEquals(PIXIV_SEARCH_CATEGORY_USERS, state.category)
        assertTrue(state.users.isEmpty())
        assertEquals(1, state.usersPage)
        assertFalse(state.usersHasMore)
        assertEquals(1, state.openSeq)
    }

    @Test
    fun results_open_falls_back_to_illust_for_unknown_category() {
        val state = PixivSearchResultsState()
        state.open("x", "unknown")
        assertEquals(MediaKind.ILLUST, state.category)
    }

    @Test
    fun settings_has_seven_categories_in_order() {
        assertEquals(
            listOf(
                SettingsCategory.GENERAL,
                SettingsCategory.ACCOUNT_PLATFORM,
                SettingsCategory.NETWORK,
                SettingsCategory.DATA_BACKUP,
                SettingsCategory.STORAGE,
                SettingsCategory.UPDATE,
                SettingsCategory.ABOUT,
            ),
            SettingsCategory.values().toList(),
        )
    }
}
