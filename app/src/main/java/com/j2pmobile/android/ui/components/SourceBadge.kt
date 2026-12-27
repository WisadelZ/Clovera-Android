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

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.j2pmobile.android.R

/** 全应用统一的来源角标配色（主人 2026-12-25 裁决：JM 橙 / Pixiv 蓝；取代草稿遗留的 Pixiv 粉色）。 */
private val SOURCE_BADGE_JM_BG = Color(0xFFFFF4E5)
private val SOURCE_BADGE_JM_FG = Color(0xFFF08C00)
private val SOURCE_BADGE_PIXIV_BG = Color(0xFFE8F4FF)
private val SOURCE_BADGE_PIXIV_FG = Color(0xFF007FD4)

/**
 * 全应用统一来源角标（Task 2.18 裁决 + Batch 3 全局视觉裁决）：
 * 浅色胶囊圆角 6dp、10sp SemiBold、内边距 6×2dp；文案固定「JM」「Pixiv」，不写中文「禁漫」。
 * [label] 仅给账号中心来源卡用全称（「JMComic」「Pixiv」），其余场景保持固定短文案。
 */
@Composable
fun SourceBadge(source: String, modifier: Modifier = Modifier, label: String? = null) {
    val pixiv = source == "pixiv"
    BadgePill(
        text = label
            ?: stringResource(if (pixiv) R.string.source_name_pixiv else R.string.source_name_jm),
        background = if (pixiv) SOURCE_BADGE_PIXIV_BG else SOURCE_BADGE_JM_BG,
        foreground = if (pixiv) SOURCE_BADGE_PIXIV_FG else SOURCE_BADGE_JM_FG,
        modifier = modifier,
    )
}

/** 中性灰角标（账号中心「规划中」占位卡等）：与来源角标同尺寸圆角，仅配色为灰。 */
@Composable
fun NeutralBadge(text: String, modifier: Modifier = Modifier) {
    BadgePill(
        text = text,
        background = MaterialTheme.colorScheme.surfaceVariant,
        foreground = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
private fun BadgePill(
    text: String,
    background: Color,
    foreground: Color,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        color = foreground,
        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 14.sp),
        fontWeight = FontWeight.SemiBold,
        maxLines = 1,
        modifier = modifier
            .background(color = background, shape = RoundedCornerShape(6.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
