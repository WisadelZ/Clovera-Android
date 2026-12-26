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
import com.j2pmobile.android.PixivCommentItem
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PixivCommentsScreen
import com.j2pmobile.android.ui.PixivCommentsSection
import com.j2pmobile.android.ui.PixivCommentsState
import com.j2pmobile.android.ui.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Task 3.14 评论区 / 独立评论页渲染预览：静态假评论，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class PixivCommentsPreviewTest {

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

    private val rootComments = listOf(
        PixivCommentItem(
            id = "240994312",
            userId = "132366289",
            userName = "明日与鱼",
            comment = "画得真好(heart)(heart)",
            commentDate = "2026-12-26 10:17",
            hasReplies = true,
        ),
        PixivCommentItem(
            id = "241011924",
            userId = "132347067",
            userName = "zy",
            comment = "",
            stampId = "304",
            commentDate = "2026-12-26 16:12",
        ),
        PixivCommentItem(
            id = "241047566",
            userId = "132389647",
            userName = "k1f4xia",
            comment = "!",
            commentDate = "2026-12-27 01:05",
        ),
    )

    private val replies = listOf(
        PixivCommentItem(
            id = "240870241",
            userId = "110146829",
            userName = "妖怪いやらし",
            comment = "おかか！",
            commentDate = "2026-12-24 21:02",
            replyToUserName = "明日与鱼",
        ),
    )

    @Test
    fun comments_section_light() {
        render("preview_pixiv_comments_section_light.png") {
            PixivCommentsSection(
                state = PixivCommentsState(items = rootComments, hasNext = true, loaded = true),
                onRetry = {},
                onOpenAll = {},
                modifier = Modifier.fillMaxSize(),
                previewReplies = replies,
            )
        }
    }

    @Test
    fun comments_page_light() {
        render("preview_pixiv_comments_page_light.png") {
            PixivCommentsScreen(
                kind = "illust",
                workId = "153607983",
                modifier = Modifier.fillMaxSize(),
                previewState = PixivCommentsState(
                    items = rootComments,
                    hasNext = true,
                    nextOffset = 3,
                    loaded = true,
                ),
                previewReplies = replies,
            )
        }
    }

    @Test
    fun comments_page_empty_light() {
        render("preview_pixiv_comments_page_empty_light.png") {
            PixivCommentsScreen(
                kind = "novel",
                workId = "29964998",
                modifier = Modifier.fillMaxSize(),
                previewState = PixivCommentsState(loaded = true),
            )
        }
    }
}
