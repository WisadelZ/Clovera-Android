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

import com.j2pmobile.android.ui.components.ImageDiskEntry
import com.j2pmobile.android.ui.components.IMAGE_DISK_TTL_AVATAR_MS
import com.j2pmobile.android.ui.components.IMAGE_DISK_TTL_COVER_MS
import com.j2pmobile.android.ui.components.imageDiskCacheExpired
import com.j2pmobile.android.ui.components.imageDiskCacheFileName
import com.j2pmobile.android.ui.components.imageDiskCacheLimitBytes
import com.j2pmobile.android.ui.components.imageDiskEntryIsAvatar
import com.j2pmobile.android.ui.components.legacyImageDiskFileName
import com.j2pmobile.android.ui.components.selectImageDiskEvictions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 图片磁盘缓存（第 23 项）：上限档位、TTL（头像 30 天 / 封面 14 天）、文件名与淘汰选择。 */
class ImageDiskCacheTest {

    @Test
    fun limit_bytes_clamps_to_supported_tiers() {
        assertEquals(256L * 1024 * 1024, imageDiskCacheLimitBytes(256))
        assertEquals(512L * 1024 * 1024, imageDiskCacheLimitBytes(512))
        assertEquals(1024L * 1024 * 1024, imageDiskCacheLimitBytes(1024))
        assertEquals(256L * 1024 * 1024, imageDiskCacheLimitBytes(0))
        assertEquals(1024L * 1024 * 1024, imageDiskCacheLimitBytes(4096))
    }

    @Test
    fun ttl_avatar_30d_cover_14d() {
        val now = 10_000_000_000L
        assertFalse(imageDiskCacheExpired(now - IMAGE_DISK_TTL_AVATAR_MS, now, avatar = true))
        assertTrue(imageDiskCacheExpired(now - IMAGE_DISK_TTL_AVATAR_MS - 1, now, avatar = true))
        // 封面 14 天：超过 14 天但不足 30 天仅封面过期
        val age20d = 20L * 24 * 3600 * 1000
        assertTrue(imageDiskCacheExpired(now - age20d, now, avatar = false))
        assertFalse(imageDiskCacheExpired(now - age20d, now, avatar = true))
        assertEquals(14L * 24 * 3600 * 1000, IMAGE_DISK_TTL_COVER_MS)
    }

    @Test
    fun file_name_contains_variant_and_is_stable() {
        val url = "https://i.pximg.net/img-original/img/2026/01/01/a.jpg"
        val cover = imageDiskCacheFileName(url, avatar = false)
        val avatar = imageDiskCacheFileName(url, avatar = true)
        assertTrue(cover.startsWith("c-"))
        assertTrue(avatar.startsWith("a-"))
        assertNotEquals(cover, avatar)
        assertEquals(cover, imageDiskCacheFileName(url, avatar = false))
        assertNotEquals(legacyImageDiskFileName(url), cover)
        assertTrue(imageDiskEntryIsAvatar(avatar))
        assertFalse(imageDiskEntryIsAvatar(cover))
        assertFalse(imageDiskEntryIsAvatar(legacyImageDiskFileName(url)))
    }

    @Test
    fun evictions_remove_expired_first() {
        val now = 100L * 24 * 3600 * 1000
        val entries = listOf(
            ImageDiskEntry("expired-cover", now - 15L * 24 * 3600 * 1000, 10, avatar = false),
            ImageDiskEntry("alive-cover", now - 10L * 24 * 3600 * 1000, 10, avatar = false),
            ImageDiskEntry("alive-avatar", now - 29L * 24 * 3600 * 1000, 10, avatar = true),
        )
        val chosen = selectImageDiskEvictions(entries, limitBytes = 1000, nowMs = now)
        assertEquals(listOf("expired-cover"), chosen)
    }

    @Test
    fun evictions_trim_least_recently_used_to_fit_limit() {
        val now = 100L * 24 * 3600 * 1000
        val entries = listOf(
            ImageDiskEntry("oldest", now - 3_000, 40, avatar = false),
            ImageDiskEntry("middle", now - 2_000, 40, avatar = false),
            ImageDiskEntry("newest", now - 1_000, 40, avatar = false),
        )
        val chosen = selectImageDiskEvictions(entries, limitBytes = 60, nowMs = now)
        assertEquals(listOf("oldest", "middle"), chosen)
        assertEquals(emptyList<String>(), selectImageDiskEvictions(entries, limitBytes = 120, nowMs = now))
    }
}
