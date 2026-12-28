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
import android.content.Context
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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.Pixipedia
import com.j2pmobile.android.PixivSearchTagsData
import com.j2pmobile.android.PixivSuggestData
import com.j2pmobile.android.PixivUserCard
import com.j2pmobile.android.R
import com.j2pmobile.android.SuggestTagGroup
import com.j2pmobile.android.SuggestTagGroups
import com.j2pmobile.android.TagBreadcrumbs
import com.j2pmobile.android.TagRef
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PIXIV_SEARCH_CATEGORY_USERS
import com.j2pmobile.android.ui.PixivHomeLoad
import com.j2pmobile.android.ui.PixivSearchHistory
import com.j2pmobile.android.ui.PixivSearchResultsState
import com.j2pmobile.android.ui.PixivSearchScreen
import com.j2pmobile.android.ui.PixivSearchState
import com.j2pmobile.android.ui.PixivTypedSuggest
import com.j2pmobile.android.ui.SearchResultsScreen
import com.j2pmobile.android.ui.ThemeMode
import com.j2pmobile.android.ui.components.CoverCache
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pixiv 搜索落地页 / 结果页渲染预览：静态假数据 + 本地占位封面，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class SearchPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        CoverCache.clear()
        seedCovers()
        PixivSearchHistory.clear(context)
        // add() 最新在前，反序写入得到期望展示顺序
        listOf("历史词占位三", "历史词占位二", "历史词占位一").forEach {
            PixivSearchHistory.add(context, it)
        }
    }

    @After
    fun tearDown() {
        CoverCache.clear()
        PixivSearchHistory.clear(context)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1500dp-xxxhdpi")
    fun search_pixiv_landing_light() {
        val state = PixivSearchState()
        state.landing = PixivHomeLoad(data = fakeLanding())
        render {
            PixivSearchScreen(
                state = state,
                onSearchKeyword = { _, _ -> },
                onSearchTag = { _, _ -> },
                onOpenAlbum = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onRoot().captureRoboImage("preview_search_pixiv_landing.png")
    }

    @Test
    fun search_pixiv_typed_light() {
        val state = PixivSearchState()
        state.landing = PixivHomeLoad(data = fakeLanding())
        state.input = "示例关键词"
        state.typed = PixivTypedSuggest(word = "示例关键词", data = fakeTyped())
        render {
            PixivSearchScreen(
                state = state,
                onSearchKeyword = { _, _ -> },
                onSearchTag = { _, _ -> },
                onOpenAlbum = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onRoot().captureRoboImage("preview_search_pixiv_typed.png")
    }

    /** 第四轮真机反馈 H10-1：落地页搜索框下常驻 ID 直达提示（空词时可见）。 */
    @Test
    fun search_pixiv_landing_shows_id_hint() {
        val state = PixivSearchState()
        state.landing = PixivHomeLoad(data = fakeLanding())
        render {
            PixivSearchScreen(
                state = state,
                onSearchKeyword = { _, _ -> },
                onSearchTag = { _, _ -> },
                onOpenAlbum = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onNodeWithText(context.getString(R.string.pixiv_search_id_hint)).assertExists()
    }

    /** 第四轮真机反馈 H10-1：输入词时提示仍常驻在搜索框下方。 */
    @Test
    fun search_pixiv_typed_keeps_id_hint() {
        val state = PixivSearchState()
        state.landing = PixivHomeLoad(data = fakeLanding())
        state.input = "示例关键词"
        state.typed = PixivTypedSuggest(word = "示例关键词", data = fakeTyped())
        render {
            PixivSearchScreen(
                state = state,
                onSearchKeyword = { _, _ -> },
                onSearchTag = { _, _ -> },
                onOpenAlbum = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onNodeWithText(context.getString(R.string.pixiv_search_id_hint)).assertExists()
    }

    /** 第四轮真机反馈 H10-1：搜索结果页不重复展示落地页提示。 */
    @Test
    fun search_pixiv_results_hides_id_hint() {
        val state = prefillResults(category = MediaKind.ILLUST, works = fakeIllustWorks())
        render {
            SearchResultsScreen(
                state = state,
                onOpenAlbum = {},
                onClear = {},
                onSwitchTag = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onNodeWithText(context.getString(R.string.pixiv_search_id_hint)).assertDoesNotExist()
    }

    @Test
    fun search_pixiv_results_illust_light() {
        val state = prefillResults(category = MediaKind.ILLUST, works = fakeIllustWorks())
        render {
            SearchResultsScreen(
                state = state,
                onOpenAlbum = {},
                onClear = {},
                onSwitchTag = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onRoot().captureRoboImage("preview_search_pixiv_results_illust.png")
    }

    @Test
    fun search_pixiv_results_novel_light() {
        val state = prefillResults(category = MediaKind.NOVEL, works = fakeNovelWorks())
        render {
            SearchResultsScreen(
                state = state,
                onOpenAlbum = {},
                onClear = {},
                onSwitchTag = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onRoot().captureRoboImage("preview_search_pixiv_results_novel.png")
    }

    @Test
    fun search_pixiv_results_users_light() {
        val state = PixivSearchResultsState()
        state.keyword = "初音ミク"
        state.category = PIXIV_SEARCH_CATEGORY_USERS
        state.loadedSeq = state.openSeq
        state.users = listOf(
            PixivUserCard(
                userId = "92573681",
                name = "示例画师甲",
                avatarUrl = coverUrl(1),
                followed = false,
                works = fakeIllustWorks().take(4),
            ),
            PixivUserCard(
                userId = "22862109",
                name = "示例画师乙",
                avatarUrl = coverUrl(2),
                followed = true,
                works = fakeIllustWorks().take(2),
            ),
        )
        render {
            SearchResultsScreen(
                state = state,
                onOpenAlbum = {},
                onClear = {},
                onSwitchTag = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onRoot().captureRoboImage("preview_search_pixiv_results_users.png")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1400dp-xxxhdpi")
    fun search_pixiv_results_tag_light() {
        val state = prefillResults(category = MediaKind.ILLUST, works = fakeIllustWorks())
        state.fromTag = true
        state.tagHeader = PixivSearchTagsData(
            tag = "示例关键词",
            word = "示例关键词",
            pixpedia = Pixipedia(
                abstract = "这是一个标签简介占位文字，用于展示标签页头的简介区块与相关标签 chips。",
                childrenTags = listOf("子标签占位甲", "子标签占位乙"),
                siblingsTags = listOf("兄弟标签占位丙"),
            ),
            breadcrumbs = TagBreadcrumbs(
                successor = listOf(TagRef(name = "后继标签占位丁")),
                current = listOf(TagRef(name = "示例关键词")),
            ),
        )
        render {
            SearchResultsScreen(
                state = state,
                onOpenAlbum = {},
                onClear = {},
                onSwitchTag = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onRoot().captureRoboImage("preview_search_pixiv_results_tag.png")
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

    private fun prefillResults(category: String, works: List<AlbumItem>): PixivSearchResultsState {
        val state = PixivSearchResultsState()
        state.keyword = "示例关键词"
        state.category = category
        state.items = works
        state.total = if (category == MediaKind.NOVEL) 920 else 1860
        state.capped = true
        state.accessibleTotal = if (category == MediaKind.NOVEL) 300 else 600
        state.uiPage = 1
        state.hasMore = true
        return state
    }

    private fun work(
        id: String,
        title: String,
        author: String,
        pages: Int,
        hearts: Int,
        cover: Int,
        tags: List<String> = listOf("オリジナル", "女の子"),
    ) = AlbumItem(
        id = id,
        name = title,
        author = author,
        coverUrl = coverUrl(cover),
        source = "pixiv",
        kind = MediaKind.ILLUST,
        authorId = "author_$author",
        illustType = 1,
        pageCount = pages,
        bookmarkCount = hearts,
        tags = tags,
    )

    private fun novel(
        id: String,
        title: String,
        author: String,
        chars: Int,
        seconds: Int,
        hearts: Int,
        cover: Int,
        tags: List<String> = listOf("恋愛", "ファンタジー"),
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
        readingTime = seconds,
        bookmarkCount = hearts,
        tags = tags,
    )

    private fun coverUrl(index: Int): String = "https://preview.local/search_cover_$index.jpg"

    private fun fakeLanding() = PixivSuggestData(
        popularTags = SuggestTagGroups(
            illust = listOf(
                "オリジナル", "女の子", "風景", "ファンタジー", "猫", "空",
                "創作", "落書き", "夏", "海", "花", "夜景",
            ).map { SuggestTagGroup(tag = it) },
        ),
        recommendTags = SuggestTagGroups(
            illust = listOf("恋愛", "学園", "日常").map { SuggestTagGroup(tag = it) },
        ),
        recommendByTags = SuggestTagGroups(
            illust = listOf("相关标签占位甲").map { SuggestTagGroup(tag = it) },
        ),
        recommendedIds = listOf("s1", "s2", "s3", "s4"),
        recommendedItems = listOf(
            work("s1", "示例标题占位文字一", "画师甲", 3, 1234, 0),
            work("s2", "示例标题占位文字二", "画师乙", 1, 986, 1),
            work("s3", "示例标题占位文字三", "画师丙", 6, 874, 2),
            work("s4", "示例标题占位文字四", "画师丁", 2, 765, 3),
        ),
    )

    private fun fakeTyped() = PixivSuggestData(
        recommendTags = SuggestTagGroups(
            illust = listOf("相关占位甲", "相关占位乙", "相关占位丙", "相关占位丁")
                .map { SuggestTagGroup(tag = it) },
        ),
        recommendByTags = SuggestTagGroups(
            illust = listOf("相关占位戊", "相关占位己").map { SuggestTagGroup(tag = it) },
        ),
        recommendedIds = listOf("t1", "t2", "t3", "t4"),
        recommendedItems = listOf(
            work("t1", "联想推荐示例一", "画师甲", 4, 1200, 4),
            work("t2", "联想推荐示例二", "画师乙", 2, 640, 5),
            work("t3", "联想推荐示例三", "画师丙", 6, 3120, 6),
            work("t4", "联想推荐示例四", "画师丁", 1, 210, 7),
        ),
    )

    private fun fakeIllustWorks() = listOf(
        work("r1", "示例插画标题一", "画师甲", 4, 1234, 0),
        work("r2", "示例插画标题二", "画师乙", 1, 986, 1),
        work("r3", "示例插画标题三", "画师丙", 8, 874, 2),
        work("r4", "示例插画标题四", "画师丁", 2, 765, 3),
        work("r5", "示例插画标题五", "画师戊", 6, 690, 4),
        work("r6", "示例插画标题六", "画师己", 3, 612, 5),
        work("r7", "示例插画标题七", "画师庚", 12, 540, 6),
        work("r8", "示例插画标题八", "画师辛", 5, 498, 7),
    )

    private fun fakeNovelWorks() = listOf(
        novel("rn1", "示例小说标题占位一，单行截断展示", "示例作者A", 12604, 1512, 1234, 0),
        novel("rn2", "示例小说标题占位二，单行截断展示", "示例作者B", 8420, 990, 986, 1),
        novel("rn3", "示例小说标题占位三，单行截断展示", "示例作者C", 15300, 1800, 874, 2),
        novel("rn4", "示例小说标题占位四，单行截断展示", "示例作者D", 9600, 1120, 762, 3),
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
