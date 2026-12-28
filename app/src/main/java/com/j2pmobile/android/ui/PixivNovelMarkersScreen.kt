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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.PixivNovelMarker
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.coverTargetPx
import com.j2pmobile.android.ui.components.formatCount
import kotlinx.coroutines.launch

/** しおり（书签）页展示快照（预览测试直接构造假数据）。 */
data class PixivNovelMarkersUiState(
    val items: List<PixivNovelMarker> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val loggedOut: Boolean = false,
)

/**
 * 官方「しおり」书签页（第三轮主人裁决：功能名「书签」，个人首页「书签」入口进入）。
 *
 * 数据来自 `/novel/marker_all.php`（服务端渲染 HTML，无分页）；支持删除（确认框「确定要删除书签吗？」）。
 */
@Composable
fun PixivNovelMarkersScreen(
    onOpenNovel: (String) -> Unit,
    onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier,
    onPixivError: PixivErrorReporter? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<PixivNovelMarker>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var loggedOut by remember { mutableStateOf(false) }
    var reloadSeq by remember { mutableIntStateOf(0) }
    var busyId by remember { mutableStateOf("") }
    var confirmDelete by remember { mutableStateOf<PixivNovelMarker?>(null) }

    fun load() {
        loading = true
        error = null
        loggedOut = false
        scope.launch {
            PixivSession.hydrateLocal()
            val loginState = PixivSession.refreshLogin()
            if (loginState == null || !loginState.loggedIn || loginState.expired) {
                loading = false
                loggedOut = true
                return@launch
            }
            when (val result = ApiBridge.pixivNovelMarkers()) {
                is ApiResult.Err -> {
                    loading = false
                    if (result.code == "auth_required") {
                        loggedOut = true
                    } else {
                        error = result.message.ifBlank { result.code }
                        onPixivError?.invoke(result) { reloadSeq += 1 }
                    }
                }

                is ApiResult.Ok -> {
                    loading = false
                    items = result.value
                }
            }
        }
    }

    LaunchedEffect(reloadSeq) { load() }

    fun deleteMarker(marker: PixivNovelMarker) {
        if (busyId.isNotBlank()) return
        busyId = marker.novelId
        scope.launch {
            when (val result = ApiBridge.pixivNovelMarkerDelete(marker.markerId, marker.tt)) {
                is ApiResult.Ok -> {
                    busyId = ""
                    items = items.filterNot { it.novelId == marker.novelId }
                    Toast.makeText(context, R.string.pixiv_shiori_deleted, Toast.LENGTH_SHORT).show()
                }

                is ApiResult.Err -> {
                    busyId = ""
                    if (onPixivError != null && isPixivDialogError(result)) {
                        onPixivError.invoke(result) { deleteMarker(marker) }
                    } else {
                        Toast.makeText(
                            context,
                            context.getString(
                                R.string.pixiv_shiori_delete_failed,
                                result.message.ifBlank { result.code },
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        }
    }

    PixivNovelMarkersContent(
        ui = PixivNovelMarkersUiState(
            items = items,
            loading = loading,
            error = error,
            loggedOut = loggedOut,
        ),
        busyId = busyId,
        onOpenNovel = onOpenNovel,
        onDeleteClick = { marker -> confirmDelete = marker },
        onRetry = { reloadSeq += 1 },
        onLogin = onOpenLogin,
        modifier = modifier,
    )

    confirmDelete?.let { marker ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text(stringResource(R.string.pixiv_shiori_delete_title)) },
            text = { Text(stringResource(R.string.pixiv_shiori_delete_message)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = null
                    deleteMarker(marker)
                }) {
                    Text(stringResource(R.string.pixiv_shiori_delete_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

/** しおり页无状态界面（供预览测试注入假数据直接出图）。 */
@Composable
fun PixivNovelMarkersContent(
    ui: PixivNovelMarkersUiState,
    modifier: Modifier = Modifier,
    busyId: String = "",
    onOpenNovel: (String) -> Unit = {},
    onDeleteClick: (PixivNovelMarker) -> Unit = {},
    onRetry: () -> Unit = {},
    onLogin: () -> Unit = {},
) {
    if (ui.loggedOut) {
        PixivLoggedOutGuide(
            title = stringResource(R.string.pixiv_shiori_guest_title),
            desc = stringResource(R.string.pixiv_shiori_guest_desc),
            actionLabel = stringResource(R.string.pixiv_user_login_action),
            onLogin = onLogin,
            modifier = modifier,
        )
        return
    }
    when {
        ui.loading -> Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
        }

        ui.error != null -> LazyColumn(modifier = modifier.fillMaxSize()) {
            item {
                PixivErrorBlock(
                    message = stringResource(R.string.pixiv_shiori_load_failed, ui.error ?: ""),
                    onRetry = onRetry,
                )
            }
        }

        ui.items.isEmpty() -> LazyColumn(modifier = modifier.fillMaxSize()) {
            item {
                PixivEmptyBlock(text = stringResource(R.string.pixiv_shiori_empty))
            }
        }

        else -> LazyColumn(
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
        ) {
            items(items = ui.items, key = { it.novelId }) { marker ->
                NovelMarkerRow(
                    marker = marker,
                    busy = busyId == marker.novelId,
                    onClick = { onOpenNovel(marker.novelId) },
                    onDelete = { onDeleteClick(marker) },
                )
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                )
            }
        }
    }
}

@Composable
private fun NovelMarkerRow(
    marker: PixivNovelMarker,
    busy: Boolean,
    onClick: () -> Unit,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 2.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f)),
        ) {
            if (marker.coverUrl.isNotBlank()) {
                CoverImage(
                    url = marker.coverUrl,
                    modifier = Modifier.fillMaxSize(),
                    maxWidthPx = coverTargetPx(64.dp),
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = marker.title.ifBlank { "—" },
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (marker.seriesTitle.isNotBlank()) {
                Text(
                    text = marker.seriesTitle,
                    fontSize = 11.sp,
                    color = Color(0xFF8A94A6),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (marker.charCount > 0) {
                Text(
                    text = stringResource(
                        R.string.pixiv_shiori_chars,
                        formatCount(marker.charCount),
                    ),
                    fontSize = 11.sp,
                    color = Color(0xFF8A94A6),
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        IconButton(onClick = onDelete, enabled = !busy) {
            if (busy) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    painter = painterResource(R.drawable.ic_delete),
                    contentDescription = stringResource(R.string.pixiv_shiori_delete_title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
