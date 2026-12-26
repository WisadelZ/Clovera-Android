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
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.AlbumSearchData
import com.j2pmobile.android.IllustType
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.ui.DownloadScreen
import com.j2pmobile.android.ui.DownloadState
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.QueueState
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

/** 下载页渲染预览（Task 4.7.1）：静态假数据 + 本地占位封面，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class DownloadPreviewTest {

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
    @Config(qualifiers = "zh-rCN-w411dp-h1200dp-xxxhdpi")
    fun download_jm_search_result_light() {
        val state = baseState().apply {
            activeSource = "jm"
            jmIdsText = "350234, 422251"
            jmSearchId = "350234"
            jmResult = AlbumSearchData(
                id = "350234",
                name = "示例本子标题一",
                pages = 42,
                chapters = 2,
                tags = "示例标签, 纯爱",
                url = "https://preview.local/jm/350234",
                coverUrl = coverUrl(0),
            )
        }
        render { DownloadScreen(state = state, queue = QueueState(), onOpenTasks = {}) }
        composeRule.onRoot().captureRoboImage("preview_download_jm_result.png")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1200dp-xxxhdpi")
    fun download_pixiv_search_result_light() {
        val state = baseState().apply {
            activeSource = "pixiv"
            pixivIdsText = "153634872"
            pixivSearchId = "153634872"
            pixivResult = AlbumSearchData(
                id = "153634872",
                name = "示例插画标题一",
                pages = 5,
                chapters = 1,
                tags = "オリジナル, 風景",
                url = "https://www.pixiv.net/artworks/153634872",
                coverUrl = coverUrl(1),
                source = "pixiv",
                kind = MediaKind.ILLUST,
                mediaType = "images",
                illustType = IllustType.MULTI,
                downloadable = true,
            )
        }
        render { DownloadScreen(state = state, queue = QueueState(), onOpenTasks = {}) }
        composeRule.onRoot().captureRoboImage("preview_download_pixiv_result.png")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1200dp-xxxhdpi")
    fun download_pixiv_novel_unsupported_light() {
        val state = baseState().apply {
            activeSource = "pixiv"
            pixivIdsText = ""
            pixivSearchId = "20123456"
            pixivResult = AlbumSearchData(
                id = "20123456",
                name = "示例小说标题一",
                pages = 0,
                chapters = 1,
                tags = "示例标签",
                url = "https://www.pixiv.net/novel/show.php?id=20123456",
                coverUrl = coverUrl(2),
                source = "pixiv",
                kind = MediaKind.NOVEL,
                mediaType = "text",
                isAnimated = false,
                readingTime = 600,
                textCount = 8600,
                downloadable = false,
            )
        }
        render { DownloadScreen(state = state, queue = QueueState(), onOpenTasks = {}) }
        composeRule.onRoot().captureRoboImage("preview_download_pixiv_novel_unsupported.png")
    }

    private fun render(content: @androidx.compose.runtime.Composable () -> Unit) {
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
    }

    /** `loaded = true`：跳过 `LaunchedEffect(Unit)` 里的 `ApiBridge.loadConfig()`（下载页 266–274 行）。 */
    private fun baseState() = DownloadState().apply {
        loaded = true
        downloadDir = "/storage/emulated/0/Android/data/com.j2pmobile.android/files/download"
        toPdf = true
        discardImages = false
        mergeChapters = true
        threadImage = "30"
        threadPhoto = "16"
        taskConcurrency = "2"
    }

    private fun coverUrl(index: Int): String = "https://preview.local/download_cover_$index.jpg"

    private fun seedCovers() {
        val palettes = listOf(
            0xFFBBDEFB.toInt() to 0xFF90CAF9.toInt(),
            0xFFFFE0B2.toInt() to 0xFFFFCC80.toInt(),
            0xFFD1C4E9.toInt() to 0xFFB39DDB.toInt(),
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
