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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.R
import com.j2pmobile.android.SeriesData
import com.j2pmobile.android.SeriesWork
import com.j2pmobile.android.ui.components.CoverImage
import kotlinx.coroutines.launch

/**
 * Pixiv 系列页（Task 5.3，主人裁决 2026-12-25：本轮实现最小系列页）。
 *
 * - 插画 / 漫画系列：`/ajax/series/{id}`（顺序 + 缩略图 + 标题，均来自同一响应）；
 * - 小说系列：`/ajax/novel/series/{id}` 元数据 + `/ajax/novel/series_content/{id}` 章节（10/页，加载更多）；
 * - 入口：作品详情 / 小说详情页「查看系列」；点条目进对应作品详情 / 小说详情；点击作者名进画师主页。
 */
@Composable
fun SeriesScreen(
    kind: String,
    seriesId: String,
    onOpenAlbum: (id: String, r18: Boolean, title: String) -> Unit,
    onOpenNovel: (String) -> Unit,
    onOpenArtist: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    /** 预览用：false 时不联网。 */
    autoLoad: Boolean = true,
    /** 预览用：首帧直接展示的系列数据（非 null 时不联网）。 */
    previewData: SeriesData? = null,
) {
    val scope = rememberCoroutineScope()
    val key = "$kind|$seriesId"
    var data by remember(key) { mutableStateOf<SeriesData?>(previewData) }
    var loading by remember(key) { mutableStateOf(autoLoad && previewData == null) }
    var error by remember(key) { mutableStateOf<String?>(null) }
    var loadingMore by remember(key) { mutableStateOf(false) }

    suspend fun loadFirst() {
        loading = true
        error = null
        when (val result = ApiBridge.pixivSeries(kind, seriesId)) {
            is ApiResult.Ok -> {
                data = result.value
                loading = false
            }
            is ApiResult.Err -> {
                error = result.message
                loading = false
            }
        }
    }

    fun loadMore() {
        val current = data ?: return
        if (loadingMore || !current.hasMore) return
        scope.launch {
            loadingMore = true
            when (val result = ApiBridge.pixivSeries(kind, seriesId, lastOrder = current.lastOrder)) {
                is ApiResult.Ok -> {
                    val merged = current.works + result.value.works
                    data = current.copy(
                        works = merged.distinctBy { it.workId },
                        hasMore = result.value.hasMore,
                        lastOrder = result.value.lastOrder,
                        total = maxOf(current.total, result.value.total),
                    )
                }
                is ApiResult.Err -> Unit
            }
            loadingMore = false
        }
    }

    LaunchedEffect(key) {
        if (autoLoad && previewData == null) loadFirst()
    }

    Box(modifier = modifier.fillMaxSize()) {
        when {
            loading && data == null -> Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator()
            }

            error != null && data == null -> Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Text(
                    text = stringResource(R.string.series_failed, error ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = { scope.launch { loadFirst() } }) {
                    Text(stringResource(R.string.btn_retry))
                }
            }

            else -> {
                val series = data
                if (series == null) {
                    Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            text = stringResource(R.string.series_loading),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp),
                    ) {
                        item(key = "header") { SeriesHeader(series, onOpenArtist) }
                        if (series.works.isEmpty()) {
                            item(key = "empty") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(24.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = stringResource(R.string.series_empty),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                        itemsIndexed(series.works, key = { _, work -> work.workId }) { index, work ->
                            SeriesWorkRow(
                                work = work,
                                fallbackOrder = index + 1,
                                isNovel = series.kind == "novel" || work.kind == "novel",
                                onOpenAlbum = onOpenAlbum,
                                onOpenNovel = onOpenNovel,
                            )
                        }
                        if (series.kind == "novel" && series.hasMore) {
                            item(key = "more") {
                                Box(
                                    modifier = Modifier.fillMaxWidth().padding(8.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    OutlinedButton(onClick = { loadMore() }, enabled = !loadingMore) {
                                        Text(stringResource(R.string.series_load_more))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SeriesHeader(series: SeriesData, onOpenArtist: (String) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        tonalElevation = 0.dp,
    ) {
        Row(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
            if (series.coverUrl.isNotBlank()) {
                Box(
                    modifier = Modifier
                        .width(64.dp)
                        .height(86.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    CoverImage(url = series.coverUrl, modifier = Modifier.fillMaxSize())
                }
                Spacer(Modifier.width(10.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = series.title.ifBlank { stringResource(R.string.series_title) },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                val authorLabel = series.authorName.ifBlank { series.authorId }
                if (authorLabel.isNotBlank()) {
                    Text(
                        text = authorLabel,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(enabled = series.authorId.isNotBlank()) {
                            onOpenArtist(series.authorId)
                        },
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(
                        R.string.series_works_count,
                        if (series.total > 0) series.total else series.works.size,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val description = series.description.trim()
                if (description.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SeriesWorkRow(
    work: SeriesWork,
    fallbackOrder: Int,
    isNovel: Boolean,
    onOpenAlbum: (id: String, r18: Boolean, title: String) -> Unit,
    onOpenNovel: (String) -> Unit,
) {
    val order = if (work.order > 0) work.order else fallbackOrder
    val title = work.title.ifBlank { stringResource(R.string.series_episode, order) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                if (isNovel) onOpenNovel(work.workId)
                else onOpenAlbum(work.workId, work.r18, work.title)
            }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .width(56.dp)
                .height(76.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (work.coverUrl.isNotBlank()) {
                CoverImage(url = work.coverUrl, modifier = Modifier.fillMaxSize())
            } else {
                Text(
                    text = order.toString(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.series_episode, order),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (isNovel && work.wordCount > 0) {
                    Text(
                        text = stringResource(R.string.series_words, work.wordCount),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (work.r18) {
                    Text(
                        text = "R18",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}
