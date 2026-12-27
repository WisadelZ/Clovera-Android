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
import com.j2pmobile.android.ui.ThemeMode
import com.j2pmobile.android.ui.isDarkTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 主题缓存（冷启动首帧同步读取）与深色解析口径。 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class AppThemeTest {

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun load_defaults_to_system_when_cache_empty_or_invalid() {
        assertEquals(ThemeMode.SYSTEM, AppTheme.load(context))
        context.getSharedPreferences("jm2pdf_prefs", Context.MODE_PRIVATE)
            .edit().putString("theme_mode", "neon").commit()
        assertEquals(ThemeMode.SYSTEM, AppTheme.load(context))
    }

    @Test
    fun save_then_load_roundtrip() {
        AppTheme.save(context, ThemeMode.DARK)
        assertEquals(ThemeMode.DARK, AppTheme.load(context))
        AppTheme.save(context, ThemeMode.LIGHT)
        assertEquals(ThemeMode.LIGHT, AppTheme.load(context))
    }

    @Test
    fun save_ignores_invalid_value() {
        AppTheme.save(context, ThemeMode.DARK)
        AppTheme.save(context, "neon")
        assertEquals(ThemeMode.DARK, AppTheme.load(context))
    }

    @Test
    fun dark_resolution_follows_mode_then_system() {
        assertTrue(isDarkTheme(ThemeMode.DARK, systemDark = false))
        assertFalse(isDarkTheme(ThemeMode.LIGHT, systemDark = true))
        assertTrue(isDarkTheme(ThemeMode.SYSTEM, systemDark = true))
        assertFalse(isDarkTheme(ThemeMode.SYSTEM, systemDark = false))
    }
}
