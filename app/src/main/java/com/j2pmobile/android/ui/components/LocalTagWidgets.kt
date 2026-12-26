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

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.R
import com.j2pmobile.android.TagFolder
import kotlinx.coroutines.launch

/**
 * 标签收藏来源角标（Task 2.18）：委托全应用统一的 [SourceBadge]（JM 橙 / Pixiv 蓝、文案 JM / Pixiv）。
 */
@Composable
fun LocalTagSourceBadge(source: String, modifier: Modifier = Modifier) {
    SourceBadge(source, modifier)
}

/**
 * 标签点击后的双侧搜索选择弹窗（Task 2.18 裁决）：
 * 「在禁漫搜索」走 JM 搜索页全部模式，「在 Pixiv 搜索」走 Pixiv 标签结果页，两侧互不覆盖。
 */
@Composable
fun TagSearchChoiceDialog(
    tagName: String,
    onDismiss: () -> Unit,
    onSearchJm: () -> Unit,
    onSearchPixiv: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tag_search_choice_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "#$tagName",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                OutlinedButton(
                    onClick = onSearchJm,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.tag_search_jm))
                }
                OutlinedButton(
                    onClick = onSearchPixiv,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.tag_search_pixiv))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        },
    )
}

/**
 * 长按标签后的收藏弹窗（Task 2.18）：交互与禁漫详情页既有弹窗一致——
 * 单选收藏夹 + 新建收藏夹 + 确认；`source` 决定写入哪个来源（Pixiv 恒传 `pixiv`）。
 * 成功后 Toast 提示并关闭弹窗，失败保留弹窗以便重试。
 */
@Composable
fun TagCollectDialog(
    tagName: String,
    source: String,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var loading by remember(tagName) { mutableStateOf(true) }
    var error by remember(tagName) { mutableStateOf<String?>(null) }
    var folders by remember(tagName) { mutableStateOf<List<TagFolder>>(emptyList()) }
    var selected by remember(tagName) { mutableStateOf("") }
    var newFolderName by remember(tagName) { mutableStateOf("") }
    var newFolderBusy by remember(tagName) { mutableStateOf(false) }
    var saving by remember(tagName) { mutableStateOf(false) }

    LaunchedEffect(tagName, source) {
        when (val result = ApiBridge.tagFolders()) {
            is ApiResult.Ok -> {
                folders = result.value
                selected = result.value.firstOrNull { it.isDefault }?.id
                    ?: result.value.firstOrNull()?.id.orEmpty()
                error = null
            }

            is ApiResult.Err -> error = result.message
        }
        loading = false
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tag_collect_title)) },
        text = {
            TagCollectDialogBody(
                tagName = tagName,
                folders = folders,
                selected = selected,
                onSelect = { selected = it },
                loading = loading,
                error = error,
                newFolderName = newFolderName,
                onNewFolderNameChange = { newFolderName = it },
                newFolderBusy = newFolderBusy,
                onNewFolder = {
                    val name = newFolderName.trim()
                    newFolderBusy = true
                    scope.launch {
                        when (val result = ApiBridge.tagFolderCreate(name)) {
                            is ApiResult.Ok -> {
                                newFolderName = ""
                                folders = folders + result.value
                                selected = result.value.id
                            }

                            is ApiResult.Err -> Toast.makeText(
                                context,
                                context.getString(
                                    R.string.status_tag_folder_failed, result.message
                                ),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                        newFolderBusy = false
                    }
                },
            )
        },
        confirmButton = {
            TextButton(
                enabled = !loading && error == null && selected.isNotEmpty() && !saving,
                onClick = {
                    val folderId = selected
                    saving = true
                    scope.launch {
                        when (val result = ApiBridge.tagAdd(tagName, folderId, source)) {
                            is ApiResult.Ok -> {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.status_tag_added, tagName),
                                    Toast.LENGTH_SHORT,
                                ).show()
                                saving = false
                                onDismiss()
                            }

                            is ApiResult.Err -> {
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        R.string.status_tag_add_failed, result.message
                                    ),
                                    Toast.LENGTH_SHORT,
                                ).show()
                                saving = false
                            }
                        }
                    }
                },
            ) {
                Text(stringResource(R.string.btn_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.btn_cancel))
            }
        },
    )
}

/** 长按收藏弹窗的纯展示内容（无本地 IO，便于 Roborazzi 预览）。 */
@Composable
internal fun TagCollectDialogBody(
    tagName: String,
    folders: List<TagFolder>,
    selected: String,
    onSelect: (String) -> Unit,
    loading: Boolean,
    error: String?,
    newFolderName: String,
    onNewFolderNameChange: (String) -> Unit,
    newFolderBusy: Boolean,
    onNewFolder: () -> Unit,
) {
    Column(
        modifier = Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            text = stringResource(R.string.tag_collect_tag, tagName),
            style = MaterialTheme.typography.bodyMedium,
        )
        when {
            loading -> Text(
                text = stringResource(R.string.favorite_choose_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            error != null -> Text(
                text = stringResource(R.string.favorite_choose_failed, error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )

            else -> folders.forEach { folder ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onSelect(folder.id) }
                        .padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(
                        selected = selected == folder.id,
                        onClick = { onSelect(folder.id) },
                    )
                    Text(
                        text = if (folder.isDefault) {
                            stringResource(R.string.favorite_folder_default)
                        } else {
                            folder.name
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        HorizontalDivider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = newFolderName,
                onValueChange = onNewFolderNameChange,
                singleLine = true,
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.tag_folder_name_hint)) },
            )
            Spacer(Modifier.width(8.dp))
            TextButton(
                enabled = newFolderName.trim().isNotEmpty() && !newFolderBusy,
                onClick = onNewFolder,
            ) {
                Text(stringResource(R.string.tag_new_folder))
            }
        }
    }
}
