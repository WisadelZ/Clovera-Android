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
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.ProviderRankingCaps
import com.j2pmobile.android.ProviderState
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.RankingScreen
import com.j2pmobile.android.ui.RankingState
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

/** Pixiv 排行榜渲染预览：静态假数据 + 本地占位封面，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class RankingPreviewTest {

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
    @Config(qualifiers = "zh-rCN-w411dp-h1350dp-xxxhdpi")
    fun ranking_pixiv_illust_light() {
        val state = prefilled(MediaKind.ILLUST, "day", fakeIllustWorks())
        render(state) { RankingScreen(state = state, onOpenAlbum = { _, _ -> }, providers = fakeProviders()) }
        composeRule.onRoot().captureRoboImage("preview_ranking_pixiv_illust.png")
    }

    @Test
    fun ranking_pixiv_manga_original_light() {
        val state = prefilled(MediaKind.MANGA, "original", fakeMixedWorks())
        render(state) { RankingScreen(state = state, onOpenAlbum = { _, _ -> }, providers = fakeProviders()) }
        composeRule.onRoot().captureRoboImage("preview_ranking_pixiv_manga_original.png")
    }

    @Test
    fun ranking_pixiv_novel_light() {
        val state = prefilled(MediaKind.NOVEL, "week", fakeNovelWorks())
        render(state) { RankingScreen(state = state, onOpenAlbum = { _, _ -> }, providers = fakeProviders()) }
        composeRule.onRoot().captureRoboImage("preview_ranking_pixiv_novel.png")
    }

    @Test
    fun ranking_pixiv_auth_light() {
        val state = prefilled(MediaKind.ILLUST, "day", emptyList())
        state.hasMore = false
        state.date = ""
        state.errorMessage = "需要登录或完成人机验证"
        state.errorCode = "challenge_required"
        render(state) { RankingScreen(state = state, onOpenAlbum = { _, _ -> }, providers = fakeProviders()) }
        composeRule.onRoot().captureRoboImage("preview_ranking_pixiv_auth.png")
    }

    @Test
    fun ranking_pixiv_date_picked_light() {
        val state = prefilled(MediaKind.ILLUST, "day", fakeIllustWorks())
        state.pickedDate = "20261220"
        render(state) { RankingScreen(state = state, onOpenAlbum = { _, _ -> }, providers = fakeProviders()) }
        composeRule.onRoot().captureRoboImage("preview_ranking_pixiv_date_picked.png")
    }

    @Test
    fun ranking_pixiv_date_pick_empty_light() {
        val state = prefilled(MediaKind.ILLUST, "day", fakeIllustWorks())
        state.date = ""
        state.dateRangeText = ""
        render(state) { RankingScreen(state = state, onOpenAlbum = { _, _ -> }, providers = fakeProviders()) }
        composeRule.onRoot().captureRoboImage("preview_ranking_pixiv_date_pick_empty.png")
    }

    private fun render(state: RankingState, content: @androidx.compose.runtime.Composable () -> Unit) {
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

    private fun prefilled(content: String, kind: String, works: List<AlbumItem>): RankingState {
        val state = RankingState()
        state.source = "pixiv"
        state.content = content
        state.kind = kind
        state.items = works
        state.uiPage = 1
        state.total = if (content == MediaKind.NOVEL) 0 else 1000
        state.rankTotal = 1000
        state.date = "20261224"
        state.hasMore = works.isNotEmpty()
        state.searching = false
        state.loadedSeq = state.openSeq
        return state
    }

    private fun fakeProviders() = listOf(
        ProviderState(
            id = "pixiv",
            name = "Pixiv",
            ranking = ProviderRankingCaps(
                kinds = listOf("day", "week", "month", "rookie", "original"),
            ),
        ),
    )

    private fun work(
        id: String,
        title: String,
        author: String,
        pages: Int,
        hearts: Int,
        cover: Int,
        rank: Int,
        kind: String = MediaKind.ILLUST,
    ) = AlbumItem(
        id = id,
        name = title,
        author = author,
        coverUrl = coverUrl(cover),
        source = "pixiv",
        kind = kind,
        authorId = "author_$author",
        illustType = if (kind == MediaKind.MANGA) 1 else 0,
        pageCount = pages,
        bookmarkCount = hearts,
        rank = rank,
    )

    private fun novel(
        id: String,
        title: String,
        author: String,
        chars: Int,
        hearts: Int,
        cover: Int,
        rank: Int,
    ) = AlbumItem(
        id = id,
        name = title,
        author = author,
        coverUrl = coverUrl(cover),
        source = "pixiv",
        kind = MediaKind.NOVEL,
        authorId = "author_$author",
        textCount = chars,
        wordCount = chars / 2,
        readingTime = chars / 8,
        bookmarkCount = hearts,
        rank = rank,
    )

    private fun coverUrl(index: Int): String = "https://preview.local/ranking_cover_$index.jpg"

    private fun fakeIllustWorks() = listOf(
        work("rk1", "示例插画标题一", "画师甲", 3, 12400, 0, 1),
        work("rk2", "示例插画标题二", "画师乙", 1, 9800, 1, 2),
        work("rk3", "示例插画标题三", "画师丙", 8, 8100, 2, 3),
        work("rk4", "示例插画标题四", "画师丁", 4, 7400, 3, 4),
        work("rk5", "示例插画标题五", "画师戊", 2, 6900, 4, 5),
        work("rk6", "示例插画标题六", "画师己", 6, 6100, 5, 6),
        work("rk7", "示例插画标题七", "画师庚", 5, 5400, 6, 7),
        work("rk8", "示例插画标题八", "画师辛", 12, 4900, 7, 8),
    )

    private fun fakeMixedWorks() = listOf(
        work("om1", "示例混合榜单一", "画师甲", 12, 11200, 0, 1, MediaKind.MANGA),
        work("om2", "示例混合榜单二", "画师乙", 3, 9300, 2, 2, MediaKind.ILLUST),
        work("om3", "示例混合榜单三", "画师丙", 18, 8100, 4, 3, MediaKind.MANGA),
        work("om4", "示例混合榜单四", "画师丁", 1, 7000, 1, 4, MediaKind.ILLUST),
        work("om5", "示例混合榜单五", "画师戊", 24, 6200, 3, 5, MediaKind.MANGA),
        work("om6", "示例混合榜单六", "画师己", 5, 5600, 5, 6, MediaKind.ILLUST),
    )

    private fun fakeNovelWorks() = listOf(
        novel("rnk1", "示例小说标题占位一，用于两行截断展示", "示例作者A", 12604, 9860, 0, 1),
        novel("rnk2", "示例小说标题占位二，用于两行截断展示", "示例作者B", 8420, 8420, 1, 2),
        novel("rnk3", "示例小说标题占位三，用于两行截断展示", "示例作者C", 15300, 7530, 2, 3),
        novel("rnk4", "示例小说标题占位四，用于两行截断展示", "示例作者D", 6102, 6210, 3, 4),
    )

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
