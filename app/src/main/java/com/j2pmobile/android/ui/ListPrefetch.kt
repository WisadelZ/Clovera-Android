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

import android.os.SystemClock
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ui.components.warmCover
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * 空闲时最多往前预取几页（2026-12-28 第四轮主人裁决「激进」口径：预取 5 页）。
 *
 * 这是**硬上限**（不是「软窗口」）：无论停留多久，最多只把后面这五页取回来，
 * 不会越滑越多、也不会把整本都悄悄下完。
 */
internal const val PREFETCH_MAX_PAGES = 5

/** 页面数据到位后静置多久才开始预取（2026-12-28 第四轮裁决：700ms → 200ms）。 */
private const val PREFETCH_IDLE_DELAY_MS = 200L

/**
 * 预取的并发：正常 6（2026-12-28 第四轮裁决：4 → 6）；第一页耗时超过 [SLOW_PAGE_MS]（判定为弱网）时降到 1。
 *
 * 弱网下降低并发是刻意的：此时带宽本来就紧张，多路并发只会互相拖慢，
 * 还把「用户真正要看的那一页」挤在后面。
 */
private const val PREFETCH_CONCURRENCY = 6
private const val PREFETCH_CONCURRENCY_WEAK = 1
private const val SLOW_PAGE_MS = 2_000L

/** 滚动自动加载阈值：最后可见项距已加载末尾 ≤ 18 条（2 列 3:4 卡片约 3 屏）即自动加载下一页。 */
internal const val AUTO_LOAD_MORE_THRESHOLD = 18

/**
 * 滚动自动加载状态机（纯函数，供单测）：
 * 仅在还有下一页、既未首屏加载也未加载更多、没有错误，且最后可见项进入末尾阈值区时返回 true。
 *
 * [lastVisibleIndex] 与 [itemCount] 取 lazy 容器当前下标 / 总条目数（含头部、分组标题、底部状态项）。
 */
internal fun shouldAutoLoadMore(
    lastVisibleIndex: Int,
    itemCount: Int,
    hasMore: Boolean,
    loading: Boolean,
    loadingMore: Boolean,
    hasError: Boolean,
    threshold: Int = AUTO_LOAD_MORE_THRESHOLD,
): Boolean {
    if (!hasMore || loading || loadingMore || hasError) return false
    if (itemCount <= 0 || lastVisibleIndex < 0) return false
    return lastVisibleIndex >= itemCount - 1 - threshold
}

/** 列表尾部可见范围（最后可见项下标 + 当前总条目数），由 lazy 状态派生，避免每帧重组。 */
internal data class LazyListTail(
    val lastVisibleIndex: Int,
    val totalItemsCount: Int,
)

@Composable
internal fun rememberLazyGridTail(state: LazyGridState): LazyListTail {
    val tail by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            LazyListTail(
                lastVisibleIndex = info.visibleItemsInfo.lastOrNull()?.index ?: -1,
                totalItemsCount = info.totalItemsCount,
            )
        }
    }
    return tail
}

@Composable
internal fun rememberLazyListTail(state: LazyListState): LazyListTail {
    val tail by remember(state) {
        derivedStateOf {
            val info = state.layoutInfo
            LazyListTail(
                lastVisibleIndex = info.visibleItemsInfo.lastOrNull()?.index ?: -1,
                totalItemsCount = info.totalItemsCount,
            )
        }
    }
    return tail
}

/**
 * 滚动自动加载副作用（列表 / 网格共用）：[tail] 进入阈值区且状态允许时自动调用 [onLoadMore]。
 *
 * 同一批数据只触发一次：[resetKey]、总条目数与 [lastItemKey] 组成去重键；只有加载成功、条目数变化后
 * 才会再次触发，避免服务端返回重复页 / 无新内容时陷入死循环；失败后自动加载停住，由底部按钮手动重试。
 */
@Composable
internal fun AutoLoadMoreEffect(
    tail: LazyListTail,
    resetKey: Any?,
    lastItemKey: Any?,
    hasMore: Boolean,
    loading: Boolean,
    loadingMore: Boolean,
    hasError: Boolean,
    enabled: Boolean = true,
    threshold: Int = AUTO_LOAD_MORE_THRESHOLD,
    onLoadMore: () -> Unit,
) {
    val shouldLoad = enabled && shouldAutoLoadMore(
        lastVisibleIndex = tail.lastVisibleIndex,
        itemCount = tail.totalItemsCount,
        hasMore = hasMore,
        loading = loading,
        loadingMore = loadingMore,
        hasError = hasError,
        threshold = threshold,
    )
    val triggerKey = remember(resetKey, tail.totalItemsCount, lastItemKey) {
        Triple(resetKey, tail.totalItemsCount, lastItemKey)
    }
    var firedKey by remember { mutableStateOf<Any?>(null) }
    LaunchedEffect(triggerKey, shouldLoad) {
        if (!shouldLoad || firedKey == triggerKey) return@LaunchedEffect
        firedKey = triggerKey
        onLoadMore()
    }
}

/**
 * 列表页的「空闲超额预取」：页面静止 [PREFETCH_IDLE_DELAY_MS] 后，往后预取最多
 * [PREFETCH_MAX_PAGES] 页的列表数据，并把这几页的封面一并取进缓存。
 *
 * 目的：翻页时不再等网络 —— 下一页的数据已在桥接层的检索缓存里、封面也已在 `CoverCache` 里，
 * 点「下一页」几乎是瞬间出图，而不是先看到满屏占位底框。
 *
 * 触发方式：以「页码 / 总页数 / 就绪状态」变化为信号，静置一段时间再开始；期间再翻页或重新搜索，
 * [LaunchedEffect] 的键就变了 → 上一轮自动取消，不会把带宽浪费在用户已经离开的页上。
 *
 * 预取结果**不写进界面状态**（界面只认用户真正翻到的那一页），只用来预热缓存。
 * 每页数据一返回就立即并行 [warmCover]（不再等全部页取齐），失败静默。
 */
@Composable
fun <T> IdleListPrefetch(
    /** 当前页号（1 起）。 */
    currentPage: Int,
    /** 总页数。 */
    totalPages: Int,
    /** 数据是否已就绪：加载中 / 出错 / 空列表时都不预取。 */
    ready: Boolean,
    /** 条目对应的封面/头像 URL（用于顺手预热封面；返回空串表示跳过）。 */
    coverOf: (T) -> String = { item -> (item as? AlbumItem)?.coverUrl.orEmpty() },
    /** 取第 page 页的条目；失败回 null（预取失败绝不能影响界面）。 */
    fetchPage: suspend (Int) -> List<T>?,
) {
    LaunchedEffect(currentPage, totalPages, ready) {
        if (!ready || totalPages <= currentPage) return@LaunchedEffect
        delay(PREFETCH_IDLE_DELAY_MS)

        val pages = (currentPage + 1)..minOf(totalPages, currentPage + PREFETCH_MAX_PAGES)
        coroutineScope {
            val warmScope = this
            // 封面预热走预取专用闸；每页数据返回就立即提交，不等其他页
            fun warmCovers(items: List<T>) {
                items.forEach { item ->
                    val cover = coverOf(item)
                    if (cover.isNotEmpty()) warmScope.launch { warmCover(cover) }
                }
            }

            // 第一页串行取：顺便用它的耗时判断是不是弱网，据此决定这一轮用几个并发
            val started = SystemClock.elapsedRealtime()
            val first = fetchPage(pages.first)
            val slow = SystemClock.elapsedRealtime() - started > SLOW_PAGE_MS
            if (first != null) warmCovers(first)

            val rest = pages.drop(1)
            if (rest.isNotEmpty()) {
                val gate = Semaphore(if (slow) PREFETCH_CONCURRENCY_WEAK else PREFETCH_CONCURRENCY)
                rest.forEach { page ->
                    launch {
                        gate.withPermit {
                            val items = fetchPage(page)
                            if (items != null) warmCovers(items)
                        }
                    }
                }
            }
        }
    }
}