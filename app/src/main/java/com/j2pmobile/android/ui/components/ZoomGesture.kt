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

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max

/**
 * 缩放范围：1.0 = 原始适配大小（初始），可放大到 4 倍，也可缩小到 0.5 倍。
 *
 * 缩小（<1）时内容窄于视口：竖式页面居中、两侧留白，横式整页更小；此时不产生平移
 * （[ZoomState.clamp] 会把 offset 夹回 0），所以不会出现「缩小后左右滑动漂移」。
 */
internal const val MIN_ZOOM = 0.5f
internal const val MAX_ZOOM = 4f

/**
 * 松手时若缩放落在 [SNAP_LOW, SNAP_HIGH] 内，就带动画吸附回初始大小（1.0）并复位平移，恢复常规滚动。
 * 区间给得宽（0.8~1.3 = 要明显放大 / 明显缩小才保留），避免「想还原却弹不回去」的迟钝感；
 * 落在区间外的保持不动，因此放大与缩小都真实可用。
 */
internal const val SNAP_LOW = 0.8f
internal const val SNAP_HIGH = 1.3f

/** 吸附回 1.0 的动画时长（毫秒）。 */
internal const val SNAP_DURATION_MS = 160

/** 把平移夹在「内容超出可视区的那一半」以内；scale 为 1 时正好夹回 0（纯函数便于单测）。 */
internal fun zoomClampOffset(x: Float, y: Float, scale: Float, viewport: IntSize): Offset {
    if (scale <= 1f) return Offset.Zero
    val lx = (scale - 1f) * viewport.width / 2f
    val ly = (scale - 1f) * viewport.height / 2f
    val cx = x.coerceIn(-lx, lx)
    val cy = y.coerceIn(-ly, ly)
    // 归一化 -0.0f，避免与 Offset.Zero 的位模式不一致
    return Offset(if (cx == 0f) 0f else cx, if (cy == 0f) 0f else cy)
}

/** 以手指中心为锚点缩放并叠加平移后夹紧边界（纯函数便于单测）。 */
internal fun zoomAnchoredOffset(
    offset: Offset,
    pan: Offset,
    oldScale: Float,
    nextScale: Float,
    centroid: Offset,
    viewport: IntSize,
    vertical: Boolean,
): Offset {
    val k = if (oldScale > 0f) nextScale / oldScale else 1f
    var x = offset.x + pan.x
    // 竖式的纵向翻页交给 LazyColumn 滚动，不做纵向平移
    var y = if (vertical) offset.y else offset.y + pan.y
    if (k != 1f) {
        x = k * x + (centroid.x - viewport.width / 2f) * (1f - k)
        if (!vertical) {
            y = k * y + (centroid.y - viewport.height / 2f) * (1f - k)
        }
    }
    return zoomClampOffset(x, y, nextScale, viewport)
}

/** 松手时是否应吸附回 1.0：缩放落在吸附区间内（含边界）。 */
internal fun shouldSnapZoom(scale: Float): Boolean = scale in SNAP_LOW..SNAP_HIGH

/**
 * 阅读器 / 浏览层共用的缩放 / 平移状态。
 *
 * 缩放在两种排版下的作用方式不同：
 * - **竖式**：作用在整条图片流的**布局宽度**上（`内容宽 = 视口宽 × scale`），
 *   每一页因此同比变宽 / 变高、页与页仍首尾相接，纵向滚动翻页照常可用；放大后横向平移看两侧。
 * - **横式 / 单页浏览**：单页浏览，缩放作用在当前页的渲染（`graphicsLayer`），放大后可双向平移。
 *
 * 关键点：
 * - 缩放**以手指中心为锚点**——[onGesture] 里按 `k·offset + (centroid - center)·(1-k)` 更新平移，
 *   所以捏合处的内容不会跑掉（不再是「以画面中心缩放」）。
 * - 平移一律**夹在 `(scale-1)×尺寸/2` 之内**，scale 回到 1 时平移正好为 0，
 *   不会出现「看着像初始比例、左右滑动却漂移」。
 * - 松手后 [settle]：缩放落在 [SNAP_LOW, SNAP_HIGH] 内就带动画吸附回 1.0。
 *
 * 缩放的**入口有两种**：双指捏合（[onGesture]，竖式 / 横式都可用、以手指为锚点）；
 * 底部控制栏的 +/− 与输入框（[zoomTo]，以画面中心为锚点、带短动画；不做吸附，精确落在所选比例）。
 */
internal class ZoomState(private val scope: CoroutineScope) {

    var scale by mutableFloatStateOf(1f)
        private set

    var offset by mutableStateOf(Offset.Zero)
        private set

    /** 可视区尺寸（内容宽度换算与平移边界都用它）。 */
    var viewport by mutableStateOf(IntSize.Zero)

    /** 是否处于「放大」状态：只有放大才需要横向平移、才锁住横式的左右翻页。 */
    val magnified: Boolean get() = scale > 1f + 0.001f

    private var snapJob: Job? = null

    /**
     * 一次捏合 / 拖动：先叠加平移，再以 [centroid] 为锚点按 [zoomChange] 缩放，最后夹紧。
     * 返回本次实际生效的缩放倍率 k（手势被夹在 [MIN_ZOOM]/[MAX_ZOOM] 时可能为 1），
     * 竖式据此补偿列表滚动（见 ReaderScreen VerticalStream）。
     *
     * 有意做成**非挂起**：手势回调在 `AwaitPointerEventScope`（`@RestrictsSuspension`）里执行，
     * 只能调用非挂起函数；竖式的滚动补偿因此改用同步的 `dispatchRawDelta`。
     */
    fun onGesture(
        vertical: Boolean,
        zoomChange: Float,
        pan: Offset,
        centroid: Offset,
    ): Float {
        snapJob?.cancel()
        snapJob = null
        val old = scale
        val next = (old * zoomChange).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val k = if (old > 0f) next / old else 1f
        scale = next
        offset = zoomAnchoredOffset(offset, pan, old, next, centroid, viewport, vertical)
        return k
    }

    /** 手势结束：只是略微放大 / 略微缩小（落在吸附区间内）就带动画吸附回 1.0 并复位平移。 */
    fun settle() {
        if (!shouldSnapZoom(scale)) return
        if (scale == 1f && offset == Offset.Zero) return
        snapJob?.cancel()
        snapJob = scope.launch {
            val startScale = scale
            val startOffset = offset
            animate(0f, 1f, animationSpec = tween(SNAP_DURATION_MS)) { t, _ ->
                scale = startScale + (1f - startScale) * t
                clamp(startOffset.x * (1f - t), startOffset.y * (1f - t))
            }
            scale = 1f
            offset = Offset.Zero
        }
    }

    /**
     * 按钮 / 输入框直接设定缩放比例（以**画面中心**为锚点，带短动画）。
     *
     * 与 [settle] 不同：这里不做「接近 1.0 就吸附」——按钮和输入框就是要精确落在用户选的比例上。
     * 缩小时平移会被 [clamp] 夹回 0，所以缩小后不会残留偏移。
     */
    fun zoomTo(target: Float) {
        val next = target.coerceIn(MIN_ZOOM, MAX_ZOOM)
        if (next == scale) return
        snapJob?.cancel()
        val startScale = scale
        val startOffset = offset
        // 绕画面中心缩放时，平移同比放大 k 倍（k = 新 / 旧）
        val k = if (startScale > 0f) next / startScale else 1f
        snapJob = scope.launch {
            animate(0f, 1f, animationSpec = tween(SNAP_DURATION_MS)) { t, _ ->
                scale = startScale + (next - startScale) * t
                clamp(startOffset.x * (1f - t + t * k), startOffset.y * (1f - t + t * k))
            }
            scale = next
            clamp(startOffset.x * k, startOffset.y * k)
        }
    }

    fun reset() {
        snapJob?.cancel()
        snapJob = null
        scale = 1f
        offset = Offset.Zero
    }

    /** 把平移夹在「内容超出可视区的那一半」以内；scale 为 1 时正好夹回 0。 */
    private fun clamp(x: Float, y: Float) {
        offset = zoomClampOffset(x, y, scale, viewport)
    }
}

/**
 * 捏合缩放 / 平移手势（竖式与横式 / 单页浏览共用）。
 *
 * - **双指**：缩放（消费），并把手指中心 [calculateCentroid] 一并回传，
 *   供 [ZoomState.onGesture] 做「以手指为锚点」的缩放；
 * - **单指**：仅在「已放大」时消费用于平移 —— 竖式只认横向拖动（纵向留给列表滚动），
 *   横式 / 单页认任意方向。未放大时不消费，竖式的上下滚动 / 横式的左右翻页都照常。
 *
 * **在 [PointerEventPass.Initial] 阶段收发事件**：`LazyColumn` / `Pager` 在 Main 阶段（自下而上）
 * 先于外层拿到事件，双指手势会被它们先行消费掉。Initial 阶段是自上而下、外层先拿到，抢在滚动
 * 组件之前把双指事件标记为已消费；单指未放大时则完全不消费，滚动 / 翻页照旧。
 *
 * 一旦本次手势出现过双指，后续即使只剩一指也继续消费，避免抬手瞬间滚动组件「接盘」乱跳。
 * 手势结束时回调 [onEnd]，由它决定是否吸附回初始大小。
 */
internal suspend fun PointerInputScope.detectZoomGestures(
    vertical: Boolean,
    isMagnified: () -> Boolean,
    onGesture: (Float, Offset, Offset) -> Unit,
    onEnd: () -> Unit,
) {
    awaitEachGesture {
        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        var multiTouch = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            if (event.changes.none { it.pressed }) break
            if (event.changes.count { it.pressed } >= 2) multiTouch = true
            val pan = event.calculatePan()
            val zoomChange = event.calculateZoom()
            val moved = pan != Offset.Zero || zoomChange != 1f
            val take = multiTouch ||
                (isMagnified() && moved && (!vertical || abs(pan.x) > abs(pan.y)))
            if (!take) continue
            onGesture(zoomChange, pan, event.calculateCentroid(useCurrent = true))
            event.changes.forEach { it.consume() }
        }
        onEnd()
    }
}
