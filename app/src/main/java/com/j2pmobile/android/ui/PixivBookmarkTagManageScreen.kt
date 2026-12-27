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

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PixivBookmarkTag
import com.j2pmobile.android.R
import kotlinx.coroutines.launch

/**
 * 书签标签管理页（Task 3.11.2 裁决：独立页，重命名 + 删除）。
 *
 * - 入口：书签页标签行末尾「管理 ›」；
 * - 重命名：`POST /ajax/illusts|novels/bookmarks/rename_tag`（`{oldTagName, newTagName}`）；
 * - 删除：先翻页收集该标签下书签 ID 再 `POST .../bookmarks/remove_tags`（`{removeTags, bookmarkIds}`）；
 * - 接口按官方前端 JS 口径实现，真实响应待真机抓包校准（Task 3.13）。
 */
@Composable
fun PixivBookmarkTagManageScreen(
    kind: String,
    modifier: Modifier = Modifier,
    /** 成功重命名/删除后回调（外壳用于刷新书签列表与本地状态）。 */
    onChanged: () -> Unit = {},
    onPixivError: PixivErrorReporter? = null,
    /** 预览用：非 null 时直接用静态标签渲染，不联网。 */
    previewTags: List<PixivBookmarkTag>? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var tags by remember(kind) { mutableStateOf(previewTags ?: emptyList()) }
    var loading by remember(kind) { mutableStateOf(previewTags == null) }
    var error by remember(kind) { mutableStateOf<String?>(null) }
    var busy by remember(kind) { mutableStateOf(false) }

    var renameTarget by remember { mutableStateOf<String?>(null) }
    var renameInput by remember { mutableStateOf("") }
    var renameError by remember { mutableStateOf<String?>(null) }
    var deleteTarget by remember { mutableStateOf<String?>(null) }

    fun loadTags() {
        if (previewTags != null) return
        scope.launch {
            loading = true
            error = null
            when (val result = ApiBridge.pixivBookmarkTags(kind)) {
                is ApiResult.Ok -> tags = result.value
                is ApiResult.Err -> {
                    if (onPixivError != null && isPixivDialogError(result)) {
                        onPixivError.invoke(result) { loadTags() }
                    } else {
                        error = result.message.ifBlank { result.code }
                    }
                }
            }
            loading = false
        }
    }

    LaunchedEffect(kind) { loadTags() }

    fun openRename(tag: String) {
        renameTarget = tag
        renameInput = tag
        renameError = null
    }

    fun submitRename() {
        val oldName = renameTarget ?: return
        val newName = renameInput.trim()
        if (newName.isEmpty() || newName == oldName) {
            renameTarget = null
            return
        }
        scope.launch {
            busy = true
            when (val result = ApiBridge.pixivBookmarkRenameTag(kind, oldName, newName)) {
                is ApiResult.Ok -> {
                    renameTarget = null
                    Toast.makeText(context, R.string.pixiv_bookmark_tag_renamed, Toast.LENGTH_SHORT).show()
                    onChanged()
                    loadTags()
                }

                is ApiResult.Err -> {
                    if (onPixivError != null && isPixivDialogError(result)) {
                        renameTarget = null
                        onPixivError.invoke(result) { submitRename() }
                    } else {
                        renameError = result.message.ifBlank { result.code }
                    }
                }
            }
            busy = false
        }
    }

    fun submitDelete() {
        val tag = deleteTarget ?: return
        scope.launch {
            busy = true
            when (val result = ApiBridge.pixivBookmarkDeleteTag(kind, tag)) {
                is ApiResult.Ok -> {
                    deleteTarget = null
                    Toast.makeText(context, R.string.pixiv_bookmark_tag_deleted, Toast.LENGTH_SHORT).show()
                    onChanged()
                    loadTags()
                }

                is ApiResult.Err -> {
                    deleteTarget = null
                    if (onPixivError != null && isPixivDialogError(result)) {
                        onPixivError.invoke(result) { submitDelete() }
                    } else {
                        Toast.makeText(
                            context,
                            context.getString(
                                R.string.pixiv_bookmark_tag_failed,
                                result.message.ifBlank { result.code },
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
            busy = false
        }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        when {
            loading -> items(count = 4, key = { "skeleton_$it" }) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    com.j2pmobile.android.ui.components.SkeletonBox(
                        modifier = Modifier.height(16.dp).weight(1f),
                    )
                }
            }

            error != null -> item(key = "error") {
                PixivErrorBlock(message = error ?: "", onRetry = { loadTags() })
            }

            tags.isEmpty() -> item(key = "empty") {
                PixivEmptyBlock(
                    text = stringResource(
                        if (kind == MediaKind.NOVEL) R.string.pixiv_novel_bookmark_tag_empty
                        else R.string.pixiv_bookmark_tag_empty
                    )
                )
            }

            else -> items(items = tags, key = { it.tag }) { row ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (row.count > 0) "${row.tag} ${row.count}" else row.tag,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { openRename(row.tag) }, enabled = !busy) {
                        Text(stringResource(R.string.pixiv_bookmark_tag_rename), maxLines = 1)
                    }
                    Spacer(Modifier.height(0.dp))
                    TextButton(onClick = { deleteTarget = row.tag }, enabled = !busy) {
                        Text(
                            text = stringResource(R.string.pixiv_bookmark_tag_delete),
                            color = MaterialTheme.colorScheme.error,
                            maxLines = 1,
                        )
                    }
                }
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                    modifier = Modifier.padding(horizontal = 14.dp),
                )
            }
        }
    }

    renameTarget?.let { oldName ->
        AlertDialog(
            onDismissRequest = { if (!busy) renameTarget = null },
            title = { Text(stringResource(R.string.pixiv_bookmark_tag_rename_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = renameInput,
                        onValueChange = {
                            renameInput = it
                            renameError = null
                        },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.pixiv_bookmark_tag_rename_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (renameError != null) {
                        Text(
                            text = stringResource(
                                R.string.pixiv_bookmark_tag_failed,
                                renameError ?: "",
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = { submitRename() },
                    enabled = !busy && renameInput.trim().isNotEmpty() &&
                        renameInput.trim() != oldName,
                ) {
                    Text(stringResource(R.string.btn_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { renameTarget = null }, enabled = !busy) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }

    deleteTarget?.let { tag ->
        AlertDialog(
            onDismissRequest = { if (!busy) deleteTarget = null },
            title = { Text(stringResource(R.string.pixiv_bookmark_tag_delete_title)) },
            text = {
                Text(
                    stringResource(
                        if (kind == MediaKind.NOVEL) R.string.pixiv_novel_bookmark_tag_delete_message
                        else R.string.pixiv_bookmark_tag_delete_message,
                        tag,
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = { submitDelete() }, enabled = !busy) {
                    Text(
                        text = stringResource(R.string.pixiv_bookmark_tag_delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }, enabled = !busy) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}
