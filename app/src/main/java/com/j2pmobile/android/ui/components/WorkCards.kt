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
package com.j2pmobile.android.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.IllustType
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.LocalPixivBatch
import com.j2pmobile.android.ui.WorkBadge
import java.text.NumberFormat
import java.util.Locale

private val CARD_SHAPE = RoundedCornerShape(12.dp)
private val RANK_TOP1 = Color(0xFFFF6B81)
private val RANK_TOP2 = Color(0xFFFF9F43)
private val RANK_TOP3 = Color(0xFF0096FA)
private val RANK_OTHER_BG = Color(0xB8111827)

/** 千分位数字（如 1,234）；心形 / 字数 / 标签计数统一用这个口径。 */
fun formatCount(value: Int): String = NumberFormat.getIntegerInstance(Locale.US).format(value)

/** Pixiv `readingTime` 为秒，界面展示换算成分钟（向上取整）。 */
fun readingMinutes(readingSeconds: Int): Int =
    if (readingSeconds <= 0) 0 else (readingSeconds + 59) / 60

@Composable
private fun OverlayBadge(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.scrim.copy(alpha = 0.68f),
        contentColor = Color.White,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
        )
    }
}

private val STATUS_DOWNLOADED_BG = Color(0xFF0096FA)
private val STATUS_BOOKMARKED_BG = Color(0xFFFF6B81)
private val STATUS_READ_BG = Color(0xEBFFFFFF)
private val STATUS_READ_FG = Color(0xFF5B6777)

/**
 * 本地状态角标（`draft/states.html`）：胶囊圆角、10sp 半粗字。
 * 已下载=蓝底白字、已收藏=粉底白字、已读=白 92% 底灰蓝字。
 */
@Composable
fun WorkStatusBadge(badge: WorkBadge, modifier: Modifier = Modifier) {
    val background: Color
    val foreground: Color
    val textRes: Int
    when (badge) {
        WorkBadge.DOWNLOADED -> {
            background = STATUS_DOWNLOADED_BG
            foreground = Color.White
            textRes = R.string.work_badge_downloaded
        }
        WorkBadge.BOOKMARKED -> {
            background = STATUS_BOOKMARKED_BG
            foreground = Color.White
            textRes = R.string.work_badge_bookmarked
        }
        WorkBadge.READ -> {
            background = STATUS_READ_BG
            foreground = STATUS_READ_FG
            textRes = R.string.work_badge_read
        }
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = background,
        contentColor = foreground,
        tonalElevation = 0.dp,
    ) {
        Text(
            text = stringResource(textRes),
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 14.sp),
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
        )
    }
}

/** 「隐藏已下载」筛选 chip（榜单 / 画师 / 探索主页头部复用；未开启白底描边，开启主色高亮）。 */
@Composable
fun HideDownloadedChip(
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onToggle,
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (checked) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        border = BorderStroke(
            1.dp,
            if (checked) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
        tonalElevation = 0.dp,
    ) {
        Text(
            text = stringResource(R.string.filter_hide_downloaded),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

/** 「Pixiv SFW」安全模式 chip（只出现在 Pixiv 探索页，与「隐藏已下载」同排；开启态主色高亮）。 */
@Composable
fun SfwChip(
    checked: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        onClick = onToggle,
        modifier = modifier,
        shape = RoundedCornerShape(50),
        color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (checked) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurface
        },
        border = BorderStroke(
            1.dp,
            if (checked) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
            },
        ),
        tonalElevation = 0.dp,
    ) {
        Text(
            text = stringResource(R.string.filter_pixiv_sfw),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
        )
    }
}

/** 是否为动图作品（Pixiv ugoira：`isAnimated` 或 `illustType=2`）。 */
fun isUgoiraWork(item: AlbumItem): Boolean =
    item.isAnimated || item.illustType == IllustType.UGOIRA

/** 「动图」文字角标（下载页 / 任务卡复用现有角标样式）。 */
@Composable
fun UgoiraTextBadge(modifier: Modifier = Modifier) {
    OverlayBadge(text = stringResource(R.string.ugoira_badge), modifier = modifier)
}

/**
 * 官方移动网页同款动图播放图标：居中圆形半透明底（`rgba(0,0,0,0.32)`）+ 白色播放三角。
 * 默认 48dp 外框内直径 40dp 的圆，三角按官方 24 viewBox 比例居中右移 1/24。
 */
@Composable
fun UgoiraPlayBadge(
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    contentDescription: String? = null,
) {
    Box(modifier = modifier.size(size), contentAlignment = Alignment.Center) {
        Box(
            modifier = Modifier
                .size(size * (20f / 24f))
                .background(Color(0x52000000), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_play),
                contentDescription = contentDescription,
                tint = Color(0xFFF5F5F5),
                modifier = Modifier
                    .size(size * (12f / 24f))
                    .offset(x = size * (1f / 24f)),
            )
        }
    }
}

/** 排名角标（叠在封面左上）：前三名按草稿配色，4 名起用深色半透明底。 */
@Composable
private fun RankOverlayBadge(rank: Int, modifier: Modifier = Modifier) {
    val background = when (rank) {
        1 -> RANK_TOP1
        2 -> RANK_TOP2
        3 -> RANK_TOP3
        else -> RANK_OTHER_BG
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = background,
        contentColor = Color.White,
    ) {
        Text(
            text = rank.toString(),
            style = MaterialTheme.typography.labelSmall.copy(
                fontStyle = FontStyle.Italic,
                fontWeight = FontWeight.ExtraBold,
            ),
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
        )
    }
}

/** 小说榜行首排名数字：前三名彩色、其余用次要文字色。 */
@Composable
private fun RankNumber(rank: Int, modifier: Modifier = Modifier) {
    val color = when (rank) {
        1 -> RANK_TOP1
        2 -> RANK_TOP2
        3 -> RANK_TOP3
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Text(
        text = rank.toString(),
        style = MaterialTheme.typography.titleMedium.copy(
            fontStyle = FontStyle.Italic,
            fontWeight = FontWeight.ExtraBold,
        ),
        color = color,
        textAlign = TextAlign.Center,
        maxLines = 1,
        modifier = modifier,
    )
}

@Composable
private fun HeartText(count: Int) {
    Text(
        text = stringResource(R.string.pixiv_work_heart, formatCount(count)),
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.tertiary,
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
    )
}

@Composable
private fun MiniTag(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
        )
    }
}

@Composable
private fun AuthorAvatar(author: String, avatarUrl: String = "") {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.primaryContainer),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = author.trim().take(1).ifEmpty { "?" },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = 1,
        )
        if (avatarUrl.isNotBlank()) {
            CoverImage(
                url = avatarUrl,
                modifier = Modifier.matchParentSize().clip(CircleShape),
                maxWidthPx = coverTargetPx(18.dp),
                avatar = true,
                placeholder = {},
            )
        }
    }
}

/**
 * 图像优先大卡（插画/漫画通用）：封面占主体、单行标题 + 页数/心形关键数据，
 * 页数角标叠在封面右上角，不显示作者行。文字区尽量矮，一屏尽可能多图。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ImageFirstWorkCard(
    item: AlbumItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    titleMaxLines: Int = 1,
    /** 榜单排名角标（叠封面左上）；为 null 时不显示。 */
    rank: Int? = null,
    /** 本地状态角标（叠封面左下，单枚按优先级）；为 null 时不显示。 */
    status: WorkBadge? = null,
) {
    val animated = isUgoiraWork(item)
    // Task 4.7.3 批量入队：长按进入多选；多选模式下点击切换勾选，否则照常打开详情。
    val batch = LocalPixivBatch.current
    val canPick = batch?.canSelect(item) == true
    val picking = batch?.selecting == true
    val picked = picking && batch?.isSelected(item) == true
    Surface(
        modifier = modifier.clip(CARD_SHAPE).combinedClickable(
            onClick = {
                if (picking && batch != null && batch.canSelect(item)) batch.toggle(item)
                else onClick()
            },
            onLongClick = { if (canPick) batch?.start(item) },
        ),
        shape = CARD_SHAPE,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(
            if (picked) 2.dp else 1.dp,
            if (picked) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
        ),
        tonalElevation = 0.dp,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(3f / 4f)
            ) {
                CoverImage(item.coverUrl, Modifier.fillMaxSize())
                if (rank != null) {
                    RankOverlayBadge(
                        rank = rank,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp),
                    )
                }
                if (animated) {
                    // 动图作品：官方样式居中圆形播放图标（不叠页数角标）
                    UgoiraPlayBadge(
                        modifier = Modifier.align(Alignment.Center),
                        contentDescription = stringResource(R.string.ugoira_badge),
                    )
                } else if (item.pageCount > 0) {
                    OverlayBadge(
                        text = stringResource(R.string.pixiv_work_pages, item.pageCount),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                    )
                }
                if (status != null) {
                    WorkStatusBadge(
                        badge = status,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp),
                    )
                }
                if (picked) {
                    Surface(
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(6.dp),
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                    ) {
                        Text(
                            text = "✓",
                            color = MaterialTheme.colorScheme.onPrimary,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = titleMaxLines,
                    overflow = TextOverflow.Ellipsis,
                )
                if ((!animated && item.pageCount > 0) || item.bookmarkCount > 0) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (!animated && item.pageCount > 0) {
                            Text(
                                text = stringResource(R.string.pixiv_work_pages, item.pageCount),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (item.bookmarkCount > 0) {
                            HeartText(item.bookmarkCount)
                        }
                    }
                }
            }
        }
    }
}

/** 横条里的图像优先卡（固定宽度，供排行榜 / 编辑推荐 / 最新投稿等横向列表复用）。 */
@Composable
fun HorizontalWorkCard(
    item: AlbumItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 148.dp,
    titleMaxLines: Int = 1,
    status: WorkBadge? = null,
) {
    ImageFirstWorkCard(
        item = item,
        onClick = onClick,
        modifier = modifier.width(width),
        titleMaxLines = titleMaxLines,
        status = status,
    )
}

/** 小说排行卡（横条）：封面 + 字数 + 两行标题 + 标签 + 作者 + 心形。 */
@Composable
fun NovelRankCard(
    item: AlbumItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 152.dp,
    status: WorkBadge? = null,
) {
    Surface(
        modifier = modifier.width(width).clip(CARD_SHAPE).clickable(onClick = onClick),
        shape = CARD_SHAPE,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
            ) {
                CoverImage(item.coverUrl, Modifier.fillMaxSize())
                OverlayBadge(
                    text = stringResource(R.string.pixiv_novel_badge),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                )
                if (status != null) {
                    WorkStatusBadge(
                        badge = status,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp)
            ) {
                if (item.textCount > 0) {
                    Text(
                        text = stringResource(R.string.pixiv_novel_words_label, formatCount(item.textCount)),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    Spacer(Modifier.height(3.dp))
                }
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.tags.isNotEmpty()) {
                    Spacer(Modifier.height(5.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        item.tags.take(2).forEach { tag ->
                            MiniTag("#$tag", Modifier.weight(1f, fill = false))
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AuthorAvatar(item.author, item.avatarUrl)
                    Spacer(Modifier.width(5.dp))
                    Text(
                        text = item.author,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (item.bookmarkCount > 0) {
                        Spacer(Modifier.width(4.dp))
                        HeartText(item.bookmarkCount)
                    }
                }
            }
        }
    }
}

/** 小说榜单行卡：左侧排名数字 + 2:3 封面 + 两行标题 + 作者 + 心形/字数（草稿 ranking.html）。 */
@Composable
fun NovelRankRowCard(
    item: AlbumItem,
    rank: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    status: WorkBadge? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth().clip(CARD_SHAPE).clickable(onClick = onClick),
        shape = CARD_SHAPE,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RankNumber(rank, Modifier.width(26.dp))
            Spacer(Modifier.width(6.dp))
            Box(
                modifier = Modifier
                    .width(54.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(8.dp))
            ) {
                CoverImage(item.coverUrl, Modifier.fillMaxSize())
                if (status != null) {
                    WorkStatusBadge(
                        badge = status,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(4.dp),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (item.author.isNotBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = item.author,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (item.bookmarkCount > 0 || item.textCount > 0) {
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (item.bookmarkCount > 0) {
                            HeartText(item.bookmarkCount)
                        }
                        if (item.bookmarkCount > 0 && item.textCount > 0) {
                            Spacer(Modifier.width(8.dp))
                        }
                        if (item.textCount > 0) {
                            Text(
                                text = stringResource(
                                    R.string.pixiv_novel_words_label,
                                    formatCount(item.textCount),
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** 小说行卡（为你推荐 / 搜索结果 / 书签等小说列表通用）。 */
@Composable
fun NovelRowCard(
    item: AlbumItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    status: WorkBadge? = null,
) {
    Surface(
        modifier = modifier.fillMaxWidth().clip(CARD_SHAPE).clickable(onClick = onClick),
        shape = CARD_SHAPE,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Box(
                modifier = Modifier
                    .width(56.dp)
                    .aspectRatio(2f / 3f)
                    .clip(RoundedCornerShape(8.dp))
            ) {
                CoverImage(item.coverUrl, Modifier.fillMaxSize())
                if (status != null) {
                    WorkStatusBadge(
                        badge = status,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(4.dp),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(R.string.pixiv_novel_by, item.author),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val minutes = readingMinutes(item.readingTime)
                    val meta = when {
                        item.textCount > 0 && minutes > 0 -> stringResource(
                            R.string.pixiv_novel_meta, formatCount(item.textCount), minutes
                        )
                        item.textCount > 0 -> stringResource(
                            R.string.pixiv_novel_words_label, formatCount(item.textCount)
                        )
                        minutes > 0 -> stringResource(R.string.pixiv_novel_reading, minutes)
                        else -> ""
                    }
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (item.bookmarkCount > 0) {
                        Spacer(Modifier.width(4.dp))
                        HeartText(item.bookmarkCount)
                    }
                }
                if (item.tags.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        item.tags.take(3).forEach { tag ->
                            MiniTag("#$tag", Modifier.weight(1f, fill = false))
                        }
                    }
                }
            }
        }
    }
}

/** 小说新作横卡：封面 + 字数角标 + 两行标题 + 作者。 */
@Composable
fun NovelNewCard(
    item: AlbumItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = 132.dp,
    status: WorkBadge? = null,
) {
    Surface(
        modifier = modifier.width(width).clip(CARD_SHAPE).clickable(onClick = onClick),
        shape = CARD_SHAPE,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
    ) {
        Column {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
            ) {
                CoverImage(item.coverUrl, Modifier.fillMaxSize())
                if (item.textCount > 0) {
                    OverlayBadge(
                        text = stringResource(R.string.pixiv_novel_word_chip, formatCount(item.textCount)),
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(6.dp),
                    )
                }
                if (status != null) {
                    WorkStatusBadge(
                        badge = status,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .padding(6.dp),
                    )
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            ) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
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

/**
 * 标签 chip（[onClick] 为空时不带点击态；[showHash] 为假时不加 # 前缀，供搜索历史等关键词 chip 复用）。
 * [onLongClick] 非空时长按触发（Task 2.18：Pixiv 标签统一长按收藏，点击保持原行为）。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TagChip(
    text: String,
    modifier: Modifier = Modifier,
    count: String? = null,
    onClick: (() -> Unit)? = null,
    onLongClick: (() -> Unit)? = null,
    showHash: Boolean = true,
) {
    val clickableModifier = if (onClick != null || onLongClick != null) {
        Modifier.clip(RoundedCornerShape(50)).combinedClickable(
            onClick = { onClick?.invoke() },
            onLongClick = onLongClick,
        )
    } else {
        Modifier
    }
    Surface(
        modifier = modifier.then(clickableModifier),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (showHash) "#$text" else text,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
            )
            if (!count.isNullOrEmpty()) {
                Spacer(Modifier.width(4.dp))
                Text(
                    text = count,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 分类格（漫画分类 16 格；2.9 仅展示）。 */
@Composable
fun CategoryCell(text: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        tonalElevation = 0.dp,
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 9.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 区块标题 + 可选右侧动作（「查看更多 ›」/「刷新换一批」）。 */
@Composable
fun HomeSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    actionText: String? = null,
    onAction: (() -> Unit)? = null,
    actionLoading: Boolean = false,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 6.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f),
        )
        if (actionText != null && onAction != null) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable(enabled = !actionLoading, onClick = onAction)
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                if (actionLoading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(12.dp),
                        strokeWidth = 1.5.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                Text(
                    text = actionText,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun EmptySection(message: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier.fillMaxWidth().padding(vertical = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun SkeletonBox(modifier: Modifier = Modifier, shape: RoundedCornerShape = RoundedCornerShape(8.dp)) {
    Box(modifier.clip(shape).background(MaterialTheme.colorScheme.surfaceVariant))
}

@Composable
fun WorkCardSkeleton(
    modifier: Modifier = Modifier,
    coverRatio: Float = 3f / 4f,
    width: Dp? = null,
) {
    val sized = if (width != null) modifier.width(width) else modifier
    Surface(
        modifier = sized,
        shape = CARD_SHAPE,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
    ) {
        Column {
            SkeletonBox(
                modifier = Modifier.fillMaxWidth().aspectRatio(coverRatio),
                shape = RoundedCornerShape(0.dp),
            )
            Column(Modifier.padding(8.dp)) {
                SkeletonBox(Modifier.fillMaxWidth(0.85f).height(12.dp))
                Spacer(Modifier.height(6.dp))
                SkeletonBox(Modifier.fillMaxWidth(0.45f).height(10.dp))
            }
        }
    }
}

@Composable
fun NovelRowSkeleton(modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = CARD_SHAPE,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
    ) {
        Row(Modifier.padding(8.dp)) {
            SkeletonBox(Modifier.width(56.dp).height(84.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                SkeletonBox(Modifier.fillMaxWidth(0.8f).height(13.dp))
                Spacer(Modifier.height(7.dp))
                SkeletonBox(Modifier.fillMaxWidth(0.4f).height(10.dp))
                Spacer(Modifier.height(7.dp))
                SkeletonBox(Modifier.fillMaxWidth(0.6f).height(10.dp))
                Spacer(Modifier.height(7.dp))
                SkeletonBox(Modifier.fillMaxWidth(0.5f).height(18.dp))
            }
        }
    }
}
