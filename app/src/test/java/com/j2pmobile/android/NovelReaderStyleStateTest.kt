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
import androidx.test.core.app.ApplicationProvider
import com.j2pmobile.android.ui.NovelBackground
import com.j2pmobile.android.ui.NovelLineSpacing
import com.j2pmobile.android.ui.NovelReaderPrefs
import com.j2pmobile.android.ui.NovelReaderStyleState
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 第三轮：小说排版共享状态（字号 14–28 步长 2、行距/背景持久化）。 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class NovelReaderStyleStateTest {

    private lateinit var app: Application

    @Before
    fun setUp() {
        app = ApplicationProvider.getApplicationContext<Application>()
        val style = NovelReaderStyleState(app)
        style.updateFontSize(18)
        style.updateLineSpacing(NovelLineSpacing.NORMAL)
        style.updateBackground(NovelBackground.DAY)
    }

    @Test
    fun step_font_respects_bounds_and_persists() {
        val style = NovelReaderStyleState(app)
        style.stepFont(-1)
        assertEquals(16, style.fontSize)
        style.updateFontSize(14)
        style.stepFont(-1)
        assertEquals(14, style.fontSize)
        style.updateFontSize(28)
        style.stepFont(1)
        assertEquals(28, style.fontSize)
        assertEquals(28, NovelReaderPrefs.fontSize(app))
    }

    @Test
    fun spacing_and_background_persist() {
        val style = NovelReaderStyleState(app)
        style.updateLineSpacing(NovelLineSpacing.LOOSE)
        style.updateBackground(NovelBackground.EYE)
        assertEquals(NovelLineSpacing.LOOSE, NovelReaderPrefs.lineSpacing(app))
        assertEquals(NovelBackground.EYE, NovelReaderPrefs.background(app))
        val reloaded = NovelReaderStyleState(app)
        assertEquals(NovelLineSpacing.LOOSE, reloaded.lineSpacing)
        assertEquals(NovelBackground.EYE, reloaded.background)
    }
}
