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
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 书签列表每页条数（与 Python 侧 `BOOKMARK_PAGE_SIZE` 一致）。 */
private const val BOOKMARK_PAGE_SIZE = 24

/** 自定义时间段日期格式（`YYYY-MM-DD`）。 */
private val BOOKMARK_DATE_RE = Regex("^\\d{4}-\\d{2}-\\d{2}$")

/**
 * 服务端书签页可变状态（由 [AppShell] 持有，切走再回来仍保留列表与筛选）。
 */
class PixivBookmarksState {
    var kind by mutableStateOf(MediaKind.ILLUST)
    var tag by mutableStateOf("")
    var workTag by mutableStateOf("")
    var order by mutableStateOf("latest")
    var period by mutableStateOf("all")
    var startDate by mutableStateOf("")
    var endDate by mutableStateOf("")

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

    /** 进入页面时重置为默认筛选（默认插画；可按入口锁定 [kind]，如小说书签页），触发一次全新加载。 */
    fun reset(kind: String = MediaKind.ILLUST) {
        loadEpoch += 1
        this.kind = kind
        tag = ""
        workTag = ""
        order = "latest"
        period = "all"
        startDate = ""
        endDate = ""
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
    val workTag: String = "",
    val order: String = "latest",
    val period: String = "all",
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
 * Pixiv 服务端书签页（Task 3.7，版式按 `draft/bookmarks.html`，调研见 `draft/research/bookmarks.md`）。
 *
 * 裁决（2026-12-25）：
 * - 顶栏「⋯」占位按钮不显示；标签行「管理 ›」暂不实现（不显示入口，归 Task 3.11）；
 * - 时间段「自定义」弹窗输入起止日期（`YYYY-MM-DD`）；
 * - 作品标签筛选用标签行「作品标签」胶囊 → 弹窗搜索候选标签 → 选中后显示可清除的筛选胶囊；
 * - 其余按调研稿：分段 插画/小说、标签 chips（全部 + 书签标签）、排序 最新/最早、
 *   时间段 全部/本周/本月/自定义、插画两列网格 / 小说行式、加载更多、未登录整页登录引导；
 * - 接口口径按公开契约先实现，响应结构与参数枚举待登录态抓包校准（Task 3.13 回填）。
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
    /** Task 3.11.2：标签行「管理 ›」入口 → 独立标签管理页。 */
    onOpenTagManage: () -> Unit = {},
    /** 入口锁定的类型：`illust`=收藏（插画·漫画）、`novel`=书签（小说）；为 null 才显示插画/小说分段。 */
    lockedKind: String? = null,
) {
    val scope = rememberCoroutineScope()

    // 作品标签弹窗（关键词 → work_tags 候选）
    var workTagDialogOpen by remember { mutableStateOf(false) }
    var workTagWord by remember { mutableStateOf("") }
    var workTagOptions by remember { mutableStateOf<List<PixivBookmarkTag>>(emptyList()) }
    var workTagLoading by remember { mutableStateOf(false) }
    var workTagError by remember { mutableStateOf<String?>(null) }
    var workTagSeq by remember { mutableIntStateOf(0) }

    // 自定义时间段弹窗
    var dateDialogOpen by remember { mutableStateOf(false) }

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
        val workTag = state.workTag
        val order = state.order
        val period = state.period
        val startDate = state.startDate
        val endDate = state.endDate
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
                workTag = workTag,
                order = order,
                period = period,
                startDate = startDate,
                endDate = endDate,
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
        val workTag = state.workTag
        val order = state.order
        val period = state.period
        val startDate = state.startDate
        val endDate = state.endDate
        val nextOffset = state.offset
        scope.launch {
            val result = ApiBridge.pixivBookmarks(
                kind = kind,
                tag = tag,
                offset = nextOffset,
                limit = BOOKMARK_PAGE_SIZE,
                workTag = workTag,
                order = order,
                period = period,
                startDate = startDate,
                endDate = endDate,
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
        state.workTag = ""
        state.tags = emptyList()
        loadFirst()
    }

    fun selectTag(value: String) {
        if (value == state.tag) return
        state.tag = value
        // 切换书签标签时清空作品标签筛选（避免两重标签叠加造成空结果）
        state.workTag = ""
        loadFirst()
    }

    fun selectOrder(value: String) {
        if (value == state.order) return
        state.order = value
        loadFirst()
    }

    fun selectPeriod(value: String) {
        if (value == "custom") {
            dateDialogOpen = true
            return
        }
        if (value == state.period) return
        state.period = value
        state.startDate = ""
        state.endDate = ""
        loadFirst()
    }

    fun applyCustomPeriod(start: String, end: String) {
        dateDialogOpen = false
        state.period = "custom"
        state.startDate = start
        state.endDate = end
        loadFirst()
    }

    fun applyWorkTag(value: String) {
        workTagDialogOpen = false
        if (value == state.workTag) return
        state.workTag = value
        loadFirst()
    }

    // 新一次进入（reset 递增 openSeq）自动加载首屏；从详情页返回不重复请求
    LaunchedEffect(state.openSeq) {
        if (state.loadedSeq == state.openSeq) return@LaunchedEffect
        loadFirst()
    }

    // 作品标签候选：弹窗打开且关键词变化时防抖查询
    LaunchedEffect(workTagDialogOpen, workTagWord, state.kind) {
        if (!workTagDialogOpen) return@LaunchedEffect
        val seq = ++workTagSeq
        workTagLoading = true
        workTagError = null
        delay(300)
        when (val result = ApiBridge.pixivBookmarkWorkTags(state.kind, workTagWord.trim())) {
            is ApiResult.Ok -> if (seq == workTagSeq) {
                workTagOptions = result.value
                workTagLoading = false
            }

            is ApiResult.Err -> if (seq == workTagSeq) {
                workTagOptions = emptyList()
                workTagError = result.message.ifBlank { result.code }
                workTagLoading = false
            }
        }
    }

    // 空闲预取：屏幕静止后往后预取最多 3 页（按 offset 推算页号；只预热缓存不改界面状态）
    val loadedPages = (state.offset / BOOKMARK_PAGE_SIZE).coerceAtLeast(1)
    IdleListPrefetch(
        currentPage = loadedPages,
        totalPages = if (state.hasMore) loadedPages + 3 else loadedPages,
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
                        workTag = state.workTag,
                        order = state.order,
                        period = state.period,
                        startDate = state.startDate,
                        endDate = state.endDate,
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
            workTag = state.workTag,
            order = state.order,
            period = state.period,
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
        showKindSegment = lockedKind == null,
        onSelectKind = ::selectKind,
        onSelectTag = ::selectTag,
        onOpenWorkTagDialog = {
            workTagWord = ""
            workTagOptions = emptyList()
            workTagError = null
            workTagDialogOpen = true
        },
        onSelectOrder = ::selectOrder,
        onSelectPeriod = ::selectPeriod,
        onRetry = { loadFirst() },
        onLoadMore = ::loadMore,
        onOpenAlbum = onOpenAlbum,
        onOpenNovel = onOpenNovel,
        onLogin = onOpenLogin,
        onOpenTagManage = onOpenTagManage,
        modifier = modifier,
    )

    // 自定义时间段弹窗：起止日期 YYYY-MM-DD
    if (dateDialogOpen) {
        var start by remember(dateDialogOpen) {
            mutableStateOf(if (state.period == "custom") state.startDate else "")
        }
        var end by remember(dateDialogOpen) {
            mutableStateOf(if (state.period == "custom") state.endDate else "")
        }
        val startText = start.trim()
        val endText = end.trim()
        val startOk = BOOKMARK_DATE_RE.matches(startText)
        val endOk = BOOKMARK_DATE_RE.matches(endText)
        val valid = startOk && endOk && startText <= endText
        val hint = when {
            startText.isEmpty() || endText.isEmpty() -> ""
            !startOk || !endOk -> stringResource(R.string.pixiv_bookmark_date_invalid)
            startText > endText -> stringResource(R.string.pixiv_bookmark_date_order_invalid)
            else -> ""
        }
        AlertDialog(
            onDismissRequest = { dateDialogOpen = false },
            title = { Text(stringResource(R.string.pixiv_bookmark_date_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = start,
                        onValueChange = { start = it.take(10) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.pixiv_bookmark_date_start)) },
                        placeholder = { Text(stringResource(R.string.pixiv_bookmark_date_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = end,
                        onValueChange = { end = it.take(10) },
                        singleLine = true,
                        label = { Text(stringResource(R.string.pixiv_bookmark_date_end)) },
                        placeholder = { Text(stringResource(R.string.pixiv_bookmark_date_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (hint.isNotEmpty()) {
                        Text(
                            text = hint,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { applyCustomPeriod(startText, endText) }, enabled = valid) {
                    Text(stringResource(R.string.btn_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { dateDialogOpen = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }

    // 作品标签筛选弹窗：输入关键词 → 候选标签（work_tags?word=）→ 选中即筛选
    if (workTagDialogOpen) {
        AlertDialog(
            onDismissRequest = { workTagDialogOpen = false },
            title = { Text(stringResource(R.string.pixiv_bookmark_work_tag)) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = workTagWord,
                        onValueChange = { workTagWord = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.pixiv_bookmark_work_tag_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        WorkTagOptionRow(
                            text = stringResource(R.string.pixiv_bookmark_work_tag_all),
                            selected = state.workTag.isBlank(),
                            onClick = { applyWorkTag("") },
                        )
                        when {
                            workTagLoading -> Text(
                                text = stringResource(R.string.pixiv_search_loading_more),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF8A94A6),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                            )

                            workTagError != null -> Text(
                                text = stringResource(
                                    R.string.pixiv_bookmark_work_tag_failed,
                                    workTagError ?: "",
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                            )

                            workTagOptions.isEmpty() -> Text(
                                text = stringResource(R.string.pixiv_bookmark_work_tag_empty),
                                style = MaterialTheme.typography.labelSmall,
                                color = Color(0xFF8A94A6),
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp),
                            )

                            else -> workTagOptions.forEach { option ->
                                WorkTagOptionRow(
                                    text = if (option.count > 0) {
                                        "${option.tag}（${option.count}）"
                                    } else {
                                        option.tag
                                    },
                                    selected = state.workTag == option.tag,
                                    onClick = { applyWorkTag(option.tag) },
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { workTagDialogOpen = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

/** 书签页无状态界面（供预览测试注入假数据直接出图）。 */
@Composable
fun PixivBookmarksContent(
    ui: PixivBookmarksUiState,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    /** 是否显示插画/小说两段分段；按入口锁定时隐藏。 */
    showKindSegment: Boolean = true,
    onSelectKind: (String) -> Unit = {},
    onSelectTag: (String) -> Unit = {},
    onOpenWorkTagDialog: () -> Unit = {},
    onSelectOrder: (String) -> Unit = {},
    onSelectPeriod: (String) -> Unit = {},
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
    val filterActive = ui.tag.isNotBlank() || ui.workTag.isNotBlank() || ui.period != "all"
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (showKindSegment) {
                    PixivTwoTabSegment(selected = ui.kind, onSelect = onSelectKind)
                }
                BookmarkTagChipsRow(
                    tags = ui.tags,
                    selectedTag = ui.tag,
                    workTag = ui.workTag,
                    onSelectTag = onSelectTag,
                    onOpenWorkTag = onOpenWorkTagDialog,
                    onOpenManage = onOpenTagManage,
                )
                BookmarkFilterLine(label = stringResource(R.string.pixiv_bookmark_sort_label)) {
                    BookmarkChip(
                        text = stringResource(R.string.pixiv_bookmark_sort_latest),
                        selected = ui.order == "latest",
                        onClick = { onSelectOrder("latest") },
                    )
                    BookmarkChip(
                        text = stringResource(R.string.pixiv_bookmark_sort_oldest),
                        selected = ui.order == "oldest",
                        onClick = { onSelectOrder("oldest") },
                    )
                }
                BookmarkFilterLine(label = stringResource(R.string.pixiv_bookmark_period_label)) {
                    BookmarkChip(
                        text = stringResource(R.string.pixiv_bookmark_period_all),
                        selected = ui.period == "all",
                        onClick = { onSelectPeriod("all") },
                    )
                    BookmarkChip(
                        text = stringResource(R.string.pixiv_bookmark_period_week),
                        selected = ui.period == "week",
                        onClick = { onSelectPeriod("week") },
                    )
                    BookmarkChip(
                        text = stringResource(R.string.pixiv_bookmark_period_month),
                        selected = ui.period == "month",
                        onClick = { onSelectPeriod("month") },
                    )
                    BookmarkChip(
                        text = stringResource(R.string.pixiv_bookmark_period_custom),
                        selected = ui.period == "custom",
                        onClick = { onSelectPeriod("custom") },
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
                if (ui.hasMore || ui.loadMoreError != null) {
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
                if (ui.hasMore || ui.loadMoreError != null) {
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

/** 插画 / 小说两段分段控件（外观与探索页分段一致，只两项；书签页与收藏页共用）。 */
@Composable
internal fun PixivTwoTabSegment(selected: String, onSelect: (String) -> Unit) {
    val tabs = listOf(
        MediaKind.ILLUST to stringResource(R.string.pixiv_seg_illust),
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

/** 标签行：全部 + 书签标签 chips + 作品标签筛选胶囊（横向滚动）。 */
@Composable
private fun BookmarkTagChipsRow(
    tags: List<PixivBookmarkTag>,
    selectedTag: String,
    workTag: String,
    onSelectTag: (String) -> Unit,
    onOpenWorkTag: () -> Unit,
    onOpenManage: () -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BookmarkChip(
            text = stringResource(R.string.pixiv_bookmark_period_all),
            selected = selectedTag.isEmpty(),
            onClick = { onSelectTag("") },
        )
        tags.forEach { tag ->
            BookmarkChip(
                text = if (tag.count > 0) "${tag.tag} ${tag.count}" else tag.tag,
                selected = selectedTag == tag.tag,
                onClick = { onSelectTag(tag.tag) },
            )
        }
        BookmarkWorkTagChip(workTag = workTag, onClick = onOpenWorkTag)
        // Task 3.11.2：恢复标签行末尾「管理 ›」入口（进入独立标签管理页）
        BookmarkChip(
            text = stringResource(R.string.pixiv_bookmark_tag_manage),
            selected = false,
            onClick = onOpenManage,
        )
    }
}

/** 排序 / 时间段筛选行：「标签 + 胶囊」。 */
@Composable
private fun BookmarkFilterLine(label: String, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = Color(0xFF8A94A6),
            modifier = Modifier.width(48.dp),
        )
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            content()
        }
    }
}

/** 筛选胶囊：选中主色高亮，未选中白底描边（与标签收藏页来源筛选同风格）。 */
@Composable
private fun BookmarkChip(text: String, selected: Boolean, onClick: () -> Unit) {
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

/** 「作品标签」筛选胶囊：未选显示「作品标签 ▾」，已选显示「作品标签：xxx ▾」并高亮。 */
@Composable
private fun BookmarkWorkTagChip(workTag: String, onClick: () -> Unit) {
    val active = workTag.isNotBlank()
    Surface(
        onClick = onClick,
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
            modifier = Modifier.padding(start = 11.dp, end = 5.dp, top = 5.dp, bottom = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (active) {
                    stringResource(R.string.pixiv_bookmark_work_tag_selected, workTag)
                } else {
                    stringResource(R.string.pixiv_bookmark_work_tag)
                },
                fontSize = 12.sp,
                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                maxLines = 1,
            )
            Icon(
                painter = painterResource(R.drawable.ic_arrow_drop_down),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

/** 弹窗内一行作品标签候选（选中项主色 + 对勾）。 */
@Composable
private fun WorkTagOptionRow(text: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                painter = painterResource(R.drawable.ic_check),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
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
        if (hasMore) {
            OutlinedButton(onClick = onLoadMore, enabled = !loadingMore) {
                if (loadingMore) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.pixiv_search_loading_more), maxLines = 1)
                } else {
                    Text(stringResource(R.string.pixiv_search_load_more), maxLines = 1)
                }
            }
        }
    }
}
