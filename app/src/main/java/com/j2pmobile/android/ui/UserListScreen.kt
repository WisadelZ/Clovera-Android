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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.R
import com.j2pmobile.android.UserProfile
import com.j2pmobile.android.UserWorkThumb
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.coverTargetPx
import com.j2pmobile.android.ui.components.SkeletonBox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 关注 / 粉丝列表每页条数（与 Python 侧 `USER_FOLLOW_PAGE_SIZE` 一致）。 */
private const val USER_LIST_PAGE_SIZE = 24

/** 关注 / 粉丝列表可变状态（由 [AppShell] 持有；个人首页入口 uid 为空=自己，画师页入口传画师 uid）。 */
class PixivUserListState {
    var kind by mutableStateOf("following")
    var uid by mutableStateOf("")
    var items by mutableStateOf<List<UserProfile>>(emptyList())
    var total by mutableStateOf(0)
    var totals by mutableStateOf<Map<String, Int>>(emptyMap())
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

    /** 进入页面时按入口重置（[uid] 留空 = 当前登录用户；[kind] `following` / `followers`）。 */
    fun reset(uid: String = "", kind: String = "following") {
        loadEpoch += 1
        this.uid = uid.trim()
        this.kind = if (kind == "followers") "followers" else "following"
        items = emptyList()
        total = 0
        totals = emptyMap()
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
     * 进入页面（#23 跨页复用）：同一入口（uid + kind）且已有加载结果时直接复用；
     * 入口不同或上次失败 / 未加载时再 [reset] 重新加载。
     */
    fun open(uid: String = "", kind: String = "following") {
        val normalizedUid = uid.trim()
        val normalizedKind = if (kind == "followers") "followers" else "following"
        val reusable = this.uid == normalizedUid && this.kind == normalizedKind &&
            loadedSeq == openSeq && error == null && loadMoreError == null &&
            !loggedOut && !loading && !loadingMore
        if (reusable) return
        reset(normalizedUid, normalizedKind)
    }

    internal fun nextEpoch(): Int {
        loadEpoch += 1
        return loadEpoch
    }

    internal fun epoch(): Int = loadEpoch
}

/** 关注 / 粉丝页展示快照（预览测试直接构造假数据）。 */
data class PixivUserListUiState(
    val kind: String = "following",
    val items: List<UserProfile> = emptyList(),
    val total: Int = 0,
    val totals: Map<String, Int> = emptyMap(),
    val hasMore: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val loadMoreError: String? = null,
    val loggedOut: Boolean = false,
    /** 是否显示行右侧关注按钮（自己的关注列表隐藏；他人关注列表与粉丝列表保留）。 */
    val showFollowButton: Boolean = true,
)

/**
 * Pixiv 关注 / 粉丝列表页（Task 3.9，版式按 `draft/following.html` `draft/followers.html`，调研见
 * `draft/research/following.md`）。
 *
 * 裁决（2026-12-25 / 第三轮 2026-12-27 修订）：
 * - 行内关注按钮已接真实写操作（关注 / 已关注 + 取关确认，乐观更新失败回滚）；自己的关注列表隐藏按钮，
 *   他人关注列表与粉丝列表保留；
 * - 关注行 4 格横排作品缩略图（`illusts` 优先、`novels` 补齐），点击进对应作品/小说详情；
 * - 接口返回 `total` 时在对应 tab 上显示总数；
 * - 画师页「N 已关注」本次接通为入口（以画师 uid 进入其关注列表）；
 * - 其余按调研稿：关注/粉丝 tabs 原地切换、用户行（头像/名/ID/简介/关注按钮）、加载更多、空态/错误回退、
 *   未登录整页登录引导、无底部导航与加载源按钮；接口结构与字段待登录抓包校准。
 */
@Composable
fun UserListScreen(
    state: PixivUserListState,
    onOpenArtist: (String) -> Unit,
    onOpenLogin: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenWork: (UserWorkThumb) -> Unit = {},
    onPixivError: PixivErrorReporter? = null,
) {
    val context = LocalContext.current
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
        val uid = state.uid
        scope.launch {
            PixivSession.hydrateLocal()
            val loginState = PixivSession.refreshLogin()
            if (token != state.epoch()) return@launch
            if (loginState == null || !loginState.loggedIn || loginState.expired) {
                state.loading = false
                state.loggedOut = true
                return@launch
            }
            when (val result = ApiBridge.pixivUserList(kind, uid, 0, USER_LIST_PAGE_SIZE)) {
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
                    state.totals = state.totals +
                        (kind to userListDisplayTotal(page.items.size, page.total))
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
        val uid = state.uid
        val nextOffset = state.offset
        scope.launch {
            val result = ApiBridge.pixivUserList(kind, uid, nextOffset, USER_LIST_PAGE_SIZE)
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
        state.kind = if (value == "followers") "followers" else "following"
        loadFirst()
    }

    // 新一次进入（reset 递增 openSeq）自动加载首屏；从画师页返回不重复请求
    LaunchedEffect(state.openSeq) {
        if (state.loadedSeq == state.openSeq) return@LaunchedEffect
        loadFirst()
    }

    // Task 3.11.2：行内关注/取关（已关注点击先确认；乐观更新失败回滚）
    var followBusyId by remember(state.openSeq) { mutableStateOf("") }
    var confirmUnfollow by remember(state.openSeq) { mutableStateOf<UserProfile?>(null) }

    fun performFollow(user: UserProfile, follow: Boolean, launchScope: CoroutineScope? = null) {
        if (user.id.isBlank() || followBusyId == user.id) return
        val launch = launchScope ?: scope
        val previous = user.followed
        followBusyId = user.id
        state.items = state.items.map {
            if (it.id == user.id) it.copy(followed = follow) else it
        }
        launch.launch {
            val result = if (follow) ApiBridge.pixivFollow(user.id) else ApiBridge.pixivUnfollow(user.id)
            followBusyId = ""
            when (result) {
                is ApiResult.Ok -> Unit
                is ApiResult.Err -> {
                    state.items = state.items.map {
                        if (it.id == user.id) it.copy(followed = previous) else it
                    }
                    if (onPixivError != null && isPixivDialogError(result)) {
                        onPixivError.invoke(result) { performFollow(user, follow, PixivActionScope) }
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

    fun onUserFollowClick(user: UserProfile) {
        if (followBusyId == user.id) return
        if (user.followed) confirmUnfollow = user else performFollow(user, true)
    }

    // 空闲预取：屏幕静止后往后预取最多 PREFETCH_MAX_PAGES 页（按 offset 推算页号；只预热缓存不改界面状态）
    val loadedPages = (state.offset / USER_LIST_PAGE_SIZE).coerceAtLeast(1)
    IdleListPrefetch(
        currentPage = loadedPages,
        totalPages = if (state.hasMore) loadedPages + PREFETCH_MAX_PAGES else loadedPages,
        ready = !state.loading && !state.loadingMore && state.loadMoreError == null &&
            !state.loggedOut && state.items.isNotEmpty(),
        coverOf = { profile -> profile.avatarUrl },
        fetchPage = { page ->
            val delta = page - loadedPages
            if (delta <= 0) {
                null
            } else {
                val nextOffset = state.offset + (delta - 1) * USER_LIST_PAGE_SIZE
                when (val result = ApiBridge.pixivUserList(state.kind, state.uid, nextOffset, USER_LIST_PAGE_SIZE)) {
                    is ApiResult.Ok -> result.value.items
                    is ApiResult.Err -> null
                }
            }
        },
    )

    UserListContent(
        ui = PixivUserListUiState(
            kind = state.kind,
            items = state.items,
            total = state.total,
            totals = state.totals,
            hasMore = state.hasMore,
            loading = state.loading,
            loadingMore = state.loadingMore,
            error = state.error,
            loadMoreError = state.loadMoreError,
            loggedOut = state.loggedOut,
            showFollowButton = !(state.uid.isBlank() && state.kind == "following"),
        ),
        onSelectKind = ::selectKind,
        onRetry = { loadFirst() },
        onLoadMore = ::loadMore,
        onOpenArtist = onOpenArtist,
        onOpenWork = onOpenWork,
        onFollowClick = { user -> onUserFollowClick(user) },
        onLogin = onOpenLogin,
        modifier = modifier,
    )
    confirmUnfollow?.let { user ->
        AlertDialog(
            onDismissRequest = { confirmUnfollow = null },
            title = { Text(stringResource(R.string.pixiv_unfollow_title)) },
            text = { Text(stringResource(R.string.pixiv_unfollow_message, user.name)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnfollow = null
                    performFollow(user, false)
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

/** 关注 / 粉丝页无状态界面（供预览测试注入假数据直接出图）。 */
@Composable
fun UserListContent(
    ui: PixivUserListUiState,
    modifier: Modifier = Modifier,
    onSelectKind: (String) -> Unit = {},
    onRetry: () -> Unit = {},
    onLoadMore: () -> Unit = {},
    onOpenArtist: (String) -> Unit = {},
    onOpenWork: (UserWorkThumb) -> Unit = {},
    onFollowClick: (UserProfile) -> Unit = {},
    onLogin: () -> Unit = {},
) {
    if (ui.loggedOut) {
        PixivLoggedOutGuide(
            title = stringResource(R.string.pixiv_follow_guest_title),
            desc = stringResource(R.string.pixiv_follow_guest_desc),
            actionLabel = stringResource(R.string.pixiv_user_login_action),
            onLogin = onLogin,
            modifier = modifier,
        )
        return
    }
    val listState = rememberLazyListState()
    val tail = rememberLazyListTail(listState)
    AutoLoadMoreEffect(
        tail = tail,
        resetKey = listOf(
            ui.kind,
            ui.items.firstOrNull()?.id,
        ),
        lastItemKey = ui.items.lastOrNull()?.id,
        hasMore = ui.hasMore,
        loading = ui.loading,
        loadingMore = ui.loadingMore,
        hasError = ui.error != null || ui.loadMoreError != null,
        enabled = !ui.loggedOut,
        onLoadMore = onLoadMore,
    )
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        item(key = "tabs") {
            UserListTabRow(kind = ui.kind, totals = ui.totals, onSelect = onSelectKind)
        }
        when {
            ui.loading -> items(count = 6, key = { "skeleton_$it" }) {
                UserRowSkeleton(showFollowButton = ui.showFollowButton)
            }

            ui.error != null -> item(key = "error") {
                PixivErrorBlock(
                    message = stringResource(R.string.pixiv_follow_load_failed, ui.error ?: ""),
                    onRetry = onRetry,
                )
            }

            ui.items.isEmpty() -> item(key = "empty") {
                PixivEmptyBlock(
                    text = stringResource(
                        if (ui.kind == "followers") {
                            R.string.pixiv_follow_empty_followers
                        } else {
                            R.string.pixiv_follow_empty_following
                        }
                    )
                )
            }

            else -> {
                items(items = ui.items, key = { "${it.source}|${it.id}" }) { user ->
                    UserListItemRow(
                        user = user,
                        onOpen = { onOpenArtist(user.id) },
                        onOpenWork = onOpenWork,
                        onFollowClick = { onFollowClick(user) },
                        showFollowButton = ui.showFollowButton,
                    )
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
                        modifier = Modifier.padding(horizontal = 14.dp),
                    )
                }
                if (ui.loadingMore || ui.loadMoreError != null) {
                    item(key = "load_more") {
                        PixivLoadMoreFooter(
                            loadingMore = ui.loadingMore,
                            hasMore = ui.hasMore,
                            errorText = ui.loadMoreError?.let {
                                stringResource(R.string.pixiv_follow_load_failed, it)
                            },
                            onLoadMore = onLoadMore,
                        )
                    }
                }
            }
        }
    }
}

/** 列表为空时按 0 计数（官方粉丝接口可能 total>0 但 users 为空，例如全部隐藏/不可见）。 */
internal fun userListDisplayTotal(itemCount: Int, total: Int): Int =
    if (itemCount > 0) total else 0

/** 顶部居中「关注 / 粉丝」tabs：选中主色 + 下划线；有总数时在 tab 上显示数字。 */
@Composable
private fun UserListTabRow(
    kind: String,
    totals: Map<String, Int>,
    onSelect: (String) -> Unit,
) {
    val tabs = listOf(
        "following" to stringResource(R.string.pixiv_user_following),
        "followers" to stringResource(R.string.pixiv_user_followers),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (value, label) ->
            val active = value == kind
            val count = totals[value] ?: 0
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onSelect(value) }
                    .padding(horizontal = 18.dp, vertical = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = label,
                        fontSize = 14.sp,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                        color = if (active) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        maxLines = 1,
                    )
                    if (count > 0) {
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = count.toString(),
                            fontSize = 11.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.height(3.dp))
                Box(
                    modifier = Modifier
                        .width(22.dp)
                        .height(2.dp)
                        .background(
                            if (active) MaterialTheme.colorScheme.primary else Color.Transparent,
                            RoundedCornerShape(1.dp),
                        ),
                )
            }
        }
    }
}

/** 用户行：头像 + 名字 / ID / 简介 + 右侧关注按钮；下方为行内作品缩略图（4 格横排，可点击）。 */
@Composable
private fun UserListItemRow(
    user: UserProfile,
    onOpen: () -> Unit,
    onOpenWork: (UserWorkThumb) -> Unit,
    onFollowClick: () -> Unit,
    showFollowButton: Boolean = true,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onOpen),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)),
                contentAlignment = Alignment.Center,
            ) {
                if (user.avatarUrl.isNotBlank()) {
                    CoverImage(
                        url = user.avatarUrl,
                        modifier = Modifier.fillMaxSize(),
                        maxWidthPx = coverTargetPx(44.dp),
                        avatar = true,
                    )
                } else {
                    Text(
                        text = user.name.take(1).ifBlank { "?" },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = user.name.ifBlank { "—" },
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(
                        R.string.pixiv_follow_id,
                        user.account.ifBlank { user.id },
                    ),
                    fontSize = 11.sp,
                    color = Color(0xFF8A94A6),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (user.comment.isNotBlank()) {
                    Text(
                        text = user.comment,
                        fontSize = 11.sp,
                        color = Color(0xFF8A94A6),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (showFollowButton) {
                Spacer(Modifier.width(8.dp))
                UserFollowButton(followed = user.followed, onClick = onFollowClick)
            }
        }
        val thumbs = user.workThumbs.take(4)
        if (thumbs.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                thumbs.forEach { thumb ->
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1f)
                            .clip(RoundedCornerShape(8.dp))
                            .clickable { onOpenWork(thumb) },
                    ) {
                        CoverImage(
                            url = thumb.url,
                            modifier = Modifier.fillMaxSize(),
                            maxWidthPx = coverTargetPx(72.dp),
                        )
                    }
                }
                repeat(4 - thumbs.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 行右侧关注按钮：已关注为灰描边「已关注」，未关注为主色描边「关注」（占位，不写数据）。 */
@Composable
private fun UserFollowButton(followed: Boolean, onClick: () -> Unit) {
    val borderColor = if (followed) {
        MaterialTheme.colorScheme.outlineVariant
    } else {
        MaterialTheme.colorScheme.primary
    }
    val contentColor = if (followed) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.primary
    }
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        color = Color.Transparent,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 0.dp,
    ) {
        Text(
            text = stringResource(
                if (followed) R.string.pixiv_follow_state_followed else R.string.pixiv_follow_action
            ),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun UserRowSkeleton(showFollowButton: Boolean = true) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SkeletonBox(
                modifier = Modifier.size(44.dp),
                shape = RoundedCornerShape(percent = 50),
            )
            Spacer(Modifier.width(10.dp))
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SkeletonBox(Modifier.width(110.dp).height(14.dp))
                SkeletonBox(Modifier.width(80.dp).height(10.dp))
                SkeletonBox(Modifier.width(170.dp).height(10.dp))
            }
            if (showFollowButton) {
                SkeletonBox(Modifier.width(56.dp).height(26.dp), shape = RoundedCornerShape(50))
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(4) {
                SkeletonBox(
                    modifier = Modifier.weight(1f).aspectRatio(1f),
                    shape = RoundedCornerShape(8.dp),
                )
            }
        }
    }
}
