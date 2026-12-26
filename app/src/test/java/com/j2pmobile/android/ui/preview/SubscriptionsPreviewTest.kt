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
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.SubscriptionArtist
import com.j2pmobile.android.SubscriptionsData
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.SubscriptionsScreen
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

/** 画师订阅页渲染预览（Task 4.9.2）：静态假数据 + 本地占位封面，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class SubscriptionsPreviewTest {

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
    @Config(qualifiers = "zh-rCN-w411dp-h1200dp-xxxhdpi")
    fun subscriptions_list_light() {
        val data = SubscriptionsData(
            artists = listOf(
                SubscriptionArtist(
                    source = "pixiv",
                    uid = "10000001",
                    name = "示例画师甲",
                    image = coverUrl(4),
                    subscribedAt = 1798000000L,
                    lastCheckedAt = 1798100000L,
                    newItems = listOf(
                        AlbumItem(
                            id = "sub1001",
                            name = "示例新作一",
                            author = "示例画师甲",
                            coverUrl = coverUrl(0),
                            source = "pixiv",
                            kind = MediaKind.ILLUST,
                            authorId = "10000001",
                            illustType = 0,
                            pageCount = 4,
                        ),
                        AlbumItem(
                            id = "sub1002",
                            name = "示例新作二",
                            author = "示例画师甲",
                            coverUrl = coverUrl(1),
                            source = "pixiv",
                            kind = MediaKind.ILLUST,
                            authorId = "10000001",
                            illustType = 0,
                            pageCount = 2,
                        ),
                        AlbumItem(
                            id = "sub1003",
                            name = "示例新作三",
                            author = "示例画师甲",
                            coverUrl = coverUrl(2),
                            source = "pixiv",
                            kind = MediaKind.MANGA,
                            authorId = "10000001",
                            illustType = 1,
                            pageCount = 6,
                        ),
                    ),
                ),
                SubscriptionArtist(
                    source = "pixiv",
                    uid = "10000002",
                    name = "示例画师乙",
                    image = coverUrl(5),
                    subscribedAt = 1798010000L,
                    lastCheckedAt = 1798100000L,
                    newItems = emptyList(),
                ),
            ),
        )
        render {
            SubscriptionsScreen(
                onOpenArtist = {},
                onOpenAlbum = { _, _, _ -> },
                autoLoad = false,
                previewData = data,
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onRoot().captureRoboImage("preview_subscriptions_list_light.png")
    }

    @Test
    fun subscriptions_empty_light() {
        render {
            SubscriptionsScreen(
                onOpenArtist = {},
                onOpenAlbum = { _, _, _ -> },
                autoLoad = false,
                modifier = Modifier.fillMaxSize(),
            )
        }
        composeRule.onRoot().captureRoboImage("preview_subscriptions_empty_light.png")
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

    private fun coverUrl(index: Int): String = "https://preview.local/subscription_cover_$index.jpg"

    private fun seedCovers() {
        val palettes = listOf(
            0xFFBBDEFB.toInt() to 0xFF90CAF9.toInt(),
            0xFFC8E6C9.toInt() to 0xFFA5D6A7.toInt(),
            0xFFFFE0B2.toInt() to 0xFFFFCC80.toInt(),
            0xFFF8BBD0.toInt() to 0xFFF48FB1.toInt(),
            0xFFD1C4E9.toInt() to 0xFFB39DDB.toInt(),
            0xFFB2DFDB.toInt() to 0xFF80CBC4.toInt(),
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
