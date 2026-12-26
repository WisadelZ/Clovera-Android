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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.R
import kotlinx.coroutines.delay

/** 统一错误回退弹窗的四种类型（Task 3.4 裁决）。 */
enum class PixivErrorKind { AUTH, CHALLENGE, RATE_LIMITED, NETWORK }

/** 一次错误回退弹窗的展示参数：`RATE_LIMITED` 带建议等待秒数。 */
data class PixivErrorPrompt(
    val kind: PixivErrorKind,
    val retryAfterSeconds: Int = 0,
)

/**
 * 按统一错误分类映射到回退弹窗；非上述四类（not_found / unsupported 等）返回 null，
 * 由调用方沿用原内联错误提示。
 */
fun pixivErrorPromptOf(err: ApiResult.Err): PixivErrorPrompt? = when (err.code) {
    "auth_required" -> PixivErrorPrompt(PixivErrorKind.AUTH)
    "challenge_required" -> PixivErrorPrompt(PixivErrorKind.CHALLENGE)
    "rate_limited" -> PixivErrorPrompt(
        kind = PixivErrorKind.RATE_LIMITED,
        retryAfterSeconds = (err.retryAfter ?: 0).coerceAtLeast(0),
    )
    "network" -> PixivErrorPrompt(PixivErrorKind.NETWORK)
    else -> null
}

/**
 * 统一错误回退弹窗（Task 3.4，按 `draft/states.html` 的 dialog 版式）：
 * 居中卡片（图标 + 标题 + 说明 + 全宽主按钮 + 全宽取消）。
 *
 * - `AUTH` / `CHALLENGE`：主按钮由调用方跳登录页 / 验证页；
 * - `RATE_LIMITED`：说明中的剩余秒数逐秒递减，倒计时结束前主按钮禁用；
 * - `NETWORK`：主按钮直接重试上一动作；
 * - 取消一律留在原地，不报错。
 */
@Composable
fun PixivErrorDialog(
    prompt: PixivErrorPrompt,
    onPrimary: () -> Unit,
    onDismiss: () -> Unit,
) {
    var remaining by remember(prompt) {
        mutableIntStateOf(
            if (prompt.kind == PixivErrorKind.RATE_LIMITED) prompt.retryAfterSeconds else 0,
        )
    }
    LaunchedEffect(prompt) {
        if (prompt.kind == PixivErrorKind.RATE_LIMITED) {
            while (remaining > 0) {
                delay(1_000)
                remaining -= 1
            }
        }
    }
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 280.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 2.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 18.dp, bottom = 14.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val isAuth = prompt.kind == PixivErrorKind.AUTH
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .background(
                            color = if (isAuth) Color(0xFFEEF7FF) else Color(0xFFFFF4E5),
                            shape = RoundedCornerShape(12.dp),
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (isAuth) "↻" else "!",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        color = if (isAuth) Color(0xFF0096FA) else Color(0xFFF08C00),
                    )
                }
                Spacer(Modifier.height(10.dp))
                val titleRes = when (prompt.kind) {
                    PixivErrorKind.AUTH -> R.string.err_pixiv_auth_title
                    PixivErrorKind.CHALLENGE -> R.string.err_pixiv_challenge_title
                    PixivErrorKind.RATE_LIMITED -> R.string.err_pixiv_rate_title
                    PixivErrorKind.NETWORK -> R.string.err_pixiv_network_title
                }
                Text(
                    text = stringResource(titleRes),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(6.dp))
                val message = when (prompt.kind) {
                    PixivErrorKind.AUTH -> stringResource(R.string.err_pixiv_auth_message)
                    PixivErrorKind.CHALLENGE -> stringResource(R.string.err_pixiv_challenge_message)
                    PixivErrorKind.RATE_LIMITED -> stringResource(R.string.err_pixiv_rate_message, remaining)
                    PixivErrorKind.NETWORK -> stringResource(R.string.err_pixiv_network_message)
                }
                Text(
                    text = message,
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                    color = Color(0xFF7B8798),
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(12.dp))
                val actionRes = when (prompt.kind) {
                    PixivErrorKind.AUTH -> R.string.err_pixiv_auth_action
                    PixivErrorKind.CHALLENGE -> R.string.err_pixiv_challenge_action
                    PixivErrorKind.RATE_LIMITED, PixivErrorKind.NETWORK -> R.string.btn_retry
                }
                val primaryEnabled = prompt.kind != PixivErrorKind.RATE_LIMITED || remaining <= 0
                Button(
                    onClick = onPrimary,
                    enabled = primaryEnabled,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(actionRes))
                }
                Spacer(Modifier.height(6.dp))
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.btn_cancel))
                }
            }
        }
    }
}
