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
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.SettingsCategory
import com.j2pmobile.android.ui.SettingsScreen
import com.j2pmobile.android.ui.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 设置页渲染预览：本地收藏数据区域的「导出 Pixiv 书签与收藏」入口（Task 3.12）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h2200dp-xxxhdpi")
class SettingsPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun settings_export_backup_light() {
        render("preview_settings_export_backup_light.png") {
            SettingsScreen(
                themeMode = ThemeMode.LIGHT,
                onThemeModeChange = {},
                onRecreate = {},
                onClearCache = {},
                isDownloadActive = { false },
                onCheckUpdate = {},
                onLocalDataImported = {},
                sfwEnabled = false,
                onSfwToggle = {},
                autoLoad = false,
            )
        }
    }

    @Test
    fun settings_category_account_platform_light() {
        render("preview_settings_category_account_platform_light.png") {
            SettingsScreen(
                themeMode = ThemeMode.LIGHT,
                onThemeModeChange = {},
                onRecreate = {},
                onClearCache = {},
                isDownloadActive = { false },
                onCheckUpdate = {},
                onLocalDataImported = {},
                sfwEnabled = false,
                onSfwToggle = {},
                category = SettingsCategory.ACCOUNT_PLATFORM,
                autoLoad = false,
            )
        }
    }

    private fun render(file: String, content: @Composable () -> Unit) {
        composeRule.setContent {
            Jm2pdfTheme(mode = ThemeMode.LIGHT) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    content()
                }
            }
        }
        composeRule.onRoot().captureRoboImage(file)
    }
}
