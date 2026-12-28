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
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.NovelDetailData
import com.j2pmobile.android.R
import com.j2pmobile.android.TagRef
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.coverTargetPx
import com.j2pmobile.android.ui.components.SkeletonBox
import com.j2pmobile.android.ui.components.TagCollectDialog
import com.j2pmobile.android.ui.components.WorkCardSkeleton
import com.j2pmobile.android.ui.components.WorkStatusBadge
import com.j2pmobile.android.ui.components.formatCount
import com.j2pmobile.android.ui.components.readingMinutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 小说详情头部封面（2:3，与官方居中封面 / 草稿草稿封面比例一致）。 */
private val NOVEL_COVER_WIDTH = 110.dp
private val NOVEL_COVER_HEIGHT = 165.dp

/** 作者卡作品缩略图与相关小说卡宽度。 */
private val NOVEL_AUTHOR_THUMB = 112.dp
private val NOVEL_RELATED_CARD_WIDTH = 116.dp

/**
 * 小说系列导航数据（`seriesNavData` 的界面投影）。
 *
 * 官方接口字段（2026-12-25 实测）：`seriesId/title/order/prev/next`，其中 `prev`/`next`
 * 为 `{id, title, order, available}` 或 `null`。
 */
internal data class NovelSeriesNav(
    val seriesId: String = "",
    val title: String = "",
    val order: Int = 0,
    val prevId: String = "",
    val prevTitle: String = "",
    val prevOrder: Int = 0,
    val nextId: String = "",
    val nextTitle: String = "",
    val nextOrder: Int = 0,
)

internal fun NovelDetailData.seriesNav(): NovelSeriesNav? {
    val raw = extra["series_nav"] as? Map<*, *> ?: return null
    val title = raw["title"]?.toString().orEmpty()
    val seriesId = raw["seriesId"]?.toString().orEmpty()
    if (title.isBlank() && seriesId.isBlank()) return null
    fun neighbor(key: String): Triple<String, String, Int> {
        val map = raw[key] as? Map<*, *> ?: return Triple("", "", 0)
        if (map["available"] == false) return Triple("", "", 0)
        return Triple(
            map["id"]?.toString().orEmpty(),
            map["title"]?.toString().orEmpty(),
            (map["order"] as? Number)?.toInt() ?: 0,
        )
    }
    val (prevId, prevTitle, prevOrder) = neighbor("prev")
    val (nextId, nextTitle, nextOrder) = neighbor("next")
    return NovelSeriesNav(
        seriesId = seriesId,
        title = title,
        order = (raw["order"] as? Number)?.toInt() ?: 0,
        prevId = prevId,
        prevTitle = prevTitle,
        prevOrder = prevOrder,
        nextId = nextId,
        nextTitle = nextTitle,
        nextOrder = nextOrder,
    )
}

internal fun NovelDetailData.extraInt(key: String): Int = when (val value = extra[key]) {
    is Number -> value.toInt()
    is String -> value.toIntOrNull() ?: 0
    else -> 0
}

/** 正文/登录门控：`isLoginOnly` 或 `xRestrict>0` 且服务端没给正文时视为需登录。 */
internal fun NovelDetailData.isLoginGated(): Boolean =
    (isLoginOnly || isR18) && content.isBlank() && blocks.isEmpty()

internal fun NovelDetailData.hasContent(): Boolean = content.isNotBlank() || blocks.isNotEmpty()

/**
 * 小说详情页（有状态外壳）：取详情（缓存键 `novel|id`）、相关小说、作者资料与作品，
 * 写浏览历史（`source=pixiv`），再把数据交给纯展示层 [NovelDetailContent]。
 */
@Composable
fun NovelDetailScreen(
    novelId: String,
    cache: PageCache,
    onOpenReader: () -> Unit,
    onOpenNovel: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onPixivTag: (String, String) -> Unit,
    /** 「查看系列」（Task 5.3）：进入系列页（系列 ID）。 */
    onOpenSeries: (String) -> Unit = {},
    /** 详情标题加载后回传给外壳（顶栏 / 阅读器标题用）。 */
    onTitleChange: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    onSfwBlockedCancel: () -> Unit = {},
    /** 统一错误回退弹窗上报（Task 3.4）：小说详情页在线加载错误上报。 */
    onPixivError: PixivErrorReporter? = null,
    /** 收藏（点赞）/书签/关注写操作成功后刷新本地状态角标（Task 3.11）。 */
    onLocalStatesChanged: () -> Unit = {},
    /** 「查看更多」进独立评论页（Task 3.14）：参数为评论类型（illust/novel）与作品 ID。 */
    onOpenComments: (String, String) -> Unit = { _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val sfw = LocalSfw.current
    val cacheKey = "novel|$novelId"

    val cachedDetail = remember(cacheKey) { cache.novel(cacheKey) }
    var loading by remember(cacheKey) { mutableStateOf(cachedDetail == null) }
    var detail by remember(cacheKey) { mutableStateOf(cachedDetail) }
    var loadError by remember(cacheKey) { mutableStateOf<String?>(null) }

    var related by remember(cacheKey) {
        mutableStateOf(PixivHomeLoad<List<AlbumItem>>(loading = true))
    }
    var authorWorks by remember(cacheKey) {
        mutableStateOf(PixivHomeLoad<List<AlbumItem>>(loading = false))
    }
    var authorAvatar by remember(cacheKey) { mutableStateOf("") }
    // Task 3.14 / H10-7：评论区（只读，前 3 条根评论 +「查看更多」进独立评论页）
    // 首帧从 PageCache 恢复（key pixiv|novel|id），后台静默刷新失败保留旧值
    val commentCacheKey = remember(cacheKey) { pixivCommentCacheKey("novel", novelId) }
    val cachedCommentEntry = remember(cacheKey) { cache.pixivComments(commentCacheKey) }
    var comments by remember(cacheKey) {
        mutableStateOf(
            cachedPixivCommentsState(cachedCommentEntry, PIXIV_COMMENT_DETAIL_LIMIT)
                ?: PixivCommentsState()
        )
    }

    var statusRes by remember(cacheKey) { mutableStateOf(R.string.status_ready) }
    var statusArg by remember(cacheKey) { mutableStateOf<String?>(null) }
    var statusKind by remember(cacheKey) { mutableStateOf(StatusKind.IDLE) }
    // 待读状态（Task 2.17：小说详情「加入待读 ↔ 移出待读」双态按钮）
    var inLater by remember(cacheKey) { mutableStateOf(false) }
    // Task 2.18：小说标签长按收藏（弹收藏夹选择弹窗，点击仍跳标签搜索）
    var collectTag by remember(cacheKey) { mutableStateOf<String?>(null) }
    // Task 3.11：收藏（点赞）/ 书签 / 作者关注 写操作状态
    var writeBusy by remember(cacheKey) { mutableStateOf(false) }
    var followBusy by remember(cacheKey) { mutableStateOf(false) }
    var confirmUnfollow by remember(cacheKey) { mutableStateOf(false) }
    val novelRevision = cache.novelRevision
    val authorUid = detail?.authorId.orEmpty()
    val authorFollowed = cache.followState[authorUid] ?: false
    LaunchedEffect(cacheKey, novelRevision) {
        val latest = cache.novel(cacheKey) ?: return@LaunchedEffect
        if (latest !== detail) detail = latest
    }

    fun setStatus(res: Int, kind: StatusKind, arg: String? = null) {
        statusRes = res
        statusArg = arg
        statusKind = kind
    }

    fun toggleLater() {
        scope.launch {
            if (inLater) {
                when (val result = ApiBridge.laterRemove(novelId, "pixiv")) {
                    is ApiResult.Ok -> {
                        inLater = false
                        setStatus(R.string.shelf_removed, StatusKind.OK)
                    }

                    is ApiResult.Err -> setStatus(
                        R.string.status_error_hint, StatusKind.ERR, result.message
                    )
                }
            } else {
                val info = detail
                when (
                    val result = ApiBridge.laterAdd(
                        albumId = novelId,
                        name = info?.title.orEmpty(),
                        author = info?.author.orEmpty(),
                        coverUrl = info?.coverUrl.orEmpty(),
                        kind = MediaKind.NOVEL,
                        source = "pixiv",
                        r18 = info?.isR18 == true,
                    )
                ) {
                    is ApiResult.Ok -> inLater = true
                    is ApiResult.Err -> setStatus(
                        R.string.status_error_hint, StatusKind.ERR, result.message
                    )
                }
            }
        }
    }

    LaunchedEffect(cacheKey) {
        when (val result = ApiBridge.laterKeys()) {
            is ApiResult.Ok -> inLater = result.value.contains("pixiv|$novelId")
            is ApiResult.Err -> Unit
        }
    }

    fun applyDetail(next: NovelDetailData) {
        detail = next
        cache.putNovel(cacheKey, next)
    }

    fun handleWriteError(err: ApiResult.Err, retry: () -> Unit, failRes: Int) {
        if (onPixivError != null && isPixivDialogError(err)) {
            onPixivError.invoke(err) { retry() }
        } else {
            setStatus(failRes, StatusKind.ERR, err.message.ifBlank { err.code })
        }
    }

    fun performLike(launchScope: CoroutineScope? = null) {
        val cur = detail ?: return
        if (writeBusy || cur.extra["liked"] == true) return
        val launch = launchScope ?: scope
        writeBusy = true
        applyDetail(
            cur.copy(
                extra = cur.extra + ("liked" to true) +
                    ("like_count" to (cur.extraInt("like_count") + 1))
            )
        )
        launch.launch {
            val result = ApiBridge.pixivLike("novel", novelId)
            writeBusy = false
            when (result) {
                is ApiResult.Ok -> {
                    val count = result.value.likeCount
                    if (count > 0) {
                        val latest = detail
                        if (latest != null && latest.extra["liked"] == true) {
                            applyDetail(latest.copy(extra = latest.extra + ("like_count" to count)))
                        }
                    }
                    onLocalStatesChanged()
                }

                is ApiResult.Err -> {
                    applyDetail(cur)
                    handleWriteError(
                        result,
                        retry = { performLike(PixivActionScope) },
                        failRes = R.string.pixiv_like_failed,
                    )
                }
            }
        }
    }

    fun performBookmarkToggle(launchScope: CoroutineScope? = null) {
        val cur = detail ?: return
        if (writeBusy) return
        val launch = launchScope ?: scope
        val bookmarked = cur.extra["bookmarked"] == true
        val bookmarkId = cur.extra["bookmark_id"]?.toString().orEmpty().trim()
        val count = cur.extraInt("bookmark_count")
        writeBusy = true
        if (bookmarked) {
            if (bookmarkId.isEmpty()) {
                writeBusy = false
                setStatus(R.string.pixiv_novel_bookmark_id_missing, StatusKind.ERR)
                return
            }
            applyDetail(
                cur.copy(
                    extra = cur.extra + ("bookmarked" to false) +
                        ("bookmark_id" to "") + ("bookmark_count" to (count - 1).coerceAtLeast(0))
                )
            )
            launch.launch {
                val result = ApiBridge.pixivBookmarkDelete("novel", novelId, bookmarkId)
                writeBusy = false
                when (result) {
                    is ApiResult.Ok -> onLocalStatesChanged()
                    is ApiResult.Err -> {
                        applyDetail(cur)
                        handleWriteError(
                            result,
                            retry = { performBookmarkToggle(PixivActionScope) },
                            failRes = R.string.pixiv_novel_bookmark_failed,
                        )
                    }
                }
            }
        } else {
            applyDetail(
                cur.copy(
                    extra = cur.extra + ("bookmarked" to true) + ("bookmark_count" to (count + 1))
                )
            )
            launch.launch {
                val result = ApiBridge.pixivBookmarkAdd("novel", novelId)
                writeBusy = false
                when (result) {
                    is ApiResult.Ok -> {
                        val bid = result.value.bookmarkId
                        if (bid.isNotBlank()) {
                            val latest = detail
                            if (latest != null && latest.extra["bookmarked"] == true) {
                                applyDetail(latest.copy(extra = latest.extra + ("bookmark_id" to bid)))
                            }
                        }
                        onLocalStatesChanged()
                    }

                    is ApiResult.Err -> {
                        applyDetail(cur)
                        handleWriteError(
                            result,
                            retry = { performBookmarkToggle(PixivActionScope) },
                            failRes = R.string.pixiv_novel_bookmark_failed,
                        )
                    }
                }
            }
        }
    }

    fun performFollow(follow: Boolean, launchScope: CoroutineScope? = null) {
        val uid = detail?.authorId?.trim().orEmpty()
        if (uid.isBlank() || followBusy) return
        val launch = launchScope ?: scope
        val previous = authorFollowed
        followBusy = true
        cache.setFollowed(uid, follow)
        launch.launch {
            val result = if (follow) ApiBridge.pixivFollow(uid) else ApiBridge.pixivUnfollow(uid)
            followBusy = false
            when (result) {
                is ApiResult.Ok -> onLocalStatesChanged()
                is ApiResult.Err -> {
                    cache.setFollowed(uid, previous)
                    handleWriteError(
                        result,
                        retry = { performFollow(follow, PixivActionScope) },
                        failRes = R.string.pixiv_follow_failed,
                    )
                }
            }
        }
    }

    fun onAuthorFollowClick() {
        val uid = detail?.authorId?.trim().orEmpty()
        if (uid.isBlank() || followBusy) return
        if (authorFollowed) confirmUnfollow = true else performFollow(true)
    }

    fun loadDetailFromNetwork() {
        scope.launch {
            loading = true
            loadError = null
            when (val result = ApiBridge.novelDetail(novelId, "pixiv")) {
                is ApiResult.Ok -> {
                    detail = result.value
                    cache.putNovel(cacheKey, result.value)
                    onTitleChange(result.value.title)
                    ApiBridge.historyAdd(
                        novelId, result.value.title, result.value.author, "pixiv",
                        result.value.coverUrl, MediaKind.NOVEL,
                        r18 = result.value.isR18,
                    )
                }

                is ApiResult.Err -> {
                    loadError = result.message
                    onPixivError?.invoke(result) { loadDetailFromNetwork() }
                }
            }
            loading = false
        }
    }

    fun loadRelated() {
        scope.launch {
            related = PixivHomeLoad(loading = true)
            when (val result = ApiBridge.pixivRecommend("novel", novelId, limit = 10)) {
                is ApiResult.Ok -> {
                    val items = result.value.items
                        .filter { it.id != novelId && !(sfw.enabled && it.source == "pixiv" && it.r18) }
                        .distinctBy { it.id }
                        .take(10)
                    related = PixivHomeLoad(data = items)
                }

                is ApiResult.Err -> {
                    related = PixivHomeLoad(error = result.message)
                    onPixivError?.invoke(result) { loadRelated() }
                }
            }
        }
    }

    fun loadAuthor(uid: String) {
        scope.launch {
            when (val result = ApiBridge.pixivArtistInfo(uid)) {
                is ApiResult.Ok -> {
                    authorAvatar = result.value.avatarUrl.ifBlank { result.value.imageBig }
                    if (!cache.followState.containsKey(uid)) {
                        cache.setFollowed(uid, result.value.followed)
                    }
                }

                is ApiResult.Err -> Unit
            }
        }
        scope.launch {
            authorWorks = PixivHomeLoad(loading = true)
            when (
                val result = ApiBridge.pixivArtistWorks(
                    uid = uid,
                    category = "novels",
                    tag = "",
                    offset = 0,
                    limit = 8,
                )
            ) {
                is ApiResult.Ok -> {
                    val items = result.value.items
                        .filter { it.id != novelId && !(sfw.enabled && it.source == "pixiv" && it.r18) }
                        .distinctBy { it.id }
                        .take(4)
                    authorWorks = PixivHomeLoad(data = items)
                }

                is ApiResult.Err -> {
                    authorWorks = PixivHomeLoad(error = result.message)
                    onPixivError?.invoke(result) { loadAuthor(uid) }
                }
            }
        }
    }

    /** 评论区（Task 3.14 / H10-7）：首屏前 3 条根评论；网络错误自动重试一次；成功写回 PageCache。 */
    fun loadComments(autoDepth: Int = 0) {
        scope.launch {
            val append = autoDepth > 0
            val hadItems = comments.items.isNotEmpty()
            comments = if (append) {
                comments.copy(loadingMore = true, error = null)
            } else {
                comments.copy(loading = comments.items.isEmpty(), error = null)
            }
            val offset = if (append) comments.nextOffset else 0
            when (
                val result = fetchPixivCommentsWithRetry(
                    "novel", novelId, offset, PIXIV_COMMENT_DETAIL_LIMIT
                )
            ) {
                is ApiResult.Ok -> {
                    val page = result.value
                    val (merged, mergedOffset) = if (append) {
                        (comments.items + page.items) to page.offset
                    } else {
                        mergePixivCommentsFirstPage(comments.items, page, comments.nextOffset)
                    }
                    comments = comments.copy(
                        items = merged,
                        hasNext = page.hasNext,
                        nextOffset = mergedOffset,
                        loading = false,
                        loadingMore = false,
                        loaded = true,
                        error = null,
                    )
                    cache.putPixivComments(
                        commentCacheKey,
                        PixivCommentsCache(merged, page.hasNext, mergedOffset),
                    )
                    val visibleNow = filterPixivComments(merged, sfw.enabled)
                    if (sfw.enabled && visibleNow.size < PIXIV_COMMENT_DETAIL_LIMIT && page.hasNext &&
                        page.items.isNotEmpty() && autoDepth < 5
                    ) {
                        loadComments(autoDepth + 1)
                    }
                }

                is ApiResult.Err -> {
                    if (!append && hadItems) {
                        // 后台静默刷新失败：保留缓存旧值，不弹错也不清空
                        comments = comments.copy(
                            loading = false, loadingMore = false, error = null
                        )
                    } else {
                        comments = comments.copy(
                            loading = false, loadingMore = false, error = result.message
                        )
                        onPixivError?.invoke(result) { loadComments() }
                    }
                }
            }
        }
    }

    LaunchedEffect(cacheKey) {
        val cached = cachedDetail
        if (cached != null) {
            onTitleChange(cached.title)
            ApiBridge.historyAdd(
                novelId, cached.title, cached.author, "pixiv", cached.coverUrl, MediaKind.NOVEL,
                r18 = cached.isR18,
            )
        } else {
            loadDetailFromNetwork()
        }
    }

    LaunchedEffect(cacheKey) { loadRelated() }

    LaunchedEffect(cacheKey) { loadComments() }

    LaunchedEffect(cacheKey, detail?.authorId) {
        val uid = detail?.authorId.orEmpty()
        if (uid.isBlank()) {
            authorWorks = PixivHomeLoad(loading = false)
        } else {
            loadAuthor(uid)
        }
    }

    val current = detail
    val sfwKey = "pixiv|$novelId"
    val sfwBlocked = current != null && current.isR18 && sfw.enabled && sfw.allowedKey != sfwKey
    LaunchedEffect(sfwBlocked, current?.isR18) {
        if (sfwBlocked) {
            sfw.pending = SfwPending(
                sfwKey,
                current?.title.orEmpty(),
                onAllow = {},
                onCancel = onSfwBlockedCancel,
            )
        }
    }
    when {
        loading && current == null -> NovelDetailLoading(modifier.fillMaxSize())
        current == null -> NovelDetailError(
            message = loadError,
            onRetry = ::loadDetailFromNetwork,
            modifier = modifier.fillMaxSize(),
        )

        sfwBlocked -> NovelDetailLoading(modifier.fillMaxSize())

        else -> NovelDetailContent(
            detail = current,
            related = related,
            authorWorks = authorWorks,
            authorAvatar = authorAvatar,
            onRetryRelated = ::loadRelated,
            onRetryAuthorWorks = {
                if (current.authorId.isNotBlank()) loadAuthor(current.authorId)
            },
            onOpenReader = onOpenReader,
            onOpenNovel = onOpenNovel,
            onOpenArtist = onOpenArtist,
            onOpenPixivTag = onPixivTag,
            onOpenSeries = onOpenSeries,
            onFavoriteClick = { performLike() },
            onBookmarkClick = { performBookmarkToggle() },
            onFollowClick = ::onAuthorFollowClick,
            liked = current.extra["liked"] == true,
            bookmarked = current.extra["bookmarked"] == true,
            following = authorFollowed,
            writeBusy = writeBusy,
            followBusy = followBusy,
            statusRes = statusRes,
            statusArg = statusArg,
            statusKind = statusKind,
            modifier = modifier,
            workStates = workStates,
            hideDownloaded = hideDownloaded,
            inLater = inLater,
            onToggleLater = { toggleLater() },
            onTagLongClick = { collectTag = it },
            comments = comments,
            onRetryComments = { loadComments() },
            onOpenComments = { onOpenComments("novel", novelId) },
        )
    }
    collectTag?.let { tag ->
        TagCollectDialog(tagName = tag, source = "pixiv", onDismiss = { collectTag = null })
    }
    if (confirmUnfollow) {
        AlertDialog(
            onDismissRequest = { confirmUnfollow = false },
            title = { Text(stringResource(R.string.pixiv_unfollow_title)) },
            text = { Text(stringResource(R.string.pixiv_unfollow_message, detail?.author.orEmpty())) },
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

/**
 * 小说详情纯展示层（无网络调用，便于 Roborazzi 预览用静态数据渲染）。
 *
 * 头部按主人裁决④参照 JM 详情版式简单适配（左封面 2:3 + 右标题/作者/元信息/统计/日期 →
 * 「开始阅读」主按钮 → 收藏/书签 → 标签 → 简介）；底部按裁决③官方顺序 + 减法：
 * 系列导航卡 → 作者卡（头像/名字/加关注）+ 作者作品 → 评论占位 → 相关小说（2:3 横卡）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NovelDetailContent(
    detail: NovelDetailData,
    related: PixivHomeLoad<List<AlbumItem>>,
    authorWorks: PixivHomeLoad<List<AlbumItem>>,
    authorAvatar: String,
    onRetryRelated: () -> Unit,
    onRetryAuthorWorks: () -> Unit,
    onOpenReader: () -> Unit,
    onOpenNovel: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenPixivTag: (String, String) -> Unit,
    onFavoriteClick: () -> Unit,
    onBookmarkClick: () -> Unit,
    onFollowClick: () -> Unit,
    liked: Boolean = false,
    bookmarked: Boolean = false,
    following: Boolean = false,
    writeBusy: Boolean = false,
    followBusy: Boolean = false,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    inLater: Boolean = false,
    onToggleLater: () -> Unit = {},
    /** Task 2.18：标签长按收藏（点标签仍走 `onOpenPixivTag`）。 */
    onTagLongClick: (String) -> Unit = {},
    /** Task 5.3：「查看系列」进入系列页。 */
    onOpenSeries: (String) -> Unit = {},
    /** Task 3.14：评论区状态与入口（前 3 条根评论 +「查看更多」）。 */
    comments: PixivCommentsState = PixivCommentsState(),
    onRetryComments: () -> Unit = {},
    onOpenComments: () -> Unit = {},
) {
    val gated = detail.isLoginGated()
    val series = remember(detail) { detail.seriesNav() }
    val artistClickable = detail.authorId.isNotBlank()
    val dividerColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ---------------- 头部（JM 详情版式适配小说） ----------------
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CoverImage(
                url = detail.coverUrl,
                modifier = Modifier
                    .width(NOVEL_COVER_WIDTH)
                    .height(NOVEL_COVER_HEIGHT)
                    .clip(RoundedCornerShape(6.dp)),
            )
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = detail.title.ifBlank { "—" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                // 作者行：头像 + 名字，点击进画师主页
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .clickable(enabled = artistClickable) { onOpenArtist(detail.authorId) },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    NovelAuthorAvatar(
                        url = authorAvatar,
                        name = detail.author,
                        authorId = detail.authorId,
                        size = 22.dp,
                    )
                    Text(
                        text = detail.author.ifBlank { "—" },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                // 元信息：字数 · 阅读时长
                val minutes = readingMinutes(detail.readingTime)
                val words = maxOf(detail.textCount, detail.wordCount)
                val meta = when {
                    words > 0 && minutes > 0 -> stringResource(
                        R.string.pixiv_novel_meta, formatCount(words), minutes
                    )
                    words > 0 -> stringResource(R.string.pixiv_novel_words_label, formatCount(words))
                    minutes > 0 -> stringResource(R.string.pixiv_novel_reading, minutes)
                    else -> ""
                }
                if (meta.isNotBlank()) {
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // 统计：点赞 / 收藏 / 浏览
                val likes = detail.extraInt("like_count")
                val bookmarks = detail.extraInt("bookmark_count")
                val views = detail.extraInt("view_count")
                if (likes > 0 || bookmarks > 0 || views > 0) {
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        if (likes > 0) {
                            NovelMetaItem(
                                label = stringResource(R.string.pixiv_detail_likes_label),
                                value = formatCount(likes),
                            )
                        }
                        if (bookmarks > 0) {
                            NovelMetaItem(
                                label = stringResource(R.string.btn_favorite),
                                value = formatCount(bookmarks),
                            )
                        }
                        if (views > 0) {
                            NovelMetaItem(
                                label = stringResource(R.string.pixiv_detail_views_label),
                                value = formatCount(views),
                            )
                        }
                    }
                }
                val date = formatPixivDate(detail.createdAt)
                if (date.isNotEmpty()) {
                    Text(
                        text = date,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        // ---------------- 开始阅读（主按钮） ----------------
        Button(
            onClick = onOpenReader,
            enabled = !gated,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_browse),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
            )
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.novel_start_reading), maxLines = 1)
        }
        if (gated) {
            NovelNotice(stringResource(R.string.novel_login_required))
        }

        // ---------------- 收藏（点赞，单向）/ 书签 / 待读（Task 3.11.2 接入真实写操作） ----------------
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onFavoriteClick,
                enabled = !liked && !writeBusy,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            ) {
                Icon(
                    painter = painterResource(
                        if (liked) R.drawable.ic_favorite else R.drawable.ic_favorite_border
                    ),
                    contentDescription = null,
                    tint = if (liked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(if (liked) R.string.btn_liked else R.string.btn_like), maxLines = 1)
            }
            OutlinedButton(
                onClick = onBookmarkClick,
                enabled = !writeBusy,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bookmark),
                    contentDescription = null,
                    tint = if (bookmarked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.btn_favorite), maxLines = 1)
            }
            OutlinedButton(
                onClick = onToggleLater,
                modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_bookmark),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = if (inLater) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(
                        if (inLater) R.string.later_remove_action else R.string.later_add
                    ),
                    maxLines = 1,
                )
            }
        }

        // ---------------- 标签（点击跳小说标签检索） ----------------
        val tags = detail.tagsDetail.ifEmpty { detail.tags.map { TagRef(it) } }
        if (tags.isNotEmpty()) {
            NovelTagFlow(
                tags = tags,
                onOpenPixivTag = onOpenPixivTag,
                onTagLongClick = onTagLongClick,
            )
        }

        // ---------------- 简介 ----------------
        val description = plainPixivDescription(detail.description).ifBlank {
            detail.description.trim()
        }
        if (description.isNotBlank()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                NovelSectionTitle(stringResource(R.string.novel_section_intro))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }

        // ---------------- 底部区块（官方顺序 + 减法） ----------------
        if (series != null) {
            HorizontalDivider(color = dividerColor)
            NovelSeriesCard(
                series = series,
                onOpenNovel = onOpenNovel,
                onOpenSeries = onOpenSeries,
            )
        }

        HorizontalDivider(color = dividerColor)
        NovelAuthorSection(
            detail = detail,
            authorAvatar = authorAvatar,
            authorWorks = authorWorks,
            onRetryAuthorWorks = onRetryAuthorWorks,
            onOpenNovel = onOpenNovel,
            onOpenArtist = onOpenArtist,
            onFollowClick = onFollowClick,
            workStates = workStates,
            hideDownloaded = hideDownloaded,
            following = following,
            followBusy = followBusy,
        )

        HorizontalDivider(color = dividerColor)
        // 评论区（Task 3.14）：只读，前 3 条根评论 +「查看更多」进独立评论页（无假输入框/按钮）
        PixivCommentsSection(
            state = comments,
            kind = "novel",
            onRetry = onRetryComments,
            onOpenAll = onOpenComments,
        )

        HorizontalDivider(color = dividerColor)
        NovelRelatedSection(
            related = related,
            onRetry = onRetryRelated,
            onOpenNovel = onOpenNovel,
            workStates = workStates,
            hideDownloaded = hideDownloaded,
        )

        if (statusKind != StatusKind.IDLE || statusRes != R.string.status_ready) {
            StatusLine(res = statusRes, arg = statusArg, kind = statusKind)
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun NovelAuthorAvatar(
    url: String,
    name: String,
    authorId: String,
    size: Dp,
) {
    if (url.isNotBlank()) {
        CoverImage(
            url = url,
            modifier = Modifier.size(size).clip(CircleShape),
            maxWidthPx = coverTargetPx(size),
            avatar = true,
        )
    } else {
        PixivAuthorAvatar(name = name, authorId = authorId, size = size)
    }
}

@Composable
private fun NovelMetaItem(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(3.dp))
        Text(
            text = value,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NovelTagFlow(
    tags: List<TagRef>,
    onOpenPixivTag: (String, String) -> Unit,
    onTagLongClick: (String) -> Unit = {},
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tags.forEach { tag ->
            val name = tag.name.trim()
            if (name.isEmpty()) return@forEach
            val translated = tag.translated.trim()
            val label = if (translated.isNotEmpty() && translated != name) {
                "#$name $translated"
            } else {
                "#$name"
            }
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .combinedClickable(
                        onClick = { onOpenPixivTag(name, MediaKind.NOVEL) },
                        onLongClick = { onTagLongClick(name) },
                    )
                    .padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun NovelSectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun NovelNotice(text: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        tonalElevation = 0.dp,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
        )
    }
}

@Composable
private fun NovelSeriesCard(
    series: NovelSeriesNav,
    onOpenNovel: (String) -> Unit,
    onOpenSeries: (String) -> Unit = {},
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.novel_section_series),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = series.title.ifBlank { "—" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (series.order > 0) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.novel_series_order, series.order),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (series.nextId.isNotBlank()) {
                Button(
                    onClick = { onOpenNovel(series.nextId) },
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                ) {
                    Text(
                        text = if (series.nextOrder > 0) {
                            stringResource(R.string.novel_next_episode, series.nextOrder)
                        } else {
                            stringResource(R.string.novel_next_episode_plain)
                        },
                        maxLines = 1,
                    )
                }
            } else if (series.prevId.isNotBlank()) {
                OutlinedButton(
                    onClick = { onOpenNovel(series.prevId) },
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                ) {
                    Text(
                        text = if (series.prevOrder > 0) {
                            stringResource(R.string.novel_prev_episode, series.prevOrder)
                        } else {
                            stringResource(R.string.novel_prev_episode_plain)
                        },
                        maxLines = 1,
                    )
                }
            }
            // Task 5.3：「查看系列」进入完整系列页（主人裁决 2026-12-25 本轮实现最小系列页）
            if (series.seriesId.isNotBlank()) {
                OutlinedButton(
                    onClick = { onOpenSeries(series.seriesId) },
                    modifier = Modifier.fillMaxWidth().height(40.dp),
                ) {
                    Text(
                        text = stringResource(R.string.series_view),
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun NovelAuthorSection(
    detail: NovelDetailData,
    authorAvatar: String,
    authorWorks: PixivHomeLoad<List<AlbumItem>>,
    onRetryAuthorWorks: () -> Unit,
    onOpenNovel: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onFollowClick: () -> Unit,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    following: Boolean = false,
    followBusy: Boolean = false,
) {
    val artistClickable = detail.authorId.isNotBlank()
    val works = workStates.filterVisible(
        authorWorks.data.orEmpty(), hideDownloaded, LocalSfw.current.enabled
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .clickable(enabled = artistClickable) { onOpenArtist(detail.authorId) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NovelAuthorAvatar(
                    url = authorAvatar,
                    name = detail.author,
                    authorId = detail.authorId,
                    size = 40.dp,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = detail.author.ifBlank { "—" },
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            // 加关注：与画师页（2.13）一致（Task 3.11.2 接入真实关注/取关）
            OutlinedButton(
                onClick = onFollowClick,
                enabled = !followBusy && detail.authorId.isNotBlank(),
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Text(
                    text = stringResource(
                        if (following) R.string.pixiv_follow_state_followed else R.string.artist_follow
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }
        if (authorWorks.loading || authorWorks.error != null || works.isNotEmpty()) {
            when {
                authorWorks.loading -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(3) {
                        SkeletonBox(
                            modifier = Modifier.size(NOVEL_AUTHOR_THUMB),
                            shape = RoundedCornerShape(10.dp),
                        )
                    }
                }

                authorWorks.error != null -> Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.pixiv_home_load_failed, authorWorks.error),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onRetryAuthorWorks) {
                        Text(stringResource(R.string.btn_retry))
                    }
                }

                else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(works, key = { "${it.source}|${it.id}" }) { item ->
                        NovelAuthorWorkThumb(
                            item = item,
                            onClick = { onOpenNovel(item.id) },
                            status = workStates.badgeFor(item),
                        )
                    }
                }
            }
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = artistClickable) { onOpenArtist(detail.authorId) }
                .padding(vertical = 4.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.pixiv_detail_profile),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(
                painter = painterResource(R.drawable.ic_chevron_right),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun NovelAuthorWorkThumb(
    item: AlbumItem,
    onClick: () -> Unit,
    status: WorkBadge? = null,
) {
    Box(
        modifier = Modifier
            .size(NOVEL_AUTHOR_THUMB)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
    ) {
        CoverImage(url = item.coverUrl, modifier = Modifier.fillMaxSize())
        if (item.textCount > 0) {
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                shape = RoundedCornerShape(50),
                color = Color(0xB3111827),
            ) {
                Text(
                    text = stringResource(R.string.pixiv_novel_words_label, formatCount(item.textCount)),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        if (status != null) {
            WorkStatusBadge(
                badge = status,
                modifier = Modifier.align(Alignment.BottomStart).padding(4.dp),
            )
        }
    }
}

@Composable
private fun NovelRelatedSection(
    related: PixivHomeLoad<List<AlbumItem>>,
    onRetry: () -> Unit,
    onOpenNovel: (String) -> Unit,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
) {
    val items = workStates.filterVisible(
        related.data.orEmpty(), hideDownloaded, LocalSfw.current.enabled
    )
    if (!related.loading && related.error == null && items.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        NovelSectionTitle(stringResource(R.string.novel_section_related))
        when {
            related.loading -> Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                repeat(3) {
                    WorkCardSkeleton(width = NOVEL_RELATED_CARD_WIDTH)
                }
            }

            related.error != null -> Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.pixiv_home_load_failed, related.error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onRetry) {
                    Text(stringResource(R.string.btn_retry))
                }
            }

            else -> LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(items, key = { "${it.source}|${it.id}" }) { item ->
                    NovelRelatedCard(
                        item = item,
                        onClick = { onOpenNovel(item.id) },
                        status = workStates.badgeFor(item),
                    )
                }
            }
        }
    }
}

@Composable
private fun NovelRelatedCard(
    item: AlbumItem,
    onClick: () -> Unit,
    status: WorkBadge? = null,
) {
    Surface(
        modifier = Modifier
            .width(NOVEL_RELATED_CARD_WIDTH)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f),
            ) {
                CoverImage(url = item.coverUrl, modifier = Modifier.fillMaxSize())
                if (item.textCount > 0) {
                    Surface(
                        modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                        shape = RoundedCornerShape(6.dp),
                        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.68f),
                        contentColor = Color.White,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.pixiv_novel_word_chip, formatCount(item.textCount)
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                }
                if (status != null) {
                    WorkStatusBadge(
                        badge = status,
                        modifier = Modifier.align(Alignment.BottomStart).padding(6.dp),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 7.dp),
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.author.isNotBlank()) {
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = item.author,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun NovelDetailLoading(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.pixiv_detail_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NovelDetailError(
    message: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(R.string.pixiv_home_load_failed, message.orEmpty()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onRetry) {
                Text(stringResource(R.string.btn_retry))
            }
        }
    }
}
