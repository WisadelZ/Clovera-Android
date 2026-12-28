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
import com.j2pmobile.android.PixivNovelMarker
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PixivNovelMarkersContent
import com.j2pmobile.android.ui.PixivNovelMarkersUiState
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

/** 第三轮：官方「しおり」书签页渲染预览（列表 / 空态 / 未登录）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class PixivNovelMarkersPreviewTest {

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

    private fun markers() = listOf(
        PixivNovelMarker(
            novelId = "29999726",
            title = "示例书签小说标题占位一：宇宙よりも尊いものがあった",
            seriesTitle = "示例系列名称占位",
            seriesId = "14062551",
            coverUrl = coverUrl(0),
            charCount = 1318,
            authorId = "54098343",
            markerId = "29999726",
            tt = "tt0",
        ),
        PixivNovelMarker(
            novelId = "3076606",
            title = "示例书签小说标题占位二（无系列、较长标题会换行展示）",
            coverUrl = coverUrl(1),
            charCount = 20480,
            authorId = "123456",
            markerId = "3076606",
            tt = "tt1",
        ),
        PixivNovelMarker(
            novelId = "3088001",
            title = "示例书签小说标题占位三",
            seriesTitle = "另一个示例系列",
            seriesId = "14062552",
            coverUrl = coverUrl(2),
            charCount = 512,
            authorId = "778899",
            markerId = "3088001",
            tt = "tt2",
        ),
    )

    @Composable
    private fun Content(ui: PixivNovelMarkersUiState) {
        PixivNovelMarkersContent(ui = ui, modifier = Modifier.fillMaxSize())
    }

    @Test
    fun list_light() {
        render("preview_shiori_list_light.png") {
            Content(PixivNovelMarkersUiState(items = markers()))
        }
    }

    @Test
    fun empty_light() {
        render("preview_shiori_empty_light.png") {
            Content(PixivNovelMarkersUiState(items = emptyList()))
        }
    }

    @Test
    fun logged_out_light() {
        render("preview_shiori_logged_out_light.png") {
            Content(PixivNovelMarkersUiState(loggedOut = true))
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

    private fun coverUrl(index: Int): String = "https://preview.local/shiori_cover_$index.jpg"

    private fun seedCovers() {
        val palettes = listOf(
            0xFFBBDEFB.toInt() to 0xFF90CAF9.toInt(),
            0xFFC8E6C9.toInt() to 0xFFA5D6A7.toInt(),
            0xFFFFE0B2.toInt() to 0xFFFFCC80.toInt(),
        )
        palettes.forEachIndexed { index, (start, end) ->
            val bitmap = Bitmap.createBitmap(200, 280, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(
                0f, 0f, 200f, 280f, start, end, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, 200f, 280f, paint)
            paint.shader = null
            paint.color = AndroidColor.WHITE
            paint.textSize = 60f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText("${index + 1}", 100f, 160f, paint)
            CoverCache.put(coverUrl(index), bitmap)
        }
    }
}
