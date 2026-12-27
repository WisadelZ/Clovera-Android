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
package com.j2pmobile.android

import org.json.JSONObject

/** 与 `core/net.py` 一致的桌面 Chrome UA（Pixiv 站点与 i.pximg.net 都要求）。 */
const val CHROME_UA =
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

/** Pixiv 图片 CDN 防盗链要求的 Referer。 */
const val PIXIV_REFERER = "https://www.pixiv.net/"

private const val DEFAULT_COVER_UA = "Mozilla/5.0"

/** 图片磁盘缓存上限允许档位（MB）与默认值（与调查文档 §三23 口径一致）。 */
internal val IMAGE_DISK_CACHE_OPTIONS_MB = listOf(256, 512, 1024)
internal const val DEFAULT_IMAGE_DISK_CACHE_MB = 512

/**
 * 应用内代理配置的内存镜像（Kotlin 原生取图用）。
 *
 * Python 侧的内容请求直接读 `conf.yml`；Kotlin 侧的封面取图不跨 JNI，所以在
 * App 启动与配置保存/导入时把 `network.proxy` 同步到内存即可。解析规则与
 * `core/net.py` 的 `proxy_target` 保持一致：未启用或非法配置视为无代理（直连）。
 */
object NetConfig {

    enum class Type { HTTP, SOCKS }

    data class Proxy(val type: Type, val host: String, val port: Int)

    @Volatile
    var proxy: Proxy? = null
        private set

    /** 图片磁盘缓存上限（MB，设置项 256 / 512 / 1024，默认 512；跨页面由 CoverImage 读取）。 */
    @Volatile
    var imageDiskCacheMb: Int = DEFAULT_IMAGE_DISK_CACHE_MB
        private set

    /** 从完整配置对象（`conf.yml` 的映射）刷新代理配置与缓存上限。 */
    fun refresh(config: JSONObject?) {
        proxy = parse(config)
        imageDiskCacheMb = parseImageDiskCacheMb(config)
    }

    /** 从 `bridge` 返回的 `{ok, config: ...}` 响应刷新代理配置与缓存上限。 */
    fun refreshFromResponse(response: JSONObject?) {
        val config = response?.optJSONObject("config")
        proxy = parse(config)
        imageDiskCacheMb = parseImageDiskCacheMb(config)
    }

    /** 清空代理与缓存上限（测试或显式重置用）。 */
    fun clear() {
        proxy = null
        imageDiskCacheMb = DEFAULT_IMAGE_DISK_CACHE_MB
    }

    /** 解析 `providers.pixiv.cache.image_disk_mb`；非法或不在 256/512/1024 时回默认 512。 */
    private fun parseImageDiskCacheMb(config: JSONObject?): Int {
        val raw = config
            ?.optJSONObject("providers")
            ?.optJSONObject("pixiv")
            ?.optJSONObject("cache")
            ?.opt("image_disk_mb") ?: return DEFAULT_IMAGE_DISK_CACHE_MB
        val value = when (raw) {
            is Number -> raw.toInt()
            is String -> raw.trim().toIntOrNull()
            else -> null
        } ?: return DEFAULT_IMAGE_DISK_CACHE_MB
        return if (value in IMAGE_DISK_CACHE_OPTIONS_MB) value else DEFAULT_IMAGE_DISK_CACHE_MB
    }

    /** 解析 `network.proxy`；未启用 / 非法配置返回 null（等价于直连）。 */
    fun parse(config: JSONObject?): Proxy? {
        val network = config?.optJSONObject("network") ?: return null
        val raw = network.optJSONObject("proxy") ?: return null
        if (!raw.optBoolean("enabled", false)) return null
        val type = when (raw.optString("type").trim().lowercase()) {
            "http" -> Type.HTTP
            "socks5" -> Type.SOCKS
            else -> return null
        }
        val host = raw.optString("host").trim()
        if (host.isEmpty() || host.contains("://") || host.contains('/') ||
            host.contains('@') || host.any { it.isWhitespace() }
        ) {
            return null
        }
        val port = when (val rawPort = raw.opt("port")) {
            null -> null
            is Number -> rawPort.toInt()
            is String -> rawPort.trim().toIntOrNull()
            else -> null
        } ?: return null
        if (port !in 1..65535) return null
        return Proxy(type, host, port)
    }
}

/**
 * 封面取图的按 host 请求头规则。
 *
 * 除 `i.pximg.net` 外保持原来的 `User-Agent: Mozilla/5.0`；命中 Pixiv 图片 CDN 时
 * 补完整 Chrome UA + Referer（缺少 Referer 会 403）。
 */
object CoverRequest {

    fun headers(url: String): Map<String, String> {
        val host = try {
            java.net.URL(url).host?.lowercase() ?: ""
        } catch (_: Throwable) {
            ""
        }
        return if (host == "i.pximg.net") {
            mapOf("User-Agent" to CHROME_UA, "Referer" to PIXIV_REFERER)
        } else {
            mapOf("User-Agent" to DEFAULT_COVER_UA)
        }
    }
}
