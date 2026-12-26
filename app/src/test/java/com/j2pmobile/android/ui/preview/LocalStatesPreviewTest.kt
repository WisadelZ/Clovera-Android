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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.AlbumDetail
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.EditorRecommend
import com.j2pmobile.android.GenreTag
import com.j2pmobile.android.HomeTagGroup
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.NovelTagCount
import com.j2pmobile.android.PixivArtistTag
import com.j2pmobile.android.PixivHomeIllustData
import com.j2pmobile.android.PixivHomeMangaData
import com.j2pmobile.android.PixivHomeNovelData
import com.j2pmobile.android.PreviewPageMeta
import com.j2pmobile.android.ProviderRankingCaps
import com.j2pmobile.android.ProviderState
import com.j2pmobile.android.TagRef
import com.j2pmobile.android.UserProfile
import com.j2pmobile.android.ui.ArtistScreen
import com.j2pmobile.android.ui.ArtistState
import com.j2pmobile.android.ui.ArtistTab
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PixivAlbumDetailContent
import com.j2pmobile.android.ui.PixivExploreScreen
import com.j2pmobile.android.ui.PixivExploreState
import com.j2pmobile.android.ui.PixivHomeLoad
import com.j2pmobile.android.ui.PixivSearchResultsState
import com.j2pmobile.android.ui.RankingScreen
import com.j2pmobile.android.ui.RankingState
import com.j2pmobile.android.ui.SearchResultsScreen
import com.j2pmobile.android.ui.StatusKind
import com.j2pmobile.android.ui.ThemeMode
import com.j2pmobile.android.ui.WorkBadge
import com.j2pmobile.android.ui.badgeFor
import com.j2pmobile.android.ui.components.CoverCache
import com.j2pmobile.android.ui.components.HideDownloadedChip
import com.j2pmobile.android.ui.components.ImageFirstWorkCard
import com.j2pmobile.android.ui.components.NovelNewCard
import com.j2pmobile.android.ui.components.NovelRankRowCard
import com.j2pmobile.android.ui.components.NovelRowCard
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Task 2.16 本地状态标记（已下载/已收藏/已读）与隐藏已下载的渲染预览：静态假数据，不出网。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class LocalStatesPreviewTest {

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
    @Config(qualifiers = "zh-rCN-w411dp-h1500dp-xxxhdpi")
    fun states_cards_light() {
        val states = LocalWorkStatesData(
            downloaded = setOf("pixiv|d1", "pixiv|d2", "pixiv|rk2", "pixiv|u1"),
            bookmarked = setOf("pixiv|b1", "pixiv|d2"),
            read = setOf("pixiv|rd1", "pixiv|d2"),
        )
        render {
            Column(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ImageFirstWorkCard(
                        item = work("d1", 8, 0),
                        onClick = {},
                        modifier = Modifier.weight(1f),
                        status = states.badgeFor(work("d1", 8, 0)),
                    )
                    ImageFirstWorkCard(
                        item = work("b1", 6, 1),
                        onClick = {},
                        modifier = Modifier.weight(1f),
                        status = states.badgeFor(work("b1", 6, 1)),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ImageFirstWorkCard(
                        item = work("rd1", 4, 2),
                        onClick = {},
                        modifier = Modifier.weight(1f),
                        status = states.badgeFor(work("rd1", 4, 2)),
                    )
                    ImageFirstWorkCard(
                        item = work("d2", 3, 3),
                        onClick = {},
                        modifier = Modifier.weight(1f),
                        status = states.badgeFor(work("d2", 3, 3)),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    ImageFirstWorkCard(
                        item = work("rk2", 10, 4),
                        onClick = {},
                        modifier = Modifier.weight(1f),
                        rank = 2,
                        status = states.badgeFor(work("rk2", 10, 4)),
                    )
                    ImageFirstWorkCard(
                        item = work("u1", 1, 5).copy(illustType = 2, isAnimated = true),
                        onClick = {},
                        modifier = Modifier.weight(1f),
                        status = states.badgeFor(work("u1", 1, 5)),
                    )
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HideDownloadedChip(checked = false, onToggle = {})
                    HideDownloadedChip(checked = true, onToggle = {})
                    Spacer(Modifier.width(2.dp))
                    NovelNewCard(
                        item = novel("nr1", 6),
                        onClick = {},
                        width = 108.dp,
                        status = WorkBadge.READ,
                    )
                }
                NovelRowCard(
                    item = novel("nr2", 7),
                    onClick = {},
                    status = WorkBadge.READ,
                )
                NovelRankRowCard(
                    item = novel("rnk2", 8),
                    rank = 2,
                    onClick = {},
                    status = WorkBadge.READ,
                )
            }
        }
        composeRule.onRoot().captureRoboImage("preview_states_cards_light.png")
    }

    @Test
    fun states_explore_hidden_light() {
        val states = LocalWorkStatesData(
            downloaded = setOf("pixiv|i2", "pixiv|ir1", "pixiv|ir4"),
            read = setOf("pixiv|i3", "pixiv|ir2"),
            bookmarked = setOf("pixiv|i4"),
        )
        val state = PixivExploreState()
        state.illust = PixivHomeLoad(data = fakeIllust())
        state.manga = PixivHomeLoad(data = fakeManga())
        state.novel = PixivHomeLoad(data = fakeNovel())
        render {
            PixivExploreScreen(
                state = state,
                onOpenAlbum = {},
                onOpenRanking = {},
                modifier = Modifier.fillMaxSize(),
                workStates = states,
                hideDownloaded = true,
                onToggleHideDownloaded = {},
            )
        }
        composeRule.onRoot().captureRoboImage("preview_states_explore_hidden_light.png")
    }

    @Test
    fun states_search_filter_light() {
        val items = (1..8).map { work("r$it", it + 1, it % 8) }
        val states = LocalWorkStatesData(
            downloaded = setOf("pixiv|r1", "pixiv|r2", "pixiv|r3", "pixiv|r4"),
            read = setOf("pixiv|r5"),
        )
        val state = PixivSearchResultsState().apply {
            keyword = "示例关键词"
            category = MediaKind.ILLUST
            this.items = items
            total = 1860
            capped = true
            accessibleTotal = 600
            uiPage = 1
            hasMore = false
        }
        render {
            SearchResultsScreen(
                state = state,
                onOpenAlbum = {},
                onClear = {},
                onSwitchTag = {},
                modifier = Modifier.fillMaxSize(),
                workStates = states,
                hideDownloaded = true,
                onToggleHideDownloaded = {},
            )
        }
        composeRule.onNodeWithText("标签筛选 ▾").performClick()
        composeRule.waitForIdle()
        composeRule.onRoot().captureRoboImage("preview_states_search_filter_light.png")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1350dp-xxxhdpi")
    fun states_ranking_hidden_light() {
        val items = (1..8).map { work("rk$it", it + 2, it % 8, rank = it) }
        val states = LocalWorkStatesData(
            downloaded = setOf("pixiv|rk2", "pixiv|rk5"),
            read = setOf("pixiv|rk3"),
            bookmarked = setOf("pixiv|rk6"),
        )
        val state = RankingState().apply {
            source = "pixiv"
            content = MediaKind.ILLUST
            kind = "day"
            this.items = items
            uiPage = 1
            total = 1000
            rankTotal = 1000
            date = "20261224"
            hasMore = false
            searching = false
            loadedSeq = openSeq
        }
        render {
            RankingScreen(
                state = state,
                onOpenAlbum = { _, _ -> },
                providers = listOf(
                    ProviderState(
                        id = "pixiv",
                        name = "Pixiv",
                        ranking = ProviderRankingCaps(
                            kinds = listOf("day", "week", "month", "rookie", "original"),
                        ),
                    ),
                ),
                modifier = Modifier.fillMaxSize(),
                workStates = states,
                hideDownloaded = true,
                onToggleHideDownloaded = {},
            )
        }
        composeRule.onRoot().captureRoboImage("preview_states_ranking_hidden_light.png")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1500dp-xxxhdpi")
    fun states_artist_hidden_light() {
        val states = LocalWorkStatesData(
            downloaded = setOf("pixiv|w1", "pixiv|w4", "pixiv|w8"),
            read = setOf("pixiv|w2", "pixiv|w5"),
            bookmarked = setOf("pixiv|w3"),
        )
        val state = ArtistState().apply {
            open("2119505")
            profileLoading = false
            profile = fakeProfile()
            hasIllust = true
            hasManga = true
            tags = listOf(
                PixivArtistTag("東方", "东方", "", 137),
                PixivArtistTag("無題", "无题", "", 128),
                PixivArtistTag("風景", "风景", "", 96),
            )
            tab = ArtistTab.Illust
            allFeed.items = (0 until 12).map { index -> work("w$index", (index % 4) + 1, index % 8) }
            allFeed.total = 237
            allFeed.hasMore = false
        }
        render {
            ArtistScreen(
                state = state,
                allWorks = true,
                onOpenAlbum = {},
                onOpenAllWorks = {},
                autoLoad = false,
                modifier = Modifier.fillMaxSize(),
                workStates = states,
                hideDownloaded = true,
                onToggleHideDownloaded = {},
            )
        }
        composeRule.onRoot().captureRoboImage("preview_states_artist_hidden_light.png")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1400dp-xxxhdpi")
    fun states_detail_embedded_light() {
        val states = LocalWorkStatesData(
            downloaded = setOf("pixiv|a1", "pixiv|r2"),
            read = setOf("pixiv|a2", "pixiv|r3"),
            bookmarked = setOf("pixiv|r1"),
        )
        val previewMetas = listOf(PreviewPageMeta(width = 600, height = 800))
        val previewBitmaps = listOf(placeholderBitmap(600, 800, "P1"))
        render {
            PixivAlbumDetailContent(
                albumId = "153634872",
                detail = fakeDetail(),
                previewMetas = previewMetas,
                previewBitmaps = previewBitmaps,
                previewBytes = emptyList(),
                previewLoading = false,
                previewError = null,
                onRetryPreview = {},
                related = PixivHomeLoad(data = fakeRelated()),
                authorWorks = PixivHomeLoad(data = fakeAuthorWorks()),
                onRetryRelated = {},
                onRetryAuthorWorks = {},
                onOpenRelatedAlbum = {},
                onOpenPixivTag = { _, _ -> },
                onDownload = {},
                statusRes = com.j2pmobile.android.R.string.status_ready,
                statusArg = null,
                statusKind = StatusKind.IDLE,
                modifier = Modifier.fillMaxSize(),
                workStates = states,
                hideDownloaded = false,
            )
        }
        composeRule.onRoot().captureRoboImage("preview_states_detail_embedded_light.png")
    }

    private fun render(content: @Composable () -> Unit) {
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

    private fun work(
        id: String,
        pages: Int,
        cover: Int,
        rank: Int? = null,
        kind: String = MediaKind.ILLUST,
    ) = AlbumItem(
        id = id,
        name = "示例作品标题 $id",
        author = "示例画师",
        coverUrl = coverUrl(cover),
        source = "pixiv",
        kind = kind,
        authorId = "2119505",
        illustType = if (kind == MediaKind.MANGA) 1 else 0,
        pageCount = pages,
        bookmarkCount = 1200,
        rank = rank,
    )

    private fun novel(id: String, cover: Int) = AlbumItem(
        id = id,
        name = "示例小说标题占位 $id，用于两行截断展示",
        author = "示例作者",
        coverUrl = coverUrl(cover),
        source = "pixiv",
        kind = MediaKind.NOVEL,
        authorId = "2119505",
        textCount = 12604,
        wordCount = 6302,
        readingTime = 1512,
        bookmarkCount = 1234,
    )

    private fun fakeIllust() = PixivHomeIllustData(
        rankingDate = "20261224",
        rankingDateRangeText = "12/24",
        ranking = (1..5).map { work("i$it", it + 1, it % 8) },
        rankingTotal = 500,
        recommend = (1..6).map { work("ir$it", (it % 4) + 1, it % 8) },
        popularTags = listOf("オリジナル", "女の子", "風景", "ファンタジー", "猫", "空"),
        recommendTags = listOf("夏", "海", "花"),
    )

    private fun fakeManga() = PixivHomeMangaData(
        rankingDate = "20261224",
        ranking = (1..4).map { work("m$it", 20 + it, it % 8, kind = MediaKind.MANGA) },
        tags = listOf("オリジナル", "漫画", "短編").map { HomeTagGroup(tag = it) },
        genreTags = listOf("恋愛", "学園").map { GenreTag(primary = it, word = it) },
        editorRecommend = (1..4).map {
            val item = work("me$it", 20 + it, it % 8, kind = MediaKind.MANGA)
            EditorRecommend(work = item, illustId = item.id)
        },
    )

    private fun fakeNovel() = PixivHomeNovelData(
        rankingDate = "20261224",
        ranking = (1..4).map { novel("n$it", it % 8) },
        recommendIds = (1..4).map { "nr$it" },
        recommend = (1..4).map { novel("nr$it", it % 8) },
        newNovels = (1..4).map { novel("nn$it", it % 8) },
        tagList = listOf("恋愛", "ファンタジー", "日常").mapIndexed { index, tag ->
            NovelTagCount(tag = tag, translatedName = tag, novelCount = 12000 - index * 700)
        },
    )

    private fun fakeProfile() = UserProfile(
        source = "pixiv",
        id = "2119505",
        name = "示例画师浅月",
        account = "norito",
        avatarUrl = avatarUrl,
        backgroundUrl = "",
        comment = "示例签名占位：仅用于展示画师主页签名排版。",
    )

    private fun fakeDetail() = AlbumDetail(
        id = "153634872",
        title = "示例插画标题占位文字一，用于展示两行标题的排版效果",
        author = "示例作者A",
        tags = "オリジナル 女の子",
        tagList = listOf("オリジナル", "女の子"),
        authorList = listOf("示例作者A"),
        actorList = emptyList(),
        likes = "2345",
        views = "12345",
        liked = false,
        commentCount = 12,
        pages = 1,
        chapters = 1,
        chapterList = emptyList(),
        favorited = false,
        coverUrl = coverUrl(0),
        url = "https://www.pixiv.net/artworks/153634872",
        source = "pixiv",
        kind = MediaKind.ILLUST,
        mediaType = "images",
        authorId = "00000001",
        authorUrl = "https://www.pixiv.net/users/00000001",
        description = "占位正文段落，仅用于展示作品描述排版。",
        tagsDetail = listOf(TagRef("オリジナル", "原创"), TagRef("女の子", "女孩子")),
        bookmarks = 186,
        likesCount = 2345,
        viewsCount = 12345,
        illustType = 1,
        isAnimated = false,
        isR18 = false,
        createdAt = "2026-12-24T16:55:00+09:00",
        capabilities = mapOf(
            "favorite" to false,
            "bookmark" to false,
            "like" to false,
            "comments" to false,
            "download" to true,
            "preview" to true,
            "official_url" to true,
            "artist" to true,
            "ugoira" to false,
            "novel" to false,
        ),
    )

    private fun fakeRelated() = listOf(
        work("r1", 2, 1),
        work("r2", 1, 2),
        work("r3", 5, 3),
        work("r4", 3, 4),
    )

    private fun fakeAuthorWorks() = listOf(
        work("a1", 4, 5),
        work("a2", 1, 6),
        work("a3", 6, 7),
        work("a4", 2, 0),
    )

    private fun coverUrl(index: Int): String = "https://preview.local/states_cover_$index.jpg"

    private val avatarUrl = "https://preview.local/states_avatar.jpg"

    private fun placeholderBitmap(width: Int, height: Int, label: String): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, width.toFloat(), height.toFloat(),
            0xFFB3E5FC.toInt(), 0xFF4FC3F7.toInt(),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        paint.color = AndroidColor.WHITE
        paint.textSize = 92f
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        canvas.drawText(label, width / 2f, height / 2f + 30f, paint)
        return bitmap
    }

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
        CoverCache.put(avatarUrl, placeholderBitmap(160, 160, "A"))
    }
}
