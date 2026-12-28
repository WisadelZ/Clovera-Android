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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PixivHomeIllustData
import com.j2pmobile.android.PixivHomeMangaData
import com.j2pmobile.android.PixivHomeNovelData
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.components.CategoryCell
import com.j2pmobile.android.ui.components.EmptySection
import com.j2pmobile.android.ui.components.HideDownloadedChip
import com.j2pmobile.android.ui.components.HomeSectionHeader
import com.j2pmobile.android.ui.components.HorizontalWorkCard
import com.j2pmobile.android.ui.components.ImageFirstWorkCard
import com.j2pmobile.android.ui.components.NovelNewCard
import com.j2pmobile.android.ui.components.NovelRankCard
import com.j2pmobile.android.ui.components.NovelRowCard
import com.j2pmobile.android.ui.components.NovelRowSkeleton
import com.j2pmobile.android.ui.components.SfwChip
import com.j2pmobile.android.ui.components.SkeletonBox
import com.j2pmobile.android.ui.components.TagChip
import com.j2pmobile.android.ui.components.TagCollectDialog
import com.j2pmobile.android.ui.components.WorkCardSkeleton
import com.j2pmobile.android.ui.components.formatCount
import com.j2pmobile.android.ui.components.warmCover
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

/** 探索主页首屏封面预热：榜单前 18 条（横滑约 3 屏，含视口外）+ 推荐 10 条（约 2–3 屏）。 */
private const val HOME_WARM_RANKING_LIMIT = 18
private const val HOME_WARM_RECOMMEND_LIMIT = 10

/** 一类主页的加载态（数据一旦拿到即保留，切源/切页返回不重复请求）。 */
data class PixivHomeLoad<T>(
    val data: T? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/**
 * Pixiv 三分类探索页的内存状态：由 AppShell 持有，切到其它页面再回来仍保留，
 * 切换内容源/重启 App 后回到默认（插画、未加载）。
 */
class PixivExploreState {
    var category by mutableStateOf(MediaKind.ILLUST)
        private set
    var illust by mutableStateOf(PixivHomeLoad<PixivHomeIllustData>())
    var manga by mutableStateOf(PixivHomeLoad<PixivHomeMangaData>())
    var novel by mutableStateOf(PixivHomeLoad<PixivHomeNovelData>())
    var illustRefreshing by mutableStateOf(false)
    var illustRefreshError by mutableStateOf<String?>(null)

    /** 清缓存/重置用：自增令牌让尚未返回的旧请求结果失效。 */
    var epoch by mutableStateOf(0)
        private set

    fun selectCategory(value: String) {
        if (value in MediaKind.all) category = value
    }

    fun reset() {
        epoch += 1
        category = MediaKind.ILLUST
        illust = PixivHomeLoad()
        manga = PixivHomeLoad()
        novel = PixivHomeLoad()
        illustRefreshing = false
        illustRefreshError = null
    }

    /** 作废插画主页缓存并让未返回请求失效（Task 5.1：登录/退出/切号身份变化时调用）。 */
    fun invalidateIllust() {
        epoch += 1
        illust = PixivHomeLoad()
        illustRefreshing = false
        illustRefreshError = null
    }
}

/**
 * Pixiv 探索主页：顶部分类分段（插画/漫画/小说）+ 随分类切换的区块列表。
 * 三个分类各自懒加载且互不串数据；首次加载骨架屏、整页失败重试、
 * 推荐区刷新失败仅该区块提示并保留旧数据。
 */
@Composable
fun PixivExploreScreen(
    state: PixivExploreState,
    onOpenAlbum: (String) -> Unit,
    /** 小说卡片点击：进入小说详情页（缺省回落 [onOpenAlbum] 兼容旧调用）。 */
    onOpenNovel: (String) -> Unit = onOpenAlbum,
    onOpenRanking: (String) -> Unit,
    /** 热门标签点击：标签词 + 目标默认分类（插画/漫画/小说）。 */
    onOpenTagSearch: (String, String) -> Unit = { _, _ -> },
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    onToggleHideDownloaded: (() -> Unit)? = null,
    /** Pixiv 安全模式（Task 2.19）：仅过滤 Pixiv 来源的 R18 内容。 */
    sfwEnabled: Boolean = false,
    onToggleSfw: (() -> Unit)? = null,
    onPixivError: PixivErrorReporter? = null,
) {
    val scope = rememberCoroutineScope()
    // Task 2.18：热门标签长按收藏（弹与禁漫同款的收藏夹选择弹窗，点击仍跳标签搜索）
    var collectTag by remember { mutableStateOf<String?>(null) }

    fun loadIllust() {
        if (state.illust.loading) return
        val token = state.epoch
        state.illust = PixivHomeLoad(loading = true)
        scope.launch {
            val result = ApiBridge.pixivHomeIllust()
            if (token != state.epoch) return@launch
            when (result) {
                is ApiResult.Ok -> state.illust = PixivHomeLoad(data = result.value)
                is ApiResult.Err -> {
                    state.illust = PixivHomeLoad(error = result.message)
                    onPixivError?.invoke(result) { loadIllust() }
                }
            }
        }
    }

    fun loadManga() {
        if (state.manga.loading) return
        val token = state.epoch
        state.manga = PixivHomeLoad(loading = true)
        scope.launch {
            val result = ApiBridge.pixivHomeManga()
            if (token != state.epoch) return@launch
            when (result) {
                is ApiResult.Ok -> state.manga = PixivHomeLoad(data = result.value)
                is ApiResult.Err -> {
                    state.manga = PixivHomeLoad(error = result.message)
                    onPixivError?.invoke(result) { loadManga() }
                }
            }
        }
    }

    fun loadNovel() {
        if (state.novel.loading) return
        val token = state.epoch
        state.novel = PixivHomeLoad(loading = true)
        scope.launch {
            val result = ApiBridge.pixivHomeNovel()
            if (token != state.epoch) return@launch
            when (result) {
                is ApiResult.Ok -> state.novel = PixivHomeLoad(data = result.value)
                is ApiResult.Err -> {
                    state.novel = PixivHomeLoad(error = result.message)
                    onPixivError?.invoke(result) { loadNovel() }
                }
            }
        }
    }

    fun refreshIllust() {
        if (state.illustRefreshing) return
        val token = state.epoch
        state.illustRefreshing = true
        state.illustRefreshError = null
        scope.launch {
            // 换一批只强制刷新推荐流（榜单/标签沿用缓存）；失败保留旧数据并保留原推荐不变
            val result = ApiBridge.pixivHomeIllust(fresh = true, onlyRecommend = true)
            if (token != state.epoch) return@launch
            when (result) {
                is ApiResult.Ok -> state.illust = state.illust.copy(data = result.value)
                is ApiResult.Err -> {
                    state.illustRefreshError = result.message
                    onPixivError?.invoke(result) { refreshIllust() }
                }
            }
            state.illustRefreshing = false
        }
    }

    // 离开探索页时组合被销毁、协程取消；把 loading/refreshing 复位，回来后可重新触发加载
    DisposableEffect(Unit) {
        onDispose {
            if (state.illust.loading) state.illust = state.illust.copy(loading = false)
            if (state.manga.loading) state.manga = state.manga.copy(loading = false)
            if (state.novel.loading) state.novel = state.novel.copy(loading = false)
            if (state.illustRefreshing) state.illustRefreshing = false
        }
    }

    LaunchedEffect(state.category, state.epoch) {
        when (state.category) {
            MediaKind.MANGA -> if (state.manga.data == null) loadManga()
            MediaKind.NOVEL -> if (state.novel.data == null) loadNovel()
            else -> if (state.illust.data == null) loadIllust()
        }
    }

    // 主页数据到齐后立即预热榜单前 18 条 + 推荐 10 条封面（含横滑视口外，不等滚动进入组合；失败静默）
    LaunchedEffect(
        state.category,
        state.epoch,
        state.illust.data,
        state.manga.data,
        state.novel.data,
        hideDownloaded,
        sfwEnabled,
        workStates,
    ) {
        val coverUrls = when (state.category) {
            MediaKind.MANGA -> state.manga.data?.let { data ->
                workStates.filterVisible(data.ranking, hideDownloaded, sfwEnabled)
                    .take(HOME_WARM_RANKING_LIMIT)
                    .map { it.coverUrl } +
                    workStates.filterVisible(
                        data.editorRecommend.mapNotNull { it.work }.ifEmpty { data.recommend },
                        hideDownloaded,
                        sfwEnabled,
                    ).take(HOME_WARM_RECOMMEND_LIMIT).map { it.coverUrl }
            }.orEmpty()

            MediaKind.NOVEL -> state.novel.data?.let { data ->
                workStates.filterVisible(data.ranking, hideDownloaded, sfwEnabled)
                    .take(HOME_WARM_RANKING_LIMIT)
                    .map { it.coverUrl } +
                    workStates.filterVisible(data.recommend, hideDownloaded, sfwEnabled)
                        .take(HOME_WARM_RECOMMEND_LIMIT)
                        .map { it.coverUrl }
            }.orEmpty()

            else -> state.illust.data?.let { data ->
                workStates.filterVisible(data.ranking, hideDownloaded, sfwEnabled)
                    .take(HOME_WARM_RANKING_LIMIT)
                    .map { it.coverUrl } +
                    workStates.filterVisible(data.recommend, hideDownloaded, sfwEnabled)
                        .take(HOME_WARM_RECOMMEND_LIMIT)
                        .map { it.coverUrl }
            }.orEmpty()
        }
        coroutineScope {
            coverUrls.filter { it.isNotEmpty() }.distinct().forEach { url ->
                launch { warmCover(url) }
            }
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        PixivCategorySegment(
            selected = state.category,
            onSelect = state::selectCategory,
        )
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 16.dp),
        ) {
            when (state.category) {
                MediaKind.MANGA -> mangaSections(
                    state = state,
                    onOpenAlbum = onOpenAlbum,
                    onOpenRanking = onOpenRanking,
                    onOpenTagSearch = onOpenTagSearch,
                    onRetry = ::loadManga,
                    workStates = workStates,
                    hideDownloaded = hideDownloaded,
                    sfw = sfwEnabled,
                    onCollectTag = { collectTag = it },
                )
                MediaKind.NOVEL -> novelSections(
                    state = state,
                    onOpenAlbum = onOpenNovel,
                    onOpenRanking = onOpenRanking,
                    onOpenTagSearch = onOpenTagSearch,
                    onRetry = ::loadNovel,
                    workStates = workStates,
                    hideDownloaded = hideDownloaded,
                    sfw = sfwEnabled,
                    onCollectTag = { collectTag = it },
                )
                else -> illustSections(
                    state = state,
                    onOpenAlbum = onOpenAlbum,
                    onOpenRanking = onOpenRanking,
                    onOpenTagSearch = onOpenTagSearch,
                    onRetry = ::loadIllust,
                    onRefresh = ::refreshIllust,
                    workStates = workStates,
                    hideDownloaded = hideDownloaded,
                    sfw = sfwEnabled,
                    onCollectTag = { collectTag = it },
                )
            }
        }
    }
    collectTag?.let { tag ->
        TagCollectDialog(tagName = tag, source = "pixiv", onDismiss = { collectTag = null })
    }
}

@Composable
internal fun PixivCategorySegment(
    selected: String,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
    /** 搜索结果页追加「用户」tab；探索页保持三分类不变。 */
    showUserTab: Boolean = false,
) {
    val tabs = mutableListOf(
        MediaKind.ILLUST to stringResource(R.string.pixiv_seg_illust),
        MediaKind.MANGA to stringResource(R.string.pixiv_seg_manga),
        MediaKind.NOVEL to stringResource(R.string.pixiv_seg_novel),
    )
    if (showUserTab) {
        tabs.add(PIXIV_SEARCH_CATEGORY_USERS to stringResource(R.string.pixiv_search_filter_user))
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 8.dp),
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

private fun LazyListScope.illustSections(
    state: PixivExploreState,
    onOpenAlbum: (String) -> Unit,
    onOpenRanking: (String) -> Unit,
    onOpenTagSearch: (String, String) -> Unit,
    onRetry: () -> Unit,
    onRefresh: () -> Unit,
    workStates: LocalWorkStatesData,
    hideDownloaded: Boolean,
    sfw: Boolean = false,
    onCollectTag: (String) -> Unit = {},
) {
    val load = state.illust
    val data = load.data
    if (data == null) {
        item {
            if (load.error != null && !load.loading) {
                HomeErrorBlock(load.error, onRetry)
            } else {
                PixivHomeSkeleton(coverRatio = 3f / 4f, novelRows = false)
            }
        }
        return
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_ranking),
            actionText = stringResource(R.string.pixiv_home_more),
            onAction = { onOpenRanking(MediaKind.ILLUST) },
        )
    }
    val ranking = workStates.filterVisible(data.ranking, hideDownloaded, sfw)
    val recommend = workStates.filterVisible(data.recommend, hideDownloaded, sfw)
    item {
        if (ranking.isEmpty()) {
            EmptySection(stringResource(R.string.pixiv_home_empty_section))
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(ranking, key = { "rank_${it.source}_${it.id}" }) { item ->
                    HorizontalWorkCard(
                        item = item,
                        onClick = { onOpenAlbum(item.id) },
                        width = 148.dp,
                        status = workStates.badgeFor(item),
                    )
                }
            }
        }
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_recommend),
            actionText = stringResource(R.string.pixiv_home_refresh),
            onAction = onRefresh,
            actionLoading = state.illustRefreshing,
        )
    }
    state.illustRefreshError?.let { message ->
        item {
            Text(
                text = stringResource(R.string.pixiv_home_refresh_failed, message),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(bottom = 6.dp),
            )
        }
    }
    if (recommend.isEmpty()) {
        item { EmptySection(stringResource(R.string.pixiv_home_empty_section)) }
    } else {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                recommend.chunked(2).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        row.forEach { item ->
                            ImageFirstWorkCard(
                                item = item,
                                onClick = { onOpenAlbum(item.id) },
                                modifier = Modifier.weight(1f),
                                status = workStates.badgeFor(item),
                            )
                        }
                        if (row.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
        }
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_hot_tags),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
    item {
        val tags = data.popularTags.ifEmpty { data.recommendTags }
        if (tags.isEmpty()) {
            EmptySection(stringResource(R.string.pixiv_home_empty_section))
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tags.forEach { tag ->
                    TagChip(
                        text = tag,
                        onClick = { onOpenTagSearch(tag, MediaKind.ILLUST) },
                        onLongClick = { onCollectTag(tag) },
                    )
                }
            }
        }
    }
    item { Spacer(Modifier.height(8.dp)) }
}

private fun LazyListScope.mangaSections(
    state: PixivExploreState,
    onOpenAlbum: (String) -> Unit,
    onOpenRanking: (String) -> Unit,
    onOpenTagSearch: (String, String) -> Unit,
    onRetry: () -> Unit,
    workStates: LocalWorkStatesData,
    hideDownloaded: Boolean,
    sfw: Boolean = false,
    onCollectTag: (String) -> Unit = {},
) {
    val load = state.manga
    val data = load.data
    if (data == null) {
        item {
            if (load.error != null && !load.loading) {
                HomeErrorBlock(load.error, onRetry)
            } else {
                PixivHomeSkeleton(coverRatio = 3f / 4f, novelRows = false)
            }
        }
        return
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_ranking),
            actionText = stringResource(R.string.pixiv_home_more),
            onAction = { onOpenRanking(MediaKind.MANGA) },
        )
    }
    val ranking = workStates.filterVisible(data.ranking, hideDownloaded, sfw)
    item {
        if (ranking.isEmpty()) {
            EmptySection(stringResource(R.string.pixiv_home_empty_section))
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(ranking, key = { "rank_${it.source}_${it.id}" }) { item ->
                    HorizontalWorkCard(
                        item = item,
                        onClick = { onOpenAlbum(item.id) },
                        width = 148.dp,
                        status = workStates.badgeFor(item),
                    )
                }
            }
        }
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_categories),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
    item {
        if (data.genreTags.isEmpty()) {
            EmptySection(stringResource(R.string.pixiv_home_empty_section))
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                data.genreTags.chunked(4).forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.forEach { tag ->
                            CategoryCell(
                                text = tag.primary.ifEmpty { tag.secondary }.ifEmpty { tag.word },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_editor),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
    item {
        val works = workStates.filterVisible(
            data.editorRecommend.mapNotNull { it.work }.ifEmpty { data.recommend },
            hideDownloaded,
            sfw,
        )
        if (works.isEmpty()) {
            EmptySection(stringResource(R.string.pixiv_home_empty_section))
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(works, key = { "editor_${it.source}_${it.id}" }) { item ->
                    HorizontalWorkCard(
                        item = item,
                        onClick = { onOpenAlbum(item.id) },
                        width = 132.dp,
                        status = workStates.badgeFor(item),
                    )
                }
            }
        }
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_hot_tags),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
    item {
        val tags = data.tags.take(18)
        if (tags.isEmpty()) {
            EmptySection(stringResource(R.string.pixiv_home_empty_section))
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                tags.forEach { group ->
                    TagChip(
                        text = group.tag,
                        onClick = { onOpenTagSearch(group.tag, MediaKind.MANGA) },
                        onLongClick = { onCollectTag(group.tag) },
                    )
                }
            }
        }
    }
    item { Spacer(Modifier.height(8.dp)) }
}

private fun LazyListScope.novelSections(
    state: PixivExploreState,
    onOpenAlbum: (String) -> Unit,
    onOpenRanking: (String) -> Unit,
    onOpenTagSearch: (String, String) -> Unit,
    onRetry: () -> Unit,
    workStates: LocalWorkStatesData,
    hideDownloaded: Boolean,
    sfw: Boolean = false,
    onCollectTag: (String) -> Unit = {},
) {
    val load = state.novel
    val data = load.data
    if (data == null) {
        item {
            if (load.error != null && !load.loading) {
                HomeErrorBlock(load.error, onRetry)
            } else {
                PixivHomeSkeleton(coverRatio = 2f / 3f, novelRows = true)
            }
        }
        return
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_ranking),
            actionText = stringResource(R.string.pixiv_home_more),
            onAction = { onOpenRanking(MediaKind.NOVEL) },
        )
    }
    val ranking = workStates.filterVisible(data.ranking, hideDownloaded, sfw)
    val recommend = workStates.filterVisible(data.recommend, hideDownloaded, sfw)
    val newNovels = workStates.filterVisible(data.newNovels, hideDownloaded, sfw)
    item {
        if (ranking.isEmpty()) {
            EmptySection(stringResource(R.string.pixiv_home_empty_section))
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(ranking, key = { "nrank_${it.source}_${it.id}" }) { item ->
                    NovelRankCard(
                        item = item,
                        onClick = { onOpenAlbum(item.id) },
                        width = 152.dp,
                        status = workStates.badgeFor(item),
                    )
                }
            }
        }
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_recommend),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
    if (recommend.isEmpty()) {
        item { EmptySection(stringResource(R.string.pixiv_home_empty_section)) }
    } else {
        itemsIndexed(
            items = recommend,
            key = { _, item -> "nrec_${item.source}_${item.id}" },
        ) { _, item ->
            NovelRowCard(
                item = item,
                onClick = { onOpenAlbum(item.id) },
                modifier = Modifier.padding(bottom = 10.dp),
                status = workStates.badgeFor(item),
            )
        }
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_new),
            modifier = Modifier.padding(top = 6.dp),
        )
    }
    item {
        if (newNovels.isEmpty()) {
            EmptySection(stringResource(R.string.pixiv_home_empty_section))
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(newNovels, key = { "nnew_${it.source}_${it.id}" }) { item ->
                    NovelNewCard(
                        item = item,
                        onClick = { onOpenAlbum(item.id) },
                        width = 132.dp,
                        status = workStates.badgeFor(item),
                    )
                }
            }
        }
    }
    item {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_home_hot_tags),
            modifier = Modifier.padding(top = 12.dp),
        )
    }
    item {
        if (data.tagList.isEmpty()) {
            EmptySection(stringResource(R.string.pixiv_home_empty_section))
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                data.tagList.forEach { item ->
                    val name = item.translatedName.ifEmpty { item.tag }
                    val count = if (item.novelCount > 0) formatCount(item.novelCount) else null
                    TagChip(
                        text = name,
                        count = count,
                        onClick = { onOpenTagSearch(item.tag, MediaKind.NOVEL) },
                        onLongClick = { onCollectTag(item.tag) },
                    )
                }
            }
        }
    }
    item { Spacer(Modifier.height(8.dp)) }
}

@Composable
private fun HomeErrorBlock(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.pixiv_home_load_failed, message),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = onRetry) {
            Text(stringResource(R.string.btn_retry))
        }
    }
}

@Composable
private fun PixivHomeSkeleton(coverRatio: Float, novelRows: Boolean) {
    Column(modifier = Modifier.fillMaxWidth()) {
        SkeletonBox(Modifier.width(96.dp).height(18.dp))
        Spacer(Modifier.height(10.dp))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            repeat(3) {
                WorkCardSkeleton(
                    width = if (novelRows) 152.dp else 148.dp,
                    coverRatio = coverRatio,
                )
            }
        }
        Spacer(Modifier.height(18.dp))
        SkeletonBox(Modifier.width(120.dp).height(18.dp))
        Spacer(Modifier.height(10.dp))
        if (novelRows) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(3) { NovelRowSkeleton() }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                repeat(2) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        WorkCardSkeleton(Modifier.weight(1f), coverRatio = coverRatio)
                        WorkCardSkeleton(Modifier.weight(1f), coverRatio = coverRatio)
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        SkeletonBox(Modifier.width(96.dp).height(18.dp))
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(4) {
                SkeletonBox(Modifier.width(64.dp).height(28.dp), RoundedCornerShape(50.dp))
            }
        }
    }
}
