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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.AlbumDetail
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.NovelDetailData
import com.j2pmobile.android.PreviewPageMeta
import com.j2pmobile.android.R
import com.j2pmobile.android.ShelfItem
import com.j2pmobile.android.TagRef
import com.j2pmobile.android.ui.ContinueReadingContent
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.LaterContent
import com.j2pmobile.android.ui.NovelDetailContent
import com.j2pmobile.android.ui.PixivAlbumDetailContent
import com.j2pmobile.android.ui.PixivHomeLoad
import com.j2pmobile.android.ui.ShelfPreviewSection
import com.j2pmobile.android.ui.StatusKind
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

/** Task 2.17 待读 / 继续阅读渲染预览：静态假数据 + 本地占位图，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class LocalShelfPreviewTest {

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

    private fun continueItems() = listOf(
        ShelfItem(
            id = "153634872",
            name = "漫画标题占位：示例连载第一话",
            author = "示例画师A",
            coverUrl = coverUrl(0),
            source = "pixiv",
            kind = "manga",
            hasProgress = true,
            page = 4,
            total = 32,
            online = true,
        ),
        ShelfItem(
            id = "3076606",
            name = "示例小说标题占位：愛してやるよ 【１】",
            author = "示例作者楽川楽",
            coverUrl = coverUrl(1),
            source = "pixiv",
            kind = "novel",
            hasProgress = true,
            percent = 0.42,
            online = true,
        ),
        ShelfItem(
            id = "local_pdf_1",
            name = "本地 PDF 示例：夜行列车",
            author = "",
            coverUrl = "",
            source = "jm",
            kind = "manga",
            hasProgress = true,
            page = 2,
            total = 18,
            online = false,
            localPath = "D:/download/夜行列车.pdf",
        ),
        ShelfItem(
            id = "2999999",
            name = "已读完示例小说：尾声之后",
            author = "示例作者B",
            coverUrl = coverUrl(2),
            source = "pixiv",
            kind = "novel",
            hasProgress = true,
            percent = 1.0,
            finished = true,
            online = true,
        ),
    )

    private fun laterItems() = listOf(
        ShelfItem(
            id = "153634872",
            name = "示例插画标题占位：夏日的海边与风铃",
            author = "示例画师A",
            coverUrl = coverUrl(3),
            source = "pixiv",
            kind = MediaKind.ILLUST,
            hasProgress = true,
            page = 4,
            total = 32,
            online = true,
        ),
        ShelfItem(
            id = "1462837",
            name = "示例禁漫标题占位：长篇连载",
            author = "示例作者C",
            coverUrl = coverUrl(4),
            source = "jm",
            kind = "manga",
            hasProgress = false,
        ),
        ShelfItem(
            id = "3076606",
            name = "示例小说标题占位：待读列表里的小说",
            author = "示例作者楽川楽",
            coverUrl = coverUrl(5),
            source = "pixiv",
            kind = MediaKind.NOVEL,
            hasProgress = true,
            percent = 0.42,
            online = true,
        ),
        ShelfItem(
            id = "2999999",
            name = "已读完的待读条目示例",
            author = "示例作者B",
            coverUrl = coverUrl(6),
            source = "pixiv",
            kind = MediaKind.MANGA,
            hasProgress = true,
            page = 31,
            total = 32,
            finished = true,
            online = true,
        ),
    )

    @Test
    fun shelf_account_modules_collapsed_light() {
        render("preview_shelf_account_collapsed_light.png") {
            Column(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ShelfPreviewSection(
                    titleRes = R.string.continue_reading_title,
                    expanded = false,
                    onToggleExpanded = {},
                    items = continueItems(),
                    error = null,
                    loadingRes = R.string.continue_loading,
                    emptyRes = R.string.continue_empty,
                    errorTemplateRes = R.string.continue_load_failed,
                    onViewMore = {},
                    onOpenItem = {},
                    onRemoveItem = {},
                )
                ShelfPreviewSection(
                    titleRes = R.string.later_title,
                    expanded = false,
                    onToggleExpanded = {},
                    items = laterItems(),
                    error = null,
                    loadingRes = R.string.later_loading,
                    emptyRes = R.string.later_empty,
                    errorTemplateRes = R.string.later_load_failed,
                    onViewMore = {},
                    onOpenItem = {},
                    onRemoveItem = {},
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1800dp-xxxhdpi")
    fun shelf_account_modules_expanded_light() {
        render("preview_shelf_account_expanded_light.png") {
            Column(
                modifier = Modifier.fillMaxSize().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                ShelfPreviewSection(
                    titleRes = R.string.continue_reading_title,
                    expanded = true,
                    onToggleExpanded = {},
                    items = continueItems(),
                    error = null,
                    loadingRes = R.string.continue_loading,
                    emptyRes = R.string.continue_empty,
                    errorTemplateRes = R.string.continue_load_failed,
                    onViewMore = {},
                    onOpenItem = {},
                    onRemoveItem = {},
                )
                ShelfPreviewSection(
                    titleRes = R.string.later_title,
                    expanded = true,
                    onToggleExpanded = {},
                    items = laterItems(),
                    error = null,
                    loadingRes = R.string.later_loading,
                    emptyRes = R.string.later_empty,
                    errorTemplateRes = R.string.later_load_failed,
                    onViewMore = {},
                    onOpenItem = {},
                    onRemoveItem = {},
                )
            }
        }
    }

    @Test
    fun shelf_continue_page_light() {
        render("preview_shelf_continue_light.png") {
            ContinueReadingContent(
                entries = continueItems(),
                error = null,
                onOpen = {},
                onRemove = {},
                onRetry = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun shelf_later_page_light() {
        render("preview_shelf_later_light.png") {
            LaterContent(
                entries = laterItems(),
                error = null,
                onOpen = {},
                onRemove = {},
                onRetry = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun shelf_continue_empty_light() {
        render("preview_shelf_continue_empty_light.png") {
            ContinueReadingContent(
                entries = emptyList(),
                error = null,
                onOpen = {},
                onRemove = {},
                onRetry = {},
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1500dp-xxxhdpi")
    fun shelf_detail_pixiv_later_light() {
        render("preview_shelf_detail_pixiv_later_light.png") {
            PixivAlbumDetailContent(
                albumId = "153634872",
                detail = fakeDetail(),
                previewMetas = listOf(PreviewPageMeta(width = 600, height = 800)),
                previewBitmaps = listOf(placeholderBitmap(600, 800, "P1")),
                previewBytes = emptyList(),
                previewLoading = false,
                previewError = null,
                onRetryPreview = {},
                related = PixivHomeLoad(data = emptyList()),
                authorWorks = PixivHomeLoad(data = emptyList()),
                onRetryRelated = {},
                onRetryAuthorWorks = {},
                onOpenRelatedAlbum = {},
                onOpenPixivTag = { _, _ -> },
                onDownload = {},
                statusRes = R.string.status_ready,
                statusArg = null,
                statusKind = StatusKind.IDLE,
                modifier = Modifier.fillMaxSize(),
                workStates = LocalWorkStatesData(),
                hideDownloaded = false,
                inLater = true,
                onToggleLater = {},
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1400dp-xxxhdpi")
    fun shelf_detail_novel_later_light() {
        render("preview_shelf_detail_novel_later_light.png") {
            NovelDetailContent(
                detail = fakeNovel(),
                related = PixivHomeLoad(data = emptyList()),
                authorWorks = PixivHomeLoad(data = emptyList()),
                authorAvatar = "",
                onRetryRelated = {},
                onRetryAuthorWorks = {},
                onOpenReader = {},
                onOpenNovel = {},
                onOpenArtist = {},
                onOpenPixivTag = { _, _ -> },
                onFavoriteClick = {},
                onBookmarkClick = {},
                onFollowClick = {},
                statusRes = R.string.status_ready,
                statusArg = null,
                statusKind = StatusKind.IDLE,
                modifier = Modifier.fillMaxSize(),
                inLater = true,
                onToggleLater = {},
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

    private fun fakeDetail() = AlbumDetail(
        id = "153634872",
        title = "示例插画标题占位：夏日的海边与风铃",
        author = "示例画师A",
        tags = "オリジナル 女の子",
        tagList = listOf("オリジナル", "女の子"),
        authorList = listOf("示例画师A"),
        actorList = emptyList(),
        likes = "2345",
        views = "12345",
        liked = false,
        commentCount = 12,
        pages = 1,
        chapters = 1,
        chapterList = emptyList(),
        favorited = false,
        coverUrl = coverUrl(3),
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
        illustType = 0,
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

    private fun fakeNovel() = NovelDetailData(
        source = "pixiv",
        id = "3076606",
        title = "示例小说标题占位：愛してやるよ 【１】",
        author = "示例作者楽川楽",
        authorId = "2119505",
        url = "https://www.pixiv.net/novel/show.php?id=3076606",
        content = "示例正文",
        blocks = emptyList(),
        coverUrl = coverUrl(1),
        description = "示例简介占位：这是一段用于展示小说简介排版效果的文字。",
        tags = listOf("オリジナル", "BL", "短編"),
        tagsDetail = listOf(TagRef("オリジナル", "原创")),
        textCount = 3941,
        wordCount = 3941,
        readingTime = 480,
        pages = 4,
        createdAt = "2013-11-20T10:58:00+09:00",
        isR18 = false,
        isLoginOnly = false,
        extra = mapOf(
            "like_count" to 2660,
            "bookmark_count" to 2281,
            "view_count" to 64019,
        ),
    )

    private fun coverUrl(index: Int): String = "https://preview.local/shelf_cover_$index.jpg"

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
            paint.textSize = 72f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText("${index + 1}", 150f, 260f, paint)
            CoverCache.put(coverUrl(index), bitmap)
        }
    }
}
