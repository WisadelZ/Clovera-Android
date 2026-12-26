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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.ThemeMode
import com.j2pmobile.android.ui.components.PixivErrorDialog
import com.j2pmobile.android.ui.components.PixivErrorKind
import com.j2pmobile.android.ui.components.PixivErrorPrompt
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Task 3.4 统一错误回退弹窗渲染预览：四类文案与限流倒计时禁用态，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class PixivErrorPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun err_dialog_auth_light() {
        capture("preview_err_dialog_auth_light.png", PixivErrorPrompt(PixivErrorKind.AUTH))
    }

    @Test
    fun err_dialog_challenge_light() {
        capture("preview_err_dialog_challenge_light.png", PixivErrorPrompt(PixivErrorKind.CHALLENGE))
    }

    @Test
    fun err_dialog_rate_light() {
        // 冻结测试时钟，保留倒计时进行中的「请 30 秒后重试 + 主按钮禁用」状态
        composeRule.mainClock.autoAdvance = false
        capture("preview_err_dialog_rate_light.png", PixivErrorPrompt(PixivErrorKind.RATE_LIMITED, 30))
    }

    @Test
    fun err_dialog_network_light() {
        capture("preview_err_dialog_network_light.png", PixivErrorPrompt(PixivErrorKind.NETWORK))
    }

    private fun capture(file: String, prompt: PixivErrorPrompt) {
        composeRule.setContent {
            Jm2pdfTheme(mode = ThemeMode.LIGHT) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    PixivErrorDialog(prompt = prompt, onPrimary = {}, onDismiss = {})
                }
            }
        }
        composeRule.onNode(isDialog()).captureRoboImage(file)
    }
}
