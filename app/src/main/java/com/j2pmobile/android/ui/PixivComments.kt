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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.PixivCommentItem
import com.j2pmobile.android.PixivCommentRepliesData
import com.j2pmobile.android.PixivCommentsPageData
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.coverTargetPx
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 详情页展示的根评论条数（Task 3.14 主人裁决：前 3 条）。 */
internal const val PIXIV_COMMENT_DETAIL_LIMIT = 3

/** 独立评论页每页条数。 */
internal const val PIXIV_COMMENT_PAGE_SIZE = 10

/** SFW 过滤补位自动续拉的最大次数（接口当前无敏感字段时不会触发，Task 3.14 / 2.19）。 */
private const val PIXIV_COMMENT_FILL_MAX = 5

/** 评论网络错误自动重试一次前的等待（毫秒）。 */
internal const val PIXIV_COMMENT_NETWORK_RETRY_DELAY_MS = 600L

/** 评论区状态快照（详情页 / 抽屉 / 独立评论页共用，Task 3.14）。 */
data class PixivCommentsState(
    val items: List<PixivCommentItem> = emptyList(),
    val hasNext: Boolean = false,
    val nextOffset: Int = 0,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val loaded: Boolean = false,
)

/** 把缓存快照还原成评论状态；详情页传 [limit]（前 3 条）时截断展示并保留「还有更多」。 */
internal fun cachedPixivCommentsState(
    entry: PixivCommentsCache?,
    limit: Int? = null,
): PixivCommentsState? {
    if (entry == null) return null
    val shown = if (limit != null && entry.items.size > limit) {
        entry.items.take(limit)
    } else {
        entry.items
    }
    val truncated = shown.size < entry.items.size
    return PixivCommentsState(
        items = shown,
        hasNext = entry.hasNext || truncated,
        nextOffset = if (truncated) shown.size else entry.nextOffset,
        loading = false,
        loaded = true,
    )
}

/** 评论请求网络类失败时自动重试一次（其余错误直接返回）。 */
internal suspend fun fetchPixivCommentsWithRetry(
    kind: String,
    workId: String,
    offset: Int,
    limit: Int,
    autoRetryNetwork: Boolean = true,
): ApiResult<PixivCommentsPageData> {
    val first = ApiBridge.pixivComments(kind, workId, offset, limit)
    if (autoRetryNetwork && first is ApiResult.Err && first.code == "network") {
        delay(PIXIV_COMMENT_NETWORK_RETRY_DELAY_MS)
        return ApiBridge.pixivComments(kind, workId, offset, limit)
    }
    return first
}

internal suspend fun fetchPixivCommentRepliesWithRetry(
    kind: String,
    commentId: String,
    page: Int,
    autoRetryNetwork: Boolean = true,
): ApiResult<PixivCommentRepliesData> {
    val first = ApiBridge.pixivCommentReplies(kind, commentId, page)
    if (autoRetryNetwork && first is ApiResult.Err && first.code == "network") {
        delay(PIXIV_COMMENT_NETWORK_RETRY_DELAY_MS)
        return ApiBridge.pixivCommentReplies(kind, commentId, page)
    }
    return first
}

/**
 * 合并详情页首页刷新结果：若缓存里已有独立评论页加载的更多页且首页 ID 一致，保留尾部避免
 * 打开详情把整份缓存降级成前 3 条；否则以首页结果为准。
 */
internal fun mergePixivCommentsFirstPage(
    existing: List<PixivCommentItem>,
    page: PixivCommentsPageData,
    existingNextOffset: Int,
): Pair<List<PixivCommentItem>, Int> {
    if (existing.size <= page.items.size ||
        existing.take(page.items.size).map { it.id } != page.items.map { it.id }
    ) {
        return page.items to page.offset
    }
    return (page.items + existing.drop(page.items.size)) to
        maxOf(page.offset, existingNextOffset)
}

/** SFW 安全模式开启时逐条过滤带敏感标记的评论（接口当前无敏感字段时不过滤）。 */
internal fun filterPixivComments(
    items: List<PixivCommentItem>,
    sfwEnabled: Boolean,
): List<PixivCommentItem> =
    if (!sfwEnabled) items else items.filterNot { it.sensitive }

/** 评论正文：贴图评论显示 `[贴图 #id]` 文本（有正文与贴图时两者各占一行）。 */
@Composable
internal fun pixivCommentBody(item: PixivCommentItem): String {
    val text = item.comment.trim()
    val stamp = if (item.stampId.isNotBlank()) {
        stringResource(R.string.pixiv_comment_stamp, item.stampId)
    } else {
        ""
    }
    return when {
        text.isNotEmpty() && stamp.isNotEmpty() -> text + "\n" + stamp
        stamp.isNotEmpty() -> stamp
        else -> text
    }
}

@Composable
private fun PixivCommentAvatar(item: PixivCommentItem, size: Dp, modifier: Modifier = Modifier) {
    if (item.image.isNotBlank()) {
        CoverImage(
            url = item.image,
            modifier = modifier.size(size).clip(CircleShape),
            maxWidthPx = coverTargetPx(size),
            avatar = true,
        )
    } else {
        PixivAuthorAvatar(name = item.userName, authorId = item.userId, size = size, modifier = modifier)
    }
}

/** 一条评论的展示行（根评论与回复共用；时间按接口原样 `YYYY-MM-DD HH:mm`）。 */
@Composable
private fun PixivCommentRow(
    item: PixivCommentItem,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    val avatarSize = if (compact) 26.dp else 32.dp
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        PixivCommentAvatar(item = item, size = avatarSize)
        Spacer(Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = if (item.isDeletedUser || item.userName.isBlank()) {
                        stringResource(R.string.pixiv_comment_deleted_user)
                    } else {
                        item.userName
                    },
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (item.commentDate.isNotBlank()) {
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = item.commentDate,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
            val body = pixivCommentBody(item)
            if (body.isNotEmpty()) {
                Text(
                    text = body,
                    style = if (compact) {
                        MaterialTheme.typography.bodySmall
                    } else {
                        MaterialTheme.typography.bodyMedium
                    },
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }
}

/**
 * 一条根评论 + 可内联展开的回复（`hasReplies` 的评论点「查看回复」按页加载，Task 3.14 裁决）。
 *
 * [previewReplies] 仅预览测试用：非空时直接展示静态回复且不触网。
 */
@Composable
private fun PixivCommentThreadRow(
    item: PixivCommentItem,
    kind: String,
    modifier: Modifier = Modifier,
    previewReplies: List<PixivCommentItem>? = null,
) {
    val scope = rememberCoroutineScope()
    var expanded by remember(item.id) { mutableStateOf(previewReplies != null) }
    var replies by remember(item.id) { mutableStateOf(previewReplies ?: emptyList()) }
    var repliesPage by remember(item.id) { mutableIntStateOf(1) }
    var repliesHasNext by remember(item.id) { mutableStateOf(false) }
    var repliesLoading by remember(item.id) { mutableStateOf(false) }
    var repliesError by remember(item.id) { mutableStateOf<String?>(null) }

    fun loadReplies(page: Int) {
        if (repliesLoading) return
        repliesLoading = true
        repliesError = null
        scope.launch {
            when (val result = fetchPixivCommentRepliesWithRetry(kind, item.id, page)) {
                is ApiResult.Ok -> {
                    replies = if (page <= 1) result.value.items else replies + result.value.items
                    repliesPage = page
                    repliesHasNext = result.value.hasNext
                }

                is ApiResult.Err -> repliesError = result.message
            }
            repliesLoading = false
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        PixivCommentRow(item = item)
        if (item.hasReplies) {
            TextButton(
                contentPadding = PaddingValues(0.dp),
                onClick = {
                    if (expanded) {
                        expanded = false
                    } else {
                        expanded = true
                        if (replies.isEmpty() && repliesError == null && previewReplies == null) {
                            loadReplies(1)
                        }
                    }
                },
            ) {
                Text(
                    text = stringResource(
                        if (expanded) R.string.pixiv_comment_hide_replies else R.string.pixiv_comment_view_replies
                    ),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        if (expanded) {
            Column(
                modifier = Modifier.padding(start = 40.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                replies.forEach { reply ->
                    PixivCommentRow(item = reply, compact = true)
                }
                when {
                    repliesLoading -> Text(
                        text = stringResource(R.string.comment_loading),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    repliesError != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.pixiv_comment_replies_failed, repliesError.orEmpty()),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = { loadReplies(repliesPage) }) {
                            Text(stringResource(R.string.btn_retry))
                        }
                    }
                }
                if (!repliesLoading && repliesError == null && repliesHasNext) {
                    TextButton(onClick = { loadReplies(repliesPage + 1) }) {
                        Text(stringResource(R.string.comment_load_more))
                    }
                }
            }
        }
    }
}

/**
 * 详情页 / 详情抽屉内的评论区（Task 3.14）：标题 + 前 3 条根评论 + 「查看更多」入口。
 *
 * 只读、无输入框；加载态 / 空态 / 错误重试 / SFW 过滤补位均由 [state] 驱动。
 */
@Composable
fun PixivCommentsSection(
    state: PixivCommentsState,
    kind: String = "illust",
    onRetry: () -> Unit = {},
    onOpenAll: () -> Unit = {},
    modifier: Modifier = Modifier,
    sfwEnabled: Boolean = LocalSfw.current.enabled,
    previewReplies: List<PixivCommentItem>? = null,
) {
    val visible = remember(state.items, sfwEnabled) { filterPixivComments(state.items, sfwEnabled) }
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            text = stringResource(R.string.pixiv_detail_comments_label),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        when {
            state.loading && visible.isEmpty() -> Text(
                text = stringResource(R.string.comment_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.loaded && visible.isEmpty() && state.error == null -> Text(
                text = stringResource(R.string.comment_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            visible.isEmpty() && state.error != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.comment_load_failed, state.error.orEmpty()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.btn_retry))
                }
            }

            else -> visible.forEach { item ->
                PixivCommentThreadRow(item = item, kind = kind, previewReplies = previewReplies)
            }
        }
        if (state.hasNext) {
            TextButton(onClick = onOpenAll, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.btn_view_more))
            }
        }
    }
}

/**
 * 独立评论页（Task 3.14）：展示全部根评论，底部「加载更多」手动翻页；只读、无输入框。
 *
 * [previewState] / [previewReplies] 仅预览测试用：非空时直接展示静态数据且不触网。
 */
@Composable
fun PixivCommentsScreen(
    kind: String,
    workId: String,
    modifier: Modifier = Modifier,
    onPixivError: PixivErrorReporter? = null,
    cache: PageCache? = null,
    previewState: PixivCommentsState? = null,
    previewReplies: List<PixivCommentItem>? = null,
    sfwEnabled: Boolean = LocalSfw.current.enabled,
) {
    val scope = rememberCoroutineScope()
    val cacheKey = remember(kind, workId) { pixivCommentCacheKey(kind, workId) }
    val cached = remember(kind, workId) { cache?.pixivComments(cacheKey) }
    var state by remember(kind, workId) {
        mutableStateOf(
            previewState
                ?: cachedPixivCommentsState(cached)
                ?: PixivCommentsState(loading = true)
        )
    }

    fun loadComments(offset: Int, append: Boolean, autoDepth: Int = 0) {
        scope.launch {
            state = if (append) {
                state.copy(loadingMore = true, error = null)
            } else {
                state.copy(loading = state.items.isEmpty(), error = null)
            }
            when (
                val result = fetchPixivCommentsWithRetry(
                    kind, workId, offset, PIXIV_COMMENT_PAGE_SIZE
                )
            ) {
                is ApiResult.Ok -> {
                    val page = result.value
                    val merged = if (append) state.items + page.items else page.items
                    state = state.copy(
                        items = merged,
                        hasNext = page.hasNext,
                        nextOffset = page.offset,
                        loading = false,
                        loadingMore = false,
                        loaded = true,
                        error = null,
                    )
                    cache?.putPixivComments(
                        cacheKey,
                        PixivCommentsCache(merged, page.hasNext, page.offset),
                    )
                    val visibleNow = filterPixivComments(merged, sfwEnabled)
                    // SFW 开启且本页补位不足时自动续拉（接口当前无敏感字段时不会进入）
                    if (sfwEnabled && visibleNow.size < PIXIV_COMMENT_PAGE_SIZE && page.hasNext &&
                        page.items.isNotEmpty() && autoDepth < PIXIV_COMMENT_FILL_MAX
                    ) {
                        loadComments(page.offset, append = true, autoDepth = autoDepth + 1)
                    }
                }

                is ApiResult.Err -> {
                    state = state.copy(loading = false, loadingMore = false, error = result.message)
                    onPixivError?.invoke(result) { loadComments(offset, append) }
                }
            }
        }
    }

    LaunchedEffect(kind, workId) {
        if (previewState == null && cached == null) {
            loadComments(offset = 0, append = false)
        }
    }

    val visible = remember(state.items, sfwEnabled) { filterPixivComments(state.items, sfwEnabled) }
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        when {
            state.loading && visible.isEmpty() -> Text(
                text = stringResource(R.string.comment_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            state.loaded && visible.isEmpty() && state.error == null -> Text(
                text = stringResource(R.string.comment_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            visible.isEmpty() && state.error != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.comment_load_failed, state.error.orEmpty()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = {
                    loadComments(state.nextOffset, append = state.items.isNotEmpty())
                }) {
                    Text(stringResource(R.string.btn_retry))
                }
            }

            else -> {
                visible.forEach { item ->
                    PixivCommentThreadRow(item = item, kind = kind, previewReplies = previewReplies)
                }
                state.error?.let { message ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = stringResource(R.string.comment_load_failed, message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = {
                            loadComments(state.nextOffset, append = true)
                        }) {
                            Text(stringResource(R.string.btn_retry))
                        }
                    }
                }
                if (state.loadingMore) {
                    Text(
                        text = stringResource(R.string.comment_loading),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (state.hasNext && !state.loadingMore) {
                    TextButton(
                        onClick = { loadComments(state.nextOffset, append = true) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(R.string.comment_load_more))
                    }
                }
            }
        }
    }
}
