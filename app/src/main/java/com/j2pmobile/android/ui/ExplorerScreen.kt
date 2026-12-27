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

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TriStateCheckbox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.ImportedPdf
import com.j2pmobile.android.LibraryEntry
import com.j2pmobile.android.LogBridge
import com.j2pmobile.android.PdfMeta
import com.j2pmobile.android.QueueBridge
import com.j2pmobile.android.R
import com.j2pmobile.android.metaIdLabelRes
import com.j2pmobile.android.ReaderSource
import com.j2pmobile.android.ui.components.blurredBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** 搜索方式与排序字段（与 `core/library.py` 的常量一致）。 */
private val EXPLORER_MODES = listOf("all", "name", "author", "tag", "id")
private val SORT_KEYS = listOf("name", "time", "size", "pages")
private const val DEFAULT_MODE = "all"
private const val DEFAULT_SORT = "name"

/** 各排序字段的默认方向（名称升序，其余降序），与 `library.SORT_DESC_DEFAULT` 一致。 */
private val SORT_DESC_DEFAULT = mapOf(
    "name" to false,
    "time" to true,
    "size" to true,
    "pages" to true,
)

/** 资源管理器的两种视图（按钮图标展示的就是当前这一种）。 */
private const val VIEW_LIST = "list"
private const val VIEW_GRID = "grid"

/** 类型筛选：全部 / 仅 PDF / 仅文件夹。 */
private const val FILTER_ALL = "all"
private const val FILTER_PDF = "pdf"
private const val FILTER_FOLDER = "folder"

/** 单/多章节筛选：全部 / 仅单章节 / 仅多章节（多章节 = 带整本资料的主文件夹）。 */
private const val KIND_ALL = "all"
private const val KIND_SINGLE = "single"
private const val KIND_MULTI = "multi"

/** 方格封面：目标宽度与可当封面的图片扩展名。 */
private const val COVER_TARGET_PX = 240
private val COVER_IMAGE_EXTS = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")

/**
 * 资源管理器的可变状态（由 [AppShell] 持有）。
 *
 * 搜索词、搜索方式与排序都留在状态里，切到详情页再回来、或切走再回来都不会丢；
 * 勾选集合也保留，但每次重新扫描后会把已消失的路径剔除。
 */
class ExplorerState {

    var dir by mutableStateOf("")

    /** 下载目录根（用于判断当前是不是在「总文件夹」里）。 */
    var rootDir by mutableStateOf("")

    /** 当前进入的「总文件夹」路径；空串表示在下载目录根。 */
    var subDir by mutableStateOf("")

    var entries by mutableStateOf<List<LibraryEntry>>(emptyList())
    var total by mutableStateOf(0)
    var shown by mutableStateOf(0)
    var loading by mutableStateOf(false)
    var loaded by mutableStateOf(false)

    /** 上次扫描时已处理的下载终态版本号；从二级页返回重新挂载时据此补扫。 */
    var workRevisionSeen by mutableStateOf(0L)

    /** 本次结果是否读过 PDF 元数据（用于提示「正在读取元数据…」）。 */
    var readingMetadata by mutableStateOf(false)

    var keywordInput by mutableStateOf("")
    var keyword by mutableStateOf("")
    var mode by mutableStateOf(DEFAULT_MODE)
    var sortKey by mutableStateOf(DEFAULT_SORT)
    var sortDesc by mutableStateOf(false)

    /** 列表 / 方格视图：默认方格（v2.6.1 起把默认展示形式从列表改为方格）。 */
    var viewMode by mutableStateOf(VIEW_GRID)

    /** 全部 / 仅 PDF / 仅文件夹。 */
    var typeFilter by mutableStateOf(FILTER_ALL)

    /** 全部 / 仅单章节 / 仅多章节（多章节 = 多章节本子的「主文件夹」）。 */
    var kindFilter by mutableStateOf(KIND_ALL)

    /** 来源筛选：`all` / `jm` / `pixiv`（Task 4.10，仅下载目录根有效）。 */
    var sourceFilter by mutableStateOf("all")

    /** 已勾选的路径。
     *
     * 用**可观察的 Map**（而不是 `Set`）保存：读 `selected[path]` 只会订阅**这一个键**，
     * 于是改动一格只有那一格重组。原来每次点选都换一个新 `Set`，整个网格 / 列表都要
     * 跟着重组一遍，实测「点了要等半秒才选上」。
     */
    val selected = mutableStateMapOf<String, Boolean>()

    /** 某个路径是否已勾选（组合期只读这一个键，粒度最小）。 */
    fun isChecked(path: String): Boolean = selected[path] == true

    /** 当前勾选的路径列表（供「打开 / 浏览 / 删除」等按钮用）。 */
    fun checkedPaths(): List<String> = selected.filterValues { it }.keys.toList()

    /** 当前勾选数量。 */
    fun checkedCount(): Int = selected.count { it.value }

    /** 切换一个路径的勾选状态。 */
    fun toggleChecked(path: String) {
        val next = !isChecked(path)
        if (next) selected[path] = true else selected.remove(path)
    }

    /** 整体替换勾选集合（全选 / 进入目录后清空等）。 */
    fun setChecked(paths: Collection<String>) {
        selected.clear()
        paths.forEach { selected[it] = true }
    }

    fun clearChecked() {
        selected.clear()
    }

    /** 勾选里的 PDF 路径（用于「元数据」按钮）。 */
    fun checkedPdfs(): List<String> =
        checkedPaths().filter { it.lowercase().endsWith(".pdf") }

    var statusRes by mutableStateOf(R.string.status_ready)
    var statusArg by mutableStateOf<String?>(null)
    var statusKind by mutableStateOf(StatusKind.IDLE)

    fun setStatus(res: Int, kind: StatusKind, arg: String? = null) {
        statusRes = res
        statusArg = arg
        statusKind = kind
    }

    fun isDefaultSort(): Boolean = sortKey == DEFAULT_SORT && !sortDesc
}

/**
 * 资源管理器：按漫画归组管理下载目录里的 PDF 与图片文件夹。
 *
 * 与桌面版一致：搜索（全部 / 名称 / 作者 / 标签 / 本子 ID）、排序（名称 / 时间 / 大小 / 页数 +
 * 升降序 + 取消排序）、勾选后可打开 / 删除（直接删除，无回收站）、PDF 可看漫画元数据。
 *
 * 安卓端的适配：
 * - **元数据改为弹窗**：桌面版是右侧 250dp 侧栏，手机竖屏放不下，改成「元数据」按钮 + 对话框
 *   （勾选恰好一个 PDF 时可点），字段与桌面版完全一致；
 * - **浏览**：勾选一项后点「浏览」在应用内阅读（PDF 逐页取图、图片文件夹逐张显示），
 *   空的图片文件夹只提示不打开；在线浏览只在本子详情页提供；
 * - 四个操作按钮排成两行两列（手机上四联排会挤成一团）；
 * - 目录路径只读展示（固定为应用外部私有目录）。
 */
@Composable
fun ExplorerScreen(
    state: ExplorerState,
    onOpenReader: (ReaderSource) -> Unit,
    modifier: Modifier = Modifier,
    /** 下载目录内容变更（删除 / 导入成功）后通知外壳刷新本地状态角标（Task 4.10）。 */
    onLibraryChanged: () -> Unit = {},
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val sfw = LocalSfw.current

    var metaDialogOpen by remember { mutableStateOf(false) }
    var meta by remember { mutableStateOf<PdfMeta?>(null) }
    var metaError by remember { mutableStateOf<String?>(null) }
    var metaLoading by remember { mutableStateOf(false) }
    var deleteDialogOpen by remember { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }

    /** 扫描 + 过滤 + 排序（沿用当前关键词 / 方式 / 排序 / 所在目录）。 */
    fun reload() {
        if (state.loading) return
        state.loading = true
        // 需要元数据的场景（按作者等搜索 / 按页数排序）会慢一些，先给个提示
        state.readingMetadata = needsMetadata(state)
        scope.launch {
            when (val result = ApiBridge.libraryList(
                state.keyword, state.mode, state.sortKey, state.sortDesc, state.subDir,
            )) {
                is ApiResult.Ok -> {
                    state.dir = result.value.dir
                    // 第一次扫描记下下载目录根；子目录被删/失效时 Python 会退回根目录
                    if (state.rootDir.isEmpty()) state.rootDir = result.value.dir
                    if (state.subDir.isNotEmpty() && result.value.dir != state.subDir) {
                        state.subDir = ""
                    }
                    state.entries = result.value.entries
                    state.total = result.value.total
                    state.shown = result.value.shown
                    // 过滤后不可见的项必须取消勾选，否则「删除」会误伤看不见的项
                    val alive = result.value.entries
                        .flatMap { listOf(it.pdf, it.folder) }
                        .filter { it.isNotEmpty() }
                        .toSet()
                    state.setChecked(state.checkedPaths().filter { it in alive })
                    state.loaded = true
                }

                is ApiResult.Err -> state.setStatus(
                    R.string.explorer_scan_failed, StatusKind.ERR, result.message
                )
            }
            state.loading = false
            state.readingMetadata = false
        }
    }

    // 首次进入扫一次；离开期间有过下载终态（版本号变化）则回来自动补扫
    LaunchedEffect(Unit) {
        val rev = QueueBridge.workRevision.value
        if (state.workRevisionSeen != rev) {
            state.workRevisionSeen = rev
            state.loaded = false
        }
        if (!state.loaded && !state.loading) reload()
    }
    // 下载任务进入终态时自动重扫当前资源管理器；StateFlow 会立即重放当前值，跳过首次避免进入页面就误重扫
    LaunchedEffect(Unit) {
        QueueBridge.workRevision.drop(1).collect { rev ->
            state.workRevisionSeen = rev
            reload()
        }
    }

    /** 进入「总文件夹」看里面的章节产物（清掉搜索词与勾选，避免带着旧条件看新目录）。 */
    fun enterFolder(path: String) {
        state.subDir = path
        state.clearChecked()
        state.keyword = ""
        state.keywordInput = ""
        state.loaded = false
        reload()
    }

    /** 从「总文件夹」返回下载目录根（返回按钮 / 系统返回键）。 */
    fun exitFolder() {
        if (state.subDir.isEmpty()) return
        state.subDir = ""
        state.clearChecked()
        state.keyword = ""
        state.keywordInput = ""
        state.loaded = false
        reload()
    }

    // 在总文件夹里时，系统返回键先退回到下载目录根（顶栏的返回按钮仍交给外壳层）
    BackHandler(enabled = state.subDir.isNotEmpty()) { exitFolder() }

    /** 「元数据」可用的唯一目标：单个 PDF，或单个总文件夹（读它里面的 album.json）。 */
    fun metaTarget(): String? {
        val path = state.checkedPaths().singleOrNull() ?: return null
        if (path.lowercase().endsWith(".pdf")) return path
        return if (state.entries.any { it.isBundle && it.folder == path }) path else null
    }

    /** 打开元数据弹窗（只对单个 PDF / 单个总文件夹可用）。 */
    fun openMeta() {
        val target = metaTarget()
        if (target == null) {
            state.setStatus(R.string.explorer_need_selection, StatusKind.ERR)
            return
        }
        metaDialogOpen = true
        meta = null
        metaError = null
        metaLoading = true
        scope.launch {
            when (val result = ApiBridge.libraryPdfMeta(target)) {
                is ApiResult.Ok -> meta = result.value
                is ApiResult.Err -> metaError = result.message
            }
            metaLoading = false
        }
    }

    /**
     * 双击条目 / 方格（等同于「浏览」）：**总文件夹**则进入看内部章节，其余直接进阅读器。
     *
     * 空的图片文件夹只提示，不打开阅读器。
     */
    fun openEntry(path: String, isBundle: Boolean) {
        if (isBundle) {
            enterFolder(path)
            return
        }
        scope.launch {
            when (val result = ApiBridge.readerOpenLocal(path)) {
                is ApiResult.Ok -> {
                    val source = result.value
                    if (source == null) {
                        state.setStatus(R.string.explorer_no_images, StatusKind.ERR)
                    } else if (sfw.isBlocked(source.source, source.albumId, source.isR18)) {
                        // Pixiv 安全模式：本地 R18 作品走三选窗；取消则关掉刚打开的阅读会话
                        sfw.pending = SfwPending(
                            key = "${source.source.ifBlank { "jm" }}|${source.albumId}",
                            title = source.name,
                            onAllow = { onOpenReader(source) },
                            onCancel = { scope.launch { ApiBridge.readerClose(source.handle) } },
                        )
                    } else {
                        onOpenReader(source)
                    }
                }

                is ApiResult.Err -> state.setStatus(
                    R.string.browse_failed, StatusKind.ERR, result.message
                )
            }
        }
    }

    /** 浏览选中项（按钮）：总文件夹进入，PDF / 图片文件夹交阅读器。 */
    fun browse() {
        val path = state.checkedPaths().singleOrNull()
        if (path == null) {
            state.setStatus(R.string.explorer_need_selection, StatusKind.ERR)
            return
        }
        openEntry(path, state.entries.any { it.isBundle && it.folder == path })
    }

    /**
     * 导入外部 PDF：系统文件选择器选一个 PDF → Kotlin 先把内容写进应用缓存 →
     * Python 复制进下载目录、分配新的八位本子 ID 并写入 PDF 元数据。
     */
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null || importing) return@rememberLauncherForActivityResult
        importing = true
        state.setStatus(R.string.status_importing, StatusKind.IDLE)
        scope.launch {
            when (val result = copyAndImport(context, uri)) {
                is ApiResult.Ok -> {
                    // 状态行只收一个参数，这里先把两段的文案拼好再交给它
                    state.setStatus(
                        R.string.status_plain,
                        StatusKind.OK,
                        context.getString(
                            R.string.status_import_ok, result.value.name, result.value.albumId
                        ),
                    )
                    reload()
                    onLibraryChanged()
                }

                is ApiResult.Err -> state.setStatus(
                    R.string.status_pdf_import_failed, StatusKind.ERR, result.message
                )
            }
            importing = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        // ---------------- 目录 + 返回 / 导入 / 刷新 ----------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 在「总文件夹」里时给一个返回上一级的按钮（系统返回键同效）
            if (state.subDir.isNotEmpty()) {
                IconButton(onClick = { exitFolder() }, modifier = Modifier.size(32.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_back),
                        contentDescription = stringResource(R.string.btn_back),
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
            Text(
                text = stringResource(R.string.explorer_dir, state.dir),
                style = MaterialTheme.typography.labelSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            // 导入 PDF：选一个外部 PDF，复制进下载目录并分配新的本子 ID
            IconButton(
                onClick = { importLauncher.launch(arrayOf("application/pdf")) },
                enabled = !importing,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_add),
                    contentDescription = stringResource(R.string.explorer_import_pdf),
                    modifier = Modifier.size(20.dp),
                )
            }
            IconButton(onClick = { reload() }, enabled = !state.loading) {
                Icon(
                    painter = painterResource(R.drawable.ic_refresh),
                    contentDescription = stringResource(R.string.btn_refresh),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // ---------------- 搜索栏 ----------------
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
                .padding(start = 4.dp, end = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModeMenu(state, onPick = {
                state.mode = it
                // 换了搜索方式就清空勾选：避免「有几项选着、但不知道是哪几项」导致浏览/删除失灵
                state.clearChecked()
                reload()
            })
            TextField(
                value = state.keywordInput,
                onValueChange = { state.keywordInput = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(R.string.explorer_search_hint),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    state.keyword = state.keywordInput.trim()
                    reload()
                }),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    disabledContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                    disabledIndicatorColor = Color.Transparent,
                ),
            )
            IconButton(onClick = {
                state.keywordInput = ""
                state.keyword = ""
                reload()
            }, modifier = Modifier.size(36.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.btn_clear),
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = {
                state.keyword = state.keywordInput.trim()
                reload()
            }, modifier = Modifier.size(36.dp)) {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = stringResource(R.string.btn_search),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // ---------------- 列表 / 方格 ----------------
        // 只留下「当前两组筛选下至少能产出一个格子」的条目：多章节主文件夹只要里面还有
        // PDF 就会出现在「仅 PDF」里（此前它被当成图片文件夹，只出现在「全部 / 仅文件夹」）
        //
        // 「单 / 多章节」筛选**只对下载目录根有效**：进入总文件夹后，里面的各章产物
        // （PDF / 图片文件夹）都不是「主文件夹」，若继续套用该筛选会一个都匹配不上、
        // 变成「进去之后什么都看不到」。因此子目录里一律按「全部」处理。
        val kindFilter = if (state.subDir.isEmpty()) state.kindFilter else KIND_ALL
        val sourceFilter = if (state.subDir.isEmpty()) state.sourceFilter else "all"
        val visible = remember(state.entries, state.typeFilter, kindFilter, sourceFilter) {
            state.entries.filter {
                sourceMatches(it, sourceFilter) && entryVisible(it, state.typeFilter, kindFilter)
            }
        }
        // 当前筛选下**可被勾选**的路径（全选框据此算三态、并决定全选内容）
        val selectable = visible.flatMap { selectablePaths(it, state.typeFilter) }
        val toggle: (String) -> Unit = { path -> state.toggleChecked(path) }

        // ---------------- 排序 / 全选 / 计数 ----------------
        ExplorerToolbar(
            state = state,
            selectable = selectable,
            // 在总文件夹里不显示「单 / 多章节」筛选（它对这一层没有意义，见上面的说明）
            showKind = state.subDir.isEmpty(),
            shownCount = visible.size,
            onReload = { reload() },
            onToggleAll = {
                // 没有任何勾选 → 全选；部分勾选 → 取消选择（用户指定的三态行为）
                if (state.checkedCount() == 0) state.setChecked(selectable)
                else state.clearChecked()
            },
        )

        // 来源筛选胶囊：「全部 / 禁漫 / Pixiv」（Task 4.10；与任务页同风格，仅下载目录根显示）
        if (state.subDir.isEmpty()) {
            ExplorerSourceChips(state)
        }

        HorizontalDivider()

        // 双击判定窗口收窄到 220ms（默认约 300ms）：单击选中不再有明显等待感
        // （用户实测「点了要等半秒才选上」）。只作用于本页的列表 / 网格。
        val baseViewConfig = LocalViewConfiguration.current
        CompositionLocalProvider(
            LocalViewConfiguration provides object : ViewConfiguration by baseViewConfig {
                override val doubleTapTimeoutMillis: Long get() = 220L
            }
        ) {
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (visible.isEmpty()) {
                Text(
                    // 区分「下载目录本来就是空的」与「只是没匹配上搜索/筛选条件」
                    text = if (state.keyword.isNotEmpty() ||
                        state.typeFilter != FILTER_ALL || state.kindFilter != KIND_ALL ||
                        (state.subDir.isEmpty() && state.sourceFilter != "all")
                    ) {
                        stringResource(R.string.explorer_no_match)
                    } else {
                        stringResource(R.string.explorer_empty)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            } else if (state.viewMode == VIEW_GRID) {
                // 方格视图：同一本漫画的图片文件夹与 PDF 各占一格、并排出现；
                // 多章节主文件夹只占一格，角标写「多章节」
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(112.dp),
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    visible.forEach { entry ->
                        cellsOf(entry, state.typeFilter).forEach { cell ->
                            item(key = cell.path) {
                                GridCell(
                                    path = cell.path,
                                    title = entry.name,
                                    typeRes = cell.typeRes,
                                    isFolder = cell.isFolder,
                                    selected = state.isChecked(cell.path),
                                    r18 = cell.r18,
                                    source = entry.source,
                                    onToggle = { toggle(cell.path) },
                                    onOpen = { openEntry(cell.path, cell.isBundle) },
                                )
                            }
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    visible.forEach { entry ->
                        item(key = entry.name) {
                            EntryGroup(
                                title = entry.name,
                                cells = cellsOf(entry, state.typeFilter),
                                source = entry.source,
                                isChecked = { path -> state.isChecked(path) },
                                onToggle = toggle,
                                onOpen = { path, isBundle -> openEntry(path, isBundle) },
                            )
                        }
                    }
                }
            }
        }
        }

        // ---------------- 操作（两行两列，手机上四联排太挤） ----------------
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val paths = state.checkedPaths()
                    if (paths.isEmpty()) {
                        state.setStatus(R.string.explorer_need_selection, StatusKind.ERR)
                        return@OutlinedButton
                    }
                    scope.launch {
                        var last: String? = null
                        paths.forEach { path ->
                            when (val result = ApiBridge.openPath(path)) {
                                is ApiResult.Ok -> Unit
                                is ApiResult.Err -> last = result.message
                            }
                        }
                        if (last == null) {
                            state.setStatus(
                                R.string.status_opened, StatusKind.OK,
                                paths.joinToString(", ") { it.substringAfterLast('/') },
                            )
                        } else {
                            state.setStatus(R.string.status_open_failed, StatusKind.ERR, last)
                        }
                    }
                },
                enabled = state.checkedCount() == 1,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.btn_open_selected), maxLines = 1)
            }
            OutlinedButton(
                onClick = { browse() },
                enabled = state.checkedCount() == 1,
                modifier = Modifier.weight(1f),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_browse),
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.btn_browse), maxLines = 1)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = { openMeta() },
                enabled = metaTarget() != null,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.panel_meta_title), maxLines = 1)
            }
            OutlinedButton(
                onClick = {
                    if (state.checkedCount() == 0) {
                        state.setStatus(R.string.explorer_need_selection, StatusKind.ERR)
                    } else {
                        deleteDialogOpen = true
                    }
                },
                enabled = state.checkedCount() > 0,
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.btn_delete_selected), maxLines = 1)
            }
        }

        if (state.readingMetadata) {
            Text(
                text = stringResource(R.string.explorer_reading),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        StatusLine(state.statusRes, state.statusArg, state.statusKind)
    }

    // ---------------- 元数据弹窗 ----------------
    if (metaDialogOpen) {
        AlertDialog(
            onDismissRequest = { metaDialogOpen = false },
            title = { Text(stringResource(R.string.panel_meta_title)) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    when {
                        metaLoading -> Text(
                            text = stringResource(R.string.explorer_reading),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        metaError != null -> Text(
                            text = stringResource(R.string.panel_meta_failed, metaError!!),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                        )

                        meta == null -> Text(
                            text = stringResource(R.string.panel_meta_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )

                        else -> {
                            val value = meta!!
                            MetaRow(stringResource(R.string.meta_title), value.title)
                            MetaRow(
                                stringResource(metaIdLabelRes(value.source, value.kind, value.idKey)),
                                value.albumId,
                            )
                            MetaRow(stringResource(R.string.meta_author), value.author)
                            MetaRow(stringResource(R.string.meta_tags), value.tags)
                            MetaRow(stringResource(R.string.meta_pages), value.pages)
                            MetaRow(stringResource(R.string.meta_chapter), value.chapter)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { metaDialogOpen = false }) {
                    Text(stringResource(R.string.btn_confirm))
                }
            },
        )
    }

    // ---------------- 删除确认 ----------------
    if (deleteDialogOpen) {
        val paths = state.checkedPaths()
        AlertDialog(
            onDismissRequest = { deleteDialogOpen = false },
            title = { Text(stringResource(R.string.delete_dialog_title)) },
            text = {
                Text(
                    text = stringResource(
                        R.string.delete_dialog_body,
                        paths.size,
                        paths.joinToString("\n") { it.substringAfterLast('/') },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteDialogOpen = false
                    scope.launch {
                        when (val result = ApiBridge.libraryDelete(paths)) {
                            is ApiResult.Ok -> {
                                state.setStatus(
                                    R.string.status_deleted, StatusKind.OK,
                                    result.value.toString(),
                                )
                                state.clearChecked()
                                reload()
                                onLibraryChanged()
                            }

                            is ApiResult.Err -> {
                                state.setStatus(
                                    R.string.status_delete_failed, StatusKind.ERR, result.message
                                )
                                LogBridge.append("ERR", result.message)
                            }
                        }
                    }
                }) {
                    Text(stringResource(R.string.btn_confirm_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteDialogOpen = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

/** 是否需要读 PDF 元数据：按页数排序，或「按作者 / 标签 / ID / 全部」搜索且有关键词。 */
private fun needsMetadata(state: ExplorerState): Boolean {
    if (state.sortKey == "pages") return true
    return state.mode != "name" && state.keyword.isNotEmpty()
}

/** 搜索方式下拉（与探索页同款）。 */
@Composable
private fun ModeMenu(state: ExplorerState, onPick: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable { expanded = true }
                .padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(explorerModeLabelRes(state.mode)),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
            )
            Icon(
                painter = painterResource(R.drawable.ic_arrow_drop_down),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            EXPLORER_MODES.forEach { key ->
                DropdownMenuItem(
                    text = { Text(stringResource(explorerModeLabelRes(key))) },
                    onClick = {
                        expanded = false
                        onPick(key)
                    },
                )
            }
        }
    }
}

/** 排序菜单 + 升降序 + 取消排序 + 视图 / 类型筛选 / 单多章节筛选（第一行）。 */
@Composable
private fun ExplorerToolbar(
    state: ExplorerState,
    selectable: List<String>,
    showKind: Boolean,
    shownCount: Int,
    onReload: () -> Unit,
    onToggleAll: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                ToolBox(onClick = { expanded = true }) {
                    Text(
                        text = stringResource(explorerSortLabelRes(state.sortKey)),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_arrow_drop_down),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    SORT_KEYS.forEach { key ->
                        DropdownMenuItem(
                            text = { Text(stringResource(explorerSortLabelRes(key))) },
                            trailingIcon = {
                                if (key == state.sortKey) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_check),
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                    )
                                }
                            },
                            onClick = {
                                expanded = false
                                if (key != state.sortKey) {
                                    state.sortKey = key
                                    // 换字段时套用该字段的默认方向（名称升序，其余降序）
                                    state.sortDesc = SORT_DESC_DEFAULT[key] ?: false
                                    onReload()
                                }
                            },
                        )
                    }
                }
            }
            IconButton(
                onClick = {
                    state.sortDesc = !state.sortDesc
                    onReload()
                },
                enabled = !state.loading,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    painter = painterResource(
                        if (state.sortDesc) R.drawable.ic_arrow_downward else R.drawable.ic_arrow_upward
                    ),
                    contentDescription = stringResource(
                        if (state.sortDesc) R.string.btn_order_to_asc else R.string.btn_order_to_desc
                    ),
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = {
                    state.sortKey = DEFAULT_SORT
                    state.sortDesc = false
                    onReload()
                },
                enabled = !state.loading && !state.isDefaultSort(),
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_restart),
                    contentDescription = stringResource(R.string.btn_sort_reset),
                    modifier = Modifier.size(18.dp),
                )
            }
            // 视图切换：图标展示当前视图（列表 / 方格），点一下切换
            IconButton(
                onClick = {
                    state.viewMode = if (state.viewMode == VIEW_GRID) VIEW_LIST else VIEW_GRID
                    // 换了视图就清空勾选（勾选框的位置/含义都变了，留着容易误操作）
                    state.clearChecked()
                },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    painter = painterResource(
                        if (state.viewMode == VIEW_GRID) R.drawable.ic_grid_view
                        else R.drawable.ic_list
                    ),
                    contentDescription = stringResource(
                        if (state.viewMode == VIEW_GRID) R.string.explorer_view_grid
                        else R.string.explorer_view_list
                    ),
                    modifier = Modifier.size(18.dp),
                )
            }
            // 类型筛选：全部 → 仅 PDF → 仅文件夹 → 全部
            IconButton(
                onClick = {
                    state.typeFilter = when (state.typeFilter) {
                        FILTER_ALL -> FILTER_PDF
                        FILTER_PDF -> FILTER_FOLDER
                        else -> FILTER_ALL
                    }
                    // 换了筛选就清空勾选：否则会出现「有选中的项但看不见、浏览/删除都不知道选了谁」
                    state.clearChecked()
                },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    painter = painterResource(filterIconRes(state.typeFilter)),
                    contentDescription = stringResource(filterLabelRes(state.typeFilter)),
                    modifier = Modifier.size(18.dp),
                )
            }
            // 单 / 多章节筛选：全部 → 仅单章节 → 仅多章节 → 全部
            // （按用户要求按钮上直接用文字表示当前状态，不用图形图标；
            //   只在下载目录根显示，进入总文件夹后该筛选无意义）
            if (showKind) {
                ToolBox(onClick = {
                    state.kindFilter = when (state.kindFilter) {
                        KIND_ALL -> KIND_SINGLE
                        KIND_SINGLE -> KIND_MULTI
                        else -> KIND_ALL
                    }
                    // 换了筛选同样清空勾选（与视图 / 类型筛选一致）
                    state.clearChecked()
                }) {
                    Text(
                        text = stringResource(kindLabelRes(state.kindFilter)),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                }
            }
        }

        // 计数在最左、全选框贴最右边缘（用户指定：全选框放最右边贴边）
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (state.keyword.isNotEmpty() ||
                    (state.subDir.isEmpty() && state.sourceFilter != "all")
                ) {
                    stringResource(R.string.explorer_count_filtered, shownCount, state.total)
                } else {
                    stringResource(R.string.explorer_count, state.total)
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            // 全选 / 取消全选：无选择 → 全选；部分选择 → 取消选择（三态显示：空 / 横线 / 勾）
            TriStateCheckbox(
                state = when {
                    state.checkedCount() == 0 || selectable.isEmpty() -> ToggleableState.Off
                    selectable.all { state.isChecked(it) } -> ToggleableState.On
                    else -> ToggleableState.Indeterminate
                },
                onClick = onToggleAll,
                modifier = Modifier.size(36.dp),
            )
        }
    }
}

/** 类型筛选按钮的图标（图标即当前状态）。 */
private fun filterIconRes(filter: String): Int = when (filter) {
    FILTER_PDF -> R.drawable.ic_file_pdf
    FILTER_FOLDER -> R.drawable.ic_folder
    else -> R.drawable.ic_apps
}

/** 类型筛选按钮的提示文案。 */
private fun filterLabelRes(filter: String): Int = when (filter) {
    FILTER_PDF -> R.string.explorer_filter_pdf
    FILTER_FOLDER -> R.string.explorer_filter_folder
    else -> R.string.explorer_filter_all
}

/** 单 / 多章节筛选按钮上的文字（按钮直接用文字表示当前状态）。 */
private fun kindLabelRes(kind: String): Int = when (kind) {
    KIND_SINGLE -> R.string.explorer_kind_single
    KIND_MULTI -> R.string.explorer_kind_multi
    else -> R.string.explorer_kind_all
}

/** 工具控件的小方框（与探索页 / 任务页一致）。 */
@Composable
private fun ToolBox(onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        content()
    }
}

/**
 * 方格视图的一个格子：封面 + 标题 + 左上角「文件夹 / PDF」角标 + **封面右上角勾选框**。
 *
 * 交互分工（与列表视图一致）：**勾选框（及附近一小圈）单击即勾选**，格子其余部分
 * **只认双击**（总文件夹则进入）—— 这样单击没有「等双击判定」的延迟，双击也不会误勾选。
 * 封面直接取本地内容：图片文件夹用第一张图（总文件夹优先用 cover.*），PDF 用系统 `PdfRenderer` 渲染第一页。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridCell(
    path: String,
    title: String,
    typeRes: Int,
    isFolder: Boolean,
    selected: Boolean,
    r18: Boolean = false,
    source: String = "jm",
    onToggle: () -> Unit,
    onOpen: () -> Unit,
) {
    // 封面：命中缓存就**首帧直接显示**（不闪占位底框），未命中才异步解码 / 渲染。
    var cover by remember(path) { mutableStateOf(ExplorerCoverCache.get(path)) }
    LaunchedEffect(path) {
        if (cover == null) {
            val loaded = withContext(Dispatchers.IO) { loadExplorerCover(path, isFolder) }
            if (loaded != null) {
                ExplorerCoverCache.put(path, loaded)
                cover = loaded
            }
        }
    }
    // Pixiv 安全模式：本地 R18 封面统一虚化（缩略图 + 高斯模糊，不叠文字/角标）
    val blurred = LocalSfw.current.blurs(r18)
    // 只在封面或虚化状态变化时包一次 ImageBitmap，避免每次重组都新建包装对象
    val coverImage: ImageBitmap? = remember(cover, blurred) {
        cover?.let { if (blurred) blurredBitmap(it) else it }?.asImageBitmap()
    }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .border(
                width = 2.dp,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(8.dp),
            )
            // 格子体只接受双击（浏览 / 进入）；单击交给右上角勾选框那一片
            .pointerInput(path) {
                detectTapGestures(onDoubleTap = { onOpen() })
            }
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.75f)
                .clip(RoundedCornerShape(4.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            val image = coverImage
            if (image != null) {
                Image(
                    bitmap = image,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = if (blurred) {
                        Modifier.fillMaxSize().blur(24.dp)
                    } else {
                        Modifier.fillMaxSize()
                    },
                )
            } else {
                Icon(
                    painter = painterResource(
                        if (isFolder) R.drawable.ic_folder else R.drawable.ic_file_pdf
                    ),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center).size(28.dp),
                )
            }
            // 左上角角标：标出这一格是「文件夹」还是「PDF」
            Text(
                text = stringResource(typeRes),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
            // 左下角来源角标：JM / Pixiv（Task 4.10）
            Text(
                text = stringResource(sourceLabelRes(source)),
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                maxLines = 1,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(4.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(Color.Black.copy(alpha = 0.72f))
                    .padding(horizontal = 4.dp, vertical = 1.dp),
            )
            // 右上角勾选框（垫在深色半透明底上，任何封面都看得清）；
            // 命中区比勾选框本身大一圈，手指更好按。
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(2.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable { onToggle() }
                    .padding(2.dp),
            ) {
                Checkbox(
                    checked = selected,
                    onCheckedChange = null,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * 资源管理器方格封面的内存缓存（按**字节数**计容量，约可用堆的 1/16，下限 8MB）。
 *
 * 为什么必须有：封面要么从磁盘解码（图片文件夹的第一张图），要么用 `PdfRenderer`
 * **渲染 PDF 首页** —— 后者是实打实的重活。没有缓存时，`LazyVerticalGrid` 一回收格子
 * （滚动、切页签、从别的页面返回）就全部重来一遍，表现就是「满屏先占位底框、再慢慢出图」。
 *
 * 键用文件路径：路径本身就是内容的身份（删除 / 导入都会得到新路径），因此不需要额外的失效逻辑；
 * 容量按字节限，超了就丢最久没用的那张（[LruCache] 自带该行为）。
 */
internal object ExplorerCoverCache {

    private val cache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 16).toInt().coerceAtLeast(8 * 1024 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun get(path: String): Bitmap? = if (path.isEmpty()) null else cache.get(path)

    fun put(path: String, bitmap: Bitmap) {
        if (path.isNotEmpty()) cache.put(path, bitmap)
    }

    fun clear() {
        cache.evictAll()
    }
}

/** 取封面：总文件夹优先用内部的 `cover.*`；图片文件夹用第一张图；PDF 用系统 PdfRenderer 渲染第一页。 */
private fun loadExplorerCover(path: String, isFolder: Boolean): Bitmap? = try {
    val file = File(path)
    if (isFolder) {
        val children = file.listFiles()?.sortedBy { it.name }.orEmpty()
        val cover = children.firstOrNull {
            it.isFile && it.name.substringBeforeLast('.').equals("cover", ignoreCase = true) &&
                it.extension.lowercase() in COVER_IMAGE_EXTS
        }
        val first = cover ?: children.firstOrNull {
            it.isFile && it.extension.lowercase() in COVER_IMAGE_EXTS
        }
        first?.let { decodeSampledBitmap(it.readBytes(), COVER_TARGET_PX) }
    } else {
        renderPdfFirstPage(file, COVER_TARGET_PX)
    }
} catch (_: Throwable) {
    null
}

private fun renderPdfFirstPage(file: File, targetPx: Int): Bitmap? = try {
    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { descriptor ->
        PdfRenderer(descriptor).use { renderer ->
            if (renderer.pageCount <= 0) {
                null
            } else {
                renderer.openPage(0).use { page ->
                    val width = targetPx
                    val height = maxOf(1, targetPx * page.height / page.width)
                    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                    bitmap.eraseColor(android.graphics.Color.WHITE)
                    page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    bitmap
                }
            }
        }
    }
} catch (_: Throwable) {
    null
}

/** 按目标宽度抽样解码（封面只当缩略图用，不必原尺寸）。 */
private fun decodeSampledBitmap(bytes: ByteArray, targetPx: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= targetPx) {
        sample *= 2
    }
    val options = BitmapFactory.Options().apply { inSampleSize = sample }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

/**
 * 一条扫描结果：同一本漫画可能同时有图片文件夹与 PDF。
 *
 * - 只有一种时直接平铺成一行（桌面版同样不再多套一层折叠菜单）；
 * - 两种都有时给出组标题 + 两条缩进的行（桌面版用折叠菜单，手机上一目了然更重要）；
 * - 多章节本子的**主文件夹**只占一行，类型写「多章节」而不是「图片文件夹」。
 */
@Composable
private fun EntryGroup(
    title: String,
    cells: List<ExploreCell>,
    source: String = "jm",
    /** 用**函数**而不是集合：每一行只读自己那一个键，改一格不会牵动整屏重组。 */
    isChecked: (String) -> Boolean,
    onToggle: (String) -> Unit,
    onOpen: (String, Boolean) -> Unit,
) {
    if (cells.isEmpty()) return
    if (cells.size == 1) {
        // 只剩一种格式时直接平铺，不再多套一层标题
        val cell = cells.first()
        EntryRow(
            path = cell.path,
            title = title,
            typeRes = cell.typeRes,
            iconRes = if (cell.isFolder) R.drawable.ic_folder else R.drawable.ic_file_pdf,
            checked = isChecked(cell.path),
            source = source,
            onToggle = { onToggle(cell.path) },
            onOpen = { onOpen(cell.path, cell.isBundle) },
            indent = false,
        )
        return
    }
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, top = 6.dp, bottom = 2.dp),
        )
        cells.forEach { cell ->
            EntryRow(
                path = cell.path,
                title = cell.path.substringAfterLast('/'),
                typeRes = cell.typeRes,
                iconRes = if (cell.isFolder) R.drawable.ic_folder else R.drawable.ic_file_pdf,
                checked = isChecked(cell.path),
                source = source,
                onToggle = { onToggle(cell.path) },
                onOpen = { onOpen(cell.path, cell.isBundle) },
                indent = true,
            )
        }
    }
}

/** 资源管理器里的一格 / 一行：路径 + 类型角标 + 形态（是否文件夹、是否多章节主文件夹）。 */
private data class ExploreCell(
    val path: String,
    val typeRes: Int,
    /** 文件夹形态的格子（封面取内部图片，图标用文件夹）。 */
    val isFolder: Boolean,
    /** 多章节本子的「主文件夹」：双击 / 浏览会进入它看内部章节。 */
    val isBundle: Boolean,
    /** 所属条目是否为 R18（Pixiv SFW 虚化封面用）。 */
    val r18: Boolean = false,
)

/**
 * 把一个扫描结果在当前**类型筛选**下展开成格子（多章节主文件夹只占一格）。
 *
 * 类型筛选落到单个格子上：一本漫画同时有图片文件夹与 PDF 时，「仅 PDF / 仅文件夹」
 * 只会留下对应的那一格（否则两种筛选看起来会和「全部」一模一样）。
 */
private fun cellsOf(entry: LibraryEntry, filter: String): List<ExploreCell> = buildList {
    if (entry.isBundle) {
        if (entry.folder.isNotEmpty()) {
            add(ExploreCell(entry.folder, R.string.explorer_type_bundle, true, true, entry.r18))
        }
        return@buildList
    }
    if (entry.folder.isNotEmpty() && filter != FILTER_PDF) {
        add(ExploreCell(entry.folder, R.string.explorer_type_folder, true, false, entry.r18))
    }
    if (entry.pdf.isNotEmpty() && filter != FILTER_FOLDER) {
        add(ExploreCell(entry.pdf, R.string.explorer_type_pdf, false, false, entry.r18))
    }
}

/**
 * 两组筛选下这个条目要不要出现（等价于「它至少产出一个格子」）。
 *
 * 多章节主文件夹**不再被当成图片文件夹**：里面还有 PDF 就会出现在「仅 PDF」里
 * （「不保留图片」下载出来的主文件夹只剩 PDF，就只出现在「仅 PDF」）。
 */
private fun entryVisible(entry: LibraryEntry, filter: String, kind: String): Boolean {
    if (!kindMatches(entry, kind)) return false
    if (entry.isBundle) {
        return when (filter) {
            FILTER_PDF -> entry.hasPdf
            FILTER_FOLDER -> entry.hasFolder
            else -> true
        }
    }
    return cellsOf(entry, filter).isNotEmpty()
}

/** 单 / 多章节筛选：多章节 = 多章节本子的「主文件夹」（内含整本资料的 album.json）。 */
private fun kindMatches(entry: LibraryEntry, kind: String): Boolean = when (kind) {
    KIND_SINGLE -> !entry.isBundle
    KIND_MULTI -> entry.isBundle
    else -> true
}

/** 来源筛选匹配：`all` 全通过；其余按 `entry.source`（缺省 jm）比对（Task 4.10）。 */
private fun sourceMatches(entry: LibraryEntry, filter: String): Boolean = when (filter) {
    "jm" -> entry.source.equals("jm", ignoreCase = true)
    "pixiv" -> entry.source.equals("pixiv", ignoreCase = true)
    else -> true
}

/** 来源角标 / 筛选用文案：Pixiv / JM（复用既有来源名文案）。 */
private fun sourceLabelRes(source: String): Int =
    if (source.equals("pixiv", ignoreCase = true)) R.string.source_name_pixiv else R.string.source_name_jm

/** 资源管理器来源筛选胶囊：「全部 / 禁漫 / Pixiv」（Task 4.10，与任务页同风格）。 */
@Composable
private fun ExplorerSourceChips(state: ExplorerState) {
    val options = listOf(
        "all" to stringResource(R.string.history_source_all),
        "jm" to stringResource(R.string.source_name_jm),
        "pixiv" to stringResource(R.string.source_name_pixiv),
    )
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        options.forEach { (value, label) ->
            val active = state.sourceFilter == value
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        if (state.sourceFilter != value) {
                            state.sourceFilter = value
                            state.clearChecked()
                        }
                    },
                shape = RoundedCornerShape(50),
                color = if (active) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                tonalElevation = 0.dp,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                    else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                    maxLines = 1,
                )
            }
        }
    }
}

/** 当前筛选下**可被勾选**的路径（全选框据它算三态、并决定「全选」选哪些）。 */
private fun selectablePaths(entry: LibraryEntry, filter: String): List<String> =
    cellsOf(entry, filter).map { it.path }

/**
 * 一条可勾选的行：**复选框（及其附近一小圈）**单击即勾选，「其余地方」只认双击（浏览）。
 *
 * 为什么这样分工：`combinedClickable` 同时带单击与双击时，单击必须等**双击判定窗口**
 * 过去才敢上报（否则无法区分），用户感受就是「点了要等半秒才选上」。把单击限定在
 * 复选框附近、其余只保留双击之后，单击是即时的、双击也不会误触勾选。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    path: String,
    title: String,
    typeRes: Int,
    iconRes: Int,
    checked: Boolean,
    source: String = "jm",
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    indent: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            // 行体只接受双击（打开 / 浏览）；单击交给左边复选框那一片
            .pointerInput(path) {
                detectTapGestures(onDoubleTap = { onOpen() })
            }
            .padding(start = if (indent) 18.dp else 0.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // 复选框 + 略微扩大的命中区（手指更好按）；Checkbox 自身不消费点击，
        // 由外层可点区域统一处理，避免「点复选框同时触发两次切换」。
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable { onToggle() }
                .padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            Checkbox(checked = checked, onCheckedChange = null)
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(12.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = stringResource(typeRes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = stringResource(sourceLabelRes(source)),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 元数据弹窗里的一行「标签 + 值」（可长按选中复制）。 */
@Composable
private fun MetaRow(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(text = value.ifEmpty { "—" }, style = MaterialTheme.typography.bodySmall)
    }
}

private fun explorerModeLabelRes(key: String): Int = when (key) {
    "name" -> R.string.explorer_mode_name
    "author" -> R.string.explorer_mode_author
    "tag" -> R.string.explorer_mode_tag
    "id" -> R.string.explorer_mode_id
    else -> R.string.explorer_mode_all
}

private fun explorerSortLabelRes(key: String): Int = when (key) {
    "time" -> R.string.explorer_sort_time
    "size" -> R.string.explorer_sort_size
    "pages" -> R.string.explorer_sort_pages
    else -> R.string.explorer_sort_name
}

/**
 * 把所选 SAF Uri 的内容写到应用缓存，再交给 Python 复制进下载目录并写元数据。
 *
 * 为什么不直接把 Uri 交给 Python：Python 打不开 `content://`，而下载目录是应用私有外部目录，
 * 在 Kotlin 侧用缓存落地一次再由 Python 复制，比让两端都去处理 SAF 简单得多。
 * 临时文件无论如何都会在结束时删掉。
 */
private suspend fun copyAndImport(context: Context, uri: Uri): ApiResult<ImportedPdf> =
    withContext(Dispatchers.IO) {
        val temp = File(context.cacheDir, "import_${System.currentTimeMillis()}.pdf")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                temp.outputStream().use { output -> input.copyTo(output) }
            } ?: return@withContext ApiResult.Err("无法读取所选文件")
            ApiBridge.importPdf(temp.absolutePath, queryDisplayName(context, uri))
        } catch (error: Throwable) {
            ApiResult.Err(error.message ?: error.toString())
        } finally {
            temp.delete()
        }
    }

/** 从 SAF Uri 取显示文件名（取不到就给一个兜底名，Python 侧还会再补 .pdf 后缀）。 */
private fun queryDisplayName(context: Context, uri: Uri): String {
    var name = ""
    try {
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && cursor.moveToFirst()) name = cursor.getString(index).orEmpty()
        }
    } catch (_: Throwable) {
        name = ""
    }
    return name.ifEmpty { "imported.pdf" }
}