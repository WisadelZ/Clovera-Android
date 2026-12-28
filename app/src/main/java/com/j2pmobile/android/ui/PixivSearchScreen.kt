@file:OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumItem
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.LocalWorkStatesData
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.PixivSuggestData
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.components.EmptySection
import com.j2pmobile.android.ui.components.HomeSectionHeader
import com.j2pmobile.android.ui.components.ImageFirstWorkCard
import com.j2pmobile.android.ui.components.SkeletonBox
import com.j2pmobile.android.ui.components.TagChip
import com.j2pmobile.android.ui.components.TagCollectDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 联想防抖：输入停顿 350ms 后才请求 suggestion。 */
private const val PIXIV_SUGGEST_DEBOUNCE_MS = 350L

/** 落地页搜索框旁筛选下拉（第二轮反馈第三批 #13）：插画·漫画 / 小说 / 用户。 */
object PixivSearchFilter {
    const val ILLUST_MANGA = "illust_manga"
    const val NOVEL = "novel"
    const val USER = "user"
    val all = listOf(ILLUST_MANGA, NOVEL, USER)
}

/** 纯数字关键词（作品 / 小说 / 用户 ID）判断：用于直达详情接口，不依赖官方搜索。 */
internal fun isPixivIdKeyword(word: String): Boolean {
    val text = word.trim()
    return text.isNotEmpty() && text.all { it in '0'..'9' }
}

/**
 * Pixiv 本地搜索历史（仅本机 SharedPreferences，不写云端、不进备份）。
 *
 * 最新在前、去重（同词提前）、上限 [LIMIT] 条；换行会被规整为空格，避免破坏编码。
 */
object PixivSearchHistory {
    private const val PREFS_NAME = "jm2pdf_prefs"
    private const val KEY_HISTORY = "pixiv_search_history"
    const val LIMIT = 20

    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun sanitize(value: String): String = value.replace('\n', ' ').replace('\r', ' ').trim()

    internal fun parse(raw: String?): List<String> = raw.orEmpty()
        .split('\n')
        .map(::sanitize)
        .filter { it.isNotEmpty() }
        .distinct()
        .take(LIMIT)

    fun load(context: Context): List<String> = parse(prefs(context).getString(KEY_HISTORY, null))

    fun add(context: Context, keyword: String): List<String> {
        val word = sanitize(keyword)
        val current = load(context)
        if (word.isEmpty()) return current
        val updated = (listOf(word) + current.filterNot { it == word }).take(LIMIT)
        prefs(context).edit().putString(KEY_HISTORY, updated.joinToString("\n")).apply()
        return updated
    }

    fun clear(context: Context): List<String> {
        prefs(context).edit().remove(KEY_HISTORY).apply()
        return emptyList()
    }
}

/** 输入时的联想加载态（仅记录与当前词匹配的结果）。 */
data class PixivTypedSuggest(
    val word: String = "",
    val data: PixivSuggestData? = null,
    val loading: Boolean = false,
    val error: String? = null,
)

/** Pixiv 搜索落地页的可变状态（由 AppShell 持有，切页返回仍保留）。 */
class PixivSearchState(
    val suggestLoader: suspend (String) -> ApiResult<PixivSuggestData> = {
        ApiBridge.pixivSearchSuggestion(it)
    },
) {
    var input by mutableStateOf("")
    var filter by mutableStateOf(PixivSearchFilter.ILLUST_MANGA)
    var history by mutableStateOf<List<String>>(emptyList())
    var landing by mutableStateOf(PixivHomeLoad<PixivSuggestData>())
    var typed by mutableStateOf(PixivTypedSuggest())

    /** 清缓存/重置用：自增令牌让尚未返回的旧请求结果失效。 */
    var epoch by mutableStateOf(0)
        private set

    fun reset() {
        epoch += 1
        input = ""
        filter = PixivSearchFilter.ILLUST_MANGA
        landing = PixivHomeLoad()
        typed = PixivTypedSuggest()
    }
}

/**
 * Pixiv 搜索落地页：搜索框 + 联想/历史/热门标签/推荐作品。
 *
 * 输入为空：本地搜索历史 + 热门标签 + 推荐作品；输入非空：防抖请求
 * `search/suggestion`，展示「搜索当前词」执行行 + 相关标签 chips + 推荐作品
 * （真实接口没有文本联想词，不伪造占位项）。历史点击直接按关键词搜索；
 * 热门/相关标签点击按标签进入结果页并带标签页头。
 */
@Composable
fun PixivSearchScreen(
    state: PixivSearchState,
    /** 主动提交关键词搜索（搜索按钮 / 键盘搜索 / 历史词 / 联想执行行）；第二参数为当前筛选。 */
    onSearchKeyword: (String, String) -> Unit,
    /** 点击热门/相关标签：标签词 + 默认分类。 */
    onSearchTag: (String, String) -> Unit,
    onOpenAlbum: (String) -> Unit,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
    hideDownloaded: Boolean = false,
    onPixivError: PixivErrorReporter? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var typedRetry by remember { mutableStateOf(0) }
    // Task 2.18：热门/相关标签长按收藏（点击仍按原逻辑跳标签搜索）
    var collectTag by remember { mutableStateOf<String?>(null) }

    fun loadLanding() {
        if (state.landing.loading) return
        val token = state.epoch
        state.landing = PixivHomeLoad(loading = true)
        scope.launch {
            val result = state.suggestLoader("")
            if (token != state.epoch) return@launch
            when (result) {
                is ApiResult.Ok -> state.landing = PixivHomeLoad(data = result.value)
                is ApiResult.Err -> {
                    state.landing = PixivHomeLoad(error = result.message)
                    onPixivError?.invoke(result) { loadLanding() }
                }
            }
        }
    }

    LaunchedEffect(state.epoch) {
        state.history = PixivSearchHistory.load(context)
        if (state.landing.data == null && state.landing.error == null && !state.landing.loading) {
            loadLanding()
        }
    }

    // 输入联想：LaunchedEffect 换 key 自动取消旧请求；结果回来再校验 input，防串词
    LaunchedEffect(state.input, state.epoch, typedRetry) {
        val word = state.input.trim()
        if (word.isEmpty()) {
            if (state.typed.word.isNotEmpty()) state.typed = PixivTypedSuggest()
            return@LaunchedEffect
        }
        if (state.typed.word == word && (state.typed.data != null || state.typed.error != null)) {
            return@LaunchedEffect
        }
        val token = state.epoch
        state.typed = PixivTypedSuggest(word = word, loading = true)
        delay(PIXIV_SUGGEST_DEBOUNCE_MS)
        val result = state.suggestLoader(word)
        if (token != state.epoch || state.input.trim() != word) return@LaunchedEffect
        when (result) {
            is ApiResult.Ok -> state.typed = PixivTypedSuggest(word = word, data = result.value)
            is ApiResult.Err -> {
                state.typed = PixivTypedSuggest(word = word, error = result.message)
                onPixivError?.invoke(result) { typedRetry += 1 }
            }
        }
    }

    fun submitKeyword() {
        val word = state.input.trim()
        if (word.isNotEmpty()) onSearchKeyword(word, state.filter)
    }

    val typedWord = state.input.trim()
    val sfwOn = LocalSfw.current.enabled
    Column(modifier = modifier.fillMaxSize()) {
        PixivSearchInputBar(
            value = state.input,
            placeholder = stringResource(R.string.pixiv_search_hint),
            readOnly = false,
            onValueChange = { state.input = it },
            onSearch = ::submitKeyword,
            showSearchButton = true,
            leading = {
                PixivSearchFilterDropdown(
                    selected = state.filter,
                    onSelect = { state.filter = it },
                )
            },
        )
        // 第四轮真机反馈 H10-1：搜索落地页搜索框下常驻 ID 直达提示（仅本页，结果页不重复）
        Text(
            text = stringResource(R.string.pixiv_search_id_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp),
        )
        if (typedWord.isEmpty()) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp),
            ) {
                item(key = "history") {
                    HistorySection(
                        history = state.history,
                        onSearch = { word -> onSearchKeyword(word, state.filter) },
                        onClear = { state.history = PixivSearchHistory.clear(context) },
                    )
                }
                val landing = state.landing
                when {
                    landing.loading -> item(key = "landing_loading") { LandingSkeleton() }
                    landing.error != null -> item(key = "landing_error") {
                        SearchErrorBlock(
                            text = stringResource(R.string.pixiv_home_load_failed, landing.error),
                            onRetry = ::loadLanding,
                        )
                    }

                    landing.data != null -> {
                        val data = landing.data
                        val hotTags = data.popularTags.illust
                            .map { it.tag }
                            .filter { it.isNotBlank() }
                            .distinct()
                            .take(12)
                        if (hotTags.isNotEmpty()) {
                            item(key = "hot_header") {
                                HomeSectionHeader(
                                    title = stringResource(R.string.pixiv_home_hot_tags),
                                    modifier = Modifier.padding(top = 8.dp),
                                )
                            }
                            item(key = "hot_tags") {
                                SearchTagChips(
                                    tags = hotTags,
                                    onClick = { onSearchTag(it, MediaKind.ILLUST) },
                                    onLongClick = { collectTag = it },
                                )
                            }
                        }
                        val recommends = workStates.filterVisible(
                            data.recommendedItems.ifEmpty { data.thumbnails },
                            hideDownloaded,
                            sfwOn,
                        ).take(4)
                        if (recommends.isNotEmpty()) {
                            item(key = "recommend_header") {
                                HomeSectionHeader(
                                    title = stringResource(R.string.pixiv_search_recommend),
                                    modifier = Modifier.padding(top = 12.dp),
                                )
                            }
                            item(key = "recommend_grid") {
                                SearchRecommendGrid(
                                    items = recommends,
                                    onOpenAlbum = onOpenAlbum,
                                    workStates = workStates,
                                )
                            }
                        }
                        if (hotTags.isEmpty() && recommends.isEmpty()) {
                            item(key = "landing_empty") {
                                EmptySection(stringResource(R.string.pixiv_home_empty_section))
                            }
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 20.dp),
            ) {
                item(key = "suggest_header") {
                    HomeSectionHeader(
                        title = stringResource(R.string.pixiv_search_suggestions),
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
                item(key = "suggest_go") {
                    SearchGoRow(
                        word = typedWord,
                        loading = state.typed.word == typedWord && state.typed.loading,
                        onClick = { onSearchKeyword(typedWord, state.filter) },
                    )
                }
                val typed = state.typed
                when {
                    typed.word == typedWord && typed.error != null -> item(key = "typed_error") {
                        SearchErrorBlock(
                            text = stringResource(R.string.pixiv_home_load_failed, typed.error),
                            onRetry = {
                                state.typed = PixivTypedSuggest(word = typedWord)
                                typedRetry += 1
                            },
                        )
                    }

                    typed.word == typedWord && typed.data != null -> {
                        val data = typed.data
                        val relatedTags = suggestionRelatedTags(data)
                        if (relatedTags.isNotEmpty()) {
                            item(key = "related_header") {
                                HomeSectionHeader(
                                    title = stringResource(R.string.pixiv_search_related_tags),
                                    modifier = Modifier.padding(top = 12.dp),
                                )
                            }
                            item(key = "related_tags") {
                                SearchTagChips(
                                    tags = relatedTags,
                                    onClick = { onSearchTag(it, MediaKind.ILLUST) },
                                    onLongClick = { collectTag = it },
                                )
                            }
                        }
                        val recommends = workStates.filterVisible(
                            data.recommendedItems.ifEmpty { data.thumbnails },
                            hideDownloaded,
                            sfwOn,
                        ).take(4)
                        if (recommends.isNotEmpty()) {
                            item(key = "typed_recommend_header") {
                                HomeSectionHeader(
                                    title = stringResource(R.string.pixiv_search_recommend),
                                    modifier = Modifier.padding(top = 12.dp),
                                )
                            }
                            item(key = "typed_recommend_grid") {
                                SearchRecommendGrid(
                                    items = recommends,
                                    onOpenAlbum = onOpenAlbum,
                                    workStates = workStates,
                                )
                            }
                        }
                        if (relatedTags.isEmpty() && recommends.isEmpty()) {
                            item(key = "typed_empty") {
                                EmptySection(stringResource(R.string.pixiv_home_empty_section))
                            }
                        }
                    }

                    else -> item(key = "typed_loading") { TypedSkeleton() }
                }
            }
        }
    }
    collectTag?.let { tag ->
        TagCollectDialog(tagName = tag, source = "pixiv", onDismiss = { collectTag = null })
    }
}

/** 搜索输入栏（落地页可编辑带「搜索」按钮；结果页只读带清空按钮）。 */
@Composable
internal fun PixivSearchInputBar(
    value: String,
    placeholder: String,
    readOnly: Boolean,
    onValueChange: (String) -> Unit,
    onSearch: () -> Unit,
    onClear: (() -> Unit)? = null,
    showSearchButton: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(2.dp))
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                readOnly = readOnly,
                singleLine = true,
                modifier = Modifier
                    .weight(1f)
                    .padding(vertical = 10.dp),
                textStyle = MaterialTheme.typography.bodyMedium.copy(
                    color = MaterialTheme.colorScheme.onSurface,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        inner()
                    }
                },
            )
            if (onClear != null) {
                IconButton(
                    onClick = onClear,
                    modifier = Modifier.size(40.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = stringResource(R.string.btn_clear),
                        modifier = Modifier.size(18.dp),
                    )
                }
            }
            if (showSearchButton) {
                Button(
                    onClick = onSearch,
                    enabled = value.isNotBlank() && !readOnly,
                    modifier = Modifier.height(36.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                ) {
                    Text(
                        text = stringResource(R.string.btn_search),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun HistorySection(
    history: List<String>,
    onSearch: (String) -> Unit,
    onClear: () -> Unit,
) {
    Column {
        HomeSectionHeader(
            title = stringResource(R.string.pixiv_search_history),
            actionText = if (history.isNotEmpty()) stringResource(R.string.pixiv_search_history_clear) else null,
            onAction = if (history.isNotEmpty()) onClear else null,
        )
        if (history.isEmpty()) {
            Text(
                text = stringResource(R.string.pixiv_search_history_empty),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 6.dp),
            )
        } else {
            FlowRow(
                modifier = Modifier.padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                history.forEach { word ->
                    TagChip(
                        text = word,
                        showHash = false,
                        onClick = { onSearch(word) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchGoRow(
    word: String,
    loading: Boolean,
    onClick: () -> Unit,
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        tonalElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_search),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.pixiv_search_go, word),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (loading) {
                Spacer(Modifier.width(8.dp))
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/** 搜索相关标签 chips（落地页 / 结果页标签页头共用；长按收藏，点击保持原行为）。 */
@Composable
internal fun SearchTagChips(
    tags: List<String>,
    onClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: ((String) -> Unit)? = null,
) {
    FlowRow(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        tags.forEach { tag ->
            TagChip(
                text = tag,
                onClick = { onClick(tag) },
                onLongClick = onLongClick?.let { { it(tag) } },
            )
        }
    }
}

/** 推荐作品两列图像优先大卡（落地页 / 输入联想共用）。 */
@Composable
internal fun SearchRecommendGrid(
    items: List<AlbumItem>,
    onOpenAlbum: (String) -> Unit,
    modifier: Modifier = Modifier,
    workStates: LocalWorkStatesData = LocalWorkStatesData(),
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.chunked(2).forEach { row ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                row.forEach { item ->
                    ImageFirstWorkCard(
                        item = item,
                        onClick = { onOpenAlbum(item.id) },
                        modifier = Modifier.weight(1f),
                        status = workStates.badgeFor(item),
                    )
                }
                repeat(maxOf(0, 2 - row.size)) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

/** 搜索错误块（落地页联想 / 结果页共用）。 */
@Composable
internal fun SearchErrorBlock(
    text: String,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = onRetry) {
            Text(stringResource(R.string.btn_retry))
        }
    }
}

private fun suggestionRelatedTags(data: PixivSuggestData): List<String> =
    (data.recommendByTags.illust.map { it.tag } + data.recommendTags.illust.map { it.tag })
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .distinct()
        .take(12)

@Composable
private fun LandingSkeleton() {
    Column(
        modifier = Modifier.padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SkeletonBox(Modifier.width(96.dp).height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(3) {
                SkeletonBox(
                    modifier = Modifier.weight(1f).height(30.dp),
                    shape = RoundedCornerShape(50),
                )
            }
        }
        SkeletonBox(Modifier.width(96.dp).height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            repeat(2) {
                SkeletonBox(Modifier.weight(1f).height(190.dp))
            }
        }
    }
}

@Composable
private fun TypedSkeleton() {
    Column(
        modifier = Modifier.padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SkeletonBox(Modifier.width(84.dp).height(16.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            repeat(3) {
                SkeletonBox(
                    modifier = Modifier.weight(1f).height(28.dp),
                    shape = RoundedCornerShape(50),
                )
            }
        }
    }
}

/** 搜索框旁的筛选下拉：插画·漫画 / 小说 / 用户。 */
@Composable
private fun PixivSearchFilterDropdown(selected: String, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .clickable { expanded = true }
                .padding(horizontal = 6.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(pixivSearchFilterLabelRes(selected)),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
            )
            Icon(
                painter = painterResource(R.drawable.ic_arrow_drop_down),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            PixivSearchFilter.all.forEach { filter ->
                DropdownMenuItem(
                    text = { Text(stringResource(pixivSearchFilterLabelRes(filter))) },
                    onClick = {
                        expanded = false
                        onSelect(filter)
                    },
                )
            }
        }
    }
}

private fun pixivSearchFilterLabelRes(filter: String): Int = when (filter) {
    PixivSearchFilter.NOVEL -> R.string.pixiv_seg_novel
    PixivSearchFilter.USER -> R.string.pixiv_search_filter_user
    else -> R.string.pixiv_search_filter_illust_manga
}
