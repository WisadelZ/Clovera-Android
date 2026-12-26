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
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.AlbumDetail
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PreviewPageMeta
import com.j2pmobile.android.TagRef
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PixivAlbumDetailContent
import com.j2pmobile.android.ui.PixivHomeLoad
import com.j2pmobile.android.ui.StatusKind
import com.j2pmobile.android.ui.ThemeMode
import com.j2pmobile.android.ui.UgoiraPlayState
import com.j2pmobile.android.ui.UgoiraPreviewSurface
import com.j2pmobile.android.ui.components.CoverCache
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pixiv 插画/漫画详情页渲染预览：静态假数据 + 本地占位图，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class PixivDetailPreviewTest {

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
    fun detail_pixiv_pinned_light() {
        val pages = previewPages()
        render(ThemeMode.LIGHT, "preview_detail_pixiv_pinned_light.png") {
            PixivAlbumDetailContent(
                albumId = "153634872",
                detail = fakeDetail(),
                previewMetas = pages.first,
                previewBitmaps = pages.second,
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
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1400dp-xxxhdpi")
    fun detail_pixiv_drawer_light() {
        val pages = previewPages()
        render(ThemeMode.LIGHT, "preview_detail_pixiv_drawer_light.png") {
            PixivAlbumDetailContent(
                albumId = "153634872",
                detail = fakeDetail(),
                previewMetas = pages.first,
                previewBitmaps = pages.second,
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
                initialDrawerOpen = true,
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h2600dp-xxxhdpi")
    fun detail_pixiv_full_light() {
        val pages = previewPages()
        render(ThemeMode.LIGHT, "preview_detail_pixiv_full_light.png") {
            PixivAlbumDetailContent(
                albumId = "153634872",
                detail = fakeDetail(),
                previewMetas = pages.first,
                previewBitmaps = pages.second,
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
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h2600dp-xxxhdpi")
    fun detail_pixiv_series_light() {
        val pages = previewPages()
        render(ThemeMode.LIGHT, "preview_detail_pixiv_series_light.png") {
            PixivAlbumDetailContent(
                albumId = "153634872",
                detail = fakeDetail().copy(
                    seriesNav = mapOf(
                        "seriesType" to "illust",
                        "seriesId" to "277399",
                        "title" to "示例系列名：短篇合集",
                    ),
                ),
                previewMetas = pages.first,
                previewBitmaps = pages.second,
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
                onOpenSeries = {},
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1400dp-xxxhdpi")
    fun detail_pixiv_drawer_dark() {
        val pages = previewPages()
        render(ThemeMode.DARK, "preview_detail_pixiv_drawer_dark.png") {
            PixivAlbumDetailContent(
                albumId = "153634872",
                detail = fakeDetail(),
                previewMetas = pages.first,
                previewBitmaps = pages.second,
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
                initialDrawerOpen = true,
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1500dp-xxxhdpi")
    fun detail_pixiv_ugoira_light() {
        val frame = ugoiraFrame()
        render(ThemeMode.LIGHT, "preview_detail_pixiv_ugoira_light.png") {
            PixivAlbumDetailContent(
                albumId = "153633654",
                detail = fakeUgoiraDetail(),
                previewMetas = listOf(PreviewPageMeta(width = 455, height = 560)),
                previewBitmaps = listOf(frame),
                previewBytes = emptyList(),
                previewLoading = false,
                previewError = null,
                onRetryPreview = {},
                related = PixivHomeLoad(data = fakeUgoiraRelated()),
                authorWorks = PixivHomeLoad(data = fakeUgoiraAuthorWorks()),
                onRetryRelated = {},
                onRetryAuthorWorks = {},
                onOpenRelatedAlbum = {},
                onOpenPixivTag = { _, _ -> },
                onDownload = {},
                statusRes = com.j2pmobile.android.R.string.status_ready,
                statusArg = null,
                statusKind = StatusKind.IDLE,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h520dp-xxxhdpi")
    fun ugoira_preview_playing_light() {
        renderUgoiraSurface(UgoiraPlayState.PLAYING, "preview_ugoira_playing_light.png")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h520dp-xxxhdpi")
    fun ugoira_preview_paused_light() {
        renderUgoiraSurface(UgoiraPlayState.PAUSED, "preview_ugoira_paused_light.png")
    }

    private fun renderUgoiraSurface(state: UgoiraPlayState, file: String) {
        val frame = ugoiraFrame()
        render(ThemeMode.LIGHT, file) {
            UgoiraPreviewSurface(
                bitmap = frame,
                state = state,
                error = null,
                onPlay = {},
                onPause = {},
                onSurfaceClick = {},
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(455f / 560f),
            )
        }
    }

    private fun render(mode: String, file: String, content: @Composable () -> Unit) {
        composeRule.setContent {
            Jm2pdfTheme(mode = mode) {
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
        title = "示例插画标题占位文字一，用于展示两行标题的排版效果与截断表现",
        author = "示例作者A",
        tags = "オリジナル 女の子 風景 クリスマス AI生成",
        tagList = listOf("オリジナル", "女の子", "風景", "クリスマス", "AI生成"),
        authorList = listOf("示例作者A"),
        actorList = emptyList(),
        likes = "2345",
        views = "12345",
        liked = false,
        commentCount = 123,
        pages = 3,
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
        description = "占位正文段落一，仅用于展示作品描述的排版效果。占位正文段落一，仅用于展示作品描述的排版效果。\n\n占位正文段落二：支持多段换行与自动折行，不显示原始 HTML 标签。",
        tagsDetail = listOf(
            TagRef("オリジナル", "原创"),
            TagRef("女の子", "女孩子"),
            TagRef("風景", "风景"),
            TagRef("クリスマス", "圣诞节"),
            TagRef("AI生成", "AI-Generated"),
        ),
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

    private fun fakeUgoiraDetail() = fakeDetail().copy(
        id = "153633654",
        title = "射命丸文 パース練習（动图示例）",
        tags = "うごイラ 東方Project 射命丸文",
        tagList = listOf("うごイラ", "東方Project", "射命丸文"),
        tagsDetail = listOf(
            TagRef("うごイラ", "动图"),
            TagRef("東方Project", "东方Project"),
            TagRef("射命丸文", "射命丸文"),
        ),
        pages = 1,
        illustType = 2,
        isAnimated = true,
        url = "https://www.pixiv.net/artworks/153633654",
        capabilities = mapOf(
            "favorite" to false,
            "bookmark" to false,
            "like" to false,
            "comments" to false,
            "download" to true,
            "preview" to true,
            "official_url" to true,
            "artist" to true,
            "ugoira" to true,
            "novel" to false,
        ),
    )

    private fun ugoiraFrame(): Bitmap {
        val bitmap = Bitmap.createBitmap(455, 560, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, 455f, 560f,
            0xFFB3E5FC.toInt(), 0xFF4FC3F7.toInt(),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, 455f, 560f, paint)
        paint.shader = null
        paint.color = AndroidColor.argb(80, 255, 255, 255)
        canvas.drawCircle(330f, 170f, 100f, paint)
        paint.color = AndroidColor.WHITE
        paint.textSize = 64f
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        canvas.drawText("帧 2", 227f, 320f, paint)
        return bitmap
    }

    private fun fakeUgoiraAuthorWorks() = listOf(
        work("u1", "动图作品一", 1, 612, 1).copy(illustType = 2, isAnimated = true),
        work("u2", "静态作品二", 3, 540, 2),
        work("u3", "动图作品三", 1, 498, 3).copy(illustType = 2, isAnimated = true),
    )

    private fun fakeUgoiraRelated() = listOf(
        work("ur1", "相关动图一", 1, 874, 5).copy(illustType = 2, isAnimated = true),
        work("ur2", "相关推荐二", 5, 765, 6),
        work("ur3", "相关推荐三", 2, 690, 7),
    )

    private fun previewPages(): Pair<List<PreviewPageMeta>, List<Bitmap>> {
        val palettes = listOf(
            0xFFBBDEFB.toInt() to 0xFF64B5F6.toInt(),
            0xFFF8BBD0.toInt() to 0xFFF06292.toInt(),
            0xFFC8E6C9.toInt() to 0xFF81C784.toInt(),
        )
        val metas = ArrayList<PreviewPageMeta>()
        val bitmaps = ArrayList<Bitmap>()
        palettes.forEachIndexed { index, (start, end) ->
            val bitmap = Bitmap.createBitmap(600, 800, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(0f, 0f, 600f, 800f, start, end, Shader.TileMode.CLAMP)
            canvas.drawRect(0f, 0f, 600f, 800f, paint)
            paint.shader = null
            paint.color = AndroidColor.argb(70, 255, 255, 255)
            canvas.drawCircle(430f, 210f, 120f, paint)
            paint.color = AndroidColor.WHITE
            paint.textSize = 92f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText("P${index + 1}", 300f, 440f, paint)
            metas.add(PreviewPageMeta(width = 600, height = 800))
            bitmaps.add(bitmap)
        }
        return metas to bitmaps
    }

    private fun fakeRelated() = listOf(
        work("r1", "示例相关推荐一", 2, 1200, 4),
        work("r2", "示例相关推荐二", 1, 986, 5),
        work("r3", "示例相关推荐三", 5, 874, 6),
        work("r4", "示例相关推荐四", 3, 765, 7),
    )

    private fun fakeAuthorWorks() = listOf(
        work("a1", "作者作品一", 4, 690, 0),
        work("a2", "作者作品二", 1, 612, 1),
        work("a3", "作者作品三", 6, 540, 2),
        work("a4", "作者作品四", 2, 498, 3),
    )

    private fun work(
        id: String,
        title: String,
        pages: Int,
        hearts: Int,
        cover: Int,
    ) = AlbumItem(
        id = id,
        name = title,
        author = "示例作者A",
        coverUrl = coverUrl(cover),
        source = "pixiv",
        kind = MediaKind.ILLUST,
        authorId = "00000001",
        illustType = 1,
        pageCount = pages,
        bookmarkCount = hearts,
    )

    private fun coverUrl(index: Int): String = "https://preview.local/cover_$index.jpg"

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
