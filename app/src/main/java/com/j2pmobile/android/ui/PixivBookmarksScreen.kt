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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PixivBookmarkTag
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.components.ImageFirstWorkCard
import com.j2pmobile.android.ui.components.NovelRowCard
import com.j2pmobile.android.ui.components.NovelRowSkeleton
import com.j2pmobile.android.ui.components.WorkCardSkeleton
import kotlinx.coroutines.launch

/** 书签列表每页条数（与 Python 侧 `BOOKMARK_PAGE_SIZE` 一致）。 */
private const val BOOKMARK_PAGE_SIZE = 24

/**
 * 服务端书签页可变状态（由 [AppShell] 持有，切走再回来仍保留列表与筛选）。
 */
class PixivBookmarksState {
    var kind by mutableStateOf(MediaKind.ILLUST)
    var tag by mutableStateOf("")
    var order by mutableStateOf("latest")
    var bm by mutableStateOf("")

    var tags by mutableStateOf<List<PixivBookmarkTag>>(emptyList())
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

    /** 进入页面时重置为默认筛选（默认插画；顶部可在插画·漫画 / 小说间切换），触发一次全新加载。 */
    fun reset(kind: String = MediaKind.ILLUST) {
        loadEpoch += 1
        this.kind = kind
        tag = ""
        order = "latest"
        bm = ""
        tags = emptyList()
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

    /**
     * 进入页面（2026-12-27 #23 跨页复用）：同一入口且已有加载结果时直接复用，不重置也不重载；
     * 入口切换 / 上次失败 / 未加载 / 未登录时再走 [reset] 重新加载。
     */
    fun open(kind: String = MediaKind.ILLUST) {
        val reusable = this.kind == kind && loadedSeq == openSeq && error == null &&
            loadMoreError == null && !loggedOut && !loading && !loadingMore
        if (reusable) return
        reset(kind)
    }

    internal fun nextEpoch(): Int {
        loadEpoch += 1
        return loadEpoch
    }

    internal fun epoch(): Int = loadEpoch
}

/** 书签页展示快照（状态层组装后交给无状态层；预览测试直接构造假数据）。 */
data class PixivBookmarksUiState(
    val kind: String = MediaKind.ILLUST,
    val tag: String = "",
    val order: String = "latest",
    val bm: String = "",
    val tags: List<PixivBookmarkTag> = emptyList(),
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
 * Pixiv 服务端书签页（Task 3.7；第三轮按主人 2026-12-27 裁决重构筛选头部）。
 *
 * - 顶部「插画·漫画 / 小说」分段（收藏页，不再按入口锁定）；
 * - 筛选行最多两行：标签下拉（全部 + 书签标签 + 管理 ›）、排序单按钮切换最新/最早、
 *   收藏时间月份下拉（官方 `bm=YYYYMM`，不限 + 近 24 个月）；
 * - 下线「作品标签」筛选与 `work_tags` 请求（官方接口对当前账号 403）。
 */
@Composable
fun PixivBookmarksScreen(
    state: PixivBookmarksState,
    onOpenAlbum: (id: String, r18: Boolean, title: String) -> Unit,
    onOpenNovel: (id: String) -> Unit,
    onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    onBookmarksLoaded: () -> Unit = {},
    onPixivError: PixivErrorReporter? = null,
    /** Task 3.11.2：标签下拉底部「管理 ›」入口 → 独立标签管理页。 */
    onOpenTagManage: () -> Unit = {},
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
        val tag = state.tag
        val order = state.order
        val bm = state.bm
        scope.launch {
            PixivSession.hydrateLocal()
            val loginState = PixivSession.refreshLogin()
            if (token != state.epoch()) return@launch
            if (loginState == null || !loginState.loggedIn || loginState.expired) {
                state.loading = false
                state.loggedOut = true
                return@launch
            }
            // 书签标签（失败不阻塞列表；登录失效按未登录处理）
            when (val tagsResult = ApiBridge.pixivBookmarkTags(kind)) {
                is ApiResult.Ok -> if (token == state.epoch()) state.tags = tagsResult.value
                is ApiResult.Err -> if (tagsResult.code == "auth_required") {
                    if (token == state.epoch()) {
                        state.loading = false
                        state.loggedOut = true
                    }
                    return@launch
                }
            }
            when (val result = ApiBridge.pixivBookmarks(
                kind = kind,
                tag = tag,
                offset = 0,
                limit = BOOKMARK_PAGE_SIZE,
                order = order,
                bm = bm,
            )) {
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
                    onBookmarksLoaded()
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
        val tag = state.tag
        val order = state.order
        val bm = state.bm
        val nextOffset = state.offset
        scope.launch {
            val result = ApiBridge.pixivBookmarks(
                kind = kind,
                tag = tag,
                offset = nextOffset,
                limit = BOOKMARK_PAGE_SIZE,
                order = order,
                bm = bm,
            )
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
        state.tag = ""
        state.tags = emptyList()
        loadFirst()
    }

    fun selectTag(value: String) {
        if (value == state.tag) return
        state.tag = value
        loadFirst()
    }

    fun selectOrder(value: String) {
        if (value == state.order) return
        state.order = value
        loadFirst()
    }

    fun selectBm(value: String) {
        if (value == state.bm) return
        state.bm = value
        loadFirst()
    }

    // 新一次进入（reset 递增 openSeq）自动加载首屏；从详情页返回不重复请求
    LaunchedEffect(state.openSeq) {
        if (state.loadedSeq == state.openSeq) return@LaunchedEffect
        loadFirst()
    }

    // 空闲预取：屏幕静止后往后预取最多 PREFETCH_MAX_PAGES 页（按 offset 推算页号；只预热缓存不改界面状态）
    val loadedPages = (state.offset / BOOKMARK_PAGE_SIZE).coerceAtLeast(1)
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
                val nextOffset = state.offset + (delta - 1) * BOOKMARK_PAGE_SIZE
                when (
                    val result = ApiBridge.pixivBookmarks(
                        kind = state.kind,
                        tag = state.tag,
                        offset = nextOffset,
                        limit = BOOKMARK_PAGE_SIZE,
                        order = state.order,
                        bm = state.bm,
                    )
                ) {
                    is ApiResult.Ok -> result.value.items
                    is ApiResult.Err -> null
                }
            }
        },
    )

    PixivBookmarksContent(
        ui = PixivBookmarksUiState(
            kind = state.kind,
            tag = state.tag,
            order = state.order,
            bm = state.bm,
            tags = state.tags,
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
        showKindSegment = true,
        onSelectKind = ::selectKind,
        onSelectTag = ::selectTag,
        onSelectOrder = ::selectOrder,
        onSelectBm = ::selectBm,
        onRetry = { loadFirst() },
        onLoadMore = ::loadMore,
        onOpenAlbum = onOpenAlbum,
        onOpenNovel = onOpenNovel,
        onLogin = onOpenLogin,
        onOpenTagManage = onOpenTagManage,
        modifier = modifier,
    )
}

/** 书签页无状态界面（供预览测试注入假数据直接出图）。 */
@Composable
fun PixivBookmarksContent(
    ui: PixivBookmarksUiState,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    /** 是否显示插画/小说两段分段。 */
    showKindSegment: Boolean = true,
    onSelectKind: (String) -> Unit = {},
    onSelectTag: (String) -> Unit = {},
    onSelectOrder: (String) -> Unit = {},
    onSelectBm: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    onLoadMore: () -> Unit = {},
    onOpenAlbum: (id: String, r18: Boolean, title: String) -> Unit = { _, _, _ -> },
    onOpenNovel: (id: String) -> Unit = {},
    onLogin: () -> Unit = {},
    onOpenTagManage: () -> Unit = {},
) {
    val isNovel = ui.kind == MediaKind.NOVEL
    if (ui.loggedOut) {
        PixivLoggedOutGuide(
            title = stringResource(
                if (isNovel) R.string.pixiv_novel_bookmark_guest_title
                else R.string.pixiv_bookmark_guest_title
            ),
            desc = stringResource(
                if (isNovel) R.string.pixiv_novel_bookmark_guest_desc
                else R.string.pixiv_bookmark_guest_desc
            ),
            actionLabel = stringResource(R.string.pixiv_user_login_action),
            onLogin = onLogin,
            modifier = modifier,
        )
        return
    }
    val loadFailedRes = if (isNovel) {
        R.string.pixiv_novel_bookmark_load_failed
    } else {
        R.string.pixiv_bookmark_load_failed
    }
    val filterActive = ui.tag.isNotBlank() || ui.bm.isNotBlank()
    val gridState = rememberLazyGridState()
    val tail = rememberLazyGridTail(gridState)
    AutoLoadMoreEffect(
        tail = tail,
        resetKey = listOf(
            ui.kind,
            ui.tag,
            ui.order,
            ui.bm,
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
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (showKindSegment) {
                    PixivTwoTabSegment(
                        selected = ui.kind,
                        onSelect = onSelectKind,
                        illustLabelRes = R.string.pixiv_search_filter_illust_manga,
                    )
                }
                BookmarkFilterRow(
                    tags = ui.tags,
                    selectedTag = ui.tag,
                    order = ui.order,
                    bm = ui.bm,
                    onSelectTag = onSelectTag,
                    onToggleOrder = {
                        onSelectOrder(if (ui.order == "latest") "oldest" else "latest")
                    },
                    onSelectBm = onSelectBm,
                    onOpenManage = onOpenTagManage,
                )
            }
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
                    message = stringResource(loadFailedRes, ui.error ?: ""),
                    onRetry = onRetry,
                )
            }

            ui.items.isEmpty() -> item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                PixivEmptyBlock(
                    text = stringResource(
                        when {
                            isNovel && filterActive -> R.string.pixiv_novel_bookmark_empty_filtered
                            isNovel -> R.string.pixiv_novel_bookmark_empty
                            filterActive -> R.string.pixiv_bookmark_empty_filtered
                            else -> R.string.pixiv_bookmark_empty
                        }
                    )
                )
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
                                stringResource(loadFailedRes, it)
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
                                stringResource(loadFailedRes, it)
                            },
                            onLoadMore = onLoadMore,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PixivLoggedOutGuide(
    title: String,
    desc: String,
    actionLabel: String,
    onLogin: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize().padding(horizontal = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFE8F4FF)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_person),
                    contentDescription = null,
                    tint = Color(0xFF007FD4),
                    modifier = Modifier.size(32.dp),
                )
            }
            Text(
                text = title,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.Center,
            )
            Text(
                text = desc,
                fontSize = 12.sp,
                lineHeight = 19.sp,
                color = Color(0xFF8A94A6),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(2.dp))
            Button(
                onClick = onLogin,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth().height(44.dp),
            ) {
                Text(
                    text = actionLabel,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
    }
}

/** 插画 / 小说两段分段控件（外观与探索页分段一致，只两项；书签页/收藏页/新作页共用）。 */
@Composable
internal fun PixivTwoTabSegment(
    selected: String,
    onSelect: (String) -> Unit,
    @androidx.annotation.StringRes illustLabelRes: Int = R.string.pixiv_seg_illust,
) {
    val tabs = listOf(
        MediaKind.ILLUST to stringResource(illustLabelRes),
        MediaKind.NOVEL to stringResource(R.string.pixiv_seg_novel),
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        tonalElevation = 0.dp,
    ) {
        Row(Modifier.padding(3.dp)) {
            tabs.forEach { (value, label) ->
                val active = value == selected
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { onSelect(value) },
                    shape = RoundedCornerShape(9.dp),
                    color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                    tonalElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** 筛选行：标签下拉 + 排序切换单按钮 + 收藏时间月份下拉（与前两行布局兼容，不新开第三行）。 */
@Composable
private fun BookmarkFilterRow(
    tags: List<PixivBookmarkTag>,
    selectedTag: String,
    order: String,
    bm: String,
    onSelectTag: (String) -> Unit,
    onToggleOrder: () -> Unit,
    onSelectBm: (String) -> Unit,
    onOpenManage: () -> Unit,
) {
    var tagOpen by remember { mutableStateOf(false) }
    var monthOpen by remember { mutableStateOf(false) }
    val months = remember { recentBookmarkMonths() }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.weight(1f)) {
            BookmarkFilterButton(
                text = selectedTag.ifBlank {
                    stringResource(R.string.pixiv_bookmark_filter_tag_all)
                },
                active = selectedTag.isNotBlank(),
                onClick = { tagOpen = true },
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(expanded = tagOpen, onDismissRequest = { tagOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.pixiv_bookmark_filter_tag_all)) },
                    onClick = {
                        tagOpen = false
                        onSelectTag("")
                    },
                )
                tags.forEach { tag ->
                    DropdownMenuItem(
                        text = {
                            Text(
                                text = if (tag.count > 0) "${tag.tag} (${tag.count})" else tag.tag,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        onClick = {
                            tagOpen = false
                            onSelectTag(tag.tag)
                        },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.pixiv_bookmark_tag_manage)) },
                    onClick = {
                        tagOpen = false
                        onOpenManage()
                    },
                )
            }
        }
        BookmarkFilterButton(
            text = stringResource(
                if (order == "oldest") R.string.pixiv_bookmark_sort_oldest
                else R.string.pixiv_bookmark_sort_latest
            ),
            active = false,
            onClick = onToggleOrder,
            modifier = Modifier.width(72.dp),
        )
        Box(modifier = Modifier.weight(1f)) {
            BookmarkFilterButton(
                text = if (bm.isBlank()) {
                    stringResource(R.string.pixiv_bookmark_time_any)
                } else {
                    bookmarkMonthLabel(bm)
                },
                active = bm.isNotBlank(),
                onClick = { monthOpen = true },
                modifier = Modifier.fillMaxWidth(),
            )
            DropdownMenu(expanded = monthOpen, onDismissRequest = { monthOpen = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.pixiv_bookmark_time_any)) },
                    onClick = {
                        monthOpen = false
                        onSelectBm("")
                    },
                )
                months.forEach { value ->
                    DropdownMenuItem(
                        text = { Text(bookmarkMonthLabel(value)) },
                        onClick = {
                            monthOpen = false
                            onSelectBm(value)
                        },
                    )
                }
            }
        }
    }
}

/** 下拉筛选按钮（选中主色高亮、未选白底描边）。 */
@Composable
private fun BookmarkFilterButton(
    text: String,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (active) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        border = BorderStroke(
            1.dp,
            if (active) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 7.dp, bottom = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(R.drawable.ic_arrow_drop_down),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** 本地生成近 [count] 个月的 `YYYYMM` 列表（按给定月份倒序，默认当前月）。 */
internal fun recentBookmarkMonths(
    count: Int = 24,
    now: java.util.Calendar = java.util.Calendar.getInstance(),
): List<String> {
    val cal = now.clone() as java.util.Calendar
    cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
    val out = ArrayList<String>(count)
    repeat(count) {
        out.add(
            String.format(
                java.util.Locale.US,
                "%04d%02d",
                cal.get(java.util.Calendar.YEAR),
                cal.get(java.util.Calendar.MONTH) + 1,
            )
        )
        cal.add(java.util.Calendar.MONTH, -1)
    }
    return out
}

/** `YYYYMM` → 本地化月份文案（如 2026年9月）。 */
@Composable
private fun bookmarkMonthLabel(bm: String): String {
    val year = bm.take(4).toIntOrNull()
    val month = bm.drop(4).take(2).toIntOrNull()
    if (year == null || month == null) return bm
    return stringResource(R.string.pixiv_bookmark_month_item, year, month)
}

@Composable
internal fun PixivErrorBlock(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 36.dp, horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        OutlinedButton(onClick = onRetry) {
            Text(stringResource(R.string.btn_retry))
        }
    }
}

@Composable
internal fun PixivEmptyBlock(text: String) {
    Box(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = Color(0xFF8A94A6),
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun PixivLoadMoreFooter(
    loadingMore: Boolean,
    hasMore: Boolean,
    errorText: String?,
    onLoadMore: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (errorText != null) {
            Text(
                text = errorText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        if (loadingMore) {
            OutlinedButton(onClick = {}, enabled = false) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.pixiv_search_loading_more), maxLines = 1)
            }
        } else if (errorText != null && hasMore) {
            OutlinedButton(onClick = onLoadMore) {
                Text(stringResource(R.string.btn_retry), maxLines = 1)
            }
        }
    }
}
