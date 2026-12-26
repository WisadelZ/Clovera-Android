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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PixivHomeIllustData
import com.j2pmobile.android.ShelfItem
import com.j2pmobile.android.ui.ContinueReadingContent
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.LocalSfw
import com.j2pmobile.android.ui.PixivExploreScreen
import com.j2pmobile.android.ui.PixivExploreState
import com.j2pmobile.android.ui.PixivHomeLoad
import com.j2pmobile.android.ui.SfwController
import com.j2pmobile.android.ui.SfwGateDialog
import com.j2pmobile.android.ui.SfwPending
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

/** Task 2.19 Pixiv SFW 渲染预览：静态假数据 + 本地占位图，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class SfwPreviewTest {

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
    fun sfw_gate_dialog_light() {
        composeRule.setContent {
            Jm2pdfTheme(mode = ThemeMode.LIGHT) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    SfwGateDialog(
                        pending = SfwPending(
                            key = "pixiv|153634872",
                            title = "示例作品标题占位：夏日的海边与风铃",
                            onAllow = {},
                        ),
                        onGoSettings = {},
                        onAllow = {},
                        onCancel = {},
                    )
                }
            }
        }
        composeRule.onNode(isDialog()).captureRoboImage("preview_sfw_gate_dialog_light.png")
    }

    @Test
    fun sfw_explore_illust_off_light() {
        render("preview_sfw_explore_off_light.png", sfwEnabled = false) {
            PixivExploreScreen(
                state = exploreState(),
                onOpenAlbum = {},
                onOpenRanking = {},
                onOpenTagSearch = { _, _ -> },
                modifier = Modifier.fillMaxSize(),
                workStates = LocalWorkStatesData(),
                hideDownloaded = false,
                onToggleHideDownloaded = {},
                sfwEnabled = false,
                onToggleSfw = {},
            )
        }
    }

    @Test
    fun sfw_explore_illust_on_light() {
        render("preview_sfw_explore_on_light.png", sfwEnabled = true) {
            PixivExploreScreen(
                state = exploreState(),
                onOpenAlbum = {},
                onOpenRanking = {},
                onOpenTagSearch = { _, _ -> },
                modifier = Modifier.fillMaxSize(),
                workStates = LocalWorkStatesData(),
                hideDownloaded = false,
                onToggleHideDownloaded = {},
                sfwEnabled = true,
                onToggleSfw = {},
            )
        }
    }

    @Test
    fun sfw_local_covers_on_light() {
        render("preview_sfw_local_covers_on_light.png", sfwEnabled = true) {
            ContinueReadingContent(
                entries = mixedShelf(),
                error = null,
                onOpen = {},
                onRemove = {},
                onRetry = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun sfw_local_covers_off_light() {
        render("preview_sfw_local_covers_off_light.png", sfwEnabled = false) {
            ContinueReadingContent(
                entries = mixedShelf(),
                error = null,
                onOpen = {},
                onRemove = {},
                onRetry = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    private fun exploreState() = PixivExploreState().apply {
        illust = PixivHomeLoad(
            data = PixivHomeIllustData(
                ranking = listOf(
                    work("153634801", "示例插画榜第一位：夏日海风", 0, rank = 1),
                    work("153634802", "示例插画榜第二位：R18 示例作品", 1, r18 = true, rank = 2),
                    work("153634803", "示例插画榜第三位：夜色列车", 2, rank = 3),
                ),
                recommend = listOf(
                    work("153634811", "示例推荐一：original 少女插画", 3),
                    work("153634812", "示例推荐二：R18 示例作品", 4, r18 = true),
                    work("153634813", "示例推荐三：风景速写", 5),
                    work("153634814", "示例推荐四：猫咪与毛线", 6),
                ),
                popularTags = listOf("オリジナル", "女の子", "風景", "猫"),
            )
        )
    }

    private fun mixedShelf() = listOf(
        ShelfItem(
            id = "153634821",
            name = "继续阅读示例：R18 本地封面虚化",
            author = "示例画师B",
            coverUrl = coverUrl(4),
            source = "pixiv",
            kind = "manga",
            hasProgress = true,
            page = 4,
            total = 32,
            online = true,
            r18 = true,
        ),
        ShelfItem(
            id = "153634822",
            name = "继续阅读示例：普通 SFW 封面",
            author = "示例画师A",
            coverUrl = coverUrl(0),
            source = "pixiv",
            kind = "manga",
            hasProgress = true,
            page = 2,
            total = 18,
            online = true,
        ),
        ShelfItem(
            id = "3076606",
            name = "继续阅读示例：R18 小说封面虚化",
            author = "示例作者楽川楽",
            coverUrl = coverUrl(1),
            source = "pixiv",
            kind = "novel",
            hasProgress = true,
            percent = 0.42,
            online = true,
            r18 = true,
        ),
        ShelfItem(
            id = "3076607",
            name = "继续阅读示例：普通小说",
            author = "示例作者C",
            coverUrl = coverUrl(2),
            source = "pixiv",
            kind = "novel",
            hasProgress = true,
            percent = 0.75,
            online = true,
        ),
    )

    private fun work(
        id: String,
        name: String,
        coverIndex: Int,
        r18: Boolean = false,
        rank: Int? = null,
    ) = AlbumItem(
        id = id,
        name = name,
        author = "示例画师A",
        coverUrl = coverUrl(coverIndex),
        source = "pixiv",
        kind = MediaKind.ILLUST,
        authorId = "1001",
        r18 = r18,
        pageCount = 1,
        bookmarkCount = 1280,
        rank = rank,
    )

    private fun render(
        file: String,
        sfwEnabled: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        val controller = SfwController().apply { enabled = sfwEnabled }
        composeRule.setContent {
            CompositionLocalProvider(LocalSfw provides controller) {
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
        composeRule.onRoot().captureRoboImage(file)
    }

    private fun coverUrl(index: Int): String = "https://preview.local/sfw_cover_$index.jpg"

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
            val bitmap = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 300f, 450f, start, end, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, 300f, 450f, paint)
            paint.shader = null
            paint.color = AndroidColor.argb(90, 255, 255, 255)
            canvas.drawCircle(220f, 130f, 76f, paint)
            paint.color = AndroidColor.WHITE
            paint.textSize = 96f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText("${index + 1}", 150f, 280f, paint)
            CoverCache.put(coverUrl(index), bitmap)
        }
    }
}
