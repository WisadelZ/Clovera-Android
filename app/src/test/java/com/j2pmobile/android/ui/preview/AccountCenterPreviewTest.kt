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
import com.j2pmobile.android.AccountProfile
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PixivLoginState
import com.j2pmobile.android.ShelfItem
import com.j2pmobile.android.TagItem
import com.j2pmobile.android.ui.AccountCenterContent
import com.j2pmobile.android.ui.AccountState
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.ThemeMode
import com.j2pmobile.android.ui.components.CoverCache
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Task 3.5 统一账号中心主屏渲染预览：静态假数据 + 本地占位图，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class AccountCenterPreviewTest {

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

    private fun avatarUrl() = "https://preview.local/account_avatar.jpg"

    private fun coverUrl(index: Int) = "https://preview.local/account_cover_$index.jpg"

    private fun profile() = AccountProfile(
        username = "demo_user",
        nickname = "示例昵称占位",
        uid = "1234567",
        avatarUrl = avatarUrl(),
        level = 8,
        levelName = "Lv.8 资深漫友",
        exp = 320,
        nextLevelExp = 500,
        expPercent = 0.64,
        favorites = 12,
        favoritesMax = 200,
        coin = 88,
    )

    private fun tagItems() = listOf(
        TagItem("オリジナル", "1", "默认收藏夹", "jm", 1_766_300_000L),
        TagItem("女の子", "f1", "插画", "pixiv", 1_766_200_000L),
        TagItem("漫画", "1", "默认收藏夹", "jm", 1_766_100_000L),
        TagItem("風景", "f1", "插画", "pixiv", 1_766_000_000L),
        TagItem("旧数据标签", "1", "", "jm", 0L),
    )

    private fun historyItems() = listOf(
        AlbumItem(
            id = "153634872",
            name = "示例插画标题占位：夏日的海边与风铃",
            author = "示例画师A",
            coverUrl = coverUrl(0),
            source = "pixiv",
            kind = MediaKind.ILLUST,
        ),
        AlbumItem(
            id = "3076606",
            name = "示例小说标题占位：愛してやるよ 【１】",
            author = "示例作者楽川楽",
            coverUrl = coverUrl(1),
            source = "pixiv",
            kind = MediaKind.NOVEL,
        ),
        AlbumItem(
            id = "1462837",
            name = "示例 JM 作品标题占位：长篇连载",
            author = "示例作者C",
            coverUrl = coverUrl(2),
            source = "jm",
            kind = MediaKind.MANGA,
        ),
    )

    private fun continueItems() = listOf(
        ShelfItem(
            id = "153634872",
            name = "漫画标题占位：示例连载第一话",
            author = "示例画师A",
            coverUrl = coverUrl(3),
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
            coverUrl = coverUrl(4),
            source = "pixiv",
            kind = "novel",
            hasProgress = true,
            percent = 0.42,
            online = true,
        ),
    )

    private fun laterItems() = listOf(
        ShelfItem(
            id = "153634872",
            name = "示例插画标题占位：夏日的海边与风铃",
            author = "示例画师A",
            coverUrl = coverUrl(5),
            source = "pixiv",
            kind = MediaKind.ILLUST,
            hasProgress = true,
            page = 4,
            total = 32,
            online = true,
        ),
        ShelfItem(
            id = "1462837",
            name = "示例 JM 作品标题占位：长篇连载",
            author = "示例作者C",
            coverUrl = coverUrl(6),
            source = "jm",
            kind = "manga",
            hasProgress = false,
        ),
    )

    private fun loggedInState() = AccountState().apply {
        loaded = true
        loading = false
        profile = profile()
        tagPreview = tagItems()
        historyPreview = historyItems()
        continuePreview = continueItems()
        laterPreview = laterItems()
        // 四卡默认折叠（H10-3，2026-12-28）：不覆写 expanded 标志，走 AccountState 默认 false
        assertFalse(tagsExpanded)
        assertFalse(historyExpanded)
        assertFalse(continueExpanded)
        assertFalse(laterExpanded)
    }

    private fun loggedOutState() = AccountState().apply {
        loaded = true
        loading = false
        tagPreview = emptyList()
        historyPreview = emptyList()
        continuePreview = emptyList()
        laterPreview = emptyList()
    }

    @Composable
    private fun Center(state: AccountState, pixivLogin: PixivLoginState?) {
        AccountCenterContent(
            state = state,
            pixivLogin = pixivLogin,
            onOpenJmAccount = {},
            onOpenPixivAccount = {},
            onOpenTagFavorites = {},
            onOpenHistory = {},
            onOpenJmTagSearch = {},
            onOpenPixivTagSearch = {},
            modifier = Modifier.fillMaxSize(),
        )
    }

    /** 第四轮真机反馈 H10-3：账号页四张折叠卡片默认全部收起（不改旧 JM 的 favoritesExpanded）。 */
    @Test
    fun account_state_defaults_all_collapsed() {
        val state = AccountState()
        assertFalse(state.tagsExpanded)
        assertFalse(state.historyExpanded)
        assertFalse(state.continueExpanded)
        assertFalse(state.laterExpanded)
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h2100dp-xxxhdpi")
    fun account_center_logged_in_full_light() {
        render("preview_account_center_logged_in_light.png") {
            Center(
                state = loggedInState(),
                pixivLogin = PixivLoginState(
                    loggedIn = true,
                    verified = true,
                    hasRecord = true,
                    userId = "00000001",
                    nickname = "Pixiv示例昵称",
                ),
            )
        }
    }

    @Test
    fun account_center_logged_in_first_screen_light() {
        render("preview_account_center_logged_in_top_light.png") {
            Center(
                state = loggedInState(),
                pixivLogin = PixivLoginState(
                    loggedIn = true,
                    verified = true,
                    hasRecord = true,
                    userId = "00000001",
                    nickname = "Pixiv示例昵称",
                ),
            )
        }
    }

    @Test
    fun account_center_logged_out_light() {
        render("preview_account_center_logged_out_light.png") {
            Center(state = loggedOutState(), pixivLogin = null)
        }
    }

    @Test
    fun account_center_pixiv_expired_light() {
        render("preview_account_center_pixiv_expired_light.png") {
            Center(
                state = loggedInState(),
                pixivLogin = PixivLoginState(
                    loggedIn = false,
                    verified = false,
                    hasRecord = true,
                    expired = true,
                    userId = "00000001",
                    nickname = "Pixiv示例昵称",
                ),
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
        // 头像占位（圆形裁切后仍是蓝色渐变）
        val avatar = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(avatar)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = AndroidColor.rgb(144, 202, 249)
        canvas.drawRect(0f, 0f, 160f, 160f, paint)
        paint.color = AndroidColor.WHITE
        paint.textSize = 64f
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        canvas.drawText("头", 80f, 102f, paint)
        CoverCache.put(avatarUrl(), avatar)
    }
}
