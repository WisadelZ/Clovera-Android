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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.R
import com.j2pmobile.android.ShelfItem
import com.j2pmobile.android.ui.components.ShelfItemCard
import kotlinx.coroutines.launch

/** 继续阅读完整页（Task 2.17）：两列图像优先卡，未读完在前、已读完在末尾。 */
@Composable
fun ContinueReadingScreen(
    onOpenItem: (ShelfItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<ShelfItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            when (val result = ApiBridge.progressList(0)) {
                is ApiResult.Ok -> {
                    entries = result.value
                    error = null
                }

                is ApiResult.Err -> {
                    entries = emptyList()
                    error = result.message
                }
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    ContinueReadingContent(
        entries = entries,
        error = error,
        onOpen = onOpenItem,
        onRemove = { item ->
            scope.launch {
                when (val result = ApiBridge.progressRemove(item.source, item.kind, item.id)) {
                    is ApiResult.Ok -> {
                        entries = entries?.filterNot {
                            it.source == item.source && it.kind == item.kind && it.id == item.id
                        }
                        Toast.makeText(context, R.string.shelf_removed, Toast.LENGTH_SHORT).show()
                    }

                    is ApiResult.Err -> Toast.makeText(
                        context,
                        context.getString(R.string.status_error_hint, result.message),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        },
        onRetry = { reload() },
        modifier = modifier,
    )
}

/** 继续阅读纯展示层（无网络 / 本地 IO，便于 Roborazzi 预览）。 */
@Composable
internal fun ContinueReadingContent(
    entries: List<ShelfItem>?,
    error: String?,
    onOpen: (ShelfItem) -> Unit,
    onRemove: (ShelfItem) -> Unit,
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    ShelfGridPage(
        entries = entries,
        error = error,
        loadingRes = R.string.continue_loading,
        emptyRes = R.string.continue_empty,
        errorTemplateRes = R.string.continue_load_failed,
        keyOf = { "${it.source}|${it.kind}|${it.id}" },
        onOpen = onOpen,
        onRemove = onRemove,
        onRetry = onRetry,
        modifier = modifier,
    )
}

/** 待读完整页：两列图像优先卡（封面 + 标题 + 作者 + 来源 + 已有进度 + 移除按钮）。 */
@Composable
fun LaterScreen(
    onOpenItem: (ShelfItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<ShelfItem>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }

    fun reload() {
        scope.launch {
            when (val result = ApiBridge.laterList(0)) {
                is ApiResult.Ok -> {
                    entries = result.value
                    error = null
                }

                is ApiResult.Err -> {
                    entries = emptyList()
                    error = result.message
                }
            }
        }
    }

    LaunchedEffect(Unit) { reload() }

    LaterContent(
        entries = entries,
        error = error,
        onOpen = onOpenItem,
        onRemove = { item ->
            scope.launch {
                when (val result = ApiBridge.laterRemove(item.id, item.source)) {
                    is ApiResult.Ok -> {
                        entries = entries?.filterNot {
                            it.source == item.source && it.id == item.id
                        }
                        Toast.makeText(context, R.string.shelf_removed, Toast.LENGTH_SHORT).show()
                    }

                    is ApiResult.Err -> Toast.makeText(
                        context,
                        context.getString(R.string.status_error_hint, result.message),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
        },
        onRetry = { reload() },
        modifier = modifier,
    )
}

/** 待读纯展示层（无网络 / 本地 IO，便于 Roborazzi 预览）。 */
@Composable
internal fun LaterContent(
    entries: List<ShelfItem>?,
    error: String?,
    onOpen: (ShelfItem) -> Unit,
    onRemove: (ShelfItem) -> Unit,
    onRetry: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    ShelfGridPage(
        entries = entries,
        error = error,
        loadingRes = R.string.later_loading,
        emptyRes = R.string.later_empty,
        errorTemplateRes = R.string.later_load_failed,
        keyOf = { "${it.source}|${it.id}" },
        onOpen = onOpen,
        onRemove = onRemove,
        onRetry = onRetry,
        modifier = modifier,
    )
}

@Composable
private fun ShelfGridPage(
    entries: List<ShelfItem>?,
    error: String?,
    loadingRes: Int,
    emptyRes: Int,
    errorTemplateRes: Int,
    keyOf: (ShelfItem) -> String,
    onOpen: (ShelfItem) -> Unit,
    onRemove: (ShelfItem) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when {
        error != null -> Column(
            modifier = modifier.fillMaxSize().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = stringResource(errorTemplateRes, error),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onRetry) {
                Text(stringResource(R.string.btn_retry))
            }
        }

        entries == null -> Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(loadingRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        entries.isEmpty() -> Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = stringResource(emptyRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        else -> LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = modifier.fillMaxSize(),
            contentPadding = PaddingValues(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(
                count = entries.size,
                key = { index -> keyOf(entries[index]) },
            ) { index ->
                val item = entries[index]
                ShelfItemCard(
                    item = item,
                    onClick = { onOpen(item) },
                    onRemove = { onRemove(item) },
                )
            }
        }
    }
}
