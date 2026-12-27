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

import com.j2pmobile.android.ui.readerPageSampleSize
import org.junit.Assert.assertEquals
import org.junit.Test

/** PDF/阅读器单页解码口径：常规页零降采样，仅 >40MB 或 >8192px 时降到长边 ≤4096。 */
class ReaderPageSampleTest {

    @Test
    fun regular_page_keeps_original() {
        assertEquals(1, readerPageSampleSize(1664, 2L * 1024 * 1024))
        assertEquals(1, readerPageSampleSize(8192, 40L * 1024 * 1024))
    }

    @Test
    fun huge_page_downsamples_to_4096() {
        assertEquals(4, readerPageSampleSize(8193, 2L * 1024 * 1024))
        assertEquals(8, readerPageSampleSize(20000, 2L * 1024 * 1024))
        assertEquals(4, readerPageSampleSize(12000, 41L * 1024 * 1024))
        assertEquals(1, readerPageSampleSize(3000, 41L * 1024 * 1024))
    }
}
