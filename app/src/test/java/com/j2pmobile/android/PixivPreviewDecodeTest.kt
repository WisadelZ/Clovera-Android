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

import com.j2pmobile.android.ui.pixivSampleSizeForLongSide
import com.j2pmobile.android.ui.pixivZoomSampleSize
import org.junit.Assert.assertEquals
import org.junit.Test

/** 详情预览/浏览层解码口径：预览长边 ≤2048，浏览层原图零降采样（仅 >40MB 或 >8192px 降到 ≤4096）。 */
class PixivPreviewDecodeTest {

    @Test
    fun preview_keeps_original_under_2048() {
        assertEquals(1, pixivSampleSizeForLongSide(1664, 2048))
        assertEquals(1, pixivSampleSizeForLongSide(2048, 2048))
    }

    @Test
    fun preview_downsamples_over_2048_to_power_of_two() {
        assertEquals(2, pixivSampleSizeForLongSide(2049, 2048))
        assertEquals(2, pixivSampleSizeForLongSide(3000, 2048))
        assertEquals(2, pixivSampleSizeForLongSide(4096, 2048))
        assertEquals(4, pixivSampleSizeForLongSide(4097, 2048))
    }

    @Test
    fun zoom_keeps_original_below_thresholds() {
        assertEquals(1, pixivZoomSampleSize(8192, 2L * 1024 * 1024))
        assertEquals(1, pixivZoomSampleSize(6000, 40L * 1024 * 1024))
    }

    @Test
    fun zoom_downsamples_only_over_40mb_or_8192px() {
        assertEquals(4, pixivZoomSampleSize(8193, 2L * 1024 * 1024))
        assertEquals(1, pixivZoomSampleSize(3000, 41L * 1024 * 1024))
        assertEquals(4, pixivZoomSampleSize(12000, 41L * 1024 * 1024))
        assertEquals(8, pixivZoomSampleSize(20000, 2L * 1024 * 1024))
    }
}
