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
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.NovelDetailData
import com.j2pmobile.android.NovelTextBlock
import com.j2pmobile.android.R
import com.j2pmobile.android.TagRef
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.NovelBackground
import com.j2pmobile.android.ui.NovelDetailContent
import com.j2pmobile.android.ui.NovelLineSpacing
import com.j2pmobile.android.ui.NovelReaderScreen
import com.j2pmobile.android.ui.PageCache
import com.j2pmobile.android.ui.PixivHomeLoad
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

/** Pixiv 小说详情 + 文本阅读器渲染预览：静态假数据 + 本地占位图，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class NovelPreviewTest {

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
    @Config(qualifiers = "zh-rCN-w411dp-h2100dp-xxxhdpi")
    fun novel_detail_light() {
        render(ThemeMode.LIGHT, "preview_novel_detail_light.png") {
            NovelDetailContent(
                detail = fakeNovel(),
                related = PixivHomeLoad(data = fakeNovelWorks(5)),
                authorWorks = PixivHomeLoad(data = fakeNovelWorks(4)),
                authorAvatar = avatarUrl,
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
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h2100dp-xxxhdpi")
    fun novel_detail_dark() {
        render(ThemeMode.DARK, "preview_novel_detail_dark.png") {
            NovelDetailContent(
                detail = fakeNovel(),
                related = PixivHomeLoad(data = fakeNovelWorks(5)),
                authorWorks = PixivHomeLoad(data = fakeNovelWorks(4)),
                authorAvatar = avatarUrl,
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
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1300dp-xxxhdpi")
    fun novel_detail_gated_light() {
        val gated = fakeNovel().copy(
            isR18 = true,
            content = "",
            blocks = emptyList(),
        )
        render(ThemeMode.LIGHT, "preview_novel_detail_gated_light.png") {
            NovelDetailContent(
                detail = gated,
                related = PixivHomeLoad(data = emptyList()),
                authorWorks = PixivHomeLoad(data = emptyList()),
                authorAvatar = avatarUrl,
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
            )
        }
    }

    @Test
    fun novel_reader_light() {
        render(ThemeMode.LIGHT, "preview_novel_reader_light.png") {
            reader(ThemeMode.LIGHT, fontSp = 18, spacing = NovelLineSpacing.NORMAL, bg = NovelBackground.DAY, progress = 0.28f)
        }
    }

    @Test
    fun novel_reader_night() {
        render(ThemeMode.DARK, "preview_novel_reader_night.png") {
            reader(ThemeMode.DARK, fontSp = 20, spacing = NovelLineSpacing.LOOSE, bg = NovelBackground.NIGHT, progress = 0.62f)
        }
    }

    @Test
    fun novel_reader_eye() {
        render(ThemeMode.LIGHT, "preview_novel_reader_eye.png") {
            reader(ThemeMode.LIGHT, fontSp = 16, spacing = NovelLineSpacing.COMPACT, bg = NovelBackground.EYE, progress = 0.10f)
        }
    }

    @Test
    fun novel_reader_immersive_light() {
        render(ThemeMode.LIGHT, "preview_novel_reader_immersive_light.png") {
            NovelReaderScreen(
                novelId = "3076606",
                cache = PageCache(),
                immersive = true,
                onToggleImmersive = {},
                onOpenNovel = {},
                previewDetail = fakeNovel(),
                previewProgress = 0.28f,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Composable
    private fun reader(
        mode: String,
        fontSp: Int,
        spacing: NovelLineSpacing,
        bg: NovelBackground,
        progress: Float,
    ) {
        // 通过预览钩子直接给展示参数：Screen 内部会从本地偏好读取字号/行距/背景，
        // 预览里先写入偏好，保证与目标状态一致（Robolectric 下为内存 SharedPreferences）。
        val context = androidx.compose.ui.platform.LocalContext.current
        context.getSharedPreferences("novel_reader_prefs", android.content.Context.MODE_PRIVATE)
            .edit()
            .putInt("font_sp", fontSp)
            .putString("line_spacing", spacing.key)
            .putString("background", bg.key)
            .commit()
        NovelReaderScreen(
            novelId = "3076606",
            cache = PageCache(),
            immersive = false,
            onToggleImmersive = {},
            onOpenNovel = {},
            previewDetail = fakeNovel(),
            previewProgress = progress,
            modifier = Modifier.fillMaxSize(),
        )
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

    private fun fakeNovel() = NovelDetailData(
        source = "pixiv",
        id = "3076606",
        title = "示例小说标题占位：愛してやるよ 【１】",
        author = "示例作者楽川楽",
        authorId = "2119505",
        url = "https://www.pixiv.net/novel/show.php?id=3076606",
        content = "示例正文",
        blocks = fakeBlocks(),
        coverUrl = coverUrl(0),
        description = "示例简介占位：这是一段用于展示小说简介排版效果的文字，内容为匿名可读的示例作品，完整简介会按自然换行展示。",
        tags = listOf("オリジナル", "BL", "短編"),
        tagsDetail = listOf(
            TagRef("オリジナル", "原创"),
            TagRef("BL", "耽美"),
            TagRef("短編", "短篇"),
        ),
        textCount = 3941,
        wordCount = 3941,
        // Pixiv readingTime 为秒（8 分钟 = 480 秒）
        readingTime = 480,
        pages = 4,
        createdAt = "2013-11-20T10:58:00+09:00",
        isR18 = false,
        isLoginOnly = false,
        extra = mapOf(
            "like_count" to 2660,
            "bookmark_count" to 2281,
            "view_count" to 64019,
            "series_nav" to mapOf(
                "seriesId" to 321440,
                "title" to "示例系列名：愛してやるよ",
                "order" to 1,
                "prev" to null,
                "next" to mapOf(
                    "id" to "3079242",
                    "title" to "示例系列名：愛してやるよ 【２】",
                    "order" to 2,
                    "available" to true,
                ),
            ),
        ),
    )

    private fun fakeBlocks() = listOf(
        NovelTextBlock(type = "text", text = "第一段：夜色渐深，街灯在窗玻璃上拉出一道细长的光。"),
        NovelTextBlock(type = "text", text = "第二段：她合上笔记本，听见远处的电车缓缓驶过。"),
        NovelTextBlock(type = "text", text = ""),
        NovelTextBlock(type = "text", text = "第三段：这一天发生的事太多，需要一点时间慢慢整理，于是她把想说的话都写进了这页纸上。"),
        NovelTextBlock(type = "image", url = embedUrl, id = "12345"),
        NovelTextBlock(type = "text", text = ""),
        NovelTextBlock(type = "text", text = "第四段：图片之后故事继续，窗外的雨还没有停。"),
        NovelTextBlock(type = "text", text = ""),
        NovelTextBlock(type = "page_break"),
        NovelTextBlock(type = "text", text = "第五段：分页之后的对白像往常一样平静，像是从未被打断过。"),
    )

    private fun fakeNovelWorks(count: Int) = (0 until count).map { index ->
        AlbumItem(
            id = "n${index + 1}",
            name = "示例小说标题占位 ${index + 1}：副标题也会按两行截断",
            author = "示例作者楽川楽",
            coverUrl = coverUrl((index + 1) % 12),
            source = "pixiv",
            kind = MediaKind.NOVEL,
            authorId = "2119505",
            textCount = 12604 - index * 1370,
            wordCount = 12604 - index * 1370,
            readingTime = (24 - index * 2) * 60,
            tags = listOf("オリジナル", "BL"),
        )
    }

    private fun coverUrl(index: Int): String = "https://preview.local/novel_cover_$index.jpg"

    private val avatarUrl = "https://preview.local/novel_avatar.jpg"

    private val embedUrl = "https://preview.local/novel_embed.jpg"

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
            0xFFE1F5FE.toInt() to 0xFF81D4FA.toInt(),
            0xFFF1F8E9.toInt() to 0xFFC5E1A5.toInt(),
            0xFFFCE4EC.toInt() to 0xFFF8BBD0.toInt(),
            0xFFEDE7F6.toInt() to 0xFFB39DDB.toInt(),
        )
        palettes.forEachIndexed { index, (start, end) ->
            val bitmap = Bitmap.createBitmap(300, 450, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(
                0f, 0f, 300f, 450f, start, end, Shader.TileMode.CLAMP
            )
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
        // 头像占位（方形位图会被圆形裁剪）
        val avatar = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(avatar)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f, 0f, 240f, 240f, 0xFF90CAF9.toInt(), 0xFF42A5F5.toInt(), Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, 240f, 240f, paint)
        paint.shader = null
        paint.color = AndroidColor.WHITE
        paint.textSize = 120f
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        canvas.drawText("楽", 120f, 155f, paint)
        CoverCache.put(avatarUrl, avatar)

        // 正文内嵌图占位（4:3）
        val embed = Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)
        val embedCanvas = Canvas(embed)
        val embedPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        embedPaint.shader = LinearGradient(
            0f, 0f, 480f, 360f, 0xFF263238.toInt(), 0xFF455A64.toInt(), Shader.TileMode.CLAMP
        )
        embedCanvas.drawRect(0f, 0f, 480f, 360f, embedPaint)
        embedPaint.shader = null
        embedPaint.color = AndroidColor.WHITE
        embedPaint.textSize = 48f
        embedPaint.textAlign = Paint.Align.CENTER
        embedPaint.isFakeBoldText = true
        embedCanvas.drawText("ILLUSTRATION", 240f, 200f, embedPaint)
        CoverCache.put(embedUrl, embed)
    }
}
