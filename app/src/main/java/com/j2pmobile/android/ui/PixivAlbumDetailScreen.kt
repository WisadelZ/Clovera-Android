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

import android.Manifest
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.j2pmobile.android.AlbumDetail
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.DownloadJob
import com.j2pmobile.android.DownloadMode
import com.j2pmobile.android.IllustType
import com.j2pmobile.android.LogBridge
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PreviewPageMeta
import com.j2pmobile.android.R
import com.j2pmobile.android.TagRef
import com.j2pmobile.android.UgoiraMetaData
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.coverTargetPx
import com.j2pmobile.android.ui.components.TagCollectDialog
import com.j2pmobile.android.ui.components.HorizontalWorkCard
import com.j2pmobile.android.ui.components.SkeletonBox
import com.j2pmobile.android.ui.components.UgoiraPlayBadge
import com.j2pmobile.android.ui.components.WorkStatusBadge
import com.j2pmobile.android.ui.components.WorkCardSkeleton
import com.j2pmobile.android.ui.components.formatCount
import com.j2pmobile.android.ui.components.isUgoiraWork
import com.j2pmobile.android.ui.components.ZoomState
import com.j2pmobile.android.ui.components.detectZoomGestures
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlin.math.abs

/** 首屏预览解码长边上限：原图长边不超过该值时零降采样。 */
private const val PIXIV_PREVIEW_MAX_LONG_SIDE_PX = 2048

/** 详情多P后台预取并发（H10-6 激进口径：6→8，仍受 Python 图片并发闸约束）。 */
private const val PIXIV_PREVIEW_PREFETCH_CONCURRENCY = 8

/** 详情预取优先当前页之后 +1..+6 页原图字节（H10-6）。 */
private const val PIXIV_PREVIEW_PREFETCH_AHEAD = 6

/** 位图解码窗口：当前页及后 2 页提前解码，并向回保留 2 页（最多约 5 张）。 */
private const val PIXIV_PREVIEW_DECODE_AHEAD = 2
private const val PIXIV_PREVIEW_KEEP_BEHIND = 2

/** 浏览层/放大仅在单文件超过该字节数或长边超过 [PIXIV_ZOOM_DOWNSAMPLE_LONG_SIDE_PX] 时降采样。 */
private const val PIXIV_ZOOM_DOWNSAMPLE_BYTES = 40L * 1024 * 1024
private const val PIXIV_ZOOM_DOWNSAMPLE_LONG_SIDE_PX = 8192

/** 浏览层/放大降采样后的长边上限。 */
private const val PIXIV_ZOOM_MAX_LONG_SIDE_PX = 4096

/** 作者卡作品缩略图与相关推荐卡宽度。 */
private val PIXIV_AUTHOR_THUMB = 112.dp
private val PIXIV_RELATED_CARD_WIDTH = 116.dp

/** 抽屉占屏高比例（参考 Pixiv App 展开卡片时约 6 成屏高）。 */
private const val PIXIV_DRAWER_HEIGHT_FRACTION = 0.68f

private val PIXIV_ZOOM_SCRIM = Color(0xCC000000)
private val PIXIV_SHEET_SCRIM = Color(0x99000000)

/** 动图播放：后 2 帧预解码窗口（加上当前帧共 3 帧位图）。 */
private const val PIXIV_UGOIRA_PREDECODE_AHEAD = 2

/** 动图帧延迟下限（毫秒）：延迟为 0 时也至少保证一帧的调度间隔。 */
private const val PIXIV_UGOIRA_MIN_DELAY_MS = 16L

/** 动图播放按钮/暂停按钮共用的半透明圆底（官方 `rgba(0,0,0,0.32)`）。 */
private val PIXIV_UGOIRA_BADGE_BG = Color(0x52000000)
private val PIXIV_UGOIRA_ICON_TINT = Color(0xFFF5F5F5)

/**
 * Pixiv 插画 / 漫画详情页：有状态外壳。
 *
 * 负责取详情、历史（带 `source=pixiv`）、预览、相关推荐与作者作品，再把数据交给纯展示层
 * [PixivAlbumDetailContent]。缓存键为 `pixiv|id`，与禁漫详情隔离。
 */
@Composable
fun PixivAlbumScreen(
    albumId: String,
    cache: PageCache,
    queue: QueueState,
    saveDownloadConf: suspend () -> Unit,
    mergeMode: () -> Boolean,
    onOpenPixivTag: (String, String) -> Unit,
    onOpenRelatedAlbum: (String) -> Unit,
    /** 点作者头像/作者名/「查看个人简介」：进入画师主页（uid）。 */
    onOpenArtist: (String) -> Unit,
    /** 「查看系列」（Task 5.3）：进入系列页（系列 ID）。 */
    onOpenSeries: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    onSfwBlockedCancel: () -> Unit = {},
    /** 统一错误回退弹窗上报（Task 3.4）：Pixiv 详情页在线加载错误上报。 */
    onPixivError: PixivErrorReporter? = null,
    /** 书签/点赞/关注写操作成功后刷新本地状态角标（Task 3.11）。 */
    onLocalStatesChanged: () -> Unit = {},
    /** 「查看更多」进独立评论页（Task 3.14）：参数为评论类型（illust/novel）与作品 ID。 */
    onOpenComments: (String, String) -> Unit = { _, _ -> },
) {
    val scope = rememberCoroutineScope()
    val sfw = LocalSfw.current
    val cacheKey = "pixiv|$albumId"

    val cachedDetail = remember(cacheKey) { cache.detail(cacheKey) }
    val cachedMetas = remember(cacheKey) { cache.previewMetas(cacheKey) }

    var loading by remember(cacheKey) { mutableStateOf(cachedDetail == null) }
    var detail by remember(cacheKey) { mutableStateOf(cachedDetail) }
    var loadError by remember(cacheKey) { mutableStateOf<String?>(null) }

    // H10-5/H10-6：预览只渲染已加载完成的页；位图保留当前页及后 2 页并回留 2 页（最多约 5 张），
    // 已加载过但被内存裁剪的页保留宽高比空位；失败页记录在 failedPages 供尾部状态行可见重试。
    var metas by remember(cacheKey) { mutableStateOf(cachedMetas ?: emptyList()) }
    val previewBitmaps = remember(cacheKey) { mutableStateMapOf<Int, Bitmap>() }
    val previewLoadingPages = remember(cacheKey) { mutableStateMapOf<Int, Boolean>() }
    var previewEverLoadedPages by remember(cacheKey) { mutableStateOf(setOf<Int>()) }
    var previewFailedPages by remember(cacheKey) { mutableStateOf(setOf<Int>()) }
    var previewLoading by remember(cacheKey) { mutableStateOf(cachedMetas == null) }
    var previewError by remember(cacheKey) { mutableStateOf<String?>(null) }
    var activePreviewIndex by remember(cacheKey) { mutableStateOf(0) }
    var prefetchJob by remember(cacheKey) { mutableStateOf<Job?>(null) }

    var related by remember(cacheKey) {
        mutableStateOf(PixivHomeLoad<List<AlbumItem>>(loading = true))
    }
    var authorWorks by remember(cacheKey) {
        mutableStateOf(PixivHomeLoad<List<AlbumItem>>(loading = false))
    }
    // Task 3.14 / H10-7：评论区（只读，前 3 条根评论 +「查看更多」进独立评论页）
    // 首帧从 PageCache 恢复（key pixiv|illust|id），后台静默刷新失败保留旧值
    val commentCacheKey = remember(cacheKey) { pixivCommentCacheKey("illust", albumId) }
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
    // 待读状态（Task 2.17：详情的「待读 ↔ 已待读」双态按钮）
    var inLater by remember(cacheKey) { mutableStateOf(false) }
    // Task 2.18：详情页标签长按收藏（弹收藏夹选择弹窗，点击仍跳标签搜索）
    var collectTag by remember(cacheKey) { mutableStateOf<String?>(null) }
    // Task 3.11：收藏（点赞）/ 书签 / 作者关注 写操作状态
    var writeBusy by remember(cacheKey) { mutableStateOf(false) }
    var followBusy by remember(cacheKey) { mutableStateOf(false) }
    var confirmUnfollow by remember(cacheKey) { mutableStateOf(false) }
    val detailRevision = cache.detailRevision
    val authorUid = detail?.authorId.orEmpty()
    val authorFollowed = cache.followState[authorUid] ?: false
    LaunchedEffect(cacheKey, detailRevision) {
        val latest = cache.detail(cacheKey) ?: return@LaunchedEffect
        if (latest !== detail) detail = latest
    }

    fun setStatus(res: Int, kind: StatusKind, arg: String? = null) {
        statusRes = res
        statusArg = arg
        statusKind = kind
    }

    /** 加入 / 移出待读（按 pid 切换；成功切换按钮态，失败在状态行提示）。 */
    fun toggleLater() {
        scope.launch {
            if (inLater) {
                when (val result = ApiBridge.laterRemove(albumId, "pixiv")) {
                    is ApiResult.Ok -> inLater = false
                    is ApiResult.Err -> setStatus(
                        R.string.status_error_hint, StatusKind.ERR, result.message
                    )
                }
            } else {
                val info = detail
                when (
                    val result = ApiBridge.laterAdd(
                        albumId = albumId,
                        name = info?.title.orEmpty(),
                        author = info?.author.orEmpty(),
                        coverUrl = info?.coverUrl.orEmpty(),
                        kind = info?.kind.orEmpty(),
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
            is ApiResult.Ok -> inLater = result.value.contains("pixiv|$albumId")
            is ApiResult.Err -> Unit
        }
    }

    /** 详情状态统一出口：同步更新页面状态与共享缓存（登录后重试写回时可被新组合观察）。 */
    fun applyDetail(next: AlbumDetail) {
        detail = next
        cache.putDetail(cacheKey, next)
    }

    /** 写操作失败：四类错误交统一错误弹窗（可重试），其余在状态行提示。 */
    fun handleWriteError(err: ApiResult.Err, retry: () -> Unit, failRes: Int) {
        if (onPixivError != null && isPixivDialogError(err)) {
            onPixivError.invoke(err) { retry() }
        } else {
            setStatus(failRes, StatusKind.ERR, err.message.ifBlank { err.code })
        }
    }

    fun bookmarkKindArg(kind: String): String = if (kind == MediaKind.MANGA) "manga" else "illust"

    fun performBookmarkToggle(launchScope: CoroutineScope? = null) {
        val current = detail ?: return
        if (writeBusy) return
        val launch = launchScope ?: scope
        writeBusy = true
        if (current.favorited) {
            val bid = current.bookmarkId.trim()
            if (bid.isEmpty()) {
                writeBusy = false
                setStatus(R.string.pixiv_bookmark_id_missing, StatusKind.ERR)
                return
            }
            applyDetail(
                current.copy(
                    favorited = false,
                    bookmarks = (current.bookmarks - 1).coerceAtLeast(0),
                    bookmarkId = "",
                )
            )
            launch.launch {
                val result = ApiBridge.pixivBookmarkDelete(bookmarkKindArg(current.kind), albumId, bid)
                writeBusy = false
                when (result) {
                    is ApiResult.Ok -> onLocalStatesChanged()
                    is ApiResult.Err -> {
                        applyDetail(current)
                        handleWriteError(
                            result,
                            retry = { performBookmarkToggle(PixivActionScope) },
                            failRes = R.string.pixiv_bookmark_failed,
                        )
                    }
                }
            }
        } else {
            applyDetail(current.copy(favorited = true, bookmarks = current.bookmarks + 1))
            launch.launch {
                val result = ApiBridge.pixivBookmarkAdd(bookmarkKindArg(current.kind), albumId)
                writeBusy = false
                when (result) {
                    is ApiResult.Ok -> {
                        val bid = result.value.bookmarkId
                        if (bid.isNotBlank()) {
                            val latest = detail
                            if (latest != null && latest.favorited) {
                                applyDetail(latest.copy(bookmarkId = bid))
                            }
                        }
                        onLocalStatesChanged()
                    }

                    is ApiResult.Err -> {
                        applyDetail(current)
                        handleWriteError(
                            result,
                            retry = { performBookmarkToggle(PixivActionScope) },
                            failRes = R.string.pixiv_bookmark_failed,
                        )
                    }
                }
            }
        }
    }

    fun performLike(launchScope: CoroutineScope? = null) {
        val current = detail ?: return
        if (writeBusy || current.liked) return
        val launch = launchScope ?: scope
        writeBusy = true
        applyDetail(current.copy(liked = true, likesCount = current.likesCount + 1))
        launch.launch {
            val result = ApiBridge.pixivLike(bookmarkKindArg(current.kind), albumId)
            writeBusy = false
            when (result) {
                is ApiResult.Ok -> {
                    val count = result.value.likeCount
                    if (count > 0) {
                        val latest = detail
                        if (latest != null && latest.liked) {
                            applyDetail(latest.copy(likesCount = count))
                        }
                    }
                    onLocalStatesChanged()
                }

                is ApiResult.Err -> {
                    applyDetail(current)
                    handleWriteError(
                        result,
                        retry = { performLike(PixivActionScope) },
                        failRes = R.string.pixiv_like_failed,
                    )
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

    /** 取某页预览原图字节（Python 侧命中内容磁盘缓存时几乎瞬时）；失败返回 null。 */
    suspend fun fetchPreviewPageBytes(index: Int): ByteArray? =
        when (
            val result = ApiBridge.albumPreviewPage(
                albumId, index, "pixiv", r18 = detail?.isR18 == true
            )
        ) {
            is ApiResult.Ok -> result.value.data
            is ApiResult.Err -> null
        }

    /** 位图仅保留解码窗口（当前页及后 2 页 + 回留 2 页）；其余页由宽高比空位承接。 */
    fun trimPreviewBitmaps(center: Int) {
        val keep = pixivPreviewDecodeWindow(center)
        previewBitmaps.keys.toList().forEach { if (it !in keep) previewBitmaps.remove(it) }
    }

    /** 取并解码一页预览位图（同一页不重复并发；失败记入 failedPages 供尾部状态行重试）。 */
    fun loadPreviewPage(index: Int) {
        if (index !in metas.indices) return
        if (previewBitmaps.containsKey(index)) return
        if (index in previewFailedPages) return
        if (previewLoadingPages.containsKey(index)) return
        previewLoadingPages[index] = true
        scope.launch {
            try {
                val bytes = fetchPreviewPageBytes(index)
                val bitmap = if (bytes != null) {
                    withContext(Dispatchers.Default) { decodePixivPreview(bytes) }
                } else {
                    null
                }
                if (bitmap == null) {
                    previewFailedPages = previewFailedPages + index
                    return@launch
                }
                previewEverLoadedPages = previewEverLoadedPages + index
                previewFailedPages = previewFailedPages - index
                val center = activePreviewIndex
                if (index in pixivPreviewDecodeWindow(center)) {
                    previewBitmaps[index] = bitmap
                    trimPreviewBitmaps(center)
                }
            } finally {
                previewLoadingPages.remove(index)
            }
        }
    }

    /** 尾部失败状态行点击重试：清除失败标记并立即重取该页。 */
    fun retryPreviewPage(index: Int) {
        if (index !in metas.indices) return
        previewFailedPages = previewFailedPages - index
        loadPreviewPage(index)
    }

    /**
     * 后台预取其余页原图字节（H10-6 激进口径）：锚定当前可见页，优先 +1..+6 页，再其余页；
     * 并发 8，只预热 Python 内容磁盘缓存不解码；失败静默。
     */
    fun prefetchPreviewPages() {
        prefetchJob?.cancel()
        val total = metas.size
        if (total <= 1) return
        val anchor = activePreviewIndex.coerceIn(0, total - 1)
        val skip = previewBitmaps.keys.toSet() +
            previewLoadingPages.keys.toSet() +
            previewEverLoadedPages
        val targets = pixivPreviewPrefetchOrder(total, anchor).filter { it !in skip }
        if (targets.isEmpty()) return
        prefetchJob = scope.launch {
            val sem = Semaphore(PIXIV_PREVIEW_PREFETCH_CONCURRENCY)
            coroutineScope {
                for (index in targets) {
                    launch {
                        sem.withPermit {
                            if (isActive) fetchPreviewPageBytes(index)
                        }
                    }
                }
            }
        }
    }

    suspend fun loadPreviewFromNetwork() {
        previewLoading = true
        previewError = null
        metas = emptyList()
        previewBitmaps.clear()
        previewLoadingPages.clear()
        previewEverLoadedPages = emptySet()
        previewFailedPages = emptySet()
        prefetchJob?.cancel()
        when (val result = ApiBridge.albumPreview(albumId, "pixiv")) {
            is ApiResult.Ok -> {
                val pageMetas = result.value
                metas = pageMetas
                if (pageMetas.isNotEmpty()) cache.putPreviewMetas(cacheKey, pageMetas)
            }

            is ApiResult.Err -> {
                previewError = result.message
                onPixivError?.invoke(result) {
                    scope.launch { loadPreviewFromNetwork() }
                }
            }
        }
        previewLoading = false
    }

    fun retryDetail() {
        scope.launch {
            loading = true
            loadError = null
            when (val result = ApiBridge.albumDetail(albumId, "pixiv")) {
                is ApiResult.Ok -> {
                    detail = result.value
                    cache.putDetail(cacheKey, result.value)
                    ApiBridge.historyAdd(
                        albumId, result.value.title, result.value.author, "pixiv",
                        result.value.coverUrl, result.value.kind,
                        r18 = result.value.isR18,
                    )
                }

                is ApiResult.Err -> {
                    loadError = result.message
                    onPixivError?.invoke(result) { retryDetail() }
                }
            }
            loading = false
        }
    }

    fun loadRelated() {
        scope.launch {
            related = PixivHomeLoad(loading = true)
            when (val result = ApiBridge.pixivRecommend("illust", albumId, limit = 10)) {
                is ApiResult.Ok -> {
                    val items = result.value.items
                        .filter { it.id != albumId && !(sfw.enabled && it.source == "pixiv" && it.r18) }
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

    fun loadAuthorWorks(uid: String, kind: String) {
        scope.launch {
            authorWorks = PixivHomeLoad(loading = true)
            val category = if (kind == MediaKind.MANGA) "manga" else "illustmanga"
            when (
                val result = ApiBridge.pixivArtistWorks(
                    uid = uid,
                    category = category,
                    tag = "",
                    offset = 0,
                    limit = 8,
                )
            ) {
                is ApiResult.Ok -> {
                    val items = result.value.items
                        .filter { it.id != albumId && !(sfw.enabled && it.source == "pixiv" && it.r18) }
                        .distinctBy { it.id }
                        .take(4)
                    authorWorks = PixivHomeLoad(data = items)
                }

                is ApiResult.Err -> {
                    authorWorks = PixivHomeLoad(error = result.message)
                    onPixivError?.invoke(result) { loadAuthorWorks(uid, kind) }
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
                    "illust", albumId, offset, PIXIV_COMMENT_DETAIL_LIMIT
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

    fun downloadNow() {
        val mode = if (mergeMode()) DownloadMode.MERGE else DownloadMode.SEPARATE
        val proceed = {
            scope.launch {
                saveDownloadConf()
                when (
                    val result = ApiBridge.queueEnqueue(
                        listOf(DownloadJob(albumId, mode, emptyList(), "pixiv"))
                    )
                ) {
                    is ApiResult.Ok -> {
                        if (result.value.added.isNotEmpty()) {
                            setStatus(
                                R.string.status_task_enqueued, StatusKind.OK,
                                result.value.added.size.toString(),
                            )
                        } else {
                            setStatus(
                                R.string.status_task_duplicated, StatusKind.ERR,
                                result.value.duplicated.distinct().joinToString(", "),
                            )
                        }
                        queue.refresh()
                    }

                    is ApiResult.Err -> setStatus(
                        R.string.status_error_hint, StatusKind.ERR, result.message
                    )
                }
            }
        }
        // SFW 兜底：新入队前若为 R18 且未获本次允许，先走三选窗（已有/进行中任务不拦）
        val info = detail
        val sfwKey = "pixiv|$albumId"
        if (info?.isR18 == true && sfw.enabled && sfw.allowedKey != sfwKey) {
            sfw.pending = SfwPending(sfwKey, info.title, onAllow = { proceed() })
        } else {
            proceed()
        }
    }

    LaunchedEffect(cacheKey) {
        val cached = cachedDetail
        ApiBridge.historyAdd(
            albumId, source = "pixiv", r18 = cached?.isR18 == true,
        )
        if (cached != null) {
            ApiBridge.historyAdd(
                albumId, cached.title, cached.author, "pixiv", cached.coverUrl, cached.kind,
                r18 = cached.isR18,
            )
        } else {
            loading = true
            loadError = null
            when (val result = ApiBridge.albumDetail(albumId, "pixiv")) {
                is ApiResult.Ok -> {
                    detail = result.value
                    cache.putDetail(cacheKey, result.value)
                    ApiBridge.historyAdd(
                        albumId, result.value.title, result.value.author, "pixiv",
                        result.value.coverUrl, result.value.kind,
                        r18 = result.value.isR18,
                    )
                }

                is ApiResult.Err -> {
                    loadError = result.message
                    onPixivError?.invoke(result) { retryDetail() }
                }
            }
            loading = false
        }
    }

    LaunchedEffect(cacheKey) {
        if (cachedMetas == null) {
            loadPreviewFromNetwork()
        }
    }

    // 当前可见页变化（或放大浏览层翻页）时：裁剪位图窗口、按锚定顺序解码当前/后 2 页并重启后台预取
    LaunchedEffect(activePreviewIndex, metas) {
        if (metas.isEmpty()) return@LaunchedEffect
        val center = activePreviewIndex.coerceIn(0, metas.lastIndex)
        trimPreviewBitmaps(center)
        for (index in pixivPreviewDecodeOrder(center, metas.size)) {
            loadPreviewPage(index)
        }
        prefetchPreviewPages()
    }

    DisposableEffect(cacheKey) {
        onDispose { prefetchJob?.cancel() }
    }

    LaunchedEffect(cacheKey) {
        loadRelated()
    }

    LaunchedEffect(cacheKey) {
        loadComments()
    }

    LaunchedEffect(cacheKey, detail?.authorId, detail?.kind) {
        val uid = detail?.authorId.orEmpty()
        if (uid.isBlank()) {
            authorWorks = PixivHomeLoad(loading = false)
        } else {
            loadAuthorWorks(uid, detail?.kind.orEmpty())
        }
    }

    // Task 3.11：作者是否已关注（缓存中已有写操作结果时不再用服务端旧值覆盖）
    LaunchedEffect(cacheKey, detail?.authorId) {
        val uid = detail?.authorId?.trim().orEmpty()
        if (uid.isBlank() || cache.followState.containsKey(uid)) return@LaunchedEffect
        when (val result = ApiBridge.pixivArtistInfo(uid)) {
            is ApiResult.Ok -> cache.setFollowed(uid, result.value.followed)
            is ApiResult.Err -> Unit
        }
    }

    val current = detail
    val sfwKey = "pixiv|$albumId"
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
        loading && current == null -> PixivDetailLoading(modifier.fillMaxSize())
        current == null -> PixivDetailError(
            message = loadError,
            onRetry = ::retryDetail,
            modifier = modifier.fillMaxSize(),
        )

        sfwBlocked -> PixivDetailLoading(modifier.fillMaxSize())

        else -> PixivAlbumDetailContent(
            albumId = albumId,
            detail = current,
            previewMetas = metas,
            previewBitmaps = previewBitmaps,
            previewLoading = previewLoading,
            previewError = previewError,
            previewLoadingPages = previewLoadingPages.keys.toSet(),
            previewFailedPages = previewFailedPages,
            previewEverLoadedPages = previewEverLoadedPages,
            onRetryPreviewPage = { index -> retryPreviewPage(index) },
            onRetryPreview = { scope.launch { loadPreviewFromNetwork() } },
            onLoadPageBytes = { index -> fetchPreviewPageBytes(index) },
            onActivePreviewIndexChange = { index -> activePreviewIndex = index },
            related = related,
            authorWorks = authorWorks,
            onRetryRelated = ::loadRelated,
            onRetryAuthorWorks = {
                if (current.authorId.isNotBlank()) {
                    loadAuthorWorks(current.authorId, current.kind)
                }
            },
            onOpenRelatedAlbum = onOpenRelatedAlbum,
            onOpenPixivTag = onOpenPixivTag,
            onOpenArtist = onOpenArtist,
            onOpenSeries = onOpenSeries,
            onDownload = ::downloadNow,
            onLike = { performLike() },
            onBookmark = { performBookmarkToggle() },
            onFollowClick = ::onAuthorFollowClick,
            followed = authorFollowed,
            followBusy = followBusy,
            writeBusy = writeBusy,
            statusRes = statusRes,
            statusArg = statusArg,
            statusKind = statusKind,
            modifier = modifier,
            workStates = workStates,
            hideDownloaded = hideDownloaded,
            inLater = inLater,
            onToggleLater = { toggleLater() },
            onTagLongClick = { collectTag = it },
            onPixivError = onPixivError,
            comments = comments,
            onRetryComments = { loadComments() },
            onOpenComments = { onOpenComments("illust", albumId) },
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
 * Pixiv 详情纯展示层（无网络调用，便于 Roborazzi 预览用静态数据渲染）。
 *
 * 结构按主人提供的 App 截图与 Pixiv 移动网页版实测顺序：贴边前 5 页预览 → 详情（标题/作者 →
 * 统计 → 标签 → 描述 → 操作栏）→ 作者卡片（含作者作品缩略图）→（评论区由 3.14 接入）→ 相关推荐。
 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun PixivAlbumDetailContent(
    albumId: String,
    detail: AlbumDetail,
    previewMetas: List<PreviewPageMeta>,
    previewBitmaps: Map<Int, Bitmap>,
    previewLoading: Boolean,
    previewError: String?,
    previewLoadingPages: Set<Int> = emptySet(),
    previewFailedPages: Set<Int> = emptySet(),
    previewEverLoadedPages: Set<Int> = emptySet(),
    onRetryPreviewPage: (Int) -> Unit = {},
    onRetryPreview: () -> Unit,
    /** 按需取某页原图字节（保存 / 放大浏览层 / 磁盘缓存命中时几乎瞬时）。 */
    onLoadPageBytes: suspend (Int) -> ByteArray? = { null },
    /** 当前可见预览页变化（驱动「只保留 ±1 位图」窗口）。 */
    onActivePreviewIndexChange: (Int) -> Unit = {},
    related: PixivHomeLoad<List<AlbumItem>>,
    authorWorks: PixivHomeLoad<List<AlbumItem>>,
    onRetryRelated: () -> Unit,
    onRetryAuthorWorks: () -> Unit,
    onOpenRelatedAlbum: (String) -> Unit,
    onOpenPixivTag: (String, String) -> Unit,
    onDownload: () -> Unit,
    onLike: () -> Unit = {},
    onBookmark: () -> Unit = {},
    onFollowClick: () -> Unit = {},
    followed: Boolean = false,
    followBusy: Boolean = false,
    writeBusy: Boolean = false,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    modifier: Modifier = Modifier,
    initialDrawerOpen: Boolean = false,
    onOpenArtist: (String) -> Unit = {},
    onOpenSeries: (String) -> Unit = {},
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    inLater: Boolean = false,
    onToggleLater: () -> Unit = {},
    /** Task 2.18：标签长按收藏（点标签仍走 `onOpenPixivTag`）。 */
    onTagLongClick: (String) -> Unit = {},
    /** 统一错误回退弹窗上报（Task 3.4）：透传给动图预览加载。 */
    onPixivError: PixivErrorReporter? = null,
    /** Task 3.14：评论区状态与入口（详情页与抽屉共用）。 */
    comments: PixivCommentsState = PixivCommentsState(),
    onRetryComments: () -> Unit = {},
    onOpenComments: () -> Unit = {},
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    val saveScope = rememberCoroutineScope()
    var zoomIndex by remember(albumId) { mutableStateOf(-1) }
    var drawerOpen by remember(albumId) { mutableStateOf(initialDrawerOpen) }
    var sheetTopInContent by remember(albumId) { mutableStateOf(Float.POSITIVE_INFINITY) }
    var viewportHeightPx by remember(albumId) { mutableStateOf(0) }
    var previewBottomPx by remember(albumId) { mutableStateOf(0) }
    val isUgoira = isPixivUgoira(detail)
    var saveDialogIndex by remember(albumId) { mutableStateOf(-1) }
    var pendingSaveIndex by remember(albumId) { mutableStateOf(-1) }

    // 保存当前页原图到相册（与浏览层 ⋮ 菜单共用）：按需取字节（磁盘缓存命中时几乎瞬时）
    fun performSave(index: Int) {
        saveScope.launch {
            val data = onLoadPageBytes(index)
            if (data == null) {
                Toast.makeText(
                    context,
                    context.getString(R.string.pixiv_save_image_failed, "图片尚未加载"),
                    Toast.LENGTH_SHORT,
                ).show()
                return@launch
            }
            val outcome = withContext(Dispatchers.IO) {
                runCatching { GallerySaver.save(context, "pixiv-${albumId}-${index + 1}", data) }
            }
            val text = outcome.fold(
                onSuccess = { context.getString(R.string.pixiv_save_image_done, it) },
                onFailure = { context.getString(R.string.pixiv_save_image_failed, it.message.orEmpty()) },
            )
            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        }
    }
    val savePermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val idx = pendingSaveIndex
        pendingSaveIndex = -1
        if (granted && idx >= 0) performSave(idx)
        else if (!granted) {
            Toast.makeText(context, R.string.pixiv_save_image_no_permission, Toast.LENGTH_SHORT).show()
        }
    }
    fun requestSave(index: Int) {
        if (GallerySaver.hasPermission(context)) {
            performSave(index)
        } else {
            pendingSaveIndex = index
            savePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
    }

    val sheetEntered by remember(albumId) {
        derivedStateOf {
            viewportHeightPx > 0 &&
                sheetTopInContent < Float.POSITIVE_INFINITY &&
                scrollState.value + viewportHeightPx > sheetTopInContent
        }
    }
    // 预览区（详情页最顶部）是否仍在视口内：滚出后动图要自动暂停（主人 2026-12-25 裁决①）。
    val previewVisible by remember(albumId) {
        derivedStateOf {
            viewportHeightPx > 0 && previewBottomPx > 0 && scrollState.value < previewBottomPx
        }
    }
    val showPinned = !drawerOpen && !sheetEntered

    // 预览可见页估算：预览是详情滚动内容的第一块，按各页宽高比累计高度即可定位当前页
    var previewWidthPx by remember(albumId) { mutableStateOf(0) }
    val activePreviewPage by remember(albumId, previewMetas, previewWidthPx) {
        derivedStateOf {
            pixivActivePreviewIndex(previewMetas, previewWidthPx, scrollState.value)
        }
    }
    LaunchedEffect(activePreviewPage, previewMetas) {
        if (previewMetas.isNotEmpty()) onActivePreviewIndexChange(activePreviewPage)
    }
    LaunchedEffect(zoomIndex) {
        if (zoomIndex >= 0) onActivePreviewIndexChange(zoomIndex)
    }

    BackHandler(enabled = drawerOpen) { drawerOpen = false }
    BackHandler(enabled = zoomIndex >= 0) { zoomIndex = -1 }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .onSizeChanged { viewportHeightPx = it.height },
    ) {
        val drawerHeight = maxHeight * PIXIV_DRAWER_HEIGHT_FRACTION
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState, enabled = !drawerOpen && zoomIndex < 0),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { if (it.width > 0) previewWidthPx = it.width }
                        .onGloballyPositioned { coords ->
                            previewBottomPx = (coords.positionInParent().y + coords.size.height).toInt()
                        },
                ) {
                    if (isUgoira) {
                        PixivUgoiraPreview(
                            albumId = albumId,
                            firstBitmap = previewBitmaps[0],
                            meta = previewMetas.firstOrNull(),
                            loading = previewLoading,
                            error = previewError,
                            onRetry = onRetryPreview,
                            visible = previewVisible,
                            onOpenZoom = { if (previewMetas.isNotEmpty()) zoomIndex = 0 },
                            onPixivError = onPixivError,
                        )
                    } else {
                        PixivPreviewSection(
                            metas = previewMetas,
                            bitmaps = previewBitmaps,
                            loading = previewLoading,
                            error = previewError,
                            totalPages = detail.pages,
                            onRetry = onRetryPreview,
                            onPageClick = { index -> zoomIndex = index },
                            onPageLongClick = { index -> saveDialogIndex = index },
                            loadingPages = previewLoadingPages,
                            failedPages = previewFailedPages,
                            everLoadedPages = previewEverLoadedPages,
                            onRetryPage = onRetryPreviewPage,
                        )
                    }
                }
                PixivDetailSheet(
                    detail = detail,
                    related = related,
                    authorWorks = authorWorks,
                    onRetryRelated = onRetryRelated,
                    onRetryAuthorWorks = onRetryAuthorWorks,
                    onOpenRelatedAlbum = onOpenRelatedAlbum,
                    onOpenPixivTag = onOpenPixivTag,
                    onOpenArtist = onOpenArtist,
                    onOpenSeries = onOpenSeries,
                    onDownload = onDownload,
                    onLike = onLike,
                    onBookmark = onBookmark,
                    onFollowClick = onFollowClick,
                    followed = followed,
                    followBusy = followBusy,
                    writeBusy = writeBusy,
                    onOpenOfficial = {
                        openPixivUrl(context, detail.url)
                    },
                    statusRes = statusRes,
                    statusArg = statusArg,
                    statusKind = statusKind,
                    modifier = Modifier.onGloballyPositioned { coords ->
                        sheetTopInContent = coords.positionInParent().y
                    },
                    workStates = workStates,
                    hideDownloaded = hideDownloaded,
                    inLater = inLater,
                    onToggleLater = onToggleLater,
                    onTagLongClick = onTagLongClick,
                    comments = comments,
                    onRetryComments = onRetryComments,
                    onOpenComments = onOpenComments,
                )
            }

            if (showPinned) {
                PixivPinnedCard(
                    detail = detail,
                    onClick = { drawerOpen = true },
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }

            if (drawerOpen) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(PIXIV_SHEET_SCRIM)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) { drawerOpen = false },
                )
                PixivDetailDrawer(
                    detail = detail,
                    authorWorks = authorWorks,
                    onRetryAuthorWorks = onRetryAuthorWorks,
                    onOpenRelatedAlbum = onOpenRelatedAlbum,
                    onOpenPixivTag = onOpenPixivTag,
                    onOpenArtist = onOpenArtist,
                    onOpenSeries = onOpenSeries,
                    onDownload = onDownload,
                    onLike = onLike,
                    onBookmark = onBookmark,
                    onFollowClick = onFollowClick,
                    followed = followed,
                    followBusy = followBusy,
                    writeBusy = writeBusy,
                    onOpenOfficial = { openPixivUrl(context, detail.url) },
                    statusRes = statusRes,
                    statusArg = statusArg,
                    statusKind = statusKind,
                    onCollapse = { drawerOpen = false },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .height(drawerHeight),
                    workStates = workStates,
                    hideDownloaded = hideDownloaded,
                    inLater = inLater,
                    onToggleLater = onToggleLater,
                    onTagLongClick = onTagLongClick,
                    comments = comments,
                    onRetryComments = onRetryComments,
                    onOpenComments = onOpenComments,
                )
            }

            if (zoomIndex in previewMetas.indices) {
                PixivViewerDialog(
                    pageCount = previewMetas.size,
                    initialIndex = zoomIndex,
                    loadBytes = onLoadPageBytes,
                    onDismiss = { zoomIndex = -1 },
                    onSave = { index -> requestSave(index) },
                )
            }
        }
    }
    if (saveDialogIndex in previewMetas.indices) {
        AlertDialog(
            onDismissRequest = { saveDialogIndex = -1 },
            title = { Text(stringResource(R.string.pixiv_save_image)) },
            text = {
                Text(stringResource(R.string.pixiv_work_pages, previewMetas.size) + " · " + (saveDialogIndex + 1))
            },
            confirmButton = {
                TextButton(onClick = {
                    val idx = saveDialogIndex
                    saveDialogIndex = -1
                    requestSave(idx)
                }) { Text(stringResource(R.string.pixiv_save_image)) }
            },
            dismissButton = {
                TextButton(onClick = { saveDialogIndex = -1 }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PixivPreviewSection(
    metas: List<PreviewPageMeta>,
    bitmaps: Map<Int, Bitmap>,
    loading: Boolean,
    error: String?,
    totalPages: Int,
    onRetry: () -> Unit,
    onPageClick: (Int) -> Unit,
    onPageLongClick: (Int) -> Unit = {},
    loadingPages: Set<Int> = emptySet(),
    failedPages: Set<Int> = emptySet(),
    everLoadedPages: Set<Int> = emptySet(),
    onRetryPage: (Int) -> Unit = {},
) {
    when {
        loading -> SkeletonBox(
            modifier = Modifier.fillMaxWidth().aspectRatio(3f / 4f),
            shape = RoundedCornerShape(0.dp),
        )

        error != null -> Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(vertical = 28.dp, horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.preview_failed, error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.btn_retry))
            }
        }

        metas.isEmpty() -> Unit

        else -> Column(modifier = Modifier.fillMaxWidth()) {
            // H10-5：未加载完成的页不占格，只按页序渲染已加载页（含被内存裁剪的宽高比空位）
            val loadedIndices = metas.indices.filter {
                bitmaps[it] != null || it in everLoadedPages
            }
            loadedIndices.forEach { index ->
                val meta = metas[index]
                val bitmap = bitmaps[index]
                val ratio = if (meta.width > 0 && meta.height > 0) {
                    meta.width.toFloat() / meta.height.toFloat()
                } else {
                    3f / 4f
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .aspectRatio(ratio)
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .combinedClickable(
                            enabled = bitmap != null,
                            onClick = { onPageClick(index) },
                            onLongClick = { onPageLongClick(index) },
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.FillBounds,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    if (index == 0 && totalPages > 0) {
                        Surface(
                            modifier = Modifier.align(Alignment.TopEnd).padding(10.dp),
                            shape = RoundedCornerShape(50),
                            color = Color(0xB3111827),
                        ) {
                            Text(
                                text = stringResource(R.string.pixiv_work_pages, totalPages),
                                color = Color.White,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                        }
                    }
                }
            }
            val failedPage = failedPages.minOrNull()
            when {
                failedPage != null -> Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp)
                        .clickable { onRetryPage(failedPage) }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    Text(
                        text = stringResource(
                            R.string.pixiv_preview_page_failed_retry, failedPage + 1
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                loadingPages.isNotEmpty() || loadedIndices.isEmpty() -> Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 56.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.pixiv_detail_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** 动图播放状态：静止首帧 → 加载（下载/解压 ugoira）→ 播放 ⇄ 暂停。 */
internal enum class UgoiraPlayState { IDLE, LOADING, PLAYING, PAUSED }

/** 详情是否为动图（Pixiv ugoira：`illustType=2`）。 */
internal fun isPixivUgoira(detail: AlbumDetail): Boolean =
    detail.isAnimated || detail.illustType == IllustType.UGOIRA

/**
 * 动图预览（有状态外壳）：静止首帧 + 居中播放按钮；点击后才下载完整动图并循环播放；
 * 播放中点右下暂停按钮暂停、点其余区域暂停并打开放大层；页面滚出视野自动暂停；
 * 离开页面释放帧位图缓存（细节见 draft/research/ugoira.md §7.2）。
 */
@Composable
private fun PixivUgoiraPreview(
    albumId: String,
    firstBitmap: Bitmap?,
    meta: PreviewPageMeta?,
    loading: Boolean,
    error: String?,
    onRetry: () -> Unit,
    visible: Boolean,
    onOpenZoom: () -> Unit,
    modifier: Modifier = Modifier,
    onPixivError: PixivErrorReporter? = null,
) {
    when {
        loading -> SkeletonBox(
            modifier = modifier.fillMaxWidth().aspectRatio(3f / 4f),
            shape = RoundedCornerShape(0.dp),
        )

        error != null -> Column(
            modifier = modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(vertical = 28.dp, horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                text = stringResource(R.string.preview_failed, error),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                textAlign = TextAlign.Center,
            )
            TextButton(onClick = onRetry) {
                Text(stringResource(R.string.btn_retry))
            }
        }

        meta == null -> Unit

        else -> {
            val ratio = if (meta.width > 0 && meta.height > 0) {
                meta.width.toFloat() / meta.height.toFloat()
            } else {
                3f / 4f
            }
            PixivUgoiraPlayer(
                albumId = albumId,
                firstBitmap = firstBitmap,
                visible = visible,
                onOpenZoom = onOpenZoom,
                modifier = modifier.fillMaxWidth().aspectRatio(ratio),
                onPixivError = onPixivError,
            )
        }
    }
}

@Composable
private fun PixivUgoiraPlayer(
    albumId: String,
    firstBitmap: Bitmap?,
    visible: Boolean,
    onOpenZoom: () -> Unit,
    modifier: Modifier = Modifier,
    onPixivError: PixivErrorReporter? = null,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var state by remember(albumId) { mutableStateOf(UgoiraPlayState.IDLE) }
    var ugoiraMeta by remember(albumId) { mutableStateOf<UgoiraMetaData?>(null) }
    var frameIndex by remember(albumId) { mutableStateOf(0) }
    var frameBitmap by remember(albumId) { mutableStateOf<Bitmap?>(null) }
    var errorText by remember(albumId) { mutableStateOf<String?>(null) }
    var widthPx by remember(albumId) { mutableStateOf(0) }
    var saveGifDialog by remember(albumId) { mutableStateOf(false) }
    var saveGifBusy by remember(albumId) { mutableStateOf(false) }
    val store = remember(albumId) { UgoiraFrameStore(albumId) }
    val errorDesc = stringResource(R.string.ugoira_load_failed)

    DisposableEffect(albumId) {
        onDispose { store.clear() }
    }

    // 页面滚出视野：正在播放则自动暂停（停在当前帧，滚回后显示播放按钮等待点击）。
    LaunchedEffect(visible) {
        if (!visible && state == UgoiraPlayState.PLAYING) {
            state = UgoiraPlayState.PAUSED
        }
    }

    // 播放循环：按 frames[].delay 逐帧切换，后台预解码后 2 帧（共 3 帧窗口）。
    LaunchedEffect(state, ugoiraMeta?.id, albumId) {
        val frames = ugoiraMeta?.frames.orEmpty()
        if (state != UgoiraPlayState.PLAYING || frames.isEmpty()) return@LaunchedEffect
        val count = frames.size
        var index = frameIndex.coerceIn(0, count - 1)
        while (isActive) {
            val bitmap = store.get(index, widthPx)
            if (bitmap == null) {
                state = UgoiraPlayState.IDLE
                errorText = errorDesc
                LogBridge.append("ERR", "动图帧读取失败：$albumId #$index")
                return@LaunchedEffect
            }
            frameBitmap = bitmap
            frameIndex = index
            store.trimAround(index, count)
            for (offset in 1..PIXIV_UGOIRA_PREDECODE_AHEAD) {
                val next = (index + offset) % count
                scope.launch { store.get(next, widthPx) }
            }
            delay(frames[index].delay.coerceAtLeast(PIXIV_UGOIRA_MIN_DELAY_MS.toInt()).toLong())
            index = (index + 1) % count
        }
    }

    fun startPlayback() {
        when (state) {
            UgoiraPlayState.LOADING, UgoiraPlayState.PLAYING -> Unit
            UgoiraPlayState.PAUSED -> state = UgoiraPlayState.PLAYING
            UgoiraPlayState.IDLE -> {
                errorText = null
                state = UgoiraPlayState.LOADING
                scope.launch {
                    when (val result = ApiBridge.ugoiraOpen(albumId, "pixiv")) {
                        is ApiResult.Ok -> {
                            if (result.value.frames.isEmpty()) {
                                state = UgoiraPlayState.IDLE
                                errorText = errorDesc
                            } else {
                                ugoiraMeta = result.value
                                frameIndex = 0
                                state = if (visible) {
                                    UgoiraPlayState.PLAYING
                                } else {
                                    UgoiraPlayState.PAUSED
                                }
                            }
                        }

                        is ApiResult.Err -> {
                            state = UgoiraPlayState.IDLE
                            errorText = errorDesc
                            LogBridge.append("ERR", "动图打开失败：$albumId ${result.message}")
                            onPixivError?.invoke(result) { startPlayback() }
                        }
                    }
                }
            }
        }
    }

    UgoiraPreviewSurface(
        bitmap = frameBitmap ?: firstBitmap,
        state = state,
        error = errorText,
        onPlay = ::startPlayback,
        onPause = {
            if (state == UgoiraPlayState.PLAYING) state = UgoiraPlayState.PAUSED
        },
        onSurfaceClick = {
            when (state) {
                // 播放中点其余区域：自动暂停并打开 2.12 放大层看静态首帧（关闭后回到暂停态）
                UgoiraPlayState.PLAYING -> {
                    state = UgoiraPlayState.PAUSED
                    onOpenZoom()
                }
                // 静止/暂停态点按钮以外区域：打开 2.12 放大层
                UgoiraPlayState.IDLE, UgoiraPlayState.PAUSED -> onOpenZoom()
                UgoiraPlayState.LOADING -> Unit
            }
        },
        onLongClick = {
            if (state != UgoiraPlayState.LOADING) saveGifDialog = true
        },
        modifier = modifier.onSizeChanged { widthPx = it.width },
    )
    if (saveGifDialog) {
        AlertDialog(
            onDismissRequest = { if (!saveGifBusy) saveGifDialog = false },
            title = { Text(stringResource(R.string.pixiv_save_image)) },
            text = { Text(stringResource(R.string.pixiv_save_gif_hint)) },
            confirmButton = {
                TextButton(
                    enabled = !saveGifBusy,
                    onClick = {
                        if (saveGifBusy) return@TextButton
                        saveGifBusy = true
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                runCatching {
                                    when (val gif = ApiBridge.ugoiraGif(albumId, "pixiv")) {
                                        is ApiResult.Ok -> GallerySaver.save(
                                            context, "pixiv-${albumId}-ugoira", gif.value
                                        )
                                        is ApiResult.Err -> throw IllegalStateException(gif.message.ifBlank { gif.code })
                                    }
                                }
                            }
                            saveGifBusy = false
                            saveGifDialog = false
                            val text = result.fold(
                                onSuccess = { context.getString(R.string.pixiv_save_image_done, it) },
                                onFailure = { context.getString(R.string.pixiv_save_image_failed, it.message.orEmpty()) },
                            )
                            Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
                        }
                    },
                ) { Text(stringResource(R.string.pixiv_save_image)) }
            },
            dismissButton = {
                TextButton(enabled = !saveGifBusy, onClick = { saveGifDialog = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

/**
 * 动图预览纯展示层（无网络调用，便于 Roborazzi 预览用静态帧位图渲染）：
 * 首帧/当前帧 + 状态叠层：
 * - IDLE/PAUSED：居中播放按钮（48dp，官方同款 40dp 半透明圆底 + 白色三角）
 * - LOADING：居中 40dp 半透明圆底 + 22dp 轻量进度圈（不遮首帧）
 * - PLAYING：右下角常驻 32dp 半透明暂停按钮（距边缘 12dp，居中播放按钮淡出）
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun UgoiraPreviewSurface(
    bitmap: Bitmap?,
    state: UgoiraPlayState,
    error: String?,
    onPlay: () -> Unit,
    onPause: () -> Unit,
    onSurfaceClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: () -> Unit = {},
) {
    val clickEnabled = state != UgoiraPlayState.LOADING
    val loadingDesc = stringResource(R.string.ugoira_loading)
    Box(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled = clickEnabled,
                onClick = onSurfaceClick,
                onLongClick = onLongClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.FillBounds,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            SkeletonBox(
                modifier = Modifier.fillMaxSize(),
                shape = RoundedCornerShape(0.dp),
            )
        }
        when (state) {
            UgoiraPlayState.IDLE, UgoiraPlayState.PAUSED -> Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onPlay),
                contentAlignment = Alignment.Center,
            ) {
                UgoiraPlayBadge(contentDescription = stringResource(R.string.ugoira_play))
            }

            UgoiraPlayState.LOADING -> Box(
                modifier = Modifier
                    .size(40.dp)
                    .background(PIXIV_UGOIRA_BADGE_BG, CircleShape)
                    .semantics { contentDescription = loadingDesc },
                contentAlignment = Alignment.Center,
            ) {
                CircularProgressIndicator(
                    color = PIXIV_UGOIRA_ICON_TINT,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(22.dp),
                )
            }

            UgoiraPlayState.PLAYING -> Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(12.dp)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(PIXIV_UGOIRA_BADGE_BG, CircleShape)
                    .clickable(role = Role.Button, onClick = onPause),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_pause),
                    contentDescription = stringResource(R.string.ugoira_pause),
                    tint = PIXIV_UGOIRA_ICON_TINT,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (error != null && state != UgoiraPlayState.PLAYING) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 12.dp),
                shape = RoundedCornerShape(50),
                color = Color(0xB3111827),
            ) {
                Text(
                    text = error,
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        }
    }
}

/**
 * 动图帧缓存（Kotlin 侧）：按需经 `ApiBridge.ugoiraFrame` 取帧，按显示宽度降采样解码，
 * 只保留当前帧 + 后 2 帧（共 3 张）；离页 [clear] 释放（Python 侧 zip/帧缓存另行上限淘汰）。
 */
private class UgoiraFrameStore(private val albumId: String) {
    private val mutex = Mutex()
    private val cache = LinkedHashMap<Int, Bitmap>()

    suspend fun get(index: Int, targetWidth: Int): Bitmap? {
        cache[index]?.let { return it }
        return mutex.withLock {
            cache[index]?.let { return@withLock it }
            val result = ApiBridge.ugoiraFrame(albumId, index, "pixiv")
            val bytes = (result as? ApiResult.Ok)?.value?.data
            val bitmap = bytes?.let {
                val target = if (targetWidth > 0) targetWidth else Int.MAX_VALUE
                withContext(Dispatchers.Default) { decodePixivSampled(it, target) }
            }
            if (bitmap != null) cache[index] = bitmap
            bitmap
        }
    }

    fun trimAround(current: Int, count: Int) {
        if (count <= 0) {
            cache.clear()
            return
        }
        val keep = HashSet<Int>()
        for (offset in 0..PIXIV_UGOIRA_PREDECODE_AHEAD) {
            keep.add((current + offset) % count)
        }
        val iterator = cache.keys.iterator()
        while (iterator.hasNext()) {
            if (iterator.next() !in keep) iterator.remove()
        }
    }

    fun clear() {
        cache.clear()
    }
}

@Composable
private fun PixivPinnedCard(
    detail: AlbumDetail,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 10.dp,
        tonalElevation = 2.dp,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_upward),
                contentDescription = stringResource(R.string.pixiv_detail_expand),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
            Spacer(Modifier.width(8.dp))
            PixivAuthorAvatar(detail.author, detail.authorId, 34.dp, url = detail.authorImage)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = detail.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = detail.author,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PixivDetailSheet(
    detail: AlbumDetail,
    related: PixivHomeLoad<List<AlbumItem>>,
    authorWorks: PixivHomeLoad<List<AlbumItem>>,
    onRetryRelated: () -> Unit,
    onRetryAuthorWorks: () -> Unit,
    onOpenRelatedAlbum: (String) -> Unit,
    onOpenPixivTag: (String, String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenSeries: (String) -> Unit = {},
    onDownload: () -> Unit,
    onLike: () -> Unit = {},
    onBookmark: () -> Unit = {},
    onFollowClick: () -> Unit = {},
    followed: Boolean = false,
    followBusy: Boolean = false,
    writeBusy: Boolean = false,
    onOpenOfficial: () -> Unit,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    inLater: Boolean = false,
    onToggleLater: () -> Unit = {},
    onTagLongClick: (String) -> Unit = {},
    comments: PixivCommentsState = PixivCommentsState(),
    onRetryComments: () -> Unit = {},
    onOpenComments: () -> Unit = {},
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 18.dp)) {
            PixivDetailHeader(
                detail = detail,
                onOpenArtist = onOpenArtist,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            Spacer(Modifier.height(10.dp))
            PixivDetailInfo(
                detail = detail,
                onOpenPixivTag = onOpenPixivTag,
                onDownload = onDownload,
                onOpenOfficial = onOpenOfficial,
                onLike = onLike,
                onBookmark = onBookmark,
                writeBusy = writeBusy,
                inLater = inLater,
                onToggleLater = onToggleLater,
                statusRes = statusRes,
                statusArg = statusArg,
                statusKind = statusKind,
                modifier = Modifier.padding(horizontal = 14.dp),
                onTagLongClick = onTagLongClick,
            )
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
            Spacer(Modifier.height(12.dp))
            PixivAuthorCard(
                detail = detail,
                authorWorks = authorWorks,
                onRetryAuthorWorks = onRetryAuthorWorks,
                onOpenAlbum = onOpenRelatedAlbum,
                onOpenArtist = onOpenArtist,
                modifier = Modifier.padding(horizontal = 14.dp),
                workStates = workStates,
                hideDownloaded = hideDownloaded,
                followed = followed,
                followBusy = followBusy,
                onFollowClick = onFollowClick,
            )
            Spacer(Modifier.height(10.dp))
            PixivSecondaryActionBar(
                detail = detail,
                onOpenSeries = onOpenSeries,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
            Spacer(Modifier.height(12.dp))
            PixivCommentsSection(
                state = comments,
                kind = "illust",
                onRetry = onRetryComments,
                onOpenAll = onOpenComments,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
            Spacer(Modifier.height(12.dp))
            PixivRelatedSection(
                related = related,
                onRetry = onRetryRelated,
                onOpenAlbum = onOpenRelatedAlbum,
                workStates = workStates,
                hideDownloaded = hideDownloaded,
            )
        }
    }
}

@Composable
private fun PixivDetailDrawer(
    detail: AlbumDetail,
    authorWorks: PixivHomeLoad<List<AlbumItem>>,
    onRetryAuthorWorks: () -> Unit,
    onOpenRelatedAlbum: (String) -> Unit,
    onOpenPixivTag: (String, String) -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenSeries: (String) -> Unit = {},
    onDownload: () -> Unit,
    onLike: () -> Unit = {},
    onBookmark: () -> Unit = {},
    onFollowClick: () -> Unit = {},
    followed: Boolean = false,
    followBusy: Boolean = false,
    writeBusy: Boolean = false,
    onOpenOfficial: () -> Unit,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    inLater: Boolean = false,
    onToggleLater: () -> Unit = {},
    onTagLongClick: (String) -> Unit = {},
    comments: PixivCommentsState = PixivCommentsState(),
    onRetryComments: () -> Unit = {},
    onOpenComments: () -> Unit = {},
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 16.dp, topEnd = 16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 16.dp,
        tonalElevation = 2.dp,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                ) { }
                .verticalScroll(rememberScrollState())
                .padding(bottom = 18.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 8.dp, end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onCollapse) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_downward),
                        contentDescription = stringResource(R.string.pixiv_detail_collapse),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                PixivAuthorAvatar(detail.author, detail.authorId, 36.dp, url = detail.authorImage)
                Spacer(Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = detail.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = detail.author,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.clickable(
                            enabled = detail.authorId.isNotBlank(),
                        ) { onOpenArtist(detail.authorId) },
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            PixivDetailInfo(
                detail = detail,
                onOpenPixivTag = onOpenPixivTag,
                onDownload = onDownload,
                onOpenOfficial = onOpenOfficial,
                onLike = onLike,
                onBookmark = onBookmark,
                writeBusy = writeBusy,
                inLater = inLater,
                onToggleLater = onToggleLater,
                statusRes = statusRes,
                statusArg = statusArg,
                statusKind = statusKind,
                modifier = Modifier.padding(horizontal = 14.dp),
                onTagLongClick = onTagLongClick,
            )
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
            Spacer(Modifier.height(12.dp))
            PixivAuthorCard(
                detail = detail,
                authorWorks = authorWorks,
                onRetryAuthorWorks = onRetryAuthorWorks,
                onOpenAlbum = onOpenRelatedAlbum,
                onOpenArtist = onOpenArtist,
                modifier = Modifier.padding(horizontal = 14.dp),
                workStates = workStates,
                hideDownloaded = hideDownloaded,
                followed = followed,
                followBusy = followBusy,
                onFollowClick = onFollowClick,
            )
            Spacer(Modifier.height(10.dp))
            PixivSecondaryActionBar(
                detail = detail,
                onOpenSeries = onOpenSeries,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
            Spacer(Modifier.height(12.dp))
            PixivCommentsSection(
                state = comments,
                kind = "illust",
                onRetry = onRetryComments,
                onOpenAll = onOpenComments,
                modifier = Modifier.padding(horizontal = 14.dp),
            )
        }
    }
}

@Composable
private fun PixivDetailHeader(
    detail: AlbumDetail,
    onOpenArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val artistClickable = detail.authorId.isNotBlank()
    Row(modifier = modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        PixivAuthorAvatar(
            name = detail.author,
            authorId = detail.authorId,
            size = 36.dp,
            modifier = Modifier.clickable(enabled = artistClickable) { onOpenArtist(detail.authorId) },
            url = detail.authorImage,
        )
        Spacer(Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = detail.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = detail.author,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clickable(enabled = artistClickable) { onOpenArtist(detail.authorId) },
            )
        }
    }
}

@Composable
private fun PixivDetailInfo(
    detail: AlbumDetail,
    onOpenPixivTag: (String, String) -> Unit,
    onDownload: () -> Unit,
    onOpenOfficial: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    writeBusy: Boolean,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    modifier: Modifier = Modifier,
    inLater: Boolean = false,
    onToggleLater: () -> Unit = {},
    onTagLongClick: (String) -> Unit = {},
) {
    Column(modifier = modifier.fillMaxWidth()) {
        PixivMetaLine(detail = detail)
        val tags = detail.tagsDetail.ifEmpty { detail.tagList.map { TagRef(it) } }
        if (tags.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            PixivTagFlow(
                tags = tags,
                category = if (detail.kind == MediaKind.MANGA) MediaKind.MANGA else MediaKind.ILLUST,
                onOpenPixivTag = onOpenPixivTag,
                onTagLongClick = onTagLongClick,
            )
        }
        val description = plainPixivDescription(detail.description)
        if (description.isNotBlank()) {
            Spacer(Modifier.height(11.dp))
            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        PixivActionBar(
            detail = detail,
            onDownload = onDownload,
            onOpenOfficial = onOpenOfficial,
            onLike = onLike,
            onBookmark = onBookmark,
            writeBusy = writeBusy,
            inLater = inLater,
            onToggleLater = onToggleLater,
            modifier = Modifier.padding(top = 12.dp),
        )
        if (statusKind != StatusKind.IDLE) {
            Spacer(Modifier.height(6.dp))
            StatusLine(res = statusRes, arg = statusArg, kind = statusKind)
        }
    }
}

@Composable
private fun PixivMetaLine(detail: AlbumDetail) {
    val date = formatPixivDate(detail.createdAt)
    val views = detail.viewsCount
    val likes = detail.likesCount
    val comments = detail.commentCount
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (date.isNotEmpty()) {
            Text(
                text = date,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        PixivMetaItem(stringResource(R.string.pixiv_detail_views_label), formatCount(views))
        PixivMetaItem(stringResource(R.string.pixiv_detail_likes_label), formatCount(likes))
        PixivMetaItem(stringResource(R.string.pixiv_detail_comments_label), formatCount(comments))
    }
}

@Composable
private fun PixivMetaItem(label: String, value: String) {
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
private fun PixivTagFlow(
    tags: List<TagRef>,
    category: String,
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
                        onClick = { onOpenPixivTag(name, category) },
                        onLongClick = { onTagLongClick(name) },
                    )
                    .padding(vertical = 2.dp),
            )
        }
    }
}

/**
 * 主操作栏（2026-12-27 第二轮口径）：收藏（点赞，单向）/ 书签（收藏）/ 待读 / 下载 / 官网；
 * 待读已从作者卡下方移回本栏「收藏之后」第 3 枚，[PixivSecondaryActionBar] 只留「查看系列」。
 */
@Composable
private fun PixivActionBar(
    detail: AlbumDetail,
    onDownload: () -> Unit,
    onOpenOfficial: () -> Unit,
    onLike: () -> Unit,
    onBookmark: () -> Unit,
    writeBusy: Boolean = false,
    inLater: Boolean = false,
    onToggleLater: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val caps = detail.capabilities
    val canDownload = caps["download"] ?: true
    val canOfficial = (caps["official_url"] ?: detail.url.isNotBlank()) && detail.url.isNotBlank()
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PixivActionTile(
            iconRes = if (detail.liked) R.drawable.ic_favorite else R.drawable.ic_favorite_border,
            label = stringResource(if (detail.liked) R.string.btn_liked else R.string.btn_like),
            extra = if (detail.likesCount > 0) formatCount(detail.likesCount) else null,
            onClick = onLike,
            modifier = Modifier.weight(1f),
            active = detail.liked,
            enabled = !detail.liked && !writeBusy,
        )
        PixivActionTile(
            iconRes = R.drawable.ic_bookmark,
            label = stringResource(R.string.pixiv_detail_favorite),
            extra = if (detail.bookmarks > 0) formatCount(detail.bookmarks) else null,
            onClick = onBookmark,
            modifier = Modifier.weight(1f),
            active = detail.favorited,
            enabled = !writeBusy,
        )
        PixivActionTile(
            iconRes = R.drawable.ic_bookmark,
            label = stringResource(
                if (inLater) R.string.later_added_tile else R.string.later_tile
            ),
            extra = null,
            onClick = onToggleLater,
            modifier = Modifier.weight(1f),
            active = inLater,
        )
        if (canDownload) {
            PixivActionTile(
                iconRes = R.drawable.ic_download,
                label = stringResource(R.string.pixiv_detail_download),
                extra = when {
                    isPixivUgoira(detail) -> stringResource(R.string.ugoira_badge)
                    detail.pages > 0 -> stringResource(R.string.pixiv_work_pages, detail.pages)
                    else -> null
                },
                onClick = onDownload,
                modifier = Modifier.weight(1f),
            )
        }
        if (canOfficial) {
            PixivActionTile(
                iconRes = R.drawable.ic_open_in_new,
                label = stringResource(R.string.pixiv_detail_official),
                extra = null,
                onClick = onOpenOfficial,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/** 次级操作行（作者卡下方）：只留「查看系列」（待读已移回主操作栏第 3 枚）；无系列时不显示。 */
@Composable
private fun PixivSecondaryActionBar(
    detail: AlbumDetail,
    onOpenSeries: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val seriesId = detail.seriesNav["seriesId"]?.toString()?.trim().orEmpty()
    if (seriesId.isEmpty()) return
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        PixivActionTile(
            iconRes = R.drawable.ic_bookmarks,
            label = stringResource(R.string.series_view),
            extra = null,
            onClick = { onOpenSeries(seriesId) },
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun PixivActionTile(
    iconRes: Int,
    label: String,
    extra: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    active: Boolean = false,
    enabled: Boolean = true,
) {
    val contentColor = when {
        active -> MaterialTheme.colorScheme.primary
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
        else -> MaterialTheme.colorScheme.onSurface
    }
    Surface(
        modifier = modifier.clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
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
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = contentColor,
            )
            if (!extra.isNullOrEmpty()) {
                Text(
                    text = extra,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PixivAuthorCard(
    detail: AlbumDetail,
    authorWorks: PixivHomeLoad<List<AlbumItem>>,
    onRetryAuthorWorks: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    onOpenArtist: (String) -> Unit,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    followed: Boolean = false,
    followBusy: Boolean = false,
    onFollowClick: () -> Unit = {},
) {
    val artistClickable = detail.authorId.isNotBlank()
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = artistClickable) { onOpenArtist(detail.authorId) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PixivAuthorAvatar(detail.author, detail.authorId, 40.dp, url = detail.authorImage)
            Spacer(Modifier.width(10.dp))
            Text(
                text = detail.author,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // Task 3.11.2：恢复作者卡关注按钮（未关注「加关注」/ 已关注；点击已关注由父级弹确认取关）
            OutlinedButton(
                onClick = onFollowClick,
                enabled = !followBusy && artistClickable,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(32.dp),
            ) {
                Text(
                    text = stringResource(
                        if (followed) R.string.pixiv_follow_state_followed else R.string.artist_follow
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }
        val works = workStates.filterVisible(
            authorWorks.data.orEmpty(), hideDownloaded, LocalSfw.current.enabled
        )
        if (authorWorks.loading || authorWorks.error != null || works.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            when {
                authorWorks.loading -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(3) {
                        SkeletonBox(
                            modifier = Modifier.size(PIXIV_AUTHOR_THUMB),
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
                        PixivAuthorWorkThumb(
                            item = item,
                            onClick = { onOpenAlbum(item.id) },
                            status = workStates.badgeFor(item),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        // 查看个人简介：Task 2.13 起可点，进入画师主页（2.12 为静态预留）。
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
private fun PixivAuthorWorkThumb(
    item: AlbumItem,
    onClick: () -> Unit,
    status: WorkBadge? = null,
) {
    val animated = isUgoiraWork(item)
    Box(
        modifier = Modifier
            .size(PIXIV_AUTHOR_THUMB)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
    ) {
        CoverImage(url = item.coverUrl, modifier = Modifier.fillMaxSize())
        if (animated) {
            // 动图作品：官方样式居中圆形播放图标（不叠页数角标）
            UgoiraPlayBadge(
                modifier = Modifier.align(Alignment.Center),
                size = 40.dp,
                contentDescription = stringResource(R.string.ugoira_badge),
            )
        } else if (item.pageCount > 0) {
            Surface(
                modifier = Modifier.align(Alignment.TopEnd).padding(6.dp),
                shape = RoundedCornerShape(50),
                color = Color(0xB3111827),
            ) {
                Text(
                    text = stringResource(R.string.pixiv_work_pages, item.pageCount),
                    color = Color.White,
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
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
}

@Composable
private fun PixivRelatedSection(
    related: PixivHomeLoad<List<AlbumItem>>,
    onRetry: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
) {
    val items = workStates.filterVisible(
        related.data.orEmpty(), hideDownloaded, LocalSfw.current.enabled
    )
    if (!related.loading && related.error == null && items.isEmpty()) return
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.pixiv_detail_related),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp),
        )
        Spacer(Modifier.height(10.dp))
        when {
            related.loading -> Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                repeat(3) {
                    WorkCardSkeleton(width = PIXIV_RELATED_CARD_WIDTH)
                }
            }

            related.error != null -> Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp),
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

            else -> LazyRow(
                contentPadding = PaddingValues(horizontal = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(items, key = { "${it.source}|${it.id}" }) { item ->
                    HorizontalWorkCard(
                        item = item,
                        onClick = { onOpenAlbum(item.id) },
                        width = PIXIV_RELATED_CARD_WIDTH,
                        status = workStates.badgeFor(item),
                    )
                }
            }
        }
    }
}

@Composable
internal fun PixivAuthorAvatar(
    name: String,
    authorId: String,
    size: Dp,
    modifier: Modifier = Modifier,
    /** 作者头像 URL（170px 大档）；为空或加载失败时回退首字头像。 */
    url: String = "",
) {
    val palette = listOf(
        MaterialTheme.colorScheme.primaryContainer to MaterialTheme.colorScheme.onPrimaryContainer,
        MaterialTheme.colorScheme.secondaryContainer to MaterialTheme.colorScheme.onSecondaryContainer,
        MaterialTheme.colorScheme.tertiaryContainer to MaterialTheme.colorScheme.onTertiaryContainer,
    )
    val pair = palette[(authorId.hashCode() and 0x7fffffff) % palette.size]
    Box(
        modifier = modifier.size(size).clip(CircleShape).background(pair.first),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = name.trim().take(1).ifEmpty { "?" },
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = pair.second,
        )
        if (url.isNotBlank()) {
            CoverImage(
                url = url,
                modifier = Modifier.matchParentSize().clip(CircleShape),
                maxWidthPx = coverTargetPx(size),
                avatar = true,
                placeholder = {},
            )
        }
    }
}

@Composable
private fun PixivDetailLoading(modifier: Modifier = Modifier) {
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
private fun PixivDetailError(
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

/**
 * 图片浏览层（独立全屏页）：左上返回、右上 ⋮ 菜单（保存画像）、左右滑动翻页；
 * 复用 JM 阅读器的双指缩放 / 平移（以手指为锚点、边界夹取、松手吸附回 1×、放大时锁翻页），
 * 保留双击 1×↔2× 缩放；点暗色区域不退出。
 */
@Composable
private fun PixivViewerDialog(
    pageCount: Int,
    initialIndex: Int,
    loadBytes: suspend (Int) -> ByteArray?,
    onDismiss: () -> Unit,
    onSave: (Int) -> Unit,
) {
    if (pageCount <= 0) return
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val pagerState = rememberPagerState(
            initialPage = initialIndex.coerceIn(0, pageCount - 1),
        ) { pageCount }
        var zoomedPage by remember { mutableStateOf(-1) }
        var menuOpen by remember { mutableStateOf(false) }
        Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
            HorizontalPager(
                state = pagerState,
                modifier = Modifier.fillMaxSize(),
                userScrollEnabled = zoomedPage != pagerState.currentPage,
                beyondViewportPageCount = 1,
            ) { page ->
                ZoomablePage(
                    pageIndex = page,
                    isCurrentPage = pagerState.currentPage == page,
                    loadBytes = loadBytes,
                    onZoomChanged = { zoomed ->
                        if (zoomed) zoomedPage = page else if (zoomedPage == page) zoomedPage = -1
                    },
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .align(Alignment.TopCenter)
                    .statusBarsPadding()
                    .padding(top = 8.dp, start = 4.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.btn_back),
                        tint = Color.White,
                    )
                }
                Spacer(Modifier.weight(1f))
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Text(text = "⋮", color = Color.White, fontSize = 26.sp)
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.pixiv_save_image)) },
                            onClick = {
                                menuOpen = false
                                onSave(pagerState.currentPage)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoomablePage(
    pageIndex: Int,
    isCurrentPage: Boolean,
    loadBytes: suspend (Int) -> ByteArray?,
    onZoomChanged: (Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var bitmap by remember(pageIndex) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(pageIndex) {
        val data = loadBytes(pageIndex)
        bitmap = if (data != null) withContext(Dispatchers.IO) { decodePixivZoom(data) } else null
    }
    val zoom = remember(pageIndex) { ZoomState(scope) }
    val magnified by remember { derivedStateOf { zoom.magnified } }
    LaunchedEffect(magnified) { onZoomChanged(magnified) }
    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) zoom.reset()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .onSizeChanged { zoom.viewport = it }
            .pointerInput(Unit) {
                detectZoomGestures(
                    vertical = false,
                    isMagnified = { zoom.magnified },
                    onGesture = { change, pan, centroid ->
                        zoom.onGesture(false, change, pan, centroid)
                    },
                    onEnd = { zoom.settle() },
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        if (zoom.magnified) zoom.reset() else zoom.zoomTo(2f)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        val current = bitmap
        if (current != null) {
            Image(
                bitmap = current.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = zoom.scale
                        scaleY = zoom.scale
                        translationX = zoom.offset.x
                        translationY = zoom.offset.y
                    },
            )
        } else {
            CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
        }
    }
}

/**
 * 估算当前可见的预览页：预览块是详情滚动内容的第一块，按各页宽高比累计高度，
 * 取滚动位置 + 预览宽 35% 所在页（用于驱动「只保留当前±1 位图」窗口）。纯函数便于单测。
 */
internal fun pixivActivePreviewIndex(
    metas: List<PreviewPageMeta>,
    widthPx: Int,
    scrollY: Int,
): Int {
    if (metas.isEmpty() || widthPx <= 0) return 0
    val focusY = scrollY + widthPx * 0.35f
    var top = 0f
    for (index in metas.indices) {
        val meta = metas[index]
        val ratio = if (meta.width > 0 && meta.height > 0) {
            meta.width.toFloat() / meta.height.toFloat()
        } else {
            3f / 4f
        }
        val pageHeight = widthPx / ratio.coerceAtLeast(0.1f)
        if (focusY < top + pageHeight) return index
        top += pageHeight
    }
    return metas.lastIndex
}

/** 详情预览位图保留窗口：当前页及后 2 页提前解码，并向回保留 2 页（含当前共最多约 5 张）。 */
internal fun pixivPreviewDecodeWindow(center: Int): IntRange =
    (center - PIXIV_PREVIEW_KEEP_BEHIND)..(center + PIXIV_PREVIEW_DECODE_AHEAD)

/** 当前可见页的解码顺序：当前页 → 后 2 页 → 前 2 页（只返回合法索引）。 */
internal fun pixivPreviewDecodeOrder(center: Int, total: Int): List<Int> {
    if (total <= 0) return emptyList()
    val safe = center.coerceIn(0, total - 1)
    val ahead = (safe..minOf(total - 1, safe + PIXIV_PREVIEW_DECODE_AHEAD)).toList()
    val behind = (safe - 1 downTo maxOf(0, safe - PIXIV_PREVIEW_KEEP_BEHIND)).toList()
    return ahead + behind
}

/** H10-6 详情预取顺序：先当前页 +1..+6，再其余页（不含当前页本身）。 */
internal fun pixivPreviewPrefetchOrder(total: Int, anchor: Int): List<Int> {
    if (total <= 0) return emptyList()
    val safe = anchor.coerceIn(0, total - 1)
    val ahead = (safe + 1..minOf(total - 1, safe + PIXIV_PREVIEW_PREFETCH_AHEAD)).toList()
    val rest = (0 until total).filter { it != safe && it !in ahead }
    return ahead + rest
}

/** 按 2 的幂计算降采样倍率，使结果长边不超过 [targetLongSide]；长边本就不超时返回 1（零降采样）。 */
internal fun pixivSampleSizeForLongSide(longSide: Int, targetLongSide: Int): Int {
    if (longSide <= 0 || targetLongSide <= 0) return 1
    var sample = 1
    while (longSide > targetLongSide * sample) sample *= 2
    return sample
}

/** 浏览层/放大：原图零降采样，仅单文件 >40MB 或长边 >8192px 时降到长边 ≤4096px。 */
internal fun pixivZoomSampleSize(longSide: Int, byteCount: Long): Int =
    if (byteCount > PIXIV_ZOOM_DOWNSAMPLE_BYTES || longSide > PIXIV_ZOOM_DOWNSAMPLE_LONG_SIDE_PX) {
        pixivSampleSizeForLongSide(longSide, PIXIV_ZOOM_MAX_LONG_SIDE_PX)
    } else {
        1
    }

/** 详情首屏预览：长边 min(原图长边, 2048px)，原图 ≤2048px 零降采样。 */
private fun decodePixivPreview(bytes: ByteArray): Bitmap? =
    decodePixivByLongSide(bytes) { longSide ->
        pixivSampleSizeForLongSide(longSide, PIXIV_PREVIEW_MAX_LONG_SIDE_PX)
    }

private fun decodePixivZoom(bytes: ByteArray): Bitmap? =
    decodePixivByLongSide(bytes) { longSide ->
        pixivZoomSampleSize(longSide, bytes.size.toLong())
    }

private inline fun decodePixivByLongSide(bytes: ByteArray, sampleFor: (Int) -> Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val sample = sampleFor(maxOf(bounds.outWidth, bounds.outHeight))
    return try {
        BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    } catch (_: Throwable) {
        null
    }
}

/** 按目标宽度降采样解码（同 AlbumScreen 的 `decodeSampled`，文件私有避免跨文件依赖）。 */
private fun decodePixivSampled(bytes: ByteArray, targetWidth: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2
    return try {
        BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    } catch (_: Throwable) {
        null
    }
}

internal fun formatPixivDate(raw: String): String {
    val cleaned = raw.trim()
    if (cleaned.isEmpty()) return ""
    val normalized = cleaned.replace('T', ' ')
    return if (normalized.length >= 16) normalized.substring(0, 16) else normalized
}

/** 把 Pixiv 描述里的轻量 HTML（`<br>`、段落与实体）转成纯文本，保留段落换行。 */
internal fun plainPixivDescription(raw: String): String {
    if (raw.isBlank()) return ""
    var text = raw
        .replace(Regex("(?i)<br\\s*/?>"), "\n")
        .replace(Regex("(?i)</p\\s*>"), "\n")
        .replace(Regex("<[^>]+>"), "")
    val entities = mapOf(
        "&amp;" to "&",
        "&lt;" to "<",
        "&gt;" to ">",
        "&quot;" to "\"",
        "&#39;" to "'",
        "&apos;" to "'",
        "&nbsp;" to " ",
    )
    entities.forEach { (from, to) -> text = text.replace(from, to) }
    text = text
        .replace(Regex("[ \\t]+\\n"), "\n")
        .replace(Regex("\\n{3,}"), "\n\n")
    return text.trim()
}

internal fun openPixivUrl(context: Context, url: String) {
    if (url.isEmpty()) return
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Throwable) {
        LogBridge.append("ERR", "无法打开链接：$url")
    }
}
