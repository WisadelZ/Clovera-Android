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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.ProviderState
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.components.AlbumCard
import com.j2pmobile.android.ui.components.EmptySection
import com.j2pmobile.android.ui.components.HideDownloadedChip
import com.j2pmobile.android.ui.components.ImageFirstWorkCard
import com.j2pmobile.android.ui.components.NovelRankRowCard
import com.j2pmobile.android.ui.components.NovelRowSkeleton
import com.j2pmobile.android.ui.components.WorkCardSkeleton
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

/** 禁漫榜单类型（与 `core.explore.RANKING_KINDS` 一致）。 */
private val RANKING_KINDS = listOf("day", "week", "month")

/** Pixiv 榜单周期默认顺序（实际优先按 providersState().ranking.kinds 渲染）。 */
private val PIXIV_RANKING_KINDS = listOf("day", "week", "month", "rookie", "original")

/**
 * 榜单页的可变状态（由 [AppShell] 持有）。
 *
 * 主页只放跳转按钮（保持 SFW），榜单内容在本页才拉取。禁漫沿用原有 3 列网格 +
 * 上下页；Pixiv 使用类别/周期能力 + 两列图像优先卡（小说行式）+ 加载更多。
 */
class RankingState : SearchUiState {
    override var keywordInput by mutableStateOf("")
    override var keyword by mutableStateOf("")
    override var mode by mutableStateOf(MODE_ALL)
    override var sort by mutableStateOf(SORT_LATEST)
    override var time by mutableStateOf(TIME_ALL)
    override var uiPage by mutableStateOf(1)
    override var total by mutableStateOf(0)
    var items by mutableStateOf<List<AlbumItem>>(emptyList())
    override var searching by mutableStateOf(false)
    override var hintRes by mutableStateOf(R.string.ranking_loading)
    override var hintArg by mutableStateOf<String?>(null)
    override var hintVisible by mutableStateOf(true)
    override var statusRes by mutableStateOf(R.string.status_ready)
    override var statusKind by mutableStateOf(StatusKind.IDLE)

    var kind by mutableStateOf("day")
    var source by mutableStateOf("jm")
    /** 榜单内容类别（Pixiv：illust / manga / novel；禁漫忽略）。 */
    var content by mutableStateOf("illust")
    var openSeq by mutableStateOf(0)

    // Pixiv 榜单附加元信息与加载更多状态
    var date by mutableStateOf("")
    /** 用户选择的往期日期（YYYYMMDD；空串 = 最新榜，仅 Pixiv 使用，Task 5.2）。 */
    var pickedDate by mutableStateOf("")
    var prevDate by mutableStateOf("")
    var nextDate by mutableStateOf("")
    var dateRangeText by mutableStateOf("")
    var rankTotal by mutableStateOf(0)
    var pageTitle by mutableStateOf("")
    var hasMore by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var loadMoreError by mutableStateOf<String?>(null)
    var errorMessage by mutableStateOf<String?>(null)
    var errorCode by mutableStateOf("")
    var loadedSeq by mutableStateOf(-1)

    private var loadEpoch by mutableStateOf(0)

    override val totalPages: Int get() = maxOf(1, (total + EXPLORE_PAGE_SIZE - 1) / EXPLORE_PAGE_SIZE)

    /** 打开榜单页：指定榜单类型、来源与内容类别并请求重新加载。 */
    fun open(kindValue: String, sourceValue: String = "jm", contentValue: String = "illust") {
        loadEpoch += 1
        searching = false
        kind = kindValue
        source = sourceValue
        content = contentValue
        items = emptyList()
        total = 0
        uiPage = 1
        hintRes = R.string.ranking_loading
        hintArg = null
        hintVisible = true
        statusRes = R.string.status_ready
        statusKind = StatusKind.IDLE
        date = ""
        pickedDate = ""
        prevDate = ""
        nextDate = ""
        dateRangeText = ""
        rankTotal = 0
        pageTitle = ""
        hasMore = false
        loadingMore = false
        loadMoreError = null
        errorMessage = null
        errorCode = ""
        loadedSeq = -1
        openSeq += 1
    }

    internal fun nextEpoch(): Int {
        loadEpoch += 1
        return loadEpoch
    }

    internal fun epoch(): Int = loadEpoch
}

/** 榜单页：禁漫保持原布局；Pixiv 按类别/周期能力渲染两列图像优先卡或小说行式。 */
@Composable
fun RankingScreen(
    state: RankingState,
    onOpenAlbum: (String, String) -> Unit,
    /** 小说榜单点击：进入小说详情页（缺省回落 [onOpenAlbum] 兼容旧调用）。 */
    onOpenNovel: (String) -> Unit = { id -> onOpenAlbum("pixiv", id) },
    /** 各来源能力（来自 `providersState()`；空则用内置默认周期）。 */
    providers: List<ProviderState> = emptyList(),
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    onToggleHideDownloaded: (() -> Unit)? = null,
    onPixivError: PixivErrorReporter? = null,
) {
    if (state.source == "pixiv") {
        PixivRankingContent(
            state = state,
            onOpenAlbum = onOpenAlbum,
            onOpenNovel = onOpenNovel,
            providers = providers,
            modifier = modifier,
            workStates = workStates,
            hideDownloaded = hideDownloaded,
            onToggleHideDownloaded = onToggleHideDownloaded,
            onPixivError = onPixivError,
        )
    } else {
        JmRankingContent(
            state = state,
            onOpenAlbum = onOpenAlbum,
            modifier = modifier,
        )
    }
}

// ---------------------------------------------------------------------------
// 禁漫榜单（原布局与分页语义保持不变）
// ---------------------------------------------------------------------------

@Composable
private fun JmRankingContent(
    state: RankingState,
    onOpenAlbum: (String, String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()

    // 空闲预取：屏幕静止后往后预取最多 2 页（列表数据 + 封面），翻页时几乎瞬间出图
    IdleListPrefetch(
        currentPage = state.uiPage,
        totalPages = state.totalPages,
        ready = !state.searching && state.items.isNotEmpty(),
        fetchPage = { page ->
            when (val result = ApiBridge.ranking(state.kind, page, state.source, state.content)) {
                is ApiResult.Ok -> result.value.items
                is ApiResult.Err -> null
            }
        },
    )

    fun startLoad(page: Int) {
        if (state.searching) return
        val target = page.coerceIn(1, state.totalPages)
        state.searching = true
        val epoch = state.nextEpoch()
        state.items = emptyList()
        state.uiPage = target
        state.hintRes = R.string.ranking_loading
        state.hintArg = null
        state.hintVisible = true
        state.statusRes = R.string.ranking_loading
        state.statusKind = StatusKind.IDLE

        scope.launch {
            val result = ApiBridge.ranking(state.kind, target, state.source, state.content)
            if (epoch != state.epoch()) return@launch
            state.searching = false
            when (result) {
                is ApiResult.Err -> {
                    state.hintRes = R.string.ranking_failed
                    state.hintArg = result.message
                    state.hintVisible = true
                    state.statusRes = R.string.status_search_failed
                    state.statusKind = StatusKind.ERR
                }

                is ApiResult.Ok -> {
                    state.total = result.value.total
                    state.items = result.value.items
                    state.statusRes = R.string.status_search_done
                    if (result.value.items.isEmpty()) {
                        state.hintRes = R.string.ranking_empty
                        state.hintArg = null
                        state.hintVisible = true
                        state.statusKind = StatusKind.IDLE
                    } else {
                        state.hintVisible = false
                        state.statusKind = StatusKind.OK
                    }
                }
            }
        }
    }

    fun selectKind(kind: String) {
        if (kind == state.kind) return
        state.kind = kind
        state.total = 0
        state.uiPage = 1
        startLoad(1)
    }

    LaunchedEffect(state.openSeq) { startLoad(1) }

    val pagerVisible = state.total > 0

    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            RANKING_KINDS.forEach { kind ->
                RankingChoice(
                    text = stringResource(rankingLabelRes(kind)),
                    selected = state.kind == kind,
                    onClick = { selectKind(kind) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        SearchPagerRow(
            state = state,
            visible = pagerVisible,
            showSort = false,
            onPrev = { startLoad(state.uiPage - 1) },
            onNext = { startLoad(state.uiPage + 1) },
            onSort = {},
            onOpenDate = {},
        )
        SearchHintLine(state)
        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(
                count = state.items.size,
                key = { index -> "${state.items[index].source}|${state.items[index].id}" },
            ) { index ->
                val item = state.items[index]
                AlbumCard(item = item, onClick = { onOpenAlbum(state.source, item.id) })
            }
        }
        SearchPagerRow(
            state = state,
            visible = pagerVisible,
            showSort = false,
            onPrev = { startLoad(state.uiPage - 1) },
            onNext = { startLoad(state.uiPage + 1) },
            onSort = {},
            onOpenDate = {},
        )
        StatusLine(state.statusRes, null, state.statusKind)
    }
}

/** 禁漫榜单类型单选：选中即实心，未选中为描边。 */
@Composable
private fun RankingChoice(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (selected) {
        Button(onClick = onClick, modifier = modifier) { Text(text, maxLines = 1) }
    } else {
        OutlinedButton(onClick = onClick, modifier = modifier) { Text(text, maxLines = 1) }
    }
}

// ---------------------------------------------------------------------------
// Pixiv 榜单
// ---------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PixivRankingContent(
    state: RankingState,
    onOpenAlbum: (String, String) -> Unit,
    onOpenNovel: (String) -> Unit,
    providers: List<ProviderState>,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    onToggleHideDownloaded: (() -> Unit)? = null,
    onPixivError: PixivErrorReporter? = null,
) {
    val scope = rememberCoroutineScope()
    var datePickerOpen by remember { mutableStateOf(false) }

    /** 当前生效的往期日期参数：原创榜不支持往期（Task 5.2 裁决）。 */
    fun dateArg(): String = if (state.kind == "original") "" else state.pickedDate

    // 空闲预取：屏幕静止后往后预取最多 3 页（列表数据 + 封面），翻页时几乎瞬间出图
    IdleListPrefetch(
        currentPage = state.uiPage,
        totalPages = if (state.hasMore) state.uiPage + 3 else state.uiPage,
        ready = !state.searching && !state.loadingMore && state.loadMoreError == null &&
            state.items.isNotEmpty(),
        fetchPage = { page ->
            when (val result = ApiBridge.ranking(state.kind, page, "pixiv", state.content, dateArg())) {
                is ApiResult.Ok -> result.value.items
                is ApiResult.Err -> null
            }
        },
    )

    fun resetForNewQuery() {
        state.items = emptyList()
        state.total = 0
        state.uiPage = 1
        state.hasMore = false
        state.loadingMore = false
        state.loadMoreError = null
        state.date = ""
        state.prevDate = ""
        state.nextDate = ""
        state.dateRangeText = ""
        state.rankTotal = 0
        state.pageTitle = ""
    }

    fun loadFirst() {
        val token = state.nextEpoch()
        state.loadedSeq = state.openSeq
        state.searching = true
        state.loadingMore = false
        state.loadMoreError = null
        state.errorMessage = null
        state.errorCode = ""
        state.items = emptyList()
        state.uiPage = 1
        state.total = 0
        state.hasMore = false
        state.date = ""
        state.prevDate = ""
        state.nextDate = ""
        state.dateRangeText = ""
        state.rankTotal = 0
        state.pageTitle = ""
        state.hintRes = R.string.ranking_loading
        state.hintArg = null
        state.hintVisible = true
        state.statusRes = R.string.ranking_loading
        state.statusKind = StatusKind.IDLE

        scope.launch {
            val result = ApiBridge.ranking(state.kind, 1, "pixiv", state.content, dateArg())
            if (token != state.epoch()) return@launch
            state.searching = false
            when (result) {
                is ApiResult.Err -> {
                    state.errorMessage = result.message
                    state.errorCode = result.code
                    state.hintRes = R.string.ranking_failed
                    state.hintArg = result.message
                    state.hintVisible = true
                    state.statusRes = R.string.status_search_failed
                    state.statusKind = StatusKind.ERR
                    onPixivError?.invoke(result) { loadFirst() }
                }

                is ApiResult.Ok -> {
                    val page = result.value
                    state.items = page.items
                    state.total = page.total
                    state.uiPage = page.uiPage
                    state.hasMore = page.hasMore
                    state.date = page.date
                    state.prevDate = page.prevDate
                    state.nextDate = page.nextDate
                    state.dateRangeText = page.dateRangeText
                    state.rankTotal = page.rankTotal
                    state.pageTitle = page.title
                    state.errorMessage = null
                    state.errorCode = ""
                    state.statusRes = R.string.status_search_done
                    if (page.items.isEmpty()) {
                        state.hintRes = R.string.ranking_empty_pixiv
                        state.hintArg = null
                        state.hintVisible = true
                        state.statusKind = StatusKind.IDLE
                    } else {
                        state.hintVisible = false
                        state.statusKind = StatusKind.OK
                    }
                }
            }
        }
    }

    fun loadMore() {
        if (state.searching || state.loadingMore || !state.hasMore) return
        val token = state.nextEpoch()
        val nextPage = state.uiPage + 1
        state.loadingMore = true
        state.loadMoreError = null
        scope.launch {
            val result = ApiBridge.ranking(state.kind, nextPage, "pixiv", state.content, dateArg())
            if (token != state.epoch()) return@launch
            state.loadingMore = false
            when (result) {
                is ApiResult.Err -> {
                    state.loadMoreError = result.message
                    onPixivError?.invoke(result) { loadMore() }
                }
                is ApiResult.Ok -> {
                    val page = result.value
                    state.uiPage = page.uiPage
                    state.total = page.total
                    state.hasMore = page.hasMore
                    if (page.date.isNotBlank()) state.date = page.date
                    if (page.prevDate.isNotBlank()) state.prevDate = page.prevDate
                    if (page.nextDate.isNotBlank()) state.nextDate = page.nextDate
                    if (page.dateRangeText.isNotBlank()) state.dateRangeText = page.dateRangeText
                    if (page.rankTotal > 0) state.rankTotal = page.rankTotal
                    if (page.title.isNotBlank()) state.pageTitle = page.title
                    val merged = state.items + page.items
                    state.items = merged.distinctBy { "${it.source}|${it.id}" }
                }
            }
        }
    }

    fun selectKind(kind: String) {
        if (kind == state.kind) return
        if (state.content == MediaKind.NOVEL && kind == "original") return
        state.kind = kind
        // 原创榜不支持往期日期：切到原创榜时清掉已选日期（Task 5.2 裁决）
        if (kind == "original") state.pickedDate = ""
        resetForNewQuery()
        loadFirst()
    }

    fun selectContent(value: String) {
        if (value == state.content) return
        state.content = value
        if (value == MediaKind.NOVEL && state.kind == "original") state.kind = "day"
        resetForNewQuery()
        loadFirst()
    }

    // 新一次打开加载第一页；进详情再返回时保留已加载的分页数据
    LaunchedEffect(state.openSeq) {
        if (state.loadedSeq == state.openSeq) return@LaunchedEffect
        if (state.items.isNotEmpty() || state.searching || state.errorMessage != null) return@LaunchedEffect
        loadFirst()
    }

    // 「隐藏已下载」/「Pixiv SFW」：过滤当前已加载条目；可见不足 6 条且还有更多时自动补页（最多连补 3 页）
    val sfwOn = LocalSfw.current.enabled
    val filterActive = hideDownloaded || sfwOn
    val visibleItems = workStates.filterVisible(state.items, hideDownloaded, sfwOn)
    var autoFillCount by remember(
        state.openSeq, state.kind, state.content, hideDownloaded, sfwOn
    ) { mutableIntStateOf(0) }
    LaunchedEffect(
        hideDownloaded, sfwOn, state.openSeq, state.kind, state.content, state.items,
        state.hasMore, state.searching, state.loadingMore, state.loadMoreError,
    ) {
        if (!filterActive) return@LaunchedEffect
        if (state.searching || state.loadingMore || !state.hasMore) return@LaunchedEffect
        if (state.loadMoreError != null) return@LaunchedEffect
        if (visibleItems.size < 6 && autoFillCount < 3) {
            autoFillCount++
            loadMore()
        }
    }

    val providerKinds = providers.firstOrNull { it.id == "pixiv" }?.ranking?.kinds.orEmpty()
    val baseKinds = providerKinds.ifEmpty { PIXIV_RANKING_KINDS }
    val kinds = if (state.content == MediaKind.NOVEL) baseKinds.filter { it != "original" } else baseKinds

    val dateText = formatRankingDate(state.date).ifEmpty { state.dateRangeText.trim() }
    val canPickDate = state.kind != "original"
    val displayDateText = formatRankingDate(state.pickedDate).ifEmpty { dateText }
    val sectionTitle = if (state.kind == "original") {
        stringResource(R.string.ranking_original_title)
    } else {
        "${stringResource(rankingContentLabelRes(state.content))} · " +
            stringResource(rankingKindTitleRes(state.kind))
    }

    Column(modifier = modifier.fillMaxSize()) {
        PixivCategorySegment(
            selected = state.content,
            onSelect = ::selectContent,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 12.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            kinds.forEach { kind ->
                RankingKindChip(
                    text = stringResource(rankingLabelRes(kind)),
                    selected = state.kind == kind,
                    onClick = { selectKind(kind) },
                )
            }
        }
        if (onToggleHideDownloaded != null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, top = 2.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                HideDownloadedChip(checked = hideDownloaded, onToggle = onToggleHideDownloaded)
            }
        }
        if (displayDateText.isNotEmpty() || canPickDate) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // 日期文本：可点 → 弹系统日期选择器（只能选今天及以前，Task 5.2）
                Surface(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = canPickDate) { datePickerOpen = true },
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    tonalElevation = 0.dp,
                ) {
                    Text(
                        text = displayDateText.ifEmpty { stringResource(R.string.ranking_date_pick) },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        maxLines = 1,
                    )
                }
                if (canPickDate && state.pickedDate.isNotEmpty()) {
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .clickable {
                                state.pickedDate = ""
                                resetForNewQuery()
                                loadFirst()
                            },
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.primaryContainer,
                        tonalElevation = 0.dp,
                    ) {
                        Text(
                            text = stringResource(R.string.ranking_date_latest),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Text(
            text = sectionTitle,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        )
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            when {
                state.searching -> RankingSkeleton(isNovel = state.content == MediaKind.NOVEL)

                state.errorMessage != null -> RankingErrorBlock(
                    message = state.errorMessage ?: "",
                    code = state.errorCode,
                    onRetry = ::loadFirst,
                )

                visibleItems.isEmpty() -> EmptySection(
                    message = stringResource(R.string.ranking_empty_pixiv),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 40.dp),
                )

                state.content == MediaKind.NOVEL -> NovelRankingList(
                    state = state,
                    items = visibleItems,
                    workStates = workStates,
                    onOpenAlbum = { _, id -> onOpenNovel(id) },
                    onLoadMore = ::loadMore,
                )

                else -> WorkRankingGrid(
                    state = state,
                    items = visibleItems,
                    workStates = workStates,
                    onOpenAlbum = onOpenAlbum,
                    onLoadMore = ::loadMore,
                )
            }
        }
    }

    // 往期日期选择器：只能选今天及以前；确认后加载该日期榜单（Task 5.2）
    if (datePickerOpen && canPickDate) {
        val today = remember { todayYmd() }
        val pickerState = rememberDatePickerState(
            initialSelectedDateMillis = remember {
                ymdToMillis(state.pickedDate.ifEmpty { state.date })
            },
            selectableDates = remember(today) {
                object : SelectableDates {
                    override fun isSelectableDate(utcTimeMillis: Long): Boolean =
                        millisToYmd(utcTimeMillis) <= today

                    override fun isSelectableYear(year: Int): Boolean =
                        year <= (today.substring(0, 4).toIntOrNull() ?: year)
                }
            },
        )
        DatePickerDialog(
            onDismissRequest = { datePickerOpen = false },
            confirmButton = {
                TextButton(onClick = {
                    val millis = pickerState.selectedDateMillis
                    datePickerOpen = false
                    if (millis != null) {
                        val picked = millisToYmd(millis)
                        if (picked.isNotEmpty() && picked != state.pickedDate) {
                            state.pickedDate = picked
                            resetForNewQuery()
                            loadFirst()
                        }
                    }
                }) {
                    Text(stringResource(R.string.btn_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { datePickerOpen = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        ) {
            DatePicker(state = pickerState)
        }
    }
}

@Composable
private fun RankingKindChip(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        border = if (selected) {
            null
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        },
        tonalElevation = 0.dp,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun WorkRankingGrid(
    state: RankingState,
    items: List<AlbumItem>,
    workStates: LocalWorkStatesData,
    onOpenAlbum: (String, String) -> Unit,
    onLoadMore: () -> Unit,
) {
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(
            count = items.size,
            key = { index -> "${items[index].source}|${items[index].id}" },
        ) { index ->
            val item = items[index]
            ImageFirstWorkCard(
                item = item,
                onClick = { onOpenAlbum("pixiv", item.id) },
                rank = item.rank ?: (index + 1),
                status = workStates.badgeFor(item),
            )
        }
        if (state.hasMore || state.loadMoreError != null) {
            item(key = "load_more", span = { GridItemSpan(maxLineSpan) }) {
                RankingLoadMoreFooter(state = state, onLoadMore = onLoadMore)
            }
        }
    }
}

@Composable
private fun NovelRankingList(
    state: RankingState,
    items: List<AlbumItem>,
    workStates: LocalWorkStatesData,
    onOpenAlbum: (String, String) -> Unit,
    onLoadMore: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(items, key = { _, item -> "${item.source}|${item.id}" }) { index, item ->
            NovelRankRowCard(
                item = item,
                rank = item.rank ?: (index + 1),
                onClick = { onOpenAlbum("pixiv", item.id) },
                status = workStates.badgeFor(item),
            )
        }
        if (state.hasMore || state.loadMoreError != null) {
            item(key = "load_more") {
                RankingLoadMoreFooter(state = state, onLoadMore = onLoadMore)
            }
        }
    }
}

@Composable
private fun RankingLoadMoreFooter(
    state: RankingState,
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
                text = stringResource(R.string.ranking_failed, state.loadMoreError ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        if (state.hasMore) {
            OutlinedButton(
                onClick = onLoadMore,
                enabled = !state.loadingMore,
            ) {
                if (state.loadingMore) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.ranking_loading_more), maxLines = 1)
                } else {
                    Text(stringResource(R.string.ranking_load_more), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun RankingErrorBlock(
    message: String,
    code: String,
    onRetry: () -> Unit,
) {
    val text = if (code == "auth_required" || code == "challenge_required") {
        stringResource(R.string.ranking_auth_required)
    } else {
        stringResource(R.string.ranking_failed, message)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Button(onClick = onRetry) {
            Text(stringResource(R.string.btn_retry))
        }
    }
}

@Composable
private fun RankingSkeleton(isNovel: Boolean) {
    if (isNovel) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(4) { NovelRowSkeleton() }
        }
    } else {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(count = 6) { WorkCardSkeleton() }
        }
    }
}

private fun rankingLabelRes(kind: String): Int = when (kind) {
    "week" -> R.string.ranking_week
    "month" -> R.string.ranking_month
    "rookie" -> R.string.ranking_rookie
    "original" -> R.string.ranking_original
    else -> R.string.ranking_day
}

private fun rankingKindTitleRes(kind: String): Int = when (kind) {
    "week" -> R.string.ranking_week
    "month" -> R.string.ranking_month
    "rookie" -> R.string.ranking_rookie_title
    "original" -> R.string.ranking_original_title
    else -> R.string.ranking_day
}

private fun rankingContentLabelRes(content: String): Int = when (content) {
    MediaKind.MANGA -> R.string.ranking_content_manga
    MediaKind.NOVEL -> R.string.ranking_content_novel
    else -> R.string.ranking_content_illust
}

/** 榜单日期规整：Pixiv 返回 8 位数字（YYYYMMDD）→ YYYY-MM-DD，其它原样展示。 */
private fun formatRankingDate(raw: String): String {
    val text = raw.trim()
    return if (text.length == 8 && text.all { it.isDigit() }) {
        "${text.substring(0, 4)}-${text.substring(4, 6)}-${text.substring(6, 8)}"
    } else {
        text
    }
}

/** 设备本地今天的日期（YYYYMMDD；不使用 java.time，minSdk 24 安全）。 */
private fun todayYmd(): String {
    val cal = Calendar.getInstance()
    return String.format(
        Locale.US, "%04d%02d%02d",
        cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
    )
}

/** 日期选择器给出的 UTC 毫秒 → YYYYMMDD。 */
private fun millisToYmd(millis: Long): String {
    val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
    cal.timeInMillis = millis
    return String.format(
        Locale.US, "%04d%02d%02d",
        cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH),
    )
}

/** YYYYMMDD → 日期选择器用的 UTC 毫秒（非法日期返回 null）。 */
private fun ymdToMillis(ymd: String): Long? {
    val text = ymd.trim()
    if (text.length != 8 || !text.all { it.isDigit() }) return null
    return try {
        val format = SimpleDateFormat("yyyyMMdd", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
            isLenient = false
        }
        format.parse(text)?.time
    } catch (_: Exception) {
        null
    }
}
