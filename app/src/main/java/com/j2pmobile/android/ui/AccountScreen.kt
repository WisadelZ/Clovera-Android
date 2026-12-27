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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j2pmobile.android.AccountProfile
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.CheckinResult
import com.j2pmobile.android.PixivLoginState
import com.j2pmobile.android.R
import com.j2pmobile.android.ShelfItem
import com.j2pmobile.android.TagItem
import com.j2pmobile.android.ui.components.AlbumCard
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.coverTargetPx
import com.j2pmobile.android.ui.components.NeutralBadge
import com.j2pmobile.android.ui.components.ShelfGridRows
import com.j2pmobile.android.ui.components.SourceBadge
import com.j2pmobile.android.ui.components.TagSearchChoiceDialog
import kotlinx.coroutines.launch

/** 签到结果码（与 `core/checkin.py` 一致）。 */
private const val CHECKIN_SUCCESS = 0
private const val CHECKIN_ALREADY = 1

/** 「已登录账号」框的高度与条目高度（与桌面版一致）。 */
private val SAVED_ACCOUNTS_HEIGHT = 140.dp
private val AVATAR_SIZE = 72.dp

/** 账号中心来源卡头像直径（Task 3.5，按 `draft/account.html` 的 `.avatar.md`）。 */
private val ACCOUNT_SOURCE_AVATAR = 36.dp

/**
 * 账号页的可变状态（由 [AppShell] 持有，切走再回来不会丢）。
 *
 * 与桌面版一致：未登录（或点过「切换账号」）时展示登录界面；登录后展示头像 / 昵称 /
 * 账号状态 / 收藏预览与四个功能按钮。
 */
class AccountState {

    /** 本地账号状态是否已读过一次。 */
    var loaded by mutableStateOf(false)
    var loading by mutableStateOf(true)

    var profile by mutableStateOf<AccountProfile?>(null)
    var accounts by mutableStateOf<List<String>>(emptyList())

    /** 「切换账号」：仍是登录态，但展示登录界面（含已登录账号列表）。 */
    var pickerMode by mutableStateOf(false)

    /** 已登录账号列表里被点中的条目；只有选中的条目才显示勾 / 叉按钮。 */
    var selectedAccount by mutableStateOf<String?>(null)

    var usernameInput by mutableStateOf("")
    var passwordInput by mutableStateOf("")
    var loggingIn by mutableStateOf(false)
    var checkingIn by mutableStateOf(false)

    /**
     * 预览作废序号：外部（清缓存 / 导入本地数据 / 刷新）把数据标记为过期时 +1，
     * 三个预览的 [LaunchedEffect] 都以它为 key，从而重新拉取。
     */
    var previewSeq by mutableStateOf(0)

    // ---- 收藏预览（null = 还没取过）
    var preview by mutableStateOf<List<AlbumItem>?>(null)
    var previewError by mutableStateOf<String?>(null)
    var favoritesExpanded by mutableStateOf(true)

    // ---- tag 收藏预览（本地存储，与账号无关；null = 还没取过）
    var tagPreview by mutableStateOf<List<TagItem>?>(null)
    var tagPreviewError by mutableStateOf<String?>(null)
    var tagsExpanded by mutableStateOf(true)

    // ---- 浏览历史预览（本地存储，与账号无关；null = 还没取过）
    var historyPreview by mutableStateOf<List<AlbumItem>?>(null)
    var historyPreviewError by mutableStateOf<String?>(null)
    var historyExpanded by mutableStateOf(true)

    // ---- 继续阅读 / 待读预览（Task 2.17；折叠菜单默认收起，展开前 4 条 2×2）
    var continuePreview by mutableStateOf<List<ShelfItem>?>(null)
    var continuePreviewError by mutableStateOf<String?>(null)
    var continueExpanded by mutableStateOf(false)
    var laterPreview by mutableStateOf<List<ShelfItem>?>(null)
    var laterPreviewError by mutableStateOf<String?>(null)
    var laterExpanded by mutableStateOf(false)

    var statusRes by mutableStateOf(R.string.status_ready)
    var statusArg by mutableStateOf<String?>(null)
    var statusKind by mutableStateOf(StatusKind.IDLE)

    val loggedIn: Boolean get() = profile != null

    /** 展示登录界面还是已登录界面。 */
    val showLogin: Boolean get() = profile == null || pickerMode

    fun setStatus(res: Int, kind: StatusKind, arg: String? = null) {
        statusRes = res
        statusArg = arg
        statusKind = kind
    }
}

/**
 * 账号中心主屏（Task 3.5 统一账号中心）：
 * - 「来源账号」分组：JMComic / Pixiv 来源摘要卡（整卡可点，进对应来源详情）+「规划中」占位卡；
 * - 「本地数据（跨来源统一）」分组：沿用既有四组折叠预览（标签收藏 / 浏览历史 / 继续阅读 / 待读）；
 * - 顶部不加提示条、底部不加说明（2026-12-25 裁决）；
 * - Pixiv 卡进主屏即联网校验登录态，联网失败退回本地记录展示（2026-12-25 裁决）。
 */
@Composable
fun AccountScreen(
    state: AccountState,
    onOpenJmAccount: () -> Unit,
    onOpenPixivAccount: () -> Unit,
    /** 本地标签收藏折叠菜单「查看更多」：进标签收藏完整页。 */
    onOpenTagFavorites: () -> Unit,
    /** 本地浏览历史折叠菜单「查看更多」：进浏览历史完整页。 */
    onOpenHistory: () -> Unit,
    /** 预览 tag 双选：在 JM 搜索（全部模式）。 */
    onOpenJmTagSearch: (String) -> Unit,
    /** 预览 tag 双选：在 Pixiv 标签搜索。 */
    onOpenPixivTagSearch: (String) -> Unit,
    /** 「继续阅读」折叠菜单的「查看更多」：进继续阅读完整页（Task 2.17）。 */
    onOpenContinueReading: () -> Unit = {},
    /** 「待读」折叠菜单的「查看更多」：进待读完整页。 */
    onOpenLater: () -> Unit = {},
    /** 点继续阅读条目：小说直进阅读器 / 漫画发起阅读会话并跳到上次页。 */
    onContinueItem: (ShelfItem) -> Unit = {},
    /** 点待读条目：进作品详情页。 */
    onLaterItem: (ShelfItem) -> Unit = {},
    /** 点浏览历史里的作品条目（带来源与 r18，供安全模式拦截与多源详情用）。 */
    onOpenAlbumItem: ((AlbumItem) -> Unit)? = null,
    /** Task 4.9：进入「画师订阅」页（入口在本地数据区域）。 */
    onOpenSubscriptions: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val pixivLogin = PixivSession.login

    // JMComic 摘要卡：首次进入读一次本地账号状态（读加密文件，不走网络）
    LaunchedEffect(Unit) {
        if (state.loaded) return@LaunchedEffect
        state.loading = true
        when (val result = ApiBridge.accountState()) {
            is ApiResult.Ok -> {
                state.profile = result.value.profile
                state.accounts = result.value.accounts
            }

            is ApiResult.Err -> state.setStatus(R.string.status_error_hint, StatusKind.ERR, result.message)
        }
        state.loaded = true
        state.loading = false
    }

    // Pixiv 摘要卡：先用本地账号记录即时展示，再按 TTL 后台校验（失败保留本地记录，不打断卡片）
    LaunchedEffect(state.previewSeq) {
        PixivSession.hydrateLocal()
        PixivSession.refreshLogin(force = state.previewSeq > 0)
    }

    // tag 收藏预览（本地存储，与账号无关）：进账号中心就拉一次，只展示前 8 个
    LaunchedEffect(state.previewSeq) {
        when (val result = ApiBridge.tagPreview(8)) {
            is ApiResult.Ok -> {
                state.tagPreview = result.value
                state.tagPreviewError = null
            }

            is ApiResult.Err -> {
                state.tagPreview = emptyList()
                state.tagPreviewError = result.message
            }
        }
    }

    // 浏览历史预览（本地存储，与账号无关）：进账号中心就拉一次，只展示前 9 本
    LaunchedEffect(state.previewSeq) {
        when (val result = ApiBridge.historyPreview(9)) {
            is ApiResult.Ok -> {
                state.historyPreview = result.value
                state.historyPreviewError = null
            }

            is ApiResult.Err -> {
                state.historyPreview = emptyList()
                state.historyPreviewError = result.message
            }
        }
    }

    // 继续阅读 / 待读预览（本地存储，与账号无关；Task 2.17）：折叠菜单展开前只取前 4 条
    suspend fun reloadContinuePreview() {
        when (val result = ApiBridge.progressList(4)) {
            is ApiResult.Ok -> {
                state.continuePreview = result.value
                state.continuePreviewError = null
            }

            is ApiResult.Err -> {
                state.continuePreview = emptyList()
                state.continuePreviewError = result.message
            }
        }
    }

    suspend fun reloadLaterPreview() {
        when (val result = ApiBridge.laterList(4)) {
            is ApiResult.Ok -> {
                state.laterPreview = result.value
                state.laterPreviewError = null
            }

            is ApiResult.Err -> {
                state.laterPreview = emptyList()
                state.laterPreviewError = result.message
            }
        }
    }

    LaunchedEffect(state.previewSeq) {
        reloadContinuePreview()
        reloadLaterPreview()
    }

    /** 继续阅读折叠菜单里移除一条：成功后就地更新预览，失败提示并保留。 */
    fun removeContinueItem(item: ShelfItem) {
        scope.launch {
            when (val result = ApiBridge.progressRemove(item.source, item.kind, item.id)) {
                is ApiResult.Ok -> {
                    state.continuePreview = state.continuePreview?.filterNot {
                        it.source == item.source && it.kind == item.kind && it.id == item.id
                    }
                    Toast.makeText(context, R.string.shelf_removed, Toast.LENGTH_SHORT).show()
                }

                is ApiResult.Err -> Toast.makeText(
                    context,
                    context.getString(R.string.status_error_hint, result.message),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    /** 待读折叠菜单里移除一条：成功后就地更新预览，失败提示并保留。 */
    fun removeLaterItem(item: ShelfItem) {
        scope.launch {
            when (val result = ApiBridge.laterRemove(item.id, item.source)) {
                is ApiResult.Ok -> {
                    state.laterPreview = state.laterPreview?.filterNot {
                        it.source == item.source && it.id == item.id
                    }
                    Toast.makeText(context, R.string.shelf_removed, Toast.LENGTH_SHORT).show()
                }

                is ApiResult.Err -> Toast.makeText(
                    context,
                    context.getString(R.string.status_error_hint, result.message),
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    AccountCenterContent(
        state = state,
        pixivLogin = pixivLogin,
        onOpenJmAccount = onOpenJmAccount,
        onOpenPixivAccount = onOpenPixivAccount,
        onOpenTagFavorites = onOpenTagFavorites,
        onOpenHistory = onOpenHistory,
        onOpenJmTagSearch = onOpenJmTagSearch,
        onOpenPixivTagSearch = onOpenPixivTagSearch,
        onOpenContinueReading = onOpenContinueReading,
        onOpenLater = onOpenLater,
        onContinueItem = onContinueItem,
        onLaterItem = onLaterItem,
        onOpenAlbumItem = onOpenAlbumItem,
        onRemoveContinue = { removeContinueItem(it) },
        onRemoveLater = { removeLaterItem(it) },
        onOpenSubscriptions = onOpenSubscriptions,
        modifier = modifier,
    )
}

/**
 * 账号中心主屏无状态界面（Task 3.5）：来源摘要卡 + 本地数据四组折叠预览。
 * 供 [AccountScreen] 真状态调用，也供预览测试注入假数据直接出图。
 */
@Composable
fun AccountCenterContent(
    state: AccountState,
    pixivLogin: PixivLoginState?,
    onOpenJmAccount: () -> Unit,
    onOpenPixivAccount: () -> Unit,
    onOpenTagFavorites: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenJmTagSearch: (String) -> Unit,
    onOpenPixivTagSearch: (String) -> Unit,
    onOpenContinueReading: () -> Unit = {},
    onOpenLater: () -> Unit = {},
    onContinueItem: (ShelfItem) -> Unit = {},
    onLaterItem: (ShelfItem) -> Unit = {},
    onOpenAlbumItem: ((AlbumItem) -> Unit)? = null,
    onRemoveContinue: (ShelfItem) -> Unit = {},
    onRemoveLater: (ShelfItem) -> Unit = {},
    onOpenSubscriptions: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val openItem: (AlbumItem) -> Unit = { item -> onOpenAlbumItem?.invoke(item) }
    // ---- 来源卡摘要（2026-12-25 裁决：精简摘要；未登录主标题用「来源 + 账号」）
    val jmProfile = state.profile
    val jmFallbackTitle = stringResource(R.string.account_jm_title)
    val jmTitle = jmProfile
        ?.let { p -> p.nickname.ifBlank { p.username }.ifBlank { jmFallbackTitle } }
        ?: jmFallbackTitle
    val jmSubtitle = if (jmProfile == null) {
        stringResource(R.string.account_jm_sub_logged_out)
    } else {
        stringResource(
            R.string.account_jm_sub_logged_in,
            jmProfile.level?.let { "Lv.$it" } ?: "—",
            jmProfile.uid.ifBlank { "—" },
        )
    }
    val pixivFallbackTitle = stringResource(R.string.account_pixiv_title)
    val pixiv = pixivLogin
    val pixivLogged = pixiv != null && (pixiv.loggedIn || pixiv.expired)
    val pixivTitle = if (!pixivLogged) {
        pixivFallbackTitle
    } else {
        pixiv!!.nickname.ifBlank { pixivFallbackTitle }
    }
    val pixivSubtitle = when {
        !pixivLogged -> stringResource(R.string.account_pixiv_sub_logged_out)
        pixiv!!.expired -> stringResource(R.string.account_pixiv_sub_expired)
        else -> stringResource(
            R.string.account_pixiv_sub_logged_in,
            pixiv!!.userId.ifBlank { "—" },
        )
    }


    // 用 LazyColumn 而不是「Column + verticalScroll」：可视区外的内容不参与组合与布局
    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { AccountGroupTitle(stringResource(R.string.account_source_group)) }
        item {
            SourceAccountCard(
                title = jmTitle,
                subtitle = jmSubtitle,
                avatarUrl = jmProfile?.avatarUrl.orEmpty(),
                source = "jm",
                badgeLabel = stringResource(R.string.account_badge_jm),
                onClick = onOpenJmAccount,
            )
        }
        item {
            SourceAccountCard(
                title = pixivTitle,
                subtitle = pixivSubtitle,
                avatarUrl = pixiv?.avatar.orEmpty(),
                source = "pixiv",
                badgeLabel = stringResource(R.string.source_name_pixiv),
                onClick = onOpenPixivAccount,
            )
        }
        item { PlannedSourceCard() }
        item { AccountGroupTitle(stringResource(R.string.account_local_group)) }
        item {
            TagFavoritesSection(
                expanded = state.tagsExpanded,
                onToggleExpanded = { state.tagsExpanded = !state.tagsExpanded },
                items = state.tagPreview,
                error = state.tagPreviewError,
                onOpenTagFavorites = onOpenTagFavorites,
                onOpenJmTagSearch = onOpenJmTagSearch,
                onOpenPixivTagSearch = onOpenPixivTagSearch,
            )
        }
        item {
            HistorySection(
                expanded = state.historyExpanded,
                onToggleExpanded = { state.historyExpanded = !state.historyExpanded },
                items = state.historyPreview,
                error = state.historyPreviewError,
                onOpenHistory = onOpenHistory,
                onOpenAlbum = openItem,
            )
        }
        item {
            ShelfPreviewSection(
                titleRes = R.string.continue_reading_title,
                expanded = state.continueExpanded,
                onToggleExpanded = { state.continueExpanded = !state.continueExpanded },
                items = state.continuePreview,
                error = state.continuePreviewError,
                loadingRes = R.string.continue_loading,
                emptyRes = R.string.continue_empty,
                errorTemplateRes = R.string.continue_load_failed,
                onViewMore = onOpenContinueReading,
                onOpenItem = onContinueItem,
                onRemoveItem = { onRemoveContinue(it) },
            )
        }
        item {
            ShelfPreviewSection(
                titleRes = R.string.later_title,
                expanded = state.laterExpanded,
                onToggleExpanded = { state.laterExpanded = !state.laterExpanded },
                items = state.laterPreview,
                error = state.laterPreviewError,
                loadingRes = R.string.later_loading,
                emptyRes = R.string.later_empty,
                errorTemplateRes = R.string.later_load_failed,
                onViewMore = onOpenLater,
                onOpenItem = onLaterItem,
                onRemoveItem = { onRemoveLater(it) },
            )
        }
        // Task 4.9 画师订阅入口（主人裁决 2026-12-25：放账号中心本地数据区域）
        item { SubscriptionsEntryRow(onClick = onOpenSubscriptions) }
    }
}

/** 「画师订阅」入口行（头像图标 + 标题 + 说明 + 右侧箭头，整行可点）。 */
@Composable
private fun SubscriptionsEntryRow(onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_person),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(20.dp),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = stringResource(R.string.subscriptions_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = stringResource(R.string.subscriptions_entry_hint),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 账号中心来源卡：头像 + 主标题 + 来源全称角标 + 摘要副行 + 右侧箭头（整卡可点）。 */
@Composable
private fun SourceAccountCard(
    title: String,
    subtitle: String,
    avatarUrl: String,
    source: String,
    badgeLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SourceAvatar(avatarUrl)
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(4.dp))
                SourceBadge(source = source, label = badgeLabel)
            }
            Text(
                text = subtitle,
                fontSize = 11.sp,
                color = Color(0xFF8A94A6),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = Color(0xFFB6BFCC),
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 「规划中」占位来源卡：虚线边框、不可点、无箭头（颜色走主题，深色模式跟随）。 */
@Composable
private fun PlannedSourceCard(modifier: Modifier = Modifier) {
    val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
    val outlineVariant = MaterialTheme.colorScheme.outlineVariant
    val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(surfaceVariant.copy(alpha = 0.45f))
            .drawBehind {
                drawRoundRect(
                    color = outlineVariant,
                    style = Stroke(
                        width = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 6f)),
                    ),
                    cornerRadius = CornerRadius(12.dp.toPx()),
                )
            }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(ACCOUNT_SOURCE_AVATAR)
                .clip(CircleShape)
                .background(surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_person),
                contentDescription = null,
                tint = onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.account_plan_name),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(4.dp))
                NeutralBadge(text = stringResource(R.string.account_plan_badge))
            }
            Text(
                text = stringResource(R.string.account_plan_sub),
                fontSize = 11.sp,
                color = onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 来源卡头像（36dp 圆形；无头像 URL 时用灰底人形占位）。 */
@Composable
private fun SourceAvatar(url: String) {
    if (url.isNotBlank()) {
        CoverImage(
            url = url,
            modifier = Modifier
                .size(ACCOUNT_SOURCE_AVATAR)
                .clip(CircleShape),
            maxWidthPx = coverTargetPx(ACCOUNT_SOURCE_AVATAR),
            avatar = true,
        )
    } else {
        Box(
            modifier = Modifier
                .size(ACCOUNT_SOURCE_AVATAR)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_person),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
    }
}

/** 账号中心分组标题（「来源账号」/「本地数据（跨来源统一）」）。 */
@Composable
private fun AccountGroupTitle(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color(0xFF8A94A6),
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 6.dp),
    )
}

/**
 * 来源详情页（JM）：原账号页的 JM 内容（登录 / 账号状态 / 签到 / 切换与退出 / 收藏预览）。
 *
 * 与桌面版一致：
 * - 未登录或「切换账号」时是登录界面（提示语 + 账号 + 密码 + 登录按钮 + 已登录账号框）；
 * - 登录后是头像 + 昵称 + 等级 / 经验 / 收藏 / J 币，加折叠的收藏预览与四个功能按钮；
 * - 签到完成后弹窗展示当月 / 连续天数与当天奖励，并顺手刷新账号状态（签到改 J 币与经验）。
 *
 * 安卓端差异：
 * - **「已登录账号」的勾 / 叉改为「点击条目选中（高亮）后才显示」**（用户 2026-10-05 指定，
 *   取代桌面版的「鼠标悬浮才显示」——手机没有 hover）；
 * - 刷新按钮从顶栏移到页面内右上角（顶栏在外壳层，账号页已有齿轮，再挤一个不划算）；
 * - 头像与收藏封面都走 Kotlin 原生取图 + `LruCache`（桌面版是 Python 取字节）。
 */
@Composable
fun JmAccountScreen(
    state: AccountState,
    onOpenAlbum: (String) -> Unit,
    onOpenFavorites: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val openItem: (AlbumItem) -> Unit = { item -> onOpenAlbum(item.id) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var checkinResult by remember { mutableStateOf<CheckinResult?>(null) }
    var checkinError by remember { mutableStateOf<String?>(null) }

    // 首次进入读一次本地账号状态（读加密文件，不走网络）
    LaunchedEffect(Unit) {
        if (state.loaded) return@LaunchedEffect
        state.loading = true
        when (val result = ApiBridge.accountState()) {
            is ApiResult.Ok -> {
                state.profile = result.value.profile
                state.accounts = result.value.accounts
            }

            is ApiResult.Err -> state.setStatus(R.string.status_error_hint, StatusKind.ERR, result.message)
        }
        state.loaded = true
        state.loading = false
    }

    // 收藏预览：进账号页就拉一次（账号页只展示前 9 本）。
    //
    // **不要**用「已经取过就跳过」的守卫：账号页在离开（去详情 / 收藏页 / 搜索页）时
    // 会离开组合，回来时本副作用会重新执行 —— 正好借它拿到最新数据，
    // 否则刚浏览完回到账号页，看到的还是上一次的旧列表。
    LaunchedEffect(state.profile?.username, state.pickerMode, state.previewSeq) {
        if (state.profile == null || state.pickerMode) return@LaunchedEffect
        when (val result = ApiBridge.favoritePreview(9)) {
            is ApiResult.Ok -> {
                state.preview = result.value
                state.previewError = null
            }

            is ApiResult.Err -> {
                // 这是「重新进入页面时的刷新」，失败不该把上一次的列表换成错误提示
                // （收藏要看网络，偶发失败很常见）；只有本来就没有数据时才显示错误。
                if (state.preview == null) {
                    state.preview = emptyList()
                    state.previewError = result.message
                }
            }
        }
    }

    /** 重读本地账号状态（不走网络）；[resetPreview] 为真时把收藏预览也清掉重取。 */
    fun reloadAccount(resetPreview: Boolean) {
        scope.launch {
            when (val result = ApiBridge.accountState()) {
                is ApiResult.Ok -> {
                    state.profile = result.value.profile
                    state.accounts = result.value.accounts
                }

                is ApiResult.Err -> state.setStatus(
                    R.string.status_error_hint, StatusKind.ERR, result.message
                )
            }
            if (resetPreview) {
                state.preview = null
                state.previewError = null
            }
        }
    }

    fun login() {
        val username = state.usernameInput.trim()
        val password = state.passwordInput
        if (username.isEmpty() || password.isEmpty()) {
            state.setStatus(R.string.status_login_need_input, StatusKind.ERR)
            return
        }
        if (state.loggingIn) return
        state.loggingIn = true
        state.setStatus(R.string.status_logging_in, StatusKind.IDLE)
        scope.launch {
            when (val result = ApiBridge.accountLogin(username, password)) {
                is ApiResult.Ok -> {
                    state.passwordInput = ""
                    state.usernameInput = ""
                    state.pickerMode = false
                    state.selectedAccount = null
                    state.profile = result.value
                    state.preview = null
                    state.previewError = null
                    state.setStatus(R.string.status_login_ok, StatusKind.OK, result.value.nickname)
                    // 账号列表要跟着变（新账号追加、旧记录标记为当前）
                    when (val refreshed = ApiBridge.accountState()) {
                        is ApiResult.Ok -> state.accounts = refreshed.value.accounts
                        is ApiResult.Err -> Unit
                    }
                }

                is ApiResult.Err -> state.setStatus(
                    R.string.status_login_failed, StatusKind.ERR, result.message
                )
            }
            state.loggingIn = false
        }
    }

    fun switchAccount(username: String) {
        if (state.loggingIn) return
        state.loggingIn = true
        state.selectedAccount = null
        state.setStatus(R.string.status_logging_in, StatusKind.IDLE)
        scope.launch {
            when (val result = ApiBridge.accountSwitch(username)) {
                is ApiResult.Ok -> {
                    state.pickerMode = false
                    state.profile = result.value
                    state.preview = null
                    state.previewError = null
                    state.setStatus(R.string.status_login_ok, StatusKind.OK, result.value.nickname)
                    reloadAccount(false)
                }

                is ApiResult.Err -> state.setStatus(
                    R.string.status_login_failed, StatusKind.ERR, result.message
                )
            }
            state.loggingIn = false
        }
    }

    fun removeAccount(username: String) {
        scope.launch {
            when (val result = ApiBridge.accountRemove(username)) {
                is ApiResult.Ok -> {
                    state.selectedAccount = null
                    state.setStatus(R.string.status_account_removed, StatusKind.OK, username)
                    // 清掉的正是当前账号：一并回到登录界面（Kotlin 侧只重置界面状态）
                    if (result.value.wasCurrent) {
                        state.profile = null
                        state.pickerMode = false
                    }
                    reloadAccount(true)
                }

                is ApiResult.Err -> state.setStatus(
                    R.string.status_account_remove_failed, StatusKind.ERR, result.message
                )
            }
        }
    }

    /** 签到：成功后弹窗展示统计，并刷新账号状态（签到会改 J 币与经验）。 */
    fun checkin() {
        if (state.checkingIn) return
        state.checkingIn = true
        state.setStatus(R.string.status_checking_in, StatusKind.IDLE)
        scope.launch {
            when (val result = ApiBridge.accountCheckin()) {
                is ApiResult.Ok -> {
                    checkinError = null
                    checkinResult = result.value
                    state.setStatus(R.string.status_checkin_done, StatusKind.OK)
                    when (val refreshed = ApiBridge.accountRefreshProfile()) {
                        is ApiResult.Ok -> state.profile = refreshed.value
                        is ApiResult.Err -> Unit
                    }
                }

                is ApiResult.Err -> {
                    checkinResult = null
                    checkinError = result.message
                    state.setStatus(R.string.status_checkin_failed, StatusKind.ERR, result.message)
                }
            }
            state.checkingIn = false
        }
    }

    /** 刷新账号数据：重新读账号状态 + 重新拉头像 / 状态 / 收藏预览（含本地 tag 收藏与历史）。 */
    fun refreshAccount() {
        state.setStatus(R.string.status_account_refreshing, StatusKind.IDLE)
        state.preview = null
        state.previewError = null
        state.tagPreview = null
        state.tagPreviewError = null
        state.historyPreview = null
        state.historyPreviewError = null
        state.continuePreview = null
        state.continuePreviewError = null
        state.laterPreview = null
        state.laterPreviewError = null
        // 全部预览一起重取（收藏走网络，其余走本地文件）
        state.previewSeq += 1
        scope.launch {
            when (val result = ApiBridge.accountRefreshProfile()) {
                is ApiResult.Ok -> {
                    state.profile = result.value
                    state.setStatus(R.string.status_account_refreshed, StatusKind.OK)
                }

                is ApiResult.Err -> state.setStatus(
                    R.string.status_account_refresh_failed, StatusKind.ERR, result.message
                )
            }
        }
    }

    Column(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // 用 LazyColumn 而不是「Column + verticalScroll」：可视区外的内容不参与组合与布局，
        // 也让下面几块各自独立重组（签到状态变化不会连带重排收藏预览）。
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (state.showLogin) {
                item {
                    LoginView(
                        state = state,
                        onLogin = { login() },
                        onSwitch = { switchAccount(it) },
                        onRemove = { removeAccount(it) },
                    )
                }
            } else {
                item { LoggedHeader(state = state, onRefresh = { refreshAccount() }) }
                item { HorizontalDivider() }
                item {
                    FavoritesSection(
                        expanded = state.favoritesExpanded,
                        onToggleExpanded = { state.favoritesExpanded = !state.favoritesExpanded },
                        items = state.preview,
                        error = state.previewError,
                        onOpenFavorites = onOpenFavorites,
                        onOpenAlbum = openItem,
                    )
                }
                item {
                    LoggedActions(
                        checkingIn = state.checkingIn,
                        onCheckin = { checkin() },
                        onSwitchAccount = {
                            state.pickerMode = true
                            state.selectedAccount = null
                        },
                        onLogout = {
                            scope.launch {
                                when (val result = ApiBridge.accountLogout()) {
                                    is ApiResult.Ok -> {
                                        state.profile = null
                                        state.pickerMode = false
                                        state.setStatus(
                                            R.string.status_logged_out, StatusKind.IDLE
                                        )
                                        reloadAccount(true)
                                    }

                                    is ApiResult.Err -> state.setStatus(
                                        R.string.status_logout_failed,
                                        StatusKind.ERR,
                                        result.message,
                                    )
                                }
                            }
                        },
                        onClearAll = {
                            scope.launch {
                                when (val result = ApiBridge.accountClearAll()) {
                                    is ApiResult.Ok -> {
                                        state.profile = null
                                        state.pickerMode = false
                                        state.setStatus(
                                            R.string.status_all_accounts_cleared,
                                            StatusKind.IDLE,
                                        )
                                        reloadAccount(true)
                                    }

                                    is ApiResult.Err -> state.setStatus(
                                        R.string.status_clear_all_failed,
                                        StatusKind.ERR,
                                        result.message,
                                    )
                                }
                            }
                        },
                    )
                }
            }
            item { StatusLine(state.statusRes, state.statusArg, state.statusKind) }
        }
    }

    // 签到结果弹窗（失败时展示原因，成功 / 已签到时展示统计）
    if (checkinResult != null || checkinError != null) {
        CheckinDialog(
            result = checkinResult,
            error = checkinError,
            onClose = {
                checkinResult = null
                checkinError = null
            },
        )
    }
}

// ---------------------------------------------------------------- 登录界面

@Composable
private fun LoginView(
    state: AccountState,
    onLogin: () -> Unit,
    onSwitch: (String) -> Unit,
    onRemove: (String) -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        Text(
            text = stringResource(R.string.account_login_prompt),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            value = state.usernameInput,
            onValueChange = { state.usernameInput = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.label_account)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
        )
        OutlinedTextField(
            value = state.passwordInput,
            onValueChange = { state.passwordInput = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.label_password)) },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            keyboardActions = KeyboardActions(onDone = { onLogin() }),
        )
        Button(
            onClick = onLogin,
            enabled = !state.loggingIn,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.btn_login))
        }

        HorizontalDivider()

        Text(
            text = stringResource(R.string.account_logged_in),
            style = MaterialTheme.typography.titleSmall,
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(SAVED_ACCOUNTS_HEIGHT)
                .border(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant,
                    RoundedCornerShape(8.dp),
                )
                .padding(4.dp)
        ) {
            if (state.accounts.isEmpty()) {
                Text(
                    text = stringResource(R.string.account_logged_in_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp),
                )
            } else {
                Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    state.accounts.forEach { username ->
                        val selected = state.selectedAccount == username
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (selected) {
                                        MaterialTheme.colorScheme.surfaceVariant
                                    } else {
                                        Color.Transparent
                                    }
                                )
                                .clickable {
                                    state.selectedAccount = if (selected) null else username
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = username,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            // 只有选中的条目才露出勾 / 叉（手机没有 hover）
                            if (selected) {
                                IconAction(
                                    iconRes = R.drawable.ic_check,
                                    labelRes = R.string.btn_login_this_account,
                                    tint = Color(0xFF27AE60),
                                    onClick = { onSwitch(username) },
                                )
                                IconAction(
                                    iconRes = R.drawable.ic_close,
                                    labelRes = R.string.btn_remove_this_account,
                                    tint = MaterialTheme.colorScheme.error,
                                    onClick = { onRemove(username) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------- 已登录界面

/** 已登录界面的头部：刷新按钮 + 头像 + 昵称 + 账号状态（等级 / 经验 / 收藏 / J 币）。 */
@Composable
private fun LoggedHeader(state: AccountState, onRefresh: () -> Unit) {
    val profile = state.profile ?: return
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            IconButton(onClick = onRefresh) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = stringResource(R.string.btn_refresh_account),
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(profile)
            Spacer(Modifier.width(12.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = profile.nickname.ifEmpty { profile.username },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AccountInfo(profile)
            }
        }
    }
}

/** 已登录界面的四个功能按钮（两行两列）。 */
@Composable
private fun LoggedActions(
    checkingIn: Boolean,
    onCheckin: () -> Unit,
    onSwitchAccount: () -> Unit,
    onLogout: () -> Unit,
    onClearAll: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = onCheckin,
                enabled = !checkingIn,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.btn_checkin), maxLines = 1)
            }
            OutlinedButton(onClick = onSwitchAccount, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.btn_switch_account), maxLines = 1)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = onLogout,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = Color.White,
                ),
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.btn_logout), maxLines = 1)
            }
            Button(
                onClick = onClearAll,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = Color.White,
                ),
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.btn_clear_all_login), maxLines = 1)
            }
        }
    }
}

/** 头像：有地址就原生取图（圆形裁切），否则显示人形占位。 */
@Composable
private fun Avatar(profile: AccountProfile) {
    if (profile.avatarUrl.isNotEmpty()) {
        CoverImage(
            url = profile.avatarUrl,
            modifier = Modifier
                .size(AVATAR_SIZE)
                .clip(CircleShape),
            maxWidthPx = coverTargetPx(AVATAR_SIZE),
            avatar = true,
        )
    } else {
        Box(
            modifier = Modifier
                .size(AVATAR_SIZE)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_person),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp),
            )
        }
    }
}

/** 账号状态：等级 / 经验（进度条 + 数值）/ 收藏数与 J 币。 */
@Composable
private fun AccountInfo(profile: AccountProfile) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        InfoLine(
            label = stringResource(R.string.account_level),
            value = levelText(profile),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.account_exp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.width(44.dp),
            )
            Box(
                modifier = Modifier
                    .width(110.dp)
                    .height(8.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(expFraction(profile).coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(
                    R.string.account_exp_value,
                    intText(profile.exp),
                    intText(profile.nextLevelExp),
                    percentText(profile.expPercent),
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        InfoLine(
            label = stringResource(R.string.account_favorites_count),
            value = stringResource(
                R.string.account_favorites_value,
                intText(profile.favorites),
                intText(profile.favoritesMax),
            ) + "   " + stringResource(R.string.account_coin) + " " + intText(profile.coin),
        )
    }
}

@Composable
private fun InfoLine(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(44.dp),
        )
        Text(text = value, style = MaterialTheme.typography.bodyMedium)
    }
}

/** 收藏预览：折叠标题 + 「查看更多」+ 封面网格（每行 3 本）。 */
@Composable
private fun FavoritesSection(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    items: List<AlbumItem>?,
    error: String?,
    onOpenFavorites: () -> Unit,
    onOpenAlbum: (AlbumItem) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CollapsibleHeader(
            titleRes = R.string.favorite_title,
            expanded = expanded,
            onToggleExpanded = onToggleExpanded,
            onViewMore = onOpenFavorites,
        )
        // 收起时不去读 items / error：那两个状态变化时就不必重排这一段
        if (expanded) {
            when {
                error != null -> Text(
                    text = stringResource(R.string.favorite_load_failed, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )

                items == null -> Text(
                    text = stringResource(R.string.favorite_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                items.isEmpty() -> Text(
                    text = stringResource(R.string.favorite_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                else -> AlbumGridRows(items = items, onOpen = onOpenAlbum)
            }
        }
    }
}

/** 非惰性网格：每行 3 本（账号页在一个可滚动容器里，不能嵌 LazyVerticalGrid）。 */
@Composable
private fun AlbumGridRows(items: List<AlbumItem>, onOpen: (AlbumItem) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        items.chunked(3).forEach { rowItems ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { item ->
                    // 直接把 weight 交给卡片，省掉一层 Box（嵌套越浅，重组与测量的开销越小）
                    AlbumCard(
                        item = item,
                        onClick = { onOpen(item) },
                        modifier = Modifier.weight(1f),
                    )
                }
                // 最后一行不足 3 本时补空位，保证卡片宽度与满行一致
                repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/**
 * tag 收藏折叠菜单（本地存储）。
 *
 * 账号页只展示前 8 个 tag：**自适应长度、高度固定的圆角方框**（不加来源角标），
 * 点击弹「在禁漫搜索 / 在 Pixiv 搜索」双选窗（Task 2.18 裁决），不能移动收藏夹 / 删除；
 * 要完整管理走「查看更多」（含翻页、来源筛选与收藏夹的完整页）。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TagFavoritesSection(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    items: List<TagItem>?,
    error: String?,
    onOpenTagFavorites: () -> Unit,
    onOpenJmTagSearch: (String) -> Unit,
    onOpenPixivTagSearch: (String) -> Unit,
) {
    var choiceTag by remember { mutableStateOf<String?>(null) }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CollapsibleHeader(
            titleRes = R.string.tag_favorite_title,
            expanded = expanded,
            onToggleExpanded = onToggleExpanded,
            onViewMore = onOpenTagFavorites,
        )
        if (expanded) {
            when {
                error != null -> Text(
                    text = stringResource(R.string.tag_favorite_load_failed, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )

                items == null -> Text(
                    text = stringResource(R.string.tag_favorite_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                items.isEmpty() -> Text(
                    text = stringResource(R.string.tag_favorite_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                else -> FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items.forEach { item ->
                        TagPreviewChip(text = item.name, onClick = { choiceTag = item.name })
                    }
                }
            }
        }
    }
    choiceTag?.let { tag ->
        TagSearchChoiceDialog(
            tagName = tag,
            onDismiss = { choiceTag = null },
            onSearchJm = {
                choiceTag = null
                onOpenJmTagSearch(tag)
            },
            onSearchPixiv = {
                choiceTag = null
                onOpenPixivTagSearch(tag)
            },
        )
    }
}

/** 浏览历史折叠菜单（本地存储）：账号页只展示前 9 本，点封面进详情。 */
@Composable
private fun HistorySection(
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    items: List<AlbumItem>?,
    error: String?,
    onOpenHistory: () -> Unit,
    onOpenAlbum: (AlbumItem) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CollapsibleHeader(
            titleRes = R.string.history_title,
            expanded = expanded,
            onToggleExpanded = onToggleExpanded,
            onViewMore = onOpenHistory,
        )
        if (expanded) {
            when {
                error != null -> Text(
                    text = stringResource(R.string.history_load_failed, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )

                items == null -> Text(
                    text = stringResource(R.string.history_loading),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                items.isEmpty() -> Text(
                    text = stringResource(R.string.history_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                else -> AlbumGridRows(items = items, onOpen = onOpenAlbum)
            }
        }
    }
}

/**
 * 继续阅读 / 待读折叠菜单（Task 2.17 主人裁决①⑧）：
 * 默认收起，展开显示前 4 条（2×2 两列图像优先卡）+「查看更多」进完整页；每条可移除。
 */
@Composable
internal fun ShelfPreviewSection(
    titleRes: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    items: List<ShelfItem>?,
    error: String?,
    loadingRes: Int,
    emptyRes: Int,
    errorTemplateRes: Int,
    onViewMore: () -> Unit,
    onOpenItem: (ShelfItem) -> Unit,
    onRemoveItem: (ShelfItem) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        CollapsibleHeader(
            titleRes = titleRes,
            expanded = expanded,
            onToggleExpanded = onToggleExpanded,
            onViewMore = onViewMore,
        )
        if (expanded) {
            when {
                error != null -> Text(
                    text = stringResource(errorTemplateRes, error),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )

                items == null -> Text(
                    text = stringResource(loadingRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                items.isEmpty() -> Text(
                    text = stringResource(emptyRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                else -> ShelfGridRows(
                    items = items,
                    onOpen = onOpenItem,
                    onRemove = onRemoveItem,
                )
            }
        }
    }
}

/** 折叠菜单标题行：箭头 + 标题（点击整行开合），展开时右侧出现「查看更多」。 */
@Composable
private fun CollapsibleHeader(
    titleRes: Int,
    expanded: Boolean,
    onToggleExpanded: () -> Unit,
    onViewMore: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clickable(onClick = onToggleExpanded),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_arrow_drop_down),
                contentDescription = null,
                modifier = Modifier.rotate(if (expanded) 180f else 0f),
            )
            Spacer(Modifier.width(4.dp))
            Text(text = stringResource(titleRes), style = MaterialTheme.typography.titleMedium)
        }
        if (expanded) {
            TextButton(onClick = onViewMore) {
                Text(stringResource(R.string.btn_view_more))
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

/** 账号页的 tag 预览方框：自适应长度、高度固定；只做一件事——跳「全部」搜索。 */
@Composable
private fun TagPreviewChip(text: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

// ---------------------------------------------------------------- 签到弹窗

@Composable
private fun CheckinDialog(result: CheckinResult?, error: String?, onClose: () -> Unit) {
    val rows = ArrayList<Pair<String, String>>()
    if (error != null) {
        rows.add(stringResource(R.string.checkin_status) to stringResource(R.string.checkin_status_failed))
        rows.add(stringResource(R.string.checkin_error) to error)
    } else if (result != null) {
        rows.add(
            stringResource(R.string.checkin_status) to stringResource(
                if (result.code == CHECKIN_SUCCESS) {
                    R.string.checkin_status_ok
                } else {
                    R.string.checkin_status_already
                }
            )
        )
        rows.add(
            stringResource(R.string.checkin_month_days) to
                stringResource(R.string.checkin_days, result.monthDays)
        )
        rows.add(
            stringResource(R.string.checkin_streak) to
                stringResource(R.string.checkin_days, result.streak)
        )
        rows.add(stringResource(R.string.checkin_reward) to rewardText(result))
        if (result.event.isNotEmpty()) {
            rows.add(stringResource(R.string.checkin_event) to result.event)
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.checkin_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rows.forEach { (label, value) ->
                    Column {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(text = value, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onClose) {
                Text(stringResource(R.string.btn_confirm))
            }
        },
    )
}

/** 当天签到奖励：成功时给 J 币 / 经验，否则退回「今日已领取」或服务端原文。 */
@Composable
private fun rewardText(result: CheckinResult): String {
    if (result.code != CHECKIN_SUCCESS) {
        return stringResource(R.string.checkin_reward_claimed)
    }
    if (result.coin == null && result.exp == null) {
        return result.msg.ifEmpty { "—" }
    }
    return stringResource(
        R.string.checkin_reward_value,
        intText(result.coin ?: 0),
        intText(result.exp ?: 0),
    )
}

// ---------------------------------------------------------------- 小工具

@Composable
private fun IconAction(
    iconRes: Int,
    labelRes: Int,
    tint: Color,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = stringResource(labelRes),
            tint = tint,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 等级文本：`Lv.10 称号`；都取不到时给占位符。 */
@Composable
private fun levelText(profile: AccountProfile): String {
    val name = profile.levelName.trim()
    if (profile.level == null && name.isEmpty()) return "—"
    val level = profile.level?.toString() ?: "—"
    return ("Lv.$level $name").trim()
}

private fun expFraction(profile: AccountProfile): Float =
    ((profile.expPercent ?: 0.0) / 100.0).toFloat()

/** 数字文本：带千位分隔符；取不到时给占位符（与桌面 `_int_text` 一致）。 */
private fun intText(value: Int?): String = if (value == null) "—" else "%,d".format(value)

private fun percentText(value: Double?): String =
    if (value == null) "—" else "%.1f%%".format(value)