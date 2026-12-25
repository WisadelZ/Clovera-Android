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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ProviderState
import com.j2pmobile.android.R

/**
 * 探索页外层来源壳：顶部分源胶囊 + 当前来源内容。
 *
 * 只展示当前已有页面的来源（禁漫 / Pixiv）；各自内容状态由 AppShell 持有，切源不丢数据。
 */
@Composable
fun ExploreHubScreen(
    providers: List<ProviderState>,
    selectedSource: String,
    onSelectSource: (String) -> Unit,
    jmContent: @Composable () -> Unit,
    pixivContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val jmName = stringResource(R.string.source_name_jm)
    val pixivName = stringResource(R.string.source_name_pixiv)
    val fallback = listOf("jm" to jmName, "pixiv" to pixivName)
    val supported = providers
        .filter { it.enabled && (it.id == "jm" || it.id == "pixiv") }
        .map { it.id to it.name.ifBlank { if (it.id == "jm") jmName else pixivName } }
    val pills = supported.ifEmpty { fallback }
    Column(modifier = modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            pills.forEach { (id, label) ->
                val active = id == selectedSource
                Surface(
                    onClick = { onSelectSource(id) },
                    shape = RoundedCornerShape(50),
                    color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
                    contentColor = if (active) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    border = if (active) {
                        null
                    } else {
                        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    },
                    tonalElevation = 0.dp,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 7.dp),
                        maxLines = 1,
                    )
                }
            }
        }
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            when (selectedSource) {
                "pixiv" -> pixivContent()
                else -> jmContent()
            }
        }
    }
}
