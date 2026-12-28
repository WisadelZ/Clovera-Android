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

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** 作品媒体类型取值（与 `core/providers/base.py` 的 KIND_* 一致）。 */
object MediaKind {
    const val ILLUST = "illust"
    const val MANGA = "manga"
    const val NOVEL = "novel"

    val all = listOf(ILLUST, MANGA, NOVEL)
}

/** Pixiv `illustType` 取值：0 单图 / 1 多图 / 2 动图（-1 未指定）。 */
object IllustType {
    const val UNKNOWN = -1
    const val SINGLE = 0
    const val MULTI = 1
    const val UGOIRA = 2
}

/** 探索/搜索/榜单结果里的一件作品（封面只带 URL，字节由 Kotlin 原生取）。 */
data class AlbumItem(
    val id: String,
    val name: String,
    val author: String,
    val coverUrl: String,
    /** 内容源：缺省 `jm`，兼容旧接口（禁漫输出不带 source 字段）。 */
    val source: String = "jm",
    /** 媒体类型：illust / manga / novel（禁漫缺省 manga）。 */
    val kind: String = MediaKind.MANGA,
    val authorId: String = "",
    val illustType: Int? = null,
    val isAnimated: Boolean = false,
    val r18: Boolean = false,
    val pageCount: Int = 0,
    val bookmarkCount: Int = 0,
    val textCount: Int = 0,
    val wordCount: Int = 0,
    val readingTime: Int = 0,
    val tags: List<String> = emptyList(),
    val rank: Int? = null,
    val seriesTitle: String = "",
    /** 作品创建时间原文（Pixiv `createDate` / 通用 `create_date`；JM 为空）。 */
    val createdAt: String = "",
    /** 作者头像 URL（Pixiv `profile_image_url`，已升级为 170px 大档；JM 为空）。 */
    val avatarUrl: String = "",
)

/** 探索 / 搜索 / 榜单的一页结果（含非禁漫的分页与截断元信息）。 */
data class ExplorePageData(
    val items: List<AlbumItem>,
    val total: Int,
    val uiPage: Int,
    val source: String = "jm",
    /** 分类搜索时回传的分类（Pixiv：artworks / manga / novels）。 */
    val category: String = "",
    /** 结果是否被源侧上限截断（如 Pixiv 搜索最多 600 条）。 */
    val capped: Boolean = false,
    val accessibleTotal: Int? = null,
    val lastPage: Int = 0,
    val maxPages: Int? = null,
    val hasMore: Boolean = true,
    /** 榜单页附加信息（Pixiv 榜单回传；禁漫为空）。 */
    val content: String = "",
    val mode: String = "",
    val date: String = "",
    val prevDate: String = "",
    val nextDate: String = "",
    val dateRangeText: String = "",
    val rankTotal: Int = 0,
    val title: String = "",
)

/** 下载页「搜索 ID」的结果（封面同样只带 URL）。 */
data class AlbumSearchData(
    val id: String,
    val name: String,
    val pages: Int,
    val chapters: Int,
    val tags: String,
    val url: String,
    val coverUrl: String,
    val source: String = "jm",
    val kind: String = MediaKind.MANGA,
    val mediaType: String = "images",
    val illustType: Int? = null,
    val isAnimated: Boolean = false,
    val isR18: Boolean = false,
    val readingTime: Int = 0,
    val textCount: Int = 0,
    val downloadable: Boolean = true,
)

/** 任务状态取值，与 `core/task_queue.py` 的常量一一对应。 */
object TaskStatus {
    const val WAITING = "waiting"
    const val RUNNING = "running"
    const val PAUSED = "paused"
    const val DONE = "done"
    const val FAILED = "failed"

    /** 下载成功但**合并 PDF 失败**：等用户选「重试」（只重跑合并）或「跳过」（保留分章产物）。 */
    const val MERGE_FAILED = "merge_failed"
    const val CANCELED = "canceled"

    /** 筛选菜单里的「全部」，与 `task_queue.FILTER_ALL` 一致。 */
    const val FILTER_ALL = "all"

    /** 筛选菜单顺序；界面筛选与状态名都用它。 */
    val filterable = listOf(WAITING, RUNNING, PAUSED, DONE, FAILED, MERGE_FAILED, CANCELED)

    val sortKeys = listOf("added", "id", "name", "progress")

    /** 各排序字段的默认方向（进度默认降序），与 `task_queue.SORT_DESC_DEFAULT` 一致。 */
    val sortDescDefault = mapOf(
        "added" to false,
        "id" to false,
        "name" to false,
        "progress" to true,
    )
}

/** 一条下载任务（进度 / 速度 / 剩余时间已由 Python 侧算好）。 */
data class TaskItem(
    val id: String,
    val seq: Int,
    val albumId: String,
    val name: String,
    /** 单独下载时为该任务负责的章节（如「第2话」）；合并（整本）任务为空串。 */
    val chapter: String,
    /** "separate"（单章一条任务）或 "merge"（整本一条任务）。 */
    val mode: String,
    val status: String,
    val pagesDone: Int,
    val pagesTotal: Int,
    val progress: Float?,
    val byteRate: Double,
    /** 已下载字节数：总页数未知时界面用它显示「已下载 X MB」而不是干等着。 */
    val bytesDone: Long,
    val eta: Double?,
    val error: String,
    val pdfCount: Int,
    val inflight: Boolean,
    val outputDir: String,
    val source: String = "jm",
    /** 作品类型（Pixiv：`illustType=2` 为动图；禁漫/未知为 null）：任务卡据此显示「动图」角标。 */
    val illustType: Int? = null,
)

/** 一次下载任务描述（由界面交给 Python 展开成队列任务）。 */
data class DownloadJob(
    val albumId: String,
    /** "separate"（按章节各建一条任务）或 "merge"（整本只建一条任务）。 */
    val mode: String,
    /** 选中的章节 ID；空表示整本都下。 */
    val photoIds: List<String> = emptyList(),
    val source: String = "jm",
)

/** 下载模式取值（与 `core/task_queue.py` 的 MODE_* 一致）。 */
object DownloadMode {
    const val SEPARATE = "separate"
    const val MERGE = "merge"
}

/** 各状态计数（含总数）。 */
data class QueueStats(
    val waiting: Int,
    val running: Int,
    val paused: Int,
    val done: Int,
    val failed: Int,
    val canceled: Int,
    val total: Int,
)

/** 任务页一次快照：过滤排序后的任务 + 计数 + 队列级暂停态。 */
data class QueueSnapshot(
    val tasks: List<TaskItem>,
    val stats: QueueStats,
    val paused: Boolean,
    val shown: Int,
    val total: Int,
)

/** 入队结果。 */
data class EnqueueResult(
    val added: List<String>,
    val duplicated: List<String>,
)

/** 队列控制结果：`applied` 为单条操作是否生效，`removed` 为清空已完成移除的条数，
 * `count` 为「取消全部」实际取消的条数。 */
data class QueueControlResult(
    val applied: Boolean,
    val removed: Int,
    val count: Int,
)

/** 批量队列操作的结果：实际生效的条数。 */
data class QueueBatchResult(val count: Int)

/** 本子详情（封面只带 URL，字节由 Kotlin 原生取）。 */
data class AlbumDetail(
    val id: String,
    val title: String,
    val author: String,
    val tags: String,
    /** 结构化标签（详情页渲染成可点击圆角标签，跳转「标签」检索）。 */
    val tagList: List<String>,
    /** 结构化作者（详情页渲染成可点击圆角标签，跳转「作者」检索）。 */
    val authorList: List<String>,
    /** 结构化角色 / 登场人物（详情页渲染成可点击圆角标签，跳转「角色」检索）。 */
    val actorList: List<String>,
    val likes: String,
    val views: String,
    /** 当前账号是否已点赞（服务端状态）。 */
    val liked: Boolean,
    /** 评论总数（仅展示，不保证与实际一致）。 */
    val commentCount: Int,
    val pages: Int,
    val chapters: Int,
    /** 章节列表（多章节本子的选章弹窗用它；单章节本子只有一项）。 */
    val chapterList: List<ChapterOption>,
    val favorited: Boolean,
    val coverUrl: String,
    val url: String,
    val source: String = "jm",
    val kind: String = MediaKind.MANGA,
    val mediaType: String = "images",
    val authorId: String = "",
    val authorUrl: String = "",
    /** 作者头像 URL（Pixiv 170px 大档；缺失时界面回退首字头像）。 */
    val authorImage: String = "",
    val description: String = "",
    val tagsDetail: List<TagRef> = emptyList(),
    val bookmarks: Int = 0,
    val likesCount: Int = 0,
    val viewsCount: Int = 0,
    val illustType: Int? = null,
    val isAnimated: Boolean = false,
    val isR18: Boolean = false,
    val createdAt: String = "",
    val readingTime: Int = 0,
    val textCount: Int = 0,
    val wordCount: Int = 0,
    val isLoginOnly: Boolean = false,
    val seriesNav: Map<String, Any> = emptyMap(),
    /** 登录态书签记录 ID（Task 3.11 删除书签需要；来自详情 bookmarkData.id，待真机校准）。 */
    val bookmarkId: String = "",
    val capabilities: Map<String, Boolean> = emptyMap(),
    val urls: Map<String, Any> = emptyMap(),
)

/** 一章（选章下载用）：本子内的序号（1 起）、章节 ID、标题。 */
data class ChapterOption(val index: Int, val photoId: String, val title: String)

/** 一页预览图的尺寸（字节按需另取）。 */
data class PreviewPageMeta(val width: Int, val height: Int)

/**
 * 一页预览图（已解码为 JPEG 字节 + 原始像素尺寸）。
 *
 * 用普通类而非 data class：`ByteArray` 的 equals 是引用比较，data class 会带来误导性的语义。
 */
class PreviewImage(val data: ByteArray, val width: Int, val height: Int)

/** 收藏夹（id 为 "0" 表示默认收藏夹，由界面自己补名字）。 */
data class FavoriteFolder(val id: String, val name: String)

/** 账号资料（状态字段在登录响应里就有，登录时一并加密保存）。 */
data class AccountProfile(
    val username: String,
    val nickname: String,
    val uid: String,
    val avatarUrl: String,
    val level: Int?,
    val levelName: String,
    val exp: Int?,
    val nextLevelExp: Int?,
    val expPercent: Double?,
    val favorites: Int?,
    val favoritesMax: Int?,
    val coin: Int?,
)

/** 账号页初始状态。 */
data class AccountStateData(
    val loggedIn: Boolean,
    val profile: AccountProfile?,
    val accounts: List<String>,
)

/** 清除某个已保存账号的结果：`wasCurrent` 为真时界面要一并退出登录。 */
data class AccountRemoveResult(val removed: Boolean, val wasCurrent: Boolean)

/** 签到结果（`code` 0 = 成功、1 = 今天已签到）。 */
data class CheckinResult(
    val code: Int,
    val coin: Int?,
    val exp: Int?,
    val msg: String,
    val monthDays: Int,
    val streak: Int,
    val event: String,
)

/** 收藏列表页一页：条目 + 全部收藏夹 + 总数（收藏夹随库页一起返回）。 */
data class FavoritePageData(
    val items: List<AlbumItem>,
    val folders: List<FavoriteFolder>,
    val total: Int,
    val page: Int,
    val pageSize: Int,
)

/** 本地 tag 收藏夹（`isDefault` 为真时名字用界面本地化的「默认收藏夹」）。 */
data class TagFolder(val id: String, val name: String, val isDefault: Boolean)

/** 一条本地 tag 收藏（`created` 为收藏时间秒级时间戳，0 表示旧数据未记录）。 */
data class TagItem(
    val name: String,
    val folderId: String,
    val folderName: String,
    val source: String = "jm",
    val created: Long = 0L,
)

/** tag 收藏完整页一页：条目 + 全部收藏夹 + 总数。 */
data class TagPageData(
    val items: List<TagItem>,
    val folders: List<TagFolder>,
    val total: Int,
    val page: Int,
    val pageSize: Int,
)

/** 浏览历史一页：条目 + 总数。 */
data class HistoryPageData(
    val items: List<AlbumItem>,
    val total: Int,
    val page: Int,
    val pageSize: Int,
)

/** 一条网站评论（`replies` 为对其的直接回复）。 */
data class CommentItem(
    val id: String,
    val user: String,
    val content: String,
    val spoiler: Boolean,
    val likes: Int,
    val created: String,
    val replies: List<CommentItem>,
)

/** 评论一页。 */
data class CommentPageData(
    val items: List<CommentItem>,
    val total: Int,
    val commentCount: Int,
    val page: Int,
)

/** 点赞结果：`liked` 为服务端最终状态（Toggle 后重新拉取详情得到）。 */
data class LikeResult(
    val liked: Boolean,
    val likes: String,
    val accepted: Boolean,
    val msg: String,
)

/** 发表评论结果：`success` 为假时 `msg` 是服务端原文提示。 */
data class PostCommentResult(val success: Boolean, val msg: String)

/** 资源管理器的一条扫描结果：同一本漫画的 PDF 与图片文件夹归为一项。 */
data class LibraryEntry(
    val name: String,
    val pdf: String,
    val folder: String,
    /** 是否为多章节本子的**总文件夹**（内部还有各章产物，双击 / 浏览会进入它）。 */
    val isBundle: Boolean,
    /** 总文件夹内部是否含 PDF（「仅 PDF」筛选时也让它出现）。 */
    val hasPdf: Boolean,
    /** 总文件夹内部是否含子文件夹 / 图片（「仅文件夹」筛选用）。 */
    val hasFolder: Boolean,
    val size: Long,
    val source: String = "jm",
    /** 是否为 R18 作品（本地 album.json / PDF 元数据里的 r18 标记；旧数据缺省 false）。 */
    val r18: Boolean = false,
)

/** 资源管理器一次列表结果。 */
data class LibraryListData(
    val dir: String,
    val entries: List<LibraryEntry>,
    val total: Int,
    val shown: Int,
    val needsMetadata: Boolean,
)

/** 本地状态标记：已下载 / 已读 / 已收藏 的 `source|id` 键集合（Task 2.16）。 */
data class LocalWorkStatesData(
    val downloaded: Set<String> = emptySet(),
    val read: Set<String> = emptySet(),
    val bookmarked: Set<String> = emptySet(),
)

/** 待读 / 继续阅读的本地条目（Task 2.17）。 */
data class ShelfItem(
    val id: String,
    val name: String = "",
    val author: String = "",
    val coverUrl: String = "",
    val source: String = "jm",
    /** 待读条目为作品类型（illust/manga/novel）；继续阅读条目为 manga/novel。 */
    val kind: String = "",
    val created: Long = 0,
    val updated: Long = 0,
    val hasProgress: Boolean = false,
    /** 漫画当前页（0 起）与总页数。 */
    val page: Int = 0,
    val total: Int = 0,
    /** 小说阅读百分比（0..1）。 */
    val percent: Double = 0.0,
    val finished: Boolean = false,
    /** 漫画条目是否在线阅读（false = 本地 PDF / 图片文件夹）。 */
    val online: Boolean = true,
    val localPath: String = "",
    /** 是否为 R18 作品（Task 2.19 起写入；旧数据缺字段为 false 不拦截）。 */
    val r18: Boolean = false,
)

/** 导入外部 PDF 的结果：落盘文件名、绝对路径与刚分配的本子 ID。 */
data class ImportedPdf(
    val name: String,
    val path: String,
    val albumId: String,
)

/**
 * 一个浏览会话：Python 侧登记的句柄 + 名称 + 页数。
 *
 * `numberedPages` 为真时界面上显示「当前页/总页数」（PDF 与在线本子），
 * 否则显示当前图片文件名（图片文件夹）。`width`/`height` 是首页像素尺寸，
 * 供界面在图片取回来之前先排出宽高比（竖排连续翻页用）。
 */
data class ReaderSource(
    val handle: String,
    val name: String,
    val albumId: String,
    /** 是否在线本子（本地 PDF / 图片文件夹为 false）：决定阅读页是否显示「切换加载源」。 */
    val online: Boolean,
    val pageCount: Int,
    val numberedPages: Boolean,
    val chapters: Int,
    val width: Int,
    val height: Int,
    val source: String = "jm",
    /** 文档类型（在线作品：images / text 等；本地 PDF / 图片文件夹可能为空）。 */
    val kind: String = "",
    val mediaType: String = "images",
    val illustType: Int? = null,
    val isAnimated: Boolean = false,
    /** 本地 PDF / 图片文件夹的绝对路径（继续阅读重开本地条目用；在线本子为空）。 */
    val localPath: String = "",
    /** 是否为 R18 作品（本地元数据 / 在线详情返回；Task 2.19 SFW 兜底拦截用）。 */
    val isR18: Boolean = false,
)

/** 一章（在线本子的章节挑选用）：标题 + 起始全局页号（0 起）+ 页数 + 章节 ID 与序号。 */
data class ChapterItem(
    val title: String,
    val start: Int,
    val pages: Int,
    /** 章节 ID（阅读器内「下载本子」选章时用）。 */
    val photoId: String = "",
    /** 本子内的序号（1 起）。 */
    val index: Int = 0,
)

/** 一条书签：页码（0 起）、备注、创建与更新时间（秒级时间戳）。 */
data class BookmarkItem(
    val id: String,
    val page: Int,
    val note: String,
    val created: Long,
    val updated: Long,
)

/**
 * 阅读器的一页：已解码为 JPEG / PNG 字节 + 原始像素尺寸（图片文件夹另带文件名）。
 *
 * 用普通类而非 data class：`ByteArray` 的 equals 是引用比较。
 */
class ReaderImage(val data: ByteArray, val width: Int, val height: Int, val name: String)

/** 一个加载源节点：序号只是本次测速的排序结果（不与具体域名绑定）+ 延迟毫秒。 */
data class SourceNode(val index: Int, val delay: Int)

/** 加载源快照：可用节点（按延迟升序）+ 当前节点序号（0 表示还没测速过）。 */
data class SourceState(val nodes: List<SourceNode>, val current: Int)

/** PDF 里的漫画元数据（资源管理器侧栏）。字段缺失时为空串。 */
data class PdfMeta(
    val title: String,
    val albumId: String,
    val author: String,
    val tags: String,
    val pages: String,
    val chapter: String,
    val source: String = "jm",
    /** 元数据里的 ID 键名：`jm_album_id` / `pixiv_work_id` / `pixiv_novel_id`（旧 PDF 为 `id` 或空）。 */
    val idKey: String = "",
    /** 媒体类型（Pixiv `illust` / `novel` 等；PDF 由 idKey 推出，其余可为空）。 */
    val kind: String = "",
)

/** 元数据里的 ID 标签按来源区分：禁漫「本子 ID」、Pixiv 插画/漫画「作品 ID」、Pixiv 小说「小说 ID」。 */
internal fun metaIdLabelRes(source: String, kind: String = "", idKey: String = ""): Int = when {
    idKey == "pixiv_work_id" -> R.string.meta_work_id
    idKey == "pixiv_novel_id" -> R.string.meta_novel_id
    source == "pixiv" && kind == MediaKind.NOVEL -> R.string.meta_novel_id
    source == "pixiv" -> R.string.meta_work_id
    else -> R.string.meta_album_id
}

/**
 * Python 调用的结果封装：失败时只带一条可读错误，不让 JSON / 异常穿到 UI。
 *
 * [Err.code] 取自 Python `_fail` 的统一错误分类（auth_required / challenge_required /
 * rate_limited / not_found / network / unsupported），[Err.retryAfter] 为 429 建议等待秒数，
 * [Err.source] 为发起调用时的内容源（Python `_fail` 不携带来源，由调用方补上）。
 */
sealed interface ApiResult<out T> {
    data class Ok<T>(val value: T) : ApiResult<T>
    data class Err(
        val message: String,
        val code: String = "",
        val source: String = "",
        val retryAfter: Int? = null,
    ) : ApiResult<Nothing>
}

/** 标签（原文 + 译名）；Pixiv 标签详情用。 */
data class TagRef(val name: String, val translated: String = "")

/** 内容源搜索能力（`bridge.providers_state()` 的 search 段）。 */
data class ProviderSearchCaps(
    val modes: List<String> = emptyList(),
    val sorts: List<String> = emptyList(),
    val times: List<String> = emptyList(),
    val dateRange: Boolean = false,
    val pageSize: Int = 0,
    val maxPages: Int? = null,
)

/** 内容源榜单能力（`bridge.providers_state()` 的 ranking 段）。 */
data class ProviderRankingCaps(val kinds: List<String> = emptyList())

/** 一个内容源的能力声明（界面据此渲染源切换与控件显隐）。 */
data class ProviderState(
    val id: String,
    val name: String,
    val enabled: Boolean = true,
    val loginMode: String = "",
    val search: ProviderSearchCaps = ProviderSearchCaps(),
    val ranking: ProviderRankingCaps = ProviderRankingCaps(),
    val multiChapter: Boolean = false,
    val preview: Boolean = false,
    val artistPage: Boolean = false,
    val mediaKinds: List<String> = emptyList(),
    val favorite: Boolean = false,
    val like: Boolean = false,
    val comments: Boolean = false,
    val checkin: Boolean = false,
    val ugoira: String = "none",
    val requiresAuthFor: List<String> = emptyList(),
    val imageHeaders: Map<String, String> = emptyMap(),
    val domains: Boolean = false,
    val downloadModes: List<String> = emptyList(),
)

/** 代理连通性测试结果（`bridge.proxy_test()` 的 result 段）。 */
data class ProxyTestResult(
    val ok: Boolean,
    val type: String = "",
    val host: String = "",
    val port: Int = 0,
    val message: String = "",
)

/** 画师 / 用户主页资料。 */
data class UserProfile(
    val source: String = "pixiv",
    val id: String,
    val name: String,
    val account: String = "",
    val avatarUrl: String = "",
    val backgroundUrl: String = "",
    val comment: String = "",
    val commentHtml: String = "",
    val webpage: String = "",
    val following: Int = 0,
    val followers: Int? = null,
    val works: Int = 0,
    val premium: Boolean = false,
    val followed: Boolean = false,
    val imageBig: String = "",
    val social: Map<String, Any> = emptyMap(),
    val mypixivCount: Int = 0,
    val followedBack: Boolean = false,
    val official: Boolean = false,
    val region: Map<String, Any> = emptyMap(),
    val gender: String = "",
    val birthDay: String = "",
    val job: String = "",
    val workThumbs: List<UserWorkThumb> = emptyList(),
    val extra: Map<String, Any> = emptyMap(),
)

/** 关注 / 粉丝列表行内嵌作品缩略图（`illusts` 优先、`novels` 补齐，最多 4 条）。 */
data class UserWorkThumb(
    val id: String = "",
    val kind: String = "illust",
    val title: String = "",
    val url: String = "",
    val r18: Boolean = false,
    val pageCount: Int = 0,
    val illustType: Int? = null,
)

/** 作品列表块（带总数）。 */
data class WorkBlock(val items: List<AlbumItem> = emptyList(), val total: Int = 0)

/** 关注 / 粉丝列表一页（Task 3.9）。 */
data class UserListPageData(
    val items: List<UserProfile> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 24,
    val hasMore: Boolean = false,
    val uid: String = "",
    val kind: String = "following",
)

/** 新作关注流一页（Task 3.10）。 */
data class PixivNewWorksPageData(
    val items: List<AlbumItem> = emptyList(),
    val total: Int = 0,
    val page: Int = 1,
    val hasMore: Boolean = false,
    val tag: String = "",
    val mode: String = "",
)

/** 书签与收藏导出结果（Task 3.12）：`json` 为待写入目标文件的 JSON 文本。 */
data class PixivExportBackupData(
    val json: String = "",
    val exportedAt: String = "",
    val pixivIncluded: Boolean = false,
    val localCount: Int = 0,
    val bookmarkCount: Int = 0,
    val collectionCount: Int = 0,
)

/** 搜索联想的标签分组（`{tag, ids}`）。 */
data class SuggestTagGroup(val tag: String, val ids: List<String> = emptyList())

/** 系列页条目（Task 5.3）：插画/漫画与小说统一结构。 */
data class SeriesWork(
    val workId: String = "",
    val order: Int = 0,
    val title: String = "",
    val coverUrl: String = "",
    val kind: String = "illust",
    val r18: Boolean = false,
    val author: String = "",
    val authorId: String = "",
    val pageCount: Int = 0,
    val wordCount: Int = 0,
    val readingTime: Int = 0,
)

/** 系列页数据（Task 5.3）：元信息 + 作品列表（小说支持 lastOrder 翻页）。 */
data class SeriesData(
    val kind: String = "illust",
    val seriesId: String = "",
    val title: String = "",
    val description: String = "",
    val coverUrl: String = "",
    val authorId: String = "",
    val authorName: String = "",
    val authorImage: String = "",
    val total: Int = 0,
    val works: List<SeriesWork> = emptyList(),
    val hasMore: Boolean = false,
    val lastOrder: Int = 0,
)

data class SuggestTagGroups(
    val illust: List<SuggestTagGroup> = emptyList(),
    val novel: List<SuggestTagGroup> = emptyList(),
)

data class PixivSuggestData(
    val popularTags: SuggestTagGroups = SuggestTagGroups(),
    val recommendTags: SuggestTagGroups = SuggestTagGroups(),
    val recommendByTags: SuggestTagGroups = SuggestTagGroups(),
    val recommendedIds: List<String> = emptyList(),
    val recommendedItems: List<AlbumItem> = emptyList(),
    val favoriteTags: List<String> = emptyList(),
    val tagTranslation: Map<String, Any> = emptyMap(),
    val thumbnails: List<AlbumItem> = emptyList(),
)

data class PixivSearchTopData(
    val illust: WorkBlock = WorkBlock(),
    val manga: WorkBlock = WorkBlock(),
    val novel: WorkBlock = WorkBlock(),
    val popularRecent: List<AlbumItem> = emptyList(),
    val popularPermanent: List<AlbumItem> = emptyList(),
    val relatedTags: List<String> = emptyList(),
    val tagTranslation: Map<String, Any> = emptyMap(),
)

data class Pixipedia(
    val abstract: String = "",
    val image: String = "",
    val id: String = "",
    val yomigana: String = "",
    val parentTag: String = "",
    val siblingsTags: List<String> = emptyList(),
    val childrenTags: List<String> = emptyList(),
    val tag: String = "",
)

data class TagBreadcrumbs(
    val successor: List<TagRef> = emptyList(),
    val current: List<TagRef> = emptyList(),
)

data class PixivSearchTagsData(
    val tag: String = "",
    val word: String = "",
    val pixpedia: Pixipedia? = null,
    val breadcrumbs: TagBreadcrumbs = TagBreadcrumbs(),
    val favoriteTags: List<String> = emptyList(),
    val tagTranslation: Map<String, Any> = emptyMap(),
)

/** 用户（画师）搜索卡片（第二轮反馈第三批 #13）：头像、昵称、关注状态、代表作缩略图。 */
data class PixivUserCard(
    val userId: String = "",
    val name: String = "",
    val avatarUrl: String = "",
    val followed: Boolean = false,
    val works: List<AlbumItem> = emptyList(),
)

data class PixivUserSearchData(
    val users: List<PixivUserCard> = emptyList(),
    val page: Int = 1,
    val hasMore: Boolean = false,
)

data class PixivHomeIllustData(
    val rankingDate: String = "",
    val rankingDateRangeText: String = "",
    val ranking: List<AlbumItem> = emptyList(),
    val rankingTotal: Int = 0,
    val recommend: List<AlbumItem> = emptyList(),
    val popularTags: List<String> = emptyList(),
    val recommendTags: List<String> = emptyList(),
    /** Task 5.1：登录态个性化流是否生效；[identity] 为数据所属身份（空串=匿名，登录用户=用户 ID）。 */
    val personalized: Boolean = false,
    val identity: String = "",
)

data class HomeTagGroup(
    val tag: String,
    val ids: List<String> = emptyList(),
    val items: List<AlbumItem> = emptyList(),
)

data class GenreTag(
    val primary: String = "",
    val secondary: String = "",
    val word: String = "",
    val categoryClass: String = "",
)

data class EditorRecommend(
    val work: AlbumItem? = null,
    val illustId: String = "",
    val comment: String = "",
)

data class PixivHomeMangaData(
    val rankingDate: String = "",
    val ranking: List<AlbumItem> = emptyList(),
    val tags: List<HomeTagGroup> = emptyList(),
    val genreTags: List<GenreTag> = emptyList(),
    val editorRecommend: List<EditorRecommend> = emptyList(),
    val recommend: List<AlbumItem> = emptyList(),
    val follow: List<AlbumItem> = emptyList(),
    val mypixiv: List<AlbumItem> = emptyList(),
)

data class NovelTagCount(val tag: String, val translatedName: String = "", val novelCount: Int = 0)

data class NovelEditorRecommend(
    val work: AlbumItem? = null,
    val novelId: String = "",
    val comment: String = "",
)

data class PixivHomeNovelData(
    val rankingDate: String = "",
    val ranking: List<AlbumItem> = emptyList(),
    val recommendIds: List<String> = emptyList(),
    val recommend: List<AlbumItem> = emptyList(),
    val newNovels: List<AlbumItem> = emptyList(),
    val tagList: List<NovelTagCount> = emptyList(),
    val editorRecommend: List<NovelEditorRecommend> = emptyList(),
    val genderRanking: Map<String, Any> = emptyMap(),
    val popularSeriesIds: List<String> = emptyList(),
    val tags: List<HomeTagGroup> = emptyList(),
    val dateRangeStart: String = "",
    val dateRangeEnd: String = "",
)

data class ArtistWorksPageData(
    val items: List<AlbumItem> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 48,
    val hasMore: Boolean = false,
    val tag: String = "",
    val category: String = "illustmanga",
    val source: String = "pixiv",
)

data class PixivArtistTag(
    val tag: String,
    val translated: String = "",
    val yomigana: String = "",
    val count: Int = 0,
)

/** 服务端书签标签（Task 3.7）。 */
data class PixivBookmarkTag(
    val tag: String,
    val count: Int = 0,
)

/** 官方「しおり」书签条目（2026-12-28 实测校准：`/novel/marker_all.php`）。 */
data class PixivNovelMarker(
    val novelId: String = "",
    val title: String = "",
    val seriesTitle: String = "",
    val seriesId: String = "",
    val coverUrl: String = "",
    val charCount: Int = 0,
    val authorId: String = "",
    val markerId: String = "",
    val tt: String = "",
)

/** 服务端书签一页（Task 3.7；与 ArtistWorksPageData 同构的 offset 分页）。 */
data class PixivBookmarkPageData(
    val items: List<AlbumItem> = emptyList(),
    val total: Int = 0,
    val offset: Int = 0,
    val limit: Int = 24,
    val hasMore: Boolean = false,
    val tag: String = "",
    val order: String = "latest",
    val bm: String = "",
)

data class PixivArtistLatestData(
    val illusts: List<AlbumItem> = emptyList(),
    val novels: List<AlbumItem> = emptyList(),
)

data class PixivArtistProfileTopData(
    val illusts: List<AlbumItem> = emptyList(),
    val manga: List<AlbumItem> = emptyList(),
    val novels: List<AlbumItem> = emptyList(),
)

data class PixivArtistAllIdsData(
    val illustIds: List<String> = emptyList(),
    val mangaIds: List<String> = emptyList(),
    val novelIds: List<String> = emptyList(),
    val bookmarkPublic: Int = 0,
    val bookmarkPrivate: Int = 0,
)

data class PixivRecommendData(
    val kind: String = "",
    val items: List<AlbumItem> = emptyList(),
    val nextIds: List<String> = emptyList(),
    val details: Map<String, Any> = emptyMap(),
    val source: String = "pixiv",
)

/** Pixiv 书签写操作结果（Task 3.11；`bookmarkId` 为删除书签时所需的服务端书签 ID，待真机校准）。 */
data class PixivBookmarkWriteResult(
    val kind: String = "",
    val id: String = "",
    val bookmarked: Boolean = false,
    val bookmarkId: String = "",
)

/** Pixiv 点赞写操作结果（Task 3.11；官方前端单向：已点赞后不可取消）。 */
data class PixivLikeResult(
    val kind: String = "",
    val id: String = "",
    val liked: Boolean = true,
    val likeCount: Int = 0,
)

/** Pixiv 关注写操作结果（Task 3.11）。 */
data class PixivFollowResult(
    val userId: String = "",
    val followed: Boolean = false,
)

/** Pixiv 评论一条（Task 3.14；只读，字段口径以 2026-12-27 官方 JS + 匿名实测为准，待真机校准）。 */
data class PixivCommentItem(
    val id: String = "",
    val userId: String = "",
    val userName: String = "",
    val pixivId: String = "",
    val isDeletedUser: Boolean = false,
    val image: String = "",
    val comment: String = "",
    val stampId: String = "",
    val stampLink: String = "",
    val commentDate: String = "",
    val commentParentId: String = "",
    val commentUserId: String = "",
    val rootId: String = "",
    val replyToUserId: String = "",
    val replyToUserName: String = "",
    val editable: Boolean = false,
    val hasReplies: Boolean = false,
    val sensitive: Boolean = false,
)

/** 根评论一页（Task 3.14；[offset] 为下一次请求用的 offset = 本次 offset + 原始条数）。 */
data class PixivCommentsPageData(
    val kind: String = "illust",
    val id: String = "",
    val items: List<PixivCommentItem> = emptyList(),
    val hasNext: Boolean = false,
    val offset: Int = 0,
    val limit: Int = 5,
)

/** 评论回复一页（Task 3.14；[page] 从 1 起）。 */
data class PixivCommentRepliesData(
    val kind: String = "illust",
    val commentId: String = "",
    val items: List<PixivCommentItem> = emptyList(),
    val hasNext: Boolean = false,
    val page: Int = 1,
)

data class NovelTextBlock(
    val type: String = "",
    val text: String = "",
    val id: String = "",
    val source: String = "",
    val illustId: String = "",
    val url: String = "",
)

data class NovelDetailData(
    val source: String = "pixiv",
    val id: String,
    val title: String,
    val author: String,
    val authorId: String = "",
    val authorUrl: String = "",
    val url: String = "",
    val content: String = "",
    val blocks: List<NovelTextBlock> = emptyList(),
    val embeddedImages: Map<String, Any> = emptyMap(),
    val wordCount: Int = 0,
    val characterCount: Int = 0,
    val textCount: Int = 0,
    val readingTime: Int = 0,
    val pages: Int = 0,
    val coverUrl: String = "",
    val description: String = "",
    val tags: List<String> = emptyList(),
    val tagsDetail: List<TagRef> = emptyList(),
    val isR18: Boolean = false,
    val isLoginOnly: Boolean = false,
    val createdAt: String = "",
    val kind: String = MediaKind.NOVEL,
    val mediaType: String = "text",
    val extra: Map<String, Any> = emptyMap(),
)

/** 阅读会话的来源/媒体信息（动图状态机判定用）。 */
data class ReaderSourceInfo(
    val source: String = "jm",
    val mediaType: String = "images",
    val kind: String = "images",
    val illustType: Int? = null,
    val isAnimated: Boolean = false,
)

/** 动图（ugoira）元信息：首次打开会解压帧缓存。 */
data class UgoiraFrameMeta(val file: String = "", val delay: Int = 0)

data class UgoiraMetaData(
    val id: String,
    val title: String = "",
    val mimeType: String = "image/jpeg",
    val width: Int = 0,
    val height: Int = 0,
    val frames: List<UgoiraFrameMeta> = emptyList(),
    val frameCount: Int = 0,
    val source: String = "pixiv",
)

/** 动图某一帧（已解码字节 + 该帧延迟毫秒）。用普通类而非 data class（ByteArray equals 为引用比较）。 */
class UgoiraFrameData(
    val index: Int,
    val file: String,
    val delay: Int,
    val mimeType: String,
    val frameCount: Int,
    val data: ByteArray,
)

/**
 * UI ↔ Python 的数据入口（第 4 步）。
 *
 * 与 [PythonBridge] 的分工：`PythonBridge` 只管「怎么调」，这里管「调完怎么用」——
 * 统一切到 IO 线程、统一解析出数据类。UI 层因此完全不碰 JSONObject。
 */
object ApiBridge {

    /** 读配置；失败时返回空对象（调用方按默认值处理）。 */
    suspend fun loadConfig(): JSONObject = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("load_config")
        if (result.optBoolean("ok")) NetConfig.refreshFromResponse(result)
        result
    }

    /**
     * Python 启动结果（等价于 [PythonBridge.ensureReady] 的返回值）。
     *
     * 里面带热更补丁的加载状态（`hotfix_status` / `hotfix_error` / `hotfix_fail_count`），
     * 外壳层据此在加载失败时立刻弹模态弹窗。
     */
    suspend fun startupInfo(): JSONObject = withContext(Dispatchers.IO) {
        PythonBridge.ensureReady()
    }

    /** 检查并安装热更补丁（清单拉取 / 下载 / 校验 / 安装都在 Python 侧）；失败静默。 */
    suspend fun hotfixCheck(): JSONObject = withContext(Dispatchers.IO) {
        PythonBridge.call("hotfix_check")
    }

    /** 当前资源版本（无补丁时为基线 1），供设置页「关于」展示。 */
    suspend fun hotfixResVersion(): ApiResult<Int> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("hotfix_res_version")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.optInt("res_version", 1))
    }

    /** 把局部配置深度合并进 conf.yml。 */
    suspend fun updateConfig(patch: JSONObject): JSONObject = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("update_config", patch.toString())
        if (result.optBoolean("ok")) NetConfig.refreshFromResponse(result)
        result
    }

    /**
     * 把当前配置导出成 YAML 文本。
     *
     * 安卓端拿到的是 SAF 的 `content://` URI（Python 打不开），所以文件读写在 Kotlin 侧做，
     * Python 只负责产出 / 消费文本。
     */
    suspend fun exportConfigText(): ApiResult<String> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("export_config_text")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.optString("text"))
    }

    /** 从 YAML 文本导入配置（覆盖 conf.yml；不动登录态与下载队列）。 */
    suspend fun importConfigText(text: String): ApiResult<Unit> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("import_config_text", text)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        NetConfig.refreshFromResponse(result)
        ApiResult.Ok(Unit)
    }

    /** 清掉 Python 侧运行期内存缓存（检索页缓存 + 详情预览图字节）。 */
    suspend fun clearCache(): ApiResult<Unit> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("clear_cache")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(Unit)
    }

    /** 启动时的自动签到（设置了 auto_login 且已登录才做）；回是否真的签到成功。 */
    suspend fun autoCheckin(): ApiResult<Boolean> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("auto_checkin")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.optBoolean("signed"))
    }

    /**
     * 探索页检索：按「源每页条数 / 界面每页 18 条」取一页。
     *
     * @param mode      搜索方式（禁漫 all / work / author / tag / actor；Pixiv all / tag / title / tag_full）
     * @param sort      排序（禁漫 latest / views / pictures / likes；Pixiv latest / popular）
     * @param time      时间筛选（today / week / month / all）
     * @param source    内容源，缺省 `jm`
     * @param dateStart 日期范围起（Pixiv，可选，YYYY-MM-DD）
     * @param dateEnd   日期范围止（Pixiv，可选，YYYY-MM-DD）
     */
    suspend fun exploreSearch(
        mode: String,
        keyword: String,
        uiPage: Int,
        sort: String,
        time: String,
        source: String = "jm",
        dateStart: String = "",
        dateEnd: String = "",
    ): ApiResult<ExplorePageData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call(
            "explore_search", mode, keyword, uiPage, sort, time, source, dateStart, dateEnd
        )
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr(source)
        }
        ApiResult.Ok(result.toExplorePageData(uiPage, source))
    }

    /** 下载页「搜索 ID」：按 ID 取本子详情（名称 / 页数 / 章节数 / 标签 / 链接 / 封面 URL）。 */
    suspend fun albumSearch(
        albumId: String,
        source: String = "jm",
    ): ApiResult<AlbumSearchData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("album_search", albumId, source)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr(source)
        }
        ApiResult.Ok(result.toAlbumSearchData(source))
    }

    /** 本子详情（详情页）：标题 / 作者 / 标签 / 点赞 / 观看 / 页数 / 章节数 / 收藏状态 / 链接。 */
    suspend fun albumDetail(
        albumId: String,
        source: String = "jm",
    ): ApiResult<AlbumDetail> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("album_detail", albumId, source)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr(source)
        }
        ApiResult.Ok(result.toAlbumDetailData(source))
    }

    /**
     * 并发取本子各章的**真实标题**（`{章节ID: 标题}`）。
     *
     * 站点对本子的章节列表常常只给序号（真正的章节名要逐章查一次章节详情才有），
     * 详情页因此先显示「#序号」。进入详情页时后台调一次，把标题补上并缓存 ——
     * 之后选章弹窗与下载时都能显示章节名，不再是光秃秃的序号。
     */
    suspend fun albumChapterTitles(albumId: String): ApiResult<Map<String, String>> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("album_chapter_titles", albumId)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            val json = result.optJSONObject("titles") ?: return@withContext ApiResult.Ok(emptyMap())
            val out = HashMap<String, String>(json.length())
            json.keys().forEach { key -> out[key] = json.optString(key) }
            ApiResult.Ok(out)
        }

    /**
     * 取本子第一话的前几页预览：先拿每页尺寸（字节已缓存在 Python 内存里），
     * 再用 [albumPreviewPage] 逐页取字节，避免一次调用传几 MB。
     */
    suspend fun albumPreview(
        albumId: String,
        source: String = "jm",
    ): ApiResult<List<PreviewPageMeta>> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("album_preview", albumId, source)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr(source)
            }
            val array: JSONArray? = result.optJSONArray("pages")
            val pages = ArrayList<PreviewPageMeta>(array?.length() ?: 0)
            if (array != null) {
                for (index in 0 until array.length()) {
                    val row = array.optJSONObject(index) ?: continue
                    pages.add(
                        PreviewPageMeta(
                            width = row.optInt("width"),
                            height = row.optInt("height"),
                        )
                    )
                }
            }
            ApiResult.Ok(pages)
        }

    /** 取第 index 页预览图的字节（Python 侧回传 base64，这里解成图片字节）。 */
    suspend fun albumPreviewPage(
        albumId: String,
        index: Int,
        source: String = "jm",
        r18: Boolean = false,
    ): ApiResult<PreviewImage> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("album_preview_page", albumId, index, source, r18)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr(source)
            }
            val data = try {
                Base64.decode(result.optString("data"), Base64.DEFAULT)
            } catch (_: Throwable) {
                return@withContext ApiResult.Err("预览图片解码失败")
            }
            ApiResult.Ok(
                PreviewImage(
                    data = data,
                    width = result.optInt("width"),
                    height = result.optInt("height"),
                )
            )
        }

    /** 当前登录账号的收藏夹列表（不含「全部」，那一项由界面补）。 */
    suspend fun favoriteFolders(): ApiResult<List<FavoriteFolder>> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("favorite_folders")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        val array: JSONArray? = result.optJSONArray("folders")
        val folders = ArrayList<FavoriteFolder>(array?.length() ?: 0)
        if (array != null) {
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                folders.add(FavoriteFolder(row.optString("id"), row.optString("name")))
            }
        }
        ApiResult.Ok(folders)
    }

    /** 把本子加入收藏夹；`folderId` 传 "0" 表示默认收藏夹。 */
    suspend fun favoriteAdd(albumId: String, folderId: String): ApiResult<Unit> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("favorite_add", albumId, folderId)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(Unit)
        }

    /** 取消收藏本子。 */
    suspend fun favoriteRemove(albumId: String): ApiResult<Unit> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("favorite_remove", albumId)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(Unit)
    }

    /**
     * 任务页快照：按关键词 / 状态过滤并排序后的任务列表 + 计数 + 队列暂停态。
     *
     * 过滤与排序都在 Python 侧做（复用 `core.task_queue` 的纯函数），避免两端各写一套。
     */
    suspend fun queueSnapshot(
        keyword: String,
        status: String,
        sortKey: String,
        desc: Boolean,
        source: String = "all",
    ): ApiResult<QueueSnapshot> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("queue_snapshot", keyword, status, sortKey, desc, source)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        val array: JSONArray? = result.optJSONArray("tasks")
        val tasks = ArrayList<TaskItem>(array?.length() ?: 0)
        if (array != null) {
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                tasks.add(
                    TaskItem(
                        id = row.optString("id"),
                        seq = row.optInt("seq"),
                        albumId = row.optString("album_id"),
                        name = row.optString("name"),
                        chapter = row.optString("chapter"),
                        mode = row.optString("mode", DownloadMode.SEPARATE),
                        status = row.optString("status", TaskStatus.WAITING),
                        pagesDone = row.optInt("pages_done"),
                        pagesTotal = row.optInt("pages_total"),
                        progress = if (row.isNull("progress")) null else row.optDouble("progress").toFloat(),
                        byteRate = row.optDouble("byte_rate", 0.0),
                        bytesDone = row.optLong("bytes_done", 0L),
                        eta = if (row.isNull("eta")) null else row.optDouble("eta"),
                        error = row.optString("error"),
                        pdfCount = row.optInt("pdf_count"),
                        inflight = row.optBoolean("inflight"),
                        outputDir = row.optString("output_dir"),
                        source = row.optString("source").ifEmpty { "jm" },
                        illustType = if (row.isNull("illust_type")) null else row.optInt("illust_type"),
                    )
                )
            }
        }
        val stats = result.optJSONObject("stats")
        ApiResult.Ok(
            QueueSnapshot(
                tasks = tasks,
                stats = QueueStats(
                    waiting = stats?.optInt("waiting") ?: 0,
                    running = stats?.optInt("running") ?: 0,
                    paused = stats?.optInt("paused") ?: 0,
                    done = stats?.optInt("done") ?: 0,
                    failed = stats?.optInt("failed") ?: 0,
                    canceled = stats?.optInt("canceled") ?: 0,
                    total = stats?.optInt("total") ?: 0,
                ),
                paused = result.optBoolean("paused"),
                shown = result.optInt("shown"),
                total = result.optInt("total"),
            )
        )
    }

    /**
     * 把一批下载任务加入队列。
     *
     * [DownloadJob.mode] 为 `"separate"` 时按章节各建一条任务（[DownloadJob.photoIds] 空表示
     * 整本都下）；为 `"merge"` 时整本只建一条任务。是否生成 PDF 由 Python 侧按入队时的
     * `conf.yml` 快照决定（界面在入队前已把下载页的开关落盘）。
     */
    suspend fun queueEnqueue(jobs: List<DownloadJob>): ApiResult<EnqueueResult> =
        withContext(Dispatchers.IO) {
            val payload = JSONArray().apply {
                jobs.forEach { job ->
                    put(
                        JSONObject()
                            .put("album_id", job.albumId)
                            .put("source", job.source)
                            .put("mode", job.mode)
                            .put("photo_ids", JSONArray().apply { job.photoIds.forEach { put(it) } })
                    )
                }
            }
            val result = PythonBridge.call("queue_enqueue", payload.toString())
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(
                EnqueueResult(
                    added = result.optJSONArray("added").toStringList(),
                    duplicated = result.optJSONArray("duplicated").toStringList(),
                )
            )
        }

    /**
     * 队列操作。
     *
     * @param action pause / resume / retry / cancel / remove / pause_all / resume_all / clear_finished
     * @param taskId 单条任务操作时的任务 id（`t-0001`），队列级操作留空
     */
    suspend fun queueControl(action: String, taskId: String = ""): ApiResult<QueueControlResult> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("queue_control", action, taskId)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(
                QueueControlResult(
                    applied = result.optBoolean("applied"),
                    removed = result.optInt("removed"),
                    count = result.optInt("count"),
                )
            )
        }

    /**
     * 批量队列操作（任务中心的多选）。
     *
     * @param action pause / resume / cancel
     * @param ids    多选的任务 id 列表
     */
    suspend fun queueBatch(action: String, ids: List<String>): ApiResult<QueueBatchResult> =
        withContext(Dispatchers.IO) {
            val payload = JSONArray().apply { ids.forEach { put(it) } }
            val result = PythonBridge.call("queue_batch", action, payload.toString())
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(QueueBatchResult(count = result.optInt("count")))
        }

    /** 用系统默认方式打开文件 / 文件夹。 */
    suspend fun openPath(path: String): ApiResult<Unit> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("open_path", path)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(Unit)
    }

    // ---------------------------------------------------------------- 资源管理器

    /**
     * 扫描下载目录（或其中的子目录）并按「搜索方式 + 关键词 + 排序」返回条目。
     *
     * [subdir] 用于「进入总文件夹」后查看里面的章节产物（只接受下载目录内部的路径）。
     * 需要元数据时（按作者 / 标签 / 本子 ID / 全部搜索，或按页数排序）Python 会在
     * 同一次调用里读完，所以这里可能稍慢，界面应显示「正在读取元数据…」。
     */
    suspend fun libraryList(
        keyword: String,
        mode: String,
        sortKey: String,
        desc: Boolean,
        subdir: String = "",
    ): ApiResult<LibraryListData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("library_list", keyword, mode, sortKey, desc, subdir)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        val entries = ArrayList<LibraryEntry>()
        val array = result.optJSONArray("entries")
        if (array != null) {
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                entries.add(
                    LibraryEntry(
                        name = row.optString("name"),
                        pdf = row.optString("pdf"),
                        folder = row.optString("folder"),
                        isBundle = row.optBoolean("bundle"),
                        hasPdf = row.optBoolean("has_pdf"),
                        hasFolder = row.optBoolean("has_folder"),
                        size = row.optLong("size"),
                        source = row.optString("source").ifEmpty { "jm" },
                        r18 = row.optBoolean("r18", false),
                    )
                )
            }
        }
        ApiResult.Ok(
            LibraryListData(
                dir = result.optString("dir"),
                entries = entries,
                total = result.optInt("total"),
                shown = result.optInt("shown"),
                needsMetadata = result.optBoolean("needs_metadata"),
            )
        )
    }

    /** 读一个 PDF 的漫画元数据；文件没有元数据时回 `Ok(null)`。 */
    suspend fun libraryPdfMeta(pdfPath: String): ApiResult<PdfMeta?> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("library_pdf_meta", pdfPath)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        if (result.isNull("meta")) return@withContext ApiResult.Ok(null)
        val meta = result.optJSONObject("meta")
            ?: return@withContext ApiResult.Ok(null)
        ApiResult.Ok(
            PdfMeta(
                title = meta.optString("title"),
                albumId = meta.optString("album_id"),
                author = meta.optString("author"),
                tags = meta.optString("tags"),
                pages = meta.optString("pages"),
                chapter = meta.optString("chapter"),
                source = meta.optString("source").ifEmpty { "jm" },
                idKey = meta.optString("id_key"),
                kind = meta.optString("kind"),
            )
        )
    }

    /** 把选中的文件 / 文件夹**直接删除**（v2.6.2 起没有回收站）；返回实际处理的数量。 */
    suspend fun libraryDelete(paths: List<String>): ApiResult<Int> = withContext(Dispatchers.IO) {
        val payload = JSONArray().apply { paths.forEach { put(it) } }
        val result = PythonBridge.call("library_delete", payload.toString())
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.optInt("count"))
    }

    /**
     * 导入外部 PDF：把 [tempPath]（Kotlin 侧已写好的临时文件）复制进下载目录，
     * 分配一个新的八位本子 ID 并写进 PDF 元数据。
     */
    suspend fun importPdf(tempPath: String, displayName: String): ApiResult<ImportedPdf> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("import_pdf", tempPath, displayName)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(
                ImportedPdf(
                    name = result.optString("name"),
                    path = result.optString("path"),
                    albumId = result.optString("album_id"),
                )
            )
        }

    // ---------------------------------------------------------------- 阅读器

    /**
     * 打开本地 PDF / 图片文件夹的浏览会话。
     *
     * 回 `Ok(null)` 表示「文件夹里没有图片」（界面提示用），其余失败走 `Err`。
     */
    suspend fun readerOpenLocal(path: String): ApiResult<ReaderSource?> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("reader_open_local", path)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            if (result.optBoolean("empty_folder")) return@withContext ApiResult.Ok(null)
            ApiResult.Ok(result.toReaderSource())
        }

    /** 打开在线作品的浏览会话（详情要联网取，可能稍慢）。`source` 缺省 `jm`。 */
    suspend fun readerOpenOnline(
        albumId: String,
        source: String = "jm",
    ): ApiResult<ReaderSource> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("reader_open_online", albumId, source)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr(source)
            }
            ApiResult.Ok(result.toReaderSource())
        }

    /** 取第 index 页（0 起）的图片字节与尺寸。 */
    suspend fun readerPage(handle: String, index: Int): ApiResult<ReaderImage> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("reader_page", handle, index)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            val data = try {
                Base64.decode(result.optString("data"), Base64.DEFAULT)
            } catch (_: Throwable) {
                return@withContext ApiResult.Err("页面图片解码失败")
            }
            ApiResult.Ok(
                ReaderImage(
                    data = data,
                    width = result.optInt("width"),
                    height = result.optInt("height"),
                    name = result.optString("name"),
                )
            )
        }

    /** 结束浏览会话（离开阅读器时调用，释放 Python 侧的缓存与句柄）。 */
    suspend fun readerClose(handle: String): ApiResult<Unit> = withContext(Dispatchers.IO) {
        readerChaptersCache.remove(handle)
        val result = PythonBridge.call("reader_close", handle)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(Unit)
    }

    /**
     * 章节列表缓存（按阅读会话句柄）。
     *
     * 在线本子的章节列表要逐章联网取一次页数（较慢），而「下载本子」与底栏「章节」两个
     * 弹窗都要它。打开阅读器后先预热一次、结果缓存下来，两个弹窗就都能立刻出内容，
     * 不会各自再等一次联网。会话结束时（[readerClose]）清掉，避免句柄泄漏。
     */
    private val readerChaptersCache = HashMap<String, List<ChapterItem>>()

    /**
     * 预热章节列表（打开阅读器时后台调一次）。
     *
     * 纯背景动作：失败静默（用户真打开弹窗时再报错），也不阻塞阅读。
     */
    suspend fun readerChaptersPrefetch(handle: String) {
        if (handle.isEmpty()) return
        readerChapters(handle)
    }

    // ---- 加载源（禁漫 API 域名节点）----

    /** 当前加载源快照：只读，不联网。 */
    suspend fun sourceState(): ApiResult<SourceState> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("source_state")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.toSourceState())
    }

    /** 测一次所有候选源并按延迟排序（单源最多 3 秒），延迟最低的成为当前节点。 */
    suspend fun sourceRefresh(): ApiResult<SourceState> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("source_refresh")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.toSourceState())
    }

    /** 按节点序号切换加载源（只影响之后的新请求）。 */
    suspend fun sourceSelect(index: Int): ApiResult<SourceState> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("source_select", index)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.toSourceState())
    }

    /** 阅读器标题点击后的资料弹窗（在线本子 / 本地 PDF / 图片文件夹统一成同一组字段）。 */
    suspend fun readerMeta(handle: String): ApiResult<PdfMeta?> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("reader_meta", handle)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        val meta = result.optJSONObject("meta")
            ?: return@withContext ApiResult.Ok(null)
        ApiResult.Ok(
            PdfMeta(
                title = meta.optString("title"),
                albumId = meta.optString("album_id"),
                author = meta.optString("author"),
                tags = meta.optString("tags"),
                pages = meta.optString("pages"),
                chapter = meta.optString("chapter"),
                source = meta.optString("source").ifEmpty { "jm" },
                idKey = meta.optString("id_key"),
                kind = meta.optString("kind"),
            )
        )
    }

    /**
     * 章节列表（在线多章本子；本地单章文件回空列表）。首次调用要联网逐章取页数，
     * 结果按会话句柄缓存，弹窗第二次打开（或已预热过）时直接命中。
     */
    suspend fun readerChapters(handle: String): ApiResult<List<ChapterItem>> =
        withContext(Dispatchers.IO) {
            readerChaptersCache[handle]?.let { return@withContext ApiResult.Ok(it) }
            val result = PythonBridge.call("reader_chapters", handle)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            val array = result.optJSONArray("chapters")
            val items = ArrayList<ChapterItem>(array?.length() ?: 0)
            if (array != null) {
                for (index in 0 until array.length()) {
                    val row = array.optJSONObject(index) ?: continue
                    items.add(
                        ChapterItem(
                            title = row.optString("title"),
                            start = row.optInt("start"),
                            pages = row.optInt("pages"),
                            photoId = row.optString("photo_id"),
                            index = row.optInt("index"),
                        )
                    )
                }
            }
            if (handle.isNotEmpty()) readerChaptersCache[handle] = items
            ApiResult.Ok(items)
        }

    // ---------------------------------------------------------------- 书签

    /** 读取当前本子的全部书签（每次打开书签页都以磁盘文件为准）。 */
    suspend fun bookmarkLoad(handle: String): ApiResult<List<BookmarkItem>> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("bookmark_load", handle)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(result.optJSONArray("items").toBookmarks())
        }

    /** 新增一条书签（page 为 0 起的页号）。 */
    suspend fun bookmarkAdd(handle: String, page: Int, note: String): ApiResult<Unit> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("bookmark_add", handle, page.toString(), note)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(Unit)
        }

    /** 修改一条书签的备注（更新时间一并刷新）。 */
    suspend fun bookmarkUpdate(handle: String, id: String, note: String): ApiResult<Unit> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("bookmark_update", handle, id, note)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(Unit)
        }

    /** 删除一条书签。 */
    suspend fun bookmarkDelete(handle: String, id: String): ApiResult<Unit> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("bookmark_delete", handle, id)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(Unit)
        }

    // ---------------------------------------------------------------- 账号

    /** 账号页初始状态：是否已登录 + 账号资料 + 已保存账号的用户名列表。 */
    suspend fun accountState(): ApiResult<AccountStateData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("account_state")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(
            AccountStateData(
                loggedIn = result.optBoolean("logged_in"),
                profile = result.optJSONObject("profile")?.toAccountProfile(),
                accounts = result.optJSONArray("accounts").toStringList(),
            )
        )
    }

    /** 登录并加密保存账号（用全新会话，避免与上一个账号串号）。 */
    suspend fun accountLogin(username: String, password: String): ApiResult<AccountProfile> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("account_login", username, password)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(
                result.optJSONObject("profile")?.toAccountProfile() ?: AccountProfile(
                    username = username, nickname = username, uid = "", avatarUrl = "",
                    level = null, levelName = "", exp = null, nextLevelExp = null,
                    expPercent = null, favorites = null, favoritesMax = null, coin = null,
                )
            )
        }

    /** 用已保存的凭据登录指定账号（切换账号）。 */
    suspend fun accountSwitch(username: String): ApiResult<AccountProfile> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("account_switch", username)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(
            result.optJSONObject("profile")?.toAccountProfile() ?: AccountProfile(
                username = username, nickname = username, uid = "", avatarUrl = "",
                level = null, levelName = "", exp = null, nextLevelExp = null,
                expPercent = null, favorites = null, favoritesMax = null, coin = null,
            )
        )
    }

    /** 清除指定的已保存账号。 */
    suspend fun accountRemove(username: String): ApiResult<AccountRemoveResult> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("account_remove", username)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(
                AccountRemoveResult(
                    removed = result.optBoolean("removed"),
                    wasCurrent = result.optBoolean("was_current"),
                )
            )
        }

    /** 退出当前账号（其它已保存账号保留）。 */
    suspend fun accountLogout(): ApiResult<Unit> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("account_logout")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(Unit)
    }

    /** 清除全部登录。 */
    suspend fun accountClearAll(): ApiResult<Unit> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("account_clear_all")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(Unit)
    }

    /** 重新登录一次以刷新账号状态（等级 / 经验 / 收藏数 / J 币）。 */
    suspend fun accountRefreshProfile(): ApiResult<AccountProfile> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("account_refresh_profile")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(
            result.optJSONObject("profile")?.toAccountProfile() ?: AccountProfile(
                username = "", nickname = "", uid = "", avatarUrl = "",
                level = null, levelName = "", exp = null, nextLevelExp = null,
                expPercent = null, favorites = null, favoritesMax = null, coin = null,
            )
        )
    }

    /** 执行每日签到。 */
    suspend fun accountCheckin(): ApiResult<CheckinResult> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("account_checkin")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        val data = result.optJSONObject("result")
        ApiResult.Ok(
            CheckinResult(
                code = data?.optInt("code") ?: 0,
                coin = data?.optIntOrNull("coin"),
                exp = data?.optIntOrNull("exp"),
                msg = data?.optString("msg") ?: "",
                monthDays = data?.optInt("month_days") ?: 0,
                streak = data?.optInt("streak") ?: 0,
                event = data?.optString("event") ?: "",
            )
        )
    }

    // ---------------------------------------------------------------- 收藏

    /** 账号页收藏预览：「全部」收藏夹最前面的若干本（`limit<=0` 用 Python 侧默认值）。 */
    suspend fun favoritePreview(limit: Int = 0): ApiResult<List<AlbumItem>> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("favorite_preview", limit)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(result.optJSONArray("items").toAlbumItems())
        }

    /** 收藏列表页一页（含该账号的全部收藏夹与总数）。 */
    suspend fun favoritePage(page: Int, folderId: String): ApiResult<FavoritePageData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("favorite_page", page, folderId)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            val folders = ArrayList<FavoriteFolder>()
            val folderArray = result.optJSONArray("folders")
            if (folderArray != null) {
                for (index in 0 until folderArray.length()) {
                    val row = folderArray.optJSONObject(index) ?: continue
                    folders.add(FavoriteFolder(row.optString("id"), row.optString("name")))
                }
            }
            ApiResult.Ok(
                FavoritePageData(
                    items = result.optJSONArray("items").toAlbumItems(),
                    folders = folders,
                    total = result.optInt("total"),
                    page = result.optInt("page", page),
                    pageSize = result.optInt("page_size", 20),
                )
            )
        }

    // ---------------------------------------------------------------- 榜单

    /**
     * 榜单一页，与检索同构。
     *
     * @param kind    day / week / month（Pixiv 另支持 rookie / original）
     * @param source  内容源，缺省 `jm`
     * @param content 榜单类别（Pixiv：illust / manga / novel；禁漫忽略）
     * @param date    往期日期（Pixiv，可选，YYYYMMDD）
     */
    suspend fun ranking(
        kind: String,
        uiPage: Int,
        source: String = "jm",
        content: String = "illust",
        date: String = "",
    ): ApiResult<ExplorePageData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("ranking", kind, uiPage, source, content, date)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr(source)
            }
            ApiResult.Ok(result.toExplorePageData(uiPage, source))
        }

    // ------------------------------------------------------- 点赞 / 评论

    /** 点赞 / 取消点赞（Toggle）；返回服务端最终状态。 */
    suspend fun albumLike(albumId: String): ApiResult<LikeResult> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("album_like", albumId)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(
            LikeResult(
                liked = result.optBoolean("liked"),
                likes = result.optString("likes"),
                accepted = result.optBoolean("accepted"),
                msg = result.optString("msg"),
            )
        )
    }

    /** 本子评论一页（只读）。 */
    suspend fun albumComments(albumId: String, page: Int): ApiResult<CommentPageData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("album_comments", albumId, page)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(
                CommentPageData(
                    items = result.optJSONArray("items").toComments(),
                    total = result.optInt("total"),
                    commentCount = result.optInt("comment_count"),
                    page = result.optInt("page", page),
                )
            )
        }

    /** 发表评论（需登录）；失败时 `msg` 为服务端原文提示。 */
    suspend fun albumCommentPost(
        albumId: String,
        content: String,
        spoiler: Boolean = false,
    ): ApiResult<PostCommentResult> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("album_comment_post", albumId, content, spoiler)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(
            PostCommentResult(
                success = result.optBoolean("success"),
                msg = result.optString("msg"),
            )
        )
    }

    /**
     * 预热「网页端」评论会话（解析可达的网页域名 + 登录握手）。
     *
     * 评论只有网页端实现支持，首次调用要好几秒；进详情页时后台预热一次，
     * 用户真点「发表评论」时几乎即时返回。失败静默（结果不参与界面判断）。
     */
    suspend fun commentWarmup(): ApiResult<Boolean> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("comment_warmup")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.optBoolean("warmed"))
    }

    // ------------------------------------------------- Pixiv 登录态（Task 3.2 / 3.3）

    /** 提交 WebView 或手动导入取得的 Cookie 串：探针校验通过才加密落盘（失败不写盘、不回显 Cookie）。 */
    suspend fun pixivLoginCommit(cookieHeader: String): ApiResult<PixivLoginState> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_login_commit", cookieHeader)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr("pixiv")
            }
            ApiResult.Ok(result.toPixivLoginState())
        }

    /** 读取 Pixiv 登录态；默认联网探针验证（有效时刷新 last_ok_at，失效返回 Ok(expired=true)）。 */
    suspend fun pixivLoginState(verify: Boolean = true): ApiResult<PixivLoginState> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_login_state", verify)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr("pixiv")
            }
            ApiResult.Ok(result.toPixivLoginState())
        }

    /** 退出 Pixiv 登录（只删 Pixiv 加密账号记录与运行时 Cookie，不影响 JM 账号）。 */
    suspend fun pixivLogout(): ApiResult<Boolean> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_logout")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr("pixiv")
        }
        ApiResult.Ok(result.optBoolean("logged_out"))
    }

    // ------------------------------------------------- tag 收藏（本地存储）

    /** 本地 tag 收藏夹列表（不含「全部」，那一项由界面补）。 */
    suspend fun tagFolders(): ApiResult<List<TagFolder>> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("tag_folders")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.optJSONArray("folders").toTagFolders())
    }

    /** 新建本地 tag 收藏夹（同名复用），返回它。 */
    suspend fun tagFolderCreate(name: String): ApiResult<TagFolder> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("tag_folder_create", name)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.optJSONObject("folder").toTagFolder())
    }

    /** 账号页 tag 收藏预览（`limit<=0` 用 Python 侧默认值）。 */
    suspend fun tagPreview(limit: Int = 0): ApiResult<List<TagItem>> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("tag_preview", limit)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.optJSONArray("items").toTagItems())
    }

    /** 收藏一个 tag（可指定收藏夹与来源；同名异源互不覆盖）。 */
    suspend fun tagAdd(
        name: String,
        folderId: String,
        source: String = "jm",
    ): ApiResult<Unit> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("tag_add", name, folderId, source)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr(source)
        }
        ApiResult.Ok(Unit)
    }

    /** 取消收藏一个 tag（按来源定位）。 */
    suspend fun tagRemove(name: String, source: String = "jm"): ApiResult<Unit> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("tag_remove", name, source)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr(source)
            }
            ApiResult.Ok(Unit)
        }

    /** 把一个 tag 移到指定收藏夹（按来源定位）。 */
    suspend fun tagMove(
        name: String,
        folderId: String,
        source: String = "jm",
    ): ApiResult<Unit> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("tag_move", name, folderId, source)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr(source)
        }
        ApiResult.Ok(Unit)
    }

    /** tag 收藏完整页一页（可按收藏夹与来源叠加过滤；`source="all"` 表示全部来源）。 */
    suspend fun tagPage(
        page: Int,
        folderId: String,
        source: String = "all",
    ): ApiResult<TagPageData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("tag_page", page, folderId, source)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(
                TagPageData(
                    items = result.optJSONArray("items").toTagItems(),
                    folders = result.optJSONArray("folders").toTagFolders(),
                    total = result.optInt("total"),
                    page = result.optInt("page", page),
                    pageSize = result.optInt("page_size", 10),
                )
            )
        }

    // ------------------------------------------------- 浏览历史（本地存储）

    /** 记录一次作品浏览（详情页加载成功时调用）；同来源同 ID 重复浏览提到最前。 */
    suspend fun historyAdd(
        albumId: String,
        name: String = "",
        author: String = "",
        source: String = "jm",
        coverUrl: String = "",
        kind: String = "",
        r18: Boolean = false,
    ): ApiResult<Unit> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call(
                "history_add", albumId, name, author, source, coverUrl, kind, r18
            )
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr(source)
            }
            ApiResult.Ok(Unit)
        }

    /** 账号页浏览历史预览（`limit<=0` 用 Python 侧默认值）。 */
    suspend fun historyPreview(limit: Int = 0): ApiResult<List<AlbumItem>> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("history_preview", limit)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(result.optJSONArray("items").toAlbumItems())
        }

    /** 浏览历史完整页一页（支持按关键词搜索；source 为空=全部来源，`jm` / `pixiv` 过滤）。 */
    suspend fun historyPage(
        page: Int,
        keyword: String,
        source: String = "",
    ): ApiResult<HistoryPageData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("history_page", page, keyword, source)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(
                HistoryPageData(
                    items = result.optJSONArray("items").toAlbumItems(),
                    total = result.optInt("total"),
                    page = result.optInt("page", page),
                    pageSize = result.optInt("page_size", 18),
                )
            )
        }

    // ------------------------------------------- 本地状态标记（已下载 / 已读 / 已收藏）

    /** 统一本地状态查询：Python 实时扫描下载目录 + 历史 + 本地书签，返回三组 `source|id` 键。 */
    suspend fun localWorkStates(): ApiResult<LocalWorkStatesData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("local_work_states")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        fun setOf(name: String): Set<String> {
            val array = result.optJSONArray(name) ?: return emptySet()
            val out = HashSet<String>()
            for (index in 0 until array.length()) {
                val value = array.optString(index).trim()
                if (value.isNotEmpty()) out.add(value)
            }
            return out
        }
        ApiResult.Ok(
            LocalWorkStatesData(
                downloaded = setOf("downloaded"),
                read = setOf("read"),
                bookmarked = setOf("bookmarked"),
            )
        )
    }

    // ------------------------------------------- 待读 / 继续阅读（Task 2.17）

    /** 加入待读（按 (source, id) 去重，重复加入提到最前，上限 200）。 */
    suspend fun laterAdd(
        albumId: String,
        name: String = "",
        author: String = "",
        coverUrl: String = "",
        kind: String = "",
        source: String = "jm",
        r18: Boolean = false,
    ): ApiResult<Boolean> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call(
                "later_add", albumId, name, author, coverUrl, kind, source, r18
            )
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr(source)
            }
            ApiResult.Ok(result.optBoolean("added"))
        }

    /** 移出待读。 */
    suspend fun laterRemove(albumId: String, source: String = "jm"): ApiResult<Boolean> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("later_remove", albumId, source)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr(source)
            }
            ApiResult.Ok(result.optBoolean("removed"))
        }

    /** 全部待读条目的 `source|id` 键（详情页双态按钮判定）。 */
    suspend fun laterKeys(): ApiResult<Set<String>> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("later_keys")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        val array = result.optJSONArray("keys") ?: return@withContext ApiResult.Ok(emptySet())
        val out = HashSet<String>()
        for (index in 0 until array.length()) {
            val value = array.optString(index).trim()
            if (value.isNotEmpty()) out.add(value)
        }
        ApiResult.Ok(out)
    }

    /** 待读列表（带已有阅读进度）；`limit>0` 时只取前若干条（账号页预览 4 条）。 */
    suspend fun laterList(limit: Int = 0): ApiResult<List<ShelfItem>> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("later_list", limit)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(result.optJSONArray("items").toShelfItems())
        }

    /** 写入 / 更新阅读进度：漫画传页码与总页数，小说传百分比。负值表示保留原值。 */
    suspend fun progressSave(
        source: String,
        kind: String,
        albumId: String,
        page: Int = -1,
        total: Int = -1,
        percent: Double = -1.0,
        name: String = "",
        author: String = "",
        coverUrl: String = "",
        online: Boolean = true,
        localPath: String = "",
        r18: Boolean = false,
    ): ApiResult<Unit> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call(
                "progress_save", source, kind, albumId, page, total, percent,
                name, author, coverUrl, online, localPath, r18
            )
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr(source)
            }
            ApiResult.Ok(Unit)
        }

    /** 继续阅读列表（未读完在前、已读完排末尾，漫画与小说混排）。 */
    suspend fun progressList(limit: Int = 0): ApiResult<List<ShelfItem>> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("progress_list", limit)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(result.optJSONArray("items").toShelfItems())
        }

    /** 移除一条阅读进度。 */
    suspend fun progressRemove(
        source: String,
        kind: String,
        albumId: String,
    ): ApiResult<Boolean> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("progress_remove", source, kind, albumId)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr(source)
            }
            ApiResult.Ok(result.optBoolean("removed"))
        }

    // ------------------------------------------- 本地收藏数据导出 / 导入

    /** 把本地收藏（tag 收藏 + 收藏夹 + 浏览历史）导出成 JSON 文本。 */
    suspend fun localDataExportText(): ApiResult<String> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("local_data_export_text")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.optString("text"))
    }

    /** 从 JSON 文本导入本地收藏（整体覆盖现有内容）。 */
    suspend fun localDataImportText(text: String): ApiResult<Unit> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("local_data_import_text", text)
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(Unit)
    }

    // ------------------------------------------------- 云同步（本地侧）

    /** 本地应用数据快照（含「是否损坏」标记，供界面禁用本地操作）。 */
    suspend fun syncLocalSnapshot(): ApiResult<SyncLocalSnapshot> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("sync_local_snapshot")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(
            SyncLocalSnapshot(
                corrupted = result.optBoolean("corrupted"),
                folders = result.optJSONArray("folders") ?: JSONArray(),
                tags = result.optJSONArray("tags") ?: JSONArray(),
                history = result.optJSONArray("history") ?: JSONArray(),
                counts = result.optJSONObject("counts").toSyncCounts(),
            )
        )
    }

    /** 把云端数据合并 / 覆盖到本地（mode: merge / overwrite）。 */
    suspend fun syncApplyCloud(mode: String, cloudJson: String): ApiResult<SyncApplyResult> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("sync_apply_cloud", mode, cloudJson)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(
                SyncApplyResult(
                    changed = result.optBoolean("changed"),
                    counts = result.optJSONObject("counts").toSyncCounts(),
                )
            )
        }

    /** 清除本地的浏览记录与标签收藏。 */
    suspend fun syncClearLocal(): ApiResult<SyncClearLocalResult> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("sync_clear_local")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(
            SyncClearLocalResult(
                changed = result.optBoolean("changed"),
                cleared = result.optJSONObject("cleared").toSyncCounts(),
                counts = result.optJSONObject("counts").toSyncCounts(),
            )
        )
    }

    /** 读取同步账号（网站账号）登录态。 */
    suspend fun syncSessionLoad(): ApiResult<SyncSession> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("sync_session_load")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(
            SyncSession(
                loggedIn = result.optBoolean("logged_in"),
                token = result.optString("token"),
                user = result.optJSONObject("user")?.toSyncUser(),
            )
        )
    }

    /** 保存同步账号登录态（加密落盘）。 */
    suspend fun syncSessionSave(token: String, userJson: String): ApiResult<Unit> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("sync_session_save", token, userJson)
            if (!result.optBoolean("ok")) {
                return@withContext result.toErr()
            }
            ApiResult.Ok(Unit)
        }

    /** 清除同步账号登录态（退出登录）。 */
    suspend fun syncSessionClear(): ApiResult<Unit> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("sync_session_clear")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(Unit)
    }

    // ------------------------------------------------- 内容源能力与代理

    /** 内容源能力清单（按注册顺序；界面据此渲染源切换与控件显隐）。 */
    suspend fun providersState(): ApiResult<List<ProviderState>> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("providers_state")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        ApiResult.Ok(result.optJSONArray("providers").toProviderStates())
    }

    /** 测试当前应用内代理配置的连通性（未启用/非法配置也返回结果对象，不抛错）。 */
    suspend fun proxyTest(): ApiResult<ProxyTestResult> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("proxy_test")
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr()
        }
        val data = result.optJSONObject("result") ?: JSONObject()
        ApiResult.Ok(
            ProxyTestResult(
                ok = data.optBoolean("ok"),
                type = data.optString("type"),
                host = data.optString("host"),
                port = data.optInt("port"),
                message = data.optString("message"),
            )
        )
    }

    // ------------------------------------------------- Pixiv 数据层接口

    /** Pixiv 分类搜索（artworks 插画+漫画混合 / manga 仅漫画 / novels 小说）。 */
    suspend fun pixivSearch(
        keyword: String,
        category: String = "artworks",
        uiPage: Int = 1,
        sort: String = "latest",
        time: String = "all",
        mode: String = "tag",
        dateStart: String = "",
        dateEnd: String = "",
    ): ApiResult<ExplorePageData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call(
            "pixiv_search", keyword, category, uiPage, sort, time, mode, dateStart, dateEnd
        )
        if (!result.optBoolean("ok")) {
            return@withContext result.toErr("pixiv")
        }
        ApiResult.Ok(result.toExplorePageData(uiPage, "pixiv"))
    }

    /** 搜索联想：热门/推荐标签组、推荐作品与缩略图表。 */
    suspend fun pixivSearchSuggestion(word: String = ""): ApiResult<PixivSuggestData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_search_suggestion", word)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(result.toPixivSuggestData())
        }

    /** 搜索落地页：插画/漫画/小说头部结果 + 热门/相关标签。 */
    suspend fun pixivSearchTop(word: String): ApiResult<PixivSearchTopData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_search_top", word)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(result.toPixivSearchTopData())
        }

    /** 标签页头：pixipedia 简介、面包屑相关标签与译名。 */
    suspend fun pixivSearchTags(tag: String): ApiResult<PixivSearchTagsData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_search_tags", tag)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(result.toPixivSearchTagsData())
        }

    /** 用户（画师）搜索（需登录）：`/ajax/search/users?nick=...&p=...&lang=zh`。 */
    suspend fun pixivSearchUsers(nick: String, page: Int = 1): ApiResult<PixivUserSearchData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_search_users", nick, page)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            val array = result.optJSONArray("users")
            val users = ArrayList<PixivUserCard>(array?.length() ?: 0)
            if (array != null) {
                for (index in 0 until array.length()) {
                    val row = array.optJSONObject(index) ?: continue
                    val works = row.optJSONArray("works").toAlbumItems()
                    users.add(
                        PixivUserCard(
                            userId = row.optString("user_id"),
                            name = row.optString("name"),
                            avatarUrl = row.optString("avatar_url"),
                            followed = row.optBoolean("followed"),
                            works = works,
                        )
                    )
                }
            }
            ApiResult.Ok(
                PixivUserSearchData(
                    users = users,
                    page = result.optInt("page", page),
                    hasMore = result.optBoolean("has_more"),
                )
            )
        }

    /**
     * 探索页·插画主页：日榜（前 50）+ 推荐 10 条 + 热门/推荐标签。
     *
     * [fresh] 为 true 时同步强制联网（失败返回 Err，界面保留旧数据）；
     * [onlyRecommend] 为 true 时只刷新推荐流（「换一批」），榜单与标签沿用缓存。
     */
    suspend fun pixivHomeIllust(
        fresh: Boolean = false,
        onlyRecommend: Boolean = false,
    ): ApiResult<PixivHomeIllustData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_home_illust", fresh, onlyRecommend)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toPixivHomeIllustData())
    }

    /** 探索页·漫画主页：top/manga（榜单/标签/分类/编辑推荐）。 */
    suspend fun pixivHomeManga(): ApiResult<PixivHomeMangaData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_home_manga")
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toPixivHomeMangaData())
    }

    /** 探索页·小说主页：top/novel（榜单/推荐/新作/标签/编辑推荐）。 */
    suspend fun pixivHomeNovel(): ApiResult<PixivHomeNovelData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_home_novel")
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toPixivHomeNovelData())
    }

    /** 画师主页资料。 */
    suspend fun pixivArtistInfo(uid: String): ApiResult<UserProfile> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_artist_info", uid)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        val profile = result.optJSONObject("profile")
            ?: return@withContext ApiResult.Err("画师资料为空", source = "pixiv")
        ApiResult.Ok(profile.toUserProfile())
    }

    /** Pixiv 系列页数据（Task 5.3：`kind=illust` 插画/漫画，`kind=novel` 小说；匿名可用）。 */
    suspend fun pixivSeries(
        kind: String,
        seriesId: String,
        page: Int = 1,
        lastOrder: Int = 0,
    ): ApiResult<SeriesData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_series", kind, seriesId, page, lastOrder)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toSeriesData())
    }

    /**
     * Pixiv 个人首页资料（Task 3.6）：`/ajax/user/self` 摘要 + 自己的 `user/{self}?full=1`。
     * 未登录 / 登录失效返回 `auth_required`。[fresh] 为 true 时跳过 Python 侧 60s 内存缓存。
     */
    suspend fun pixivSelfHome(fresh: Boolean = false): ApiResult<UserProfile> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_self_home", fresh)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        val user = result.optJSONObject("user")
        val profile = result.optJSONObject("profile")
            ?: return@withContext ApiResult.Err("个人资料为空", source = "pixiv")
        val parsed = profile.toUserProfile()
        val selfName = user?.optString("nickname").orEmpty().trim()
        val selfImage = user?.optString("image").orEmpty().trim()
        val selfPremium = user?.optBoolean("premium") == true
        ApiResult.Ok(
            parsed.copy(
                id = parsed.id.ifBlank { user?.optString("user_id").orEmpty() },
                name = parsed.name.ifBlank { selfName },
                avatarUrl = parsed.avatarUrl.ifBlank { selfImage },
                premium = parsed.premium || selfPremium,
            )
        )
    }

    /** 画师作品分页（illustmanga / manga / novels；tag 留空=全部）。 */
    suspend fun pixivArtistWorks(
        uid: String,
        category: String = "illustmanga",
        tag: String = "",
        offset: Int = 0,
        limit: Int = 48,
    ): ApiResult<ArtistWorksPageData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_artist_works", uid, category, tag, offset, limit)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toArtistWorksPageData())
    }

    /** 画师标签云。 */
    suspend fun pixivArtistTags(uid: String): ApiResult<List<PixivArtistTag>> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_artist_tags", uid)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(result.optJSONArray("tags").toArtistTags())
        }

    /**
     * 服务端书签分页（Task 3.7）：`/ajax/user/{self}/illusts|novels/bookmarks`。
     * [kind] 插画/漫画传 `illust`、小说传 `novel`；[order] `latest` / `oldest`；
     * [bm] 官方收藏时间筛选 `YYYYMM`（空串=不限）。
     */
    suspend fun pixivBookmarks(
        kind: String,
        tag: String = "",
        offset: Int = 0,
        limit: Int = 24,
        order: String = "latest",
        bm: String = "",
    ): ApiResult<PixivBookmarkPageData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call(
            "pixiv_bookmarks", kind, tag, offset, limit, order, bm,
        )
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toPixivBookmarkPageData())
    }

    /** 服务端书签标签 chips（Task 3.7）：`/ajax/user/{self}/illusts|novels/bookmark/tags`。 */
    suspend fun pixivBookmarkTags(kind: String): ApiResult<List<PixivBookmarkTag>> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_bookmark_tags", kind)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(result.optJSONArray("tags").toPixivBookmarkTags())
        }

    /** 官方「しおり」书签列表（需登录）：`GET /novel/marker_all.php`（2026-12-28 实测校准）。 */
    suspend fun pixivNovelMarkers(): ApiResult<List<PixivNovelMarker>> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_novel_markers")
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        val arr = result.optJSONArray("items") ?: return@withContext ApiResult.Ok(emptyList())
        val out = ArrayList<PixivNovelMarker>(arr.length())
        for (index in 0 until arr.length()) {
            val row = arr.optJSONObject(index) ?: continue
            val novelId = row.optString("novel_id").ifEmpty { row.optString("id") }
            if (novelId.isBlank()) continue
            out.add(
                PixivNovelMarker(
                    novelId = novelId,
                    title = row.optString("title"),
                    seriesTitle = row.optString("series_title"),
                    seriesId = row.optString("series_id"),
                    coverUrl = row.optString("cover_url"),
                    charCount = row.optInt("char_count"),
                    authorId = row.optString("author_id"),
                    markerId = row.optString("marker_id").ifEmpty { novelId },
                    tt = row.optString("tt"),
                )
            )
        }
        ApiResult.Ok(out)
    }

    /** 新增しおり（需登录）：`POST /novel/rpc_marker.php`（`page` 默认 1）。 */
    suspend fun pixivNovelMarkerSave(novelId: String, page: Int = 1): ApiResult<Boolean> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_novel_marker_save", novelId, page)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(result.optBoolean("saved", true))
        }

    /** 删除しおり（需登录）：页面删除链接参数 `marker_id` + `tt`。 */
    suspend fun pixivNovelMarkerDelete(markerId: String, tt: String): ApiResult<Boolean> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_novel_marker_delete", markerId, tt)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(result.optBoolean("deleted", true))
        }

    /**
     * 服务端收藏分页（Task 3.8，候选 Collection 口径，真实口径与结构待登录抓包校准）：
     * `/ajax/user/{self}/collections/bookmarks?work_category=illustManga|novel`。
     */
    suspend fun pixivCollectionBookmarks(
        kind: String,
        offset: Int = 0,
        limit: Int = 24,
    ): ApiResult<PixivBookmarkPageData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_collections", kind, offset, limit)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toPixivBookmarkPageData())
    }

    /**
     * 关注 / 粉丝分页（Task 3.9，需登录；响应结构与字段待登录抓包校准）。
     * [kind] `following` / `followers`；[uid] 留空 = 当前登录用户（个人首页入口），
     * 非空 = 指定用户（画师页「N 已关注」入口）。
     */
    suspend fun pixivUserList(
        kind: String,
        uid: String = "",
        offset: Int = 0,
        limit: Int = 24,
    ): ApiResult<UserListPageData> = withContext(Dispatchers.IO) {
        val method = if (kind == "followers") "pixiv_followers" else "pixiv_following"
        val result = PythonBridge.call(method, uid, offset, limit)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toUserListPageData())
    }

    /**
     * 新作关注流分页（Task 3.10，需登录；结构与 `tag`/`mode` 枚举待登录抓包校准）：
     * `/ajax/follow_latest/illust|novel?p=&tag=&mode=`。
     */
    suspend fun pixivNewWorks(
        kind: String,
        page: Int = 1,
        tag: String = "",
        mode: String = "",
    ): ApiResult<PixivNewWorksPageData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_new_works", kind, page, tag, mode)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toPixivNewWorksPageData())
    }

    /** 导出书签与收藏（Task 3.12）：本地书签清单 + 登录后服务端书签/收藏全量，返回待写入的 JSON 文本。 */
    suspend fun pixivExportBackup(): ApiResult<PixivExportBackupData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_export_backup")
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toPixivExportBackupData())
    }

    // ------------------------------------------------- Pixiv 写操作（Task 3.11；需登录，待真机抓包校准）

    /** 添加 Pixiv 书签（[kind]：`illust`/`manga`/`novel`；默认公开、无标签；成功后同步本地已书签缓存）。 */
    suspend fun pixivBookmarkAdd(
        kind: String,
        workId: String,
        restrict: Int = 0,
        comment: String = "",
        tags: List<String> = emptyList(),
    ): ApiResult<PixivBookmarkWriteResult> = withContext(Dispatchers.IO) {
        val tagJson = JSONArray(tags).toString()
        val result = PythonBridge.call(
            "pixiv_bookmark_add", kind, workId, restrict, comment, tagJson,
        )
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toPixivBookmarkWriteResult())
    }

    /** 删除 Pixiv 书签（需详情里的书签 ID [bookmarkId]；成功后同步本地已书签缓存）。 */
    suspend fun pixivBookmarkDelete(
        kind: String,
        workId: String,
        bookmarkId: String,
    ): ApiResult<PixivBookmarkWriteResult> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_bookmark_delete", kind, workId, bookmarkId)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toPixivBookmarkWriteResult())
    }

    /** Pixiv 点赞（[kind]：`illust`/`manga`/`novel`；官方前端单向，已点赞后不调用）。 */
    suspend fun pixivLike(kind: String, workId: String): ApiResult<PixivLikeResult> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_like", kind, workId)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(
                PixivLikeResult(
                    kind = result.optString("kind"),
                    id = result.optString("id"),
                    liked = result.optBoolean("liked", true),
                    likeCount = result.optInt("like_count"),
                )
            )
        }

    /** 关注 Pixiv 用户（`POST /bookmark_add.php`，mode=add&type=user）。 */
    suspend fun pixivFollow(userId: String, restrict: Int = 0): ApiResult<PixivFollowResult> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_follow", userId, restrict)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(
                PixivFollowResult(
                    userId = result.optString("user_id"),
                    followed = result.optBoolean("followed", true),
                )
            )
        }

    /** 取消关注 Pixiv 用户（`POST /rpc_group_setting.php`，mode=del&type=bookuser）。 */
    suspend fun pixivUnfollow(userId: String): ApiResult<PixivFollowResult> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_unfollow", userId)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(
                PixivFollowResult(
                    userId = result.optString("user_id"),
                    followed = result.optBoolean("followed", false),
                )
            )
        }

    /** Collection 收藏（Task 3.11；口径待真机校准）。 */
    suspend fun pixivCollectionAdd(
        collectionId: String,
        restrict: Int = 0,
    ): ApiResult<PixivBookmarkWriteResult> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_collection_add", collectionId, restrict)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.toPixivBookmarkWriteResult())
    }

    /** Collection 取消收藏（Task 3.11；口径待真机校准）。 */
    suspend fun pixivCollectionRemove(ids: List<String>): ApiResult<Boolean> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_collection_remove", ids.joinToString(","))
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok((result.optJSONArray("removed")?.length() ?: 0) > 0)
        }

    /** 重命名书签标签（Task 3.11；`POST /ajax/illusts|novels/bookmarks/rename_tag`，待真机校准）。 */
    suspend fun pixivBookmarkRenameTag(
        kind: String,
        oldTag: String,
        newTag: String,
    ): ApiResult<Boolean> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_bookmark_rename_tag", kind, oldTag, newTag)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.optBoolean("renamed"))
    }

    /** 删除书签标签（Task 3.11；先收集该标签下书签 ID 再 `remove_tags`，待真机校准）。 */
    suspend fun pixivBookmarkDeleteTag(kind: String, tag: String): ApiResult<Int> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_bookmark_delete_tag", kind, tag)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(result.optInt("removed"))
        }

    /** 画师最新投稿。 */
    suspend fun pixivArtistLatest(uid: String): ApiResult<PixivArtistLatestData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_artist_latest", uid)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(
                PixivArtistLatestData(
                    illusts = result.optJSONArray("illusts").toAlbumItems(),
                    novels = result.optJSONArray("novels").toAlbumItems(),
                )
            )
        }

    /** 画师首屏作品（profile/top）。 */
    suspend fun pixivArtistProfileTop(uid: String): ApiResult<PixivArtistProfileTopData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_artist_profile_top", uid)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(
                PixivArtistProfileTopData(
                    illusts = result.optJSONArray("illusts").toAlbumItems(),
                    manga = result.optJSONArray("manga").toAlbumItems(),
                    novels = result.optJSONArray("novels").toAlbumItems(),
                )
            )
        }

    /** 画师全部作品 ID（profile/all）。 */
    suspend fun pixivArtistAllIds(uid: String): ApiResult<PixivArtistAllIdsData> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("pixiv_artist_all_ids", uid)
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            val counts = result.optJSONObject("bookmark_count")
            ApiResult.Ok(
                PixivArtistAllIdsData(
                    illustIds = result.optJSONArray("illust_ids").toStringList(),
                    mangaIds = result.optJSONArray("manga_ids").toStringList(),
                    novelIds = result.optJSONArray("novel_ids").toStringList(),
                    bookmarkPublic = counts?.optInt("public") ?: 0,
                    bookmarkPrivate = counts?.optInt("private") ?: 0,
                )
            )
        }

    /** 按 ID 批量取画师作品（mode="illusts" 或 "profile"）。 */
    suspend fun pixivArtistBatch(
        uid: String,
        ids: List<String>,
        mode: String = "illusts",
        workCategory: String = "illustManga",
    ): ApiResult<List<AlbumItem>> = withContext(Dispatchers.IO) {
        val payload = JSONArray().apply { ids.forEach { put(it) } }
        val result = PythonBridge.call("pixiv_artist_batch", uid, payload.toString(), mode, workCategory)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(result.optJSONArray("items").toAlbumItems())
    }

    /** 详情页相关推荐（插画/漫画或小说）。 */
    suspend fun pixivRecommend(
        kind: String,
        workId: String,
        limit: Int = 10,
    ): ApiResult<PixivRecommendData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_recommend", kind, workId, limit)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(
            PixivRecommendData(
                kind = result.optString("kind"),
                items = result.optJSONArray("items").toAlbumItems(),
                nextIds = result.optJSONArray("next_ids").toStringList(),
                details = result.optJSONObject("details")?.toAnyMap() ?: emptyMap(),
                source = result.optString("source").ifEmpty { "pixiv" },
            )
        )
    }

    /** 批量取相关推荐（按 [pixivRecommend] 的 nextIds 续批）。 */
    suspend fun pixivRecommendBatch(kind: String, ids: List<String>): ApiResult<List<AlbumItem>> =
        withContext(Dispatchers.IO) {
            val payload = JSONArray().apply { ids.forEach { put(it) } }
            val result = PythonBridge.call("pixiv_recommend_batch", kind, payload.toString())
            if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
            ApiResult.Ok(result.optJSONArray("items").toAlbumItems())
        }

    /** 作品根评论（Task 3.14，只读）：[kind] `illust`/`manga`（`/ajax/illusts/comments/roots`）或 `novel`（`/ajax/novels/comments/roots`）。 */
    suspend fun pixivComments(
        kind: String,
        workId: String,
        offset: Int = 0,
        limit: Int = 5,
    ): ApiResult<PixivCommentsPageData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_comments", kind, workId, offset, limit)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(
            PixivCommentsPageData(
                kind = result.optString("kind").ifEmpty { "illust" },
                id = result.optString("id").ifEmpty { workId },
                items = result.optJSONArray("items").toPixivCommentItems(),
                hasNext = result.optBoolean("has_next"),
                offset = result.optInt("offset", offset),
                limit = result.optInt("limit", limit),
            )
        )
    }

    /** 评论回复（Task 3.14，只读；[page] 从 1 起）。 */
    suspend fun pixivCommentReplies(
        kind: String,
        commentId: String,
        page: Int = 1,
    ): ApiResult<PixivCommentRepliesData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("pixiv_comment_replies", kind, commentId, page)
        if (!result.optBoolean("ok")) return@withContext result.toErr("pixiv")
        ApiResult.Ok(
            PixivCommentRepliesData(
                kind = result.optString("kind").ifEmpty { "illust" },
                commentId = result.optString("comment_id").ifEmpty { commentId },
                items = result.optJSONArray("items").toPixivCommentItems(),
                hasNext = result.optBoolean("has_next"),
                page = result.optInt("page", page),
            )
        )
    }

    /** 小说详情与正文（含解析后的渲染块与内嵌图）。 */
    suspend fun novelDetail(
        albumId: String,
        source: String = "pixiv",
    ): ApiResult<NovelDetailData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("novel_detail", albumId, source)
        if (!result.optBoolean("ok")) return@withContext result.toErr(source)
        ApiResult.Ok(result.toNovelDetailData(source))
    }

    /** 阅读会话的来源/媒体信息（阅读器判定动图/小说状态用）。 */
    suspend fun readerSource(handle: String): ApiResult<ReaderSourceInfo> =
        withContext(Dispatchers.IO) {
            val result = PythonBridge.call("reader_source", handle)
            if (!result.optBoolean("ok")) return@withContext result.toErr()
            ApiResult.Ok(
                ReaderSourceInfo(
                    source = result.optString("source").ifEmpty { "jm" },
                    mediaType = result.optString("mediaType").ifEmpty { "images" },
                    kind = result.optString("kind").ifEmpty { "images" },
                    illustType = result.optIntOrNull("illustType"),
                    isAnimated = result.optBoolean("isAnimated", false),
                )
            )
        }

    /** 打开动图（Pixiv ugoira）：下载并解压帧缓存，返回帧清单/延迟/尺寸（不回传帧字节）。 */
    suspend fun ugoiraOpen(
        albumId: String,
        source: String = "pixiv",
    ): ApiResult<UgoiraMetaData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("ugoira_open", albumId, source)
        if (!result.optBoolean("ok")) return@withContext result.toErr(source)
        val frames = ArrayList<UgoiraFrameMeta>()
        result.optJSONArray("frames")?.let { array ->
            for (index in 0 until array.length()) {
                val row = array.optJSONObject(index) ?: continue
                frames.add(
                    UgoiraFrameMeta(
                        file = row.optString("file"),
                        delay = row.optInt("delay"),
                    )
                )
            }
        }
        ApiResult.Ok(
            UgoiraMetaData(
                id = result.optString("id"),
                title = result.optString("title"),
                mimeType = result.optString("mime_type").ifEmpty { "image/jpeg" },
                width = result.optInt("width"),
                height = result.optInt("height"),
                frames = frames,
                frameCount = result.optInt("frame_count", frames.size),
                source = result.optString("source").ifEmpty { "pixiv" },
            )
        )
    }

    /** 把动图原始帧本地拼成动画 GIF（返回 GIF 字节；原图 zip 不变）。 */
    suspend fun ugoiraGif(
        albumId: String,
        source: String = "pixiv",
    ): ApiResult<ByteArray> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("ugoira_gif", albumId, source)
        if (!result.optBoolean("ok")) return@withContext result.toErr(source)
        val data = try {
            Base64.decode(result.optString("data"), Base64.DEFAULT)
        } catch (_: Throwable) {
            return@withContext ApiResult.Err("动图 GIF 解码失败", source = source)
        }
        ApiResult.Ok(data)
    }

    /** 按需取动图某一帧（需先调 [ugoiraOpen] 准备缓存）。 */
    suspend fun ugoiraFrame(
        albumId: String,
        index: Int,
        source: String = "pixiv",
    ): ApiResult<UgoiraFrameData> = withContext(Dispatchers.IO) {
        val result = PythonBridge.call("ugoira_frame", albumId, index, source)
        if (!result.optBoolean("ok")) return@withContext result.toErr(source)
        val data = try {
            Base64.decode(result.optString("data"), Base64.DEFAULT)
        } catch (_: Throwable) {
            return@withContext ApiResult.Err("动图帧解码失败", source = source)
        }
        ApiResult.Ok(
            UgoiraFrameData(
                index = result.optInt("index", index),
                file = result.optString("file"),
                delay = result.optInt("delay"),
                mimeType = result.optString("mime_type").ifEmpty { "image/jpeg" },
                frameCount = result.optInt("frame_count"),
                data = data,
            )
        )
    }
}

/** 本地应用数据快照（同步用）。 */
class SyncLocalSnapshot(
    val corrupted: Boolean,
    val folders: JSONArray,
    val tags: JSONArray,
    val history: JSONArray,
    val counts: SyncCounts,
)

/** 云端 → 本地写入的结果。 */
data class SyncApplyResult(val changed: Boolean, val counts: SyncCounts)

/** 清除本地的结果。 */
data class SyncClearLocalResult(val changed: Boolean, val cleared: SyncCounts, val counts: SyncCounts)

/** 同步账号登录态。 */
data class SyncSession(val loggedIn: Boolean, val token: String, val user: SyncUser?)

private fun JSONObject?.toSyncCounts(): SyncCounts {
    val c = this ?: JSONObject()
    return SyncCounts(c.optInt("folders"), c.optInt("tags"), c.optInt("history"))
}

private fun JSONObject.toSyncUser(): SyncUser {
    val name = optString("username")
    return SyncUser(
        id = optInt("id"),
        username = name,
        nickname = optString("nickname").ifEmpty { name },
        email = optString("email"),
    )
}

internal fun JSONArray?.toShelfItems(): List<ShelfItem> {
    if (this == null) return emptyList()
    val out = ArrayList<ShelfItem>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        out.add(
            ShelfItem(
                id = row.optString("id"),
                name = row.optString("name"),
                author = row.optString("author"),
                coverUrl = row.optString("cover_url"),
                source = row.optString("source").ifEmpty { "jm" },
                kind = row.optString("kind"),
                created = row.optLong("created"),
                updated = row.optLong("updated"),
                hasProgress = row.optBoolean("has_progress", false),
                page = row.optInt("page"),
                total = row.optInt("total"),
                percent = row.optDouble("percent", 0.0),
                finished = row.optBoolean("finished", false),
                online = row.optBoolean("online", true),
                localPath = row.optString("local_path"),
                r18 = row.optBoolean("r18", false),
            )
        )
    }
    return out
}

private fun JSONObject.toReaderSource(): ReaderSource = ReaderSource(
    handle = optString("handle"),
    name = optString("name"),
    albumId = optString("album_id"),
    online = optBoolean("online", false),
    pageCount = optInt("page_count"),
    numberedPages = optBoolean("numbered_pages", true),
    chapters = optInt("chapters", 1),
    width = optInt("width"),
    height = optInt("height"),
    source = optString("source").ifEmpty { "jm" },
    kind = optString("kind"),
    mediaType = optString("media_type").ifEmpty { "images" },
    illustType = optIntOrNull("illust_type"),
    isAnimated = optBoolean("is_animated", false),
    localPath = optString("path"),
    isR18 = optBoolean("is_r18", false) || optBoolean("r18", false),
)

private fun JSONObject.toSourceState(): SourceState {
    val array = optJSONArray("nodes")
    val nodes = ArrayList<SourceNode>(array?.length() ?: 0)
    for (i in 0 until (array?.length() ?: 0)) {
        val item = array?.optJSONObject(i) ?: continue
        nodes.add(SourceNode(index = item.optInt("index"), delay = item.optInt("delay")))
    }
    return SourceState(nodes = nodes, current = optInt("current"))
}

private fun JSONArray?.toChapterOptions(): List<ChapterOption> {
    if (this == null) return emptyList()
    val out = ArrayList<ChapterOption>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        val photoId = row.optString("photo_id")
        if (photoId.isEmpty()) continue        // 没有章节 ID 的项无法下载，直接跳过
        out.add(
            ChapterOption(
                index = row.optInt("index"),
                photoId = photoId,
                title = row.optString("title"),
            )
        )
    }
    return out
}

private fun JSONObject.toAccountProfile(): AccountProfile = AccountProfile(
    username = optString("username"),
    nickname = optString("nickname"),
    uid = optString("uid"),
    avatarUrl = optString("avatar_url"),
    level = optIntOrNull("level"),
    levelName = optString("level_name"),
    exp = optIntOrNull("exp"),
    nextLevelExp = optIntOrNull("next_level_exp"),
    expPercent = optDoubleOrNull("exp_percent"),
    favorites = optIntOrNull("favorites"),
    favoritesMax = optIntOrNull("favorites_max"),
    coin = optIntOrNull("coin"),
)

private fun JSONObject.optIntOrNull(key: String): Int? = if (isNull(key)) null else optInt(key)

private fun JSONObject.optDoubleOrNull(key: String): Double? =
    if (isNull(key)) null else optDouble(key)

internal fun JSONObject.toAlbumItem(): AlbumItem {
    val source = optString("source").ifEmpty { "jm" }
    val illustType = optIntOrNull("illust_type")
    val defaultKind = if (source == "pixiv") MediaKind.ILLUST else MediaKind.MANGA
    return AlbumItem(
        id = optString("id"),
        name = optString("name"),
        author = optString("author"),
        coverUrl = optString("cover_url"),
        source = source,
        kind = optString("kind").ifEmpty { defaultKind },
        authorId = optString("author_id"),
        illustType = illustType,
        isAnimated = optBoolean("is_animated", illustType == IllustType.UGOIRA),
        r18 = optBoolean("r18", false),
        pageCount = optInt("page_count"),
        bookmarkCount = optInt("bookmark_count"),
        textCount = optInt("text_count"),
        wordCount = optInt("word_count"),
        readingTime = optInt("reading_time"),
        tags = optJSONArray("tags").toStringList(),
        rank = optIntOrNull("rank"),
        seriesTitle = optString("series_title"),
        createdAt = optString("create_date"),
        avatarUrl = optString("profile_image_url"),
    )
}

internal fun JSONArray?.toAlbumItems(): List<AlbumItem> {
    if (this == null) return emptyList()
    val out = ArrayList<AlbumItem>(length())
    // 界面网格按 (source, id) 作 key，重复或空 id 会让 Compose 直接抛异常闪退；
    // Python 侧已去重，这里再兜一层，任何来源的列表都不会把界面带崩。
    val seen = HashSet<String>()
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        val item = row.toAlbumItem()
        if (item.id.isEmpty() || !seen.add(item.source + "|" + item.id)) continue
        out.add(item)
    }
    return out
}

internal fun JSONObject.toExplorePageData(defaultUiPage: Int, defaultSource: String): ExplorePageData {
    val source = optString("source").ifEmpty { defaultSource }
    return ExplorePageData(
        items = optJSONArray("items").toAlbumItems(),
        total = optInt("total"),
        uiPage = optInt("ui_page", defaultUiPage),
        source = source,
        category = optString("category"),
        capped = optBoolean("capped", false),
        accessibleTotal = optIntOrNull("accessible_total"),
        lastPage = optInt("last_page"),
        maxPages = optIntOrNull("max_pages"),
        hasMore = if (has("has_more")) optBoolean("has_more") else true,
        content = optString("content"),
        mode = optString("mode"),
        date = optString("date"),
        prevDate = optString("prev_date"),
        nextDate = optString("next_date"),
        dateRangeText = optString("date_range_text"),
        rankTotal = optInt("rank_total"),
        title = optString("title").ifEmpty { optString("h_title") },
    )
}

internal fun JSONObject.toAlbumSearchData(defaultSource: String): AlbumSearchData {
    val source = optString("source").ifEmpty { defaultSource }
    val illustType = optIntOrNull("illust_type")
    val defaultKind = if (source == "pixiv") MediaKind.ILLUST else MediaKind.MANGA
    return AlbumSearchData(
        id = optString("id"),
        name = optString("name"),
        pages = optInt("pages"),
        chapters = optInt("chapters"),
        tags = optString("tags"),
        url = optString("url"),
        coverUrl = optString("cover_url"),
        source = source,
        kind = optString("kind").ifEmpty { defaultKind },
        mediaType = optString("media_type").ifEmpty { "images" },
        illustType = illustType,
        isAnimated = optBoolean("is_animated", illustType == IllustType.UGOIRA),
        isR18 = optBoolean("is_r18", false),
        readingTime = optInt("reading_time"),
        textCount = optInt("text_count"),
        downloadable = optBoolean("downloadable", true),
    )
}

internal fun JSONObject.toAlbumDetailData(defaultSource: String): AlbumDetail {
    val source = optString("source").ifEmpty { defaultSource }
    val illustType = optIntOrNull("illust_type")
    val defaultKind = if (source == "pixiv") MediaKind.ILLUST else MediaKind.MANGA
    return AlbumDetail(
        id = optString("id"),
        title = optString("title"),
        author = optString("author"),
        tags = optString("tags"),
        tagList = optJSONArray("tag_list").toStringList(),
        authorList = optJSONArray("author_list").toStringList(),
        actorList = optJSONArray("actor_list").toStringList(),
        likes = optString("likes"),
        views = optString("views"),
        liked = optBoolean("liked"),
        commentCount = optInt("comment_count"),
        pages = optInt("pages"),
        chapters = optInt("chapters"),
        chapterList = optJSONArray("chapter_list").toChapterOptions(),
        favorited = optBoolean("favorited"),
        coverUrl = optString("cover_url"),
        url = optString("url"),
        source = source,
        kind = optString("kind").ifEmpty { defaultKind },
        mediaType = optString("media_type").ifEmpty { "images" },
        authorId = optString("author_id"),
        authorUrl = optString("author_url"),
        authorImage = optString("author_image"),
        description = optString("description"),
        tagsDetail = optJSONArray("tags_detail").toTagRefs(),
        bookmarks = optInt("bookmarks"),
        likesCount = optInt("likes_count"),
        viewsCount = optInt("views_count"),
        illustType = illustType,
        isAnimated = optBoolean("is_animated", illustType == IllustType.UGOIRA),
        isR18 = optBoolean("is_r18", false),
        createdAt = optString("created_at"),
        readingTime = optInt("reading_time"),
        textCount = optInt("text_count"),
        wordCount = optInt("word_count"),
        isLoginOnly = optBoolean("is_login_only", false),
        seriesNav = optJSONObject("series_nav")?.toAnyMap() ?: emptyMap(),
        bookmarkId = optString("bookmark_id"),
        capabilities = optJSONObject("capabilities")?.toBooleanMap() ?: emptyMap(),
        urls = optJSONObject("urls")?.toAnyMap() ?: emptyMap(),
    )
}

internal fun JSONArray?.toProviderStates(): List<ProviderState> {
    if (this == null) return emptyList()
    val out = ArrayList<ProviderState>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        val caps = row.optJSONObject("capabilities") ?: row
        val search = caps.optJSONObject("search")
        out.add(
            ProviderState(
                id = row.optString("id"),
                name = row.optString("name"),
                enabled = row.optBoolean("enabled", true),
                loginMode = row.optString("login_mode"),
                search = ProviderSearchCaps(
                    modes = search?.optJSONArray("modes").toStringList(),
                    sorts = search?.optJSONArray("sorts").toStringList(),
                    times = search?.optJSONArray("times").toStringList(),
                    dateRange = search?.optBoolean("date_range", false) ?: false,
                    pageSize = search?.optInt("page_size") ?: 0,
                    maxPages = search?.optIntOrNull("max_pages"),
                ),
                ranking = ProviderRankingCaps(
                    kinds = caps.optJSONObject("ranking")?.optJSONArray("kinds").toStringList(),
                ),
                multiChapter = caps.optBoolean("multi_chapter", false),
                preview = caps.optBoolean("preview", false),
                artistPage = caps.optBoolean("artist_page", false),
                mediaKinds = caps.optJSONArray("media_kinds").toStringList(),
                favorite = caps.optBoolean("favorite", false),
                like = caps.optBoolean("like", false),
                comments = caps.optBoolean("comments", false),
                checkin = caps.optBoolean("checkin", false),
                ugoira = caps.optString("ugoira").ifEmpty { "none" },
                requiresAuthFor = caps.optJSONArray("requires_auth_for").toStringList(),
                imageHeaders = caps.optJSONObject("image_headers")?.toStringMap() ?: emptyMap(),
                domains = caps.optBoolean("domains", false),
                downloadModes = caps.optJSONArray("download_modes").toStringList(),
            )
        )
    }
    return out
}

/** Pixiv 登录态摘要（Task 3.2；不含 Cookie）。 */
data class PixivLoginState(
    val loggedIn: Boolean = false,
    val verified: Boolean = false,
    val hasRecord: Boolean = false,
    val expired: Boolean = false,
    val userId: String = "",
    val nickname: String = "",
    val avatar: String = "",
    val premium: Boolean = false,
    val savedAt: Long = 0L,
    val lastOkAt: Long = 0L,
)

private fun JSONObject.toPixivLoginState(): PixivLoginState = PixivLoginState(
    loggedIn = optBoolean("logged_in", false),
    verified = optBoolean("verified", false),
    hasRecord = optBoolean("has_record", false),
    expired = optBoolean("expired", false),
    userId = optString("user_id"),
    nickname = optString("nickname"),
    avatar = optString("avatar"),
    premium = optBoolean("premium", false),
    savedAt = optLong("saved_at", 0L),
    lastOkAt = optLong("last_ok_at", 0L),
)

internal fun JSONObject.toErr(source: String = ""): ApiResult.Err {
    val retryAfter = when {
        isNull("retry_after") -> null
        else -> when (val raw = opt("retry_after")) {
            null -> null
            is Number -> kotlin.math.ceil(raw.toDouble()).toInt().coerceAtLeast(0)
            is String -> raw.trim().toDoubleOrNull()?.let {
                kotlin.math.ceil(it).toInt().coerceAtLeast(0)
            }
            else -> null
        }
    }
    return ApiResult.Err(
        message = optString("error").ifEmpty { "unknown error" },
        code = optString("code"),
        source = source,
        retryAfter = retryAfter,
    )
}

private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    val out = ArrayList<String>(length())
    for (index in 0 until length()) out.add(optString(index))
    return out
}

private fun JSONObject?.toTagFolder(): TagFolder = TagFolder(
    id = this?.optString("id") ?: "",
    name = this?.optString("name") ?: "",
    isDefault = this?.optBoolean("default") ?: false,
)

private fun JSONArray?.toTagFolders(): List<TagFolder> {
    if (this == null) return emptyList()
    val out = ArrayList<TagFolder>(length())
    for (index in 0 until length()) out.add(optJSONObject(index).toTagFolder())
    return out
}

private fun JSONArray?.toTagItems(): List<TagItem> {
    if (this == null) return emptyList()
    val out = ArrayList<TagItem>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        out.add(
            TagItem(
                name = row.optString("name"),
                folderId = row.optString("folder_id"),
                folderName = row.optString("folder_name"),
                source = row.optString("source").ifEmpty { "jm" },
                created = row.optLong("created", 0L),
            )
        )
    }
    return out
}

private fun JSONArray?.toComments(): List<CommentItem> {
    if (this == null) return emptyList()
    val out = ArrayList<CommentItem>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        out.add(
            CommentItem(
                id = row.optString("id"),
                user = row.optString("user"),
                content = row.optString("content"),
                spoiler = row.optBoolean("spoiler"),
                likes = row.optInt("likes"),
                created = row.optString("created"),
                replies = row.optJSONArray("replies").toComments(),
            )
        )
    }
    return out
}

private fun JSONArray?.toBookmarks(): List<BookmarkItem> {
    if (this == null) return emptyList()
    val out = ArrayList<BookmarkItem>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        out.add(
            BookmarkItem(
                id = row.optString("id"),
                page = row.optInt("page"),
                note = row.optString("note"),
                created = row.optLong("created"),
                updated = row.optLong("updated"),
            )
        )
    }
    return out
}

// ------------------------------------------------ Python JSON → Kotlin 模型（Pixiv / 通用）

internal fun JSONObject.toAnyMap(): Map<String, Any> {
    val out = LinkedHashMap<String, Any>(length())
    val keys = keys()
    while (keys.hasNext()) {
        val key = keys.next()
        out[key] = anyValue(opt(key))
    }
    return out
}

private fun anyValue(value: Any?): Any = when (value) {
    null, JSONObject.NULL -> ""
    is JSONObject -> value.toAnyMap()
    is JSONArray -> {
        val list = ArrayList<Any>(value.length())
        for (index in 0 until value.length()) list.add(anyValue(value.opt(index)))
        list
    }
    else -> value
}

private fun JSONObject.toStringMap(): Map<String, String> {
    val out = LinkedHashMap<String, String>(length())
    val keys = keys()
    while (keys.hasNext()) {
        val key = keys.next()
        out[key] = optString(key)
    }
    return out
}

private fun JSONObject.toBooleanMap(): Map<String, Boolean> {
    val out = LinkedHashMap<String, Boolean>(length())
    val keys = keys()
    while (keys.hasNext()) {
        val key = keys.next()
        out[key] = optBoolean(key)
    }
    return out
}

private fun JSONArray?.toTagRefs(): List<TagRef> {
    if (this == null) return emptyList()
    val out = ArrayList<TagRef>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        val name = row.optString("name").ifEmpty { row.optString("tag") }
        out.add(TagRef(name = name, translated = row.optString("translated")))
    }
    return out
}

private fun JSONObject?.toSuggestTagGroups(): SuggestTagGroups {
    if (this == null) return SuggestTagGroups()
    return SuggestTagGroups(
        illust = optJSONArray("illust").toSuggestTagGroupList(),
        novel = optJSONArray("novel").toSuggestTagGroupList(),
    )
}

private fun JSONArray?.toSuggestTagGroupList(): List<SuggestTagGroup> {
    if (this == null) return emptyList()
    val out = ArrayList<SuggestTagGroup>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        out.add(SuggestTagGroup(row.optString("tag"), row.optJSONArray("ids").toStringList()))
    }
    return out
}

private fun JSONObject.toPixivSuggestData(): PixivSuggestData {
    val recommended = optJSONObject("recommended_illusts")
    return PixivSuggestData(
        popularTags = optJSONObject("popular_tags").toSuggestTagGroups(),
        recommendTags = optJSONObject("recommend_tags").toSuggestTagGroups(),
        recommendByTags = optJSONObject("recommend_by_tags").toSuggestTagGroups(),
        recommendedIds = recommended?.optJSONArray("ids").toStringList(),
        recommendedItems = recommended?.optJSONArray("items").toAlbumItems(),
        favoriteTags = optJSONArray("favorite_tags").toStringList(),
        tagTranslation = optJSONObject("tag_translation")?.toAnyMap() ?: emptyMap(),
        thumbnails = optJSONArray("thumbnails").toAlbumItems(),
    )
}

private fun JSONObject.toPixivSearchTopData(): PixivSearchTopData {
    fun block(key: String): WorkBlock {
        val obj = optJSONObject(key) ?: return WorkBlock()
        return WorkBlock(
            items = obj.optJSONArray("items").toAlbumItems(),
            total = obj.optInt("total"),
        )
    }
    val popular = optJSONObject("popular")
    return PixivSearchTopData(
        illust = block("illust"),
        manga = block("manga"),
        novel = block("novel"),
        popularRecent = popular?.optJSONArray("recent").toAlbumItems(),
        popularPermanent = popular?.optJSONArray("permanent").toAlbumItems(),
        relatedTags = optJSONArray("related_tags").toStringList(),
        tagTranslation = optJSONObject("tag_translation")?.toAnyMap() ?: emptyMap(),
    )
}

private fun JSONObject.toPixivSearchTagsData(): PixivSearchTagsData {
    val pix = optJSONObject("pixpedia")
    val crumbs = optJSONObject("breadcrumbs")
    return PixivSearchTagsData(
        tag = optString("tag"),
        word = optString("word"),
        pixpedia = pix?.let {
            Pixipedia(
                abstract = it.optString("abstract"),
                image = it.optString("image"),
                id = it.optString("id"),
                yomigana = it.optString("yomigana"),
                parentTag = it.optString("parent_tag"),
                siblingsTags = it.optJSONArray("siblings_tags").toStringList(),
                childrenTags = it.optJSONArray("children_tags").toStringList(),
                tag = it.optString("tag"),
            )
        },
        breadcrumbs = TagBreadcrumbs(
            successor = crumbs?.optJSONArray("successor").toTagRefs(),
            current = crumbs?.optJSONArray("current").toTagRefs(),
        ),
        favoriteTags = optJSONArray("favorite_tags").toStringList(),
        tagTranslation = optJSONObject("tag_translation")?.toAnyMap() ?: emptyMap(),
    )
}

private fun JSONObject.toPixivHomeIllustData(): PixivHomeIllustData {
    val ranking = optJSONObject("ranking")
    val tags = optJSONObject("tags")
    return PixivHomeIllustData(
        rankingDate = ranking?.optString("date") ?: "",
        rankingDateRangeText = ranking?.optString("date_range_text") ?: "",
        ranking = ranking?.optJSONArray("items").toAlbumItems(),
        rankingTotal = ranking?.optInt("total") ?: 0,
        recommend = optJSONArray("recommend").toAlbumItems(),
        popularTags = tags?.optJSONArray("popular").toStringList(),
        recommendTags = tags?.optJSONArray("recommend").toStringList(),
        personalized = optBoolean("personalized"),
        identity = optString("identity"),
    )
}

private fun JSONArray?.toPixivCommentItems(): List<PixivCommentItem> {
    if (this == null) return emptyList()
    val out = ArrayList<PixivCommentItem>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        out.add(row.toPixivCommentItem())
    }
    return out
}

private fun JSONObject.toPixivCommentItem(): PixivCommentItem = PixivCommentItem(
    id = optString("id"),
    userId = optString("user_id"),
    userName = optString("user_name"),
    pixivId = optString("pixiv_id"),
    isDeletedUser = optBoolean("is_deleted_user"),
    image = optString("img"),
    comment = optString("comment"),
    stampId = optString("stamp_id"),
    stampLink = optString("stamp_link"),
    commentDate = optString("comment_date"),
    commentParentId = optString("comment_parent_id"),
    commentUserId = optString("comment_user_id"),
    rootId = optString("root_id"),
    replyToUserId = optString("reply_to_user_id"),
    replyToUserName = optString("reply_to_user_name"),
    editable = optBoolean("editable"),
    hasReplies = optBoolean("has_replies"),
    sensitive = optBoolean("sensitive"),
)

private fun JSONObject?.toAlbumItemOrNull(): AlbumItem? {
    if (this == null || length() == 0) return null
    if (optString("id").isEmpty()) return null
    return toAlbumItem()
}

private fun JSONObject.toSeriesWork(): SeriesWork = SeriesWork(
    workId = optString("work_id"),
    order = optInt("order"),
    title = optString("title"),
    coverUrl = optString("cover_url"),
    kind = optString("kind", "illust").ifBlank { "illust" },
    r18 = optBoolean("r18"),
    author = optString("author"),
    authorId = optString("author_id"),
    pageCount = optInt("page_count"),
    wordCount = optInt("word_count"),
    readingTime = optInt("reading_time"),
)

private fun JSONObject.toSeriesData(): SeriesData {
    val works = ArrayList<SeriesWork>()
    val array = optJSONArray("works")
    if (array != null) {
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            works.add(row.toSeriesWork())
        }
    }
    return SeriesData(
        kind = optString("kind", "illust").ifBlank { "illust" },
        seriesId = optString("series_id"),
        title = optString("title"),
        description = optString("description"),
        coverUrl = optString("cover_url"),
        authorId = optString("author_id"),
        authorName = optString("author_name"),
        authorImage = optString("author_image"),
        total = optInt("total"),
        works = works,
        hasMore = optBoolean("has_more"),
        lastOrder = optInt("last_order"),
    )
}

private fun JSONArray?.toHomeTagGroups(): List<HomeTagGroup> {
    if (this == null) return emptyList()
    val out = ArrayList<HomeTagGroup>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        out.add(
            HomeTagGroup(
                tag = row.optString("tag"),
                ids = row.optJSONArray("ids").toStringList(),
                items = row.optJSONArray("items").toAlbumItems(),
            )
        )
    }
    return out
}

private fun JSONObject.toPixivHomeMangaData(): PixivHomeMangaData {
    val ranking = optJSONObject("ranking")
    val genreTags = ArrayList<GenreTag>()
    optJSONArray("genre_tags")?.let { array ->
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            genreTags.add(
                GenreTag(
                    primary = row.optString("primary"),
                    secondary = row.optString("secondary"),
                    word = row.optString("word"),
                    categoryClass = row.optString("class"),
                )
            )
        }
    }
    val editor = ArrayList<EditorRecommend>()
    optJSONArray("editor_recommend")?.let { array ->
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            editor.add(
                EditorRecommend(
                    work = row.optJSONObject("work").toAlbumItemOrNull(),
                    illustId = row.optString("illust_id"),
                    comment = row.optString("comment"),
                )
            )
        }
    }
    return PixivHomeMangaData(
        rankingDate = ranking?.optString("date") ?: "",
        ranking = ranking?.optJSONArray("items").toAlbumItems(),
        tags = optJSONArray("tags").toHomeTagGroups(),
        genreTags = genreTags,
        editorRecommend = editor,
        recommend = optJSONArray("recommend").toAlbumItems(),
        follow = optJSONArray("follow").toAlbumItems(),
        mypixiv = optJSONArray("mypixiv").toAlbumItems(),
    )
}

private fun JSONObject.toPixivHomeNovelData(): PixivHomeNovelData {
    val ranking = optJSONObject("ranking")
    val recommend = optJSONObject("recommend")
    val tagList = ArrayList<NovelTagCount>()
    optJSONArray("tag_list")?.let { array ->
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            tagList.add(
                NovelTagCount(
                    tag = row.optString("tag"),
                    translatedName = row.optString("translated_name"),
                    novelCount = row.optInt("novel_count"),
                )
            )
        }
    }
    val editor = ArrayList<NovelEditorRecommend>()
    optJSONArray("editor_recommend")?.let { array ->
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            editor.add(
                NovelEditorRecommend(
                    work = row.optJSONObject("work").toAlbumItemOrNull(),
                    novelId = row.optString("novel_id"),
                    comment = row.optString("comment"),
                )
            )
        }
    }
    val range = optJSONObject("date_range")
    return PixivHomeNovelData(
        rankingDate = ranking?.optString("date") ?: "",
        ranking = ranking?.optJSONArray("items").toAlbumItems(),
        recommendIds = recommend?.optJSONArray("ids").toStringList(),
        recommend = recommend?.optJSONArray("items").toAlbumItems(),
        newNovels = optJSONArray("new_novels").toAlbumItems(),
        tagList = tagList,
        editorRecommend = editor,
        genderRanking = optJSONObject("gender_ranking")?.toAnyMap() ?: emptyMap(),
        popularSeriesIds = optJSONArray("popular_series_ids").toStringList(),
        tags = optJSONArray("tags").toHomeTagGroups(),
        dateRangeStart = range?.optString("start") ?: "",
        dateRangeEnd = range?.optString("end") ?: "",
    )
}

private fun JSONObject.toArtistWorksPageData(): ArtistWorksPageData = ArtistWorksPageData(
    items = optJSONArray("items").toAlbumItems(),
    total = optInt("total"),
    offset = optInt("offset"),
    limit = optInt("limit", 48),
    hasMore = optBoolean("has_more", false),
    tag = optString("tag"),
    category = optString("category").ifEmpty { "illustmanga" },
    source = optString("source").ifEmpty { "pixiv" },
)

private fun JSONObject.toPixivBookmarkPageData(): PixivBookmarkPageData = PixivBookmarkPageData(
    items = optJSONArray("items").toAlbumItems(),
    total = optInt("total"),
    offset = optInt("offset"),
    limit = optInt("limit", 24),
    hasMore = optBoolean("has_more", false),
    tag = optString("tag"),
    order = optString("order").ifEmpty { "latest" },
    bm = optString("bm"),
)

private fun JSONArray?.toPixivBookmarkTags(): List<PixivBookmarkTag> {
    if (this == null) return emptyList()
    val out = ArrayList<PixivBookmarkTag>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        val tag = row.optString("tag").trim()
        if (tag.isEmpty()) continue
        out.add(PixivBookmarkTag(tag = tag, count = row.optInt("count")))
    }
    return out
}

private fun JSONObject.toUserListPageData(): UserListPageData {
    val items = ArrayList<UserProfile>()
    val array = optJSONArray("items")
    if (array != null) {
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            items.add(row.toUserProfile())
        }
    }
    return UserListPageData(
        items = items,
        total = optInt("total"),
        offset = optInt("offset"),
        limit = optInt("limit", 24),
        hasMore = optBoolean("has_more", false),
        uid = optString("uid"),
        kind = optString("kind").ifEmpty { "following" },
    )
}

private fun JSONObject.toPixivNewWorksPageData(): PixivNewWorksPageData = PixivNewWorksPageData(
    items = optJSONArray("items").toAlbumItems(),
    total = optInt("total"),
    page = optInt("page", 1),
    hasMore = optBoolean("has_more", false),
    tag = optString("tag"),
    mode = optString("mode"),
)

private fun JSONObject.toPixivExportBackupData(): PixivExportBackupData {
    val counts = optJSONObject("counts") ?: JSONObject()
    return PixivExportBackupData(
        json = optString("json"),
        exportedAt = optString("exported_at"),
        pixivIncluded = optBoolean("pixiv_included", false),
        localCount = counts.optInt("local_bookmarks"),
        bookmarkCount = counts.optInt("pixiv_bookmarks"),
        collectionCount = counts.optInt("pixiv_collections"),
    )
}

private fun JSONArray?.toArtistTags(): List<PixivArtistTag> {
    if (this == null) return emptyList()
    val out = ArrayList<PixivArtistTag>(length())
    for (index in 0 until length()) {
        val row = optJSONObject(index) ?: continue
        out.add(
            PixivArtistTag(
                tag = row.optString("tag"),
                translated = row.optString("translated"),
                yomigana = row.optString("yomigana"),
                count = row.optInt("count"),
            )
        )
    }
    return out
}

private fun JSONObject.toUserProfile(): UserProfile {
    val extra = optJSONObject("extra")
    val workThumbs = ArrayList<UserWorkThumb>()
    optJSONArray("work_thumbs")?.let { array ->
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            val id = row.optString("id").trim()
            val url = row.optString("url").trim()
            if (id.isEmpty() || url.isEmpty()) continue
            workThumbs.add(
                UserWorkThumb(
                    id = id,
                    kind = row.optString("kind").ifEmpty { "illust" },
                    title = row.optString("title"),
                    url = url,
                    r18 = row.optBoolean("r18", false),
                    pageCount = row.optInt("page_count"),
                    illustType = if (row.has("illust_type") && !row.isNull("illust_type")) {
                        row.optInt("illust_type")
                    } else {
                        null
                    },
                )
            )
        }
    }
    return UserProfile(
        source = optString("source").ifEmpty { "pixiv" },
        id = optString("id"),
        name = optString("name"),
        account = optString("account"),
        avatarUrl = optString("avatar_url"),
        backgroundUrl = optString("background_url"),
        comment = optString("comment"),
        commentHtml = extra?.optString("comment_html") ?: "",
        webpage = optString("webpage"),
        following = optInt("following"),
        followers = optIntOrNull("followers"),
        works = optInt("works"),
        premium = optBoolean("premium", false),
        followed = optBoolean("followed", false),
        imageBig = extra?.optString("image_big") ?: "",
        social = extra?.optJSONObject("social")?.toAnyMap() ?: emptyMap(),
        mypixivCount = extra?.optInt("mypixiv_count") ?: 0,
        followedBack = if (has("followed_back")) {
            optBoolean("followed_back", false)
        } else {
            extra?.optBoolean("followed_back", false) ?: false
        },
        official = extra?.optBoolean("official", false) ?: false,
        region = extra?.optJSONObject("region")?.toAnyMap() ?: emptyMap(),
        gender = extra?.optString("gender") ?: "",
        birthDay = extra?.optString("birth_day") ?: "",
        job = extra?.optString("job") ?: "",
        workThumbs = workThumbs,
        extra = extra?.toAnyMap() ?: emptyMap(),
    )
}

internal fun JSONObject.toPixivBookmarkWriteResult(): PixivBookmarkWriteResult =
    PixivBookmarkWriteResult(
        kind = optString("kind"),
        id = optString("id"),
        bookmarked = optBoolean("bookmarked"),
        bookmarkId = optString("bookmark_id"),
    )

internal fun JSONObject.toNovelDetailData(defaultSource: String): NovelDetailData {
    val blocks = ArrayList<NovelTextBlock>()
    optJSONArray("blocks")?.let { array ->
        for (index in 0 until array.length()) {
            val row = array.optJSONObject(index) ?: continue
            blocks.add(
                NovelTextBlock(
                    type = row.optString("type"),
                    text = row.optString("text"),
                    id = row.optString("id"),
                    source = row.optString("source"),
                    illustId = row.optString("illust_id"),
                    url = row.optString("url"),
                )
            )
        }
    }
    return NovelDetailData(
        source = optString("source").ifEmpty { defaultSource },
        id = optString("id"),
        title = optString("title"),
        author = optString("author"),
        authorId = optString("author_id"),
        authorUrl = optString("author_url"),
        url = optString("url"),
        content = optString("content"),
        blocks = blocks,
        embeddedImages = optJSONObject("embedded_images")?.toAnyMap() ?: emptyMap(),
        wordCount = optInt("word_count"),
        characterCount = optInt("character_count"),
        textCount = optInt("text_count"),
        readingTime = optInt("reading_time"),
        pages = optInt("pages"),
        coverUrl = optString("cover_url"),
        description = optString("description"),
        tags = optJSONArray("tags").toStringList(),
        tagsDetail = optJSONArray("tags_detail").toTagRefs(),
        isR18 = optBoolean("is_r18", false),
        isLoginOnly = optBoolean("is_login_only", false),
        createdAt = optString("created_at"),
        kind = optString("kind").ifEmpty { MediaKind.NOVEL },
        mediaType = optString("media_type").ifEmpty { "text" },
        extra = optJSONObject("extra")?.toAnyMap() ?: emptyMap(),
    )
}