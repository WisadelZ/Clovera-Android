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
package com.j2pmobile.android.ui.preview

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.NovelBackground
import com.j2pmobile.android.ui.NovelLineSpacing
import com.j2pmobile.android.ui.NovelReaderSettingsScreen
import com.j2pmobile.android.ui.NovelReaderStyleState
import com.j2pmobile.android.ui.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 第三轮：小说阅读设置页（背景主题 / 字号 / 行距）渲染预览。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class NovelReaderSettingsPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun settings_light() {
        val app: Application = ApplicationProvider.getApplicationContext()
        val style = NovelReaderStyleState(app)
        style.updateBackground(NovelBackground.DAY)
        style.updateFontSize(18)
        style.updateLineSpacing(NovelLineSpacing.NORMAL)
        composeRule.setContent {
            Jm2pdfTheme(mode = ThemeMode.LIGHT) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    NovelReaderSettingsScreen(style = style, modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.onRoot().captureRoboImage("preview_novel_reader_settings_light.png")
    }

    @Test
    fun settings_night() {
        val app: Application = ApplicationProvider.getApplicationContext()
        val style = NovelReaderStyleState(app)
        style.updateBackground(NovelBackground.NIGHT)
        style.updateFontSize(20)
        style.updateLineSpacing(NovelLineSpacing.LOOSE)
        composeRule.setContent {
            Jm2pdfTheme(mode = ThemeMode.DARK) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    NovelReaderSettingsScreen(style = style, modifier = Modifier.fillMaxSize())
                }
            }
        }
        composeRule.onRoot().captureRoboImage("preview_novel_reader_settings_night.png")
    }
}
