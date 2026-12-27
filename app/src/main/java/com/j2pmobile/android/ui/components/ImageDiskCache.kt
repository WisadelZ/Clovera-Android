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

import com.j2pmobile.android.NetConfig
import com.j2pmobile.android.Platform
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

/** 头像磁盘缓存 TTL：30 天（读取即续期）。 */
internal const val IMAGE_DISK_TTL_AVATAR_MS = 30L * 24 * 3600 * 1000

/** 封面磁盘缓存 TTL：14 天（读取即续期）。 */
internal const val IMAGE_DISK_TTL_COVER_MS = 14L * 24 * 3600 * 1000

/** 磁盘图片缓存条目（供淘汰选择使用）。 */
internal data class ImageDiskEntry(
    val path: String,
    val lastModifiedMs: Long,
    val sizeBytes: Long,
    val avatar: Boolean,
)

/** 设置项 MB → 字节上限（钳制到 256–1024MB）。 */
internal fun imageDiskCacheLimitBytes(configuredMb: Int): Long =
    configuredMb.coerceIn(256, 1024).toLong() * 1024L * 1024L

/** 按 TTL 判断是否过期（头像 30 天、封面 14 天；最近读取会刷新 mtime 续期）。 */
internal fun imageDiskCacheExpired(lastModifiedMs: Long, nowMs: Long, avatar: Boolean): Boolean {
    val ttl = if (avatar) IMAGE_DISK_TTL_AVATAR_MS else IMAGE_DISK_TTL_COVER_MS
    return nowMs - lastModifiedMs > ttl
}

/** 磁盘文件名：`a-<sha256>`（头像）/ `c-<sha256>`（封面）；key 含来源与用途 variant。 */
internal fun imageDiskCacheFileName(url: String, avatar: Boolean): String {
    val digest = MessageDigest.getInstance("SHA-256")
        .digest("pixiv|$url|${if (avatar) "avatar" else "cover"}".toByteArray())
    val prefix = if (avatar) "a-" else "c-"
    return prefix + digest.joinToString("") { "%02x".format(it) } + ".img"
}

/** 旧版磁盘缓存文件名（仅 sha256(url)，无前缀/后缀）——读取时兼容旧缓存。 */
internal fun legacyImageDiskFileName(url: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(url.toByteArray())
    return digest.joinToString("") { "%02x".format(it) }
}

/** 从文件名判断头像条目（旧版无前缀文件按封面 TTL 处理）。 */
internal fun imageDiskEntryIsAvatar(fileName: String): Boolean = fileName.startsWith("a-")

/**
 * 计算应淘汰的文件路径：先删过期文件，再按 lastModified 从旧到新删到总大小不超过上限。
 */
internal fun selectImageDiskEvictions(
    entries: List<ImageDiskEntry>,
    limitBytes: Long,
    nowMs: Long,
): List<String> {
    val evict = ArrayList<String>()
    val alive = ArrayList<ImageDiskEntry>()
    for (entry in entries) {
        if (imageDiskCacheExpired(entry.lastModifiedMs, nowMs, entry.avatar)) {
            evict.add(entry.path)
        } else {
            alive.add(entry)
        }
    }
    var total = alive.sumOf { it.sizeBytes }
    if (total <= limitBytes) return evict
    for (entry in alive.sortedBy { it.lastModifiedMs }) {
        if (total <= limitBytes) break
        evict.add(entry.path)
        total -= entry.sizeBytes
    }
    return evict
}

/**
 * 图片磁盘缓存管理（封面 / 头像共用，位于 `cacheDir/img_cache`）：
 * 上限来自设置项（默认 512MB，可调 256/512/1024MB）；LRU（mtime）+ TTL 清理；
 * 跨进程复用（文件落盘）。
 */
object ImageDiskCache {

    private val totalBytes = AtomicLong(-1L)
    private val lock = Any()

    fun dir(): File {
        val dir = File(Platform.ctx().cacheDir, "img_cache")
        if (!dir.isDirectory) dir.mkdirs()
        return dir
    }

    /** 查找可用缓存文件：过期则删除并返回 null；命中刷新 mtime（LRU + TTL 续期）。 */
    fun lookup(url: String, avatar: Boolean): File? {
        if (url.isEmpty()) return null
        return try {
            val dir = dir()
            val now = System.currentTimeMillis()
            val primary = File(dir, imageDiskCacheFileName(url, avatar))
            val file = if (primary.isFile) primary else {
                val legacy = File(dir, legacyImageDiskFileName(url))
                if (legacy.isFile) legacy else null
            } ?: return null
            val actualAvatar = if (file.name == primary.name) avatar else false
            if (imageDiskCacheExpired(file.lastModified(), now, actualAvatar)) {
                runCatching { file.delete() }
                return null
            }
            runCatching { file.setLastModified(now) }
            file
        } catch (_: Throwable) {
            null
        }
    }

    /** 写入磁盘缓存并触发 LRU/TTL 清理。 */
    fun store(url: String, avatar: Boolean, data: ByteArray) {
        if (url.isEmpty() || data.isEmpty()) return
        try {
            val dir = dir()
            val file = File(dir, imageDiskCacheFileName(url, avatar))
            file.writeBytes(data)
            val previous = totalBytes.get()
            if (previous < 0) {
                trimLocked(dir)
            } else {
                val updated = totalBytes.addAndGet(data.size.toLong())
                if (updated > limitBytes()) trimLocked(dir)
            }
        } catch (_: Throwable) {
            // 磁盘缓存失败不影响取图
        }
    }

    /** 当前配置的字节上限。 */
    fun limitBytes(): Long = imageDiskCacheLimitBytes(NetConfig.imageDiskCacheMb)

    /** 设置项改小上限后立刻清理。 */
    fun trimNow() {
        try {
            synchronized(lock) { trimLocked(dir()) }
        } catch (_: Throwable) {
            // ignore
        }
    }

    fun clear() {
        synchronized(lock) {
            totalBytes.set(-1L)
            runCatching { File(Platform.ctx().cacheDir, "img_cache").deleteRecursively() }
        }
    }

    private fun trimLocked(dir: File) {
        val now = System.currentTimeMillis()
        val entries = ArrayList<ImageDiskEntry>()
        var total = 0L
        dir.listFiles()?.forEach { file ->
            if (!file.isFile || file.name.endsWith(".tmp")) return@forEach
            val modified = file.lastModified()
            val size = file.length()
            entries.add(
                ImageDiskEntry(
                    path = file.absolutePath,
                    lastModifiedMs = modified,
                    sizeBytes = size,
                    avatar = imageDiskEntryIsAvatar(file.name),
                )
            )
            total += size
        }
        val limit = limitBytes()
        if (total <= limit && entries.none { imageDiskCacheExpired(it.lastModifiedMs, now, it.avatar) }) {
            totalBytes.set(total)
            return
        }
        var remaining = total
        for (path in selectImageDiskEvictions(entries, limit, now)) {
            val target = File(path)
            val size = target.length()
            if (runCatching { target.delete() }.getOrDefault(false)) remaining -= size
        }
        totalBytes.set(remaining.coerceAtLeast(0L))
    }
}
