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
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.NovelDetailData
import com.j2pmobile.android.NovelTextBlock
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.components.CoverImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** 段落间距倍率（相对字号；官方移动网页 16px 正文配 24px 段距 = 1.5）。 */
private const val NOVEL_GAP_RATIO = 1.5f

/** 字号上下限与步长（sp）：每次 A−/A+ 跳 2sp。 */
private const val NOVEL_FONT_MIN = 14
private const val NOVEL_FONT_MAX = 28
private const val NOVEL_FONT_STEP = 2
private const val NOVEL_FONT_DEFAULT = 18

/** 夜间背景与正文字色（取自官方移动网页深色阅读区实测：rgb(31,31,31) / rgb(183,183,183)）。 */
private val NOVEL_NIGHT_BG = Color(0xFF1F1F1F)
private val NOVEL_NIGHT_FG = Color(0xFFB7B7B7)

/** 护眼背景与正文字色。 */
private val NOVEL_EYE_BG = Color(0xFFCCE8CF)
private val NOVEL_EYE_FG = Color(0xFF27372B)

/** 行距三档（紧凑 / 标准 / 宽松）：按字号倍数换算行高。 */
internal enum class NovelLineSpacing(
    val key: String,
    val multiplier: Float,
    @StringRes val labelRes: Int,
) {
    COMPACT("compact", 1.5f, R.string.novel_reader_spacing_compact),
    NORMAL("normal", 1.8f, R.string.novel_reader_spacing_normal),
    LOOSE("loose", 2.1f, R.string.novel_reader_spacing_loose);

    fun next(): NovelLineSpacing = entries[(ordinal + 1) % entries.size]

    companion object {
        fun fromKey(key: String?): NovelLineSpacing =
            entries.firstOrNull { it.key == key } ?: NORMAL
    }
}

/** 阅读背景三档（日间 / 夜间 / 护眼）。 */
internal enum class NovelBackground(
    val key: String,
    @StringRes val labelRes: Int,
) {
    DAY("day", R.string.novel_reader_bg_day),
    NIGHT("night", R.string.novel_reader_bg_night),
    EYE("eye", R.string.novel_reader_bg_eye);

    companion object {
        fun fromKey(key: String?): NovelBackground =
            entries.firstOrNull { it.key == key } ?: DAY
    }
}

/**
 * 小说阅读的本地记忆（主人补充裁决⑧：阅读进度 + 排版设置都本地持久化）。
 *
 * 进度按小说 ID 存「正文滚动百分比」（0..1），字号 / 行距 / 背景全局共用。
 */
internal object NovelReaderPrefs {

    private const val NAME = "novel_reader_prefs"
    private const val KEY_FONT = "font_sp"
    private const val KEY_SPACING = "line_spacing"
    private const val KEY_BG = "background"
    private const val PROGRESS_PREFIX = "progress_"

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun fontSize(context: Context): Int =
        prefs(context).getInt(KEY_FONT, NOVEL_FONT_DEFAULT)
            .coerceIn(NOVEL_FONT_MIN, NOVEL_FONT_MAX)

    fun saveFontSize(context: Context, sp: Int) {
        prefs(context).edit()
            .putInt(KEY_FONT, sp.coerceIn(NOVEL_FONT_MIN, NOVEL_FONT_MAX))
            .apply()
    }

    fun lineSpacing(context: Context): NovelLineSpacing =
        NovelLineSpacing.fromKey(prefs(context).getString(KEY_SPACING, null))

    fun saveLineSpacing(context: Context, value: NovelLineSpacing) {
        prefs(context).edit().putString(KEY_SPACING, value.key).apply()
    }

    fun background(context: Context): NovelBackground =
        NovelBackground.fromKey(prefs(context).getString(KEY_BG, null))

    fun saveBackground(context: Context, value: NovelBackground) {
        prefs(context).edit().putString(KEY_BG, value.key).apply()
    }

    fun progress(context: Context, novelId: String): Float =
        prefs(context).getFloat(PROGRESS_PREFIX + novelId, 0f).coerceIn(0f, 1f)

    fun saveProgress(context: Context, novelId: String, fraction: Float) {
        prefs(context).edit()
            .putFloat(PROGRESS_PREFIX + novelId, fraction.coerceIn(0f, 1f))
            .apply()
    }
}

/** 正文渲染项：连续文本行聚合成段，图片单独成项，空行/分页转段落间距。 */
internal sealed interface NovelRenderItem {
    data class Para(val text: String) : NovelRenderItem
    data class Image(val url: String) : NovelRenderItem
    data object Gap : NovelRenderItem
}

internal fun buildNovelRenderItems(blocks: List<NovelTextBlock>): List<NovelRenderItem> {
    val out = ArrayList<NovelRenderItem>()
    val buffer = StringBuilder()
    fun flush() {
        if (buffer.isNotEmpty()) {
            out.add(NovelRenderItem.Para(buffer.toString()))
            buffer.clear()
        }
    }
    fun gap() {
        if (out.isNotEmpty() && out.last() != NovelRenderItem.Gap) out.add(NovelRenderItem.Gap)
    }
    for (block in blocks) {
        when (block.type) {
            "image" -> {
                flush()
                if (block.url.isNotBlank()) out.add(NovelRenderItem.Image(block.url))
            }

            "page_break" -> {
                flush()
                gap()
            }

            else -> {
                if (block.text.isEmpty()) {
                    flush()
                    gap()
                } else {
                    if (buffer.isNotEmpty()) buffer.append('\n')
                    buffer.append(block.text)
                }
            }
        }
    }
    flush()
    while (out.isNotEmpty() && out.last() == NovelRenderItem.Gap) out.removeAt(out.lastIndex)
    return out
}

/** 正文块缺失时的兜底：按原文换行拆成文本块（解析结果为空但 content 有值时用）。 */
private fun fallbackBlocks(content: String): List<NovelTextBlock> =
    content.replace("\r\n", "\n").replace("\r", "\n").split("\n")
        .map { NovelTextBlock(type = "text", text = it) }

/**
 * 小说文本阅读器（有状态外壳）。
 *
 * 结构从现有漫画阅读器 [ReaderScreen] 改（主人裁决②）：顶栏沿用应用顶栏（返回 + 标题）；
 * 正文整页可滚动，点正文切换沉浸（收起顶栏与底栏）；底部两行控制区（主人补充裁决⑦）：
 * 第 1 行「进度 x% + 进度滑杆 + 字号 A−/当前字号/A+」；
 * 第 2 行「行距（3 档循环）/ 背景（日间・夜间・护眼）/ 书签 / 上一话・下一话（有系列时）」。
 *
 * 进度与排版设置都本地持久化（[NovelReaderPrefs]），进入自动恢复上次位置。
 */
@Composable
fun NovelReaderScreen(
    novelId: String,
    cache: PageCache,
    /** 是否沉浸（由外壳持有：沉浸时收起应用顶栏）。 */
    immersive: Boolean,
    onToggleImmersive: () -> Unit,
    onOpenNovel: (String) -> Unit,
    /** 标题加载后回传给外壳（应用顶栏标题用）。 */
    onTitleChange: (String) -> Unit = {},
    modifier: Modifier = Modifier,
    /** 预览用：非 null 时直接用静态数据渲染，不联网、不读写本地进度。 */
    previewDetail: NovelDetailData? = null,
    /** 预览用：顶部进度条显示的百分比（0..1）。 */
    previewProgress: Float = 0f,
    /** Pixiv 安全模式兜底弹窗选「取消」后回到上一页（由外壳注入）。 */
    onSfwBlockedCancel: () -> Unit = {},
    onPixivError: PixivErrorReporter? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val sfw = LocalSfw.current
    val cacheKey = "novel|$novelId"

    val cachedDetail = remember(novelId) { previewDetail ?: cache.novel(cacheKey) }
    var loading by remember(novelId) { mutableStateOf(cachedDetail == null) }
    var detail by remember(novelId) { mutableStateOf(cachedDetail) }
    var loadError by remember(novelId) { mutableStateOf<String?>(null) }
    var statusRes by remember(novelId) { mutableStateOf(R.string.status_ready) }
    var statusKind by remember(novelId) { mutableStateOf(StatusKind.IDLE) }
    // Task 3.11：阅读器书签真实写操作（复用详情 extra 的 bookmarked / bookmark_id）
    var writeBusy by remember(novelId) { mutableStateOf(false) }

    fun applyDetail(next: NovelDetailData) {
        detail = next
        cache.putNovel(cacheKey, next)
    }

    fun handleWriteError(err: ApiResult.Err, retry: () -> Unit) {
        if (onPixivError != null && isPixivDialogError(err)) {
            onPixivError.invoke(err) { retry() }
        } else {
            Toast.makeText(
                context,
                context.getString(
                    R.string.pixiv_novel_bookmark_failed,
                    err.message.ifBlank { err.code },
                ),
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    fun performBookmarkToggle(launchScope: CoroutineScope? = null) {
        if (previewDetail != null) return
        val cur = detail ?: return
        if (writeBusy) return
        val launch = launchScope ?: scope
        val bookmarked = cur.extra["bookmarked"] == true
        val bookmarkId = cur.extra["bookmark_id"]?.toString().orEmpty().trim()
        val count = cur.extraInt("bookmark_count")
        writeBusy = true
        if (bookmarked) {
            if (bookmarkId.isEmpty()) {
                writeBusy = false
                Toast.makeText(context, R.string.pixiv_novel_bookmark_id_missing, Toast.LENGTH_SHORT).show()
                return
            }
            applyDetail(
                cur.copy(
                    extra = cur.extra + ("bookmarked" to false) +
                        ("bookmark_id" to "") + ("bookmark_count" to (count - 1).coerceAtLeast(0))
                )
            )
            launch.launch {
                val result = ApiBridge.pixivBookmarkDelete("novel", novelId, bookmarkId)
                writeBusy = false
                when (result) {
                    is ApiResult.Ok -> Unit
                    is ApiResult.Err -> {
                        applyDetail(cur)
                        handleWriteError(result) { performBookmarkToggle(PixivActionScope) }
                    }
                }
            }
        } else {
            applyDetail(
                cur.copy(
                    extra = cur.extra + ("bookmarked" to true) + ("bookmark_count" to (count + 1))
                )
            )
            launch.launch {
                val result = ApiBridge.pixivBookmarkAdd("novel", novelId)
                writeBusy = false
                when (result) {
                    is ApiResult.Ok -> {
                        val bid = result.value.bookmarkId
                        if (bid.isNotBlank()) {
                            val latest = detail
                            if (latest != null && latest.extra["bookmarked"] == true) {
                                applyDetail(latest.copy(extra = latest.extra + ("bookmark_id" to bid)))
                            }
                        }
                    }

                    is ApiResult.Err -> {
                        applyDetail(cur)
                        handleWriteError(result) { performBookmarkToggle(PixivActionScope) }
                    }
                }
            }
        }
    }

    // 排版设置（本地持久化）
    var fontSize by remember { mutableIntStateOf(NovelReaderPrefs.fontSize(context)) }
    var lineSpacing by remember { mutableStateOf(NovelReaderPrefs.lineSpacing(context)) }
    var background by remember { mutableStateOf(NovelReaderPrefs.background(context)) }

    // 沉浸式：连同系统栏一起收起（与漫画阅读器同款）
    DisposableEffect(immersive) {
        val controller = ViewCompat.getWindowInsetsController(view)
        if (immersive) {
            controller?.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller?.hide(WindowInsetsCompat.Type.systemBars())
        } else {
            controller?.show(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            ViewCompat.getWindowInsetsController(view)?.show(WindowInsetsCompat.Type.systemBars())
        }
    }

    fun loadDetail() {
        scope.launch {
            loading = true
            loadError = null
            when (val result = ApiBridge.novelDetail(novelId, "pixiv")) {
                is ApiResult.Ok -> {
                    detail = result.value
                    cache.putNovel(cacheKey, result.value)
                    onTitleChange(result.value.title)
                    ApiBridge.historyAdd(
                        novelId, result.value.title, result.value.author, "pixiv",
                        result.value.coverUrl, "novel",
                        r18 = result.value.isR18,
                    )
                }

                is ApiResult.Err -> {
                    loadError = result.message
                    onPixivError?.invoke(result) { loadDetail() }
                }
            }
            loading = false
        }
    }

    LaunchedEffect(novelId) {
        val cached = cachedDetail
        if (cached != null) {
            onTitleChange(cached.title)
            if (previewDetail == null) {
                ApiBridge.historyAdd(
                    novelId, cached.title, cached.author, "pixiv", cached.coverUrl, "novel",
                    r18 = cached.isR18,
                )
            }
        } else {
            loadDetail()
        }
    }

    val current = detail
    val sfwKey = "pixiv|$novelId"
    val sfwBlocked = previewDetail == null && current != null && current.isR18 &&
        sfw.enabled && sfw.allowedKey != sfwKey
    LaunchedEffect(sfwBlocked, current?.isR18) {
        if (sfwBlocked) {
            sfw.pending = SfwPending(
                sfwKey,
                current?.title.orEmpty(),
                onAllow = {},
                onCancel = onSfwBlockedCancel,
            )
        }
    }
    when {
        loading && current == null -> NovelReaderLoading(modifier.fillMaxSize())
        current == null -> NovelReaderError(
            message = loadError,
            onRetry = ::loadDetail,
            modifier = modifier.fillMaxSize(),
        )

        sfwBlocked -> NovelReaderLoading(modifier.fillMaxSize())

        else -> {
            val gated = current.isLoginGated()
            val hasContent = current.hasContent()
            val series = remember(current) { current.seriesNav() }
            val palette = novelPalette(background)

            if (gated || !hasContent) {
                Box(
                    modifier = modifier
                        .fillMaxSize()
                        .background(palette.background),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(
                            if (gated) R.string.novel_login_required else R.string.novel_empty_content
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = palette.secondary,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 28.dp),
                    )
                }
            } else {
                val blocks = remember(current) {
                    current.blocks.ifEmpty {
                        if (current.content.isNotBlank()) fallbackBlocks(current.content) else emptyList()
                    }
                }
                val items = remember(blocks) { buildNovelRenderItems(blocks) }
                // 上次进度：作为 LazyColumn 首帧的初始位置（不闪、不等布局）
                val savedFraction = remember(novelId) {
                    if (previewDetail != null) previewProgress else NovelReaderPrefs.progress(context, novelId)
                }
                val initialIndex = remember(novelId, items.size) {
                    fractionToIndex(savedFraction, items.size)
                }
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = initialIndex)
                var progress by remember(novelId) {
                    mutableFloatStateOf(if (previewDetail != null) previewProgress else savedFraction)
                }

                // 持续保存进度（按首可见项占比；预览模式不写本地）
                // Task 2.17：同步写入 collection.dat 的 progress（继续阅读）；进入即写当前百分比，
                // 滚动时 SharedPreferences 立即写、collection 去抖 350ms 写，避免频繁加密落盘。
                LaunchedEffect(novelId, items.size, previewDetail != null) {
                    if (items.isEmpty() || previewDetail != null) return@LaunchedEffect
                    val info = current
                    suspend fun saveShelfProgress(fraction: Float) {
                        ApiBridge.progressSave(
                            source = "pixiv",
                            kind = "novel",
                            albumId = novelId,
                            percent = fraction.toDouble(),
                            name = info.title,
                            author = info.author,
                            coverUrl = info.coverUrl,
                            online = true,
                            r18 = info.isR18,
                        )
                    }
                    saveShelfProgress(progress)
                    snapshotFlow { indexToFraction(listState.firstVisibleItemIndex, items.size) }
                        .collectLatest { fraction ->
                            progress = fraction
                            NovelReaderPrefs.saveProgress(context, novelId, fraction)
                            delay(350)
                            saveShelfProgress(fraction)
                        }
                }

                Column(
                    modifier = modifier
                        .fillMaxSize()
                        .background(palette.background),
                ) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .pointerInput(Unit) {
                                detectTapGestures { onToggleImmersive() }
                            },
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
                        ) {
                            itemsIndexed(items) { _, item ->
                                when (item) {
                                    is NovelRenderItem.Para -> Text(
                                        text = item.text,
                                        color = palette.text,
                                        fontSize = fontSize.sp,
                                        lineHeight = (fontSize * lineSpacing.multiplier).sp,
                                        style = MaterialTheme.typography.bodyLarge,
                                    )

                                    is NovelRenderItem.Image -> Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(vertical = (fontSize * 0.5f).dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        CoverImage(
                                            url = item.url,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .aspectRatio(4f / 3f)
                                                .clip(RoundedCornerShape(8.dp)),
                                        )
                                    }

                                    NovelRenderItem.Gap -> Spacer(
                                        Modifier.height((fontSize * NOVEL_GAP_RATIO).dp)
                                    )
                                }
                            }
                            item(key = "tail") { Spacer(Modifier.height(24.dp)) }
                        }
                    }

                    if (!immersive) {
                        NovelReaderControls(
                            progress = progress,
                            items = items,
                            fontSp = fontSize,
                            lineSpacing = lineSpacing,
                            background = background,
                            series = series,
                            statusRes = statusRes,
                            statusKind = statusKind,
                            onJumpProgress = { target ->
                                val index = fractionToIndex(target, items.size)
                                scope.launch { listState.scrollToItem(index) }
                            },
                            onStepParagraph = { delta ->
                                val cur = fractionToIndex(progress, items.size)
                                var target = cur + delta
                                while (target in items.indices && items[target] is NovelRenderItem.Gap) {
                                    target += delta
                                }
                                target = target.coerceIn(0, items.lastIndex.coerceAtLeast(0))
                                scope.launch { listState.scrollToItem(target) }
                            },
                            onFontMinus = {
                                val next = (fontSize - NOVEL_FONT_STEP).coerceAtLeast(NOVEL_FONT_MIN)
                                fontSize = next
                                NovelReaderPrefs.saveFontSize(context, next)
                            },
                            onFontPlus = {
                                val next = (fontSize + NOVEL_FONT_STEP).coerceAtMost(NOVEL_FONT_MAX)
                                fontSize = next
                                NovelReaderPrefs.saveFontSize(context, next)
                            },
                            onCycleSpacing = {
                                val next = lineSpacing.next()
                                lineSpacing = next
                                NovelReaderPrefs.saveLineSpacing(context, next)
                            },
                            onSelectBackground = { value ->
                                background = value
                                NovelReaderPrefs.saveBackground(context, value)
                            },
                            onBookmark = { performBookmarkToggle() },
                            bookmarked = current.extra["bookmarked"] == true,
                            onOpenNovel = onOpenNovel,
                        )
                    }
                }
            }
        }
    }
}

/** 百分比 → 列表项下标（0..lastIndex）。 */
internal fun fractionToIndex(fraction: Float, size: Int): Int {
    if (size <= 1) return 0
    return (fraction.coerceIn(0f, 1f) * (size - 1)).roundToInt().coerceIn(0, size - 1)
}

/** 拖到某进度时的目标信息：百分比 + 估算段落位置（1 基，用于拖动气泡提示）。 */
internal data class NovelJumpInfo(val percent: Int, val paragraph: Int, val paragraphs: Int)

internal fun novelJumpInfo(fraction: Float, items: List<NovelRenderItem>): NovelJumpInfo {
    val total = items.count { it is NovelRenderItem.Para }
    val percent = (fraction.coerceIn(0f, 1f) * 100f).roundToInt()
    if (total == 0 || items.isEmpty()) return NovelJumpInfo(percent, 0, 0)
    val index = fractionToIndex(fraction, items.size)
    val ordinal = items.take(index + 1).count { it is NovelRenderItem.Para }.coerceIn(1, total)
    return NovelJumpInfo(percent, ordinal, total)
}

/** 首可见项下标 → 百分比（最后一项 = 100%）。 */
private fun indexToFraction(index: Int, size: Int): Float {
    if (size <= 1) return 1f
    return (index.toFloat() / (size - 1)).coerceIn(0f, 1f)
}

/** 背景主题对应的前景色组。 */
private data class NovelPalette(val background: Color, val text: Color, val secondary: Color)

@Composable
private fun novelPalette(background: NovelBackground): NovelPalette = when (background) {
    NovelBackground.NIGHT -> NovelPalette(NOVEL_NIGHT_BG, NOVEL_NIGHT_FG, NOVEL_NIGHT_FG.copy(alpha = 0.72f))
    NovelBackground.EYE -> NovelPalette(NOVEL_EYE_BG, NOVEL_EYE_FG, NOVEL_EYE_FG.copy(alpha = 0.72f))
    else -> NovelPalette(
        background = MaterialTheme.colorScheme.background,
        text = MaterialTheme.colorScheme.onBackground,
        secondary = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/**
 * 阅读器底部两行控制区（2026-12-27 第二轮口径）：字体缩放移到第 2 行，进度条独占第 1 行。
 *
 * 第 1 行：进度百分比 + 全宽进度滑杆（拖动时显示气泡：目标百分比 + 估算段落位置）；
 * 第 2 行（可横向滚动）：字号 A− / 当前字号 / A+、行距、背景（日间・夜间・护眼）、
 * 上一段/下一段微调、书签、上一话・下一话（有系列时）。
 */
@Composable
private fun NovelReaderControls(
    progress: Float,
    items: List<NovelRenderItem>,
    fontSp: Int,
    lineSpacing: NovelLineSpacing,
    background: NovelBackground,
    series: NovelSeriesNav?,
    statusRes: Int,
    statusKind: StatusKind,
    onJumpProgress: (Float) -> Unit,
    onStepParagraph: (Int) -> Unit,
    onFontMinus: () -> Unit,
    onFontPlus: () -> Unit,
    onCycleSpacing: () -> Unit,
    onSelectBackground: (NovelBackground) -> Unit,
    onBookmark: () -> Unit,
    bookmarked: Boolean = false,
    onOpenNovel: (String) -> Unit,
) {
    var dragging by remember { mutableStateOf<Float?>(null) }
    val sliderValue = dragging ?: progress
    val percent = (progress.coerceIn(0f, 1f) * 100f).roundToInt()
    val jumpInfo = dragging?.let { novelJumpInfo(it, items) }

    Surface(tonalElevation = 3.dp) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            // 拖动气泡：目标百分比 + 估算段落位置
            if (jumpInfo != null) {
                Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    ) {
                        Text(
                            text = stringResource(
                                R.string.novel_reader_jump_bubble,
                                jumpInfo.percent,
                                jumpInfo.paragraph,
                                jumpInfo.paragraphs,
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        )
                    }
                }
            }
            // 第 1 行：进度 + 全宽滑杆
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.novel_reader_progress, percent),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    modifier = Modifier.width(44.dp),
                )
                Slider(
                    value = sliderValue,
                    valueRange = 0f..1f,
                    onValueChange = { dragging = it },
                    onValueChangeFinished = {
                        val target = dragging ?: progress
                        dragging = null
                        onJumpProgress(target)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            // 第 2 行：字号 / 行距 / 背景 / 段落微调 / 书签 / 上下话（可横向滚动，窄屏不挤丢）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                IconButton(
                    onClick = onFontMinus,
                    enabled = fontSp > NOVEL_FONT_MIN,
                    modifier = Modifier.size(32.dp),
                ) {
                    Text("A−", style = MaterialTheme.typography.labelMedium)
                }
                Text(
                    text = "${fontSp}sp",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    modifier = Modifier.width(40.dp),
                    textAlign = TextAlign.Center,
                )
                IconButton(
                    onClick = onFontPlus,
                    enabled = fontSp < NOVEL_FONT_MAX,
                    modifier = Modifier.size(32.dp),
                ) {
                    Text("A+", style = MaterialTheme.typography.labelMedium)
                }
                TextButton(
                    onClick = onCycleSpacing,
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                ) {
                    Text(stringResource(lineSpacing.labelRes), maxLines = 1)
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    NovelBackground.entries.forEach { option ->
                        NovelBgChip(
                            label = stringResource(option.labelRes),
                            selected = option == background,
                            onClick = { onSelectBackground(option) },
                        )
                    }
                }
                TextButton(
                    onClick = { onStepParagraph(-1) },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                ) {
                    Text(stringResource(R.string.novel_reader_step_prev), maxLines = 1)
                }
                TextButton(
                    onClick = { onStepParagraph(1) },
                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                ) {
                    Text(stringResource(R.string.novel_reader_step_next), maxLines = 1)
                }
                IconButton(onClick = onBookmark, modifier = Modifier.size(36.dp)) {
                    Icon(
                        painter = painterResource(R.drawable.ic_bookmark),
                        contentDescription = stringResource(R.string.novel_bookmark),
                        tint = if (bookmarked) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
                if (series?.prevId?.isNotBlank() == true) {
                    IconButton(
                        onClick = { onOpenNovel(series.prevId) },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron_left),
                            contentDescription = stringResource(R.string.novel_reader_prev),
                        )
                    }
                }
                if (series?.nextId?.isNotBlank() == true) {
                    IconButton(
                        onClick = { onOpenNovel(series.nextId) },
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_chevron_right),
                            contentDescription = stringResource(R.string.novel_reader_next),
                        )
                    }
                }
            }
            if (statusKind != StatusKind.IDLE || statusRes != R.string.status_ready) {
                StatusLine(res = statusRes, arg = null, kind = statusKind)
            }
        }
    }
}

/** 背景三段控件（日间 / 夜间 / 护眼）：选中项主色高亮。 */
@Composable
private fun NovelBgChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier.clip(RoundedCornerShape(50)).clickable(onClick = onClick),
        shape = RoundedCornerShape(50),
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface,
        contentColor = if (selected) {
            MaterialTheme.colorScheme.onPrimary
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        border = if (selected) {
            null
        } else {
            BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        },
        tonalElevation = 0.dp,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
        )
    }
}

@Composable
private fun NovelReaderLoading(modifier: Modifier = Modifier) {
    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            CircularProgressIndicator(modifier = Modifier.size(30.dp), strokeWidth = 3.dp)
            Spacer(Modifier.height(10.dp))
            Text(
                text = stringResource(R.string.pixiv_detail_loading),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun NovelReaderError(
    message: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = stringResource(R.string.pixiv_home_load_failed, message.orEmpty()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onClick = onRetry) {
                Text(stringResource(R.string.btn_retry))
            }
        }
    }
}
