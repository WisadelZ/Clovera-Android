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
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.PixivLoginState
import com.j2pmobile.android.UserProfile

/**
 * Pixiv 登录态与个人资料的跨页面缓存（2026-12-27 真机反馈）：
 * - 启动/进入账号页先用本地账号记录即时渲染（``verify=false``，纯本地零网络）；
 * - 联网校验（探针）只在缓存过期（TTL）或主动刷新时做一次，失败不抹掉本地登录态；
 * - 个人首页资料单独缓存，切页返回即时显示，后台静默刷新。
 */
object PixivSession {

    private const val LOGIN_TTL_MS = 5 * 60 * 1000L
    private const val HOME_TTL_MS = 60 * 1000L

    var login by mutableStateOf<PixivLoginState?>(null)
        private set
    var home by mutableStateOf<UserProfile?>(null)
        private set

    private var lastVerifyAt = 0L
    private var lastHomeAt = 0L

    /** 用本地账号记录即时填充登录态（不发网络请求）。 */
    suspend fun hydrateLocal() {
        when (val local = ApiBridge.pixivLoginState(verify = false)) {
            is ApiResult.Ok -> {
                val value = local.value
                login = if (login?.verified == true && login?.userId == value.userId) login else value
            }
            is ApiResult.Err -> Unit
        }
    }

    /** 联网校验登录态（带 TTL；失败保留现有缓存，不清空登录态）。 */
    suspend fun refreshLogin(force: Boolean = false): PixivLoginState? {
        val now = System.currentTimeMillis()
        if (!force && login?.verified == true && now - lastVerifyAt < LOGIN_TTL_MS) {
            return login
        }
        return when (val result = ApiBridge.pixivLoginState(verify = true)) {
            is ApiResult.Ok -> {
                login = result.value
                lastVerifyAt = now
                if (!result.value.loggedIn || result.value.expired) {
                    home = null
                    lastHomeAt = 0L
                }
                result.value
            }
            is ApiResult.Err -> login ?: run {
                hydrateLocal()
                login
            }
        }
    }

    /** 刷新个人首页资料；返回结果供页面区分 Loading / Error / LoggedOut。 */
    suspend fun refreshHome(force: Boolean = true): ApiResult<UserProfile> {
        val now = System.currentTimeMillis()
        val cached = home
        if (!force && cached != null && now - lastHomeAt < HOME_TTL_MS) {
            return ApiResult.Ok(cached)
        }
        return when (val result = ApiBridge.pixivSelfHome()) {
            is ApiResult.Ok -> {
                home = result.value
                lastHomeAt = now
                result
            }
            is ApiResult.Err -> result
        }
    }

    /** 登录成功（WebView / 导入 Cookie）：清掉旧号资料并立即用本地记录刷新。 */
    suspend fun onLoggedIn() {
        home = null
        lastHomeAt = 0L
        lastVerifyAt = 0L
        hydrateLocal()
        refreshLogin(force = true)
    }

    /** 退出登录。 */
    fun clear() {
        login = null
        home = null
        lastVerifyAt = 0L
        lastHomeAt = 0L
    }

    fun invalidateHome() {
        home = null
        lastHomeAt = 0L
    }

    fun markWritesChanged() {
        // 收藏 / 书签 / 关注变化后，个人资料缓存无需作废；由各状态对象自行刷新
    }
}
