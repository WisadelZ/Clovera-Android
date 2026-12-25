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

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumDetail
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.DownloadJob
import com.j2pmobile.android.DownloadMode
import com.j2pmobile.android.LogBridge
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PreviewPageMeta
import com.j2pmobile.android.R
import com.j2pmobile.android.TagRef
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.HorizontalWorkCard
import com.j2pmobile.android.ui.components.SkeletonBox
import com.j2pmobile.android.ui.components.WorkCardSkeleton
import com.j2pmobile.android.ui.components.formatCount
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 详情页贴边预览的解码目标像素宽（沿用「够用就好」的降采样策略，5 页不至于撑爆内存）。 */
private const val PIXIV_PREVIEW_TARGET_PX = 320

/** 作者卡作品缩略图与相关推荐卡宽度。 */
private val PIXIV_AUTHOR_THUMB = 112.dp
private val PIXIV_RELATED_CARD_WIDTH = 116.dp

/** 抽屉占屏高比例（参考 Pixiv App 展开卡片时约 6 成屏高）。 */
private const val PIXIV_DRAWER_HEIGHT_FRACTION = 0.68f

private val PIXIV_ZOOM_SCRIM = Color(0xCC000000)
private val PIXIV_SHEET_SCRIM = Color(0x99000000)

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
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val cacheKey = "pixiv|$albumId"

    val cachedDetail = remember(cacheKey) { cache.detail(cacheKey) }
    val cachedPreview = remember(cacheKey) { cache.preview(cacheKey) }

    var loading by remember(cacheKey) { mutableStateOf(cachedDetail == null) }
    var detail by remember(cacheKey) { mutableStateOf(cachedDetail) }
    var loadError by remember(cacheKey) { mutableStateOf<String?>(null) }

    var metas by remember(cacheKey) { mutableStateOf(cachedPreview?.metas ?: emptyList()) }
    var previewBytes by remember(cacheKey) { mutableStateOf(cachedPreview?.bytes ?: emptyList()) }
    var previewBitmaps by remember(cacheKey) {
        mutableStateOf<List<Bitmap?>>(cachedPreview?.thumbs ?: emptyList())
    }
    var previewLoading by remember(cacheKey) { mutableStateOf(cachedPreview == null) }
    var previewError by remember(cacheKey) { mutableStateOf<String?>(null) }

    var related by remember(cacheKey) {
        mutableStateOf(PixivHomeLoad<List<AlbumItem>>(loading = true))
    }
    var authorWorks by remember(cacheKey) {
        mutableStateOf(PixivHomeLoad<List<AlbumItem>>(loading = false))
    }

    var statusRes by remember(cacheKey) { mutableStateOf(R.string.status_ready) }
    var statusArg by remember(cacheKey) { mutableStateOf<String?>(null) }
    var statusKind by remember(cacheKey) { mutableStateOf(StatusKind.IDLE) }

    fun setStatus(res: Int, kind: StatusKind, arg: String? = null) {
        statusRes = res
        statusArg = arg
        statusKind = kind
    }

    suspend fun loadPreviewFromNetwork() {
        previewLoading = true
        previewError = null
        metas = emptyList()
        previewBytes = emptyList()
        previewBitmaps = emptyList()
        when (val result = ApiBridge.albumPreview(albumId, "pixiv")) {
            is ApiResult.Ok -> {
                val pageMetas = result.value
                val bytes = ArrayList<ByteArray>()
                val bitmaps = ArrayList<Bitmap?>()
                var failure: String? = null
                for (index in pageMetas.indices) {
                    when (val page = ApiBridge.albumPreviewPage(albumId, index, "pixiv")) {
                        is ApiResult.Ok -> {
                            val bitmap = withContext(Dispatchers.IO) {
                                decodePixivSampled(page.value.data, PIXIV_PREVIEW_TARGET_PX)
                            }
                            bytes.add(page.value.data)
                            bitmaps.add(bitmap)
                            previewBytes = bytes.toList()
                            previewBitmaps = bitmaps.toList()
                        }

                        is ApiResult.Err -> {
                            failure = page.message
                            break
                        }
                    }
                }
                if (failure != null) {
                    previewError = failure
                    metas = emptyList()
                    previewBytes = emptyList()
                    previewBitmaps = emptyList()
                } else {
                    metas = pageMetas
                    if (pageMetas.isNotEmpty() && bytes.size == pageMetas.size) {
                        cache.putPreview(
                            cacheKey,
                            AlbumPreview(pageMetas, bytes.toList(), bitmaps.toList()),
                        )
                    }
                }
            }

            is ApiResult.Err -> previewError = result.message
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
                    ApiBridge.historyAdd(albumId, result.value.title, result.value.author, "pixiv")
                }

                is ApiResult.Err -> loadError = result.message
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
                        .filter { it.id != albumId }
                        .distinctBy { it.id }
                        .take(10)
                    related = PixivHomeLoad(data = items)
                }

                is ApiResult.Err -> related = PixivHomeLoad(error = result.message)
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
                        .filter { it.id != albumId }
                        .distinctBy { it.id }
                        .take(4)
                    authorWorks = PixivHomeLoad(data = items)
                }

                is ApiResult.Err -> authorWorks = PixivHomeLoad(error = result.message)
            }
        }
    }

    fun downloadNow() {
        val mode = if (mergeMode()) DownloadMode.MERGE else DownloadMode.SEPARATE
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

    LaunchedEffect(cacheKey) {
        ApiBridge.historyAdd(albumId, source = "pixiv")
        val cached = cachedDetail
        if (cached != null) {
            ApiBridge.historyAdd(albumId, cached.title, cached.author, "pixiv")
        } else {
            loading = true
            loadError = null
            when (val result = ApiBridge.albumDetail(albumId, "pixiv")) {
                is ApiResult.Ok -> {
                    detail = result.value
                    cache.putDetail(cacheKey, result.value)
                    ApiBridge.historyAdd(albumId, result.value.title, result.value.author, "pixiv")
                }

                is ApiResult.Err -> loadError = result.message
            }
            loading = false
        }
    }

    LaunchedEffect(cacheKey) {
        if (cachedPreview == null) loadPreviewFromNetwork()
    }

    LaunchedEffect(cacheKey) {
        loadRelated()
    }

    LaunchedEffect(cacheKey, detail?.authorId, detail?.kind) {
        val uid = detail?.authorId.orEmpty()
        if (uid.isBlank()) {
            authorWorks = PixivHomeLoad(loading = false)
        } else {
            loadAuthorWorks(uid, detail?.kind.orEmpty())
        }
    }

    val current = detail
    when {
        loading && current == null -> PixivDetailLoading(modifier.fillMaxSize())
        current == null -> PixivDetailError(
            message = loadError,
            onRetry = ::retryDetail,
            modifier = modifier.fillMaxSize(),
        )

        else -> PixivAlbumDetailContent(
            albumId = albumId,
            detail = current,
            previewMetas = metas,
            previewBitmaps = previewBitmaps,
            previewBytes = previewBytes,
            previewLoading = previewLoading,
            previewError = previewError,
            onRetryPreview = { scope.launch { loadPreviewFromNetwork() } },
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
            onDownload = ::downloadNow,
            statusRes = statusRes,
            statusArg = statusArg,
            statusKind = statusKind,
            modifier = modifier,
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
    previewBitmaps: List<Bitmap?>,
    previewBytes: List<ByteArray>,
    previewLoading: Boolean,
    previewError: String?,
    onRetryPreview: () -> Unit,
    related: PixivHomeLoad<List<AlbumItem>>,
    authorWorks: PixivHomeLoad<List<AlbumItem>>,
    onRetryRelated: () -> Unit,
    onRetryAuthorWorks: () -> Unit,
    onOpenRelatedAlbum: (String) -> Unit,
    onOpenPixivTag: (String, String) -> Unit,
    onDownload: () -> Unit,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    modifier: Modifier = Modifier,
    initialDrawerOpen: Boolean = false,
    onOpenArtist: (String) -> Unit = {},
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    var zoomIndex by remember(albumId) { mutableStateOf(-1) }
    var drawerOpen by remember(albumId) { mutableStateOf(initialDrawerOpen) }
    var sheetTopInContent by remember(albumId) { mutableStateOf(Float.POSITIVE_INFINITY) }
    var viewportHeightPx by remember(albumId) { mutableStateOf(0) }

    val sheetEntered by remember(albumId) {
        derivedStateOf {
            viewportHeightPx > 0 &&
                sheetTopInContent < Float.POSITIVE_INFINITY &&
                scrollState.value + viewportHeightPx > sheetTopInContent
        }
    }
    val showPinned = !drawerOpen && !sheetEntered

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
                PixivPreviewSection(
                    metas = previewMetas,
                    bitmaps = previewBitmaps,
                    loading = previewLoading,
                    error = previewError,
                    totalPages = detail.pages,
                    onRetry = onRetryPreview,
                    onPageClick = { index -> zoomIndex = index },
                )
                PixivDetailSheet(
                    detail = detail,
                    related = related,
                    authorWorks = authorWorks,
                    onRetryRelated = onRetryRelated,
                    onRetryAuthorWorks = onRetryAuthorWorks,
                    onOpenRelatedAlbum = onOpenRelatedAlbum,
                    onOpenPixivTag = onOpenPixivTag,
                    onOpenArtist = onOpenArtist,
                    onDownload = onDownload,
                    onOpenOfficial = {
                        openPixivUrl(context, detail.url)
                    },
                    statusRes = statusRes,
                    statusArg = statusArg,
                    statusKind = statusKind,
                    modifier = Modifier.onGloballyPositioned { coords ->
                        sheetTopInContent = coords.positionInParent().y
                    },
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
                    onDownload = onDownload,
                    onOpenOfficial = { openPixivUrl(context, detail.url) },
                    statusRes = statusRes,
                    statusArg = statusArg,
                    statusKind = statusKind,
                    onCollapse = { drawerOpen = false },
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .height(drawerHeight),
                )
            }

            if (zoomIndex in previewBytes.indices) {
                PixivZoomOverlay(
                    bytes = previewBytes[zoomIndex],
                    index = zoomIndex,
                    count = previewBytes.size,
                    onPrev = { if (zoomIndex > 0) zoomIndex -= 1 },
                    onNext = { if (zoomIndex < previewBytes.lastIndex) zoomIndex += 1 },
                    onClose = { zoomIndex = -1 },
                )
            }
        }
    }
}

@Composable
private fun PixivPreviewSection(
    metas: List<PreviewPageMeta>,
    bitmaps: List<Bitmap?>,
    loading: Boolean,
    error: String?,
    totalPages: Int,
    onRetry: () -> Unit,
    onPageClick: (Int) -> Unit,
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
            metas.forEachIndexed { index, meta ->
                val bitmap = bitmaps.getOrNull(index)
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
                        .clickable(enabled = bitmap != null) { onPageClick(index) },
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
        }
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
            PixivAuthorAvatar(detail.author, detail.authorId, 34.dp)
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
    onDownload: () -> Unit,
    onOpenOfficial: () -> Unit,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    modifier: Modifier = Modifier,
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
                statusRes = statusRes,
                statusArg = statusArg,
                statusKind = statusKind,
                modifier = Modifier.padding(horizontal = 14.dp),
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
            )
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
            Spacer(Modifier.height(12.dp))
            PixivCommentsSection(modifier = Modifier.padding(horizontal = 14.dp))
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
    onDownload: () -> Unit,
    onOpenOfficial: () -> Unit,
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    onCollapse: () -> Unit,
    modifier: Modifier = Modifier,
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
                PixivAuthorAvatar(detail.author, detail.authorId, 36.dp)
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
                statusRes = statusRes,
                statusArg = statusArg,
                statusKind = statusKind,
                modifier = Modifier.padding(horizontal = 14.dp),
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
            )
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(
                modifier = Modifier.padding(horizontal = 14.dp),
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
            )
            Spacer(Modifier.height(12.dp))
            PixivCommentsSection(modifier = Modifier.padding(horizontal = 14.dp))
        }
    }
}

/** 评论区占位：当前 Pixiv 评论后端尚未接入，仅保留区块标题与真实说明，不渲染假输入框/假按钮。 */
@Composable
private fun PixivCommentsSection(modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.pixiv_detail_comments_label),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.pixiv_detail_comments_pending),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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
    statusRes: Int,
    statusArg: String?,
    statusKind: StatusKind,
    modifier: Modifier = Modifier,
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

@Composable
private fun PixivTagFlow(
    tags: List<TagRef>,
    category: String,
    onOpenPixivTag: (String, String) -> Unit,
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
                    .clickable { onOpenPixivTag(name, category) }
                    .padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun PixivActionBar(
    detail: AlbumDetail,
    onDownload: () -> Unit,
    onOpenOfficial: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val caps = detail.capabilities
    val canDownload = caps["download"] ?: true
    val canOfficial = (caps["official_url"] ?: detail.url.isNotBlank()) && detail.url.isNotBlank()
    if (!canDownload && !canOfficial) return
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (canDownload) {
            PixivActionTile(
                iconRes = R.drawable.ic_download,
                label = stringResource(R.string.pixiv_detail_download),
                extra = if (detail.pages > 0) {
                    stringResource(R.string.pixiv_work_pages, detail.pages)
                } else {
                    null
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

@Composable
private fun PixivActionTile(
    iconRes: Int,
    label: String,
    extra: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.clickable(onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        tonalElevation = 0.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(
                painter = painterResource(iconRes),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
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
            PixivAuthorAvatar(detail.author, detail.authorId, 40.dp)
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
            // 关注按钮：按主人裁决（方案1）暂不渲染，待 Task 3.11 写操作落地后补回。
        }
        val works = authorWorks.data.orEmpty()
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
) {
    Box(
        modifier = Modifier
            .size(PIXIV_AUTHOR_THUMB)
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(onClick = onClick),
    ) {
        CoverImage(url = item.coverUrl, modifier = Modifier.fillMaxSize())
        if (item.pageCount > 0) {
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
    }
}

@Composable
private fun PixivRelatedSection(
    related: PixivHomeLoad<List<AlbumItem>>,
    onRetry: () -> Unit,
    onOpenAlbum: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = related.data.orEmpty()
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
                    )
                }
            }
        }
    }
}

@Composable
private fun PixivAuthorAvatar(
    name: String,
    authorId: String,
    size: Dp,
    modifier: Modifier = Modifier,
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

/** 放大查看层：暗底铺满内容区，右上关闭，两侧在已加载预览页间切换；当前页现解全尺寸。 */
@Composable
private fun PixivZoomOverlay(
    bytes: ByteArray,
    index: Int,
    count: Int,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onClose: () -> Unit,
) {
    var bitmap by remember(bytes) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(bytes) {
        bitmap = withContext(Dispatchers.IO) {
            try {
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (_: Throwable) {
                null
            }
        }
    }
    Box(modifier = Modifier.fillMaxSize().background(PIXIV_ZOOM_SCRIM)) {
        IconButton(
            onClick = onClose,
            modifier = Modifier.align(Alignment.TopEnd).padding(8.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_close),
                contentDescription = stringResource(R.string.btn_close),
                tint = Color.White,
            )
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight()
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onPrev, enabled = index > 0) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_left),
                    contentDescription = stringResource(R.string.btn_prev_page),
                    tint = Color.White,
                )
            }
            Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                val current = bitmap
                if (current != null) {
                    Image(
                        bitmap = current.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp)
                }
            }
            IconButton(onClick = onNext, enabled = index < count - 1) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = stringResource(R.string.btn_next_page),
                    tint = Color.White,
                )
            }
        }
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

private fun formatPixivDate(raw: String): String {
    val cleaned = raw.trim()
    if (cleaned.isEmpty()) return ""
    val normalized = cleaned.replace('T', ' ')
    return if (normalized.length >= 16) normalized.substring(0, 16) else normalized
}

/** 把 Pixiv 描述里的轻量 HTML（`<br>`、段落与实体）转成纯文本，保留段落换行。 */
private fun plainPixivDescription(raw: String): String {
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
