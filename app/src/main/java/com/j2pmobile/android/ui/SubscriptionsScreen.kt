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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.DownloadJob
import com.j2pmobile.android.DownloadMode
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.QueueBridge
import com.j2pmobile.android.R
import com.j2pmobile.android.SubscriptionArtist
import com.j2pmobile.android.SubscriptionsData
import com.j2pmobile.android.ui.components.CoverImage
import kotlinx.coroutines.launch

/**
 * 画师订阅页（Task 4.9 增强 D，主人裁决入口=账号中心「画师订阅」行）。
 *
 * - 进入页面按 30 分钟/画师节流自动检查新作（Python 侧节流；失败静默保留上次结果）；
 * - 列表行：头像 / 画师名 / 「有新作 N」/ 最多 3 张新作缩略图预览 / 「新作入队」；
 * - 页底「全部入队」；入队前 R18 且 SFW 开启复用全局三选窗；小说与动图不入队；
 * - 入队成功后清掉对应「有新作」标记；点击画师行进入画师主页。
 */
@Composable
fun SubscriptionsScreen(
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (id: String, r18: Boolean, title: String) -> Unit,
    mergeChapters: Boolean = false,
    /** 预览用：false 时不联网（由调用方控制首帧展示）。 */
    autoLoad: Boolean = true,
    /** 预览用：给定则以该数据作为首帧列表（配合 autoLoad = false，不联网）；生产默认 null。 */
    previewData: SubscriptionsData? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sfw = LocalSfw.current

    var artists by remember {
        mutableStateOf<List<SubscriptionArtist>>(previewData?.artists ?: emptyList())
    }
    var loading by remember { mutableStateOf(autoLoad && previewData == null) }
    var loaded by remember { mutableStateOf(previewData != null) }
    var error by remember { mutableStateOf<String?>(null) }
    var statusRes by remember { mutableStateOf<Int?>(null) }
    var statusArg by remember { mutableStateOf<String?>(null) }
    var statusKind by remember { mutableStateOf(StatusKind.IDLE) }
    var checking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    suspend fun reloadListOnly() {
        when (val result = ApiBridge.subscriptionsList()) {
            is ApiResult.Ok -> {
                artists = result.value
                loaded = true
                loading = false
                error = null
            }
            is ApiResult.Err -> {
                loading = false
                if (!loaded) error = result.message
            }
        }
    }

    suspend fun refreshCheck(force: Boolean) {
        if (checking) return
        checking = true
        if (!loaded) loading = true
        statusRes = R.string.subscriptions_checking
        statusArg = null
        statusKind = StatusKind.IDLE
        when (val result = ApiBridge.subscriptionsCheck(force)) {
            is ApiResult.Ok -> {
                artists = result.value.artists
                loaded = true
                loading = false
                checking = false
                error = null
                val summary = result.value.summary
                when {
                    summary.failed > 0 -> {
                        statusRes = R.string.subscriptions_check_failed
                        statusArg = null
                        statusKind = StatusKind.ERR
                    }
                    summary.newCount > 0 -> {
                        statusRes = R.string.subscriptions_checked_found
                        statusArg = summary.newCount.toString()
                        statusKind = StatusKind.OK
                    }
                    else -> {
                        statusRes = R.string.subscriptions_up_to_date
                        statusArg = null
                        statusKind = StatusKind.IDLE
                    }
                }
            }
            is ApiResult.Err -> {
                loading = false
                checking = false
                if (!loaded) error = result.message
                statusRes = R.string.subscriptions_failed
                statusArg = result.message
                statusKind = StatusKind.ERR
            }
        }
    }

    fun downloadable(items: List<AlbumItem>): List<AlbumItem> =
        items.filter {
            it.source.equals("pixiv", ignoreCase = true) &&
                it.kind != MediaKind.NOVEL && !it.isAnimated
        }

    fun enqueue(items: List<AlbumItem>, uid: String?) {
        val list = downloadable(items)
        if (list.isEmpty()) {
            statusRes = R.string.subscriptions_no_downloadable
            statusArg = null
            statusKind = StatusKind.ERR
            return
        }
        fun proceed() {
            scope.launch {
                if (busy) return@launch
                busy = true
                val mode = if (mergeChapters) DownloadMode.MERGE else DownloadMode.SEPARATE
                val jobs = list.map { DownloadJob(albumId = it.id, mode = mode, source = "pixiv") }
                when (val result = ApiBridge.queueEnqueue(jobs)) {
                    is ApiResult.Ok -> {
                        val added = result.value.added.size
                        ApiBridge.subscriptionsClearNew(uid.orEmpty())
                        if (added > 0) {
                            statusRes = R.string.subscriptions_enqueued
                            statusArg = null
                            statusKind = StatusKind.OK
                        } else {
                            statusRes = R.string.subscriptions_duplicated
                            statusArg = null
                            statusKind = StatusKind.ERR
                        }
                        QueueBridge.notifyChanged()
                        reloadListOnly()
                    }
                    is ApiResult.Err -> {
                        statusRes = R.string.subscriptions_failed
                        statusArg = result.message
                        statusKind = StatusKind.ERR
                    }
                }
                busy = false
            }
        }
        val blocked = list.count { it.r18 }
        if (blocked > 0 && sfw.enabled) {
            sfw.pending = SfwPending(
                key = "pixiv-subs|" + list.joinToString(",") { it.id },
                title = context.getString(R.string.pixiv_batch_r18_title, blocked),
                onAllow = ::proceed,
            )
        } else {
            proceed()
        }
    }

    fun unsubscribe(uid: String) {
        scope.launch {
            when (val result = ApiBridge.subscriptionsUnsubscribe(uid)) {
                is ApiResult.Ok -> {
                    statusRes = R.string.subscriptions_unsubscribed
                    statusArg = null
                    statusKind = StatusKind.OK
                    reloadListOnly()
                }
                is ApiResult.Err -> {
                    statusRes = R.string.subscriptions_failed
                    statusArg = result.message
                    statusKind = StatusKind.ERR
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (autoLoad) refreshCheck(force = false)
    }

    val newTotal = artists.sumOf { it.newItems.size }
    val allNew = artists.flatMap { it.newItems }
    val hasDownloadableNew = allNew.any {
        it.source.equals("pixiv", ignoreCase = true) &&
            it.kind != MediaKind.NOVEL && !it.isAnimated
    }

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.subscriptions_summary, artists.size, newTotal),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = { scope.launch { refreshCheck(force = true) } },
                enabled = !checking,
            ) {
                Text(stringResource(R.string.subscriptions_check))
            }
        }
        statusRes?.let { res ->
            StatusLine(res = res, arg = statusArg, kind = statusKind)
        }
        when {
            loading || (autoLoad && !loaded && error == null) -> {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            }

            error != null -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = error ?: "",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(8.dp))
                    TextButton(onClick = { scope.launch { refreshCheck(force = false) } }) {
                        Text(stringResource(R.string.btn_retry))
                    }
                }
            }

            artists.isEmpty() -> {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(R.string.subscriptions_empty),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.subscriptions_empty_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    items(artists, key = { "${it.source}|${it.uid}" }) { artist ->
                        SubscriptionCard(
                            artist = artist,
                            onOpenArtist = onOpenArtist,
                            onOpenAlbum = onOpenAlbum,
                            onEnqueue = { enqueue(artist.newItems, artist.uid) },
                            onUnsubscribe = { unsubscribe(artist.uid) },
                        )
                    }
                    if (hasDownloadableNew) {
                        item(key = "enqueue_all") {
                            Button(
                                onClick = { enqueue(allNew, "") },
                                enabled = !busy,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                            ) {
                                Text(stringResource(R.string.subscriptions_enqueue_all))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubscriptionCard(
    artist: SubscriptionArtist,
    onOpenArtist: (String) -> Unit,
    onOpenAlbum: (String, Boolean, String) -> Unit,
    onEnqueue: () -> Unit,
    onUnsubscribe: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 5.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(50))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    if (artist.image.isNotBlank()) {
                        CoverImage(
                            url = artist.image,
                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(50)),
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onOpenArtist(artist.uid) }
                        .padding(vertical = 2.dp),
                ) {
                    Text(
                        text = artist.name.ifBlank { artist.uid },
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = "UID ${artist.uid}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                if (artist.newItems.isNotEmpty()) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        tonalElevation = 0.dp,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.subscriptions_new_badge, artist.newItems.size
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            maxLines = 1,
                        )
                    }
                }
                TextButton(
                    onClick = onUnsubscribe,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = stringResource(R.string.subscriptions_unsubscribe),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
            }
            val previews = artist.newItems.take(3)
            if (previews.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        previews.forEach { item ->
                            Box(
                                modifier = Modifier
                                    .width(64.dp)
                                    .height(86.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { onOpenAlbum(item.id, item.r18, item.name) },
                            ) {
                                CoverImage(url = item.coverUrl, modifier = Modifier.fillMaxSize())
                            }
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    OutlinedButton(
                        onClick = onEnqueue,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.subscriptions_enqueue_new),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}
