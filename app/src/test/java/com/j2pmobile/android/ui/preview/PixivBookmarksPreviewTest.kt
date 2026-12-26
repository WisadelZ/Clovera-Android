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
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PixivBookmarkTag
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PixivBookmarksContent
import com.j2pmobile.android.ui.PixivBookmarksUiState
import com.j2pmobile.android.ui.ThemeMode
import com.j2pmobile.android.ui.components.CoverCache
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Task 3.7 服务端书签页渲染预览：静态假数据 + 本地占位封面，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class PixivBookmarksPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        CoverCache.clear()
        seedCovers()
    }

    @After
    fun tearDown() {
        CoverCache.clear()
    }

    private fun tags() = listOf(
        PixivBookmarkTag("オリジナル", 12),
        PixivBookmarkTag("風景", 8),
        PixivBookmarkTag("女の子", 5),
    )

    private fun illusts(count: Int = 8) = (0 until count).map { index ->
        AlbumItem(
            id = "b$index",
            name = "示例书签插画标题占位 ${index + 1}",
            author = "示例画师",
            coverUrl = coverUrl(index % 12),
            source = "pixiv",
            kind = MediaKind.ILLUST,
            authorId = "99",
            illustType = if (index % 3 == 1) 1 else 0,
            pageCount = (index % 4) + 1,
            bookmarkCount = 1200 - index * 37,
            r18 = false,
        )
    }

    private fun novels(count: Int = 4) = (0 until count).map { index ->
        AlbumItem(
            id = "n$index",
            name = "示例书签小说标题占位 ${index + 1}，单行截断展示",
            author = "示例作者${('A' + index)}",
            coverUrl = coverUrl((index + 4) % 12),
            source = "pixiv",
            kind = MediaKind.NOVEL,
            authorId = "99",
            pageCount = 1,
            bookmarkCount = 1234 - index * 111,
            textCount = 12604 - index * 1024,
            readingTime = 480 - index * 30,
            tags = listOf("标签占位一", "标签占位二", "标签占位三"),
        )
    }

    private fun states() = LocalWorkStatesData(
        downloaded = setOf("pixiv|b0"),
        bookmarked = setOf("pixiv|b1", "pixiv|n1"),
        read = setOf("pixiv|b2"),
    )

    @Composable
    private fun Content(ui: PixivBookmarksUiState) {
        PixivBookmarksContent(
            ui = ui,
            workStates = states(),
            modifier = Modifier.fillMaxSize(),
        )
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h980dp-xxxhdpi")
    fun bookmarks_illust_light() {
        render("preview_pixiv_bookmarks_illust_light.png") {
            Content(
                PixivBookmarksUiState(
                    kind = MediaKind.ILLUST,
                    tags = tags(),
                    items = illusts(8),
                    total = 40,
                    hasMore = true,
                )
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h980dp-xxxhdpi")
    fun bookmarks_novel_light() {
        render("preview_pixiv_bookmarks_novel_light.png") {
            Content(
                PixivBookmarksUiState(
                    kind = MediaKind.NOVEL,
                    tags = tags(),
                    items = novels(4),
                    total = 12,
                    hasMore = true,
                )
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h980dp-xxxhdpi")
    fun bookmarks_filtered_light() {
        render("preview_pixiv_bookmarks_filtered_light.png") {
            Content(
                PixivBookmarksUiState(
                    kind = MediaKind.ILLUST,
                    tag = "オリジナル",
                    workTag = "风景",
                    order = "oldest",
                    period = "custom",
                    tags = tags(),
                    items = illusts(4),
                    total = 4,
                    hasMore = false,
                )
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
    fun bookmarks_empty_filtered_light() {
        render("preview_pixiv_bookmarks_empty_light.png") {
            Content(
                PixivBookmarksUiState(
                    kind = MediaKind.ILLUST,
                    tag = "風景",
                    tags = tags(),
                    items = emptyList(),
                )
            )
        }
    }

    @Test
    fun bookmarks_logged_out_light() {
        render("preview_pixiv_bookmarks_logged_out_light.png") {
            Content(PixivBookmarksUiState(loggedOut = true))
        }
    }

    @Test
    fun bookmarks_error_light() {
        render("preview_pixiv_bookmarks_error_light.png") {
            Content(
                PixivBookmarksUiState(
                    tags = tags(),
                    error = "网络连接失败，请检查网络或代理设置后重试",
                )
            )
        }
    }

    @Test
    fun bookmarks_loading_light() {
        // 加载态含无限循环进度动画：冻结测试时钟避免空闲等待被拖住
        composeRule.mainClock.autoAdvance = false
        render("preview_pixiv_bookmarks_loading_light.png") {
            Content(
                PixivBookmarksUiState(
                    tags = tags(),
                    loading = true,
                )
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

    private fun coverUrl(index: Int): String = "https://preview.local/bookmark_cover_$index.jpg"

    private fun seedCovers() {
        val palettes = listOf(
            0xFFBBDEFB.toInt() to 0xFF90CAF9.toInt(),
            0xFFC8E6C9.toInt() to 0xFFA5D6A7.toInt(),
            0xFFFFE0B2.toInt() to 0xFFFFCC80.toInt(),
            0xFFF8BBD0.toInt() to 0xFFF48FB1.toInt(),
            0xFFD1C4E9.toInt() to 0xFFB39DDB.toInt(),
            0xFFB2DFDB.toInt() to 0xFF80CBC4.toInt(),
            0xFFFFCCBC.toInt() to 0xFFFFAB91.toInt(),
            0xFFCFD8DC.toInt() to 0xFFB0BEC5.toInt(),
            0xFFE1F5FE.toInt() to 0xFF81D4FA.toInt(),
            0xFFF1F8E9.toInt() to 0xFFC5E1A5.toInt(),
            0xFFFCE4EC.toInt() to 0xFFF8BBD0.toInt(),
            0xFFEDE7F6.toInt() to 0xFFB39DDB.toInt(),
        )
        palettes.forEachIndexed { index, (start, end) ->
            val bitmap = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(
                0f, 0f, 300f, 400f, start, end, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, 300f, 400f, paint)
            paint.shader = null
            paint.color = AndroidColor.argb(90, 255, 255, 255)
            canvas.drawCircle(220f, 110f, 70f, paint)
            paint.color = AndroidColor.WHITE
            paint.textSize = 72f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText("${index + 1}", 150f, 230f, paint)
            CoverCache.put(coverUrl(index), bitmap)
        }
    }
}
