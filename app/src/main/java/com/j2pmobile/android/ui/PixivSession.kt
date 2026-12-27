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

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.PixivLoginState
import com.j2pmobile.android.Platform
import com.j2pmobile.android.UserProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Pixiv 登录态与个人资料的跨页面缓存（2026-12-27 真机反馈 #20）：
 * - 启动/进入账号页先用本地账号记录与**持久化缓存**即时渲染（零网络）；
 * - 联网校验（探针）只在缓存过期（TTL）或主动刷新时做一次，失败不抹掉本地登录态；
 * - 个人首页资料 SWR：先展示旧缓存，过期后台静默刷新（失败保留旧数据）；
 * - 登录校验与个人资料在页面侧并行；并发调用共享同一个在途 Deferred（去重）；
 * - login / profile / home 与 TTL 起点持久化到 SharedPreferences（重启后仍可秒开）；
 * - 退出登录 / 切号清空内存与持久化缓存。
 */
object PixivSession {

    private const val LOGIN_TTL_MS = 5 * 60 * 1000L
    private const val HOME_TTL_MS = 60 * 1000L
    private const val PREFS_NAME = "pixiv_session_cache"
    private const val KEY_LOGIN = "login_json"
    private const val KEY_VERIFY_AT = "verify_at"
    private const val KEY_HOME = "home_json"

    var login by mutableStateOf<PixivLoginState?>(null)
        private set
    var home by mutableStateOf<UserProfile?>(null)
        private set

    @Volatile
    private var lastVerifyAt = 0L

    @Volatile
    private var lastHomeAt = 0L

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private var loginJob: Deferred<ApiResult<PixivLoginState>>? = null
    private var homeJob: Pair<Boolean, Deferred<ApiResult<UserProfile>>>? = null

    private fun prefs() = Platform.ctx()
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 用本地账号记录 + 持久化缓存即时填充登录态与资料（不发网络请求）。 */
    suspend fun hydrateLocal() {
        when (val local = ApiBridge.pixivLoginState(verify = false)) {
            is ApiResult.Ok -> {
                val value = local.value
                login = if (login?.verified == true && login?.userId == value.userId) login else value
                val cachedLogin = loadPersistedLogin()
                if (cachedLogin != null && cachedLogin.userId.isNotEmpty() &&
                    cachedLogin.userId == value.userId && value.loggedIn
                ) {
                    val persistedVerifyAt = prefs().getLong(KEY_VERIFY_AT, 0L)
                    if (persistedVerifyAt > lastVerifyAt) lastVerifyAt = persistedVerifyAt
                }
            }
            is ApiResult.Err -> Unit
        }
        if (home == null) {
            val persistedHome = loadPersistedHome()
            if (persistedHome != null) {
                val uid = login?.userId.orEmpty()
                if (uid.isEmpty() || persistedHome.first.id == uid || persistedHome.first.id.isEmpty()) {
                    home = persistedHome.first
                    lastHomeAt = persistedHome.second
                }
            }
        }
    }

    /** 联网校验登录态（带 TTL + 在途去重；失败保留现有缓存，不清空登录态）。 */
    suspend fun refreshLogin(force: Boolean = false): PixivLoginState? {
        val now = System.currentTimeMillis()
        if (!force && login?.verified == true && now - lastVerifyAt < LOGIN_TTL_MS) {
            return login
        }
        val job = synchronized(lock) {
            loginJob ?: ioScope.async { ApiBridge.pixivLoginState(verify = true) }.also { loginJob = it }
        }
        return try {
            when (val result = job.await()) {
                is ApiResult.Ok -> {
                    val value = result.value
                    login = value
                    lastVerifyAt = now
                    if (!value.loggedIn || value.expired) {
                        clearHome()
                        clearPersistedLogin()
                    } else {
                        persistLogin(value, now)
                    }
                    value
                }

                is ApiResult.Err -> login ?: run {
                    hydrateLocal()
                    login
                }
            }
        } finally {
            synchronized(lock) { if (loginJob === job) loginJob = null }
        }
    }

    /**
     * 刷新个人首页资料（SWR）：
     * - [force] = false：有缓存时先返回缓存（未过期直接返回；过期则返回旧数据并后台静默刷新）；
     * - [force] = true：同步强制联网（失败返回 Err，页面保留旧数据并提示）。
     */
    suspend fun refreshHome(force: Boolean = false): ApiResult<UserProfile> {
        val now = System.currentTimeMillis()
        val cached = home
        if (!force && cached != null) {
            if (now - lastHomeAt < HOME_TTL_MS) return ApiResult.Ok(cached)
            scheduleBackgroundHomeRefresh()
            return ApiResult.Ok(cached)
        }
        return awaitHome(fresh = true)
    }

    /** 后台静默刷新个人资料（在途去重；失败保留旧数据）。 */
    private fun scheduleBackgroundHomeRefresh() {
        synchronized(lock) {
            if (homeJob != null) return
        }
        ioScope.launch { awaitHome(fresh = false) }
    }

    private suspend fun awaitHome(fresh: Boolean): ApiResult<UserProfile> {
        val (jobFresh, job) = synchronized(lock) {
            val current = homeJob
            if (current != null && (!fresh || current.first)) {
                current
            } else {
                val created = fresh to ioScope.async { ApiBridge.pixivSelfHome(fresh = fresh) }
                homeJob = created
                created
            }
        }
        @Suppress("UNUSED_VARIABLE") val unused = jobFresh
        return try {
            when (val result = job.await()) {
                is ApiResult.Ok -> {
                    home = result.value
                    lastHomeAt = System.currentTimeMillis()
                    persistHome(result.value, lastHomeAt)
                    result
                }

                is ApiResult.Err -> {
                    if (result.code == "auth_required") {
                        home = null
                        lastHomeAt = 0L
                        clearPersistedHome()
                    }
                    result
                }
            }
        } finally {
            synchronized(lock) { if (homeJob?.second === job) homeJob = null }
        }
    }

    /** 登录成功（WebView / 导入 Cookie）：清掉旧号资料并立即用本地记录刷新。 */
    suspend fun onLoggedIn() {
        clearHome()
        clearPersistedLogin()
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
        runCatching { prefs().edit().clear().apply() }
    }

    fun invalidateHome() {
        clearHome()
    }

    fun markWritesChanged() {
        // 收藏 / 书签 / 关注变化后，个人资料缓存无需作废；由各状态对象自行刷新
    }

    private fun clearHome() {
        home = null
        lastHomeAt = 0L
        clearPersistedHome()
    }

    // ---- SharedPreferences 持久化（仅缓存展示数据，不含 Cookie / 凭据） ----

    private fun persistLogin(value: PixivLoginState, verifyAt: Long) {
        runCatching {
            val json = JSONObject()
                .put("logged_in", value.loggedIn)
                .put("verified", value.verified)
                .put("has_record", value.hasRecord)
                .put("expired", value.expired)
                .put("user_id", value.userId)
                .put("nickname", value.nickname)
                .put("avatar", value.avatar)
                .put("premium", value.premium)
                .put("saved_at", value.savedAt)
                .put("last_ok_at", value.lastOkAt)
            prefs().edit()
                .putString(KEY_LOGIN, json.toString())
                .putLong(KEY_VERIFY_AT, verifyAt)
                .apply()
        }
    }

    private fun loadPersistedLogin(): PixivLoginState? = runCatching {
        val raw = prefs().getString(KEY_LOGIN, null) ?: return null
        val json = JSONObject(raw)
        PixivLoginState(
            loggedIn = json.optBoolean("logged_in", false),
            verified = json.optBoolean("verified", false),
            hasRecord = json.optBoolean("has_record", false),
            expired = json.optBoolean("expired", false),
            userId = json.optString("user_id"),
            nickname = json.optString("nickname"),
            avatar = json.optString("avatar"),
            premium = json.optBoolean("premium", false),
            savedAt = json.optLong("saved_at", 0L),
            lastOkAt = json.optLong("last_ok_at", 0L),
        )
    }.getOrNull()

    private fun clearPersistedLogin() {
        runCatching { prefs().edit().remove(KEY_LOGIN).remove(KEY_VERIFY_AT).apply() }
    }

    private fun persistHome(profile: UserProfile, at: Long) {
        runCatching {
            val json = JSONObject()
                .put("source", profile.source)
                .put("id", profile.id)
                .put("name", profile.name)
                .put("account", profile.account)
                .put("avatar_url", profile.avatarUrl)
                .put("background_url", profile.backgroundUrl)
                .put("comment", profile.comment)
                .put("comment_html", profile.commentHtml)
                .put("webpage", profile.webpage)
                .put("following", profile.following)
                .put("works", profile.works)
                .put("premium", profile.premium)
                .put("followed", profile.followed)
                .put("image_big", profile.imageBig)
                .put("mypixiv_count", profile.mypixivCount)
                .put("followed_back", profile.followedBack)
                .put("official", profile.official)
                .put("gender", profile.gender)
                .put("birth_day", profile.birthDay)
                .put("job", profile.job)
            profile.followers?.let { json.put("followers", it) }
            val wrapper = JSONObject().put("at", at).put("profile", json)
            prefs().edit().putString(KEY_HOME, wrapper.toString()).apply()
        }
    }

    private fun loadPersistedHome(): Pair<UserProfile, Long>? = runCatching {
        val raw = prefs().getString(KEY_HOME, null) ?: return null
        val wrapper = JSONObject(raw)
        val json = wrapper.optJSONObject("profile") ?: return null
        val profile = UserProfile(
            source = json.optString("source", "pixiv"),
            id = json.optString("id"),
            name = json.optString("name"),
            account = json.optString("account"),
            avatarUrl = json.optString("avatar_url"),
            backgroundUrl = json.optString("background_url"),
            comment = json.optString("comment"),
            commentHtml = json.optString("comment_html"),
            webpage = json.optString("webpage"),
            following = json.optInt("following", 0),
            followers = if (json.has("followers") && !json.isNull("followers")) json.optInt("followers") else null,
            works = json.optInt("works", 0),
            premium = json.optBoolean("premium", false),
            followed = json.optBoolean("followed", false),
            imageBig = json.optString("image_big"),
            mypixivCount = json.optInt("mypixiv_count", 0),
            followedBack = json.optBoolean("followed_back", false),
            official = json.optBoolean("official", false),
            gender = json.optString("gender"),
            birthDay = json.optString("birth_day"),
            job = json.optString("job"),
        )
        profile to wrapper.optLong("at", 0L)
    }.getOrNull()

    private fun clearPersistedHome() {
        runCatching { prefs().edit().remove(KEY_HOME).apply() }
    }
}
