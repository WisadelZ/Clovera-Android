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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.R

/** 一次待确认的 SFW 兜底拦截（三选窗：去设置 / 本次允许 / 取消）。 */
data class SfwPending(
    /** 目标作品的 `source|id` 键；「本次允许」只放行这一个键。 */
    val key: String,
    val title: String,
    /** 选「本次允许」后继续执行的动作（跳转 / 打开阅读器 / 入队）。 */
    val onAllow: () -> Unit,
    /** 选「取消」后的收尾（例如关掉刚打开的阅读会话）；默认什么都不做。 */
    val onCancel: (() -> Unit)? = null,
)

/**
 * Pixiv 安全模式（SFW）的全局状态（Task 2.19，由 AppShell 持有）。
 *
 * - 开关存 `conf.yml` 的 `providers.pixiv.sfw`，通过 [onPersist] 落盘；
 * - 列表页过滤只认 [enabled]；兜底拦截认 [guard]，放行键 [allowedKey] 离页即清；
 * - 页面通过 [LocalSfw] 取到本控制器，预览测试不提供时默认关闭，不拦截。
 */
class SfwController {
    var enabled by mutableStateOf(false)

    /** 「本次允许」放行的目标作品键（`source|id`）；离开详情 / 阅读页即清空。 */
    var allowedKey by mutableStateOf<String?>(null)

    /** 当前待确认的三选窗；null 表示没有弹窗。 */
    var pending by mutableStateOf<SfwPending?>(null)

    /** 持久化回调（AppShell 注入：写 conf.yml 的 providers.pixiv.sfw）。 */
    var onPersist: ((Boolean) -> Unit)? = null

    /** 「去设置」跳转回调（AppShell 注入：只压栈设置页，不改开关）。 */
    var openSettings: (() -> Unit)? = null

    fun updateEnabled(value: Boolean) {
        if (enabled == value) return
        enabled = value
        if (!value) allowedKey = null
        onPersist?.invoke(value)
    }

    /** 这部 Pixiv 作品是否应被拦截（非 Pixiv 来源永不拦截；非 R18 永不拦截）。 */
    fun isBlocked(source: String, id: String, r18: Boolean): Boolean {
        if (!enabled || !r18 || source != "pixiv") return false
        return id.isEmpty() || allowedKey != "$source|$id"
    }

    /** 本地封面是否虚化：安全模式开启且该条目标记为 R18（所有本地 R18 封面统一虚化）。 */
    fun blurs(r18: Boolean): Boolean = enabled && r18

    fun blurs(item: AlbumItem): Boolean = enabled && item.source == "pixiv" && item.r18

    /**
     * 兜底拦截入口：未拦截时立刻执行 [onAllow]；被拦截时挂起 [pending] 等主人选。
     *
     * @return true 表示已被拦截（等弹窗选择），false 表示已直接放行。
     */
    fun guard(
        key: String,
        title: String,
        onAllow: () -> Unit,
        onCancel: (() -> Unit)? = null,
    ): Boolean {
        if (!enabled || allowedKey == key) {
            onAllow()
            return false
        }
        pending = SfwPending(key, title, onAllow, onCancel)
        return true
    }

    /** 三选窗：本次允许（只放行当前目标作品，离开页面即失效）。 */
    fun allow() {
        val target = pending ?: return
        pending = null
        allowedKey = target.key
        target.onAllow()
    }

    /** 三选窗：取消（不进入页面、原地留在来源页）。 */
    fun cancel() {
        val target = pending ?: return
        pending = null
        target.onCancel?.invoke()
    }

    /** 三选窗：去设置（只跳设置页、不改开关，返回回到跳转前页面）。 */
    fun goSettings() {
        pending = null
        openSettings?.invoke()
    }
}

/** 页面读取 SFW 状态 / 发起拦截的入口（预览测试不提供时默认关闭）。 */
val LocalSfw = staticCompositionLocalOf { SfwController() }

/** 兜底拦截三选窗（去设置 / 取消 / 本次允许）。 */
@Composable
fun SfwGateDialog(
    pending: SfwPending,
    onGoSettings: () -> Unit,
    onAllow: () -> Unit,
    onCancel: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancel,
        modifier = Modifier.widthIn(max = 360.dp),
        title = { Text(stringResource(R.string.sfw_dialog_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.sfw_dialog_message))
                if (pending.title.isNotBlank()) {
                    Text(
                        text = pending.title,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
        confirmButton = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onGoSettings) {
                    Text(stringResource(R.string.sfw_btn_settings))
                }
                TextButton(onClick = onCancel) {
                    Text(stringResource(R.string.btn_cancel))
                }
                TextButton(onClick = onAllow) {
                    Text(stringResource(R.string.sfw_btn_allow_once))
                }
            }
        },
    )
}
