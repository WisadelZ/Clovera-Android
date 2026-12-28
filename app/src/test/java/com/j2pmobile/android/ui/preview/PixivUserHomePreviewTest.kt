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
import android.graphics.Paint
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.R
import com.j2pmobile.android.UserProfile
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PixivUserHomeContent
import com.j2pmobile.android.ui.PixivUserHomeLoad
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

/** Task 3.6 Pixiv 个人首页渲染预览：静态假数据 + 本地占位头像，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class PixivUserHomePreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun avatarUrl() = "https://preview.local/pixiv_user_avatar.jpg"

    @Before
    fun setUp() {
        CoverCache.clear()
        val avatar = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(avatar)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = AndroidColor.rgb(179, 157, 219)
        canvas.drawRect(0f, 0f, 160f, 160f, paint)
        paint.color = AndroidColor.WHITE
        paint.textSize = 64f
        paint.textAlign = Paint.Align.CENTER
        paint.isFakeBoldText = true
        canvas.drawText("P", 80f, 102f, paint)
        CoverCache.put(avatarUrl(), avatar)
    }

    @After
    fun tearDown() {
        CoverCache.clear()
    }

    private fun profile(premium: Boolean) = UserProfile(
        id = "00000001",
        name = "Pixiv示例昵称",
        avatarUrl = avatarUrl(),
        premium = premium,
    )

    @Composable
    private fun Content(load: PixivUserHomeLoad) {
        PixivUserHomeContent(
            load = load,
            onRetry = {},
            onLogin = {},
            onOpenArtist = {},
            onOpenNewWorks = {},
            onOpenCollection = {},
            onOpenBookmarks = {},
            onOpenFollowing = {},
            onOpenFollowers = {},
            onOpenLocalHistory = {},
            onSubmitClick = {},
            modifier = Modifier.fillMaxSize(),
        )
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h980dp-xxxhdpi")
    fun user_home_loaded_member_light() {
        render("preview_pixiv_user_home_member_light.png") {
            Content(PixivUserHomeLoad.Loaded(profile(premium = true)))
        }
    }

    @Test
    fun user_home_loaded_guest_member_none_light() {
        render("preview_pixiv_user_home_no_member_light.png") {
            Content(PixivUserHomeLoad.Loaded(profile(premium = false)))
        }
    }

    @Test
    fun user_home_logged_out_light() {
        render("preview_pixiv_user_home_logged_out_light.png") {
            Content(PixivUserHomeLoad.LoggedOut)
        }
    }

    @Test
    fun user_home_error_light() {
        render("preview_pixiv_user_home_error_light.png") {
            Content(PixivUserHomeLoad.Error("网络连接失败，请检查网络后重试"))
        }
    }

    @Test
    fun user_home_loading_light() {
        // 加载态含无限循环进度动画：冻结测试时钟避免空闲等待被拖住
        composeRule.mainClock.autoAdvance = false
        render("preview_pixiv_user_home_loading_light.png") {
            Content(PixivUserHomeLoad.Loading)
        }
    }

    /** 第四轮真机反馈 H10-4：好P友 / 屏蔽设定入口与「其他」分组下线，关注 / 粉丝保留。 */
    @Test
    fun user_home_loaded_hides_friends_and_blocking() {
        setContent { Content(PixivUserHomeLoad.Loaded(profile(premium = false))) }
        composeRule.onNodeWithText(context.getString(R.string.pixiv_user_following)).assertExists()
        composeRule.onNodeWithText(context.getString(R.string.pixiv_user_followers)).assertExists()
        composeRule.onNodeWithText("好P友").assertDoesNotExist()
        composeRule.onNodeWithText("屏蔽设定").assertDoesNotExist()
        composeRule.onNodeWithText("其他").assertDoesNotExist()
    }

    private fun render(file: String, content: @Composable () -> Unit) {
        setContent(content)
        composeRule.onRoot().captureRoboImage(file)
    }

    private fun setContent(content: @Composable () -> Unit) {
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
}
