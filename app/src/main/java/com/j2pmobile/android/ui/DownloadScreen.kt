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

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.AlbumSearchData
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.DownloadJob
import com.j2pmobile.android.DownloadMode
import com.j2pmobile.android.IllustType
import com.j2pmobile.android.LogBridge
import com.j2pmobile.android.MediaKind
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.components.CoverImage
import com.j2pmobile.android.ui.components.UgoiraTextBadge
import kotlinx.coroutines.launch
import org.json.JSONObject

/** 本子 ID 的分隔规则（与桌面 / Python `utils.helpers.parse_ids` 一致）。 */
private val ID_SEPARATOR = Regex("[\\s,;，；、]+")

/** 把输入框里的 ID 文本切成去重后的列表（保持输入顺序）。 */
fun parseIds(text: String): List<String> =
    text.split(ID_SEPARATOR).filter { it.isNotEmpty() }.distinct()

/** 输入片段是否明确指向 Pixiv（`pixiv:` 前缀或 Pixiv 链接）。 */
private fun looksLikePixivRef(token: String): Boolean {
    val value = token.trim()
    if (value.isEmpty()) return false
    return value.startsWith("pixiv:", ignoreCase = true) ||
        value.contains("pixiv.net", ignoreCase = true)
}

/**
 * 下载页的可变状态（由 [AppShell] 持有）。
 *
 * 表单值（ID、下载选项、邮件推送）与状态提示都放在这里，切到任务页再回来不会丢。
 */
class DownloadState {

    var loaded by mutableStateOf(false)

    /** 当前展示的下载模块：`jm` / `pixiv`（任务 4.7.1：两个来源模块各自保存输入与搜索结果，设置共用）。 */
    var activeSource by mutableStateOf("jm")

    // 两个来源模块各自的 ID 输入、搜索输入、搜索结果与搜索中标记
    var jmIdsText by mutableStateOf("")
    var pixivIdsText by mutableStateOf("")
    var jmSearchId by mutableStateOf("")
    var pixivSearchId by mutableStateOf("")
    var jmResult by mutableStateOf<AlbumSearchData?>(null)
    var pixivResult by mutableStateOf<AlbumSearchData?>(null)
    var jmSearching by mutableStateOf(false)
    var pixivSearching by mutableStateOf(false)

    fun idsFor(source: String): String = if (source == "pixiv") pixivIdsText else jmIdsText
    fun setIdsFor(source: String, value: String) {
        if (source == "pixiv") pixivIdsText = value else jmIdsText = value
    }

    fun searchIdFor(source: String): String = if (source == "pixiv") pixivSearchId else jmSearchId
    fun setSearchIdFor(source: String, value: String) {
        if (source == "pixiv") pixivSearchId = value else jmSearchId = value
    }

    fun resultFor(source: String): AlbumSearchData? = if (source == "pixiv") pixivResult else jmResult
    fun setResultFor(source: String, value: AlbumSearchData?) {
        if (source == "pixiv") pixivResult = value else jmResult = value
    }

    fun searchingFor(source: String): Boolean = if (source == "pixiv") pixivSearching else jmSearching
    fun setSearchingFor(source: String, value: Boolean) {
        if (source == "pixiv") pixivSearching = value else jmSearching = value
    }

    /** 当前模块的待入队 ID 文本（界面双向绑定用）。 */
    var idsText: String
        get() = idsFor(activeSource)
        set(value) = setIdsFor(activeSource, value)

    var downloadDir by mutableStateOf("")

    /** 当前模块的搜索框 / 搜索状态 / 结果。 */
    var searchId: String
        get() = searchIdFor(activeSource)
        set(value) = setSearchIdFor(activeSource, value)
    val searching: Boolean get() = searchingFor(activeSource)
    val result: AlbumSearchData? get() = resultFor(activeSource)

    // ---- 下载选项 / 邮件推送（落地到 conf.yml）
    var toPdf by mutableStateOf(true)

    /** 「不保留图片」：生成 PDF 之后把图片文件夹清掉，只留 PDF（与「生成 PDF」绑定）。 */
    var discardImages by mutableStateOf(false)

    /** 「合并所有章节」开关：开启时多章节本子合并成一个 PDF / 一个图片文件夹（与「生成 PDF」互不影响）。 */
    var mergeChapters by mutableStateOf(false)
    var threadImage by mutableStateOf("30")
    var threadPhoto by mutableStateOf("16")
    var taskConcurrency by mutableStateOf("2")

    var mailEnable by mutableStateOf(false)
    var mailServer by mutableStateOf("smtp.qq.com")
    var mailPort by mutableStateOf("465")
    var mailSender by mutableStateOf("")
    var mailPassword by mutableStateOf("")
    var mailReceiver by mutableStateOf("")
    var mailSubject by mutableStateOf("")
    var mailBody by mutableStateOf("")

    var statusRes by mutableStateOf(R.string.status_ready)
    var statusArg by mutableStateOf<String?>(null)
    var statusKind by mutableStateOf(StatusKind.IDLE)

    fun setStatus(res: Int, kind: StatusKind, arg: String? = null) {
        statusRes = res
        statusArg = arg
        statusKind = kind
    }

    /** 从 `load_config` 的结果填充表单（只做一次）。 */
    fun applyConfig(config: JSONObject) {
        val app = config.optJSONObject("app")
        if (app != null) {
            downloadDir = app.optString("download_dir")
            toPdf = app.optBoolean("to_pdf", true)
            // 「不保留图片」与「生成 PDF」绑定：生成 PDF 关掉时它一律视为关闭
            discardImages = toPdf && app.optBoolean("discard_images", false)
            mergeChapters = app.optBoolean("merge_chapters", false)
            threadImage = app.optInt("thread_image", 30).toString()
            threadPhoto = app.optInt("thread_photo", 16).toString()
            taskConcurrency = app.optInt("task_concurrency", 2).toString()
        }
        val mail = config.optJSONObject("mail")
        if (mail != null) {
            mailEnable = mail.optBoolean("enable", false)
            mailServer = mail.optString("server", "smtp.qq.com")
            mailPort = mail.optInt("port", 465).toString()
            mailSender = mail.optString("sender")
            mailPassword = mail.optString("password")
            mailReceiver = mail.optString("receiver")
            mailSubject = mail.optString("subject")
            mailBody = mail.optString("body")
        }
        loaded = true
    }

    /**
     * 下载选项 + 邮件推送的配置补丁。
     *
     * 队列线程在下载时实时从 conf.yml 取配置，所以入队前必须把这份补丁落盘
     * （与桌面版 `enqueue_ids` 里的 `save_conf` 同一目的）。
     */
    fun confPatch(): JSONObject {
        val app = JSONObject()
            .put("download_dir", downloadDir.ifEmpty { "./download" })
            .put("to_pdf", toPdf)
            .put("discard_images", toPdf && discardImages)
            .put("merge_chapters", mergeChapters)
            .put("thread_image", threadImage.toIntOrNull() ?: 30)
            .put("thread_photo", threadPhoto.toIntOrNull() ?: 16)
            .put("task_concurrency", (taskConcurrency.toIntOrNull() ?: 2).coerceIn(1, 4))
        val mail = JSONObject()
            .put("enable", mailEnable)
            .put("server", mailServer.ifEmpty { "smtp.qq.com" })
            .put("port", mailPort.toIntOrNull() ?: 465)
            .put("sender", mailSender)
            .put("password", mailPassword)
            .put("receiver", mailReceiver)
            .put("subject", mailSubject)
            .put("body", mailBody)
        return JSONObject().put("app", app).put("mail", mail)
    }
}

/**
 * 下载页：本子 ID 输入、ID 搜索、下载选项、邮件推送与下载日志。
 *
 * 与桌面版一致的部分：字段语义、折叠分组、状态提示、搜索结果框（含封面与官网链接）。
 * 安卓端的三处适配：
 * - **下载目录只读展示**（固定为应用外部私有目录，不做 SAF 选择）；
 * - **封面由 Kotlin 原生取**（Python 只回传 URL）；
 * - 顶部的「任务中心」入口用一个按钮，而不是桌面版的顶栏图标。
 */
@Composable
fun DownloadScreen(
    state: DownloadState,
    queue: QueueState,
    onOpenTasks: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var showOptions by remember { mutableStateOf(false) }
    var showMail by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (state.loaded) return@LaunchedEffect
        val result = ApiBridge.loadConfig()
        if (!result.optBoolean("ok")) {
            state.setStatus(R.string.status_error_hint, StatusKind.ERR, result.optString("error"))
            return@LaunchedEffect
        }
        result.optJSONObject("config")?.let { state.applyConfig(it) }
    }

    /** 搜索本子 ID（按当前来源模块；Pixiv 前缀/链接仍自动识别为 Pixiv）。 */
    fun doSearch() {
        val src = state.activeSource
        val albumId = state.searchIdFor(src).trim()
        if (albumId.isEmpty()) {
            state.setStatus(R.string.status_search_need_id, StatusKind.ERR)
            return
        }
        state.setSearchingFor(src, true)
        state.setResultFor(src, null)
        state.setStatus(R.string.status_searching, StatusKind.IDLE)
        scope.launch {
            when (val result = ApiBridge.albumSearch(albumId, src)) {
                is ApiResult.Ok -> {
                    state.setSearchingFor(src, false)
                    state.setResultFor(src, result.value)
                    state.setStatus(R.string.status_search_done, StatusKind.OK)
                }

                is ApiResult.Err -> {
                    state.setSearchingFor(src, false)
                    state.setStatus(R.string.status_search_failed, StatusKind.ERR)
                    LogBridge.append("ERR", result.message)
                }
            }
        }
    }

    /** 把搜索结果的本子 ID 追加到对应来源模块的输入框（不混用）。 */
    fun addSearched() {
        val result = state.result
        if (result == null) {
            state.setStatus(R.string.status_add_no_result, StatusKind.ERR)
            return
        }
        val target = if (result.source.equals("pixiv", ignoreCase = true)) "pixiv" else state.activeSource
        val ids = parseIds(state.idsFor(target))
        if (ids.contains(result.id)) {
            state.setStatus(R.string.status_add_exists, StatusKind.IDLE, result.id)
            return
        }
        state.setIdsFor(target, (ids + result.id).joinToString(", "))
        if (target != state.activeSource) {
            state.setStatus(
                R.string.status_add_moved_ok,
                StatusKind.OK,
                if (target == "pixiv") context.getString(R.string.source_name_pixiv)
                else context.getString(R.string.source_name_jm),
            )
        } else {
            state.setStatus(R.string.status_add_ok, StatusKind.OK, result.id)
        }
    }

    /**
     * 单个开关立刻落盘。
     *
     * 这些开关以前只在「加入下载列表」那一刻才写进 conf.yml，用户改完开关却没开始下载、
     * 或换页 / 重启之后就会「恢复成默认值」。这里改成**改一次存一次**（与设置页的
     * 主题 / 语言一致），重启后仍是用户上次的选择。
     */
    fun persistSwitch(appPatch: JSONObject) {
        scope.launch { ApiBridge.updateConfig(JSONObject().put("app", appPatch)) }
    }

    /**
     * 「保存」按钮：把下载选项（含三个并发数）写进 conf.yml，并让并发数**立即生效**。
     *
     * - 三个并发数以前既没保存按钮、也只对新任务生效：这里按下即落盘；
     * - 落盘后调一次 `reconfigure`，队列立刻按新的「同时下载本子数」重新分配调度线程
     *   （调大立刻补线程、调小多出的线程在跑完当前任务后退出），无需重启。
     */
    fun saveOptions() {
        scope.launch {
            val saved = ApiBridge.updateConfig(state.confPatch())
            if (!saved.optBoolean("ok")) {
                state.setStatus(R.string.status_error_hint, StatusKind.ERR, saved.optString("error"))
                return@launch
            }
            ApiBridge.queueControl("reconfigure")
            state.setStatus(R.string.status_options_saved, StatusKind.OK)
        }
    }

    /**
     * 加入下载列表：只提交当前来源模块；混入的其他来源引用（如禁漫模块里的 Pixiv 链接）
     * 自动挪到对应来源模块的输入框，不混在一次提交里。
     */
    fun enqueue() {
        val src = state.activeSource
        val raw = parseIds(state.idsText)
        if (raw.isEmpty()) {
            state.setStatus(R.string.status_need_ids, StatusKind.ERR)
            return
        }
        val own = ArrayList<String>()
        var moved = 0
        raw.forEach { token ->
            val target = if (looksLikePixivRef(token)) "pixiv" else src
            if (target == src) {
                own.add(token)
            } else {
                val existing = parseIds(state.idsFor(target))
                if (!existing.contains(token)) {
                    state.setIdsFor(target, (existing + token).joinToString(", "))
                }
                moved++
            }
        }
        if (moved > 0) {
            state.setIdsFor(src, own.joinToString(", "))
            if (own.isEmpty()) {
                state.setStatus(R.string.status_ids_moved, StatusKind.IDLE, moved.toString())
                return
            }
        }
        if (state.mailEnable && (state.mailSender.isBlank() || state.mailPassword.isBlank())) {
            state.setStatus(R.string.status_mail_incomplete, StatusKind.ERR)
            return
        }
        scope.launch {
            val saved = ApiBridge.updateConfig(state.confPatch())
            if (!saved.optBoolean("ok")) {
                state.setStatus(R.string.status_error_hint, StatusKind.ERR, saved.optString("error"))
                return@launch
            }
            // 模式按页面上的「合并所有章节」开关走：开启则整本一条任务，关闭则按章节各一条
            val mode = if (state.mergeChapters) DownloadMode.MERGE else DownloadMode.SEPARATE
            val jobs = own.map { DownloadJob(albumId = it, mode = mode, source = src) }
            when (val result = ApiBridge.queueEnqueue(jobs)) {
                is ApiResult.Ok -> {
                    val added = result.value.added
                    if (added.isNotEmpty()) {
                        state.setIdsFor(src, "")
                        state.setStatus(R.string.status_task_enqueued, StatusKind.OK, added.size.toString())
                    } else {
                        state.setStatus(
                            R.string.status_task_duplicated,
                            StatusKind.ERR,
                            result.value.duplicated.distinct().joinToString(", "),
                        )
                    }
                    queue.refresh()
                }

                is ApiResult.Err -> {
                    state.setStatus(R.string.status_error_hint, StatusKind.ERR, result.message)
                    LogBridge.append("ERR", result.message)
                }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // ---------------- 任务中心入口 ----------------
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onOpenTasks) {
                Icon(
                    painter = painterResource(R.drawable.ic_list),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.btn_tasks))
            }
        }

        // ---------------- 来源模块（禁漫 / Pixiv）：各自保留输入与搜索结果，设置共用 ----------------
        DownloadSourceSegment(
            selected = state.activeSource,
            onSelect = { state.activeSource = it },
        )

        // ---------------- 本子 ID ----------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.idsText,
                onValueChange = { state.idsText = it },
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.label_ids)) },
                placeholder = { Text(stringResource(R.string.hint_ids)) },
                maxLines = 3,
            )
            TextButton(
                onClick = { state.idsText = "" },
                enabled = state.idsText.isNotEmpty(),
            ) {
                Text(stringResource(R.string.btn_clear))
            }
        }

        // ---------------- 下载目录（只读） ----------------
        Column {
            Text(
                text = stringResource(R.string.label_download_dir),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = state.downloadDir,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
            )
        }

        HorizontalDivider()

        // ---------------- 搜索 ID ----------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = state.searchId,
                onValueChange = { state.searchId = it },
                modifier = Modifier.weight(1f),
                label = { Text(stringResource(R.string.label_search_id)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = KeyboardType.Number,
                    imeAction = ImeAction.Search,
                ),
                keyboardActions = KeyboardActions(onSearch = { doSearch() }),
            )
            TextButton(onClick = { doSearch() }, enabled = !state.searching) {
                Text(stringResource(R.string.btn_search))
            }
        }

        // 搜索结果框：文字 + 封面缩略图（3:4），并标注来源 / 类型 / 页数
        val result = state.result
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(126.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(6.dp))
                    .padding(8.dp),
            ) {
                if (result != null) {
                    val sourceLabel = stringResource(
                        if (result.source.equals("pixiv", ignoreCase = true)) R.string.source_name_pixiv
                        else R.string.source_name_jm
                    )
                    val typeLabel = when {
                        result.kind == MediaKind.NOVEL -> stringResource(R.string.download_type_novel)
                        result.illustType == IllustType.UGOIRA || result.isAnimated ->
                            stringResource(R.string.download_type_anime)
                        result.kind == MediaKind.ILLUST -> stringResource(R.string.download_type_illust)
                        else -> stringResource(R.string.download_type_manga)
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(
                                R.string.download_result_meta, sourceLabel, typeLabel, result.pages
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                        )
                        Text(
                            text = if (result.tags.isNotEmpty()) {
                                stringResource(
                                    R.string.search_info_tags,
                                    result.id, result.pages, result.chapters, result.name, result.tags,
                                )
                            } else {
                                stringResource(
                                    R.string.search_info,
                                    result.id, result.pages, result.chapters, result.name,
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (!result.downloadable) {
                            Text(
                                text = stringResource(R.string.download_unsupported),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (result.url.isNotEmpty()) {
                            Text(
                                text = stringResource(R.string.search_link),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.clickable { openUrl(context, result.url) },
                            )
                        }
                    }
                } else {
                    Text(
                        text = if (state.searching) stringResource(R.string.status_searching) else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                modifier = Modifier
                    .width(90.dp)
                    .height(120.dp)
                    .clip(RoundedCornerShape(4.dp)),
            ) {
                CoverImage(
                    url = result?.coverUrl.orEmpty(),
                    modifier = Modifier.fillMaxSize(),
                )
                if (result != null && (result.isAnimated || result.illustType == IllustType.UGOIRA)) {
                    UgoiraTextBadge(
                        modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                    )
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            // 不支持下载的类型（如小说）在结果内拦截，不给「加入」
            TextButton(onClick = { addSearched() }, enabled = result != null && result.downloadable) {
                Text(stringResource(R.string.btn_add))
            }
        }

        // ---------------- 生成 PDF / 不保留图片 / 合并所有章节 / 开始下载 ----------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = state.toPdf,
                onCheckedChange = {
                    state.toPdf = it
                    // 「不保留图片」与它绑定：关掉「生成 PDF」时它必须一起关掉（并置灰）
                    if (!it) state.discardImages = false
                    // 开关改一次就落盘一次，重启后不会「恢复默认值」
                    persistSwitch(
                        JSONObject().put("to_pdf", state.toPdf)
                            .put("discard_images", state.toPdf && state.discardImages)
                    )
                },
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.switch_to_pdf), style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.weight(1f))
            TextButton(onClick = { enqueue() }) {
                Text(stringResource(R.string.btn_start))
            }
        }
        // 「不保留图片」紧贴「生成 PDF」：只有开了「生成 PDF」才能开（否则置灰且强制关闭）
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = state.toPdf && state.discardImages,
                onCheckedChange = {
                    state.discardImages = it
                    persistSwitch(JSONObject().put("discard_images", state.toPdf && it))
                },
                enabled = state.toPdf,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.switch_discard_images),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.toPdf) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // 「合并所有章节」独立于「生成 PDF」：对 PDF 与图片文件夹都生效
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(
                checked = state.mergeChapters,
                onCheckedChange = {
                    state.mergeChapters = it
                    persistSwitch(JSONObject().put("merge_chapters", it))
                },
            )
            Spacer(Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.switch_merge_chapters),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        StatusLine(state.statusRes, state.statusArg, state.statusKind)

        // ---------------- 下载选项（折叠） ----------------
        CollapsibleSection(
            title = stringResource(R.string.tile_download_options),
            expanded = showOptions,
            onToggle = { showOptions = !showOptions },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField(
                        value = state.threadImage,
                        onValueChange = { state.threadImage = it },
                        labelRes = R.string.label_thread_image,
                        modifier = Modifier.weight(1f),
                    )
                    NumberField(
                        value = state.threadPhoto,
                        onValueChange = { state.threadPhoto = it },
                        labelRes = R.string.label_thread_photo,
                        modifier = Modifier.weight(1f),
                    )
                    NumberField(
                        value = state.taskConcurrency,
                        onValueChange = { state.taskConcurrency = it },
                        labelRes = R.string.label_task_concurrency,
                        modifier = Modifier.weight(1f),
                    )
                }
                // 三个并发数按用户要求加「保存」按钮：按下才应用变动，且立即生效
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = { saveOptions() }) {
                        Text(stringResource(R.string.btn_save_options))
                    }
                }
            }
        }

        // ---------------- 邮件推送（折叠） ----------------
        CollapsibleSection(
            title = stringResource(R.string.tile_mail),
            expanded = showMail,
            onToggle = { showMail = !showMail },
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(checked = state.mailEnable, onCheckedChange = { state.mailEnable = it })
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.switch_mail_enable),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextFieldRow(
                        value = state.mailServer,
                        onValueChange = { state.mailServer = it },
                        labelRes = R.string.label_mail_server,
                        modifier = Modifier.weight(2f),
                    )
                    TextFieldRow(
                        value = state.mailPort,
                        onValueChange = { state.mailPort = it },
                        labelRes = R.string.label_mail_port,
                        numeric = true,
                        modifier = Modifier.weight(1f),
                    )
                }
                TextFieldRow(
                    value = state.mailSender,
                    onValueChange = { state.mailSender = it },
                    labelRes = R.string.label_mail_sender,
                )
                TextFieldRow(
                    value = state.mailPassword,
                    onValueChange = { state.mailPassword = it },
                    labelRes = R.string.label_mail_password,
                    password = true,
                )
                TextFieldRow(
                    value = state.mailReceiver,
                    onValueChange = { state.mailReceiver = it },
                    labelRes = R.string.label_mail_receiver,
                )
                TextFieldRow(
                    value = state.mailSubject,
                    onValueChange = { state.mailSubject = it },
                    labelRes = R.string.label_mail_subject,
                )
                TextFieldRow(
                    value = state.mailBody,
                    onValueChange = { state.mailBody = it },
                    labelRes = R.string.label_mail_body,
                )
            }
        }

        // ---------------- 下载日志（折叠，含队列概览） ----------------
        CollapsibleSection(
            title = stringResource(R.string.tile_download_log),
            expanded = showLog,
            onToggle = { showLog = !showLog },
        ) {
            DownloadLogPanel(queue)
        }
    }
}

/**
 * 下载日志面板（队列概览 + 日志文本 + 复制 / 清空）。
 *
 * 单独拆成一个组件是为了**只在展开时才订阅日志**：若在外层读 [`LogBridge.text`]，
 * 每 300ms 一次的合并刷新都会把整张下载页（十几个输入框 + 下面这段最长 400 行的
 * 文本）重组并重新排版一遍，收起日志时也一样、白付这份开销。
 */
@Composable
private fun DownloadLogPanel(queue: QueueState) {
    val context = LocalContext.current
    val logText by LogBridge.text.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        QueueOverview(queue)
        Row {
            TextButton(onClick = { copyText(context, logText) }) {
                Text(stringResource(R.string.shell_btn_copy_log))
            }
            TextButton(onClick = { LogBridge.clear() }) {
                Text(stringResource(R.string.shell_btn_clear_log))
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(200.dp)
                .background(Color(0xFF1E1E1E), RoundedCornerShape(6.dp))
                .padding(6.dp)
        ) {
            // SelectionContainer：长按可选中；「复制全部」是整段复制的保底出口
            SelectionContainer {
                Text(
                    text = logText,
                    color = Color(0xFFB9C6D2),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = FontFamily.Monospace,
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState()),
                )
            }
        }
    }
}

/** 队列概览：各状态计数 + 一条粗略的整体进度（与桌面版下载日志上方的概览一致）。 */
@Composable
private fun QueueOverview(queue: QueueState) {
    val stats = queue.stats
    val busy = stats.waiting > 0 || stats.running > 0
    val text = when {
        busy -> stringResource(
            R.string.tasks_overview, stats.total, stats.waiting, stats.running, stats.failed
        )

        stats.total > 0 -> stringResource(R.string.tasks_overview_idle, stats.total)
        else -> stringResource(R.string.tasks_overview_empty)
    }
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** 下载页来源模块切换：禁漫 / Pixiv（各自独立输入与搜索，设置共用）。 */
@Composable
private fun DownloadSourceSegment(selected: String, onSelect: (String) -> Unit) {
    val tabs = listOf(
        "jm" to stringResource(R.string.download_module_jm),
        "pixiv" to stringResource(R.string.download_module_pixiv),
    )
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
        tonalElevation = 0.dp,
    ) {
        Row(Modifier.padding(3.dp)) {
            tabs.forEach { (value, label) ->
                val active = value == selected
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { onSelect(value) },
                    shape = RoundedCornerShape(9.dp),
                    color = if (active) MaterialTheme.colorScheme.surface else Color.Transparent,
                    tonalElevation = 0.dp,
                ) {
                    Box(
                        modifier = Modifier.padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** 折叠分组：标题 + 展开箭头，内容用 [AnimatedVisibility] 展开（不引实验性组件）。 */
@Composable
private fun CollapsibleSection(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    content: @Composable () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(onClick = onToggle)
                .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(R.drawable.ic_arrow_drop_down),
                contentDescription = null,
                modifier = Modifier.rotate(if (expanded) 180f else 0f),
            )
        }
        AnimatedVisibility(visible = expanded) {
            Box(modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 4.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun TextFieldRow(
    value: String,
    onValueChange: (String) -> Unit,
    labelRes: Int,
    modifier: Modifier = Modifier,
    numeric: Boolean = false,
    password: Boolean = false,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(stringResource(labelRes), maxLines = 1) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(
            keyboardType = if (numeric) KeyboardType.Number else KeyboardType.Text,
        ),
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
    )
}

@Composable
private fun NumberField(
    value: String,
    onValueChange: (String) -> Unit,
    labelRes: Int,
    modifier: Modifier = Modifier,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onValueChange(it.filter(Char::isDigit).take(2)) },
        modifier = modifier,
        label = { Text(stringResource(labelRes), maxLines = 1) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

private fun copyText(context: android.content.Context, text: String) {
    val clipboard =
        context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
    clipboard.setPrimaryClip(android.content.ClipData.newPlainText("jm2pdf log", text))
}

private fun openUrl(context: android.content.Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Throwable) {
        LogBridge.append("ERR", "无法打开链接：$url")
    }
}