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
import com.j2pmobile.android.UserProfile
import com.j2pmobile.android.UserWorkThumb
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PixivUserListUiState
import com.j2pmobile.android.ui.ThemeMode
import com.j2pmobile.android.ui.UserListContent
import com.j2pmobile.android.ui.components.CoverCache
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Task 3.9 关注 / 粉丝列表页渲染预览：静态假数据 + 本地占位头像，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class UserListPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Before
    fun setUp() {
        CoverCache.clear()
        seedAvatars()
    }

    @After
    fun tearDown() {
        CoverCache.clear()
    }

    private fun users(followedPattern: List<Boolean>): List<UserProfile> {
        val names = listOf("示例作者A", "示例作者B", "示例作者C", "示例作者D", "示例作者E", "示例作者F", "示例作者G", "示例作者H")
        return names.mapIndexed { index, name ->
            UserProfile(
                source = "pixiv",
                id = (10000001 + index).toString(),
                name = name,
                account = (52000000 + index * 137).toString(),
                avatarUrl = avatarUrl(index % 8),
                comment = if (index % 3 == 2) "" else "一行简介占位文字，仅用于展示排版效果与单行截断。",
                followed = followedPattern.getOrElse(index) { false },
                workThumbs = if (index % 4 != 3) {
                    (0 until 4).map { slot ->
                        val isNovel = slot == 3
                        UserWorkThumb(
                            id = if (isNovel) "n${index}_$slot" else "i${index}_$slot",
                            kind = if (isNovel) "novel" else "illust",
                            title = "作品缩略图 $slot",
                            url = avatarUrl((index + slot + 1) % 8),
                            r18 = false,
                            pageCount = if (isNovel) 0 else slot + 1,
                            illustType = if (isNovel) null else if (slot == 1) 1 else 0,
                        )
                    }
                } else {
                    emptyList()
                },
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h980dp-xxxhdpi")
    fun following_self_hidden_button_light() {
        render("preview_pixiv_following_self_light.png") {
            UserListContent(
                ui = PixivUserListUiState(
                    kind = "following",
                    items = users(listOf(true, true, true, true, true, true, false, false)),
                    total = 128,
                    totals = mapOf("following" to 128, "followers" to 86),
                    hasMore = true,
                    showFollowButton = false,
                ),
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h980dp-xxxhdpi")
    fun following_light() {
        render("preview_pixiv_following_light.png") {
            UserListContent(
                ui = PixivUserListUiState(
                    kind = "following",
                    items = users(listOf(true, true, true, true, true, false, false, false)),
                    total = 128,
                    totals = mapOf("following" to 128, "followers" to 86),
                    hasMore = true,
                ),
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h980dp-xxxhdpi")
    fun followers_light() {
        render("preview_pixiv_followers_light.png") {
            UserListContent(
                ui = PixivUserListUiState(
                    kind = "followers",
                    items = users(listOf(true, true, false, false, true, false, false, true)),
                    total = 86,
                    totals = mapOf("following" to 128, "followers" to 86),
                    hasMore = true,
                ),
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun following_empty_light() {
        render("preview_pixiv_following_empty_light.png") {
            UserListContent(
                ui = PixivUserListUiState(kind = "following", items = emptyList()),
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun following_logged_out_light() {
        render("preview_pixiv_following_logged_out_light.png") {
            UserListContent(
                ui = PixivUserListUiState(loggedOut = true),
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun following_error_light() {
        render("preview_pixiv_following_error_light.png") {
            UserListContent(
                ui = PixivUserListUiState(error = "网络连接失败，请检查网络或代理设置后重试"),
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun following_loading_light() {
        // 加载态含无限循环进度动画：冻结测试时钟避免空闲等待被拖住
        composeRule.mainClock.autoAdvance = false
        render("preview_pixiv_following_loading_light.png") {
            UserListContent(
                ui = PixivUserListUiState(loading = true),
                modifier = Modifier.fillMaxSize(),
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

    private fun avatarUrl(index: Int): String = "https://preview.local/follow_avatar_$index.jpg"

    private fun seedAvatars() {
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
            val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            paint.shader = LinearGradient(
                0f, 0f, 200f, 200f, start, end, Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, 0f, 200f, 200f, paint)
            paint.shader = null
            paint.color = AndroidColor.WHITE
            paint.textSize = 84f
            paint.textAlign = Paint.Align.CENTER
            paint.isFakeBoldText = true
            canvas.drawText("${index + 1}", 100f, 130f, paint)
            CoverCache.put(avatarUrl(index), bitmap)
        }
    }
}
