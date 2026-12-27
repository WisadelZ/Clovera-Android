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

import android.net.Uri
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.PixivLoginState
import com.j2pmobile.android.R
import kotlinx.coroutines.launch

/** 内置登录页状态（Task 3.3；仅界面态，不含任何 Cookie 凭据）。 */
sealed interface WebLoginStatus {
    data object Idle : WebLoginStatus
    data object Checking : WebLoginStatus
    data class Failed(val reason: String) : WebLoginStatus
}

/** Pixiv 登录入口地址（官方页面）；验证页复用同一 WebView 屏幕。 */
const val PIXIV_LOGIN_START_URL = "https://www.pixiv.net/"
const val PIXIV_VERIFY_START_URL = "https://www.pixiv.net/"

/**
 * 回到主域且不是登录/注册/OAuth 页面时才触发自动检测登录态（Task 3.3 裁决）。
 */
internal fun isPixivMainLanding(url: String): Boolean {
    val uri = Uri.parse(url)
    val host = uri.host?.lowercase().orEmpty()
    if (host != "www.pixiv.net" && host != "pixiv.net") return false
    val path = uri.path?.lowercase().orEmpty()
    if (path.contains("login") || path.contains("signup") ||
        path.contains("register") || path.contains("oauth")
    ) {
        return false
    }
    return true
}

/**
 * Pixiv 内置 WebView 登录页（Task 3.3）。
 *
 * 裁决（2026-12-25）：顶栏由 AppShell 提供（返回 + 标题）；页内 = 浅色提示条 → 状态条 → WebView →
 * 底部固定双按钮（导入 Cookie / 我已完成登录）；回到主域非登录页自动读 `.pixiv.net` Cookie 提交校验，
 * 手动按钮兜底；校验失败只在状态条显示原因、不写盘；成功后关闭回上一页并 Toast「已登录：昵称」。
 */
@Composable
fun WebLoginScreen(
    onFinished: (nickname: String) -> Unit,
    modifier: Modifier = Modifier,
    startUrl: String = PIXIV_LOGIN_START_URL,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<WebLoginStatus>(WebLoginStatus.Idle) }
    var busy by remember { mutableStateOf(false) }
    var importOpen by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf("") }
    var importError by remember { mutableStateOf<String?>(null) }
    var importBusy by remember { mutableStateOf(false) }
    var autoTried by remember { mutableStateOf(false) }
    var landedUrl by remember { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    fun readPixivCookies(): String {
        val manager = CookieManager.getInstance()
        manager.flush()
        val parts = listOf(
            manager.getCookie("https://www.pixiv.net/") ?: "",
            manager.getCookie("https://accounts.pixiv.net/") ?: "",
        ).filter { it.isNotBlank() }
        return parts.joinToString("; ")
    }

    fun finishLoggedIn(state: PixivLoginState) {
        val nick = state.nickname.trim()
        val text = if (nick.isEmpty()) {
            context.getString(R.string.pixiv_login_success_plain)
        } else {
            context.getString(R.string.pixiv_login_success, nick)
        }
        Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
        onFinished(nick)
    }

    fun commitFromWebView() {
        if (busy) return
        val cookie = readPixivCookies()
        if (cookie.isBlank()) {
            status = WebLoginStatus.Failed(context.getString(R.string.pixiv_login_no_cookie))
            return
        }
        busy = true
        status = WebLoginStatus.Checking
        scope.launch {
            when (val res = ApiBridge.pixivLoginCommit(cookie)) {
                is ApiResult.Ok -> {
                    busy = false
                    status = WebLoginStatus.Idle
                    finishLoggedIn(res.value)
                }
                is ApiResult.Err -> {
                    busy = false
                    status = WebLoginStatus.Failed(res.message.ifBlank { res.code })
                }
            }
        }
    }

    // 自动检测：回到主域非登录页时尝试提交一次；失败后由手动按钮兜底
    LaunchedEffect(landedUrl) {
        val url = landedUrl ?: return@LaunchedEffect
        if (!autoTried && isPixivMainLanding(url)) {
            autoTried = true
            commitFromWebView()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            CookieManager.getInstance().flush()
            webView?.let { view ->
                view.stopLoading()
                view.loadUrl("about:blank")
                view.clearCache(true)
                view.destroy()
            }
        }
    }

    WebLoginContent(
        status = status,
        busy = busy,
        onManualCheck = { commitFromWebView() },
        onImportClick = {
            importText = ""
            importError = null
            importOpen = true
        },
        modifier = modifier,
        web = {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        // 使用系统默认的 Android WebView UA（移动版页面），避免桌面布局需手动缩放
                        settings.useWideViewPort = true
                        settings.loadWithOverviewMode = true
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (!url.isNullOrBlank()) landedUrl = url
                            }
                        }
                        loadUrl(startUrl)
                    }.also { webView = it }
                },
            )
        },
    )

    if (importOpen) {
        PixivCookieImportDialog(
            value = importText,
            onValueChange = {
                importText = it
                if (importError != null) importError = null
            },
            error = importError,
            busy = importBusy,
            onDismiss = { if (!importBusy) importOpen = false },
            onSubmit = submit@{
                if (importBusy) return@submit
                if (importText.isBlank()) {
                    importError = context.getString(R.string.pixiv_login_no_cookie)
                    return@submit
                }
                importBusy = true
                importError = null
                scope.launch {
                    when (val res = ApiBridge.pixivLoginCommit(importText)) {
                        is ApiResult.Ok -> {
                            importBusy = false
                            importOpen = false
                            finishLoggedIn(res.value)
                        }
                        is ApiResult.Err -> {
                            importBusy = false
                            importError = res.message.ifBlank { res.code }
                        }
                    }
                }
            },
        )
    }
}

/**
 * 登录页无状态界面（Task 3.3）：提示条 + 状态条 + WebView 区域 + 底部双按钮。
 * `web` 槽位供真机放 AndroidView(WebView)、预览测试放占位内容（不出网）。
 */
@Composable
fun WebLoginContent(
    status: WebLoginStatus,
    busy: Boolean,
    onManualCheck: () -> Unit,
    onImportClick: () -> Unit,
    modifier: Modifier = Modifier,
    web: @Composable () -> Unit = {},
) {
    Column(modifier = modifier.fillMaxSize()) {
        Surface(color = MaterialTheme.colorScheme.surfaceVariant) {
            Text(
                text = stringResource(R.string.pixiv_login_notice),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        when (val current = status) {
            WebLoginStatus.Checking -> LoginStatusBar(
                text = stringResource(R.string.pixiv_login_checking),
                loading = true,
            )

            is WebLoginStatus.Failed -> LoginStatusBar(
                text = stringResource(R.string.pixiv_login_failed, current.reason),
                loading = false,
            )

            WebLoginStatus.Idle -> Unit
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
        ) {
            web()
        }
        Surface(tonalElevation = 3.dp) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(
                    onClick = onImportClick,
                    enabled = !busy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    Text(
                        text = stringResource(R.string.pixiv_login_import_cookie),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Button(
                    onClick = onManualCheck,
                    enabled = !busy,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    if (busy) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    } else {
                        Text(
                            text = stringResource(R.string.pixiv_login_done),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoginStatusBar(text: String, loading: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (loading) {
            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/**
 * 「导入 Cookie」弹窗主体（说明 + 多行输入 + 错误提示）；与弹窗拆开以便预览测试直接出图。
 */
@Composable
fun PixivCookieImportBody(
    value: String,
    onValueChange: (String) -> Unit,
    error: String?,
    busy: Boolean,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.pixiv_login_import_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedTextField(
            value = value,
            onValueChange = onValueChange,
            enabled = !busy,
            maxLines = 8,
            isError = error != null,
            placeholder = { Text("PHPSESSID=...") },
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 120.dp),
        )
        if (error != null) {
            Text(
                text = error,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

/** 「导入 Cookie」居中卡片弹窗（Task 3.3 裁决：多行输入、失败弹窗内提示且不关窗）。 */
@Composable
fun PixivCookieImportDialog(
    value: String,
    onValueChange: (String) -> Unit,
    error: String?,
    busy: Boolean,
    onDismiss: () -> Unit,
    onSubmit: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.pixiv_login_import_cookie)) },
        text = {
            PixivCookieImportBody(
                value = value,
                onValueChange = onValueChange,
                error = error,
                busy = busy,
            )
        },
        confirmButton = {
            TextButton(onClick = onSubmit, enabled = !busy) {
                if (busy) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.btn_confirm))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !busy) {
                Text(stringResource(R.string.btn_cancel))
            }
        },
    )
}
