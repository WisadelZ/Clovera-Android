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

import android.app.Application
import android.content.Context
import com.j2pmobile.android.ui.PixivSearchHistory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Pixiv 本地搜索历史：仅本机 SharedPreferences，最新在前、去重、上限 20、可清空。 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class PixivSearchHistoryTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        PixivSearchHistory.clear(context)
    }

    @Test
    fun add_keeps_newest_first_and_deduplicates() {
        PixivSearchHistory.add(context, "alpha")
        PixivSearchHistory.add(context, "beta")
        PixivSearchHistory.add(context, "alpha")
        assertEquals(listOf("alpha", "beta"), PixivSearchHistory.load(context))
    }

    @Test
    fun add_caps_at_twenty_and_keeps_latest() {
        repeat(25) { index -> PixivSearchHistory.add(context, "word_$index") }
        val loaded = PixivSearchHistory.load(context)
        assertEquals(PixivSearchHistory.LIMIT, loaded.size)
        assertEquals("word_24", loaded.first())
        assertEquals("word_5", loaded.last())
        assertTrue(loaded.none { it == "word_4" })
    }

    @Test
    fun add_trims_and_sanitizes_newlines_and_ignores_blank() {
        assertEquals(emptyList<String>(), PixivSearchHistory.add(context, "   "))
        PixivSearchHistory.add(context, "  line one\nline two  ")
        assertEquals(listOf("line one line two"), PixivSearchHistory.load(context))
    }

    @Test
    fun clear_removes_all_entries() {
        PixivSearchHistory.add(context, "alpha")
        PixivSearchHistory.add(context, "beta")
        assertEquals(emptyList<String>(), PixivSearchHistory.clear(context))
        assertEquals(emptyList<String>(), PixivSearchHistory.load(context))
    }
}
