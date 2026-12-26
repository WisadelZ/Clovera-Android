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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.LogBridge
import com.j2pmobile.android.R
import com.j2pmobile.android.TagFolder
import com.j2pmobile.android.TagItem
import com.j2pmobile.android.ui.components.LocalTagSourceBadge
import com.j2pmobile.android.ui.components.TagSearchChoiceDialog
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 「全部」收藏夹的 id（与 `core/collection.py` 的 FOLDER_ALL 一致）。 */
private const val TAG_FOLDER_ALL = "0"

/** 来源筛选值（与 `core/collection.py` 的 TAG_SOURCE_ALL 一致）。 */
private const val TAG_SOURCE_ALL = "all"
private const val TAG_SOURCE_JM = "jm"
private const val TAG_SOURCE_PIXIV = "pixiv"

/**
 * tag 收藏完整页的可变状态（由 [AppShell] 持有）。
 */
class TagFavoriteState {
    var uiPage by mutableStateOf(1)
    var total by mutableStateOf(0)
    var pageSize by mutableStateOf(10)
    var items by mutableStateOf<List<TagItem>>(emptyList())
    var folders by mutableStateOf<List<TagFolder>>(emptyList())

    var folderId by mutableStateOf(TAG_FOLDER_ALL)

    /** 当前筛选的收藏夹名；为空表示「全部」。 */
    var folderName by mutableStateOf("")

    /** 来源筛选：`all` / `jm` / `pixiv`（可与收藏夹叠加过滤）。 */
    var source by mutableStateOf(TAG_SOURCE_ALL)

    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)

    var hintRes by mutableStateOf(R.string.tag_favorite_loading)
    var hintArg by mutableStateOf<String?>(null)
    var hintVisible by mutableStateOf(true)

    var statusRes by mutableStateOf(R.string.status_ready)
    var statusArg by mutableStateOf<String?>(null)
    var statusKind by mutableStateOf(StatusKind.IDLE)

    val totalPages: Int get() = maxOf(1, (total + pageSize - 1) / pageSize)

    fun setStatus(res: Int, kind: StatusKind, arg: String? = null) {
        statusRes = res
        statusArg = arg
        statusKind = kind
    }

    /** 回到「未加载」：清缓存或从详情页操作后回来时调用。 */
    fun reset() {
        uiPage = 1
        total = 0
        items = emptyList()
        folders = emptyList()
        folderId = TAG_FOLDER_ALL
        folderName = ""
        source = TAG_SOURCE_ALL
        loading = false
        loaded = false
        hintRes = R.string.tag_favorite_loading
        hintArg = null
        hintVisible = true
    }
}

/**
 * tag 收藏完整页（Task 2.18 草稿外观 + 整行点击弹双选）：
 * 顶部提示条 → 翻页 / 收藏夹筛选 / 新建收藏夹 → 来源筛选（全部 / JM / Pixiv）→
 * 每行卡片（来源角标 + #标签名 + 收藏于日期 · 所属收藏夹 + 移动/删除图标）；
 * 整行点击弹「在禁漫搜索 / 在 Pixiv 搜索」双选窗，两侧互不覆盖。
 */
@Composable
fun TagFavoriteScreen(
    state: TagFavoriteState,
    onSearchJm: (String) -> Unit,
    onSearchPixiv: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()

    fun startLoad(page: Int) {
        if (state.loading) return
        val target = page.coerceIn(1, state.totalPages)
        state.loading = true
        state.uiPage = target
        state.items = emptyList()
        state.hintRes = R.string.tag_favorite_loading
        state.hintArg = null
        state.hintVisible = true
        state.setStatus(R.string.tag_favorite_loading, StatusKind.IDLE)
        scope.launch {
            when (val result = ApiBridge.tagPage(target, state.folderId, state.source)) {
                is ApiResult.Ok -> {
                    state.pageSize = result.value.pageSize
                    state.total = result.value.total
                    state.items = result.value.items
                    state.folders = result.value.folders
                    if (result.value.items.isEmpty() && target > 1 && result.value.total > 0) {
                        // 删掉了末页最后一条：回退到上一页，避免误显示「空」提示
                        state.loading = false
                        startLoad(target - 1)
                        return@launch
                    }
                    if (result.value.items.isEmpty()) {
                        state.hintRes = R.string.tag_favorite_empty
                        state.hintArg = null
                        state.hintVisible = true
                        state.setStatus(R.string.status_tag_loaded, StatusKind.IDLE)
                    } else {
                        state.hintVisible = false
                        state.loaded = true
                        state.setStatus(R.string.status_tag_loaded, StatusKind.OK)
                    }
                }

                is ApiResult.Err -> {
                    state.hintRes = R.string.tag_favorite_load_failed
                    state.hintArg = result.message
                    state.hintVisible = true
                    state.setStatus(R.string.status_tag_failed, StatusKind.ERR)
                    LogBridge.append("ERR", result.message)
                }
            }
            state.loading = false
        }
    }

    LaunchedEffect(Unit) {
        if (!state.loaded && !state.loading) startLoad(state.uiPage)
    }

    var moveTarget by remember { mutableStateOf<TagItem?>(null) }
    var choiceTag by remember { mutableStateOf<TagItem?>(null) }
    var newFolderOpen by remember { mutableStateOf(false) }
    var newFolderName by remember { mutableStateOf("") }

    TagFavoriteContent(
        items = state.items,
        folders = state.folders,
        folderId = state.folderId,
        folderName = state.folderName,
        source = state.source,
        uiPage = state.uiPage,
        totalPages = state.totalPages,
        total = state.total,
        loading = state.loading,
        hintRes = state.hintRes,
        hintArg = state.hintArg,
        hintVisible = state.hintVisible,
        statusRes = state.statusRes,
        statusArg = state.statusArg,
        statusKind = state.statusKind,
        onPrevPage = { startLoad(state.uiPage - 1) },
        onNextPage = { startLoad(state.uiPage + 1) },
        onSelectFolder = { id, name ->
            if (id != state.folderId) {
                state.folderId = id
                state.folderName = if (id == TAG_FOLDER_ALL) "" else name
                state.total = 0
                startLoad(1)
            }
        },
        onSelectSource = { value ->
            if (value != state.source) {
                state.source = value
                state.total = 0
                startLoad(1)
            }
        },
        onNewFolder = { newFolderOpen = true },
        onTagClick = { choiceTag = it },
        onMove = { moveTarget = it },
        onDelete = { tag ->
            scope.launch {
                when (val result = ApiBridge.tagRemove(tag.name, tag.source)) {
                    is ApiResult.Ok -> {
                        state.setStatus(R.string.status_tag_removed, StatusKind.OK, tag.name)
                        startLoad(state.uiPage)
                    }

                    is ApiResult.Err -> state.setStatus(
                        R.string.status_tag_remove_failed, StatusKind.ERR, result.message
                    )
                }
            }
        },
        modifier = modifier,
    )

    // 整行点击：双选在哪一侧搜索（不做聚合搜索 C）
    choiceTag?.let { tag ->
        TagSearchChoiceDialog(
            tagName = tag.name,
            onDismiss = { choiceTag = null },
            onSearchJm = {
                choiceTag = null
                onSearchJm(tag.name)
            },
            onSearchPixiv = {
                choiceTag = null
                onSearchPixiv(tag.name)
            },
        )
    }

    // 移动收藏夹：弹窗选择目标收藏夹（按条目来源定位）
    moveTarget?.let { target ->
        var selected by remember(target) { mutableStateOf(target.folderId) }
        AlertDialog(
            onDismissRequest = { moveTarget = null },
            title = { Text(stringResource(R.string.tag_move_title)) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // 只列真实收藏夹（不把「全部」当目标）
                    val options = state.folders
                    options.forEach { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { selected = folder.id }
                                .padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = selected == folder.id, onClick = { selected = folder.id })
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
            },
            confirmButton = {
                TextButton(onClick = {
                    val targetFolder = selected
                    moveTarget = null
                    scope.launch {
                        when (val result = ApiBridge.tagMove(target.name, targetFolder, target.source)) {
                            is ApiResult.Ok -> {
                                state.setStatus(R.string.status_tag_moved, StatusKind.OK, target.name)
                                startLoad(state.uiPage)
                            }

                            is ApiResult.Err -> state.setStatus(
                                R.string.status_tag_move_failed, StatusKind.ERR, result.message
                            )
                        }
                    }
                }) {
                    Text(stringResource(R.string.btn_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { moveTarget = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }

    // 新建收藏夹
    if (newFolderOpen) {
        AlertDialog(
            onDismissRequest = { newFolderOpen = false },
            title = { Text(stringResource(R.string.tag_new_folder)) },
            text = {
                OutlinedTextField(
                    value = newFolderName,
                    onValueChange = { newFolderName = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.tag_folder_name_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    enabled = newFolderName.trim().isNotEmpty(),
                    onClick = {
                        val name = newFolderName.trim()
                        newFolderOpen = false
                        newFolderName = ""
                        scope.launch {
                            when (val result = ApiBridge.tagFolderCreate(name)) {
                                is ApiResult.Ok ->
                                    state.setStatus(R.string.status_tag_folder_created, StatusKind.OK, name)

                                is ApiResult.Err -> state.setStatus(
                                    R.string.status_tag_folder_failed, StatusKind.ERR, result.message
                                )
                            }
                            startLoad(1)
                        }
                    },
                ) {
                    Text(stringResource(R.string.btn_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = {
                    newFolderOpen = false
                    newFolderName = ""
                }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

/** tag 收藏完整页纯展示层（无本地 IO / 网络，便于 Roborazzi 预览）。 */
@Composable
internal fun TagFavoriteContent(
    items: List<TagItem>,
    folders: List<TagFolder>,
    folderId: String,
    folderName: String,
    source: String,
    uiPage: Int,
    totalPages: Int,
    total: Int,
    loading: Boolean,
    hintRes: Int,
    hintArg: String?,
    hintVisible: Boolean,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    onPrevPage: () -> Unit = {},
    onNextPage: () -> Unit = {},
    onSelectFolder: (String, String) -> Unit = { _, _ -> },
    onSelectSource: (String) -> Unit = {},
    onNewFolder: () -> Unit = {},
    onTagClick: (TagItem) -> Unit = {},
    onMove: (TagItem) -> Unit = {},
    onDelete: (TagItem) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        // 顶部提示条（草稿 notice-soft 样式，文案改为真实说明）
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            shape = RoundedCornerShape(8.dp),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
            border = BorderStroke(
                1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            ),
            tonalElevation = 0.dp,
        ) {
            Text(
                text = stringResource(R.string.tag_favorite_notice),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            )
        }
        // 顶部：翻页 + 收藏夹筛选 + 新建收藏夹
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrevPage, enabled = !loading && uiPage > 1) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_left),
                    contentDescription = stringResource(R.string.btn_prev_page),
                )
            }
            Text(
                text = stringResource(R.string.explore_page_info, uiPage, totalPages, total),
                style = MaterialTheme.typography.labelSmall,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onNextPage, enabled = !loading && uiPage < totalPages) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = stringResource(R.string.btn_next_page),
                )
            }
            TagFolderMenu(
                folders = folders,
                folderId = folderId,
                folderName = folderName,
                onSelect = onSelectFolder,
            )
            IconButton(onClick = onNewFolder) {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = stringResource(R.string.tag_new_folder),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        // 来源筛选（全部 / JM / Pixiv），与收藏夹筛选叠加
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SourceFilterChip(
                text = stringResource(R.string.favorite_folder_all),
                selected = source == TAG_SOURCE_ALL,
                onClick = { onSelectSource(TAG_SOURCE_ALL) },
            )
            SourceFilterChip(
                text = stringResource(R.string.source_name_jm),
                selected = source == TAG_SOURCE_JM,
                onClick = { onSelectSource(TAG_SOURCE_JM) },
            )
            SourceFilterChip(
                text = stringResource(R.string.source_name_pixiv),
                selected = source == TAG_SOURCE_PIXIV,
                onClick = { onSelectSource(TAG_SOURCE_PIXIV) },
            )
        }
        if (hintVisible) {
            val arg = hintArg
            Text(
                text = if (arg != null) stringResource(hintRes, arg) else stringResource(hintRes),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp),
            )
        }
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(items, key = { "${it.source}|${it.name}" }) { tag ->
                TagCard(
                    tag = tag,
                    folders = folders,
                    onClick = { onTagClick(tag) },
                    onMove = { onMove(tag) },
                    onDelete = { onDelete(tag) },
                )
            }
        }
        Text(
            text = stringResource(R.string.explore_page_info, uiPage, totalPages, total),
            style = MaterialTheme.typography.labelSmall,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
        )
        StatusLine(statusRes, statusArg, statusKind)
    }
}

/** 一行 tag 卡片（草稿 local-tag-row）：来源角标 + #标签名 + 日期/收藏夹 + 移动/删除图标。 */
@Composable
private fun TagCard(
    tag: TagItem,
    folders: List<TagFolder>,
    onClick: () -> Unit,
    onMove: () -> Unit,
    onDelete: () -> Unit,
) {
    val shape = RoundedCornerShape(12.dp)
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(start = 12.dp, top = 10.dp, end = 4.dp, bottom = 2.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(end = 8.dp),
            ) {
                LocalTagSourceBadge(source = tag.source)
                Text(
                    text = "#${tag.name}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = tagMetaText(tag, folders),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(end = 8.dp),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onMove) {
                    Icon(
                        painter = painterResource(R.drawable.ic_folder),
                        contentDescription = stringResource(R.string.btn_move_folder),
                        modifier = Modifier.size(20.dp),
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        painter = painterResource(R.drawable.ic_delete),
                        contentDescription = stringResource(R.string.btn_delete_tag),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/** 卡片副信息：「收藏于 yyyy-MM-dd · 所属收藏夹」；旧数据无收藏时间时只显示收藏夹。 */
@Composable
private fun tagMetaText(tag: TagItem, folders: List<TagFolder>): String {
    val folder = folders.firstOrNull { it.id == tag.folderId }
    val folderLabel = when {
        folder != null && folder.isDefault -> stringResource(R.string.favorite_folder_default)
        folder != null && folder.name.isNotBlank() -> folder.name
        tag.folderName.isNotBlank() -> tag.folderName
        else -> stringResource(R.string.favorite_folder_default)
    }
    if (tag.created <= 0L) return folderLabel
    return stringResource(R.string.tag_favorite_meta, formatTagDate(tag.created), folderLabel)
}

private fun formatTagDate(seconds: Long): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(seconds * 1000L))

/** 来源筛选小胶囊：选中主色高亮，未选中白底描边（与「隐藏已下载」chip 同风格）。 */
@Composable
private fun SourceFilterChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        border = BorderStroke(
            1.dp,
            if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
        tonalElevation = 0.dp,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

/** 收藏夹筛选菜单：「全部」+ 本地收藏夹，当前项打勾。 */
@Composable
private fun TagFolderMenu(
    folders: List<TagFolder>,
    folderId: String,
    folderName: String,
    onSelect: (String, String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val allLabel = stringResource(R.string.favorite_folder_all)
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                .clickable { expanded = true }
                .padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = folderName.ifEmpty { allLabel },
                style = MaterialTheme.typography.labelMedium,
                maxLines = 1,
            )
            Icon(
                painter = painterResource(R.drawable.ic_arrow_drop_down),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(allLabel) },
                trailingIcon = { if (folderId == TAG_FOLDER_ALL) TagCheckIcon() },
                onClick = {
                    expanded = false
                    onSelect(TAG_FOLDER_ALL, allLabel)
                },
            )
            folders.forEach { folder ->
                DropdownMenuItem(
                    text = {
                        Text(
                            if (folder.isDefault) {
                                stringResource(R.string.favorite_folder_default)
                            } else {
                                folder.name
                            }
                        )
                    },
                    trailingIcon = { if (folderId == folder.id) TagCheckIcon() },
                    onClick = {
                        expanded = false
                        onSelect(folder.id, folder.name)
                    },
                )
            }
        }
    }
}

@Composable
private fun TagCheckIcon() {
    Icon(
        painter = painterResource(R.drawable.ic_check),
        contentDescription = null,
        modifier = Modifier.size(16.dp),
    )
}
