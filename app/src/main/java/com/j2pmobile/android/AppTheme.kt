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
import com.j2pmobile.android.ui.ThemeMode

/**
 * 主题模式的原生缓存（与 conf.yml 的 `app.theme_mode` 取值一致）。
 *
 * 主题的唯一权威来源仍是 conf.yml，但读它要等 Python 运行时；为了让首帧就按
 * 最终主题绘制（消除深色模式启动闪浅色），[MainActivity] 在 `setContent` 前
 * 同步读取这份 SharedPreferences 缓存，Python 就绪后再与配置校准。
 */
object AppTheme {

    private const val PREFS_NAME = "jm2pdf_prefs"
    private const val KEY_THEME = "theme_mode"

    fun load(context: Context): String {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_THEME, null)
        return if (saved != null && saved in ThemeMode.all) saved else ThemeMode.SYSTEM
    }

    fun save(context: Context, mode: String) {
        if (mode !in ThemeMode.all) return
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_THEME, mode)
            .apply()
    }
}
