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
package com.j2pmobile.android.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.LocalWorkStatesData

/**
 * 卡片封面左下的本地状态角标（按 `draft/states.html`）。
 *
 * 同一作品只显示一枚，优先级：已下载 > 已收藏 > 已读。
 */
enum class WorkBadge { DOWNLOADED, BOOKMARKED, READ }

/** 状态匹配键：`source|id`（禁漫与 Pixiv 同 ID 互不串）。 */
fun workKey(item: AlbumItem): String = "${item.source}|${item.id}"

/** 按优先级取当前作品应显示的角标；均未命中时返回 null。 */
fun LocalWorkStatesData.badgeFor(item: AlbumItem): WorkBadge? {
    val key = workKey(item)
    return when {
        key in downloaded -> WorkBadge.DOWNLOADED
        key in bookmarked -> WorkBadge.BOOKMARKED
        key in read -> WorkBadge.READ
        else -> null
    }
}

/** 作品是否已下载（「隐藏已下载」筛选用）。 */
fun LocalWorkStatesData.isDownloaded(item: AlbumItem): Boolean = workKey(item) in downloaded

/** 该作品是否被 Pixiv 安全模式（SFW）在列表里隐藏（仅 Pixiv 来源的 R18 作品）。 */
fun isSfwBlocked(item: AlbumItem, sfw: Boolean): Boolean =
    sfw && item.source == "pixiv" && item.r18

/**
 * 按「隐藏已下载」与「Pixiv 安全模式」过滤列表（两个开关都关时原样返回）。
 *
 * SFW 只隐藏 Pixiv 来源的 R18 条目，禁漫及其他来源不受影响。
 */
fun LocalWorkStatesData.filterVisible(
    items: List<AlbumItem>,
    hideDownloaded: Boolean,
    sfw: Boolean = false,
): List<AlbumItem> = if (!hideDownloaded && !sfw) items else items.filterNot {
    (hideDownloaded && isDownloaded(it)) || isSfwBlocked(it, sfw)
}

/** AppShell 持有的本地状态快照；进入相关页面时刷新，失败保留上次结果。 */
class LocalWorkStatesStore {
    var data by mutableStateOf(LocalWorkStatesData())
        private set

    var loaded by mutableStateOf(false)
        private set

    suspend fun refresh() {
        when (val result = ApiBridge.localWorkStates()) {
            is ApiResult.Ok -> {
                data = result.value
                loaded = true
            }
            is ApiResult.Err -> Unit
        }
    }
}

/** 「隐藏已下载」开关的本地持久化（所有页面共用同一份状态，仅本机）。 */
object HideDownloadedPref {
    private const val PREFS_NAME = "jm2pdf_prefs"
    private const val KEY = "pixiv_hide_downloaded"

    fun read(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY, false)

    fun write(context: Context, value: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY, value)
            .apply()
    }
}
