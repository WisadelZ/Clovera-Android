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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.R
import com.j2pmobile.android.ShelfItem
import com.j2pmobile.android.ui.LocalSfw
import kotlin.math.roundToInt

private val SHELF_CARD_SHAPE = RoundedCornerShape(12.dp)

/**
 * 待读 / 继续阅读条目卡（Task 2.17 主人裁决⑧）：
 * 两列图像优先卡 —— 2:3 封面占主体，左上叠来源小角标、右上叠移除按钮，
 * 下方单行标题 + 作者 + 进度行（第 x/y 页 / x% / 已读完）。
 */
@Composable
fun ShelfItemCard(
    item: ShelfItem,
    onClick: () -> Unit,
    onRemove: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.clip(SHELF_CARD_SHAPE).clickable(onClick = onClick),
        shape = SHELF_CARD_SHAPE,
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
        tonalElevation = 0.dp,
    ) {
        Column {
            val sfw = LocalSfw.current
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f)
            ) {
                CoverImage(
                    item.coverUrl,
                    Modifier.fillMaxSize(),
                    blurred = sfw.blurs(item.source == "pixiv" && item.r18),
                )
                SourceBadge(
                    source = item.source,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp),
                )
                ShelfRemoveButton(
                    onRemove = onRemove,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp),
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 7.dp)
            ) {
                Text(
                    text = item.name.ifBlank { "—" },
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = item.author.ifBlank { "—" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                // 进度行固定占位：同排卡片有无进度时底边仍对齐（无进度时留空）
                Spacer(Modifier.height(3.dp))
                Box(
                    modifier = Modifier.fillMaxWidth().height(16.dp),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    val progressText = shelfProgressText(item)
                    if (progressText != null) {
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (item.finished) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (item.finished) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

/** 进度行文案：已读完优先，否则小说显示百分比、漫画显示第 x/y 页；无进度时不显示。 */
@Composable
private fun shelfProgressText(item: ShelfItem): String? {
    if (!item.hasProgress) return null
    if (item.finished) return stringResource(R.string.progress_finished)
    if (item.kind == "novel") {
        val percent = (item.percent.coerceIn(0.0, 1.0) * 100).roundToInt()
        return stringResource(R.string.progress_percent, percent)
    }
    if (item.total > 0) {
        val page = (item.page + 1).coerceIn(1, item.total)
        return stringResource(R.string.progress_pages, page, item.total)
    }
    return null
}

/** 右上移除按钮（半透明圆底 + 叉号；只移除条目，不触发进详情 / 阅读）。 */
@Composable
private fun ShelfRemoveButton(onRemove: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.68f))
            .clickable(onClick = onRemove),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.ic_close),
            contentDescription = stringResource(R.string.shelf_remove),
            tint = Color.White,
            modifier = Modifier.size(15.dp),
        )
    }
}

/** 非惰性 2 列网格（账号页折叠模块展开的 2×2 网格用）。 */
@Composable
fun ShelfGridRows(
    items: List<ShelfItem>,
    onOpen: (ShelfItem) -> Unit,
    onRemove: (ShelfItem) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        items.chunked(2).forEachIndexed { index, rowItems ->
            if (index > 0) Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { item ->
                    ShelfItemCard(
                        item = item,
                        onClick = { onOpen(item) },
                        onRemove = { onRemove(item) },
                        modifier = Modifier.weight(1f),
                    )
                }
                if (rowItems.size < 2) Spacer(Modifier.weight(1f))
            }
        }
    }
}
