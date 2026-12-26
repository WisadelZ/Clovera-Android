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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.PixivCookieImportBody
import com.j2pmobile.android.ui.ThemeMode
import com.j2pmobile.android.ui.WebLoginContent
import com.j2pmobile.android.ui.WebLoginStatus
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Task 3.3 Pixiv 内置登录页渲染预览：占位 WebView 槽位，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class WebLoginPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun web_login_idle_light() {
        render("preview_web_login_idle_light.png") {
            WebLoginContent(
                status = WebLoginStatus.Idle,
                busy = false,
                onManualCheck = {},
                onImportClick = {},
                modifier = Modifier.fillMaxSize(),
                web = { WebPlaceholder() },
            )
        }
    }

    @Test
    fun web_login_checking_light() {
        render("preview_web_login_checking_light.png") {
            WebLoginContent(
                status = WebLoginStatus.Checking,
                busy = true,
                onManualCheck = {},
                onImportClick = {},
                modifier = Modifier.fillMaxSize(),
                web = { WebPlaceholder() },
            )
        }
    }

    @Test
    fun web_login_failed_light() {
        render("preview_web_login_failed_light.png") {
            WebLoginContent(
                status = WebLoginStatus.Failed("Cookie 已失效，请重新登录"),
                busy = false,
                onManualCheck = {},
                onImportClick = {},
                modifier = Modifier.fillMaxSize(),
                web = { WebPlaceholder() },
            )
        }
    }

    @Test
    fun web_login_import_dialog_light() {
        // AlertDialog 内的 OutlinedTextField 会让 Robolectric 空闲等待超时：在主内容中渲染同款卡片核对排版
        render("preview_web_login_import_dialog_light.png") {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.pixiv_login_import_cookie),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        PixivCookieImportBody(
                            value = "",
                            onValueChange = {},
                            error = "Cookie 中没有 PHPSESSID，请确认复制的是完整登录 Cookie",
                            busy = false,
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = {}) {
                                Text(stringResource(R.string.btn_cancel))
                            }
                            TextButton(onClick = {}) {
                                Text(stringResource(R.string.btn_confirm))
                            }
                        }
                    }
                }
            }
        }
    }

    /** 占位「网页」区域：预览中不加载真实网页，只标出 WebView 占位范围。 */
    @Composable
    private fun WebPlaceholder() {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xFFF5F6F8)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = "Pixiv 官方登录页（WebView 占位）",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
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
}
