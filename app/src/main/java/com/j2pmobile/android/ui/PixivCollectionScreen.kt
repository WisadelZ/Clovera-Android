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
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.components.ImageFirstWorkCard
import com.j2pmobile.android.ui.components.NovelRowCard
import com.j2pmobile.android.ui.components.NovelRowSkeleton
import com.j2pmobile.android.ui.components.WorkCardSkeleton
import kotlinx.coroutines.launch

/** 收藏列表每页条数（与 Python 侧 `BOOKMARK_PAGE_SIZE` 一致）。 */
private const val COLLECTION_PAGE_SIZE = 24

/** 服务端收藏页可变状态（由 [AppShell] 持有，切走再回来仍保留列表与分段）。 */
class PixivCollectionState {
    var kind by mutableStateOf(MediaKind.ILLUST)
    var items by mutableStateOf<List<AlbumItem>>(emptyList())
    var total by mutableStateOf(0)
    var offset by mutableStateOf(0)
    var hasMore by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loadMoreError by mutableStateOf<String?>(null)
    var loggedOut by mutableStateOf(false)

    var openSeq by mutableStateOf(0)
        private set
    var loadedSeq by mutableStateOf(-1)

    private var loadEpoch = 0

    /** 进入页面时重置为默认分段（插画），触发一次全新加载。 */
    fun reset() {
        loadEpoch += 1
        kind = MediaKind.ILLUST
        items = emptyList()
        total = 0
        offset = 0
        hasMore = false
        loading = false
        loadingMore = false
        error = null
        loadMoreError = null
        loggedOut = false
        loadedSeq = -1
        openSeq += 1
    }

    /** 进入页面（#23 跨页复用）：已有加载结果时直接复用，不重置也不重载。 */
    fun open() {
        val reusable = loadedSeq == openSeq && error == null &&
            loadMoreError == null && !loggedOut && !loading && !loadingMore
        if (reusable) return
        reset()
    }

    internal fun nextEpoch(): Int {
        loadEpoch += 1
        return loadEpoch
    }

    internal fun epoch(): Int = loadEpoch
}

/** 收藏页展示快照（预览测试直接构造假数据）。 */
data class PixivCollectionUiState(
    val kind: String = MediaKind.ILLUST,
    val items: List<AlbumItem> = emptyList(),
    val total: Int = 0,
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val loadMoreError: String? = null,
    val loggedOut: Boolean = false,
)

/**
 * Pixiv 服务端收藏页（Task 3.8，版式按 `draft/collection.html`，调研见 `draft/research/collection.md`）。
 *
 * 裁决（2026-12-25）：按候选 Collection 口径先实现（真实口径与响应结构待登录抓包校准）；
 * 顶栏「⋯」占位与草稿提示条「Collection / like 口径待登录抓包确认」均不落地正式界面；
 * 分段 插画/小说、插画两列图像优先网格 / 小说行式、加载更多、空态/错误回退（交 3.4 统一弹窗）、
 * 未登录整页登录引导、无底部导航与加载源按钮。
 */
@Composable
fun PixivCollectionScreen(
    state: PixivCollectionState,
    onOpenAlbum: (id: String, r18: Boolean, title: String) -> Unit,
    onOpenNovel: (id: String) -> Unit,
    onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    onPixivError: PixivErrorReporter? = null,
) {
    val scope = rememberCoroutineScope()

    fun loadFirst() {
        val token = state.nextEpoch()
        state.loadedSeq = state.openSeq
        state.loading = true
        state.loadingMore = false
        state.error = null
        state.loadMoreError = null
        state.loggedOut = false
        state.items = emptyList()
        state.total = 0
        state.offset = 0
        state.hasMore = false
        val kind = state.kind
        scope.launch {
            PixivSession.hydrateLocal()
            val loginState = PixivSession.refreshLogin()
            if (token != state.epoch()) return@launch
            if (loginState == null || !loginState.loggedIn || loginState.expired) {
                state.loading = false
                state.loggedOut = true
                return@launch
            }
            when (val result = ApiBridge.pixivCollectionBookmarks(kind, 0, COLLECTION_PAGE_SIZE)) {
                is ApiResult.Err -> {
                    if (token != state.epoch()) return@launch
                    state.loading = false
                    if (result.code == "auth_required") {
                        state.loggedOut = true
                    } else {
                        state.error = result.message.ifBlank { result.code }
                        onPixivError?.invoke(result) { loadFirst() }
                    }
                }

                is ApiResult.Ok -> {
                    if (token != state.epoch()) return@launch
                    state.loading = false
                    val page = result.value
                    state.items = page.items
                    state.total = page.total
                    state.offset = page.offset + page.items.size
                    state.hasMore = page.hasMore && page.items.isNotEmpty()
                }
            }
        }
    }

    fun loadMore() {
        if (state.loading || state.loadingMore || !state.hasMore) return
        val token = state.epoch()
        state.loadingMore = true
        state.loadMoreError = null
        val kind = state.kind
        val nextOffset = state.offset
        scope.launch {
            val result = ApiBridge.pixivCollectionBookmarks(kind, nextOffset, COLLECTION_PAGE_SIZE)
            if (token != state.epoch()) return@launch
            state.loadingMore = false
            when (result) {
                is ApiResult.Err -> {
                    if (result.code == "auth_required") {
                        state.loggedOut = true
                    } else {
                        state.loadMoreError = result.message.ifBlank { result.code }
                        onPixivError?.invoke(result) { loadMore() }
                    }
                }

                is ApiResult.Ok -> {
                    val page = result.value
                    state.total = page.total
                    state.hasMore = page.hasMore && page.items.isNotEmpty()
                    state.offset = page.offset + page.items.size
                    val seen = HashSet<String>()
                    state.items = (state.items + page.items).filter {
                        seen.add("${it.source}|${it.id}")
                    }
                }
            }
        }
    }

    fun selectKind(value: String) {
        if (value == state.kind) return
        state.kind = value
        loadFirst()
    }

    // 新一次进入（reset 递增 openSeq）自动加载首屏；从详情页返回不重复请求
    LaunchedEffect(state.openSeq) {
        if (state.loadedSeq == state.openSeq) return@LaunchedEffect
        loadFirst()
    }

    // 空闲预取：屏幕静止后往后预取最多 PREFETCH_MAX_PAGES 页（按 offset 推算页号；只预热缓存不改界面状态）
    val loadedPages = (state.offset / COLLECTION_PAGE_SIZE).coerceAtLeast(1)
    IdleListPrefetch(
        currentPage = loadedPages,
        totalPages = if (state.hasMore) loadedPages + PREFETCH_MAX_PAGES else loadedPages,
        ready = !state.loading && !state.loadingMore && state.loadMoreError == null &&
            !state.loggedOut && state.items.isNotEmpty(),
        fetchPage = { page ->
            val delta = page - loadedPages
            if (delta <= 0) {
                null
            } else {
                val nextOffset = state.offset + (delta - 1) * COLLECTION_PAGE_SIZE
                when (val result = ApiBridge.pixivCollectionBookmarks(state.kind, nextOffset, COLLECTION_PAGE_SIZE)) {
                    is ApiResult.Ok -> result.value.items
                    is ApiResult.Err -> null
                }
            }
        },
    )

    PixivCollectionContent(
        ui = PixivCollectionUiState(
            kind = state.kind,
            items = state.items,
            total = state.total,
            hasMore = state.hasMore,
            loading = state.loading,
            loadingMore = state.loadingMore,
            error = state.error,
            loadMoreError = state.loadMoreError,
            loggedOut = state.loggedOut,
        ),
        workStates = workStates,
        onSelectKind = ::selectKind,
        onRetry = { loadFirst() },
        onLoadMore = ::loadMore,
        onOpenAlbum = onOpenAlbum,
        onOpenNovel = onOpenNovel,
        onLogin = onOpenLogin,
        modifier = modifier,
    )
}

/** 收藏页无状态界面（供预览测试注入假数据直接出图）。 */
@Composable
fun PixivCollectionContent(
    ui: PixivCollectionUiState,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    onSelectKind: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    onLoadMore: () -> Unit = {},
    onOpenAlbum: (id: String, r18: Boolean, title: String) -> Unit = { _, _, _ -> },
    onOpenNovel: (id: String) -> Unit = {},
    onLogin: () -> Unit = {},
) {
    if (ui.loggedOut) {
        PixivLoggedOutGuide(
            title = stringResource(R.string.pixiv_collection_guest_title),
            desc = stringResource(R.string.pixiv_collection_guest_desc),
            actionLabel = stringResource(R.string.pixiv_user_login_action),
            onLogin = onLogin,
            modifier = modifier,
        )
        return
    }
    val isNovel = ui.kind == MediaKind.NOVEL
    val gridState = rememberLazyGridState()
    val tail = rememberLazyGridTail(gridState)
    AutoLoadMoreEffect(
        tail = tail,
        resetKey = listOf(
            ui.kind,
            ui.items.firstOrNull()?.let { "${it.source}|${it.id}" },
        ),
        lastItemKey = ui.items.lastOrNull()?.let { "${it.source}|${it.id}" },
        hasMore = ui.hasMore,
        loading = ui.loading,
        loadingMore = ui.loadingMore,
        hasError = ui.error != null || ui.loadMoreError != null,
        enabled = !ui.loggedOut,
        onLoadMore = onLoadMore,
    )
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier.fillMaxSize(),
        state = gridState,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
            PixivTwoTabSegment(selected = ui.kind, onSelect = onSelectKind)
        }
        when {
            ui.loading -> {
                if (isNovel) {
                    items(count = 4, key = { "skeleton_novel_$it" }) {
                        NovelRowSkeleton(modifier = Modifier.fillMaxWidth())
                    }
                } else {
                    items(count = 6, key = { "skeleton_illust_$it" }) {
                        WorkCardSkeleton(modifier = Modifier.fillMaxWidth())
                    }
                }
            }

            ui.error != null -> item(key = "error", span = { GridItemSpan(maxLineSpan) }) {
                PixivErrorBlock(
                    message = stringResource(R.string.pixiv_collection_load_failed, ui.error ?: ""),
                    onRetry = onRetry,
                )
            }

            ui.items.isEmpty() -> item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                PixivEmptyBlock(text = stringResource(R.string.pixiv_collection_empty))
            }

            isNovel -> {
                items(items = ui.items, key = { "${it.source}|${it.id}" }) { item ->
                    NovelRowCard(
                        item = item,
                        onClick = { onOpenNovel(item.id) },
                        modifier = Modifier.fillMaxWidth(),
                        status = workStates.badgeFor(item),
                    )
                }
                if (ui.loadingMore || ui.loadMoreError != null) {
                    item(key = "load_more", span = { GridItemSpan(maxLineSpan) }) {
                        PixivLoadMoreFooter(
                            loadingMore = ui.loadingMore,
                            hasMore = ui.hasMore,
                            errorText = ui.loadMoreError?.let {
                                stringResource(R.string.pixiv_collection_load_failed, it)
                            },
                            onLoadMore = onLoadMore,
                        )
                    }
                }
            }

            else -> {
                items(items = ui.items, key = { "${it.source}|${it.id}" }) { item ->
                    ImageFirstWorkCard(
                        item = item,
                        onClick = { onOpenAlbum(item.id, item.r18, item.name) },
                        status = workStates.badgeFor(item),
                    )
                }
                if (ui.loadingMore || ui.loadMoreError != null) {
                    item(key = "load_more", span = { GridItemSpan(maxLineSpan) }) {
                        PixivLoadMoreFooter(
                            loadingMore = ui.loadingMore,
                            hasMore = ui.hasMore,
                            errorText = ui.loadMoreError?.let {
                                stringResource(R.string.pixiv_collection_load_failed, it)
                            },
                            onLoadMore = onLoadMore,
                        )
                    }
                }
            }
        }
    }
}
