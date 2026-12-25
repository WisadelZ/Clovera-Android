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
import com.j2pmobile.android.EditorRecommend
import com.j2pmobile.android.GenreTag
import com.j2pmobile.android.HomeTagGroup
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.NovelTagCount
import com.j2pmobile.android.PixivHomeIllustData
import com.j2pmobile.android.PixivHomeMangaData
import com.j2pmobile.android.PixivHomeNovelData
import com.j2pmobile.android.ProviderState
import com.j2pmobile.android.ui.ExploreHubScreen
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PixivExploreScreen
import com.j2pmobile.android.ui.PixivExploreState
import com.j2pmobile.android.ui.PixivHomeLoad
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

/** 探索页 Pixiv 三分类主页的渲染预览：静态假数据 + 本地生成占位封面，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class ExplorePreviewTest {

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
    fun explore_pixiv_illust_light() =
        render(ThemeMode.LIGHT, MediaKind.ILLUST, "preview_explore_pixiv_illust_light.png")

    @Test
    fun explore_pixiv_manga_light() =
        render(ThemeMode.LIGHT, MediaKind.MANGA, "preview_explore_pixiv_manga_light.png")

    @Test
    fun explore_pixiv_novel_light() =
        render(ThemeMode.LIGHT, MediaKind.NOVEL, "preview_explore_pixiv_novel_light.png")

    @Test
    fun explore_pixiv_illust_dark() =
        render(ThemeMode.DARK, MediaKind.ILLUST, "preview_explore_pixiv_illust_dark.png")

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h2400dp-xxxhdpi")
    fun explore_pixiv_manga_tall() =
        render(ThemeMode.LIGHT, MediaKind.MANGA, "preview_explore_pixiv_manga_tall.png")

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h2400dp-xxxhdpi")
    fun explore_pixiv_novel_tall() =
        render(ThemeMode.LIGHT, MediaKind.NOVEL, "preview_explore_pixiv_novel_tall.png")

    private fun render(mode: String, category: String, file: String) {
        val state = PixivExploreState()
        state.selectCategory(category)
        state.illust = PixivHomeLoad(data = fakeIllust())
        state.manga = PixivHomeLoad(data = fakeManga())
        state.novel = PixivHomeLoad(data = fakeNovel())
        composeRule.setContent {
            Jm2pdfTheme(mode = mode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ExploreHubScreen(
                        providers = listOf(
                            ProviderState(id = "jm", name = "禁漫"),
                            ProviderState(id = "pixiv", name = "Pixiv"),
                        ),
                        selectedSource = "pixiv",
                        onSelectSource = {},
                        jmContent = {},
                        pixivContent = {
                            PixivExploreScreen(
                                state = state,
                                onOpenAlbum = {},
                                onOpenRanking = {},
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
        composeRule.onRoot().captureRoboImage(file)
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

    private fun coverUrl(index: Int): String = "https://preview.local/cover_$index.jpg"

    private fun fakeIllust() = PixivHomeIllustData(
        rankingDate = "20261224",
        rankingDateRangeText = "12/24",
        ranking = listOf(
            work("i1", "示例插画 1", "画师甲", 3, 1234, 0),
            work("i2", "示例插画 2", "画师乙", 5, 892, 1),
            work("i3", "示例插画 3", "画师丙", 2, 2450, 2),
            work("i4", "示例插画 4", "画师丁", 8, 456, 3),
            work("i5", "示例插画 5", "画师戊", 4, 812, 4),
        ),
        rankingTotal = 500,
        recommend = listOf(
            work("ir1", "推荐示例 1", "画师甲", 4, 1200, 5),
            work("ir2", "推荐示例 2", "画师乙", 2, 640, 6),
            work("ir3", "推荐示例 3", "画师丙", 6, 3120, 7),
            work("ir4", "推荐示例 4", "画师丁", 1, 210, 1),
            work("ir5", "推荐示例 5", "画师戊", 3, 980, 2),
            work("ir6", "推荐示例 6", "画师己", 5, 1500, 3),
        ),
        popularTags = listOf(
            "オリジナル", "女の子", "風景", "ファンタジー", "猫", "空", "創作", "落書き",
        ),
        recommendTags = listOf("夏", "海", "花"),
    )

    private fun fakeManga() = PixivHomeMangaData(
        rankingDate = "20261224",
        ranking = listOf(
            work("m1", "示例漫画 1", "漫画师甲", 24, 0, 4),
            work("m2", "示例漫画 2", "漫画师乙", 36, 0, 5),
            work("m3", "示例漫画 3", "漫画师丙", 18, 0, 6),
            work("m4", "示例漫画 4", "漫画师丁", 42, 0, 7),
        ),
        tags = listOf(
            "オリジナル", "漫画", "短編", "4コマ", "女主人公", "男主人公",
            "ファンタジー", "恋愛", "日常", "学園", "コメディ", "シリアス",
            "ホラー", "SF", "アクション", "バトル", "異世界", "魔法",
            "動物", "料理", "音楽", "スポーツ", "歴史", "ミステリー",
        ).map { HomeTagGroup(tag = it) },
        genreTags = listOf(
            "BL", "百合", "ギャグ", "恋愛", "学園", "ファンタジー", "異世界", "日常",
            "ホラー", "アクション", "SF", "スポーツ", "歴史", "ミステリー", "料理", "音楽",
        ).map { GenreTag(primary = it, word = it) },
        editorRecommend = listOf(
            work("me1", "编辑推荐 1", "漫画师甲", 20, 0, 0),
            work("me2", "编辑推荐 2", "漫画师乙", 32, 0, 1),
            work("me3", "编辑推荐 3", "漫画师丙", 16, 0, 2),
            work("me4", "编辑推荐 4", "漫画师丁", 28, 0, 3),
        ).map { EditorRecommend(work = it, illustId = it.id) },
    )

    private fun fakeNovel() = PixivHomeNovelData(
        rankingDate = "20261224",
        ranking = listOf(
            novel("n1", "示例小说 1", "作者甲", 12604, 1512, 1234, 0),
            novel("n2", "示例小说 2", "作者乙", 8240, 990, 890, 1),
            novel("n3", "示例小说 3", "作者丙", 20180, 2420, 2450, 2),
            novel("n4", "示例小说 4", "作者丁", 5600, 670, 456, 3),
        ),
        recommendIds = listOf("nr1", "nr2", "nr3", "nr4"),
        recommend = listOf(
            novel("nr1", "推荐小说 1", "作者甲", 12604, 1512, 1234, 4),
            novel("nr2", "推荐小说 2", "作者乙", 8240, 990, 890, 5),
            novel("nr3", "推荐小说 3", "作者丙", 20180, 2420, 2450, 6),
            novel("nr4", "推荐小说 4", "作者丁", 5600, 670, 456, 7),
        ),
        newNovels = listOf(
            novel("nn1", "新作小说 1", "作者甲", 6400, 770, 120, 0),
            novel("nn2", "新作小说 2", "作者乙", 9800, 1180, 240, 1),
            novel("nn3", "新作小说 3", "作者丙", 4300, 520, 90, 2),
            novel("nn4", "新作小说 4", "作者丁", 15000, 1800, 360, 3),
        ),
        tagList = listOf(
            "恋愛", "ファンタジー", "異世界", "日常", "学園", "ミステリー",
            "ホラー", "SF", "歴史", "文學", "詩", "エッセイ",
        ).mapIndexed { index, tag ->
            NovelTagCount(tag = tag, translatedName = tag, novelCount = 12000 - index * 700)
        },
    )

    /** 本地生成几张渐变占位封面，避免预览触发真实网络请求。 */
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
