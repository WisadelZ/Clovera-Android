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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 新作关注流筛选：全部 = 官方默认关注流；关注 = 透传 `tag=follow`（枚举待登录抓包校准）。 */
private const val NEW_WORKS_FILTER_ALL = "all"
private const val NEW_WORKS_FILTER_FOLLOW = "follow"

/** 新作关注流可变状态（由 [AppShell] 持有）。 */
class PixivNewWorksState {
    var kind by mutableStateOf(MediaKind.ILLUST)
    var filter by mutableStateOf(NEW_WORKS_FILTER_ALL)
    var items by mutableStateOf<List<AlbumItem>>(emptyList())
    var total by mutableStateOf(0)
    var nextPage by mutableStateOf(1)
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

    /** 进入页面时重置为默认（插画 / 全部筛选），触发一次全新加载。 */
    fun reset() {
        loadEpoch += 1
        kind = MediaKind.ILLUST
        filter = NEW_WORKS_FILTER_ALL
        items = emptyList()
        total = 0
        nextPage = 1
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

/** 新作关注流展示快照（预览测试直接构造假数据）。 */
data class PixivNewWorksUiState(
    val kind: String = MediaKind.ILLUST,
    val filter: String = NEW_WORKS_FILTER_ALL,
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
 * Pixiv 新作关注流页（Task 3.10，版式按 `draft/new-works.html`，调研见 `draft/research/new-works.md`）。
 *
 * 裁决（2026-12-25）：
 * - chips：`全部` = follow_latest 官方默认关注流（不传 tag/mode），`关注` = 透传 `tag=follow`
 *   （枚举待登录抓包校准）；
 * - 未登录仅整页登录引导（不做匿名降级列表）；顶栏「⋯」与草稿提示条均不落地；
 * - 其余按调研稿：分段 插画/小说、日期分组（今天 / 昨天 / 本地化日期）、插画两列图像优先网格 /
 *   小说行式、加载更多、空态/错误回退（交 3.4 统一弹窗）、无底部导航与加载源按钮。
 */
@Composable
fun PixivNewWorksScreen(
    state: PixivNewWorksState,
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
        state.nextPage = 1
        state.hasMore = false
        val kind = state.kind
        val tag = if (state.filter == NEW_WORKS_FILTER_FOLLOW) "follow" else ""
        scope.launch {
            PixivSession.hydrateLocal()
            val loginState = PixivSession.refreshLogin()
            if (token != state.epoch()) return@launch
            if (loginState == null || !loginState.loggedIn || loginState.expired) {
                state.loading = false
                state.loggedOut = true
                return@launch
            }
            when (val result = ApiBridge.pixivNewWorks(kind, 1, tag, "")) {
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
                    state.nextPage = page.page + 1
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
        val tag = if (state.filter == NEW_WORKS_FILTER_FOLLOW) "follow" else ""
        val pageNo = state.nextPage
        scope.launch {
            val result = ApiBridge.pixivNewWorks(kind, pageNo, tag, "")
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
                    state.nextPage = page.page + 1
                    val seen = HashSet<String>()
                    val merged = (state.items + page.items).filter {
                        seen.add("${it.source}|${it.id}")
                    }
                    // 服务端忽略分页/无新内容时停止继续加载，避免无限「加载更多」
                    val added = merged.size - state.items.size
                    state.items = merged
                    state.hasMore = page.hasMore && added > 0
                }
            }
        }
    }

    fun selectKind(value: String) {
        if (value == state.kind) return
        state.kind = value
        loadFirst()
    }

    fun selectFilter(value: String) {
        if (value == state.filter) return
        state.filter = value
        loadFirst()
    }

    // 新一次进入（reset 递增 openSeq）自动加载首屏；从详情页返回不重复请求
    LaunchedEffect(state.openSeq) {
        if (state.loadedSeq == state.openSeq) return@LaunchedEffect
        loadFirst()
    }

    // 空闲预取：屏幕静止后往后预取最多 PREFETCH_MAX_PAGES 页（只预热缓存不改界面状态）
    val loadedPage = (state.nextPage - 1).coerceAtLeast(1)
    IdleListPrefetch(
        currentPage = loadedPage,
        totalPages = if (state.hasMore) loadedPage + PREFETCH_MAX_PAGES else loadedPage,
        ready = !state.loading && !state.loadingMore && state.loadMoreError == null &&
            !state.loggedOut && state.items.isNotEmpty(),
        fetchPage = { page ->
            val tag = if (state.filter == NEW_WORKS_FILTER_FOLLOW) "follow" else ""
            when (val result = ApiBridge.pixivNewWorks(state.kind, page, tag, "")) {
                is ApiResult.Ok -> result.value.items
                is ApiResult.Err -> null
            }
        },
    )

    PixivNewWorksContent(
        ui = PixivNewWorksUiState(
            kind = state.kind,
            filter = state.filter,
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
        onSelectFilter = ::selectFilter,
        onRetry = { loadFirst() },
        onLoadMore = ::loadMore,
        onOpenAlbum = onOpenAlbum,
        onOpenNovel = onOpenNovel,
        onLogin = onOpenLogin,
        modifier = modifier,
    )
}

/** 新作关注流无状态界面（供预览测试注入假数据直接出图）。 */
@Composable
fun PixivNewWorksContent(
    ui: PixivNewWorksUiState,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    onSelectKind: (String) -> Unit = {},
    onSelectFilter: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    onLoadMore: () -> Unit = {},
    onOpenAlbum: (id: String, r18: Boolean, title: String) -> Unit = { _, _, _ -> },
    onOpenNovel: (id: String) -> Unit = {},
    onLogin: () -> Unit = {},
) {
    if (ui.loggedOut) {
        PixivLoggedOutGuide(
            title = stringResource(R.string.pixiv_new_works_guest_title),
            desc = stringResource(R.string.pixiv_new_works_guest_desc),
            actionLabel = stringResource(R.string.pixiv_user_login_action),
            onLogin = onLogin,
            modifier = modifier,
        )
        return
    }
    val isNovel = ui.kind == MediaKind.NOVEL
    val groups = remember(ui.items) { groupNewWorks(ui.items) }
    val gridState = rememberLazyGridState()
    val tail = rememberLazyGridTail(gridState)
    AutoLoadMoreEffect(
        tail = tail,
        resetKey = listOf(
            ui.kind,
            ui.filter,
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
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                PixivTwoTabSegment(selected = ui.kind, onSelect = onSelectKind)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NewWorksChip(
                        text = stringResource(R.string.pixiv_new_works_filter_all),
                        selected = ui.filter == NEW_WORKS_FILTER_ALL,
                        onClick = { onSelectFilter(NEW_WORKS_FILTER_ALL) },
                    )
                    NewWorksChip(
                        text = stringResource(R.string.pixiv_new_works_filter_follow),
                        selected = ui.filter == NEW_WORKS_FILTER_FOLLOW,
                        onClick = { onSelectFilter(NEW_WORKS_FILTER_FOLLOW) },
                    )
                }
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
                    message = stringResource(R.string.pixiv_new_works_load_failed, ui.error ?: ""),
                    onRetry = onRetry,
                )
            }

            ui.items.isEmpty() -> item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                PixivEmptyBlock(text = stringResource(R.string.pixiv_new_works_empty))
            }

            else -> {
                groups.forEachIndexed { groupIndex, group ->
                    if (group.date != null) {
                        item(
                            key = "date_$groupIndex",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            NewWorksDateLabel(date = group.date)
                        }
                    }
                    if (isNovel) {
                        items(items = group.items, key = { "${it.source}|${it.id}" }) { item ->
                            NovelRowCard(
                                item = item,
                                onClick = { onOpenNovel(item.id) },
                                modifier = Modifier.fillMaxWidth(),
                                status = workStates.badgeFor(item),
                            )
                        }
                    } else {
                        items(items = group.items, key = { "${it.source}|${it.id}" }) { item ->
                            ImageFirstWorkCard(
                                item = item,
                                onClick = { onOpenAlbum(item.id, item.r18, item.name) },
                                status = workStates.badgeFor(item),
                            )
                        }
                    }
                }
                if (ui.loadingMore || ui.loadMoreError != null) {
                    item(key = "load_more", span = { GridItemSpan(maxLineSpan) }) {
                        PixivLoadMoreFooter(
                            loadingMore = ui.loadingMore,
                            hasMore = ui.hasMore,
                            errorText = ui.loadMoreError?.let {
                                stringResource(R.string.pixiv_new_works_load_failed, it)
                            },
                            onLoadMore = onLoadMore,
                        )
                    }
                }
            }
        }
    }
}

/** 全部 / 关注 筛选胶囊（选中主色高亮）。 */
@Composable
private fun NewWorksChip(text: String, selected: Boolean, onClick: () -> Unit) {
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
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp),
        )
    }
}

/** 日期分组标题：今天 / 昨天 / 本地化日期（按设备本地时区与当天比较）。 */
@Composable
private fun NewWorksDateLabel(date: Date?) {
    if (date == null) return
    val today = remember { Calendar.getInstance() }
    val cal = remember(date) { Calendar.getInstance().apply { time = date } }
    val sameDay = remember(date) {
        cal.get(Calendar.YEAR) == today.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == today.get(Calendar.DAY_OF_YEAR)
    }
    val isYesterday = remember(date) {
        val prev = (today.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        cal.get(Calendar.YEAR) == prev.get(Calendar.YEAR) &&
            cal.get(Calendar.DAY_OF_YEAR) == prev.get(Calendar.DAY_OF_YEAR)
    }
    val label = when {
        sameDay -> stringResource(R.string.pixiv_new_works_today)
        isYesterday -> stringResource(R.string.pixiv_new_works_yesterday)
        else -> remember(date) {
            DateFormat.getDateInstance(DateFormat.MEDIUM, Locale.getDefault()).format(date)
        }
    }
    Text(
        text = label,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp),
    )
}

/** 一个日期分组（连续同本地日期的条目归为一组；无法解析日期时单独成组且不显示标题）。 */
private data class NewWorksGroup(val date: Date?, val items: MutableList<AlbumItem>)

private fun groupNewWorks(items: List<AlbumItem>): List<NewWorksGroup> {
    val groups = ArrayList<NewWorksGroup>()
    for (item in items) {
        val date = parseWorkDate(item.createdAt)
        val last = groups.lastOrNull()
        if (last != null && sameLocalDay(last.date, date)) {
            last.items.add(item)
        } else {
            groups.add(NewWorksGroup(date, mutableListOf(item)))
        }
    }
    return groups
}

private fun parseWorkDate(raw: String): Date? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    val patterns = listOf(
        "yyyy-MM-dd'T'HH:mm:ssXXX",
        "yyyy-MM-dd'T'HH:mm:ssZ",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss",
        "yyyy-MM-dd",
    )
    for (pattern in patterns) {
        try {
            val format = SimpleDateFormat(pattern, Locale.US)
            format.isLenient = false
            val parsed = format.parse(text)
            if (parsed != null) return parsed
        } catch (_: Exception) {
        }
    }
    return null
}

private fun sameLocalDay(first: Date?, second: Date?): Boolean {
    if (first == null || second == null) return first == null && second == null
    val a = Calendar.getInstance().apply { time = first }
    val b = Calendar.getInstance().apply { time = second }
    return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
        a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)
}
