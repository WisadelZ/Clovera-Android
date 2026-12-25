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
package com.j2pmobile.android.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ChapterOption
import com.j2pmobile.android.R

/**
 * 选章下载弹窗（多章节本子专用）。
 *
 * 「合并下载」= 所选章节合并成一个 PDF / 一个图片文件夹；「单独下载」= 按章节分开；
 * 「取消」只是关掉弹窗、回到上一页，**不取消下载**（此时还没入队）。
 * 这两颗按钮**按下即按所选方式入队**，因此与下载页的「合并所有章节」开关无关
 * （该开关不影响弹窗里的选择）。
 *
 * 勾选逻辑：
 * - 默认勾选由调用方给的 [initialSelected] 决定（阅读器里是「当前正在看的那一章」，
 *   详情页是「什么都不选」）；
 * - 右上角有与资源管理器同款的**三态全选框**：没选 → 点击全选；选了一部分 → 点击
 *   取消选择；全选 → 点击取消选择；
 * - 打开时列表自动滚到 [focusPhotoId] 那一章（阅读器 = 当前章，详情页 = 第一章）。
 */
@Composable
fun DownloadChapterDialog(
    chapters: List<ChapterOption>,
    loading: Boolean,
    error: String?,
    onMerge: (List<String>) -> Unit,
    onSeparate: (List<String>) -> Unit,
    onCancel: () -> Unit,
    initialSelected: List<String> = emptyList(),
    focusPhotoId: String = "",
    /** 章节名还在后台并发获取中（站点常只给序号）：勾选框旁给个「获取中…」提示。 */
    titlesPending: Boolean = false,
) {
    // 章节列表换了一份（例如换了本子）就按 initialSelected 重置；只保留真实存在的章节 ID，
    // 否则三态全选框会算不准（选了个不存在的 ID 会永远显示「部分选中」）。
    //
    // 【关键】键用**章节 ID 序列**而不是列表本身：章节标题是后台异步补上来的，
    // 补上后 `chapters` 会换一个新列表 —— 若按列表作键，用户刚勾好的选择会被清空。
    val chapterKeys = remember(chapters) { chapters.map { it.photoId } }
    var selected by remember(chapterKeys) {
        val alive = chapters.map { it.photoId }.toSet()
        mutableStateOf(initialSelected.filter { it in alive }.toSet())
    }

    fun selectedIds(): List<String> = chapters.map { it.photoId }.filter { it in selected }
    val ready = !loading && error == null && chapters.isNotEmpty()
    val listState = rememberLazyListState()

    // 聚焦到指定章节（阅读器 = 当前章 / 详情页 = 第一章）；列表内容一就绪就滚过去。
    // 不随标题补全而重滚（否则用户滚到一半会被拽回去）。
    LaunchedEffect(loading, focusPhotoId) {
        if (loading || chapters.isEmpty()) return@LaunchedEffect
        val index = chapters.indexOfFirst { it.photoId == focusPhotoId }
        if (index > 0) listState.scrollToItem(index)
    }

    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.widthIn(max = 380.dp),
        title = { Text(stringResource(R.string.download_chapters_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when {
                    loading -> Text(
                        text = stringResource(R.string.download_chapters_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    error != null -> Text(
                        text = stringResource(R.string.download_chapters_failed, error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )

                    chapters.isEmpty() -> Text(
                        text = stringResource(R.string.download_chapters_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    else -> {
                        // 三态全选框：与资源管理器同一个逻辑（未选 → 全选；否则取消选择）
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.download_chapters_select_all),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            TriStateCheckbox(
                                state = when {
                                    selected.isEmpty() -> ToggleableState.Off
                                    selected.size == chapters.size -> ToggleableState.On
                                    else -> ToggleableState.Indeterminate
                                },
                                onClick = {
                                    selected = if (selected.isEmpty()) {
                                        chapters.map { it.photoId }.toSet()
                                    } else {
                                        emptySet()
                                    }
                                },
                            )
                        }
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 260.dp),
                        ) {
                            itemsIndexed(chapters, key = { _, chapter -> chapter.photoId }) { _, chapter ->
                                val checked = chapter.photoId in selected
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            selected = if (checked) {
                                                selected - chapter.photoId
                                            } else {
                                                selected + chapter.photoId
                                            }
                                        }
                                        .padding(end = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Checkbox(
                                        checked = checked,
                                        onCheckedChange = {
                                            selected = if (checked) {
                                                selected - chapter.photoId
                                            } else {
                                                selected + chapter.photoId
                                            }
                                        },
                                    )
                                    Text(
                                        text = chapter.title.ifEmpty { "#${chapter.index}" } +
                                            if (titlesPending && chapter.title.isBlank()) {
                                                " · " + stringResource(
                                                    R.string.download_chapters_title_loading)
                                            } else {
                                                ""
                                            },
                                        style = MaterialTheme.typography.bodyMedium,
                                    )
                                }
                            }
                        }
                        Text(
                            text = stringResource(R.string.download_chapters_hint),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            // 三个按钮同一行：合并下载 / 单独下载 / 取消（取消只是关窗，不是取消下载）
            Row(
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth(),
            ) {
                TextButton(
                    enabled = ready && selected.isNotEmpty(),
                    onClick = { onMerge(selectedIds()) },
                ) {
                    Text(stringResource(R.string.btn_download_merge))
                }
                Spacer(Modifier.padding(horizontal = 2.dp))
                TextButton(
                    enabled = ready && selected.isNotEmpty(),
                    onClick = { onSeparate(selectedIds()) },
                ) {
                    Text(stringResource(R.string.btn_download_separate))
                }
                Spacer(Modifier.padding(horizontal = 2.dp))
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        },
    )
}
