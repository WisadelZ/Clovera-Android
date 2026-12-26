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
import com.j2pmobile.android.LibraryEntry
import com.j2pmobile.android.ui.ExplorerCoverCache
import com.j2pmobile.android.ui.ExplorerScreen
import com.j2pmobile.android.ui.ExplorerState
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.ThemeMode
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 资源管理器渲染预览：来源筛选胶囊与 JM / Pixiv 来源角标（Task 4.10），静态假数据、不出网。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class ExplorerPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        ExplorerCoverCache.clear()
        seedCovers()
    }

    @After
    fun tearDown() {
        ExplorerCoverCache.clear()
    }

    @Test
    fun explorer_grid_all_light() {
        render("preview_explorer_grid_all_light.png", state(view = "grid", source = "all"))
    }

    @Test
    fun explorer_grid_pixiv_light() {
        render("preview_explorer_grid_pixiv_light.png", state(view = "grid", source = "pixiv"))
    }

    @Test
    fun explorer_list_all_light() {
        render("preview_explorer_list_all_light.png", state(view = "list", source = "all"))
    }

    @Test
    fun explorer_list_pixiv_light() {
        render("preview_explorer_list_pixiv_light.png", state(view = "list", source = "pixiv"))
    }

    private fun render(file: String, state: ExplorerState) {
        composeRule.setContent {
            Jm2pdfTheme(mode = ThemeMode.LIGHT) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ExplorerScreen(state = state, onOpenReader = {})
                }
            }
        }
        composeRule.onRoot().captureRoboImage(file)
    }

    private fun state(view: String, source: String) = ExplorerState().apply {
        dir = BASE_DIR
        rootDir = BASE_DIR
        subDir = ""
        entries = fakeEntries
        total = fakeEntries.size
        shown = fakeEntries.size
        loaded = true
        loading = false
        viewMode = view
        sourceFilter = source
    }

    private fun folder(name: String): String = "$BASE_DIR/$name"

    private fun pdf(name: String): String = "$BASE_DIR/$name.pdf"

    private val fakeEntries = listOf(
        LibraryEntry(
            name = "示例单章漫画 甲",
            pdf = pdf("100001"),
            folder = folder("100001"),
            isBundle = false,
            hasPdf = true,
            hasFolder = true,
            size = 25_000_000L,
            source = "jm",
        ),
        LibraryEntry(
            name = "示例多章本 乙",
            pdf = "",
            folder = folder("100002"),
            isBundle = true,
            hasPdf = true,
            hasFolder = true,
            size = 68_000_000L,
            source = "jm",
        ),
        LibraryEntry(
            name = "示例插画作品 丙",
            pdf = pdf("pixiv-153634872"),
            folder = folder("pixiv-153634872"),
            isBundle = false,
            hasPdf = true,
            hasFolder = true,
            size = 8_400_000L,
            source = "pixiv",
        ),
        LibraryEntry(
            name = "示例图片收藏 丁",
            pdf = "",
            folder = folder("pixiv-153634999"),
            isBundle = false,
            hasPdf = false,
            hasFolder = true,
            size = 3_200_000L,
            source = "pixiv",
        ),
    )

    private fun seedCovers() {
        val palettes = listOf(
            0xFFBBDEFB.toInt() to 0xFF90CAF9.toInt(),
            0xFFC8E6C9.toInt() to 0xFFA5D6A7.toInt(),
            0xFFFFE0B2.toInt() to 0xFFFFCC80.toInt(),
            0xFFF8BBD0.toInt() to 0xFFF48FB1.toInt(),
            0xFFD1C4E9.toInt() to 0xFFB39DDB.toInt(),
            0xFFB2DFDB.toInt() to 0xFF80CBC4.toInt(),
        )
        val paths = fakeEntries.flatMap { listOf(it.folder, it.pdf) }.filter { it.isNotEmpty() }
        paths.forEachIndexed { index, path ->
            val (start, end) = palettes[index % palettes.size]
            val bitmap = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 300f, 400f, start, end, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, 300f, 400f, paint)
            paint.shader = null
            paint.color = AndroidColor.argb(90, 255, 255, 255)
            canvas.drawCircle(220f, 110f, 70f, paint)
            ExplorerCoverCache.put(path, bitmap)
        }
    }

    private companion object {
        const val BASE_DIR = "/storage/emulated/0/Android/data/com.j2pmobile.android/files/downloads"
    }
}
