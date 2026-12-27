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

import com.j2pmobile.android.ui.components.coverCacheKey
import com.j2pmobile.android.ui.components.coverWidthBucket
import com.j2pmobile.android.ui.isJmReaderSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 封面缓存按宽度分桶（防止小尺寸解码被大控件复用）与 JM 加载源上下文判定。 */
class CoverCacheKeyTest {

    @Test
    fun width_bucket_is_power_of_two_from_64() {
        assertEquals(64, coverWidthBucket(32))
        assertEquals(64, coverWidthBucket(64))
        assertEquals(128, coverWidthBucket(65))
        assertEquals(512, coverWidthBucket(512))
        assertEquals(2048, coverWidthBucket(1664))
        assertEquals(4096, coverWidthBucket(9999))
    }

    @Test
    fun same_url_different_width_uses_different_key() {
        val small = coverCacheKey("https://example.invalid/a.jpg", 128)
        val large = coverCacheKey("https://example.invalid/a.jpg", 1024)
        assertNotEquals(small, large)
        assertEquals(small, coverCacheKey("https://example.invalid/a.jpg", 100))
    }

    @Test
    fun jm_reader_source_only_matches_online_jm() {
        assertTrue(isJmReaderSource("jm", true))
        assertFalse(isJmReaderSource("pixiv", true))
        assertFalse(isJmReaderSource("jm", false))
        assertFalse(isJmReaderSource(null, true))
    }
}
