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
import com.j2pmobile.android.PixivBookmarkTag
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PixivBookmarkTagManageScreen
import com.j2pmobile.android.ui.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Task 3.11.2 书签标签管理页渲染预览：静态假标签，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class PixivBookmarkTagManagePreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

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

    @Test
    fun tag_manage_list_light() {
        render("preview_pixiv_bookmark_tag_manage_list_light.png") {
            PixivBookmarkTagManageScreen(
                kind = "illust",
                modifier = Modifier.fillMaxSize(),
                previewTags = listOf(
                    PixivBookmarkTag("オリジナル", 12),
                    PixivBookmarkTag("風景", 8),
                    PixivBookmarkTag("女の子", 5),
                ),
            )
        }
    }

    @Test
    fun tag_manage_empty_light() {
        render("preview_pixiv_bookmark_tag_manage_empty_light.png") {
            PixivBookmarkTagManageScreen(
                kind = "novel",
                modifier = Modifier.fillMaxSize(),
                previewTags = emptyList(),
            )
        }
    }
}
