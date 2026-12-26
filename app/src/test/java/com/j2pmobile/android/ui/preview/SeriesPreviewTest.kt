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
import com.j2pmobile.android.SeriesData
import com.j2pmobile.android.SeriesWork
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.SeriesScreen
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

/** Pixiv 系列页渲染预览（Task 5.3）：静态假数据 + 本地占位封面，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class SeriesPreviewTest {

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

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1150dp-xxxhdpi")
    fun series_illust_light() {
        render("preview_series_illust_light.png") {
            SeriesScreen(
                kind = "illust",
                seriesId = "277399",
                onOpenAlbum = { _, _, _ -> },
                onOpenNovel = {},
                onOpenArtist = {},
                modifier = Modifier.fillMaxSize(),
                autoLoad = false,
                previewData = fakeIllustSeries(),
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1100dp-xxxhdpi")
    fun series_novel_light() {
        render("preview_series_novel_light.png") {
            SeriesScreen(
                kind = "novel",
                seriesId = "16018060",
                onOpenAlbum = { _, _, _ -> },
                onOpenNovel = {},
                onOpenArtist = {},
                modifier = Modifier.fillMaxSize(),
                autoLoad = false,
                previewData = fakeNovelSeries(),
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

    private fun fakeIllustSeries() = SeriesData(
        kind = "illust",
        seriesId = "277399",
        title = "示例系列标题：短篇合集占位",
        description = "示例系列简介占位：用于展示系列页头部的简介排版，超出三行后以省略号截断。",
        coverUrl = coverUrl(0),
        authorId = "00000001",
        authorName = "示例作者A",
        total = 6,
        works = listOf(
            illustWork(1, "示例第一话标题", 8, cover = 1),
            illustWork(2, "示例第二话标题：较长标题用于展示两行截断与省略效果", 12, cover = 2),
            illustWork(3, "", 4, cover = 3),
            illustWork(4, "示例第四话标题（R18 标记）", 6, cover = 4, r18 = true),
            illustWork(5, "示例第五话标题（缺封面用序号占位）", 2, cover = -1),
            illustWork(6, "示例第六话标题", 10, cover = 5),
        ),
    )

    private fun fakeNovelSeries() = SeriesData(
        kind = "novel",
        seriesId = "16018060",
        title = "示例小说系列名：幼驯染博士（占位）",
        description = "示例小说系列简介占位：用于展示简介排版与三行截断。",
        coverUrl = coverUrl(6),
        authorId = "00000002",
        authorName = "示例作者B",
        total = 12,
        hasMore = true,
        lastOrder = 4,
        works = listOf(
            novelWork(1, "示例第一章标题", 12604, cover = 1),
            novelWork(2, "示例第二章标题：副标题也会按两行截断展示", 8420, cover = 2),
            novelWork(3, "", 15300, cover = -1),
            novelWork(4, "示例第四章标题（R18 标记）", 6102, cover = 3, r18 = true),
        ),
    )

    private fun illustWork(
        order: Int,
        title: String,
        pages: Int,
        cover: Int,
        r18: Boolean = false,
    ) = SeriesWork(
        workId = "w$order",
        order = order,
        title = title,
        coverUrl = if (cover >= 0) coverUrl(cover) else "",
        kind = "illust",
        r18 = r18,
        author = "示例作者A",
        authorId = "00000001",
        pageCount = pages,
    )

    private fun novelWork(
        order: Int,
        title: String,
        words: Int,
        cover: Int,
        r18: Boolean = false,
    ) = SeriesWork(
        workId = "n$order",
        order = order,
        title = title,
        coverUrl = if (cover >= 0) coverUrl(cover) else "",
        kind = "novel",
        r18 = r18,
        author = "示例作者B",
        authorId = "00000002",
        wordCount = words,
        readingTime = words / 400,
    )

    private fun coverUrl(index: Int): String = "https://preview.local/series_cover_$index.jpg"

    private fun seedCovers() {
        val palettes = listOf(
            0xFFBBDEFB.toInt() to 0xFF90CAF9.toInt(),
            0xFFC8E6C9.toInt() to 0xFFA5D6A7.toInt(),
            0xFFFFE0B2.toInt() to 0xFFFFCC80.toInt(),
            0xFFF8BBD0.toInt() to 0xFFF48FB1.toInt(),
            0xFFD1C4E9.toInt() to 0xFFB39DDB.toInt(),
            0xFFB2DFDB.toInt() to 0xFF80CBC4.toInt(),
            0xFFFFCCBC.toInt() to 0xFFFFAB91.toInt(),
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
            CoverCache.put(coverUrl(index), bitmap)
        }
    }
}
