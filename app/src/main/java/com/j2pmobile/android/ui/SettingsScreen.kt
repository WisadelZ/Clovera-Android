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
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.AppLocale
import com.j2pmobile.android.DEFAULT_IMAGE_DISK_CACHE_MB
import com.j2pmobile.android.IMAGE_DISK_CACHE_OPTIONS_MB
import com.j2pmobile.android.LogBridge
import com.j2pmobile.android.NetConfig
import com.j2pmobile.android.PixivExportBackupData
import com.j2pmobile.android.Platform
import com.j2pmobile.android.R
import com.j2pmobile.android.Updater
import com.j2pmobile.android.forceRestart
import com.j2pmobile.android.ui.components.trimImageDiskCache
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File

/** 设置页二级分类（设置首页分类卡片 → 二级分类页）。 */
enum class SettingsCategory(@StringRes val titleRes: Int) {
    GENERAL(R.string.settings_category_general),
    ACCOUNT_PLATFORM(R.string.settings_category_account_platform),
    NETWORK(R.string.settings_category_network),
    DATA_BACKUP(R.string.settings_category_data_backup),
    STORAGE(R.string.settings_category_storage),
    UPDATE(R.string.section_update),
    ABOUT(R.string.about_title),
}

/**
 * 设置页（从账号页右上角的小齿轮进入，无独立按钮）。
 *
 * 信息架构（第二轮反馈第三批；第四轮反馈 H10-2 新增「网络」分类）：
 * - 设置首页为 7 类分类卡片（通用 / 账号与平台 / 网络 / 数据与备份 / 存储 / 软件更新 / 关于）；
 * - 点卡片进入二级分类页，该类条目在同一张卡片内用 `HorizontalDivider` 分隔；
 * - 「账号与平台」内部再按平台分组：禁漫（JM） / Pixiv，SFW 拦截弹窗可直达该分类；
 * - 「网络」放内容请求的 HTTP / SOCKS5 代理设置（保存即时生效，测试连接只测已保存配置）。
 *
 * 安卓端差异：
 * - 配置导入导出走 **SAF**（`CreateDocument` / `OpenDocument`）：拿到的是
 *   `content://` URI，Python 打不开，所以文件读写在 Kotlin 侧、Python 只处理文本；
 * - 开发自检与日志面板是**临时**入口，正式版前移除。
 */
@Composable
fun SettingsScreen(
    themeMode: String,
    onThemeModeChange: (String) -> Unit,
    onRecreate: () -> Unit,
    onClearCache: () -> Unit,
    /**
     * 是否有下载任务在跑（导入配置前要确认）。
     *
     * 传的是**函数**而不是布尔值：在外壳层的组合函数里读队列状态会让整个外壳
     * 跟着队列快照重组，而这里只在点「导入」那一刻问一次。
     */
    isDownloadActive: () -> Boolean,
    /** 点「检查更新」：把当前更新通道交给外壳层的更新中心。 */
    onCheckUpdate: (String) -> Unit,
    /** 导入本地收藏数据成功后调一次：让账号页的 tag 收藏 / 浏览历史预览作废重取。 */
    onLocalDataImported: () -> Unit,
    /** Pixiv 安全模式（SFW）开关状态（由 AppShell 持有并持久化到 providers.pixiv.sfw）。 */
    sfwEnabled: Boolean = false,
    onSfwToggle: ((Boolean) -> Unit)? = null,
    /** 当前打开的二级分类；null 显示设置首页 7 类分类卡片。 */
    category: SettingsCategory? = null,
    onCategoryChange: (SettingsCategory?) -> Unit = {},
    /** 预览用：false 时不联网（跳过配置 / 资源版本的组合期读取）。 */
    autoLoad: Boolean = true,
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var configPath by remember { mutableStateOf("") }
    var downloadDir by remember { mutableStateOf("") }
    var toPdf by remember { mutableStateOf(false) }
    var autoLogin by remember { mutableStateOf(false) }
    var updateChannel by remember { mutableStateOf(Updater.CHANNEL_STABLE) }
    var autoUpdate by remember { mutableStateOf(false) }
    var previewPages by remember { mutableStateOf(true) }
    var imageDiskCacheMb by remember { mutableStateOf(DEFAULT_IMAGE_DISK_CACHE_MB) }

    // 网络代理表单（默认值对齐 core/config.py 的 network.proxy）
    var proxyEnabled by remember { mutableStateOf(false) }
    var proxyType by remember { mutableStateOf(PROXY_TYPE_HTTP) }
    var proxyHost by remember { mutableStateOf(DEFAULT_PROXY_HOST) }
    var proxyPortText by remember { mutableStateOf(DEFAULT_PROXY_PORT.toString()) }
    /** 最近一次加载 / 保存成功的端口：关闭代理且输入框端口不合法时沿用它。 */
    var proxyPort by remember { mutableStateOf(DEFAULT_PROXY_PORT) }

    var statusRes by remember { mutableStateOf(R.string.status_ready) }
    var statusArg by remember { mutableStateOf<String?>(null) }
    var statusKind by remember { mutableStateOf(StatusKind.IDLE) }
    /** 导出时暂存 YAML 文本，等用户选完目标文件再写。 */
    var pendingExport by remember { mutableStateOf<String?>(null) }

    /** 导出本地收藏数据（tag 收藏 + 收藏夹 + 浏览历史）时暂存的 JSON 文本。 */
    var pendingLocalExport by remember { mutableStateOf<String?>(null) }

    /** 导出书签与收藏（Task 3.12：本地书签清单 + 服务端书签/收藏）时暂存的导出结果。 */
    var pendingBackupExport by remember { mutableStateOf<PixivExportBackupData?>(null) }

    /** 「清除补丁」确认框是否打开。 */
    var clearHotfixOpen by remember { mutableStateOf(false) }

    /** 资源版本（运行时读取；无补丁时用三语默认值兜底）。 */
    var resVersion by remember { mutableStateOf("") }

    fun setStatus(res: Int, kind: StatusKind, arg: String? = null) {
        statusRes = res
        statusArg = arg
        statusKind = kind
    }

    /** 把局部配置写回 conf.yml；成功后执行 [after]。 */
    fun persist(patch: JSONObject, after: () -> Unit = {}) {
        scope.launch {
            val result = ApiBridge.updateConfig(patch)
            if (!result.optBoolean("ok")) {
                setStatus(R.string.status_error_hint, StatusKind.ERR, result.optString("error"))
            }
            after()
        }
    }

    LaunchedEffect(Unit) {
        if (!autoLoad) return@LaunchedEffect
        val result = ApiBridge.loadConfig()
        if (!result.optBoolean("ok")) {
            setStatus(R.string.status_error_hint, StatusKind.ERR, result.optString("error"))
            return@LaunchedEffect
        }
        configPath = result.optString("config_path")
        val config = result.optJSONObject("config")
        val app = config?.optJSONObject("app")
        if (app != null) {
            downloadDir = app.optString("download_dir")
            toPdf = app.optBoolean("to_pdf", false)
            autoLogin = app.optBoolean("auto_login", false)
            updateChannel = app.optString("update_channel").ifEmpty { Updater.CHANNEL_STABLE }
            autoUpdate = app.optBoolean("auto_update", false)
            previewPages = app.optBoolean("preview_pages", true)
        }
        val proxy = config?.optJSONObject("network")?.optJSONObject("proxy")
        if (proxy != null) {
            proxyEnabled = proxy.optBoolean("enabled", false)
            proxyType = if (
                proxy.optString("type").trim().lowercase() == PROXY_TYPE_SOCKS5
            ) {
                PROXY_TYPE_SOCKS5
            } else {
                PROXY_TYPE_HTTP
            }
            proxyHost = proxy.optString("host", DEFAULT_PROXY_HOST)
            val loadedPort = when (val rawPort = proxy.opt("port")) {
                is Number -> rawPort.toInt()
                is String -> rawPort.trim().toIntOrNull()
                else -> null
            }
            if (loadedPort != null && loadedPort in 1..65535) {
                proxyPort = loadedPort
                proxyPortText = loadedPort.toString()
            }
        }
        val cachedMb = config
            ?.optJSONObject("providers")
            ?.optJSONObject("pixiv")
            ?.optJSONObject("cache")
            ?.optInt("image_disk_mb", NetConfig.imageDiskCacheMb)
            ?: NetConfig.imageDiskCacheMb
        imageDiskCacheMb = if (cachedMb in IMAGE_DISK_CACHE_OPTIONS_MB) {
            cachedMb
        } else {
            DEFAULT_IMAGE_DISK_CACHE_MB
        }
    }

    // 资源版本：运行时从 Python 读取（无补丁时为基线 1）
    LaunchedEffect(Unit) {
        if (!autoLoad) return@LaunchedEffect
        when (val result = ApiBridge.hotfixResVersion()) {
            is ApiResult.Ok -> resVersion = result.value.toString()
            is ApiResult.Err -> resVersion = ""
        }
    }

    // ---- SAF：导出 / 导入配置文件 ----
    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/yaml")
    ) { uri ->
        val text = pendingExport
        pendingExport = null
        if (uri == null) {
            setStatus(R.string.status_export_canceled, StatusKind.IDLE)
            return@rememberLauncherForActivityResult
        }
        if (text == null || writeText(context, uri, text)) {
            setStatus(R.string.status_exported, StatusKind.OK, uri.lastPathSegment ?: "")
        } else {
            setStatus(R.string.status_export_failed, StatusKind.ERR, uri.toString())
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            setStatus(R.string.status_import_canceled, StatusKind.IDLE)
            return@rememberLauncherForActivityResult
        }
        val text = readText(context, uri)
        if (text == null) {
            setStatus(R.string.status_import_failed, StatusKind.ERR, uri.toString())
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            when (val result = ApiBridge.importConfigText(text)) {
                is ApiResult.Ok -> {
                    setStatus(R.string.status_imported, StatusKind.OK)
                    // 配置可能改了主题 / 语言：重建 Activity 让整个界面按新配置起来
                    onRecreate()
                }

                is ApiResult.Err ->
                    setStatus(R.string.status_import_failed, StatusKind.ERR, result.message)
            }
        }
    }

    // ---- SAF：导出 / 导入本地收藏数据（tag 收藏 + 收藏夹 + 浏览历史，JSON） ----
    val localExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val text = pendingLocalExport
        pendingLocalExport = null
        if (uri == null) {
            setStatus(R.string.status_local_export_canceled, StatusKind.IDLE)
            return@rememberLauncherForActivityResult
        }
        if (text == null || writeText(context, uri, text)) {
            setStatus(R.string.status_local_exported, StatusKind.OK, uri.lastPathSegment ?: "")
        } else {
            setStatus(R.string.status_local_export_failed, StatusKind.ERR, uri.toString())
        }
    }

    // ---- SAF：导出书签与收藏（Task 3.12：本地书签清单 + 登录后服务端书签/收藏全量，JSON） ----
    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        val data = pendingBackupExport
        pendingBackupExport = null
        if (uri == null) {
            setStatus(R.string.status_local_export_canceled, StatusKind.IDLE)
            return@rememberLauncherForActivityResult
        }
        if (data != null && writeText(context, uri, data.json)) {
            val res = if (data.pixivIncluded) {
                R.string.status_backup_exported
            } else {
                R.string.status_backup_exported_local_only
            }
            setStatus(res, StatusKind.OK, uri.lastPathSegment ?: "")
        } else {
            setStatus(R.string.status_backup_export_failed, StatusKind.ERR, uri.toString())
        }
    }

    val localImportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) {
            setStatus(R.string.status_local_import_canceled, StatusKind.IDLE)
            return@rememberLauncherForActivityResult
        }
        val text = readText(context, uri)
        if (text == null) {
            setStatus(R.string.status_local_import_failed, StatusKind.ERR, uri.toString())
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            when (val result = ApiBridge.localDataImportText(text)) {
                is ApiResult.Ok -> {
                    setStatus(R.string.status_local_imported, StatusKind.OK)
                    // 账号页的 tag 收藏 / 浏览历史预览要跟着换新
                    onLocalDataImported()
                }

                is ApiResult.Err ->
                    setStatus(R.string.status_local_import_failed, StatusKind.ERR, result.message)
            }
        }
    }

    // ---- 各设置项的动作（与二级页布局解耦） ----
    val pickTheme: (String) -> Unit = { mode ->
        if (themeMode != mode) {
            onThemeModeChange(mode)
            persist(JSONObject().put("app", JSONObject().put("theme_mode", mode))) {
                setStatus(
                    R.string.status_theme_changed,
                    StatusKind.OK,
                    stringResourceNow(context, themeLabelRes(mode)),
                )
            }
        }
    }

    val pickLanguage: (String) -> Unit = { code ->
        if (AppLocale.language != code) {
            persist(JSONObject().put("app", JSONObject().put("language", code))) {
                AppLocale.language = code
                AppLocale.save(context, code)   // 同步原生缓存，避免下次冷启动回退
                onRecreate()
            }
        }
    }

    val setPreviewPages: (Boolean) -> Unit = { value ->
        previewPages = value
        persist(JSONObject().put("app", JSONObject().put("preview_pages", value))) {
            setStatus(
                if (value) R.string.status_preview_on else R.string.status_preview_off,
                if (value) StatusKind.OK else StatusKind.IDLE,
            )
        }
    }

    val setAutoLogin: (Boolean) -> Unit = { value ->
        autoLogin = value
        persist(JSONObject().put("app", JSONObject().put("auto_login", value))) {
            setStatus(
                if (value) R.string.status_auto_login_on else R.string.status_auto_login_off,
                if (value) StatusKind.OK else StatusKind.IDLE,
            )
        }
    }

    val exportConfig: () -> Unit = {
        scope.launch {
            when (val result = ApiBridge.exportConfigText()) {
                is ApiResult.Ok -> {
                    pendingExport = result.value
                    exportLauncher.launch("conf.yml")
                }

                is ApiResult.Err ->
                    setStatus(R.string.status_export_failed, StatusKind.ERR, result.message)
            }
        }
    }

    val importConfig: () -> Unit = {
        // 任务进行中导入会与界面看到的进度打架，与桌面版一样先挡住
        if (isDownloadActive()) {
            setStatus(R.string.status_busy_restart, StatusKind.ERR)
        } else {
            importLauncher.launch(
                arrayOf("text/*", "application/x-yaml", "application/octet-stream")
            )
        }
    }

    val exportLocal: () -> Unit = {
        scope.launch {
            when (val result = ApiBridge.localDataExportText()) {
                is ApiResult.Ok -> {
                    pendingLocalExport = result.value
                    localExportLauncher.launch("collection.json")
                }

                is ApiResult.Err -> setStatus(
                    R.string.status_local_export_failed,
                    StatusKind.ERR,
                    result.message,
                )
            }
        }
    }

    val importLocal: () -> Unit = {
        // 任务进行中导入会与界面看到的进度打架，与导入配置一样先挡住
        if (isDownloadActive()) {
            setStatus(R.string.status_busy_restart, StatusKind.ERR)
        } else {
            localImportLauncher.launch(
                arrayOf("application/json", "text/*", "application/octet-stream")
            )
        }
    }

    val exportBackup: () -> Unit = {
        scope.launch {
            when (val result = ApiBridge.pixivExportBackup()) {
                is ApiResult.Ok -> {
                    pendingBackupExport = result.value
                    backupExportLauncher.launch("bookmarks_backup.json")
                }

                is ApiResult.Err -> setStatus(
                    R.string.status_backup_export_failed,
                    StatusKind.ERR,
                    result.message,
                )
            }
        }
    }

    val pickCacheMb: (Int) -> Unit = { mb ->
        if (imageDiskCacheMb != mb) {
            imageDiskCacheMb = mb
            val patch = JSONObject().put(
                "providers",
                JSONObject().put(
                    "pixiv",
                    JSONObject().put("cache", JSONObject().put("image_disk_mb", mb)),
                ),
            )
            persist(patch) {
                trimImageDiskCache()
                setStatus(R.string.status_image_disk_cache, StatusKind.OK, mb.toString())
            }
        }
    }

    val clearCache: () -> Unit = {
        onClearCache()
        scope.launch {
            when (val result = ApiBridge.clearCache()) {
                is ApiResult.Ok -> setStatus(R.string.status_cache_cleared, StatusKind.OK)
                is ApiResult.Err -> setStatus(
                    R.string.status_error_hint, StatusKind.ERR, result.message
                )
            }
        }
    }

    val pickChannel: (String) -> Unit = { channel ->
        if (updateChannel != channel) {
            updateChannel = channel
            persist(JSONObject().put("app", JSONObject().put("update_channel", channel))) {
                setStatus(
                    R.string.status_update_channel,
                    StatusKind.OK,
                    stringResourceNow(context, channelLabelRes(channel)),
                )
            }
        }
    }

    val setAutoUpdate: (Boolean) -> Unit = { value ->
        autoUpdate = value
        persist(JSONObject().put("app", JSONObject().put("auto_update", value))) {
            setStatus(
                if (value) R.string.status_auto_update_on else R.string.status_auto_update_off,
                if (value) StatusKind.OK else StatusKind.IDLE,
            )
        }
    }

    // ---- 网络代理（H10-2）：保存写 network.proxy；测试连接只测已保存配置，不保存表单 ----
    val saveProxy: () -> Unit = {
        val host = proxyHost.trim()
        val type = if (proxyType == PROXY_TYPE_SOCKS5) PROXY_TYPE_SOCKS5 else PROXY_TYPE_HTTP
        val enabled = proxyEnabled
        val validPort = proxyPortText.trim().toIntOrNull()?.takeIf { it in 1..65535 }
        val hostValid = host.isNotEmpty() &&
            !host.contains("://") &&
            !host.contains('/') &&
            !host.contains('@') &&
            host.none { it.isWhitespace() }
        if (enabled && !hostValid) {
            setStatus(R.string.settings_proxy_invalid_host, StatusKind.ERR)
        } else if (enabled && validPort == null) {
            setStatus(R.string.settings_proxy_invalid_port, StatusKind.ERR)
        } else {
            // 关闭代理时不校验地址 / 端口：端口能解析就用输入值，否则沿用上次保存值
            val port = validPort ?: proxyPort
            val patch = JSONObject().put(
                "network",
                JSONObject().put(
                    "proxy",
                    JSONObject()
                        .put("enabled", enabled)
                        .put("type", type)
                        .put("host", host)
                        .put("port", port),
                ),
            )
            scope.launch {
                val result = ApiBridge.updateConfig(patch)
                if (!result.optBoolean("ok")) {
                    setStatus(
                        R.string.status_error_hint,
                        StatusKind.ERR,
                        result.optString("error"),
                    )
                    return@launch
                }
                proxyEnabled = enabled
                proxyType = type
                proxyHost = host
                proxyPort = port
                proxyPortText = port.toString()
                setStatus(R.string.status_proxy_saved, StatusKind.OK)
            }
        }
    }

    val testProxy: () -> Unit = {
        scope.launch {
            when (val result = ApiBridge.proxyTest()) {
                is ApiResult.Ok -> {
                    val value = result.value
                    if (value.ok) {
                        setStatus(R.string.status_proxy_test_ok, StatusKind.OK, value.message)
                    } else {
                        setStatus(R.string.status_proxy_test_failed, StatusKind.ERR, value.message)
                    }
                }

                is ApiResult.Err ->
                    setStatus(R.string.status_error_hint, StatusKind.ERR, result.message)
            }
        }
    }

    val openCategory = category
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (openCategory == null) {
            SettingsCategory.values().forEach { item ->
                SettingsCategoryCard(item) { onCategoryChange(item) }
            }
        } else {
            SettingsCard {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    when (openCategory) {
                        SettingsCategory.GENERAL -> {
                            AppearanceSection(themeMode = themeMode, onPickTheme = pickTheme)
                            HorizontalDivider()
                            LanguageSection(onPickLanguage = pickLanguage)
                        }

                        SettingsCategory.ACCOUNT_PLATFORM -> {
                            AccountPlatformSection(
                                autoLogin = autoLogin,
                                onAutoLoginChange = setAutoLogin,
                                previewPages = previewPages,
                                onPreviewChange = setPreviewPages,
                                sfwEnabled = sfwEnabled,
                                onSfwToggle = onSfwToggle,
                            )
                        }

                        SettingsCategory.NETWORK -> {
                            NetworkSection(
                                enabled = proxyEnabled,
                                onEnabledChange = { proxyEnabled = it },
                                protocol = proxyType,
                                onProtocolChange = { proxyType = it },
                                host = proxyHost,
                                onHostChange = { proxyHost = it },
                                port = proxyPortText,
                                onPortChange = { proxyPortText = it },
                                onSave = saveProxy,
                                onTest = testProxy,
                            )
                        }

                        SettingsCategory.DATA_BACKUP -> {
                            DataBackupSection(
                                configPath = configPath,
                                onExportConfig = exportConfig,
                                onImportConfig = importConfig,
                                onExportLocal = exportLocal,
                                onImportLocal = importLocal,
                                onExportBackup = exportBackup,
                            )
                        }

                        SettingsCategory.STORAGE -> {
                            StorageSection(
                                imageDiskCacheMb = imageDiskCacheMb,
                                onPickCacheMb = pickCacheMb,
                                onClearCache = clearCache,
                                onClearHotfix = { clearHotfixOpen = true },
                            )
                        }

                        SettingsCategory.UPDATE -> {
                            UpdateSection(
                                updateChannel = updateChannel,
                                onPickChannel = pickChannel,
                                onCheckUpdate = onCheckUpdate,
                                autoUpdate = autoUpdate,
                                onAutoUpdateChange = setAutoUpdate,
                            )
                        }

                        SettingsCategory.ABOUT -> AboutSection(resVersion = resVersion)
                    }
                }
            }
        }

        StatusLine(statusRes, statusArg, statusKind)
    }

    // 清除补丁：确认后删除 configDir()/hotfix 整个目录并强制重启
    if (clearHotfixOpen) {
        AlertDialog(
            onDismissRequest = { clearHotfixOpen = false },
            title = { Text(stringResource(R.string.clear_hotfix_confirm_title)) },
            text = { Text(stringResource(R.string.clear_hotfix_confirm_body)) },
            confirmButton = {
                TextButton(onClick = {
                    clearHotfixOpen = false
                    File(Platform.configDir(), "hotfix").deleteRecursively()
                    forceRestart()
                }) {
                    Text(stringResource(R.string.btn_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { clearHotfixOpen = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }
}

/** 设置首页的分类卡片：标题 + 右侧箭头（12dp 圆角、surface 底、1dp 边框、触控高度 ≥48dp）。 */
@Composable
private fun SettingsCategoryCard(category: SettingsCategory, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f),
                RoundedCornerShape(12.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = stringResource(category.titleRes),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
        Icon(
            painter = painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}

/** 二级分类页的卡片容器：12dp 圆角、surface 底、1dp outlineVariant 边框、14dp 内边距。 */
@Composable
private fun SettingsCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)),
        tonalElevation = 0.dp,
    ) {
        Column(modifier = Modifier.padding(14.dp), content = content)
    }
}

/** 类内小节标题 + 说明。 */
@Composable
private fun SectionHeader(titleRes: Int, descRes: Int) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            text = stringResource(titleRes),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            text = stringResource(descRes),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AppearanceSection(themeMode: String, onPickTheme: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(R.string.section_appearance, R.string.desc_appearance)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ThemeMode.all.forEach { mode ->
                ChoiceButton(
                    text = stringResource(themeLabelRes(mode)),
                    selected = themeMode == mode,
                    onClick = { onPickTheme(mode) },
                )
            }
        }
    }
}

@Composable
private fun LanguageSection(onPickLanguage: (String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(R.string.section_language, R.string.desc_language)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AppLocale.languages.forEach { code ->
                ChoiceButton(
                    text = AppLocale.nativeName(code),
                    selected = AppLocale.language == code,
                    onClick = { onPickLanguage(code) },
                )
            }
        }
    }
}

/** 账号与平台：内部按平台分组（JM / Pixiv）。 */
@Composable
private fun AccountPlatformSection(
    autoLogin: Boolean,
    onAutoLoginChange: (Boolean) -> Unit,
    previewPages: Boolean,
    onPreviewChange: (Boolean) -> Unit,
    sfwEnabled: Boolean,
    onSfwToggle: ((Boolean) -> Unit)?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.settings_group_jm),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.switch_auto_login),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Switch(checked = autoLogin, onCheckedChange = onAutoLoginChange)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.switch_preview_pages),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Switch(checked = previewPages, onCheckedChange = onPreviewChange)
        }
        Text(
            text = stringResource(R.string.desc_browse),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.desc_account_settings),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()
        Text(
            text = stringResource(R.string.settings_group_pixiv),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.switch_pixiv_sfw),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Switch(
                checked = sfwEnabled,
                onCheckedChange = { value -> onSfwToggle?.invoke(value) },
            )
        }
        Text(
            text = stringResource(R.string.desc_pixiv_sfw),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** 网络代理：内容请求的 HTTP / SOCKS5 代理设置（保存即时生效，测试连接只测已保存配置）。 */
@Composable
private fun NetworkSection(
    enabled: Boolean,
    onEnabledChange: (Boolean) -> Unit,
    protocol: String,
    onProtocolChange: (String) -> Unit,
    host: String,
    onHostChange: (String) -> Unit,
    port: String,
    onPortChange: (String) -> Unit,
    onSave: () -> Unit,
    onTest: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.settings_proxy_group),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.settings_proxy_enabled),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(12.dp))
            Switch(checked = enabled, onCheckedChange = onEnabledChange)
        }
        Text(
            text = stringResource(R.string.settings_proxy_protocol),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceButton(
                text = "HTTP",
                selected = protocol == PROXY_TYPE_HTTP,
                onClick = { onProtocolChange(PROXY_TYPE_HTTP) },
            )
            ChoiceButton(
                text = "SOCKS5",
                selected = protocol == PROXY_TYPE_SOCKS5,
                onClick = { onProtocolChange(PROXY_TYPE_SOCKS5) },
            )
        }
        OutlinedTextField(
            value = host,
            onValueChange = onHostChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.settings_proxy_host)) },
            singleLine = true,
        )
        OutlinedTextField(
            value = port,
            onValueChange = onPortChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.settings_proxy_port)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onSave, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_proxy_save), maxLines = 1)
            }
            OutlinedButton(onClick = onTest, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.settings_proxy_test), maxLines = 1)
            }
        }
        Text(
            text = stringResource(R.string.settings_proxy_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DataBackupSection(
    configPath: String,
    onExportConfig: () -> Unit,
    onImportConfig: () -> Unit,
    onExportLocal: () -> Unit,
    onImportLocal: () -> Unit,
    onExportBackup: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(R.string.section_config, R.string.desc_config)
        MonoText(stringResource(R.string.shell_config_path) + ": " + configPath)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onExportConfig, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.btn_export_conf), maxLines = 1)
            }
            OutlinedButton(onClick = onImportConfig, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.btn_import_conf), maxLines = 1)
            }
        }
        HorizontalDivider()
        SectionHeader(R.string.section_local_data, R.string.desc_local_data)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onExportLocal, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.btn_export_local), maxLines = 1)
            }
            OutlinedButton(onClick = onImportLocal, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.btn_import_local), maxLines = 1)
            }
        }
        HorizontalDivider()
        OutlinedButton(onClick = onExportBackup, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.btn_export_backup), maxLines = 1)
        }
    }
}

@Composable
private fun StorageSection(
    imageDiskCacheMb: Int,
    onPickCacheMb: (Int) -> Unit,
    onClearCache: () -> Unit,
    onClearHotfix: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionHeader(R.string.section_cache, R.string.desc_cache)
        // 图片磁盘缓存上限（2026-12-27 #23 口径：256 / 512 / 1024MB，默认 512MB）
        Text(
            text = stringResource(R.string.label_image_disk_cache),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            text = stringResource(R.string.desc_image_disk_cache),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IMAGE_DISK_CACHE_OPTIONS_MB.forEach { mb ->
                ChoiceButton(
                    text = stringResource(R.string.cache_size_mb, mb),
                    selected = imageDiskCacheMb == mb,
                    onClick = { onPickCacheMb(mb) },
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onClearCache, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.btn_clear_cache), maxLines = 1)
            }
            OutlinedButton(onClick = onClearHotfix, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.btn_clear_hotfix), maxLines = 1)
            }
        }
    }
}

@Composable
private fun UpdateSection(
    updateChannel: String,
    onPickChannel: (String) -> Unit,
    onCheckUpdate: (String) -> Unit,
    autoUpdate: Boolean,
    onAutoUpdateChange: (Boolean) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.desc_update),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.label_update_channel),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(Updater.CHANNEL_STABLE, Updater.CHANNEL_BETA).forEach { channel ->
                ChoiceButton(
                    text = stringResource(channelLabelRes(channel)),
                    selected = updateChannel == channel,
                    onClick = { onPickChannel(channel) },
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { onCheckUpdate(updateChannel) },
                modifier = Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.btn_check_update), maxLines = 1)
            }
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.switch_auto_update), maxLines = 1)
            Spacer(Modifier.width(8.dp))
            Switch(checked = autoUpdate, onCheckedChange = onAutoUpdateChange)
        }
    }
}

@Composable
private fun AboutSection(resVersion: String) {
    val context = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AboutRow(stringResource(R.string.help_version), stringResource(R.string.about_version_value))
        AboutRow(
            label = stringResource(R.string.about_res_version),
            value = resVersion.ifEmpty { stringResource(R.string.about_res_version_value) },
        )
        AboutRow(stringResource(R.string.help_author), stringResource(R.string.about_author_value))
        AboutRow(
            label = stringResource(R.string.help_project),
            value = stringResource(R.string.about_project_value),
            onClick = { openUrl(context, context.getString(R.string.about_project_value)) },
        )
        AboutRow(stringResource(R.string.help_license), stringResource(R.string.about_license_value))

        Text(
            text = stringResource(R.string.help_disclaimer_title),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 4.dp),
        )
        Text(
            text = stringResource(
                R.string.help_disclaimer,
                stringResource(R.string.about_license_value),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = stringResource(R.string.help_issue_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
        OutlinedButton(
            onClick = { openUrl(context, context.getString(R.string.about_issues_value)) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.help_issue_link))
        }
    }
}

@Composable
private fun MonoText(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        fontFamily = FontFamily.Monospace,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

/** 主题 / 语言的单选按钮：选中即实心，未选中为描边（不引入实验性组件）。 */
@Composable
private fun ChoiceButton(text: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick) { Text(text) }
    } else {
        OutlinedButton(onClick = onClick) { Text(text) }
    }
}

@Composable
private fun AboutRow(label: String, value: String, onClick: (() -> Unit)? = null) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.weight(1f))
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = if (onClick != null) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 12.dp),
        )
    }
}

/** 网络代理默认值（对齐 core/config.py 的 network.proxy 与 core/net.py:proxy_target）。 */
private const val PROXY_TYPE_HTTP = "http"
private const val PROXY_TYPE_SOCKS5 = "socks5"
private const val DEFAULT_PROXY_HOST = "127.0.0.1"
private const val DEFAULT_PROXY_PORT = 7890

private fun themeLabelRes(mode: String): Int = when (mode) {
    ThemeMode.LIGHT -> R.string.theme_light
    ThemeMode.DARK -> R.string.theme_dark
    else -> R.string.theme_system
}

/** 更新通道的中文标签：稳定版 / 公测版。 */
private fun channelLabelRes(channel: String): Int = when (channel) {
    Updater.CHANNEL_BETA -> R.string.update_channel_beta
    else -> R.string.update_channel_stable
}

/** 在非组合上下文里取资源文案（状态提示要带上「切换成了什么」）。 */
private fun stringResourceNow(context: Context, resId: Int): String = context.getString(resId)

/** 往 SAF 选定的文件写文本；失败返回 false。 */
private fun writeText(context: Context, uri: Uri, text: String): Boolean = try {
    context.contentResolver.openOutputStream(uri, "wt")?.use {
        it.write(text.toByteArray(Charsets.UTF_8))
    }
    true
} catch (_: Throwable) {
    false
}

/** 读 SAF 选定文件的文本；失败返回 null。 */
private fun readText(context: Context, uri: Uri): String? = try {
    context.contentResolver.openInputStream(uri)?.use {
        it.readBytes().toString(Charsets.UTF_8)
    }
} catch (_: Throwable) {
    null
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: Throwable) {
        LogBridge.append("ERR", "无法打开链接：$url")
    }
}
