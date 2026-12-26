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

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.R

/**
 * Pixiv 批量入队（Task 4.7.3）的选择状态，由 AppShell 持有。
 *
 * - 长按插画/漫画作品卡进入多选模式，再点卡片切换勾选；
 * - 仅 Pixiv 的插画/漫画（小说不支持下载）可被选中；
 * - [allowed] 由 AppShell 按当前路由设置（浏览主页 / 搜索 / 榜单 / 画师页）。
 */
class PixivBatchController {
    var selecting by mutableStateOf(false)
    var selected by mutableStateOf<Map<String, AlbumItem>>(emptyMap())
    var allowed by mutableStateOf(false)

    fun keyOf(item: AlbumItem): String = "${item.source}|${item.id}"

    fun canSelect(item: AlbumItem): Boolean =
        allowed && item.source.equals("pixiv", ignoreCase = true) &&
            item.id.isNotBlank() && item.kind != MediaKind.NOVEL

    fun isSelected(item: AlbumItem): Boolean = selected.containsKey(keyOf(item))

    /** 长按进入多选并选中该作品。 */
    fun start(item: AlbumItem) {
        if (!canSelect(item)) return
        selecting = true
        selected = selected + (keyOf(item) to item)
    }

    /** 多选模式下点击卡片：切换勾选；选空时自动退出多选。 */
    fun toggle(item: AlbumItem) {
        if (!canSelect(item)) return
        val key = keyOf(item)
        selected = if (selected.containsKey(key)) {
            selected - key
        } else {
            selected + (key to item)
        }
        if (selected.isEmpty()) selecting = false
    }

    fun clear() {
        selecting = false
        selected = emptyMap()
    }

    fun items(): List<AlbumItem> = selected.values.toList()
}

/** 页面读取批量选择控制器的入口（预览测试不提供时为 null，不启用多选）。 */
val LocalPixivBatch = staticCompositionLocalOf<PixivBatchController?> { null }

/** 多选模式下固定在底部的操作条：已选 N 项 · 取消 · 书签（Task 3.11.3）· 加入下载队列。 */
@Composable
fun PixivBatchBar(
    selectedCount: Int,
    onEnqueue: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    onBookmark: (() -> Unit)? = null,
    bookmarking: Boolean = false,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceVariant,
        tonalElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.pixiv_batch_selected, selectedCount),
                style = MaterialTheme.typography.labelLarge,
            )
            Spacer(Modifier.weight(1f))
            TextButton(onClick = onCancel) {
                Text(stringResource(R.string.btn_cancel))
            }
            if (onBookmark != null) {
                Spacer(Modifier.width(4.dp))
                OutlinedButton(
                    onClick = onBookmark,
                    enabled = selectedCount > 0 && !bookmarking,
                    contentPadding = PaddingValues(horizontal = 10.dp),
                ) {
                    Text(stringResource(R.string.pixiv_batch_bookmark), maxLines = 1)
                }
            }
            Spacer(Modifier.width(6.dp))
            Button(onClick = onEnqueue, enabled = selectedCount > 0) {
                Text(stringResource(R.string.pixiv_batch_enqueue))
            }
        }
    }
}
