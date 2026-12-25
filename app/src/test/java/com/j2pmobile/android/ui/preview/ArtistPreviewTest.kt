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
import com.j2pmobile.android.PixivArtistTag
import com.j2pmobile.android.UserProfile
import com.j2pmobile.android.ui.ArtistScreen
import com.j2pmobile.android.ui.ArtistState
import com.j2pmobile.android.ui.ArtistTab
import com.j2pmobile.android.ui.Jm2pdfTheme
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

/** Pixiv 画师主页渲染预览：静态假数据 + 本地占位图，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class ArtistPreviewTest {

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
    @Config(qualifiers = "zh-rCN-w411dp-h2400dp-xxxhdpi")
    fun artist_home_light() {
        render(ThemeMode.LIGHT, "preview_artist_home_light.png", homeState()) {
            ArtistScreen(
                state = it,
                allWorks = false,
                onOpenAlbum = {},
                onOpenAllWorks = {},
                autoLoad = false,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h2800dp-xxxhdpi")
    fun artist_illust_light() {
        val state = homeState().apply {
            tab = ArtistTab.Illust
            illustFeed.items = fakeWorks(12)
            illustFeed.total = 237
            illustFeed.hasMore = true
        }
        render(ThemeMode.LIGHT, "preview_artist_illust_light.png", state) {
            ArtistScreen(
                state = it,
                allWorks = false,
                onOpenAlbum = {},
                onOpenAllWorks = {},
                autoLoad = false,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1500dp-xxxhdpi")
    fun artist_works_all_light() {
        val state = homeState().apply {
            tab = ArtistTab.Illust
            allFeed.items = fakeWorks(12)
            allFeed.total = 237
            allFeed.hasMore = true
        }
        render(ThemeMode.LIGHT, "preview_artist_works_all_light.png", state) {
            ArtistScreen(
                state = it,
                allWorks = true,
                onOpenAlbum = {},
                onOpenAllWorks = {},
                autoLoad = false,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun artist_profile_dialog_light() {
        render(ThemeMode.LIGHT, "preview_artist_profile_dialog_light.png", homeState()) {
            ArtistScreen(
                state = it,
                allWorks = false,
                onOpenAlbum = {},
                onOpenAllWorks = {},
                autoLoad = false,
                initialProfileOpen = true,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1500dp-xxxhdpi")
    fun artist_home_dark() {
        render(ThemeMode.DARK, "preview_artist_home_dark.png", homeState()) {
            ArtistScreen(
                state = it,
                allWorks = false,
                onOpenAlbum = {},
                onOpenAllWorks = {},
                autoLoad = false,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    private fun render(mode: String, file: String, state: ArtistState, content: @Composable (ArtistState) -> Unit) {
        composeRule.setContent {
            Jm2pdfTheme(mode = mode) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    content(state)
                }
            }
        }
        composeRule.onRoot().captureRoboImage(file)
    }

    private fun homeState(): ArtistState = ArtistState().apply {
        open("2119505")
        profileLoading = false
        profile = fakeProfile()
        hasIllust = true
        hasManga = true
        tags = fakeTags()
        homeFeed.items = fakeWorks(12)
        homeFeed.total = 237
        homeFeed.hasMore = false
    }

    private fun fakeProfile() = UserProfile(
        source = "pixiv",
        id = "2119505",
        name = "示例画师浅月",
        account = "norito",
        avatarUrl = avatarUrl,
        backgroundUrl = "",
        comment = "示例签名占位：仅用于展示画师主页签名最多两行的排版效果与截断表现，第二行继续占位。",
        webpage = "https://lit.link/example",
        following = 185,
        premium = true,
        imageBig = avatarUrl,
        social = mapOf(
            "twitter" to mapOf("url" to "https://twitter.com/example"),
            "instagram" to mapOf("url" to "https://instagram.com/example"),
        ),
        region = mapOf("name" to "东京都"),
        gender = "任意",
        birthDay = "6月14日",
        job = "",
    )

    private fun fakeTags() = listOf(
        PixivArtistTag("東方", "东方", "", 137),
        PixivArtistTag("無題", "无题", "", 128),
        PixivArtistTag("風景", "风景", "", 96),
        PixivArtistTag("オリジナル", "原创", "", 64),
        PixivArtistTag("女の子", "女孩子", "", 52),
    )

    private fun fakeWorks(count: Int) = (0 until count).map { index ->
        AlbumItem(
            id = "w$index",
            name = "示例作品标题占位 ${index + 1}",
            author = "示例画师浅月",
            coverUrl = coverUrl(index % 12),
            source = "pixiv",
            kind = MediaKind.ILLUST,
            authorId = "2119505",
            illustType = if (index % 3 == 0) 1 else 0,
            pageCount = (index % 4) + 1,
            bookmarkCount = 1200 - index * 37,
        )
    }

    private fun coverUrl(index: Int): String = "https://preview.local/artist_cover_$index.jpg"

    private val avatarUrl = "https://preview.local/artist_avatar.jpg"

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
            paint.color = AndroidColor.WHITE
            paint.textSize = 72f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText("${index + 1}", 150f, 230f, paint)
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
        canvas.drawText("浅", 120f, 155f, paint)
        CoverCache.put(avatarUrl, avatar)
    }
}
