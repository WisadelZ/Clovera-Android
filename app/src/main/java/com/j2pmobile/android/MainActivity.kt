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
package com.j2pmobile.android

import android.content.Context
import android.content.res.Configuration
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.ui.graphics.toArgb
import androidx.core.view.WindowCompat
import com.j2pmobile.android.ui.AppShell
import com.j2pmobile.android.ui.ThemeDarkBackground
import com.j2pmobile.android.ui.ThemeLightBackground
import com.j2pmobile.android.ui.isDarkTheme

/**
 * 应用主 Activity。
 *
 * 语言在 `attachBaseContext` 里按 conf.yml 的 `app.language` 套用；内容为第 4 步的
 * 应用外壳 [AppShell]（底部四项导航 + 探索页 + 设置页）。
 *
 * 启动时同步读取 [AppTheme] 缓存的主题模式，首帧就按最终主题绘制并设置窗口背景与
 * 系统栏图标明暗，避免深色模式下先闪一下浅色；Python 就绪后由外壳层与 conf.yml 校准。
 */
class MainActivity : ComponentActivity() {

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // edge-to-edge 下由 Compose 的 imePadding 处理键盘避让，需窗口按键盘高度缩放
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        val initialTheme = AppTheme.load(this)
        val systemDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val dark = isDarkTheme(initialTheme, systemDark)
        val background = if (dark) ThemeDarkBackground else ThemeLightBackground
        window.setBackgroundDrawable(ColorDrawable(background.toArgb()))
        WindowCompat.getInsetsController(window, window.decorView).apply {
            isAppearanceLightStatusBars = !dark
            isAppearanceLightNavigationBars = !dark
        }

        setContent {
            AppShell(onRecreate = { recreate() }, initialThemeMode = initialTheme)
        }
    }
}
