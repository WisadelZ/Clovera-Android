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

import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.j2pmobile.android.AlbumDetail
import com.j2pmobile.android.CommentItem
import com.j2pmobile.android.NovelDetailData
import com.j2pmobile.android.PixivCommentItem
import com.j2pmobile.android.PreviewPageMeta

/**
 * 一个按**访问顺序**淘汰的定长映射（LRU），容量是硬上限。
 *
 * 为什么自己写而不是用 `android.util.LruCache`：这里缓存的是「本子 ID → 一组数据」，
 * 用条数做上限比用字节数更直观（每档数据量级差很多，见 [PageCache] 的三档上限），
 * 而且需要能在界面线程直接读写。`LinkedHashMap(accessOrder = true)` 已经天然按访问顺序
 * 排列，取第一个键就是「最久没被访问」的那个，不必自己维护链表。
 */
class LruMap<K, V>(private val capacity: Int) {

    private val map = LinkedHashMap<K, V>(capacity.coerceAtLeast(1), 0.75f, true)

    operator fun get(key: K): V? = map[key]

    fun put(key: K, value: V) {
        if (capacity <= 0) return
        map[key] = value
        while (map.size > capacity) {
            val oldest = map.keys.firstOrNull() ?: break
            map.remove(oldest)
        }
    }

    fun remove(key: K) {
        map.remove(key)
    }

    fun clear() {
        map.clear()
    }
}

/** 详情页的「预览前几页」快照：元数据 + 原图字节 + 已解码缩略图。 */
class AlbumPreview(
    val metas: List<PreviewPageMeta>,
    val bytes: List<ByteArray>,
    val thumbs: List<Bitmap?>,
)

/** 详情页评论区的快照（含已加载的页数与总数，支持「加载更多」继续追加）。 */
class AlbumComments(
    val items: List<CommentItem>,
    val page: Int,
    val total: Int,
    val count: Int,
)

/** Pixiv 根评论缓存快照（详情页与独立评论页共用，纯文本；key 为 `pixiv|kind|id`）。 */
data class PixivCommentsCache(
    val items: List<PixivCommentItem>,
    val hasNext: Boolean,
    val nextOffset: Int,
)

/** Pixiv 评论缓存键：`pixiv|kind|id`；容量与 JM 评论同为 48 条。 */
internal fun pixivCommentCacheKey(kind: String, workId: String): String =
    "pixiv|${kind.trim().lowercase()}|${workId.trim()}"

/**
 * 页面级缓存（由 [AppShell] 持有，随进程退出彻底释放）。
 *
 * 解决的现象：进详情页加载好数据后切到别的页面，返回时详情、预览缩略图、评论都要重新联网取。
 * 根因是这些数据原本只存在 `AlbumScreen` 的 `remember` 里，离开页面即随组合销毁。
 *
 * 设计要点：
 * - **三档独立上限**：详情（纯文本，很便宜）、评论（文本，便宜）、预览（原图字节 + 位图，很贵）
 *   各按自己的量级设上限，互不挤占 —— 用同一个上限会让「多存几本详情」把预览挤掉；
 * - **自动淘汰**：每档都是 LRU，超上限就丢最久没访问的那本，不需要额外的清理时机；
 * - **只在退出时彻底清**：本对象活在 [AppShell] 的 `remember` 里，页面切换不影响它；
 *   设置页的「清除缓存」会显式调 [clear]。
 *
 * 内存量级（粗估）：详情 / 评论几乎可忽略；预览一本约 5 页 ×（原图 ~0.3 MB + 缩略图 ~0.57 MB）
 * ≈ 4.4 MB，12 本约 53 MB。这是「省流量」与「不被缓存拖累」之间的折中，
 * 12 本这一档已由使用者确认接受（低配机若吃紧，优先降 [AlbumScreen] 的 `THUMB_TARGET_PX`，
 * 而不是减本数 —— 后者会立刻把「切回上一本」变成重新联网）。
 *
 * 注意：预览条是**最容易被用户感知**的一档 —— 一旦被淘汰，切回该本子会重新联网、逐页取图，
 * 期间预览条先转圈、再逐个填占位底框，体验很差。所以这一档的容量要能覆盖「来回翻好几本」
 * 的常见节奏，单本开销则靠缩小缩略图（见 `THUMB_TARGET_PX`）来压。
 */
class PageCache {

    /** 本子 ID → 详情（纯文本，最便宜，留得最多）。 */
    private val details = LruMap<String, AlbumDetail>(DETAIL_CAPACITY)

    /** 本子 ID → 评论快照（文本）。 */
    private val comments = LruMap<String, AlbumComments>(COMMENT_CAPACITY)

    /** Pixiv 评论（`pixiv|kind|id` → 根评论快照，文本，与 JM 评论同容量）。 */
    private val pixivComments = LruMap<String, PixivCommentsCache>(COMMENT_CAPACITY)

    /** 本子 ID → 预览（原图字节 + 位图，最贵，留得最少）。 */
    private val previews = LruMap<String, AlbumPreview>(PREVIEW_CAPACITY)

    /** Pixiv 详情预览元数据（全部页宽高；原图字节在磁盘层，内存只留元数据）。 */
    private val previewMetas = LruMap<String, List<PreviewPageMeta>>(PREVIEW_CAPACITY)

    /** 小说 ID（cacheKey `novel|id`）→ 小说详情与正文（纯文本，详情页与阅读器共用）。 */
    private val novels = LruMap<String, NovelDetailData>(DETAIL_CAPACITY)

    /** 详情缓存版本：写操作乐观更新 / 登录后重试写回时驱动详情页同步状态（Task 3.11）。 */
    var detailRevision by mutableStateOf(0)
        private set

    /** 小说详情缓存版本（Task 3.11）。 */
    var novelRevision by mutableStateOf(0)
        private set

    /** 画师关注状态覆盖（uid → 是否已关注）：写操作成功后写入，供详情页作者卡等观察同步。 */
    val followState = mutableStateMapOf<String, Boolean>()

    fun setFollowed(uid: String, followed: Boolean) {
        if (uid.isNotBlank()) followState[uid] = followed
    }

    fun detail(albumId: String): AlbumDetail? = if (albumId.isEmpty()) null else details[albumId]

    fun putDetail(albumId: String, value: AlbumDetail) {
        if (albumId.isNotEmpty()) {
            details.put(albumId, value)
            detailRevision += 1
        }
    }

    fun comments(albumId: String): AlbumComments? =
        if (albumId.isEmpty()) null else comments[albumId]

    fun putComments(albumId: String, value: AlbumComments) {
        if (albumId.isNotEmpty()) comments.put(albumId, value)
    }

    fun pixivComments(cacheKey: String): PixivCommentsCache? =
        if (cacheKey.isEmpty()) null else pixivComments[cacheKey]

    fun putPixivComments(cacheKey: String, value: PixivCommentsCache) {
        if (cacheKey.isNotEmpty()) pixivComments.put(cacheKey, value)
    }

    fun preview(albumId: String): AlbumPreview? = if (albumId.isEmpty()) null else previews[albumId]

    fun putPreview(albumId: String, value: AlbumPreview) {
        if (albumId.isNotEmpty()) previews.put(albumId, value)
    }

    /** Pixiv 逐页流式预览的元数据缓存（不含原图字节）。 */
    fun previewMetas(albumId: String): List<PreviewPageMeta>? =
        if (albumId.isEmpty()) null else previewMetas[albumId]

    fun putPreviewMetas(albumId: String, value: List<PreviewPageMeta>) {
        if (albumId.isNotEmpty()) previewMetas.put(albumId, value)
    }

    fun novel(cacheKey: String): NovelDetailData? =
        if (cacheKey.isEmpty()) null else novels[cacheKey]

    fun putNovel(cacheKey: String, value: NovelDetailData) {
        if (cacheKey.isNotEmpty()) {
            novels.put(cacheKey, value)
            novelRevision += 1
        }
    }

    /** 设置页「清除缓存」：丢掉全部页面缓存（不影响登录态、配置与下载任务）。 */
    fun clear() {
        details.clear()
        comments.clear()
        pixivComments.clear()
        previews.clear()
        previewMetas.clear()
        novels.clear()
    }

    private companion object {
        /** 详情上限：纯文本条目很轻，留 96 本（2026-12-27 #23 口径）。 */
        const val DETAIL_CAPACITY = 96

        /** 评论上限：纯文本，留 48 本。 */
        const val COMMENT_CAPACITY = 48

        /** 预览上限：24 本（Pixiv 仅存元数据；禁漫仍含原图字节与缩略图）。 */
        const val PREVIEW_CAPACITY = 24
    }
}