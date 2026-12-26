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

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.ui.components.PixivErrorPrompt
import com.j2pmobile.android.ui.components.pixivErrorPromptOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** 页面向上上报 Pixiv 错误：错误本体 + 「重试上一动作」的回调（Task 3.4）。 */
typealias PixivErrorReporter = (ApiResult.Err, () -> Unit) -> Unit

/** 是否属于统一错误回退弹窗接管的四类错误（auth_required / challenge_required / rate_limited / network）。 */
fun isPixivDialogError(err: ApiResult.Err): Boolean =
    err.code == "auth_required" || err.code == "challenge_required" ||
        err.code == "rate_limited" || err.code == "network"

/**
 * 写操作重试用的应用级协程作用域。
 *
 * 登录返回后原页面的组合可能已销毁、其 `rememberCoroutineScope` 已取消，自动重试仍须能执行；
 * 状态同步依赖 AppShell 持有的状态对象或 [PageCache] 的版本号。
 */
val PixivActionScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

/**
 * 统一错误回退弹窗的全局状态（Task 3.4；由 AppShell 持有并在顶层渲染弹窗）。
 *
 * - [report] 命中 `auth_required / challenge_required / rate_limited / network` 四类时弹窗并
 *   记住重试动作，其余错误不接管（页面沿用原内联提示）；
 * - `AUTH` / `CHALLENGE` 的主按钮由 AppShell 跳登录页 / 验证页，成功后经 [runAfterAuth] 自动
 *   重试上一动作；`RATE_LIMITED` / `NETWORK` 经 [retryNow] 立即重试；取消 [dismiss] 留在原地。
 */
class PixivErrorCenter {
    var prompt by mutableStateOf<PixivErrorPrompt?>(null)
        private set

    private var retryAction: (() -> Unit)? = null
    private var afterAuthAction: (() -> Unit)? = null

    fun report(err: ApiResult.Err, retry: (() -> Unit)? = null): Boolean {
        val next = pixivErrorPromptOf(err) ?: return false
        prompt = next
        retryAction = retry
        return true
    }

    /** 取消：关窗、留在原地不报错。 */
    fun dismiss() {
        prompt = null
        retryAction = null
    }

    /** 主按钮（重试类）：关窗并立即重试上一动作。 */
    fun retryNow() {
        val action = retryAction
        prompt = null
        retryAction = null
        action?.invoke()
    }

    /** 主按钮（去登录 / 完成验证）：关窗并暂存上一动作，成功后由 [runAfterAuth] 触发。 */
    fun holdForAuth() {
        afterAuthAction = retryAction
        prompt = null
        retryAction = null
    }

    /** 登录 / 验证成功后自动重试上一动作（没有则无操作）。 */
    fun runAfterAuth() {
        val action = afterAuthAction
        afterAuthAction = null
        action?.invoke()
    }

    /** 离开登录 / 验证页但没成功时清掉暂存动作，避免以后误触发。 */
    fun clearAfterAuth() {
        afterAuthAction = null
    }
}
