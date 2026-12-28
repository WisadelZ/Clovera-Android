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

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** H10-8：共享缩放组件的边界夹取 / 锚点缩放 / 吸附判定纯函数单测。 */
class ZoomGestureTest {

    private val viewport = IntSize(1000, 2000)

    @Test
    fun clamp_collapses_to_zero_at_scale_one() {
        assertEquals(Offset.Zero, zoomClampOffset(120f, -80f, 1f, viewport))
    }

    @Test
    fun clamp_limits_offset_to_overflow_half() {
        assertEquals(Offset(500f, -1000f), zoomClampOffset(9999f, -9999f, 2f, viewport))
        assertEquals(Offset(-500f, 1000f), zoomClampOffset(-9999f, 9999f, 2f, viewport))
        assertEquals(Offset(120f, -80f), zoomClampOffset(120f, -80f, 2f, viewport))
    }

    @Test
    fun anchor_zoom_keeps_finger_centroid_content_fixed() {
        // 1x → 2x，手指在 (700, 500)：锚点公式 (-200, 500)，处于边界内
        val offset = zoomAnchoredOffset(
            offset = Offset.Zero,
            pan = Offset.Zero,
            oldScale = 1f,
            nextScale = 2f,
            centroid = Offset(700f, 500f),
            viewport = viewport,
            vertical = false,
        )
        assertEquals(Offset(-200f, 500f), offset)
    }

    @Test
    fun vertical_mode_ignores_vertical_pan_and_anchor_shift() {
        val offset = zoomAnchoredOffset(
            offset = Offset.Zero,
            pan = Offset(40f, 300f),
            oldScale = 1f,
            nextScale = 2f,
            centroid = Offset(700f, 500f),
            viewport = viewport,
            vertical = true,
        )
        // 竖式只认横向平移与横向锚点，纵向保持 0
        assertEquals(Offset(-120f, 0f), offset)
    }

    @Test
    fun snap_range_includes_bounds_and_rejects_far_zoom() {
        assertTrue(shouldSnapZoom(0.8f))
        assertTrue(shouldSnapZoom(1.0f))
        assertTrue(shouldSnapZoom(1.3f))
        assertFalse(shouldSnapZoom(0.79f))
        assertFalse(shouldSnapZoom(1.31f))
    }
}
