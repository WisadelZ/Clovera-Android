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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.R
import com.j2pmobile.android.UserProfile
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.coverTargetPx
import kotlinx.coroutines.async

/** Pixiv 个人首页（Task 3.6）四态。 */
sealed interface PixivUserHomeLoad {
    data object Loading : PixivUserHomeLoad
    data object LoggedOut : PixivUserHomeLoad
    data class Error(val message: String) : PixivUserHomeLoad
    data class Loaded(val profile: UserProfile) : PixivUserHomeLoad
}

/**
 * Pixiv 个人首页（Task 3.6，版式按 `draft/pixiv-user.html`，调研见 `draft/research/pixiv-user.md`）。
 *
 * 裁决（2026-12-25）：
 * - 关注 / 粉丝 / 书签行**暂不显示数字**（接口无 followers / 书签数，等 Task 3.7 / 3.9 再填）；
 * - 「投稿作品」**不跳外链**，点击 Toast「请在 Pixiv 官方渠道投稿」；
 * - 高级会员横幅**仅会员（premium）时显示**，文案写明「Pixiv 高级会员 · 非本软件收费」；
 * - 未登录：整页登录引导（「登录 Pixiv」→ `WebLogin`，登录成功回本页自动重新加载）；
 * - 无底部导航（AppShell 已排除）；返回箭头回账号中心（AppShell 顶栏）。
 *
 * 数据：进入页面先 `pixivLoginState(verify=true)`，已登录再取 `pixivSelfHome()`；
 * 联网类错误交统一错误回退弹窗（Task 3.4），重试即重跑本页加载。
 */
@Composable
fun PixivUserHomeScreen(
    onOpenArtist: (String) -> Unit,
    onOpenNewWorks: () -> Unit,
    onOpenCollection: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenFollowing: () -> Unit,
    onOpenFollowers: () -> Unit,
    onOpenLocalHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenLogin: () -> Unit,
    onSubmitClick: () -> Unit,
    modifier: Modifier = Modifier,
    onPixivError: PixivErrorReporter? = null,
) {
    var load by remember {
        mutableStateOf<PixivUserHomeLoad>(
            PixivSession.home?.let { PixivUserHomeLoad.Loaded(it) } ?: PixivUserHomeLoad.Loading
        )
    }
    var reloadKey by remember { mutableIntStateOf(0) }

    LaunchedEffect(reloadKey) {
        // 先出缓存（本地登录态 + 上次个人资料），再后台刷新，切页返回不再整页转圈
        if (reloadKey > 0) load = PixivUserHomeLoad.Loading
        PixivSession.hydrateLocal()
        val cachedHome = PixivSession.home
        if (cachedHome != null) load = PixivUserHomeLoad.Loaded(cachedHome)
        // 登录校验与个人资料并行（冷启动不再串行等探针 + self + home 三个 RTT）
        val verifyLogin = async { PixivSession.refreshLogin(force = reloadKey > 0) }
        val fetchHome = async { PixivSession.refreshHome(force = reloadKey > 0) }
        val state = verifyLogin.await()
        if (state == null || !state.loggedIn || state.expired) {
            load = PixivUserHomeLoad.LoggedOut
            PixivSession.invalidateHome()
            return@LaunchedEffect
        }
        when (val home = fetchHome.await()) {
            is ApiResult.Ok -> load = PixivUserHomeLoad.Loaded(home.value)
            is ApiResult.Err -> {
                if (home.code == "auth_required") {
                    load = PixivUserHomeLoad.LoggedOut
                } else if (PixivSession.home != null) {
                    load = PixivUserHomeLoad.Loaded(PixivSession.home!!)
                } else {
                    load = PixivUserHomeLoad.Error(home.message.ifBlank { home.code })
                    onPixivError?.invoke(home) { reloadKey += 1 }
                }
            }
        }
    }

    // SWR 后台刷新完成后同步页面状态（旧缓存已在首帧显示；出错态不被覆盖，等用户重试）
    LaunchedEffect(PixivSession.home) {
        val latest = PixivSession.home ?: return@LaunchedEffect
        if (load !is PixivUserHomeLoad.Error) load = PixivUserHomeLoad.Loaded(latest)
    }

    var premiumNotice by remember { mutableStateOf(false) }
    PixivUserHomeContent(
        load = load,
        onRetry = { reloadKey += 1 },
        onLogin = onOpenLogin,
        onOpenArtist = onOpenArtist,
        onOpenNewWorks = onOpenNewWorks,
        onOpenCollection = onOpenCollection,
        onOpenBookmarks = onOpenBookmarks,
        onOpenFollowing = onOpenFollowing,
        onOpenFollowers = onOpenFollowers,
        onOpenLocalHistory = { premiumNotice = true },
        onOpenSettings = onOpenSettings,
        onSubmitClick = onSubmitClick,
        modifier = modifier,
    )
    if (premiumNotice) {
        AlertDialog(
            onDismissRequest = { premiumNotice = false },
            title = { Text(stringResource(R.string.pixiv_user_local_history)) },
            text = { Text(stringResource(R.string.pixiv_history_premium_only)) },
            confirmButton = {
                TextButton(onClick = { premiumNotice = false }) {
                    Text(stringResource(R.string.btn_confirm))
                }
            },
        )
    }
}

/** Pixiv 个人首页无状态界面（供预览测试注入假数据直接出图）。 */
@Composable
fun PixivUserHomeContent(
    load: PixivUserHomeLoad,
    onRetry: () -> Unit,
    onLogin: () -> Unit,
    onOpenArtist: (String) -> Unit,
    onOpenNewWorks: () -> Unit,
    onOpenCollection: () -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenFollowing: () -> Unit,
    onOpenFollowers: () -> Unit,
    onOpenLocalHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onSubmitClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    when (load) {
        PixivUserHomeLoad.Loading -> {
            Box(modifier = modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.5.dp)
                    Text(
                        text = stringResource(R.string.pixiv_user_loading),
                        style = MaterialTheme.typography.bodySmall,
                        color = Color(0xFF8A94A6),
                    )
                }
            }
        }

        PixivUserHomeLoad.LoggedOut -> {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp),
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
                        text = stringResource(R.string.pixiv_user_guest_title),
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        textAlign = TextAlign.Center,
                    )
                    Text(
                        text = stringResource(R.string.pixiv_user_guest_desc),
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
                            text = stringResource(R.string.pixiv_user_login_action),
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
            }
        }

        is PixivUserHomeLoad.Error -> {
            Box(
                modifier = modifier
                    .fillMaxSize()
                    .padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = stringResource(R.string.pixiv_user_load_failed, load.message),
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
                        color = Color(0xFF7B8798),
                        textAlign = TextAlign.Center,
                    )
                    Button(
                        onClick = onRetry,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.width(140.dp).height(40.dp),
                    ) {
                        Text(stringResource(R.string.btn_retry), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        is PixivUserHomeLoad.Loaded -> {
            val profile = load.profile
            Column(
                modifier = modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                UserHeadCard(
                    name = profile.name.ifBlank { stringResource(R.string.account_pixiv_title) },
                    avatarUrl = profile.avatarUrl,
                    onClick = { onOpenArtist(profile.id) },
                )
                // 高级会员横幅：仅 Pixiv 会员显示（2026-12-25 裁决），文案写明非本软件收费
                if (profile.premium) {
                    VipBanner()
                }
                Button(
                    onClick = onSubmitClick,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(44.dp),
                ) {
                    Text(
                        text = stringResource(R.string.pixiv_user_submit),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
                ListCard {
                    HomeRow(
                        icon = "作",
                        style = RowIconStyle.BLUE,
                        label = stringResource(R.string.pixiv_user_your_works),
                        onClick = { onOpenArtist(profile.id) },
                    )
                    HomeRow(
                        icon = "收",
                        style = RowIconStyle.PINK,
                        label = stringResource(R.string.pixiv_user_collection),
                        onClick = onOpenCollection,
                    )
                    HomeRow(
                        icon = "签",
                        style = RowIconStyle.ORANGE,
                        label = stringResource(R.string.pixiv_user_bookmarks),
                        onClick = onOpenBookmarks,
                    )
                    HomeRow(
                        icon = "记",
                        style = RowIconStyle.GREEN,
                        label = stringResource(R.string.pixiv_user_local_history),
                        onClick = onOpenLocalHistory,
                    )
                    HomeRow(
                        icon = "新",
                        style = RowIconStyle.ORANGE,
                        label = stringResource(R.string.pixiv_user_new_works),
                        onClick = onOpenNewWorks,
                        showDivider = false,
                    )
                }
                GroupTitle(stringResource(R.string.pixiv_user_group_mine))
                ListCard {
                    HomeRow(
                        icon = "关",
                        style = RowIconStyle.BLUE,
                        label = stringResource(R.string.pixiv_user_following),
                        onClick = onOpenFollowing,
                    )
                    HomeRow(
                        icon = "粉",
                        style = RowIconStyle.PINK,
                        label = stringResource(R.string.pixiv_user_followers),
                        onClick = onOpenFollowers,
                    )
                    HomeRow(
                        icon = "友",
                        style = RowIconStyle.GREY,
                        label = stringResource(R.string.pixiv_user_friends),
                        rightText = stringResource(R.string.pixiv_user_placeholder_disabled),
                        enabled = false,
                        showArrow = false,
                        showDivider = false,
                    )
                }
                GroupTitle(stringResource(R.string.pixiv_user_group_other))
                ListCard {
                    HomeRow(
                        icon = "设",
                        style = RowIconStyle.GREY,
                        label = stringResource(R.string.settings_title),
                        onClick = onOpenSettings,
                    )
                    HomeRow(
                        icon = "屏",
                        style = RowIconStyle.GREY,
                        label = stringResource(R.string.pixiv_user_blocking),
                        rightText = stringResource(R.string.pixiv_user_placeholder_disabled),
                        enabled = false,
                        showArrow = false,
                        showDivider = false,
                    )
                }
            }
        }
    }
}

/** 用户头卡：大头像 + 昵称 + 「查看自己的个人页面」副行 + 右箭头（整卡点击进画师/个人页）。 */
@Composable
private fun UserHeadCard(
    name: String,
    avatarUrl: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (avatarUrl.isNotBlank()) {
            CoverImage(
                url = avatarUrl,
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape),
                maxWidthPx = coverTargetPx(56.dp),
                avatar = true,
            )
        } else {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(Color(0xFFE8F4FF)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_person),
                    contentDescription = null,
                    tint = Color(0xFF007FD4),
                    modifier = Modifier.size(28.dp),
                )
            }
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = name,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.pixiv_user_view_profile),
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

/** 高级会员横幅（仅会员显示；静态占位不跳转，文案写明是 Pixiv 官方会员、非本软件收费）。 */
@Composable
private fun VipBanner() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(
                Brush.horizontalGradient(
                    listOf(Color(0xFFFFB347), Color(0xFFFF8A3D)),
                ),
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(R.string.pixiv_user_vip_banner),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 列表容器（草稿 `.list`：白底、1dp `#EEF1F5` 边框、12dp 圆角）。 */
@Composable
private fun ListCard(content: @Composable () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                RoundedCornerShape(12.dp),
            ),
    ) {
        content()
    }
}

/** 分组标题（草稿 `.group-title`）。 */
@Composable
private fun GroupTitle(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color(0xFF8A94A6),
        modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp),
    )
}

/** 行图标配色（草稿 `.row-ico` 五种）：accent(蓝) / pink / orange / green / grey。 */
private enum class RowIconStyle(
    val bg: Color,
    val fg: Color,
) {
    BLUE(Color(0xFFEEF4FB), Color(0xFF0096FA)),
    PINK(Color(0xFFFFF0F3), Color(0xFFFF6B81)),
    ORANGE(Color(0xFFFFF4E5), Color(0xFFF08C00)),
    GREEN(Color(0xFFEAF8F1), Color(0xFF14915F)),
    GREY(Color(0xFFF1F3F6), Color(0xFF94A0B0)),
}

/**
 * 个人首页列表行（草稿 `.row`）：28dp 圆角图标 + 标签（可带小标签）+ 右侧箭头或灰字说明；
 * `enabled=false` 为占位不可点（标签与说明均转灰）。
 */
@Composable
private fun HomeRow(
    icon: String,
    style: RowIconStyle,
    label: String,
    modifier: Modifier = Modifier,
    badge: (@Composable () -> Unit)? = null,
    rightText: String? = null,
    enabled: Boolean = true,
    showArrow: Boolean = true,
    showDivider: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(if (enabled && onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(style.bg),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = icon,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = style.fg,
                )
            }
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    text = label,
                    fontSize = 14.sp,
                    color = if (enabled) MaterialTheme.colorScheme.onSurface else Color(0xFF94A0B0),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                badge?.invoke()
            }
            if (rightText != null) {
                Text(
                    text = rightText,
                    fontSize = 12.sp,
                    color = Color(0xFF94A0B0),
                    maxLines = 1,
                )
            }
            if (showArrow) {
                Icon(
                    painter = painterResource(R.drawable.ic_chevron_right),
                    contentDescription = null,
                    tint = Color(0xFFB6BFCC),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        if (showDivider) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(1.dp)
                    .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
            )
        }
    }
}

/** 「浏览记录（本地）」行内绿色小标签（草稿 `.mini-tag.local`）。 */
@Composable
private fun LocalMiniTag() {
    Text(
        text = stringResource(R.string.pixiv_user_local_tag),
        fontSize = 10.sp,
        fontWeight = FontWeight.SemiBold,
        color = Color(0xFF14915F),
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFFEAF8F1))
            .padding(horizontal = 6.dp, vertical = 1.dp),
    )
}
