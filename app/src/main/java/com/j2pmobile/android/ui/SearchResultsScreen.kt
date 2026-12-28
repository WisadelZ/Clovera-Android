@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.ExplorePageData
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PixivSearchTagsData
import com.j2pmobile.android.PixivUserCard
import com.j2pmobile.android.PixivUserSearchData
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.EmptySection
import com.j2pmobile.android.ui.components.ImageFirstWorkCard
import com.j2pmobile.android.ui.components.NovelRowCard
import com.j2pmobile.android.ui.components.NovelRowSkeleton
import com.j2pmobile.android.ui.components.SkeletonBox
import com.j2pmobile.android.ui.components.TagCollectDialog
import com.j2pmobile.android.ui.components.WorkCardSkeleton
import com.j2pmobile.android.ui.components.coverTargetPx
import kotlinx.coroutines.launch

/** 搜索结果「用户」tab 的内部类别值（不并入 MediaKind，避免影响作品收藏/下载逻辑）。 */
internal const val PIXIV_SEARCH_CATEGORY_USERS = "users"

/**
 * Pixiv 分类搜索结果状态（由 AppShell 持有）。
 *
 * 「插画」tab 走 artworks 接口后在客户端只保留插画（排除混入的漫画）；漫画 / 小说分别
 * 走 manga / novels 接口。分页 18 条/页，加载更多按页追加，源侧上限提示由后端
 * `capped/accessible_total` 驱动。
 */
class PixivSearchResultsState(
    val searchLoader: suspend (String, String, Int, String, String, String) -> ApiResult<ExplorePageData> =
        { keyword, category, page, sort, time, mode ->
            ApiBridge.pixivSearch(keyword, category, page, sort, time, mode)
        },
    val tagLoader: suspend (String) -> ApiResult<PixivSearchTagsData> =
        { tag -> ApiBridge.pixivSearchTags(tag) },
    val userSearchLoader: suspend (String, Int) -> ApiResult<PixivUserSearchData> =
        { nick, page -> ApiBridge.pixivSearchUsers(nick, page) },
) {
    var keyword by mutableStateOf("")
    var category by mutableStateOf(MediaKind.ILLUST)
    var sort by mutableStateOf("latest")
    var time by mutableStateOf("all")
    var mode by mutableStateOf("tag")
    var fromTag by mutableStateOf(false)

    var items by mutableStateOf<List<AlbumItem>>(emptyList())
    var users by mutableStateOf<List<PixivUserCard>>(emptyList())
    var usersPage by mutableIntStateOf(1)
    var usersHasMore by mutableStateOf(false)
    var total by mutableStateOf(0)
    var capped by mutableStateOf(false)
    var accessibleTotal by mutableStateOf<Int?>(null)
    var uiPage by mutableStateOf(1)
    var hasMore by mutableStateOf(false)

    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loadMoreError by mutableStateOf<String?>(null)

    var tagHeader by mutableStateOf<PixivSearchTagsData?>(null)
    var tagHeaderLoading by mutableStateOf(false)

    var openSeq by mutableStateOf(0)
        private set
    var loadedSeq by mutableStateOf(-1)

    private var loadEpoch = 0

    fun open(
        keywordValue: String,
        categoryValue: String = MediaKind.ILLUST,
        fromTagValue: Boolean = false,
    ) {
        loadEpoch += 1
        keyword = keywordValue.trim()
        category = if (categoryValue in MediaKind.all || categoryValue == PIXIV_SEARCH_CATEGORY_USERS) {
            categoryValue
        } else {
            MediaKind.ILLUST
        }
        fromTag = fromTagValue
        sort = "latest"
        time = "all"
        mode = "tag"
        items = emptyList()
        users = emptyList()
        usersPage = 1
        usersHasMore = false
        total = 0
        capped = false
        accessibleTotal = null
        uiPage = 1
        hasMore = false
        loading = false
        loadingMore = false
        error = null
        loadMoreError = null
        tagHeader = null
        tagHeaderLoading = false
        loadedSeq = -1
        openSeq += 1
    }

    /** 清运行期缓存时作废当前结果。 */
    fun reset() {
        open("")
    }

    internal fun nextEpoch(): Int {
        loadEpoch += 1
        return loadEpoch
    }

    internal fun epoch(): Int = loadEpoch
}

/**
 * Pixiv 分类搜索结果页：只读搜索框（清空返回落地页）+ 插画/漫画/小说 tab + 排序/筛选 +
 * 标签页头（从标签进入时）+ 600/300 条上限提示 + 图像优先网格/小说行卡 + 加载更多。
 */
@Composable
fun SearchResultsScreen(
    state: PixivSearchResultsState,
    onOpenAlbum: (String) -> Unit,
    /** 小说结果点击：进入小说详情页（缺省回落 [onOpenAlbum] 兼容旧调用）。 */
    onOpenNovel: (String) -> Unit = onOpenAlbum,
    onClear: () -> Unit,
    onSwitchTag: (String) -> Unit,
    /** Task 2.13 画师页落地后接通作者点击；当前按主人裁决不渲染可点作者入口。 */
    onOpenArtist: (String, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    onToggleHideDownloaded: () -> Unit = {},
    onPixivError: PixivErrorReporter? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    // Task 2.18：标签页头相关标签长按收藏（点击仍原地切换标签搜索）
    var collectTag by remember { mutableStateOf<String?>(null) }
    // 用户（画师）卡片关注状态：已关注再点先确认取关，再调官方接口
    var followBusy by remember { mutableStateOf<String?>(null) }
    var confirmUnfollow by remember { mutableStateOf<PixivUserCard?>(null) }

    fun performUserFollow(user: PixivUserCard, follow: Boolean) {
        if (user.userId.isBlank() || followBusy != null) return
        val previous = user.followed
        followBusy = user.userId
        state.users = state.users.map {
            if (it.userId == user.userId) it.copy(followed = follow) else it
        }
        scope.launch {
            val result = if (follow) {
                ApiBridge.pixivFollow(user.userId)
            } else {
                ApiBridge.pixivUnfollow(user.userId)
            }
            followBusy = null
            when (result) {
                is ApiResult.Ok -> Unit
                is ApiResult.Err -> {
                    state.users = state.users.map {
                        if (it.userId == user.userId) it.copy(followed = previous) else it
                    }
                    if (isPixivDialogError(result) && onPixivError != null) {
                        onPixivError.invoke(result) { performUserFollow(user, follow) }
                    } else {
                        Toast.makeText(
                            context,
                            context.getString(
                                R.string.pixiv_follow_failed,
                                result.message.ifBlank { result.code },
                            ),
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        }
    }

    fun loadTagHeader() {
        if (!state.fromTag || state.tagHeader != null || state.tagHeaderLoading) return
        val seq = state.openSeq
        val word = state.keyword
        state.tagHeaderLoading = true
        scope.launch {
            val result = state.tagLoader(word)
            if (state.openSeq != seq) return@launch
            state.tagHeaderLoading = false
            if (result is ApiResult.Ok) state.tagHeader = result.value
        }
    }

    fun loadFirst() {
        val word = state.keyword.trim()
        if (word.isEmpty()) {
            state.loading = false
            return
        }
        val token = state.nextEpoch()
        state.loadedSeq = state.openSeq
        state.loading = true
        state.loadingMore = false
        state.error = null
        state.loadMoreError = null
        state.items = emptyList()
        state.uiPage = 1
        state.total = 0
        state.hasMore = false
        state.capped = false
        state.accessibleTotal = null
        state.users = emptyList()
        state.usersPage = 1
        state.usersHasMore = false
        if (state.category == PIXIV_SEARCH_CATEGORY_USERS) {
            state.tagHeader = null
            state.tagHeaderLoading = false
            scope.launch {
                val result = state.userSearchLoader(word, 1)
                if (token != state.epoch()) return@launch
                state.loading = false
                when (result) {
                    is ApiResult.Err -> {
                        state.error = result.message
                        onPixivError?.invoke(result) { loadFirst() }
                    }
                    is ApiResult.Ok -> {
                        state.users = result.value.users
                        state.usersPage = result.value.page
                        state.usersHasMore = result.value.hasMore
                    }
                }
            }
            return
        }
        if (state.fromTag) {
            loadTagHeader()
        } else {
            state.tagHeader = null
            state.tagHeaderLoading = false
        }
        val category = state.category
        scope.launch {
            val result = state.searchLoader(
                word,
                apiCategory(category),
                1,
                state.sort,
                state.time,
                state.mode,
            )
            if (token != state.epoch()) return@launch
            state.loading = false
            when (result) {
                is ApiResult.Err -> {
                    state.error = result.message
                    onPixivError?.invoke(result) { loadFirst() }
                }
                is ApiResult.Ok -> {
                    val page = result.value
                    state.total = page.total
                    state.capped = page.capped
                    state.accessibleTotal = page.accessibleTotal
                    state.uiPage = page.uiPage
                    state.hasMore = page.hasMore
                    state.items = filterCategory(category, page.items)
                }
            }
        }
    }

    fun loadMore() {
        if (state.loading || state.loadingMore) return
        if (state.category == PIXIV_SEARCH_CATEGORY_USERS) {
            if (!state.usersHasMore) return
            val token = state.epoch()
            val nextPage = state.usersPage + 1
            state.loadingMore = true
            state.loadMoreError = null
            scope.launch {
                val result = state.userSearchLoader(state.keyword, nextPage)
                if (token != state.epoch()) return@launch
                state.loadingMore = false
                when (result) {
                    is ApiResult.Err -> {
                        state.loadMoreError = result.message
                        onPixivError?.invoke(result) { loadMore() }
                    }
                    is ApiResult.Ok -> {
                        state.users = (state.users + result.value.users).distinctBy { it.userId }
                        state.usersPage = result.value.page
                        state.usersHasMore = result.value.hasMore
                    }
                }
            }
            return
        }
        if (!state.hasMore) return
        val token = state.epoch()
        val category = state.category
        val nextPage = state.uiPage + 1
        state.loadingMore = true
        state.loadMoreError = null
        scope.launch {
            val result = state.searchLoader(
                state.keyword,
                apiCategory(category),
                nextPage,
                state.sort,
                state.time,
                state.mode,
            )
            if (token != state.epoch()) return@launch
            state.loadingMore = false
            when (result) {
                is ApiResult.Err -> {
                    state.loadMoreError = result.message
                    onPixivError?.invoke(result) { loadMore() }
                }
                is ApiResult.Ok -> {
                    val page = result.value
                    state.total = page.total
                    state.capped = page.capped
                    state.accessibleTotal = page.accessibleTotal
                    state.uiPage = page.uiPage
                    state.hasMore = page.hasMore
                    val appended = state.items + filterCategory(category, page.items)
                    state.items = appended.distinctBy { "${it.source}|${it.id}" }
                }
            }
        }
    }

    fun reloadFirst() {
        loadFirst()
    }

    fun selectTab(value: String) {
        if (value == state.category) return
        state.category = value
        loadFirst()
    }

    fun changeSort(value: String) {
        if (state.sort == value) return
        state.sort = value
        loadFirst()
    }

    fun changeMode(value: String) {
        if (state.mode == value) return
        state.mode = value
        loadFirst()
    }

    fun changeTime(value: String) {
        if (state.time == value) return
        state.time = value
        loadFirst()
    }

    // 新一次搜索（openSeq 变化）自动加载第一页；切走再回来（已加载/已有数据）不重复请求
    LaunchedEffect(state.openSeq) {
        if (state.loadedSeq == state.openSeq) return@LaunchedEffect
        if (state.items.isNotEmpty() || state.loading || state.error != null) return@LaunchedEffect
        loadFirst()
    }

    // 开启「隐藏已下载」或「Pixiv SFW」后过滤当前已加载条目；可见不足 6 条且还有更多时自动补页（最多连补 3 页）
    val sfwOn = LocalSfw.current.enabled
    val filterActive = hideDownloaded || sfwOn
    val visibleItems = workStates.filterVisible(state.items, hideDownloaded, sfwOn)
    var autoFillCount by remember(
        state.openSeq, state.category, state.sort, state.time, state.mode, hideDownloaded, sfwOn
    ) { mutableIntStateOf(0) }
    LaunchedEffect(
        hideDownloaded, sfwOn, state.openSeq, state.category, state.items,
        state.hasMore, state.loading, state.loadingMore, state.loadMoreError,
    ) {
        if (!filterActive) return@LaunchedEffect
        if (state.category == PIXIV_SEARCH_CATEGORY_USERS) return@LaunchedEffect
        if (state.loading || state.loadingMore || !state.hasMore) return@LaunchedEffect
        if (state.loadMoreError != null) return@LaunchedEffect
        if (visibleItems.size < 6 && autoFillCount < 3) {
            autoFillCount++
            loadMore()
        }
    }

    // 空闲预取：屏幕静止后往后预取最多 PREFETCH_MAX_PAGES 页（列表数据 + 封面）
    IdleListPrefetch(
        currentPage = state.uiPage,
        totalPages = if (state.hasMore) state.uiPage + PREFETCH_MAX_PAGES else state.uiPage,
        ready = state.category != PIXIV_SEARCH_CATEGORY_USERS &&
            !state.loading && !state.loadingMore && state.loadMoreError == null &&
            state.items.isNotEmpty(),
        fetchPage = { page ->
            when (
                val result = state.searchLoader(
                    state.keyword,
                    apiCategory(state.category),
                    page,
                    state.sort,
                    state.time,
                    state.mode,
                )
            ) {
                is ApiResult.Ok -> result.value.items
                is ApiResult.Err -> null
            }
        },
    )

    Column(modifier = modifier.fillMaxSize()) {
        PixivSearchInputBar(
            value = state.keyword,
            placeholder = stringResource(R.string.pixiv_search_hint),
            readOnly = true,
            onValueChange = {},
            onSearch = {},
            onClear = onClear,
            showSearchButton = false,
        )
        PixivCategorySegment(
            selected = state.category,
            onSelect = ::selectTab,
            showUserTab = true,
        )
        if (state.category != PIXIV_SEARCH_CATEGORY_USERS) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SortToggle(sort = state.sort, onSelect = ::changeSort)
                Spacer(Modifier.weight(1f))
                FilterMenu(
                    mode = state.mode,
                    time = state.time,
                    onSelectMode = ::changeMode,
                    onSelectTime = ::changeTime,
                    hideDownloaded = hideDownloaded,
                    onToggleHideDownloaded = onToggleHideDownloaded,
                )
            }
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when {
                state.loading -> if (state.category == PIXIV_SEARCH_CATEGORY_USERS) {
                    UsersSkeleton()
                } else {
                    ResultsSkeleton(isNovel = state.category == MediaKind.NOVEL)
                }
                state.error != null -> Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    SearchErrorBlock(
                        text = stringResource(R.string.explore_search_failed, state.error ?: ""),
                        onRetry = ::reloadFirst,
                    )
                }

                state.category == PIXIV_SEARCH_CATEGORY_USERS -> UserResults(
                    state = state,
                    sfwOn = sfwOn,
                    workStates = workStates,
                    followBusyUid = followBusy,
                    onFollowClick = { user ->
                        if (user.followed) confirmUnfollow = user else performUserFollow(user, true)
                    },
                    onOpenArtist = onOpenArtist,
                    onLoadMore = ::loadMore,
                )

                state.category == MediaKind.NOVEL -> NovelResults(
                    state = state,
                    items = visibleItems,
                    workStates = workStates,
                    onOpenAlbum = onOpenNovel,
                    onSwitchTag = onSwitchTag,
                    onLoadMore = ::loadMore,
                    onCollectTag = { collectTag = it },
                )

                else -> IllustResults(
                    state = state,
                    items = visibleItems,
                    workStates = workStates,
                    onOpenAlbum = onOpenAlbum,
                    onSwitchTag = onSwitchTag,
                    onLoadMore = ::loadMore,
                    onCollectTag = { collectTag = it },
                )
            }
        }
    }
    collectTag?.let { tag ->
        TagCollectDialog(tagName = tag, source = "pixiv", onDismiss = { collectTag = null })
    }
    confirmUnfollow?.let { user ->
        AlertDialog(
            onDismissRequest = { confirmUnfollow = null },
            title = { Text(stringResource(R.string.pixiv_unfollow_title)) },
            text = { Text(stringResource(R.string.pixiv_unfollow_message, user.name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnfollow = null
                    performUserFollow(user, false)
                }) {
                    Text(stringResource(R.string.pixiv_unfollow_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnfollow = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

private fun apiCategory(category: String): String = when (category) {
    MediaKind.MANGA -> "manga"
    MediaKind.NOVEL -> "novels"
    PIXIV_SEARCH_CATEGORY_USERS -> PIXIV_SEARCH_CATEGORY_USERS
    else -> "artworks"
}

/** 「插画」tab 客户端过滤掉 artworks 混合结果里的漫画 / 小说。 */
private fun filterCategory(category: String, items: List<AlbumItem>): List<AlbumItem> {
    if (category != MediaKind.ILLUST) return items
    return items.filter { it.kind != MediaKind.MANGA && it.kind != MediaKind.NOVEL }
}

@Composable
private fun IllustResults(
    state: PixivSearchResultsState,
    items: List<AlbumItem>,
    workStates: LocalWorkStatesData,
    onOpenAlbum: (String) -> Unit,
    onSwitchTag: (String) -> Unit,
    onLoadMore: () -> Unit,
    onCollectTag: (String) -> Unit = {},
) {
    val gridState = rememberLazyGridState()
    val tail = rememberLazyGridTail(gridState)
    AutoLoadMoreEffect(
        tail = tail,
        resetKey = listOf(state.openSeq, state.category, state.sort, state.time, state.mode),
        lastItemKey = items.lastOrNull()?.let { "${it.source}|${it.id}" },
        hasMore = state.hasMore,
        loading = state.loading,
        loadingMore = state.loadingMore,
        hasError = state.error != null || state.loadMoreError != null,
        enabled = state.loadedSeq == state.openSeq,
        onLoadMore = onLoadMore,
    )
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        state = gridState,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (state.fromTag && (state.tagHeader != null || state.tagHeaderLoading)) {
            item(key = "tag_header", span = { GridItemSpan(maxLineSpan) }) {
                ResultsTagHeader(
                    state = state,
                    onSwitchTag = onSwitchTag,
                    onCollectTag = onCollectTag,
                )
            }
        }
        if (state.capped) {
            item(key = "cap_notice", span = { GridItemSpan(maxLineSpan) }) {
                CapNotice(state = state)
            }
        }
        if (items.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                EmptySection(stringResource(R.string.pixiv_search_empty))
            }
        }
        items(
            count = items.size,
            key = { index -> "${items[index].source}|${items[index].id}" },
        ) { index ->
            val item = items[index]
            ImageFirstWorkCard(
                item = item,
                onClick = { onOpenAlbum(item.id) },
                status = workStates.badgeFor(item),
            )
        }
        if (state.loadingMore || state.loadMoreError != null) {
            item(key = "load_more", span = { GridItemSpan(maxLineSpan) }) {
                LoadMoreFooter(state = state, onLoadMore = onLoadMore)
            }
        }
    }
}

@Composable
private fun NovelResults(
    state: PixivSearchResultsState,
    items: List<AlbumItem>,
    workStates: LocalWorkStatesData,
    onOpenAlbum: (String) -> Unit,
    onSwitchTag: (String) -> Unit,
    onLoadMore: () -> Unit,
    onCollectTag: (String) -> Unit = {},
) {
    val listState = rememberLazyListState()
    val tail = rememberLazyListTail(listState)
    AutoLoadMoreEffect(
        tail = tail,
        resetKey = listOf(state.openSeq, state.category, state.sort, state.time, state.mode),
        lastItemKey = items.lastOrNull()?.let { "${it.source}|${it.id}" },
        hasMore = state.hasMore,
        loading = state.loading,
        loadingMore = state.loadingMore,
        hasError = state.error != null || state.loadMoreError != null,
        enabled = state.loadedSeq == state.openSeq,
        onLoadMore = onLoadMore,
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.fromTag && (state.tagHeader != null || state.tagHeaderLoading)) {
            item(key = "tag_header") {
                ResultsTagHeader(
                    state = state,
                    onSwitchTag = onSwitchTag,
                    onCollectTag = onCollectTag,
                )
            }
        }
        if (state.capped) {
            item(key = "cap_notice") {
                CapNotice(state = state)
            }
        }
        if (items.isEmpty()) {
            item(key = "empty") {
                EmptySection(stringResource(R.string.pixiv_search_empty))
            }
        }
        items(items, key = { "${it.source}|${it.id}" }) { item ->
            NovelRowCard(
                item = item,
                onClick = { onOpenAlbum(item.id) },
                status = workStates.badgeFor(item),
            )
        }
        if (state.loadingMore || state.loadMoreError != null) {
            item(key = "load_more") {
                LoadMoreFooter(state = state, onLoadMore = onLoadMore)
            }
        }
    }
}

@Composable
private fun ResultsTagHeader(
    state: PixivSearchResultsState,
    onSwitchTag: (String) -> Unit,
    modifier: Modifier = Modifier,
    onCollectTag: (String) -> Unit = {},
) {
    if (!state.tagHeaderLoading && state.tagHeader == null) return
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val header = state.tagHeader
            Text(
                text = "#${header?.tag?.ifBlank { state.keyword } ?: state.keyword}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (state.tagHeaderLoading && header == null) {
                SkeletonBox(Modifier.fillMaxWidth().height(14.dp))
                SkeletonBox(Modifier.fillMaxWidth(0.7f).height(14.dp))
            } else {
                val abstract = header?.pixpedia?.abstract.orEmpty().trim()
                if (abstract.isNotEmpty()) {
                    Text(
                        text = abstract,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                val related = tagHeaderRelatedTags(state.keyword, header)
                if (related.isNotEmpty()) {
                    Text(
                        text = stringResource(R.string.pixiv_search_related_tags),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SearchTagChips(
                        tags = related,
                        onClick = onSwitchTag,
                        onLongClick = onCollectTag,
                    )
                }
            }
        }
    }
}

private fun tagHeaderRelatedTags(keyword: String, header: PixivSearchTagsData?): List<String> {
    if (header == null) return emptyList()
    val out = mutableListOf<String>()
    header.breadcrumbs.successor.forEach { out.add(it.name) }
    header.breadcrumbs.current.forEach { out.add(it.name) }
    header.pixpedia?.childrenTags?.forEach { out.add(it) }
    header.pixpedia?.siblingsTags?.forEach { out.add(it) }
    return out
        .map { it.trim() }
        .filter { it.isNotEmpty() && it != keyword }
        .distinct()
        .take(12)
}

@Composable
private fun CapNotice(state: PixivSearchResultsState) {
    val limit = state.accessibleTotal ?: if (state.category == MediaKind.NOVEL) 300 else 600
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        tonalElevation = 0.dp,
    ) {
        Text(
            text = stringResource(R.string.pixiv_search_cap_notice, limit),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun LoadMoreFooter(
    state: PixivSearchResultsState,
    onLoadMore: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (state.loadMoreError != null) {
            Text(
                text = stringResource(R.string.explore_search_failed, state.loadMoreError ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        if (state.loadingMore) {
            OutlinedButton(onClick = {}, enabled = false) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.pixiv_search_loading_more), maxLines = 1)
            }
        } else if (state.loadMoreError != null && state.hasMore) {
            OutlinedButton(onClick = onLoadMore) {
                Text(stringResource(R.string.btn_retry), maxLines = 1)
            }
        }
    }
}

@Composable
private fun SortToggle(
    sort: String,
    onSelect: (String) -> Unit,
) {
    val options = listOf(
        "latest" to R.string.pixiv_search_sort_latest,
        "popular" to R.string.pixiv_search_sort_popular,
    )
    Surface(
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        tonalElevation = 0.dp,
    ) {
        Row(Modifier.padding(2.dp)) {
            options.forEach { (key, labelRes) ->
                val active = sort == key
                Surface(
                    onClick = { onSelect(key) },
                    shape = RoundedCornerShape(8.dp),
                    color = if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                    contentColor = if (active) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    tonalElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FilterMenu(
    mode: String,
    time: String,
    onSelectMode: (String) -> Unit,
    onSelectTime: (String) -> Unit,
    hideDownloaded: Boolean,
    onToggleHideDownloaded: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Surface(
            onClick = { expanded = true },
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
            tonalElevation = 0.dp,
        ) {
            Text(
                text = stringResource(R.string.pixiv_search_filter),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                maxLines = 1,
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            Text(
                text = stringResource(R.string.pixiv_search_filter_mode),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
            listOf(
                "tag" to R.string.pixiv_search_mode_tag,
                "title" to R.string.pixiv_search_mode_title,
            ).forEach { (key, labelRes) ->
                FilterMenuItem(
                    label = stringResource(labelRes),
                    selected = mode == key,
                    onClick = {
                        expanded = false
                        onSelectMode(key)
                    },
                )
            }
            HorizontalDivider()
            Text(
                text = stringResource(R.string.pixiv_search_filter_time),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
            listOf(
                "all" to R.string.pixiv_search_time_all,
                "day" to R.string.pixiv_search_time_day,
                "week" to R.string.pixiv_search_time_week,
                "month" to R.string.pixiv_search_time_month,
            ).forEach { (key, labelRes) ->
                FilterMenuItem(
                    label = stringResource(labelRes),
                    selected = time == key,
                    onClick = {
                        expanded = false
                        onSelectTime(key)
                    },
                )
            }
            HorizontalDivider()
            Text(
                text = stringResource(R.string.filter_group_display),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            )
            FilterMenuItem(
                label = stringResource(R.string.filter_hide_downloaded),
                selected = hideDownloaded,
                onClick = {
                    expanded = false
                    onToggleHideDownloaded()
                },
            )
        }
    }
}

@Composable
private fun FilterMenuItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
        },
        onClick = onClick,
        trailingIcon = {
            if (selected) {
                Text(
                    text = "✓",
                    color = MaterialTheme.colorScheme.primary,
                    style = MaterialTheme.typography.labelLarge,
                )
            }
        },
    )
}

@Composable
private fun ResultsSkeleton(isNovel: Boolean) {
    if (isNovel) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(4) { NovelRowSkeleton() }
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(count = 6) { WorkCardSkeleton() }
        }
    }
}

/** 「用户」tab 结果：画师卡片（头像 / 昵称 / 关注按钮 / 代表作缩略图），整卡进画师页。 */
@Composable
private fun UserResults(
    state: PixivSearchResultsState,
    sfwOn: Boolean,
    workStates: LocalWorkStatesData,
    followBusyUid: String?,
    onFollowClick: (PixivUserCard) -> Unit,
    onOpenArtist: (String, String) -> Unit,
    onLoadMore: () -> Unit,
) {
    val listState = rememberLazyListState()
    val tail = rememberLazyListTail(listState)
    AutoLoadMoreEffect(
        tail = tail,
        resetKey = listOf(state.openSeq, state.category, state.keyword),
        lastItemKey = state.users.lastOrNull()?.userId,
        hasMore = state.usersHasMore,
        loading = state.loading,
        loadingMore = state.loadingMore,
        hasError = state.error != null || state.loadMoreError != null,
        enabled = state.loadedSeq == state.openSeq,
        onLoadMore = onLoadMore,
    )
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (state.users.isEmpty()) {
            item(key = "empty") {
                EmptySection(stringResource(R.string.pixiv_search_users_empty))
            }
        }
        items(state.users, key = { it.userId }) { user ->
            val works = workStates.filterVisible(user.works, false, sfwOn).take(4)
            PixivUserResultCard(
                user = user,
                works = works,
                followBusy = followBusyUid == user.userId,
                onFollowClick = { onFollowClick(user) },
                onClick = { onOpenArtist(user.userId, user.name) },
            )
        }
        if (state.loadingMore || state.loadMoreError != null) {
            item(key = "load_more") {
                UserLoadMoreFooter(state = state, onLoadMore = onLoadMore)
            }
        }
    }
}

@Composable
private fun PixivUserResultCard(
    user: PixivUserCard,
    works: List<AlbumItem>,
    followBusy: Boolean,
    onFollowClick: () -> Unit,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CoverImage(
                    url = user.avatarUrl,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(CircleShape),
                    maxWidthPx = coverTargetPx(48.dp),
                    avatar = true,
                )
                Text(
                    text = user.name.ifBlank { "—" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (user.followed) {
                    OutlinedButton(
                        onClick = onFollowClick,
                        enabled = !followBusy,
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    ) {
                        Text(stringResource(R.string.pixiv_follow_state_followed), maxLines = 1)
                    }
                } else {
                    Button(
                        onClick = onFollowClick,
                        enabled = !followBusy,
                        modifier = Modifier.heightIn(min = 48.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp),
                    ) {
                        Text(stringResource(R.string.pixiv_follow_action), maxLines = 1)
                    }
                }
            }
            if (works.isNotEmpty()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    works.forEach { work ->
                        CoverImage(
                            url = work.coverUrl,
                            modifier = Modifier
                                .size(72.dp)
                                .clip(RoundedCornerShape(8.dp)),
                            maxWidthPx = coverTargetPx(72.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun UserLoadMoreFooter(state: PixivSearchResultsState, onLoadMore: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (state.loadMoreError != null) {
            Text(
                text = stringResource(R.string.explore_search_failed, state.loadMoreError ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        if (state.loadingMore) {
            OutlinedButton(onClick = {}, enabled = false) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.pixiv_search_loading_more), maxLines = 1)
            }
        } else if (state.loadMoreError != null && state.usersHasMore) {
            OutlinedButton(onClick = onLoadMore) {
                Text(stringResource(R.string.btn_retry), maxLines = 1)
            }
        }
    }
}

@Composable
private fun UsersSkeleton() {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        repeat(4) {
            SkeletonBox(Modifier.fillMaxWidth().height(96.dp))
        }
    }
}
