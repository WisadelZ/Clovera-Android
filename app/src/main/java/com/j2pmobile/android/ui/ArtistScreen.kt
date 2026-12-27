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

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.PixivArtistTag
import com.j2pmobile.android.R
import com.j2pmobile.android.UserProfile
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.coverTargetPx
import com.j2pmobile.android.ui.components.HideDownloadedChip
import com.j2pmobile.android.ui.components.ImageFirstWorkCard
import com.j2pmobile.android.ui.components.SkeletonBox
import com.j2pmobile.android.ui.components.TagCollectDialog
import com.j2pmobile.android.ui.components.WorkCardSkeleton
import com.j2pmobile.android.ui.components.formatCount
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 头部色块高度（与官方移动网页版 72 一致：头像 84 圆形居中，上移 42 叠在色块下沿）。 */
private val ARTIST_BANNER_HEIGHT = 72.dp
private val ARTIST_AVATAR_SIZE = 84.dp
private val ARTIST_AVATAR_TOP = 30.dp
private val ARTIST_FOLLOW_WIDTH = 240.dp
private val ARTIST_FOLLOW_HEIGHT = 40.dp
private val ARTIST_TAB_WIDTH = 60.dp

/** 主页预览网格条数（官方移动网页版主页只展示 12 格后再给「查看全部」）。 */
private const val ARTIST_HOME_PREVIEW_LIMIT = 12

/** 子页（查看全部 / 插画 / 漫画）每页条数（官方一页 18 格，这里按应用内统一 48 条分页 + 加载更多）。 */
private const val ARTIST_PAGE_LIMIT = 48

/** 个人资料弹窗遮罩（官方 charcoal-modal-background：rgba(0,0,0,0.32)）。 */
private val ARTIST_DIALOG_SCRIM = Color(0x52000000)

/** 标签 chip 底色（官方按标签名取色的粉/蓝/米/绿/紫五色板）。 */
private val ARTIST_TAG_PALETTE = listOf(
    Color(0xFFC87E87),
    Color(0xFF7E9DC8),
    Color(0xFFC8BA7E),
    Color(0xFF7EC8A0),
    Color(0xFFA98DDB),
)

/** 画师页 tab（官方移动网页版：主页 / 插画 / 漫画，按该画师数据出现）。 */
enum class ArtistTab(@StringRes val titleRes: Int) {
    Home(R.string.artist_tab_home),
    Illust(R.string.pixiv_seg_illust),
    Manga(R.string.pixiv_seg_manga),
}

/** 单个视图（主页 / 插画 / 漫画 / 查看全部）的作品流状态。 */
class ArtistFeedState {
    var tag by mutableStateOf("")
    var items by mutableStateOf<List<AlbumItem>>(emptyList())
    var total by mutableStateOf(0)
    var offset by mutableStateOf(0)
    var hasMore by mutableStateOf(false)
    var loading by mutableStateOf(false)
    var loadingMore by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loadMoreError by mutableStateOf<String?>(null)

    /** 已加载完成的「画师|视图|标签」key；与当前 key 不一致时需要重新拉取。 */
    var loadedKey by mutableStateOf("")

    fun reset() {
        tag = ""
        items = emptyList()
        total = 0
        offset = 0
        hasMore = false
        loading = false
        loadingMore = false
        error = null
        loadMoreError = null
        loadedKey = ""
    }
}

/**
 * 画师主页状态：外壳持有，进作品详情再返回时资料的 tab / 列表都不丢（与榜单页同一套做法）。
 */
class ArtistState {
    var uid by mutableStateOf("")
        private set
    var openSeq by mutableStateOf(0)
        private set
    var profile by mutableStateOf<UserProfile?>(null)
    var profileLoading by mutableStateOf(false)
    var profileError by mutableStateOf<String?>(null)
    var hasIllust by mutableStateOf(true)
    var hasManga by mutableStateOf(false)
    var tags by mutableStateOf<List<PixivArtistTag>>(emptyList())
    var tagsError by mutableStateOf<String?>(null)
    var tab by mutableStateOf(ArtistTab.Home)

    val homeFeed = ArtistFeedState()
    val illustFeed = ArtistFeedState()
    val mangaFeed = ArtistFeedState()
    val allFeed = ArtistFeedState()

    private var baseLoadedSeq = -1

    /** 进入/切换画师：换人时清空全部状态并递增序号让在途请求作废；同一画师保留已加载内容。 */
    fun open(id: String) {
        if (uid == id && profile != null) {
            tab = ArtistTab.Home
            return
        }
        uid = id
        openSeq += 1
        profile = null
        profileLoading = true
        profileError = null
        hasIllust = true
        hasManga = false
        tags = emptyList()
        tagsError = null
        tab = ArtistTab.Home
        homeFeed.reset()
        illustFeed.reset()
        mangaFeed.reset()
        allFeed.reset()
        baseLoadedSeq = -1
    }

    fun feed(allWorks: Boolean): ArtistFeedState = when {
        allWorks -> allFeed
        tab == ArtistTab.Illust -> illustFeed
        tab == ArtistTab.Manga -> mangaFeed
        else -> homeFeed
    }

    fun feedKey(allWorks: Boolean): String = when {
        allWorks -> "all"
        tab == ArtistTab.Illust -> "illust"
        tab == ArtistTab.Manga -> "manga"
        else -> "home"
    }

    fun feedCategory(allWorks: Boolean): String = when {
        allWorks -> "illustmanga"
        tab == ArtistTab.Illust -> "illust"
        tab == ArtistTab.Manga -> "manga"
        else -> "illustmanga"
    }

    fun feedLimit(allWorks: Boolean): Int =
        if (!allWorks && tab == ArtistTab.Home) ARTIST_HOME_PREVIEW_LIMIT else ARTIST_PAGE_LIMIT

    fun ensureBaseLoaded(): Boolean = baseLoadedSeq != openSeq

    fun markBaseLoaded() {
        baseLoadedSeq = openSeq
    }
}

/**
 * Pixiv 画师主页（Task 2.13）：版式基准=官方移动网页版做减法 + 应用内 3:4 图像优先卡。
 * 顺序：头像/名字/加关注/已关注/外链/签名+查看个人资料 → tabs（主页/插画/漫画）→ 内容区。
 */
@Composable
fun ArtistScreen(
    state: ArtistState,
    /** true = 「查看全部」子页（混合插画+漫画，标签筛选 + 加载更多，无预览限制）。 */
    allWorks: Boolean,
    onOpenAlbum: (String) -> Unit,
    onOpenAllWorks: () -> Unit,
    modifier: Modifier = Modifier,
    /** 预览用：false 时不联网（由调用方预填 state）。 */
    autoLoad: Boolean = true,
    /** 预览用：首帧直接展开「查看个人资料」弹窗。 */
    initialProfileOpen: Boolean = false,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    onToggleHideDownloaded: (() -> Unit)? = null,
    onPixivError: PixivErrorReporter? = null,
    /** Task 3.9：点击「N 已关注」进入该画师的关注列表（主人裁决 2026-12-25 接通）。 */
    onOpenFollowing: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val feed = state.feed(allWorks)
    val viewKey = state.feedKey(allWorks)
    val expectedKey = "${state.uid}|$viewKey|${feed.tag}"

    if (autoLoad) {
        LaunchedEffect(state.uid, state.openSeq) {
            if (state.uid.isNotBlank() && state.ensureBaseLoaded()) {
                loadArtistBase(state, scope, onPixivError)
            }
        }

        LaunchedEffect(state.uid, state.openSeq, viewKey, feed.tag) {
            if (state.uid.isBlank()) return@LaunchedEffect
            if (feed.loadedKey != expectedKey) {
                loadArtistFeed(state, feed, allWorks, append = false, scope = scope, onPixivError = onPixivError)
            }
        }

        // 资料拿到「是否有插画/漫画」后收敛选中 tab，避免停在已隐藏的分段上
        LaunchedEffect(state.hasIllust, state.hasManga) {
            if (state.tab == ArtistTab.Illust && !state.hasIllust) state.tab = ArtistTab.Home
            if (state.tab == ArtistTab.Manga && !state.hasManga) state.tab = ArtistTab.Home
        }
    }

    var showProfile by remember(state.uid) { mutableStateOf(initialProfileOpen) }
    var statusRes by remember(state.uid) { mutableStateOf(R.string.status_ready) }
    var statusArg by remember(state.uid) { mutableStateOf<String?>(null) }
    var statusKind by remember(state.uid) { mutableStateOf(StatusKind.IDLE) }
    // Task 2.18：标签云长按收藏（点击仍原地筛选）
    var collectTag by remember(state.uid) { mutableStateOf<String?>(null) }
    // Task 4.9：画师订阅开关（本地订阅，与 Pixiv 官方「关注」独立；未登录也可用）
    var subscribed by remember(state.uid) { mutableStateOf(false) }
    var subscribeBusy by remember(state.uid) { mutableStateOf(false) }

    LaunchedEffect(state.uid) {
        if (!autoLoad || state.uid.isBlank()) return@LaunchedEffect
        when (val result = ApiBridge.subscriptionsList()) {
            is ApiResult.Ok -> subscribed = result.value.any {
                it.uid == state.uid && it.source == "pixiv"
            }
            is ApiResult.Err -> Unit
        }
    }

    fun toggleSubscribe() {
        if (subscribeBusy || state.uid.isBlank()) return
        val profile = state.profile
        scope.launch {
            subscribeBusy = true
            val result: ApiResult<*> = if (subscribed) {
                ApiBridge.subscriptionsUnsubscribe(state.uid, "pixiv")
            } else {
                ApiBridge.subscriptionsSubscribe(
                    state.uid,
                    profile?.name.orEmpty(),
                    profile?.avatarUrl.orEmpty().ifBlank { profile?.imageBig.orEmpty() },
                )
            }
            when (result) {
                is ApiResult.Ok -> {
                    subscribed = !subscribed
                    statusRes = if (subscribed) R.string.artist_subscribed else R.string.status_ready
                    statusArg = null
                    statusKind = if (subscribed) StatusKind.OK else StatusKind.IDLE
                }
                is ApiResult.Err -> {
                    statusRes = R.string.artist_subscribe_failed
                    statusArg = null
                    statusKind = StatusKind.ERR
                }
            }
            subscribeBusy = false
        }
    }

    // Task 3.11.2：画师关注/取关（已关注点击先弹确认，再调官方取关接口）
    var followBusy by remember(state.uid) { mutableStateOf(false) }
    var confirmUnfollow by remember(state.uid) { mutableStateOf(false) }

    fun performFollow(follow: Boolean, launchScope: CoroutineScope? = null) {
        val profile = state.profile ?: return
        val uid = state.uid.trim()
        if (uid.isBlank() || followBusy) return
        val launch = launchScope ?: scope
        val previous = profile.followed
        followBusy = true
        state.profile = profile.copy(followed = follow)
        launch.launch {
            val result = if (follow) ApiBridge.pixivFollow(uid) else ApiBridge.pixivUnfollow(uid)
            followBusy = false
            when (result) {
                is ApiResult.Ok -> Unit
                is ApiResult.Err -> {
                    state.profile = state.profile?.copy(followed = previous) ?: profile
                    if (onPixivError != null && isPixivDialogError(result)) {
                        onPixivError.invoke(result) { performFollow(follow, PixivActionScope) }
                    } else {
                        statusRes = R.string.pixiv_follow_failed
                        statusArg = result.message.ifBlank { result.code }
                        statusKind = StatusKind.ERR
                    }
                }
            }
        }
    }

    fun onFollowClick() {
        val profile = state.profile ?: return
        if (state.uid.isBlank() || followBusy) return
        if (profile.followed) confirmUnfollow = true else performFollow(true)
    }

    fun selectTag(tag: String) {
        if (feed.tag == tag) return
        feed.tag = tag
        feed.items = emptyList()
        feed.total = 0
        feed.offset = 0
        feed.hasMore = false
        feed.error = null
        feed.loadMoreError = null
        feed.loading = true
        feed.loadedKey = ""
    }

    fun retryFeed() {
        scope.launch {
            loadArtistFeed(state, feed, allWorks, append = false, scope = scope, onPixivError = onPixivError)
        }
    }

    fun loadMore() {
        if (feed.loadingMore || !feed.hasMore) return
        scope.launch {
            loadArtistFeed(state, feed, allWorks, append = true, scope = scope, onPixivError = onPixivError)
        }
    }

    // 「隐藏已下载」/「Pixiv SFW」：过滤已加载条目；可见不足 6 条且还有更多时自动补页（最多连补 3 页）
    val sfwOn = LocalSfw.current.enabled
    val filterActive = hideDownloaded || sfwOn
    val visibleItems = workStates.filterVisible(feed.items, hideDownloaded, sfwOn)
    var autoFillCount by remember(state.uid, viewKey, feed.tag, hideDownloaded, sfwOn) {
        mutableIntStateOf(0)
    }
    if (autoLoad) {
        LaunchedEffect(
            hideDownloaded, sfwOn, state.uid, viewKey, feed.tag, feed.items,
            feed.hasMore, feed.loading, feed.loadingMore, feed.loadMoreError,
        ) {
            if (!filterActive) return@LaunchedEffect
            if (feed.loading || feed.loadingMore || !feed.hasMore) return@LaunchedEffect
            if (feed.loadMoreError != null) return@LaunchedEffect
            if (visibleItems.size < 6 && autoFillCount < 3) {
                autoFillCount++
                loadMore()
            }
        }

        // 空闲预取：屏幕静止后往后预取最多 3 页（按 offset 推算页号；只预热缓存不改界面状态）
        val feedLimit = state.feedLimit(allWorks)
        val loadedPages = (feed.offset / feedLimit.coerceAtLeast(1)).coerceAtLeast(1)
        IdleListPrefetch(
            currentPage = loadedPages,
            totalPages = if (feed.hasMore) loadedPages + 3 else loadedPages,
            ready = !feed.loading && !feed.loadingMore && feed.loadMoreError == null &&
                feed.items.isNotEmpty(),
            fetchPage = { page ->
                val delta = page - loadedPages
                if (delta <= 0) {
                    null
                } else {
                    val nextOffset = feed.offset + (delta - 1) * feedLimit
                    when (
                        val result = ApiBridge.pixivArtistWorks(
                            uid = state.uid,
                            category = state.feedCategory(allWorks),
                            tag = feed.tag,
                            offset = nextOffset,
                            limit = feedLimit,
                        )
                    ) {
                        is ApiResult.Ok -> result.value.items
                        is ApiResult.Err -> null
                    }
                }
            },
        )
    }

    BackHandler(enabled = showProfile) { showProfile = false }

    Box(modifier = modifier.fillMaxSize()) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(2),
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
                ArtistHeaderBlock(
                    state = state,
                    allWorks = allWorks,
                    onRetryProfile = { scope.launch { loadArtistBase(state, scope, onPixivError) } },
                    onSelectTab = { state.tab = it },
                    onSelectTag = ::selectTag,
                    onFollowClick = ::onFollowClick,
                    followBusy = followBusy,
                    subscribed = subscribed,
                    subscribeBusy = subscribeBusy,
                    onSubscribeClick = ::toggleSubscribe,
                    onOpenProfile = { showProfile = true },
                    onOpenLink = { url -> openPixivUrl(context, url) },
                    onOpenFollowing = onOpenFollowing,
                    statusRes = statusRes,
                    statusArg = statusArg,
                    statusKind = statusKind,
                    hideDownloaded = hideDownloaded,
                    onToggleHideDownloaded = onToggleHideDownloaded,
                    onCollectTag = { collectTag = it },
                )
            }

            when {
                feed.loading && feed.items.isEmpty() -> {
                    items(count = 6, key = { "skeleton_$it" }) { index ->
                        WorkCardSkeleton(modifier = Modifier.artistCardSidePadding(index))
                    }
                }

                feed.error != null && feed.items.isEmpty() -> {
                    item(key = "feed_error", span = { GridItemSpan(maxLineSpan) }) {
                        ArtistFeedError(message = feed.error ?: "", onRetry = ::retryFeed)
                    }
                }

                visibleItems.isEmpty() -> {
                    item(key = "feed_empty", span = { GridItemSpan(maxLineSpan) }) {
                        ArtistEmpty()
                    }
                }

                else -> {
                    itemsIndexed(
                        items = visibleItems,
                        key = { _, item -> "${item.source}|${item.id}" },
                    ) { index, item ->
                        ImageFirstWorkCard(
                            item = item,
                            onClick = { onOpenAlbum(item.id) },
                            modifier = Modifier.artistCardSidePadding(index),
                            status = workStates.badgeFor(item),
                        )
                    }
                }
            }

            // 主页：12 格预览后给全宽「查看全部」（电影官方移动网页版）
            if (!allWorks && state.tab == ArtistTab.Home && feed.items.isNotEmpty()) {
                item(key = "view_all", span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedButton(
                        onClick = onOpenAllWorks,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                            .height(40.dp),
                    ) {
                        Text(stringResource(R.string.artist_view_all), maxLines = 1)
                    }
                }
            }

            if (feed.items.isNotEmpty() && (feed.hasMore || feed.loadMoreError != null)) {
                item(key = "load_more", span = { GridItemSpan(maxLineSpan) }) {
                    ArtistLoadMoreFooter(feed = feed, onLoadMore = ::loadMore)
                }
            }
        }

        if (showProfile) {
            val profile = state.profile
            if (profile != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(ARTIST_DIALOG_SCRIM)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { showProfile = false },
                    contentAlignment = Alignment.Center,
                ) {
                    ArtistProfileDialog(
                        profile = profile,
                        onFollowClick = ::onFollowClick,
                        followBusy = followBusy,
                        onOpenLink = { url -> openPixivUrl(context, url) },
                        onDismiss = { showProfile = false },
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 32.dp),
                    )
                }
            }
        }
    }
    collectTag?.let { tag ->
        TagCollectDialog(tagName = tag, source = "pixiv", onDismiss = { collectTag = null })
    }
    if (confirmUnfollow) {
        AlertDialog(
            onDismissRequest = { confirmUnfollow = false },
            title = { Text(stringResource(R.string.pixiv_unfollow_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.pixiv_unfollow_message,
                        state.profile?.name.orEmpty(),
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnfollow = false
                    performFollow(false)
                }) {
                    Text(stringResource(R.string.pixiv_unfollow_action))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmUnfollow = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

/** 网格两列的外侧留白：卡片列之间保持 10dp，屏幕左右各 12dp（与榜单/搜索结果网格一致）。 */
private fun Modifier.artistCardSidePadding(index: Int): Modifier = this.padding(
    start = if (index % 2 == 0) 12.dp else 0.dp,
    end = if (index % 2 == 1) 12.dp else 0.dp,
)

private suspend fun loadArtistBase(
    state: ArtistState,
    scope: CoroutineScope,
    onPixivError: PixivErrorReporter?,
) {
    val seq = state.openSeq
    val uid = state.uid
    if (uid.isBlank()) return

    state.profileLoading = true
    state.profileError = null
    when (val result = ApiBridge.pixivArtistInfo(uid)) {
        is ApiResult.Ok -> state.profile = result.value
        is ApiResult.Err -> {
            state.profileError = result.message
            onPixivError?.invoke(result) {
                scope.launch { loadArtistBase(state, scope, onPixivError) }
            }
        }
    }
    state.profileLoading = false
    if (seq != state.openSeq) return

    state.tagsError = null
    when (val result = ApiBridge.pixivArtistTags(uid)) {
        is ApiResult.Ok -> state.tags = result.value
        is ApiResult.Err -> {
            state.tagsError = result.message
            onPixivError?.invoke(result) {
                scope.launch { loadArtistBase(state, scope, onPixivError) }
            }
        }
    }
    if (seq != state.openSeq) return

    when (val result = ApiBridge.pixivArtistAllIds(uid)) {
        is ApiResult.Ok -> {
            state.hasIllust = result.value.illustIds.isNotEmpty()
            state.hasManga = result.value.mangaIds.isNotEmpty()
        }
        is ApiResult.Err -> {
            // 拿不到作品分类时保守显示：保留插画 tab、隐藏漫画 tab
            state.hasIllust = true
            state.hasManga = false
            onPixivError?.invoke(result) {
                scope.launch { loadArtistBase(state, scope, onPixivError) }
            }
        }
    }
    state.markBaseLoaded()
}

private suspend fun loadArtistFeed(
    state: ArtistState,
    feed: ArtistFeedState,
    allWorks: Boolean,
    append: Boolean,
    scope: CoroutineScope,
    onPixivError: PixivErrorReporter?,
) {
    val seq = state.openSeq
    val uid = state.uid
    if (uid.isBlank()) return
    val expectedKey = "$uid|${state.feedKey(allWorks)}|${feed.tag}"
    val offset = if (append) feed.offset else 0
    if (append) {
        if (feed.loadingMore) return
        feed.loadingMore = true
        feed.loadMoreError = null
    } else {
        feed.loading = true
        feed.error = null
        feed.loadMoreError = null
        feed.hasMore = false
    }
    val result = ApiBridge.pixivArtistWorks(
        uid = uid,
        category = state.feedCategory(allWorks),
        tag = feed.tag,
        offset = offset,
        limit = state.feedLimit(allWorks),
    )
    if (seq != state.openSeq) {
        if (append) feed.loadingMore = false else feed.loading = false
        return
    }
    when (result) {
        is ApiResult.Ok -> {
            val page = result.value
            feed.items = if (append) {
                (feed.items + page.items).distinctBy { it.id }
            } else {
                page.items
            }
            feed.total = page.total
            feed.offset = offset + page.items.size
            val homePreview = !allWorks && state.tab == ArtistTab.Home
            feed.hasMore = !homePreview && page.hasMore && page.items.isNotEmpty()
            feed.loadedKey = expectedKey
        }

        is ApiResult.Err -> {
            if (append) {
                feed.loadMoreError = result.message
            } else {
                feed.error = result.message
                feed.loadedKey = expectedKey
            }
            onPixivError?.invoke(result) {
                scope.launch { loadArtistFeed(state, feed, allWorks, append, scope, onPixivError) }
            }
        }
    }
    if (append) feed.loadingMore = false else feed.loading = false
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistHeaderBlock(
    state: ArtistState,
    allWorks: Boolean,
    onRetryProfile: () -> Unit,
    onSelectTab: (ArtistTab) -> Unit,
    onSelectTag: (String) -> Unit,
    onFollowClick: () -> Unit,
    followBusy: Boolean = false,
    onOpenProfile: () -> Unit,
    onOpenLink: (String) -> Unit,
    subscribed: Boolean = false,
    subscribeBusy: Boolean = false,
    onSubscribeClick: () -> Unit = {},
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    hideDownloaded: Boolean = false,
    onToggleHideDownloaded: (() -> Unit)? = null,
    onCollectTag: (String) -> Unit = {},
    onOpenFollowing: () -> Unit = {},
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        ArtistHeader(
            state = state,
            onRetry = onRetryProfile,
            onFollowClick = onFollowClick,
            followBusy = followBusy,
            onOpenProfile = onOpenProfile,
            onOpenLink = onOpenLink,
            statusRes = statusRes,
            statusArg = statusArg,
            statusKind = statusKind,
            onOpenFollowing = onOpenFollowing,
            subscribed = subscribed,
            subscribeBusy = subscribeBusy,
            onSubscribeClick = onSubscribeClick,
        )
        if (!allWorks) {
            ArtistTabs(state = state, onSelectTab = onSelectTab)
        }
        if (allWorks || state.tab != ArtistTab.Home) {
            val feed = state.feed(allWorks)
            if (state.tags.isNotEmpty()) {
                ArtistTagRow(
                    tags = state.tags,
                    selectedTag = feed.tag,
                    onSelectTag = onSelectTag,
                    onCollectTag = onCollectTag,
                )
            }
            ArtistCountRow(
                total = feed.total,
                hideDownloaded = hideDownloaded,
                onToggleHideDownloaded = onToggleHideDownloaded,
            )
        } else {
            ArtistSectionHeader(
                total = state.homeFeed.total,
                hideDownloaded = hideDownloaded,
                onToggleHideDownloaded = onToggleHideDownloaded,
            )
        }
    }
}

@Composable
private fun ArtistHeader(
    state: ArtistState,
    onRetry: () -> Unit,
    onFollowClick: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenLink: (String) -> Unit,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    followBusy: Boolean = false,
    onOpenFollowing: () -> Unit = {},
    subscribed: Boolean = false,
    subscribeBusy: Boolean = false,
    onSubscribeClick: () -> Unit = {},
) {
    val profile = state.profile
    val profileError = state.profileError
    Column(modifier = Modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            // 色块背景：官方无封面时是 rgba(0,0,0,0.16) 的浅色块（这里用主题容器色等效）
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(ARTIST_BANNER_HEIGHT)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
            )
            if (profile != null && profile.backgroundUrl.isNotBlank()) {
                CoverImage(
                    url = profile.backgroundUrl,
                    modifier = Modifier.fillMaxWidth().height(ARTIST_BANNER_HEIGHT),
                    maxWidthPx = coverTargetPx(LocalConfiguration.current.screenWidthDp.dp),
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(Modifier.height(ARTIST_AVATAR_TOP))
                when {
                    profile != null -> ArtistAvatar(
                        url = profile.avatarUrl.ifBlank { profile.imageBig },
                        name = profile.name,
                        size = ARTIST_AVATAR_SIZE,
                    )

                    else -> SkeletonBox(
                        modifier = Modifier.size(ARTIST_AVATAR_SIZE),
                        shape = RoundedCornerShape(50),
                    )
                }
                Spacer(Modifier.height(10.dp))
                when {
                    profile != null -> ArtistHeaderBody(
                        profile = profile,
                        onFollowClick = onFollowClick,
                        onOpenProfile = onOpenProfile,
                        onOpenLink = onOpenLink,
                        statusRes = statusRes,
                        statusArg = statusArg,
                        statusKind = statusKind,
                        onOpenFollowing = onOpenFollowing,
                        subscribed = subscribed,
                        subscribeBusy = subscribeBusy,
                        onSubscribeClick = onSubscribeClick,
                        followBusy = followBusy,
                    )

                    profileError != null -> Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(R.string.pixiv_home_load_failed, profileError),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        TextButton(onClick = onRetry) {
                            Text(stringResource(R.string.btn_retry))
                        }
                    }

                    else -> Column(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        SkeletonBox(Modifier.width(120.dp).height(18.dp))
                        Spacer(Modifier.height(12.dp))
                        SkeletonBox(Modifier.width(ARTIST_FOLLOW_WIDTH).height(ARTIST_FOLLOW_HEIGHT))
                        Spacer(Modifier.height(10.dp))
                        SkeletonBox(Modifier.width(72.dp).height(12.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistHeaderBody(
    profile: UserProfile,
    onFollowClick: () -> Unit,
    onOpenProfile: () -> Unit,
    onOpenLink: (String) -> Unit,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    onOpenFollowing: () -> Unit = {},
    subscribed: Boolean = false,
    subscribeBusy: Boolean = false,
    onSubscribeClick: () -> Unit = {},
    followBusy: Boolean = false,
) {
    if (profile.premium) {
        Surface(shape = RoundedCornerShape(50), color = Color(0xB3000000)) {
            Text(
                text = stringResource(R.string.artist_premium),
                color = Color.White,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        Spacer(Modifier.height(4.dp))
    }
    Text(
        text = profile.name.ifBlank { "—" },
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.onSurface,
        textAlign = TextAlign.Center,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(horizontal = 24.dp),
    )
    Spacer(Modifier.height(10.dp))
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (profile.followed) {
            OutlinedButton(
                onClick = onFollowClick,
                enabled = !followBusy,
                modifier = Modifier.width(ARTIST_FOLLOW_WIDTH).height(ARTIST_FOLLOW_HEIGHT),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Text(
                    text = stringResource(R.string.pixiv_follow_state_followed),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        } else {
            Button(
                onClick = onFollowClick,
                enabled = !followBusy,
                modifier = Modifier.width(ARTIST_FOLLOW_WIDTH).height(ARTIST_FOLLOW_HEIGHT),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 16.dp),
            ) {
                Text(
                    text = stringResource(R.string.artist_follow),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        // Task 4.9：订阅开关（本地订阅，与官方关注独立；未登录也可订阅）
        OutlinedButton(
            onClick = onSubscribeClick,
            enabled = !subscribeBusy,
            modifier = Modifier.height(ARTIST_FOLLOW_HEIGHT),
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 14.dp),
        ) {
            Text(
                text = stringResource(
                    if (subscribed) R.string.artist_subscribed else R.string.artist_subscribe
                ),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
    Spacer(Modifier.height(6.dp))
    // 「N 已关注」：官方链接到画师关注列表（Task 3.9 已接通入口，主人裁决 2026-12-25）
    Text(
        text = stringResource(R.string.artist_following, formatCount(profile.following)),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .clickable(onClick = onOpenFollowing)
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
    if (statusKind != StatusKind.IDLE) {
        StatusLine(
            res = statusRes,
            arg = statusArg,
            kind = statusKind,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp),
        )
    }
    val links = remember(profile) { artistLinks(profile) }
    if (links.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            links.forEach { (label, url) ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable { onOpenLink(url) },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_open_in_new),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(12.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
    val comment = profile.comment.trim()
    if (comment.isNotEmpty()) {
        Spacer(Modifier.height(10.dp))
        Text(
            text = comment,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        )
    }
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp),
        horizontalArrangement = Arrangement.End,
    ) {
        Text(
            text = stringResource(R.string.artist_profile),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .clip(RoundedCornerShape(4.dp))
                .clickable(onClick = onOpenProfile)
                .padding(horizontal = 4.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun ArtistAvatar(
    url: String,
    name: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.size(size),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.secondaryContainer,
        border = BorderStroke(2.dp, MaterialTheme.colorScheme.surface),
    ) {
        if (url.isNotBlank()) {
            CoverImage(
                url = url,
                modifier = Modifier.fillMaxSize().clip(CircleShape),
                maxWidthPx = coverTargetPx(size),
                avatar = true,
            )
        } else {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = name.trim().take(1).ifEmpty { "?" },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
        }
    }
}

@Composable
private fun ArtistTabs(state: ArtistState, onSelectTab: (ArtistTab) -> Unit) {
    val tabs = buildList {
        add(ArtistTab.Home)
        if (state.hasIllust) add(ArtistTab.Illust)
        if (state.hasManga) add(ArtistTab.Manga)
    }
    Row(
        modifier = Modifier.fillMaxWidth().height(48.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { tab ->
            val selected = state.tab == tab
            Box(
                modifier = Modifier
                    .width(ARTIST_TAB_WIDTH)
                    .fillMaxHeight()
                    .clickable { onSelectTab(tab) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(tab.titleRes),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                    color = if (selected) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = 1,
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ArtistTagRow(
    tags: List<PixivArtistTag>,
    selectedTag: String,
    onSelectTag: (String) -> Unit,
    onCollectTag: (String) -> Unit = {},
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tags.forEach { tag ->
            val selected = tag.tag == selectedTag
            val bg = ARTIST_TAG_PALETTE[Math.floorMod(tag.tag.hashCode(), ARTIST_TAG_PALETTE.size)]
            val shape = RoundedCornerShape(6.dp)
            Column(
                modifier = Modifier
                    .clip(shape)
                    .background(bg)
                    .then(
                        if (selected) {
                            Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, shape)
                        } else {
                            Modifier
                        }
                    )
                    // 主人裁决⑩：原地筛选，再点一次已选中的 chip 取消回到全部
                    // Task 2.18：长按收藏该标签（来源 pixiv）
                    .combinedClickable(
                        onClick = { onSelectTag(if (selected) "" else tag.tag) },
                        onLongClick = { onCollectTag(tag.tag) },
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = tag.tag,
                    color = Color.White,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
                if (tag.translated.isNotBlank()) {
                    Text(
                        text = tag.translated,
                        color = Color.White.copy(alpha = 0.88f),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun ArtistCountRow(
    total: Int,
    modifier: Modifier = Modifier,
    hideDownloaded: Boolean = false,
    onToggleHideDownloaded: (() -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(
                text = formatCount(total),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        if (onToggleHideDownloaded != null) {
            Spacer(Modifier.weight(1f))
            HideDownloadedChip(checked = hideDownloaded, onToggle = onToggleHideDownloaded)
        }
    }
}

@Composable
private fun ArtistSectionHeader(
    total: Int,
    hideDownloaded: Boolean = false,
    onToggleHideDownloaded: (() -> Unit)? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.artist_works_section),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(
                text = formatCount(total),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 1.dp),
            )
        }
        if (onToggleHideDownloaded != null) {
            Spacer(Modifier.weight(1f))
            HideDownloadedChip(checked = hideDownloaded, onToggle = onToggleHideDownloaded)
        }
    }
}

@Composable
private fun ArtistLoadMoreFooter(feed: ArtistFeedState, onLoadMore: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (feed.loadMoreError != null) {
            Text(
                text = stringResource(R.string.pixiv_home_load_failed, feed.loadMoreError ?: ""),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
        }
        if (feed.hasMore) {
            OutlinedButton(onClick = onLoadMore, enabled = !feed.loadingMore) {
                if (feed.loadingMore) {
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

@Composable
private fun ArtistFeedError(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(R.string.pixiv_home_load_failed, message),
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
private fun ArtistEmpty() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = stringResource(R.string.artist_empty),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 「查看个人资料」居中弹窗（官方实测行为）：画师公开资料 = 名字 / 加关注 / 完整签名 /
 * 性别·生日·地区·职业等公开属性 / 外链；点遮罩或 × 关闭。
 */
@Composable
private fun ArtistProfileDialog(
    profile: UserProfile,
    onFollowClick: () -> Unit,
    followBusy: Boolean = false,
    onOpenLink: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val links = remember(profile) { artistLinks(profile) }
    val region = remember(profile) { (profile.region["name"] as? String).orEmpty() }
    val rows = buildList {
        if (profile.gender.isNotBlank()) {
            add(stringResource(R.string.artist_profile_gender) to profile.gender)
        }
        if (profile.birthDay.isNotBlank()) {
            add(stringResource(R.string.artist_profile_birthday) to profile.birthDay)
        }
        if (region.isNotBlank()) {
            add(stringResource(R.string.artist_profile_region) to region)
        }
        if (profile.job.isNotBlank()) {
            add(stringResource(R.string.artist_profile_job) to profile.job)
        }
    }
    Surface(
        modifier = modifier.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null,
        ) { },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        shadowElevation = 12.dp,
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ArtistAvatar(
                    url = profile.avatarUrl.ifBlank { profile.imageBig },
                    name = profile.name,
                    size = 44.dp,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = profile.name.ifBlank { "—" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.btn_close),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            if (profile.followed) {
                OutlinedButton(
                    onClick = onFollowClick,
                    enabled = !followBusy,
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        text = stringResource(R.string.pixiv_follow_state_followed),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            } else {
                Button(
                    onClick = onFollowClick,
                    enabled = !followBusy,
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                    shape = RoundedCornerShape(50),
                ) {
                    Text(
                        text = stringResource(R.string.artist_follow),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            if (profile.comment.isNotBlank()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = profile.comment.trim(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
            if (rows.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Spacer(Modifier.height(8.dp))
                rows.forEach { (label, value) ->
                    Row(modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.width(88.dp),
                        )
                        Text(
                            text = value,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
            if (links.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f))
                Spacer(Modifier.height(10.dp))
                Text(
                    text = stringResource(R.string.artist_profile_links),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.height(6.dp))
                links.forEach { (label, url) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .clickable { onOpenLink(url) }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = url,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_open_in_new),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }
        }
    }
}

/** 画师外链：webpage（个人主页）+ social（twitter / instagram 等）统一成「标签 + URL」。 */
private fun artistLinks(profile: UserProfile): List<Pair<String, String>> {
    val out = ArrayList<Pair<String, String>>()
    val webpage = profile.webpage.trim()
    if (webpage.startsWith("http")) out.add(urlHostLabel(webpage) to webpage)
    profile.social.forEach { (key, value) ->
        val url = when (value) {
            is Map<*, *> -> (value["url"] as? String).orEmpty()
            is String -> value
            else -> ""
        }.trim()
        if (url.startsWith("http")) {
            val label = key.trim().replaceFirstChar { it.uppercase() }.ifEmpty { urlHostLabel(url) }
            out.add(label to url)
        }
    }
    return out
}

private fun urlHostLabel(url: String): String = runCatching {
    java.net.URI(url).host?.removePrefix("www.") ?: url
}.getOrDefault(url)
