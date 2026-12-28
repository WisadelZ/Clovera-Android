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

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.AppTheme
import com.j2pmobile.android.DownloadJob
import com.j2pmobile.android.DownloadMode
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.NoticeCenter
import com.j2pmobile.android.ProviderState
import com.j2pmobile.android.NoticeData
import com.j2pmobile.android.PdfMeta
import com.j2pmobile.android.Platform
import com.j2pmobile.android.QueueBridge
import com.j2pmobile.android.R
import com.j2pmobile.android.metaIdLabelRes
import com.j2pmobile.android.ReaderSource
import com.j2pmobile.android.ShelfItem
import com.j2pmobile.android.SourceNode
import com.j2pmobile.android.SourceState
import com.j2pmobile.android.Updater
import com.j2pmobile.android.forceRestart
import com.j2pmobile.android.ui.components.CoverCache
import com.j2pmobile.android.ui.components.PixivErrorDialog
import com.j2pmobile.android.ui.components.PixivErrorKind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

/**
 * 应用外壳（第 4 步）：
 *
 * - **底部**四个入口（探索 / 下载 / 资源管理器 / 账号），顺序固定；
 * - **顶栏**只在有上一级时显示返回按钮（「返回主页」已移除，底栏就是主页快捷入口），
 *   账号页右上角多一个不带文字的小齿轮进入设置；
 * - 页面跳转逻辑与桌面版一致：二级页压栈，返回逐级弹栈，系统返回键同效。
 *
 * 另外两处与桌面版一致的约定：
 * - 主题取自 conf.yml 的 `app.theme_mode`，切到浅色 / 深色 / 跟随系统；
 * - 探索页状态、下载页表单、任务页筛选都由本层持有，进二级页再返回时都还在。
 *
 * 队列刷新：订阅 [QueueBridge.revision]（Python 侧队列变化时递增），只在下载页 /
 * 任务页时拉一次快照，避免在其它页面白跑 JNI。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(
    onRecreate: () -> Unit,
    /** 启动时同步读到的主题缓存（见 [AppTheme]），首帧即按最终主题绘制。 */
    initialThemeMode: String = ThemeMode.SYSTEM,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var themeMode by remember { mutableStateOf(initialThemeMode) }
    var stack by remember { mutableStateOf(listOf(AppRoute.Explore)) }
    val explore = remember { ExploreState() }
    val pixivExplore = remember { PixivExploreState() }
    val download = remember { DownloadState() }
    val queue = remember { QueueState() }
    val account = remember { AccountState() }
    val sync = remember { SyncState() }
    val favorite = remember { FavoriteState() }
    val search = remember { SearchState() }
    val pixivSearch = remember { PixivSearchState() }
    val pixivResults = remember { PixivSearchResultsState() }
    // 设置页当前二级分类（null = 设置首页 6 类分类卡片；SFW 弹窗「去设置」直达账号与平台）
    var settingsCategory by remember { mutableStateOf<SettingsCategory?>(null) }
    // 纯数字 ID 直达详情校验在途标记（避免重复点击并发请求）
    var pixivDirectBusy by remember { mutableStateOf(false) }
    val pixivBookmarks = remember { PixivBookmarksState() }
    // 小说阅读排版共享状态（阅读器与独立设置页共用，改动即时持久化）
    val novelStyle = remember { NovelReaderStyleState(context) }
    val pixivCollection = remember { PixivCollectionState() }
    val pixivUserList = remember { PixivUserListState() }
    val pixivNewWorks = remember { PixivNewWorksState() }
    val ranking = remember { RankingState() }
    val artist = remember { ArtistState() }
    // 写操作 / 切号 / 清除缓存后失效 Pixiv 跨页列表缓存（书签·收藏·新作·关注粉丝）
    val invalidatePixivListCaches: () -> Unit = {
        pixivBookmarks.reset(pixivBookmarks.kind)
        pixivCollection.reset()
        pixivNewWorks.reset()
        pixivUserList.reset(pixivUserList.uid, pixivUserList.kind)
    }
    // 本地状态标记（已下载/已读/已收藏）+ 「隐藏已下载」共用开关（持久化）
    val workStates = remember { LocalWorkStatesStore() }
    var hideDownloaded by remember { mutableStateOf(HideDownloadedPref.read(context)) }
    val onToggleHideDownloaded: () -> Unit = {
        hideDownloaded = !hideDownloaded
        HideDownloadedPref.write(context, hideDownloaded)
    }
    // Pixiv 安全模式（Task 2.19）：开关状态 + 「本次允许」放行键 + 兜底三选窗
    val sfw = remember { SfwController() }
    sfw.onPersist = { value ->
        scope.launch {
            ApiBridge.updateConfig(
                JSONObject().put(
                    "providers",
                    JSONObject().put("pixiv", JSONObject().put("sfw", value)),
                )
            )
        }
    }
    sfw.openSettings = {
        // 「去设置」直达对应分类：Pixiv 安全模式属于「账号与平台」
        settingsCategory = SettingsCategory.ACCOUNT_PLATFORM
        stack = stack + AppRoute.Settings
    }
    // 统一错误回退弹窗（Task 3.4）：全局只此一份，页面通过 onPixivError 上报四类 Pixiv 错误
    val errorCenter = remember { PixivErrorCenter() }
    // Pixiv 批量入队（Task 4.7.3）：长按作品卡进入多选，底部操作条统一入队
    val batch = remember { PixivBatchController() }
    val reportPixivError: PixivErrorReporter = { err, retry -> errorCenter.report(err, retry) }
    val tagFavorite = remember { TagFavoriteState() }
    val history = remember { HistoryState() }
    val explorer = remember { ExplorerState() }
    val reader = remember { ReaderState() }
    // 阅读器取页失败（Pixiv 在线本子）同样走统一错误回退弹窗（Task 3.4）
    reader.onPixivError = reportPixivError
    // 页面级缓存：详情 / 预览缩略图 / 评论在切走再回来时直接复用，随进程退出彻底释放
    val pageCache = remember { PageCache() }
    val updateCenter = remember { UpdateCenter(context, scope) }
    var albumId by remember { mutableStateOf("") }
    var albumSource by remember { mutableStateOf("jm") }
    // 当前小说（详情与阅读器共用）：novelTitle 由脚本异步回填，顶栏/阅读器标题用
    var novelId by remember { mutableStateOf("") }
    var novelTitle by remember { mutableStateOf("") }
    // 小说阅读器沉浸（点正文切换；沉浸时收起顶栏与底栏）
    var novelImmersive by remember { mutableStateOf(false) }
    // 系列页（Task 5.3）：当前系列类型（illust/novel）与 ID
    var seriesKind by remember { mutableStateOf("illust") }
    var seriesId by remember { mutableStateOf("") }
    // Task 3.11.2：书签标签管理页的当前分段类型（插画/小说）
    var bookmarkTagKind by remember { mutableStateOf(MediaKind.ILLUST) }
    // Task 3.14：作品独立评论页的当前类型（illust/novel）与作品 ID
    var pixivCommentsKind by remember { mutableStateOf("illust") }
    var pixivCommentsWorkId by remember { mutableStateOf("") }
    // Task 3.11.3：批量书签进行中（防重复点击）
    var batchBookmarkBusy by remember { mutableStateOf(false) }
    var exploreSource by remember { mutableStateOf("jm") }
    var providers by remember { mutableStateOf<List<ProviderState>>(emptyList()) }
    var pixivFilterOpen by remember { mutableStateOf(false) }
    val current = stack.last()

    // 批量入队只在浏览主页 / 搜索 / 榜单 / 画师页开放；离开这些页面时退出多选
    LaunchedEffect(current) {
        batch.allowed = current == AppRoute.Explore || current == AppRoute.PixivSearch ||
            current == AppRoute.PixivSearchResults || current == AppRoute.Ranking ||
            current == AppRoute.Artist || current == AppRoute.ArtistWorks
        if (!batch.allowed && batch.selecting) batch.clear()
    }

    // 进入 Pixiv 相关页面时刷新本地状态（Python 侧实时扫描下载目录 + 历史 + 本地书签）
    LaunchedEffect(current) {
        // 登录 / 验证页未成功就离开时，清掉错误弹窗暂存的重试动作，避免以后误触发
        if (current != AppRoute.WebLogin && current != AppRoute.WebVerify) {
            errorCenter.clearAfterAuth()
        }
        when (current) {
            AppRoute.Explore, AppRoute.PixivSearch, AppRoute.PixivSearchResults,
            AppRoute.Ranking, AppRoute.Artist, AppRoute.ArtistWorks,
            AppRoute.Album, AppRoute.NovelDetail, AppRoute.PixivBookmarks,
            AppRoute.PixivCollection,
            -> workStates.refresh()
            else -> Unit
        }
    }

    // 任务完成 / 取消等终态通知（Task 4.10）：刷新本地状态角标，不依赖当前所在页面
    LaunchedEffect(Unit) {
        QueueBridge.workRevision.collect { workStates.refresh() }
    }

    // Task 5.1：进入 Pixiv 探索页时校验登录身份；身份变化（登录/退出/切号）作废插画主页缓存，避免串状态
    LaunchedEffect(current, exploreSource) {
        if (current != AppRoute.Explore || exploreSource != "pixiv") return@LaunchedEffect
        val identity = when (val state = ApiBridge.pixivLoginState(verify = false)) {
            is ApiResult.Ok -> if (state.value.loggedIn && !state.value.expired) {
                state.value.userId
            } else {
                ""
            }
            is ApiResult.Err -> ""
        }
        val loaded = pixivExplore.illust.data?.identity
        if (loaded != null && loaded != identity) pixivExplore.invalidateIllust()
    }

    // 阅读器标题点击后的资料弹窗（在线本子 / 本地 PDF / 图片文件夹统一成同一组字段）
    var readerMetaOpen by remember { mutableStateOf(false) }
    var readerMeta by remember { mutableStateOf<PdfMeta?>(null) }
    var readerMetaLoading by remember { mutableStateOf(false) }
    var readerMetaError by remember { mutableStateOf<String?>(null) }

    // 切换加载源弹窗
    var sourceOpen by remember { mutableStateOf(false) }

    // 热更补丁加载失败：Python 初始化返回 error 时立刻弹模态弹窗，绝不带半加载状态继续使用
    var hotfixError by remember { mutableStateOf<String?>(null) }
    var hotfixFailCount by remember { mutableIntStateOf(0) }

    // 启动公告：静默后台拉取；命中且未「下次更新前不再弹出」时弹一次
    var notice by remember { mutableStateOf<NoticeData?>(null) }
    var noticeMute by remember { mutableStateOf(false) }

    /** 删除已下载的热更补丁目录（清除补丁的唯一落点；删除后必须重启）。 */
    fun clearHotfixDir() {
        File(Platform.configDir(), "hotfix").deleteRecursively()
    }

    /** 打开作品详情：同步记录来源，供详情页按源请求与隐藏 JM 专有动作。 */
    fun openAlbum(source: String, id: String, r18: Boolean = false, title: String = "") {
        val src = source.ifBlank { "jm" }
        val proceed = {
            // 只有「本次允许」放行的同一部作品能带着放行键进来，其余一律清掉
            if (sfw.allowedKey != "$src|$id") sfw.allowedKey = null
            albumSource = src
            albumId = id
            stack = stack + AppRoute.Album
        }
        if (sfw.isBlocked(src, id, r18)) {
            sfw.pending = SfwPending("$src|$id", title, onAllow = { proceed() })
        } else {
            proceed()
        }
    }

    /** 列表 / 历史里的作品条目点击：带上条目的来源、r18 与标题走统一详情入口。 */
    fun openAlbumItem(item: AlbumItem) {
        openAlbum(item.source.ifBlank { "jm" }, item.id, r18 = item.r18, title = item.name)
    }

    /** 打开榜单页：按来源与类别进入（Pixiv 主页的「查看更多」/ 禁漫日周月榜共用）。 */
    fun openRanking(source: String, kind: String, content: String) {
        sfw.allowedKey = null
        ranking.open(kind, source, content)
        stack = stack + AppRoute.Ranking
    }

    /** 打开画师主页：栈里只保留一份画师页，避免「画师 A → 作品 → 画师 B」返回时看到错位数据。 */
    fun openArtist(uid: String) {
        val id = uid.trim()
        if (id.isEmpty()) return
        sfw.allowedKey = null
        artist.open(id)
        stack = stack.filterNot { it == AppRoute.Artist || it == AppRoute.ArtistWorks } + AppRoute.Artist
    }

    /** 画师页「查看全部」：进入该画师的全部作品子页（标签筛选 + 加载更多）。 */
    fun openArtistWorks() {
        if (artist.uid.isBlank()) return
        stack = stack + AppRoute.ArtistWorks
    }

    /** 打开小说详情：栈里已有小说详情/阅读器先清掉，系列切换与相关推荐直达新作品详情。 */
    fun openNovel(id: String, r18: Boolean = false, title: String = "") {
        val target = id.trim()
        if (target.isEmpty()) return
        val proceed = {
            if (sfw.allowedKey != "pixiv|$target") sfw.allowedKey = null
            novelId = target
            novelTitle = title
            novelImmersive = false
            stack = stack.filterNot { it == AppRoute.NovelDetail || it == AppRoute.NovelReader } +
                AppRoute.NovelDetail
        }
        if (sfw.isBlocked("pixiv", target, r18)) {
            sfw.pending = SfwPending("pixiv|$target", title, onAllow = { proceed() })
        } else {
            proceed()
        }
    }

    /** 小说详情「开始阅读」：进入独立阅读器页。 */
    fun openNovelReader() {
        if (novelId.isBlank()) return
        if (sfw.allowedKey != "pixiv|$novelId") sfw.allowedKey = null
        novelImmersive = false
        stack = stack + AppRoute.NovelReader
    }

    /** 打开 Pixiv 系列页（Task 5.3）：kind=illust（插画/漫画）或 novel（小说）。 */
    fun openSeries(kind: String, id: String) {
        val sid = id.trim()
        if (sid.isEmpty()) return
        seriesKind = if (kind == "novel") "novel" else "illust"
        seriesId = sid
        stack = stack + AppRoute.Series
    }

    /** 打开作品独立评论页（Task 3.14）：kind=illust（插画/漫画）或 novel（小说）。 */
    fun openPixivComments(kind: String, workId: String) {
        val wid = workId.trim()
        if (wid.isEmpty()) return
        pixivCommentsKind = if (kind == "novel") "novel" else "illust"
        pixivCommentsWorkId = wid
        stack = stack + AppRoute.PixivComments
    }

    /** 阅读器里切上一话/下一话：只换当前小说，不新增栈层（返回回到新作品详情）。 */
    fun switchNovelInReader(id: String) {
        val target = id.trim()
        if (target.isEmpty()) return
        if (sfw.allowedKey != "pixiv|$target") sfw.allowedKey = null
        novelId = target
        novelTitle = ""
    }

    /** 记录 Pixiv 搜索历史并进入结果页（标签进入带标签页头；关键词默认插画 tab）。 */
    fun openPixivResults(keyword: String, category: String = MediaKind.ILLUST, fromTag: Boolean = false) {
        val word = keyword.trim()
        if (word.isEmpty()) return
        sfw.allowedKey = null
        pixivSearch.history = PixivSearchHistory.add(context, word)
        pixivSearch.input = word
        pixivResults.open(word, category, fromTag)
        stack = stack + AppRoute.PixivSearchResults
    }

    /** 结果页内点击相关标签：原地重新搜索，不重复压栈。 */
    fun switchPixivResultTag(tag: String) {
        val word = tag.trim()
        if (word.isEmpty()) return
        pixivSearch.history = PixivSearchHistory.add(context, word)
        pixivSearch.input = word
        pixivResults.open(word, pixivResults.category, true)
    }

    /** 落地页筛选映射到结果页类别：插画·漫画 → 插画 tab；小说 → 小说 tab；用户 → 用户 tab。 */
    fun openPixivResultsByFilter(keyword: String, filter: String) {
        val category = when (filter) {
            PixivSearchFilter.NOVEL -> MediaKind.NOVEL
            PixivSearchFilter.USER -> PIXIV_SEARCH_CATEGORY_USERS
            else -> MediaKind.ILLUST
        }
        openPixivResults(keyword, category, fromTag = false)
    }

    /** 直达详情校验失败：404 提示失效并留在当前页；其余按统一错误弹窗 / 原样提示处理。 */
    fun reportDirectSearchError(err: ApiResult.Err, retry: () -> Unit) {
        when {
            err.code == "not_found" -> Toast.makeText(
                context,
                R.string.pixiv_work_invalid,
                Toast.LENGTH_SHORT,
            ).show()

            isPixivDialogError(err) -> reportPixivError(err, retry)
            else -> Toast.makeText(
                context,
                err.message.ifBlank { err.code },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    /**
     * 落地页提交搜索：纯数字关键词按当前筛选直达详情接口
     * （插画·漫画 → `/ajax/illust/{id}`；小说 → `/ajax/novel/{id}`；用户 → `/ajax/user/{id}`），
     * 失效（404）提示「作品已失效或已删除」并留在当前页；其余走结果页。
     */
    fun submitPixivSearch(keyword: String, filter: String) {
        val word = keyword.trim()
        if (word.isEmpty()) return
        if (!isPixivIdKeyword(word)) {
            openPixivResultsByFilter(word, filter)
            return
        }
        if (pixivDirectBusy) return
        pixivDirectBusy = true
        scope.launch {
            try {
                when (filter) {
                    PixivSearchFilter.NOVEL -> when (val result = ApiBridge.novelDetail(word, "pixiv")) {
                        is ApiResult.Ok -> openNovel(word, result.value.isR18, result.value.title)
                        is ApiResult.Err -> reportDirectSearchError(result) {
                            submitPixivSearch(word, filter)
                        }
                    }

                    PixivSearchFilter.USER -> when (val result = ApiBridge.pixivArtistInfo(word)) {
                        is ApiResult.Ok -> openArtist(word)
                        is ApiResult.Err -> reportDirectSearchError(result) {
                            submitPixivSearch(word, filter)
                        }
                    }

                    else -> when (val result = ApiBridge.albumDetail(word, "pixiv")) {
                        is ApiResult.Ok -> openAlbum("pixiv", word, result.value.isR18, result.value.title)
                        is ApiResult.Err -> reportDirectSearchError(result) {
                            submitPixivSearch(word, filter)
                        }
                    }
                }
            } finally {
                pixivDirectBusy = false
            }
        }
    }

    /** 打开 Pixiv 搜索落地页（AppBar 搜索图标进入）。 */
    fun openPixivSearchLanding() {
        sfw.allowedKey = null
        pixivSearch.input = ""
        pixivSearch.typed = PixivTypedSuggest()
        stack = stack + AppRoute.PixivSearch
    }

    /** 结果页清空：有关联落地页就退回，否则用落地页替换当前结果页。 */
    fun clearPixivSearch() {
        pixivSearch.input = ""
        pixivSearch.typed = PixivTypedSuggest()
        if (stack.size >= 2 && stack[stack.size - 2] == AppRoute.PixivSearch) {
            stack = stack.dropLast(1)
        } else {
            stack = stack.dropLast(1) + AppRoute.PixivSearch
        }
    }

    /** 写入漫画阅读进度（Task 2.17 继续阅读）：在线与本地都按 source|albumId 记页码/总页数。 */
    fun saveMangaProgress(source: ReaderSource, page: Int) {
        val albumId = source.albumId
        if (albumId.isBlank() || source.pageCount <= 0) return
        val target = page.coerceIn(0, source.pageCount - 1)
        scope.launch {
            ApiBridge.progressSave(
                source = source.source.ifBlank { "jm" },
                kind = "manga",
                albumId = albumId,
                page = target,
                total = source.pageCount,
                name = source.name,
                online = source.online,
                localPath = source.localPath,
                r18 = source.isR18,
            )
        }
    }

    /** 关掉阅读会话：先记下离开时的页码（继续阅读），再清状态并让 Python 释放句柄。 */
    fun closeReader() {
        readerMetaOpen = false
        val source = reader.source
        if (source == null) return
        val page = if (reader.vertical) {
            reader.listState.firstVisibleItemIndex
        } else {
            reader.pagerState.currentPage
        }
        val handle = reader.handle
        saveMangaProgress(source, page)
        reader.reset()
        scope.launch { ApiBridge.readerClose(handle) }
    }

    /** 点标题看文件 / 本子资料：与资源管理器的元数据弹窗同一组字段。 */
    fun openReaderMeta() {
        val handle = reader.handle
        if (handle.isEmpty()) return
        readerMetaOpen = true
        readerMeta = null
        readerMetaError = null
        readerMetaLoading = true
        scope.launch {
            when (val result = ApiBridge.readerMeta(handle)) {
                is ApiResult.Ok -> readerMeta = result.value
                is ApiResult.Err -> readerMetaError = result.message
            }
            readerMetaLoading = false
        }
    }

    /** 返回上一级；离开阅读器时顺手释放会话。 */
    fun popPage() {
        if (stack.size <= 1) return
        val leaving = stack.last()
        stack = stack.dropLast(1)
        if (leaving == AppRoute.Settings) settingsCategory = null
        // 离开详情页即清掉「本次允许」；详情 ↔ 自己的阅读器之间来回不失效
        if (leaving == AppRoute.Album || leaving == AppRoute.NovelDetail) sfw.allowedKey = null
        if (leaving == AppRoute.Reader) closeReader()
        if (leaving == AppRoute.NovelReader) novelImmersive = false
        // 小说页全部退栈后清掉标题，避免顶栏残留上一本小说名
        if (stack.none { it == AppRoute.NovelDetail || it == AppRoute.NovelReader }) {
            novelTitle = ""
            novelImmersive = false
        }
    }

    /**
     * 打开阅读器（由资源管理器 / 本子详情页 / 继续阅读把已就绪的会话交进来）。
     * [jumpTo] 为上次阅读页（0 起）；打开即写入一条进度（Task 2.17 主人裁决⑦）。
     */
    fun openReader(source: ReaderSource, jumpTo: Int? = null) {
        if (sfw.allowedKey != "${source.source.ifBlank { "jm" }}|${source.albumId}") {
            sfw.allowedKey = null
        }
        reader.open(source)
        val target = (jumpTo ?: 0).coerceIn(0, (source.pageCount - 1).coerceAtLeast(0))
        reader.pendingJump = target
        stack = stack + AppRoute.Reader
        saveMangaProgress(source, target)
    }

    /** 继续阅读点漫画条目：在线发起阅读会话 / 本地用记录路径重开，失败保留列表并提示。 */
    fun openContinueItem(item: ShelfItem) {
        val src = item.source.ifBlank { "jm" }
        val key = "$src|${item.id}"
        val proceed = {
            if (sfw.allowedKey != key) sfw.allowedKey = null
            if (item.kind == "novel") {
                // 小说直接进小说阅读器上次位置（NovelReaderPrefs 已保存百分比）
                novelId = item.id
                novelTitle = item.name
                novelImmersive = false
                stack = stack + AppRoute.NovelReader
            } else {
                scope.launch {
                    val result = if (item.online) {
                        ApiBridge.readerOpenOnline(item.id, item.source)
                    } else if (item.localPath.isNotBlank()) {
                        ApiBridge.readerOpenLocal(item.localPath)
                    } else {
                        ApiResult.Err(context.getString(R.string.continue_open_failed, item.name))
                    }
                    when (result) {
                        is ApiResult.Ok -> {
                            val source = result.value
                            if (source == null) {
                                Toast.makeText(
                                    context,
                                    context.getString(
                                        R.string.continue_open_failed,
                                        context.getString(R.string.reader_empty),
                                    ),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                openReader(source, jumpTo = item.page)
                            }
                        }

                        is ApiResult.Err -> {
                            // Pixiv 在线本子：四类错误走统一错误回退弹窗，重试即重新打开该条目
                            val shown = src == "pixiv" &&
                                errorCenter.report(result) { openContinueItem(item) }
                            if (!shown) {
                                Toast.makeText(
                                    context,
                                    context.getString(R.string.continue_open_failed, result.message),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    }
                }
            }
        }
        if (sfw.isBlocked(src, item.id, item.r18)) {
            sfw.pending = SfwPending(key, item.name, onAllow = { proceed() })
        } else {
            proceed()
        }
    }

    /** 待读条目点击：按来源与作品类型进对应详情页（小说 / 插画漫画）。 */
    fun openLaterItem(item: ShelfItem) {
        val src = item.source.ifBlank { "jm" }
        if (src == "pixiv" && item.kind == MediaKind.NOVEL) {
            openNovel(item.id, r18 = item.r18, title = item.name)
        } else {
            openAlbum(src, item.id, r18 = item.r18, title = item.name)
        }
    }

    // 通知运行时权限（API 33+）：下载前台服务的进度通知需要它。
    // 服务本身在权限缺失时仍能启动（通知只是不显示），所以这里只是首次启动顺带申请一次。
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }
    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        val config = ApiBridge.loadConfig()
        val app = config.optJSONObject("config")?.optJSONObject("app")
        val mode = app?.optString("theme_mode")
        if (mode != null && mode in ThemeMode.all) {
            themeMode = mode
            AppTheme.save(context, mode)
        }
        // Pixiv SFW：读 providers.pixiv.sfw（旧配置缺字段视为关闭）
        val pixivConf = config.optJSONObject("config")?.optJSONObject("providers")
            ?.optJSONObject("pixiv")
        sfw.enabled = pixivConf?.optBoolean("sfw", false) == true
        // 自动更新：等界面完全起来（并给冷启动的 Python 预热让路）后再检查；
        // 无更新或出错都保持静默，只有真的发现新版本才弹窗。
        if (app?.optBoolean("auto_update", false) == true) {
            delay(AUTO_UPDATE_DELAY_MS)
            val channel = app.optString("update_channel").ifEmpty { Updater.CHANNEL_STABLE }
            updateCenter.check(channel, manual = false)
        }
    }

    // 内容源能力清单：供探索页来源胶囊渲染（失败时 UI 用内置「禁漫 / Pixiv」兜底）
    LaunchedEffect(Unit) {
        when (val result = ApiBridge.providersState()) {
            is ApiResult.Ok -> providers = result.value
            is ApiResult.Err -> Unit
        }
    }

    // 加载源：界面完全起来后静默测一次所有候选源，把延迟最低的设为当前节点。
    // 失败静默（界面照旧用内置域名顺序），用户打开切换弹窗时还能手动测一次。
    LaunchedEffect(Unit) {
        delay(AUTO_UPDATE_DELAY_MS)
        ApiBridge.sourceRefresh()
    }

    // 热更补丁加载失败：读 Python 启动结果，error 时立刻弹模态弹窗（只有重试 / 清除补丁）
    LaunchedEffect(Unit) {
        val info = ApiBridge.startupInfo()
        if (info.optString("hotfix_status") == "error") {
            hotfixError = info.optString("hotfix_error").ifEmpty { "unknown error" }
            hotfixFailCount = info.optInt("hotfix_fail_count")
        }
    }

    // 启动即用本地账号记录预热 Pixiv 登录态缓存（纯本地，不发网络请求）
    LaunchedEffect(Unit) { PixivSession.hydrateLocal() }

    // 启动公告：静默后台拉取；命中且未「下次更新前不再弹出」时提示一次
    LaunchedEffect(Unit) {
        delay(AUTO_UPDATE_DELAY_MS)
        val fetched = withContext(Dispatchers.IO) { NoticeCenter.fetch() } ?: return@LaunchedEffect
        // 静音判定按 epoch 秒比对：相同 → 不弹；不同（含未设置）→ 照常弹
        if (NoticeCenter.mutedTs(context) != fetched.epochSeconds) {
            notice = fetched
        }
    }

    // 队列快照刷新：进入下载 / 任务页时先拉一次，之后跟着队列变更刷新。
    //
    // 【性能要点】这里**不要**在组合函数里读 `QueueBridge.revision`（例如
    // `collectAsState()`）——那等于让整个外壳（Scaffold + 当前页面）每 300ms 重组一次，
    // 下载时操作会明显发滞。用 `collect` 的**副作用**触发刷新：只有真正读了
    // `queue.*` 的组件才会重组。
    LaunchedEffect(current) {
        if (current == AppRoute.Download || current == AppRoute.Tasks) {
            queue.refresh()
            QueueBridge.revision.collect { queue.refresh() }
        }
    }

    // 评论预热：首次进入任意本子详情页时，后台先把「网页端」会话建好。
    //
    // 评论只有网页端实现支持，首次要解析网页域名再登录握手（实测要好几秒）；预热之后
    // 用户点「发表评论」几乎是即时返回，不会再出现「按钮灰很久」。整次运行只做一次，
    // 且失败静默（真发评论时还会再走一次同样的流程）。
    var commentWarmed by remember { mutableStateOf(false) }
    LaunchedEffect(current) {
        if (current != AppRoute.Album || commentWarmed) return@LaunchedEffect
        commentWarmed = true
        ApiBridge.commentWarmup()
    }

    // 换了账号（登录 / 切换 / 退出 / 清空）就让收藏列表页作废，下次进入重新拉取
    LaunchedEffect(account.profile?.username) {
        favorite.reset()
    }

    /** 批量把 Pixiv 插画/漫画加入下载队列（只提交选中项，遵守 SFW 三选窗）。 */
    fun enqueuePixivBatch(items: List<AlbumItem>) {
        if (items.isEmpty()) return
        val mode = if (download.mergeChapters) DownloadMode.MERGE else DownloadMode.SEPARATE
        scope.launch {
            val jobs = items.map { DownloadJob(albumId = it.id, mode = mode, source = "pixiv") }
            when (val result = ApiBridge.queueEnqueue(jobs)) {
                is ApiResult.Ok -> {
                    val added = result.value.added
                    if (added.isNotEmpty()) {
                        queue.setStatus(R.string.status_task_enqueued, StatusKind.OK, added.size.toString())
                    } else {
                        queue.setStatus(
                            R.string.status_task_duplicated,
                            StatusKind.ERR,
                            result.value.duplicated.distinct().joinToString(", "),
                        )
                    }
                    batch.clear()
                    queue.refresh()
                }

                is ApiResult.Err -> {
                    queue.setStatus(R.string.status_error_hint, StatusKind.ERR, result.message)
                }
            }
        }
    }

    /** 「加入下载队列」按钮：选中项含 R18 且 SFW 开启时先走与单条入队一致的三选窗。 */
    fun requestBatchEnqueue() {
        val items = batch.items()
        if (items.isEmpty()) return
        val blocked = items.count { it.source == "pixiv" && it.r18 }
        val proceed = { enqueuePixivBatch(items) }
        if (blocked > 0 && sfw.enabled) {
            sfw.pending = SfwPending(
                key = "pixiv-batch|${items.joinToString(",") { it.id }}",
                title = context.getString(R.string.pixiv_batch_r18_title, blocked),
                onAllow = proceed,
            )
        } else {
            proceed()
        }
    }

    /** 批量书签（Task 3.11.3 裁决）：对选中插画/漫画添加公开无标签书签；已书签跳过；未登录走统一登录弹窗后重试。 */
    fun requestBatchBookmark() {
        val items = batch.items()
        if (items.isEmpty() || batchBookmarkBusy) return
        val bookmarkedKeys = workStates.data.bookmarked
        val sfwOn = sfw.enabled
        val targets = items.filterNot { sfwOn && it.source == "pixiv" && it.r18 }
        val skippedSfw = items.size - targets.size
        val toAdd = targets.filterNot { "pixiv|${it.id}" in bookmarkedKeys }
        val skipped = skippedSfw + (targets.size - toAdd.size)
        fun showDone(added: Int, skippedCount: Int) {
            Toast.makeText(
                context,
                context.getString(R.string.pixiv_batch_bookmark_done, added, skippedCount),
                Toast.LENGTH_SHORT,
            ).show()
        }
        if (toAdd.isEmpty()) {
            showDone(0, skipped)
            batch.clear()
            return
        }
        batchBookmarkBusy = true
        scope.launch {
            var added = 0
            var lastError: ApiResult.Err? = null
            for (item in toAdd) {
                val kind = if (item.kind == MediaKind.MANGA) "manga" else "illust"
                when (val result = ApiBridge.pixivBookmarkAdd(kind, item.id)) {
                    is ApiResult.Ok -> added += 1
                    is ApiResult.Err -> {
                        lastError = result
                        break
                    }
                }
            }
            batchBookmarkBusy = false
            val err = lastError
            if (err != null) {
                scope.launch { workStates.refresh() }
                if (isPixivDialogError(err)) {
                    reportPixivError(err) {
                        scope.launch {
                            workStates.refresh()
                            requestBatchBookmark()
                        }
                    }
                } else {
                    Toast.makeText(
                        context,
                        context.getString(
                            R.string.pixiv_batch_bookmark_failed,
                            err.message.ifBlank { err.code },
                        ),
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            } else {
                showDone(added, skipped + (toAdd.size - added))
                batch.clear()
                scope.launch { workStates.refresh() }
            }
        }
    }

    BackHandler(
        enabled = stack.size > 1 || (current == AppRoute.Settings && settingsCategory != null),
    ) {
        if (current == AppRoute.Settings && settingsCategory != null) {
            settingsCategory = null
        } else {
            popPage()
        }
    }

    // edge-to-edge 下系统栏图标明暗跟随应用主题（而非只跟随系统）
    val darkTheme = isDarkTheme(themeMode, isSystemInDarkTheme())
    val windowView = LocalView.current
    LaunchedEffect(darkTheme) {
        ViewCompat.getWindowInsetsController(windowView)?.let { controller ->
            controller.isAppearanceLightStatusBars = !darkTheme
            controller.isAppearanceLightNavigationBars = !darkTheme
        }
    }

    CompositionLocalProvider(LocalSfw provides sfw, LocalPixivBatch provides batch) {
    Jm2pdfTheme(themeMode) {
        Scaffold(
            topBar = {
                // 阅读器沉浸式：顶栏也收起，画面铺满整屏（点画面可再唤出）
                if (!(current == AppRoute.Reader && reader.immersive) &&
                    !(current == AppRoute.NovelReader && novelImmersive)
                ) {
                    TopAppBar(
                        title = {
                            // 阅读器用本子名当标题：字号收小（默认 titleLarge 在窄屏上放不下长标题），
                            // 点一下看文件 / 本子资料
                            val name = reader.source?.name.orEmpty()
                            when {
                                current == AppRoute.Reader && name.isNotEmpty() -> Text(
                                    text = name,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.clickable { openReaderMeta() },
                                )

                                // 搜索页标题显示当前关键词，一眼看清搜的是什么
                                current == AppRoute.Search && search.keyword.isNotEmpty() -> Text(
                                    text = search.keyword,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )

                                current == AppRoute.PixivSearchResults &&
                                    pixivResults.keyword.isNotEmpty() -> Text(
                                    text = pixivResults.keyword,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )

                                // 小说阅读器 / 小说详情用小说标题当顶栏标题（取不到时退回通用标题）
                                (current == AppRoute.NovelReader || current == AppRoute.NovelDetail) &&
                                    novelTitle.isNotEmpty() -> Text(
                                    text = novelTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )

                                // Pixiv 详情按来源设计标题，不再套用禁漫的「本子详情」
                                current == AppRoute.Album && albumSource == "pixiv" -> Text(
                                    text = stringResource(R.string.pixiv_work_detail_title),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )

                                // 设置二级分类页：顶栏显示分类名（一级首页仍显示「设置」）
                                current == AppRoute.Settings && settingsCategory != null -> Text(
                                    text = stringResource(settingsCategory!!.titleRes),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )

                                else -> Text(stringResource(current.titleRes))
                            }
                        },
                        navigationIcon = {
                            if (stack.size > 1 || settingsCategory != null) {
                                IconButton(onClick = {
                                    if (current == AppRoute.Settings && settingsCategory != null) {
                                        settingsCategory = null
                                    } else {
                                        popPage()
                                    }
                                }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_arrow_back),
                                        contentDescription = stringResource(R.string.btn_back),
                                    )
                                }
                            }
                        },
                        actions = {
                            // Pixiv 探索主页：顶栏搜索入口 + 筛选图标菜单（SFW / 隐藏已下载收入其中）
                            if (current == AppRoute.Explore && exploreSource == "pixiv") {
                                IconButton(onClick = { pixivFilterOpen = true }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_tune),
                                        contentDescription = stringResource(R.string.pixiv_explore_options),
                                    )
                                }
                                IconButton(onClick = { openPixivSearchLanding() }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_search),
                                        contentDescription = stringResource(R.string.btn_search),
                                    )
                                }
                            }
                            if (current == AppRoute.Account) {
                                // 顶栏右侧：同步（云朵，不带文字无底框）在设置齿轮左侧
                                IconButton(onClick = { stack = stack + AppRoute.Sync }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_cloud),
                                        contentDescription = stringResource(R.string.sync_title),
                                    )
                                }
                                IconButton(onClick = {
                                    settingsCategory = null
                                    stack = stack + AppRoute.Settings
                                }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_settings),
                                        contentDescription = stringResource(R.string.settings_title),
                                    )
                                }
                            }
                            if (current == AppRoute.Reader) {
                                // 左边「打开书签」（多个书签的图标），右边「阅读设置」（小齿轮）；
                                // 两者都是独立页面（压栈），返回键逐级退回阅读器
                                IconButton(onClick = { stack = stack + AppRoute.Bookmarks }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_bookmarks),
                                        contentDescription = stringResource(R.string.reader_bookmarks_title),
                                    )
                                }
                                IconButton(onClick = { stack = stack + AppRoute.ReaderSettings }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_settings),
                                        contentDescription = stringResource(R.string.reader_settings_title),
                                    )
                                }
                            }
                            if (current == AppRoute.NovelReader) {
                                // 第三轮：小说阅读器顶栏右上角齿轮 → 独立小说阅读设置页（背景/字号/行距）
                                IconButton(onClick = { stack = stack + AppRoute.NovelReaderSettings }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_settings),
                                        contentDescription = stringResource(R.string.novel_reader_settings_title),
                                    )
                                }
                            }
                            // 切换加载源：资源管理器除外；阅读相关页面只在看在线本子时显示
                            if (showsSourceButton(current, reader, exploreSource, albumSource, ranking.source)) {
                                IconButton(onClick = { sourceOpen = true }) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_bolt),
                                        contentDescription = stringResource(R.string.source_switch),
                                    )
                                }
                            }
                        },
                    )
                }
            },
            bottomBar = {
                // 二级压栈页面一律隐藏底栏（仅四个主 tab 显示）；多选操作条在任意允许页面保留
                val showNavBar = stack.size == 1 && current in AppRoute.tabs
                if (showNavBar || batch.selecting) {
                    Column {
                        // Task 4.7.3 批量入队操作条（多选模式才显示）
                        if (batch.selecting) {
                            PixivBatchBar(
                                selectedCount = batch.selected.size,
                                onEnqueue = { requestBatchEnqueue() },
                                onCancel = { batch.clear() },
                                onBookmark = { requestBatchBookmark() },
                                bookmarking = batchBookmarkBusy,
                            )
                        }
                        if (showNavBar) {
                            NavigationBar {
                                AppRoute.tabs.forEach { tab ->
                                    NavigationBarItem(
                                        selected = current == tab,
                                        onClick = {
                                            sfw.allowedKey = null
                                            if (tab == AppRoute.Explorer) explorer.loaded = false
                                            stack = listOf(tab)
                                        },
                                        icon = {
                                            Icon(
                                                painter = painterResource(tabIconRes(tab)),
                                                contentDescription = null,
                                            )
                                        },
                                        label = { Text(stringResource(tab.titleRes)) },
                                    )
                                }
                            }
                        }
                    }
                }
            },
        ) { padding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .imePadding()
            ) {
                when (current) {
                    AppRoute.Explore -> ExploreHubScreen(
                        providers = providers,
                        selectedSource = exploreSource,
                        onSelectSource = { exploreSource = it },
                        jmContent = {
                            ExploreScreen(
                                state = explore,
                                onOpenAlbum = { id -> openAlbum("jm", id) },
                                // 主页只做榜单入口（保持 SFW），进入榜单页才拉取内容
                                onOpenRanking = { kind -> openRanking("jm", kind, "illust") },
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                        pixivContent = {
                            PixivExploreScreen(
                                state = pixivExplore,
                                onOpenAlbum = { id -> openAlbum("pixiv", id) },
                                onOpenNovel = { id -> openNovel(id) },
                                onOpenRanking = { content -> openRanking("pixiv", "day", content) },
                                onOpenTagSearch = { tag, category ->
                                    openPixivResults(tag, category, fromTag = true)
                                },
                                modifier = Modifier.fillMaxSize(),
                                workStates = workStates.data,
                                hideDownloaded = hideDownloaded,
                                onToggleHideDownloaded = onToggleHideDownloaded,
                                sfwEnabled = sfw.enabled,
                                onToggleSfw = { sfw.updateEnabled(!sfw.enabled) },
                                onPixivError = reportPixivError,
                            )
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.Album -> AlbumScreen(
                        albumId = albumId,
                        source = albumSource,
                        cache = pageCache,
                        queue = queue,
                        // 下载选项只在下载页真正加载过之后才落盘：否则会把默认值覆盖到用户配置上
                        saveDownloadConf = {
                            if (download.loaded) ApiBridge.updateConfig(download.confPatch())
                        },
                        // 单章节本子直接下载时用下载页的「合并所有章节」开关决定模式
                        mergeMode = { download.mergeChapters },
                        onAddToDownloadList = { id ->
                            val ids = parseIds(download.idsText)
                            if (!ids.contains(id)) {
                                download.idsText = (ids + id).joinToString(", ")
                            }
                        },
                        // 标签 / 作者 / 角色跳「对应类型」的搜索（不用「全部」）
                        onOpenTypedSearch = { mode, keyword ->
                            search.open(mode, keyword)
                            stack = stack + AppRoute.Search
                        },
                        onOpenReader = { openReader(it) },
                        onPixivTag = { tag, category ->
                            openPixivResults(tag, category, fromTag = true)
                        },
                        onOpenRelatedAlbum = { id -> openAlbum("pixiv", id) },
                        onOpenArtist = { uid -> openArtist(uid) },
                        onOpenSeries = { id -> openSeries("illust", id) },
                        modifier = Modifier.fillMaxSize(),
                        workStates = workStates.data,
                        hideDownloaded = hideDownloaded,
                        onSfwBlockedCancel = { popPage() },
                        onPixivError = reportPixivError,
                        onLocalStatesChanged = {
                            scope.launch { workStates.refresh() }
                            invalidatePixivListCaches()
                        },
                        onOpenComments = { kind, id -> openPixivComments(kind, id) },
                    )

                    AppRoute.Artist -> ArtistScreen(
                        state = artist,
                        allWorks = false,
                        onOpenAlbum = { id -> openAlbum("pixiv", id) },
                        onOpenAllWorks = { openArtistWorks() },
                        modifier = Modifier.fillMaxSize(),
                        workStates = workStates.data,
                        hideDownloaded = hideDownloaded,
                        onToggleHideDownloaded = onToggleHideDownloaded,
                        onPixivError = reportPixivError,
                        onOpenFollowing = {
                            // Task 3.9：画师页「N 已关注」→ 该画师的关注列表（主人裁决 2026-12-25 接通）
                            pixivUserList.open(uid = artist.uid, kind = "following")
                            stack = stack + AppRoute.PixivFollowing
                        },
                    )

                    AppRoute.ArtistWorks -> ArtistScreen(
                        state = artist,
                        allWorks = true,
                        onOpenAlbum = { id -> openAlbum("pixiv", id) },
                        onOpenAllWorks = {},
                        modifier = Modifier.fillMaxSize(),
                        workStates = workStates.data,
                        hideDownloaded = hideDownloaded,
                        onToggleHideDownloaded = onToggleHideDownloaded,
                        onPixivError = reportPixivError,
                        onOpenFollowing = {
                            pixivUserList.open(uid = artist.uid, kind = "following")
                            stack = stack + AppRoute.PixivFollowing
                        },
                    )

                    AppRoute.NovelDetail -> NovelDetailScreen(
                        novelId = novelId,
                        cache = pageCache,
                        onOpenReader = { openNovelReader() },
                        onOpenNovel = { id -> openNovel(id) },
                        onOpenArtist = { uid -> openArtist(uid) },
                        onOpenSeries = { id -> openSeries("novel", id) },
                        onPixivTag = { tag, category ->
                            openPixivResults(tag, category, fromTag = true)
                        },
                        onTitleChange = { novelTitle = it },
                        modifier = Modifier.fillMaxSize(),
                        workStates = workStates.data,
                        hideDownloaded = hideDownloaded,
                        onSfwBlockedCancel = { popPage() },
                        onPixivError = reportPixivError,
                        onLocalStatesChanged = {
                            scope.launch { workStates.refresh() }
                            invalidatePixivListCaches()
                        },
                        onOpenComments = { kind, id -> openPixivComments(kind, id) },
                    )

                    AppRoute.NovelReader -> NovelReaderScreen(
                        novelId = novelId,
                        cache = pageCache,
                        immersive = novelImmersive,
                        onToggleImmersive = { novelImmersive = !novelImmersive },
                        onOpenNovel = { id -> switchNovelInReader(id) },
                        onTitleChange = { novelTitle = it },
                        modifier = Modifier.fillMaxSize(),
                        styleState = novelStyle,
                        onSfwBlockedCancel = { popPage() },
                        onPixivError = reportPixivError,
                    )

                    // 第三轮：小说阅读器顶栏齿轮 → 独立「小说阅读设置」页（背景/字号/行距）
                    AppRoute.NovelReaderSettings -> NovelReaderSettingsScreen(
                        style = novelStyle,
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Task 5.3：Pixiv 系列页（入口=作品 / 小说详情页「查看系列」）
                    AppRoute.Series -> SeriesScreen(
                        kind = seriesKind,
                        seriesId = seriesId,
                        onOpenAlbum = { id, r18, title -> openAlbum("pixiv", id, r18, title) },
                        onOpenNovel = { id -> openNovel(id) },
                        onOpenArtist = { uid -> openArtist(uid) },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.Download -> DownloadScreen(
                        state = download,
                        queue = queue,
                        onOpenTasks = { stack = stack + AppRoute.Tasks },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.Tasks -> TasksScreen(
                        queue = queue,
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.Account -> AccountScreen(
                        state = account,
                        onOpenJmAccount = { stack = stack + AppRoute.JmAccount },
                        onOpenPixivAccount = { stack = stack + AppRoute.PixivUserHome },
                        onOpenTagFavorites = {
                            tagFavorite.reset()
                            stack = stack + AppRoute.TagFavorite
                        },
                        onOpenHistory = {
                            history.reset()
                            stack = stack + AppRoute.History
                        },
                        // 账号中心预览的 tag 双选：JM 走「全部」搜索；Pixiv 走标签结果页
                        onOpenJmTagSearch = { tag ->
                            search.open("all", tag)
                            stack = stack + AppRoute.Search
                        },
                        onOpenPixivTagSearch = { tag ->
                            openPixivResults(tag, MediaKind.ILLUST, fromTag = true)
                        },
                        // Task 2.17：继续阅读 / 待读 折叠菜单 + 完整页
                        onOpenContinueReading = { stack = stack + AppRoute.ContinueReading },
                        onOpenLater = { stack = stack + AppRoute.Later },
                        onContinueItem = { openContinueItem(it) },
                        onLaterItem = { openLaterItem(it) },
                        onOpenAlbumItem = { openAlbumItem(it) },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Task 3.5：JMComic 来源详情页（原账号页 JM 内容；本地数据已移至账号中心主屏）
                    AppRoute.JmAccount -> JmAccountScreen(
                        state = account,
                        onOpenAlbum = { id -> openAlbum("jm", id) },
                        onOpenFavorites = { stack = stack + AppRoute.Favorite },
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Task 3.6：Pixiv 个人首页（账号中心 Pixiv 来源卡详情子页）
                    AppRoute.PixivUserHome -> PixivUserHomeScreen(
                        onOpenArtist = { uid -> openArtist(uid) },
                        onOpenNewWorks = {
                            // Task 3.10：#23 跨页复用——同入口已有结果时直接复用，失效后再重载
                            pixivNewWorks.open()
                            stack = stack + AppRoute.PixivNewWorks
                        },
                        onOpenCollection = {
                            // 收藏 = 服务端书签页（插画·漫画 / 小说两个分段）
                            pixivBookmarks.open(MediaKind.ILLUST)
                            stack = stack + AppRoute.PixivBookmarks
                        },
                        onOpenBookmarks = {
                            // 书签 = 官方しおり（novel marker）页
                            stack = stack + AppRoute.PixivNovelMarkers
                        },
                        onOpenFollowing = {
                            // Task 3.9：个人首页「关注」→ 当前登录用户的关注列表
                            pixivUserList.open(uid = "", kind = "following")
                            stack = stack + AppRoute.PixivFollowing
                        },
                        onOpenFollowers = {
                            // Task 3.9：个人首页「粉丝」→ 当前登录用户的粉丝列表
                            pixivUserList.open(uid = "", kind = "followers")
                            stack = stack + AppRoute.PixivFollowers
                        },
                        onOpenLocalHistory = {
                            // 本地浏览记录过滤页：预置来源筛选 Pixiv
                            history.reset()
                            history.sourceFilter = "pixiv"
                            stack = stack + AppRoute.History
                        },
                        onOpenLogin = { stack = stack + AppRoute.WebLogin },
                        onSubmitClick = {
                            // 裁决（2026-12-25）：投稿作品不跳外链，仅提示去 Pixiv 官方渠道投稿
                            Toast.makeText(
                                context,
                                R.string.pixiv_user_submit_hint,
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        modifier = Modifier.fillMaxSize(),
                        onPixivError = reportPixivError,
                    )

                    // Task 3.7：Pixiv 服务端收藏页（顶部「插画·漫画 / 小说」分段；「书签」见上方 PixivNovelMarkers）
                    AppRoute.PixivBookmarks -> PixivBookmarksScreen(
                        state = pixivBookmarks,
                        onOpenAlbum = { id, r18, title -> openAlbum("pixiv", id, r18, title) },
                        onOpenNovel = { id -> openNovel(id) },
                        onOpenLogin = { stack = stack + AppRoute.WebLogin },
                        modifier = Modifier.fillMaxSize(),
                        workStates = workStates.data,
                        // 首屏加载后会写入服务端已书签缓存，这里再刷一次本地状态让「已收藏」角标生效
                        onBookmarksLoaded = { scope.launch { workStates.refresh() } },
                        onPixivError = reportPixivError,
                        onOpenTagManage = {
                            bookmarkTagKind = pixivBookmarks.kind
                            stack = stack + AppRoute.PixivBookmarkTags
                        },
                    )

                    // 第三轮：个人首页「书签」→ 官方しおり（novel marker）页
                    AppRoute.PixivNovelMarkers -> PixivNovelMarkersScreen(
                        onOpenNovel = { id -> openNovel(id) },
                        onOpenLogin = { stack = stack + AppRoute.WebLogin },
                        modifier = Modifier.fillMaxSize(),
                        onPixivError = reportPixivError,
                    )

                    // Task 3.11.2：书签标签管理页（书签页「管理 ›」入口）
                    AppRoute.PixivBookmarkTags -> PixivBookmarkTagManageScreen(
                        kind = bookmarkTagKind,
                        modifier = Modifier.fillMaxSize(),
                        onChanged = {
                            pixivBookmarks.reset(bookmarkTagKind)
                            scope.launch { workStates.refresh() }
                        },
                        onPixivError = reportPixivError,
                    )

                    // Task 3.14：作品独立评论页（插画/漫画/小说详情「查看更多」入口）
                    AppRoute.PixivComments -> PixivCommentsScreen(
                        kind = pixivCommentsKind,
                        workId = pixivCommentsWorkId,
                        modifier = Modifier.fillMaxSize(),
                        onPixivError = reportPixivError,
                        cache = pageCache,
                    )

                    // Task 3.8：Pixiv 服务端收藏页（个人首页「收藏」入口的二级页）
                    AppRoute.PixivCollection -> PixivCollectionScreen(
                        state = pixivCollection,
                        onOpenAlbum = { id, r18, title -> openAlbum("pixiv", id, r18, title) },
                        onOpenNovel = { id -> openNovel(id) },
                        onOpenLogin = { stack = stack + AppRoute.WebLogin },
                        modifier = Modifier.fillMaxSize(),
                        workStates = workStates.data,
                        onPixivError = reportPixivError,
                    )

                    // Task 3.9：Pixiv 关注 / 粉丝列表（个人首页入口 uid 为空=自已，画师页「N 已关注」入口传画师 uid）
                    AppRoute.PixivFollowing, AppRoute.PixivFollowers -> UserListScreen(
                        state = pixivUserList,
                        onOpenArtist = { uid -> openArtist(uid) },
                        onOpenWork = { thumb ->
                            if (thumb.kind == "novel") openNovel(thumb.id)
                            else openAlbum("pixiv", thumb.id, thumb.r18, thumb.title)
                        },
                        onOpenLogin = { stack = stack + AppRoute.WebLogin },
                        modifier = Modifier.fillMaxSize(),
                        onPixivError = reportPixivError,
                    )

                    // Task 3.10：Pixiv 新作关注流（个人首页「新作」入口的二级页）
                    AppRoute.PixivNewWorks -> PixivNewWorksScreen(
                        state = pixivNewWorks,
                        onOpenAlbum = { id, r18, title -> openAlbum("pixiv", id, r18, title) },
                        onOpenNovel = { id -> openNovel(id) },
                        onOpenLogin = { stack = stack + AppRoute.WebLogin },
                        modifier = Modifier.fillMaxSize(),
                        workStates = workStates.data,
                        onPixivError = reportPixivError,
                    )

                    AppRoute.ContinueReading -> ContinueReadingScreen(
                        onOpenItem = { openContinueItem(it) },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.Later -> LaterScreen(
                        onOpenItem = { openLaterItem(it) },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.Favorite -> FavoriteScreen(
                        state = favorite,
                        onOpenAlbum = { id -> openAlbum("jm", id) },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.Search -> SearchScreen(
                        state = search,
                        onOpenAlbum = { id -> openAlbum("jm", id) },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.PixivSearch -> PixivSearchScreen(
                        state = pixivSearch,
                        onSearchKeyword = { word, filter ->
                            submitPixivSearch(word, filter)
                        },
                        onSearchTag = { tag, category ->
                            openPixivResults(tag, category, fromTag = true)
                        },
                        onOpenAlbum = { id -> openAlbum("pixiv", id) },
                        modifier = Modifier.fillMaxSize(),
                        workStates = workStates.data,
                        hideDownloaded = hideDownloaded,
                        onPixivError = reportPixivError,
                    )

                    AppRoute.PixivSearchResults -> SearchResultsScreen(
                        state = pixivResults,
                        onOpenAlbum = { id -> openAlbum("pixiv", id) },
                        onOpenNovel = { id -> openNovel(id) },
                        onClear = { clearPixivSearch() },
                        onSwitchTag = { tag -> switchPixivResultTag(tag) },
                        // Task 2.13 画师页接通
                        onOpenArtist = { uid, _ -> openArtist(uid) },
                        modifier = Modifier.fillMaxSize(),
                        workStates = workStates.data,
                        hideDownloaded = hideDownloaded,
                        onToggleHideDownloaded = onToggleHideDownloaded,
                        onPixivError = reportPixivError,
                    )

                    AppRoute.Ranking -> RankingScreen(
                        state = ranking,
                        onOpenAlbum = { source, id -> openAlbum(source, id) },
                        onOpenNovel = { id -> openNovel(id) },
                        providers = providers,
                        modifier = Modifier.fillMaxSize(),
                        workStates = workStates.data,
                        hideDownloaded = hideDownloaded,
                        onToggleHideDownloaded = onToggleHideDownloaded,
                        onPixivError = reportPixivError,
                    )

                    AppRoute.TagFavorite -> TagFavoriteScreen(
                        state = tagFavorite,
                        // 双选：禁漫走「全部」搜索；Pixiv 走标签结果页（互不覆盖，不做聚合 C）
                        onSearchJm = { tag ->
                            search.open("all", tag)
                            stack = stack + AppRoute.Search
                        },
                        onSearchPixiv = { tag ->
                            openPixivResults(tag, MediaKind.ILLUST, fromTag = true)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.History -> HistoryScreen(
                        state = history,
                        onOpenAlbum = { id -> openAlbum("jm", id) },
                        onOpenAlbumItem = { openAlbumItem(it) },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.Explorer -> ExplorerScreen(
                        state = explorer,
                        onOpenReader = { openReader(it) },
                        modifier = Modifier.fillMaxSize(),
                        onLibraryChanged = { scope.launch { workStates.refresh() } },
                    )

                    AppRoute.Reader -> ReaderScreen(
                        state = reader,
                        queue = queue,
                        // 阅读器内「下载」与详情页同一套动作：先落盘下载选项再入队
                        saveDownloadConf = {
                            if (download.loaded) ApiBridge.updateConfig(download.confPatch())
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.ReaderSettings -> ReaderSettingsScreen(
                        state = reader,
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.Bookmarks -> BookmarksScreen(
                        state = reader,
                        currentPage = {
                            if (reader.vertical) reader.listState.firstVisibleItemIndex
                            else reader.pagerState.currentPage
                        },
                        // 跳页：先记下目标页，再退回阅读器；由 ReaderScreen 挂载时消费
                        onJump = { target ->
                            reader.pendingJump = target
                            stack = stack.dropLast(1)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    AppRoute.Settings -> SettingsScreen(
                        themeMode = themeMode,
                        onThemeModeChange = {
                            themeMode = it
                            AppTheme.save(context, it)
                        },
                        onRecreate = onRecreate,
                        onClearCache = {
                            // 「清除缓存」只清运行期缓存：不动登录态、配置与下载任务。
                            // 图片缓存在这里清；探索结果、收藏列表、详情预览由各自的
                            // 状态标记作废，下次进入重新拉取。
                            CoverCache.clear()
                            pageCache.clear()
                            ExplorerCoverCache.clear()
                            explore.reset()
                            pixivExplore.reset()
                            pixivSearch.reset()
                            pixivResults.reset()
                            invalidatePixivListCaches()
                            PixivSession.invalidateHome()
                            account.preview = null
                            account.previewError = null
                            account.tagPreview = null
                            account.tagPreviewError = null
                            account.historyPreview = null
                            account.historyPreviewError = null
                            account.continuePreview = null
                            account.continuePreviewError = null
                            account.laterPreview = null
                            account.laterPreviewError = null
                            account.previewSeq += 1
                            favorite.reset()
                            tagFavorite.reset()
                            history.reset()
                        },
                        // 传函数而不是布尔值：外壳层不读队列状态，避免跟着队列快照重组
                        isDownloadActive = { queue.hasActive() },
                        onCheckUpdate = { channel -> updateCenter.check(channel, manual = true) },
                        onLocalDataImported = {
                            // 本地收藏数据被整体覆盖：账号页三个预览与完整页作废重取
                            account.preview = null
                            account.previewError = null
                            account.tagPreview = null
                            account.tagPreviewError = null
                            account.historyPreview = null
                            account.historyPreviewError = null
                            account.continuePreview = null
                            account.continuePreviewError = null
                            account.laterPreview = null
                            account.laterPreviewError = null
                            account.previewSeq += 1
                            tagFavorite.reset()
                            history.reset()
                        },
                        sfwEnabled = sfw.enabled,
                        onSfwToggle = { sfw.updateEnabled(it) },
                        category = settingsCategory,
                        onCategoryChange = { settingsCategory = it },
                    )

                    AppRoute.Sync -> SyncScreen(
                        state = sync,
                        modifier = Modifier.fillMaxSize(),
                    )

                    // Task 3.3：Pixiv 内置 WebView 登录 / 验证（入口在账号中心 Pixiv 卡与错误回退弹窗接入）
                    AppRoute.WebLogin -> WebLoginScreen(
                        onFinished = {
                            // Task 5.1：登录 / 切号后作废插画主页缓存与跨页列表缓存，避免沿用上一个身份的数据；
                            // 同时清图片磁盘缓存与页面缓存（Kotlin 封面缓存不分 R18，切换身份一并清空）
                            pixivExplore.invalidateIllust()
                            pixivSearch.reset()
                            pixivResults.reset()
                            invalidatePixivListCaches()
                            PixivSession.invalidateHome()
                            CoverCache.clear()
                            pageCache.clear()
                            scope.launch { PixivSession.onLoggedIn() }
                            popPage()
                            errorCenter.runAfterAuth()
                        },
                        modifier = Modifier.fillMaxSize(),
                        startUrl = PIXIV_LOGIN_START_URL,
                    )

                    AppRoute.WebVerify -> WebLoginScreen(
                        onFinished = {
                            popPage()
                            errorCenter.runAfterAuth()
                        },
                        modifier = Modifier.fillMaxSize(),
                        startUrl = PIXIV_VERIFY_START_URL,
                    )

                    // 以下页面在第 4 步的后续切片里逐页落地
                    else -> PlaceholderScreen()
                }
            }
        }

        // 统一错误回退弹窗（Task 3.4）：四类 Pixiv 错误；去登录 / 完成验证成功后自动重试上一动作
        errorCenter.prompt?.let { prompt ->
            PixivErrorDialog(
                prompt = prompt,
                onPrimary = {
                    when (prompt.kind) {
                        PixivErrorKind.AUTH -> {
                            errorCenter.holdForAuth()
                            stack = stack + AppRoute.WebLogin
                        }
                        PixivErrorKind.CHALLENGE -> {
                            errorCenter.holdForAuth()
                            stack = stack + AppRoute.WebVerify
                        }
                        PixivErrorKind.RATE_LIMITED, PixivErrorKind.NETWORK -> errorCenter.retryNow()
                    }
                },
                onDismiss = { errorCenter.dismiss() },
            )
        }

        // 阅读器标题点击后的资料弹窗：字段与资源管理器的元数据弹窗完全一致
        if (readerMetaOpen) {
            AlertDialog(
                onDismissRequest = { readerMetaOpen = false },
                title = { Text(stringResource(R.string.panel_meta_title)) },
                text = {
                    Column(
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        when {
                            readerMetaLoading -> Text(
                                text = stringResource(R.string.explorer_reading),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            readerMetaError != null -> Text(
                                text = stringResource(R.string.panel_meta_failed, readerMetaError!!),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )

                            readerMeta == null -> Text(
                                text = stringResource(R.string.panel_meta_none),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )

                            else -> {
                                val value = readerMeta!!
                                ReaderMetaRow(stringResource(R.string.meta_title), value.title)
                                ReaderMetaRow(
                                    stringResource(metaIdLabelRes(value.source, value.kind, value.idKey)),
                                    value.albumId,
                                )
                                ReaderMetaRow(stringResource(R.string.meta_author), value.author)
                                ReaderMetaRow(stringResource(R.string.meta_tags), value.tags)
                                ReaderMetaRow(stringResource(R.string.meta_pages), value.pages)
                                ReaderMetaRow(stringResource(R.string.meta_chapter), value.chapter)
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { readerMetaOpen = false }) {
                        Text(stringResource(R.string.btn_confirm))
                    }
                },
            )
        }

        // 更新相关弹窗：检查结果、新版本询问、下载进度、失败与「源不可用」引导
        UpdateDialogs(
            state = updateCenter.state,
            // 「立即更新」先打开「请选择下载路径」，由用户挑源后再开下
            onConfirm = { updateCenter.pickSource() },
            onDismiss = { updateCenter.dismiss() },
            onCancelCheck = { updateCenter.cancelCheck() },
            onStopDownload = { updateCenter.stopDownload() },
            onReinstall = { updateCenter.reinstall() },
            onOpenUrl = { url -> openUrl(context, url) },
            onPickSource = { name -> updateCenter.selectSource(name) },
            onConfirmSource = { updateCenter.confirmSource() },
            onRetest = { updateCenter.retestSources() },
            onRestart = { forceRestart() },
        )

        // 切换加载源弹窗
        if (sourceOpen) {
            SourceDialog(onClose = { sourceOpen = false })
        }

        // 热更补丁加载失败：模态弹窗（不允许点外部关闭），只提供「重试」与「清除补丁」，
        // 两者都强制重启 —— 绝不带着半加载状态继续使用。失败 ≥3 次时把「清除补丁」作为主按钮。
        hotfixError?.let { message ->
            val manyFailures = hotfixFailCount >= 3
            // 「重试」始终是 TextButton；失败 ≥3 次时把「清除补丁」渲染为主按钮（Button）
            val retryAction: @Composable () -> Unit = {
                TextButton(onClick = { forceRestart() }) {
                    Text(stringResource(R.string.btn_retry))
                }
            }
            val clearAction: @Composable () -> Unit = {
                if (manyFailures) {
                    Button(onClick = {
                        clearHotfixDir()
                        forceRestart()
                    }) {
                        Text(stringResource(R.string.btn_clear_hotfix))
                    }
                } else {
                    TextButton(onClick = {
                        clearHotfixDir()
                        forceRestart()
                    }) {
                        Text(stringResource(R.string.btn_clear_hotfix))
                    }
                }
            }
            AlertDialog(
                onDismissRequest = { /* 模态：不响应点击外部 / 返回键 */ },
                modifier = Modifier.widthIn(max = 360.dp),
                title = { Text(stringResource(R.string.hotfix_error_title)) },
                text = {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                    ) {
                        Text(stringResource(R.string.hotfix_error_body, message))
                        Text(
                            text = if (hotfixFailCount >= 3) {
                                stringResource(R.string.hotfix_fail_count, hotfixFailCount)
                            } else {
                                stringResource(R.string.hotfix_error_retry_hint)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                confirmButton = {
                    Row(
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (manyFailures) {
                            retryAction()
                            clearAction()
                        } else {
                            clearAction()
                            retryAction()
                        }
                    }
                },
            )
        }

        // 启动公告：右下「确定」、左下「下次更新前不再弹出」复选框；link 非空时给「查看详情」
        notice?.let { data ->
            val noticeTitle = data.title.ifBlank { stringResource(R.string.notice_default_title) }
            AlertDialog(
                onDismissRequest = { notice = null },
                modifier = Modifier.widthIn(max = 360.dp),
                title = { Text(noticeTitle, style = MaterialTheme.typography.titleMedium) },
                text = {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 280.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(data.body)
                        if (data.link.isNotEmpty()) {
                            TextButton(onClick = { openUrl(context, data.link) }) {
                                Text(stringResource(R.string.notice_view_detail))
                            }
                        }
                    }
                },
                confirmButton = {
                    Row(
                        horizontalArrangement = Arrangement.End,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        TextButton(onClick = {
                            // 勾选才记忆；不勾选则下次启动照常弹
                            if (noticeMute) NoticeCenter.mute(context, data.epochSeconds)
                            notice = null
                        }) {
                            Text(stringResource(R.string.btn_confirm))
                        }
                    }
                },
                dismissButton = {
                    // 左下复选框：不要 fillMaxWidth，否则会与右对齐的确定按钮抢宽度
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = noticeMute,
                            onCheckedChange = { noticeMute = it },
                        )
                        Text(
                            text = stringResource(R.string.notice_mute_before_update),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                },
            )
        }

        // Pixiv 探索页筛选菜单（SFW 安全模式 / 隐藏已下载收纳到顶栏图标）
        if (pixivFilterOpen) {
            AlertDialog(
                onDismissRequest = { pixivFilterOpen = false },
                title = { Text(stringResource(R.string.pixiv_explore_options)) },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.filter_pixiv_sfw),
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = sfw.enabled,
                                onCheckedChange = { sfw.updateEnabled(it) },
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.filter_hide_downloaded),
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = hideDownloaded,
                                onCheckedChange = { onToggleHideDownloaded() },
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = { pixivFilterOpen = false }) {
                        Text(stringResource(R.string.btn_confirm))
                    }
                },
            )
        }

        // Pixiv 安全模式兜底三选窗（去设置 / 取消 / 本次允许）
        sfw.pending?.let { pending ->
            SfwGateDialog(
                pending = pending,
                onGoSettings = { sfw.goSettings() },
                onAllow = { sfw.allow() },
                onCancel = { sfw.cancel() },
            )
        }
    }
    }
}

/** 自动检查更新的延迟：等界面完全起来、也给冷启动的 Python 预热让路。 */
private const val AUTO_UPDATE_DELAY_MS = 2500L

/**
 * 当前页面是否显示「切换加载源」。
 *
 * 探索 / 下载 / 账号及其所有子页面都有；资源管理器除外（本地文件不联网）。
 * 阅读相关页面只在看**在线本子**时显示 —— 经资源管理器打开的本地漫画不显示。
 */
private fun showsSourceButton(
    route: AppRoute,
    reader: ReaderState,
    exploreSource: String,
    albumSource: String,
    rankingSource: String,
): Boolean {
    if (route == AppRoute.Explorer) return false
    // 加载源是 JM 的域名节点：当前上下文不是禁漫时隐藏（2.9 起探索/Pixiv 详情/榜单）
    if (route == AppRoute.Explore && exploreSource != "jm") return false
    if (route == AppRoute.Album && albumSource != "jm") return false
    if (route == AppRoute.Ranking && rankingSource != "jm") return false
    if (route == AppRoute.PixivSearch || route == AppRoute.PixivSearchResults) return false
    if (route == AppRoute.Artist || route == AppRoute.ArtistWorks) return false
    if (route == AppRoute.NovelDetail || route == AppRoute.NovelReader ||
        route == AppRoute.NovelReaderSettings
    ) return false
    // Pixiv 个人首页 / 书签页 / 标签管理页 / 收藏页 / 关注粉丝页 / 新作页 / 登录与验证页不是 JM 上下文：隐藏加载源按钮
    if (route == AppRoute.PixivUserHome || route == AppRoute.PixivBookmarks ||
        route == AppRoute.PixivNovelMarkers || route == AppRoute.PixivBookmarkTags ||
        route == AppRoute.PixivComments ||
        route == AppRoute.PixivCollection || route == AppRoute.PixivFollowing ||
        route == AppRoute.PixivFollowers || route == AppRoute.PixivNewWorks ||
        route == AppRoute.WebLogin || route == AppRoute.WebVerify
    ) {
        return false
    }
    val readerPage = route == AppRoute.Reader || route == AppRoute.ReaderSettings ||
        route == AppRoute.Bookmarks
    // 阅读相关页面只在「禁漫（JM）在线本子」上下文显示（Pixiv 在线阅读器隐藏）
    if (readerPage) return isJmReaderSource(reader.source?.source, reader.source?.online == true)
    return true
}

/** 阅读器上下文是否属于禁漫（JM）在线本子：加载源弹窗只在这个上下文显示。 */
internal fun isJmReaderSource(source: String?, online: Boolean): Boolean =
    online && source == "jm"

/**
 * 「切换加载源」弹窗：列出可用节点（只显示序号与延迟，不显示域名）、延迟测试、切换、退出。
 *
 * 打开时先用已有快照渲染（界面起来时后台已经测过一轮）；还没有快照就先测一次。
 */
@Composable
private fun SourceDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var nodes by remember { mutableStateOf<List<SourceNode>>(emptyList()) }
    var current by remember { mutableIntStateOf(0) }
    var testing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val testingText = stringResource(R.string.source_testing)

    fun apply(result: ApiResult<SourceState>): List<SourceNode> = when (result) {
        is ApiResult.Ok -> {
            nodes = result.value.nodes
            current = result.value.current
            message = ""
            result.value.nodes
        }

        is ApiResult.Err -> {
            message = result.message
            emptyList()
        }
    }

    LaunchedEffect(Unit) {
        if (apply(ApiBridge.sourceState()).isEmpty()) {
            testing = true
            message = testingText
            val refreshed = apply(ApiBridge.sourceRefresh())
            testing = false
            message = context.getString(R.string.source_tested, refreshed.size)
        }
    }

    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.source_dialog_title)) },
        text = {
            Column(
                modifier = Modifier
                    .heightIn(max = 260.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = stringResource(R.string.source_jm_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                if (nodes.isEmpty()) {
                    Text(
                        text = stringResource(R.string.source_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    nodes.forEach { node ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    scope.launch {
                                        if (apply(ApiBridge.sourceSelect(node.index)).isNotEmpty()) {
                                            message = context.getString(
                                                R.string.source_switched, node.index)
                                        }
                                    }
                                }
                                .padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.source_node, node.index),
                                style = MaterialTheme.typography.bodyMedium,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.source_delay, node.delay),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Spacer(Modifier.weight(1f))
                            if (node.index == current) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
                if (message.isNotEmpty()) {
                    Text(
                        text = message,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !testing,
                onClick = {
                    testing = true
                    message = testingText
                    scope.launch {
                        val refreshed = apply(ApiBridge.sourceRefresh())
                        testing = false
                        message = context.getString(R.string.source_tested, refreshed.size)
                    }
                },
            ) { Text(stringResource(R.string.btn_source_test)) }
        },
        dismissButton = {
            TextButton(onClick = onClose) { Text(stringResource(R.string.btn_exit)) }
        },
    )
}

/** 用系统浏览器打开链接（设置页与本文件共用同一实现）。 */
private fun openUrl(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Throwable) {
        // 打不开链接不影响主流程，静默即可
    }
}

/** 阅读器资料弹窗里的一行「标签 + 值」（与资源管理器的一致，可长按选中复制）。 */
@Composable
private fun ReaderMetaRow(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value.ifEmpty { "—" }, style = MaterialTheme.typography.bodySmall)
    }
}

private fun tabIconRes(tab: AppRoute): Int = when (tab) {
    AppRoute.Download -> R.drawable.ic_download
    AppRoute.Explorer -> R.drawable.ic_folder
    AppRoute.Account -> R.drawable.ic_person
    else -> R.drawable.ic_search
}