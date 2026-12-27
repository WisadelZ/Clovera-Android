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

import com.j2pmobile.android.ui.userListDisplayTotal
import org.junit.Assert.assertEquals
import org.junit.Test

/** 关注/粉丝列表计数口径：列表为空时按 0 计数，不显示官方 total 的隐藏计数。 */
class UserListTotalTest {

    @Test
    fun empty_list_counts_as_zero() {
        assertEquals(0, userListDisplayTotal(0, 20))
        assertEquals(0, userListDisplayTotal(0, 0))
    }

    @Test
    fun non_empty_list_uses_server_total() {
        assertEquals(30, userListDisplayTotal(23, 30))
    }
}
