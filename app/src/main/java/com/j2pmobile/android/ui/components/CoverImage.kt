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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.CoverRequest
import com.j2pmobile.android.NetConfig
import com.j2pmobile.android.R
import com.j2pmobile.android.Socks5hClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

/** 可见封面并发闸（2026-12-28 第四轮口径：12）。 */
private const val COVER_CONCURRENCY = 12

/** 头像单独一条并发闸（不跟大封面抢名额，6）。 */
private const val AVATAR_CONCURRENCY = 6

/** 空闲预取封面再收一道闸（2026-12-28 第四轮口径：4 → 8）：与可见封面 / 头像各自独立，不挤占可见名额。 */
private const val PREFETCH_COVER_CONCURRENCY = 8

/** 全局图片并发上限（可见封面 12 + 头像 6 + 预取 8 各自受闸，合计仍 ≤ 20）。 */
private const val IMAGE_CONCURRENCY = 20

private val coverGate = Semaphore(COVER_CONCURRENCY)
private val avatarGate = Semaphore(AVATAR_CONCURRENCY)
private val prefetchCoverGate = Semaphore(PREFETCH_COVER_CONCURRENCY)
private val imageGate = Semaphore(IMAGE_CONCURRENCY)

/** 同一 URL + 目标宽度在途去重：重复组合只发一次请求。 */
private val coverInflight = ConcurrentHashMap<String, CompletableDeferred<Bitmap?>>()

/**
 * 封面图内存缓存：按**字节数**计容量（`min(可用堆的 1/8, 96MB)`，下限 4MB）。
 *
 * 为什么按字节而不是按条数：封面尺寸差别很大，按条数限会在大图上撑爆内存。
 * 用 [LruCache] 而不是自己维护链表，省掉一份多余的实现。
 */
object CoverCache {

    private val cache = object : LruCache<String, Bitmap>(memoryLimitBytes()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun memoryLimitBytes(): Int {
        val heapShare = Runtime.getRuntime().maxMemory() / 8
        val capped = minOf(heapShare, 96L * 1024 * 1024)
        return capped.coerceAtLeast(4L * 1024 * 1024).toInt()
    }

    fun get(url: String, maxWidthPx: Int): Bitmap? {
        if (url.isEmpty()) return null
        cache.get(coverCacheKey(url, maxWidthPx))?.let { return it }
        return cache.get(coverWildcardKey(url))
    }

    fun put(url: String, maxWidthPx: Int, bitmap: Bitmap) {
        if (url.isNotEmpty()) cache.put(coverCacheKey(url, maxWidthPx), bitmap)
    }

    /** 不限宽度的播种入口（预览测试直接塞占位位图用）；生产代码一律走带 [maxWidthPx] 的重载。 */
    fun put(url: String, bitmap: Bitmap) {
        if (url.isNotEmpty()) cache.put(coverWildcardKey(url), bitmap)
    }

    fun clear() {
        cache.evictAll()
        ImageDiskCache.clear()
    }
}

/** 解码目标宽度的分桶（64 起按 2 倍递增）：同一 URL 的不同解码尺寸互不串用缓存。 */
internal fun coverWidthBucket(maxWidthPx: Int): Int {
    var bucket = 64
    while (bucket < maxWidthPx && bucket < 4096) bucket *= 2
    return bucket
}

/** 内存缓存 / 在途去重 key：URL + 宽度分桶（修复小尺寸解码被大控件复用导致糊）。 */
internal fun coverCacheKey(url: String, maxWidthPx: Int): String =
    "$url|${coverWidthBucket(maxWidthPx)}"

private fun coverWildcardKey(url: String): String = "$url|*"

private fun fetchCoverBytes(url: String): ByteArray? = try {
    val headers = CoverRequest.headers(url)
    val current = NetConfig.proxy
    when {
        current == null -> fetchThroughHttp(url, null, headers)
        current.type == NetConfig.Type.HTTP -> fetchThroughHttp(
            url,
            Proxy(Proxy.Type.HTTP, InetSocketAddress(current.host, current.port)),
            headers,
        )
        else -> Socks5hClient.fetch(url, current.host, current.port, headers)
    }
} catch (_: Throwable) {
    null
}

private fun decodeSampled(bytes: ByteArray, maxWidthPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    val target = maxWidthPx.coerceAtLeast(64)
    while (bounds.outWidth / (sample * 2) >= target) sample *= 2
    return try {
        BitmapFactory.decodeByteArray(
            bytes, 0, bytes.size,
            BitmapFactory.Options().apply { inSampleSize = sample },
        )
    } catch (_: Throwable) {
        null
    }
}

/** 磁盘 + 内存缓存 + 在途去重 + 降采样解码的封面/头像取图。 */
private suspend fun loadCoverBitmap(url: String, maxWidthPx: Int, avatar: Boolean): Bitmap? {
    if (url.isEmpty()) return null
    CoverCache.get(url, maxWidthPx)?.let { return it }
    val key = coverCacheKey(url, maxWidthPx)
    val deferred = CompletableDeferred<Bitmap?>()
    val existing = coverInflight.putIfAbsent(key, deferred)
    if (existing != null) return existing.await()
    try {
        val loaded = withContext(Dispatchers.IO) {
            val disk = ImageDiskCache.lookup(url, avatar)
            val bytes = if (disk != null) {
                try { disk.readBytes() } catch (_: Throwable) { null }
            } else {
                null
            } ?: fetchCoverBytes(url)?.also { data ->
                ImageDiskCache.store(url, avatar, data)
            }
            if (bytes != null && bytes.isNotEmpty()) decodeSampled(bytes, maxWidthPx) else null
        }
        if (loaded != null) CoverCache.put(url, maxWidthPx, loaded)
        deferred.complete(loaded)
        return loaded
    } catch (_: Throwable) {
        deferred.complete(null)
        return null
    } finally {
        coverInflight.remove(key, deferred)
    }
}

/**
 * 原生取封面：按 host 规则补请求头（`i.pximg.net` 需 Chrome UA + Referer），
 * 启用应用内代理时按配置走 HTTP 代理（系统 `HttpURLConnection`）或 SOCKS5h
 * （自写握手，域名交代理端解析）。
 *
 * 设计决定：封面**不在 Python 侧取**，Kotlin 原生取图 + 缓存，既省掉跨 JNI 传字节，
 * 也避免 Python 侧为几十张封面再开线程池。失败返回 null（封面只是点缀，不影响主流程）。
 */
private fun fetchCoverBitmap(url: String): Bitmap? = try {
    val headers = CoverRequest.headers(url)
    val current = NetConfig.proxy
    val bytes = when {
        current == null -> fetchThroughHttp(url, null, headers)
        current.type == NetConfig.Type.HTTP -> fetchThroughHttp(
            url,
            Proxy(Proxy.Type.HTTP, InetSocketAddress(current.host, current.port)),
            headers,
        )
        else -> Socks5hClient.fetch(url, current.host, current.port, headers)
    }
    if (bytes != null && bytes.isNotEmpty()) {
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } else {
        null
    }
} catch (_: Throwable) {
    null
}

private fun fetchThroughHttp(url: String, proxy: Proxy?, headers: Map<String, String>): ByteArray? {
    val connection = (
        if (proxy != null) URL(url).openConnection(proxy) else URL(url).openConnection()
        ) as HttpURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 15_000
    connection.instanceFollowRedirects = true
    headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
    // 不调用 disconnect()：读完/关闭流后由 HttpURLConnection 连接池复用（keep-alive），
    // 避免每张图都重新建立 TCP/TLS 连接。
    return try {
        if (connection.responseCode == 200) {
            connection.inputStream.use { it.readBytes() }
        } else {
            runCatching { connection.errorStream?.close() }
            null
        }
    } catch (_: Throwable) {
        null
    }
}

/**
 * 空闲预取：把一张封面提前取进缓存（列表页「屏幕静止时往下多取几页」/ 主页首屏预热用）。
 *
 * 走**预取专用闸**（并发 8）并受全局图片闸（≤20）约束；与可见封面（12）/ 头像（6）各自独立受闸，
 * 不挤占可见封面名额；失败静默（封面只是点缀）。
 */
suspend fun warmCover(url: String, maxWidthPx: Int = 512) {
    if (url.isEmpty() || CoverCache.get(url, maxWidthPx) != null) return
    prefetchCoverGate.withPermit {
        if (CoverCache.get(url, maxWidthPx) != null) return@withPermit
        imageGate.withPermit {
            loadCoverBitmap(url, maxWidthPx, avatar = false)
        }
    }
}

/** 设置页调整磁盘上限后立刻按新上限清理一次。 */
fun trimImageDiskCache() {
    ImageDiskCache.trimNow()
}

/** 把控件尺寸换算为像素解码目标宽度（至少 64px），避免固定小尺寸把头像/封面压糊。 */
@Composable
internal fun coverTargetPx(size: androidx.compose.ui.unit.Dp): Int =
    with(LocalDensity.current) { size.roundToPx().coerceAtLeast(64) }

/**
 * 封面控件：命中缓存则立即显示，否则异步取图（磁盘缓存 + 在途去重 + 降采样）；取不到时显示占位图。
 *
 * [placeholder] 可自定义取不到图时的占位（如头像回退到首字）；传空实现即保留底层内容。
 * 注意：**不做点击放大**（第 4 步的既定交互调整），点击行为由外层卡片统一处理。
 */
@Composable
fun CoverImage(
    url: String,
    modifier: Modifier = Modifier,
    blurred: Boolean = false,
    maxWidthPx: Int = 512,
    avatar: Boolean = false,
    placeholder: (@Composable () -> Unit)? = null,
) {
    var bitmap by remember(url, maxWidthPx) { mutableStateOf(CoverCache.get(url, maxWidthPx)) }

    LaunchedEffect(url, maxWidthPx) {
        if (url.isNotEmpty() && bitmap == null) {
            // 头像走独立并发闸，避免排在大封面后面等待；全部再受全局图片闸（≤20）约束
            val loaded = imageGate.withPermit {
                if (avatar) {
                    avatarGate.withPermit { loadCoverBitmap(url, maxWidthPx, avatar = true) }
                } else {
                    coverGate.withPermit { loadCoverBitmap(url, maxWidthPx, avatar = false) }
                }
            }
            if (loaded != null) bitmap = loaded
        }
    }

    val current = bitmap
    if (current != null) {
        // SFW 虚化：先把图缩到极小再放大（所有 API 级别都会糊掉，不只靠 Android 12+ 的 RenderEffect）
        val shown: Bitmap = if (blurred) rememberedBlurSource(url, current) else current
        Image(
            bitmap = shown.asImageBitmap(),
            contentDescription = null,
            modifier = if (blurred) modifier.blur(24.dp) else modifier,
            contentScale = ContentScale.Crop,
        )
    } else if (placeholder != null) {
        placeholder()
    } else {
        Box(
            modifier = modifier.background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_broken_image),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** 虚化用的超小缩略图（缓存复用；原图不被修改）。 */
@Composable
private fun rememberedBlurSource(url: String, source: Bitmap): Bitmap =
    remember(url, source) { blurredBitmap(source) }

/** 把封面缩成极小图再交回上层放大（SFW 虚化用；所有 API 级别都会糊掉）。 */
fun blurredBitmap(source: Bitmap): Bitmap = try {
    val width = source.width.coerceAtLeast(1)
    val height = source.height.coerceAtLeast(1)
    val smallW = 12
    val smallH = (height.toLong() * smallW / width).toInt().coerceAtLeast(1)
    val first = Bitmap.createScaledBitmap(source, smallW, smallH, true)
    // 再缩一轮让块状感更弱，放大后呈现近似高斯模糊的柔和色块
    val secondW = 6
    val secondH = (smallH.toLong() * secondW / smallW).toInt().coerceAtLeast(1)
    Bitmap.createScaledBitmap(first, secondW, secondH, true)
} catch (_: Throwable) {
    source
}