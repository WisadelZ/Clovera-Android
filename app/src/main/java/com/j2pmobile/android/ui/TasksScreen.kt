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

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TriStateCheckbox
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.j2pmobile.android.ApiBridge
import com.j2pmobile.android.ApiResult
import com.j2pmobile.android.IllustType
import com.j2pmobile.android.LogBridge
import com.j2pmobile.android.R
import com.j2pmobile.android.TaskItem
import com.j2pmobile.android.TaskStatus
import com.j2pmobile.android.ui.components.UgoiraTextBadge
import kotlinx.coroutines.launch

/**
 * 任务中心：队列里每个任务的状态、页数进度、速度与剩余时间，以及逐条 / 整队的操作。
 *
 * 与桌面版一致：搜索（本子 ID / 名称）、排序（加入顺序 / 本子 ID / 名称 / 进度 + 升降序 +
 * 取消排序）、状态筛选、计数、以及按状态给出的操作按钮。
 *
 * 安卓端把桌面版顶栏上的三个队列级操作（暂停全部 / 继续全部 / 清空已完成）放到了
 * 搜索栏上方的一行图标里 —— 顶栏在外壳层，这里放能省一层耦合。
 */
@Composable
fun TasksScreen(
    queue: QueueState,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var cancelTarget by remember { mutableStateOf<TaskItem?>(null) }
    /** 多选的任务 id（批量暂停 / 继续 / 取消用）。 */
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    /** 批量取消的确认框是否打开（取消会清掉半成品，需要用户确认）。 */
    var batchCancelOpen by remember { mutableStateOf(false) }

    /** 执行一个队列操作，刷新快照并给出提示。 */
    fun control(action: String, taskId: String, statusRes: Int, arg: String?, kind: StatusKind) {
        scope.launch {
            when (val result = ApiBridge.queueControl(action, taskId)) {
                is ApiResult.Ok -> {
                    queue.setStatus(statusRes, kind, arg)
                }

                is ApiResult.Err -> {
                    queue.setStatus(R.string.status_error_hint, StatusKind.ERR, result.message)
                    LogBridge.append("ERR", result.message)
                }
            }
            queue.refresh()
        }
    }

    /**
     * 批量操作选中的任务（暂停 / 继续 / 取消）。
     *
     * 取消会清掉这些任务本轮写下的半成品，因此先弹确认框；暂停 / 继续直接执行。
     */
    fun batchControl(action: String, statusRes: Int, kind: StatusKind) {
        val ids = selected.toList()
        if (ids.isEmpty()) return
        scope.launch {
            when (val result = ApiBridge.queueBatch(action, ids)) {
                is ApiResult.Ok -> {
                    selected = emptySet()
                    queue.setStatus(statusRes, kind, result.value.count.toString())
                }

                is ApiResult.Err -> {
                    queue.setStatus(R.string.status_error_hint, StatusKind.ERR, result.message)
                    LogBridge.append("ERR", result.message)
                }
            }
            queue.refresh()
        }
    }

    /** 取消全部未完成任务（会逐一清掉各自本轮写下的半成品）。 */
    fun cancelAll() {
        scope.launch {
            when (val result = ApiBridge.queueControl("cancel_all")) {
                is ApiResult.Ok -> {
                    val count = result.value.count
                    if (count > 0) {
                        queue.setStatus(
                            R.string.status_tasks_canceled_all,
                            StatusKind.IDLE,
                            count.toString(),
                        )
                    } else {
                        queue.setStatus(R.string.status_tasks_cancel_all_none, StatusKind.IDLE)
                    }
                    selected = emptySet()
                }

                is ApiResult.Err -> {
                    queue.setStatus(R.string.status_error_hint, StatusKind.ERR, result.message)
                    LogBridge.append("ERR", result.message)
                }
            }
            queue.refresh()
        }
    }

    /** 清空已完成：提示里带上真正移除的条数。 */
    fun clearFinished() {
        scope.launch {
            when (val result = ApiBridge.queueControl("clear_finished")) {
                is ApiResult.Ok -> {
                    if (result.value.removed > 0) {
                        queue.setStatus(
                            R.string.status_task_removed_count,
                            StatusKind.IDLE,
                            result.value.removed.toString(),
                        )
                    }
                }

                is ApiResult.Err -> {
                    queue.setStatus(R.string.status_error_hint, StatusKind.ERR, result.message)
                    LogBridge.append("ERR", result.message)
                }
            }
            queue.refresh()
        }
    }

    /** 打开任务产物目录。 */
    fun openFolder(task: TaskItem) {
        scope.launch {
            when (val result = ApiBridge.openPath(task.outputDir)) {
                is ApiResult.Ok -> Unit
                is ApiResult.Err -> queue.setStatus(
                    R.string.status_open_failed, StatusKind.ERR, result.message
                )
            }
        }
    }

    // ---- 合并失败（下载成功、只是合并 PDF 失败）：提示 + 重试 / 跳过 ----
    //
    // 弹窗对「还没处理过」的合并失败任务自动弹一次；关掉后不再打扰（卡片上的按钮仍可随时用）。
    // 选「重试」若又失败，会重新弹出来，因此可以无限次重试；选「跳过」则保留分章产物并完成任务。
    var mergePrompt by remember { mutableStateOf<String?>(null) }
    var mergePromptShown by remember { mutableStateOf<Set<String>>(emptySet()) }

    /** 合并失败的两个专属动作（与 Python 侧 queue_control 的 merge_retry / merge_skip 对应）。 */
    fun mergeAction(task: TaskItem, action: String, statusRes: Int) {
        mergePromptShown = if (action == "merge_retry") {
            mergePromptShown - task.id           // 再失败要能重新提示
        } else {
            mergePromptShown + task.id
        }
        mergePrompt = null
        control(action, task.id, statusRes, task.albumId, StatusKind.OK)
    }

    LaunchedEffect(queue.tasks) {
        if (mergePrompt != null) return@LaunchedEffect
        mergePrompt = queue.tasks.firstOrNull {
            it.status == TaskStatus.MERGE_FAILED && it.id !in mergePromptShown
        }?.id
    }
    val mergePromptTask = mergePrompt?.let { id -> queue.tasks.firstOrNull { it.id == id } }

    // 快照刷新后清掉已不存在的勾选（被移除 / 被清空的任务不该留在多选集合里）
    LaunchedEffect(queue.tasks) {
        val alive = queue.tasks.map { it.id }.toSet()
        selected = selected.intersect(alive)
    }

    Column(modifier = modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
        // ---------------- 队列级操作 ----------------
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val stats = queue.stats
            IconButton(
                onClick = {
                    control(
                        "pause_all", "", R.string.status_queue_paused, null, StatusKind.IDLE
                    )
                },
                enabled = stats.waiting > 0 || stats.running > 0,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_pause),
                    contentDescription = stringResource(R.string.btn_pause_all),
                )
            }
            IconButton(
                onClick = {
                    control(
                        "resume_all", "", R.string.status_queue_resumed, null, StatusKind.OK
                    )
                },
                // 队列处于暂停态时也要能点：否则新加入的任务会永远停在「等待中」
                enabled = stats.paused > 0 || queue.paused,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_play),
                    contentDescription = stringResource(R.string.btn_resume_all),
                )
            }
            IconButton(
                onClick = { cancelAll() },
                enabled = stats.waiting > 0 || stats.running > 0 || stats.paused > 0,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.btn_cancel_all),
                )
            }
            IconButton(
                onClick = { clearFinished() },
                enabled = stats.done > 0 || stats.canceled > 0,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_clear_all),
                    contentDescription = stringResource(R.string.btn_clear_done),
                )
            }
        }

        // ---------------- 多选 + 批量操作 ----------------
        // 全选框在最左（与资源管理器的三态框同款：未选 / 部分 / 全选），
        // 右侧三个按钮对选中的任务统一暂停 / 继续 / 取消。
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TriStateCheckbox(
                state = when {
                    selected.isEmpty() || queue.tasks.isEmpty() -> ToggleableState.Off
                    queue.tasks.all { it.id in selected } -> ToggleableState.On
                    else -> ToggleableState.Indeterminate
                },
                onClick = {
                    selected = if (selected.isEmpty()) {
                        queue.tasks.map { it.id }.toSet()
                    } else {
                        emptySet()
                    }
                },
                modifier = Modifier.size(36.dp),
            )
            Text(
                text = stringResource(R.string.task_select_all),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.weight(1f))
            TextButton(
                onClick = { batchControl("pause", R.string.status_tasks_paused, StatusKind.IDLE) },
                enabled = selected.isNotEmpty(),
            ) {
                Text(stringResource(R.string.btn_pause), maxLines = 1)
            }
            TextButton(
                onClick = { batchControl("resume", R.string.status_tasks_resumed, StatusKind.OK) },
                enabled = selected.isNotEmpty(),
            ) {
                Text(stringResource(R.string.btn_resume), maxLines = 1)
            }
            TextButton(
                onClick = { batchCancelOpen = true },
                enabled = selected.isNotEmpty(),
            ) {
                Text(stringResource(R.string.btn_cancel_task), maxLines = 1)
            }
        }

        // ---------------- 搜索栏 ----------------
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextField(
                value = queue.keywordInput,
                onValueChange = { queue.keywordInput = it },
                modifier = Modifier
                    .weight(1f)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp)),
                singleLine = true,
                placeholder = {
                    Text(
                        text = stringResource(R.string.task_search_hint),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = {
                    queue.keyword = queue.keywordInput.trim()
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
                queue.keywordInput = ""
                queue.keyword = ""
            }) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.btn_clear),
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(onClick = { queue.keyword = queue.keywordInput.trim() }) {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = stringResource(R.string.btn_search),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // ---------------- 来源筛选（全部 / 禁漫 / Pixiv） ----------------
        TaskSourceChips(queue)

        // ---------------- 排序 / 筛选 / 计数 ----------------
        TaskToolbar(queue)

        HorizontalDivider()

        // ---------------- 任务列表 ----------------
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (queue.tasks.isEmpty()) {
                Text(
                    // 区分「队列本来就是空的」与「只是没匹配上筛选条件」
                    text = if (queue.keyword.isNotEmpty() ||
                        queue.statusFilter != TaskStatus.FILTER_ALL ||
                        queue.sourceFilter != "all"
                    ) {
                        stringResource(R.string.tasks_no_match)
                    } else {
                        stringResource(R.string.tasks_empty)
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(12.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(queue.tasks, key = { it.id }) { task ->
                        TaskCard(
                            task = task,
                            checked = task.id in selected,
                            onToggle = {
                                selected = if (task.id in selected) selected - task.id
                                else selected + task.id
                            },
                            onPause = {
                                control(
                                    "pause", task.id, R.string.status_task_paused,
                                    task.albumId, StatusKind.IDLE,
                                )
                            },
                            onResume = {
                                control(
                                    "resume", task.id, R.string.status_task_resumed,
                                    task.albumId, StatusKind.OK,
                                )
                            },
                            onRetry = {
                                control(
                                    "retry", task.id, R.string.status_task_retried,
                                    task.albumId, StatusKind.OK,
                                )
                            },
                            onRemove = {
                                control(
                                    "remove", task.id, R.string.status_task_removed,
                                    task.albumId, StatusKind.IDLE,
                                )
                            },
                            onCancel = {
                                // 还没开始下就没有东西可清，不必确认
                                if (task.status == TaskStatus.WAITING) {
                                    control(
                                        "cancel", task.id, R.string.status_task_canceled,
                                        task.albumId, StatusKind.IDLE,
                                    )
                                } else {
                                    cancelTarget = task
                                }
                            },
                            onOpenFolder = { openFolder(task) },
                            onMergeRetry = { mergeAction(task, "merge_retry", R.string.status_merge_retried) },
                            onMergeSkip = { mergeAction(task, "merge_skip", R.string.status_merge_skipped) },
                        )
                    }
                }
            }
        }

        StatusLine(queue.statusRes, queue.statusArg, queue.statusKind)
    }

    // 取消确认：会清掉本轮已下载的图片与 PDF
    cancelTarget?.let { task ->
        AlertDialog(
            onDismissRequest = { cancelTarget = null },
            title = { Text(stringResource(R.string.task_confirm_cancel_title)) },
            text = { Text(stringResource(R.string.task_confirm_cancel_body, task.albumId)) },
            confirmButton = {
                TextButton(onClick = {
                    cancelTarget = null
                    control(
                        "cancel", task.id, R.string.status_task_canceled,
                        task.albumId, StatusKind.IDLE,
                    )
                }) {
                    Text(stringResource(R.string.btn_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { cancelTarget = null }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }

    // 批量取消确认：选中的每一条都会清掉半成品
    if (batchCancelOpen) {
        AlertDialog(
            onDismissRequest = { batchCancelOpen = false },
            title = { Text(stringResource(R.string.task_confirm_cancel_title)) },
            text = {
                Text(stringResource(R.string.task_confirm_cancel_body, selected.size.toString()))
            },
            confirmButton = {
                TextButton(onClick = {
                    batchCancelOpen = false
                    batchControl(
                        "cancel", R.string.status_tasks_canceled, StatusKind.IDLE
                    )
                }) {
                    Text(stringResource(R.string.btn_confirm))
                }
            },
            dismissButton = {
                TextButton(onClick = { batchCancelOpen = false }) {
                    Text(stringResource(R.string.btn_cancel))
                }
            },
        )
    }

    // ---------------- 合并失败提示：重试（只重跑合并）/ 跳过（保留分章产物） ----------------
    mergePromptTask?.let { task ->
        AlertDialog(
            onDismissRequest = {
                mergePromptShown = mergePromptShown + task.id
                mergePrompt = null
            },
            modifier = Modifier.widthIn(max = 360.dp),
            title = { Text(stringResource(R.string.task_merge_failed_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = if (task.chapter.isEmpty()) {
                            task.name.ifEmpty { task.albumId }
                        } else {
                            "%s · %s".format(task.name.ifEmpty { task.albumId }, task.chapter)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        text = task.error.ifEmpty {
                            stringResource(R.string.task_merge_failed_detail, "")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(R.string.task_merge_failed_hint),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Row(
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    TextButton(
                        onClick = {
                            mergeAction(task, "merge_retry", R.string.status_merge_retried)
                        },
                    ) {
                        Text(stringResource(R.string.btn_merge_retry))
                    }
                    Spacer(Modifier.width(4.dp))
                    TextButton(
                        onClick = {
                            mergeAction(task, "merge_skip", R.string.status_merge_skipped)
                        },
                    ) {
                        Text(stringResource(R.string.btn_merge_skip))
                    }
                }
            },
        )
    }
}

/** 排序菜单 + 升降序 + 取消排序 + 状态筛选 + 计数。 */
@Composable
private fun TaskToolbar(queue: QueueState) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        var sortExpanded by remember { mutableStateOf(false) }
        Box {
            ToolBox(onClick = { sortExpanded = true }) {
                Text(
                    text = stringResource(taskSortLabelRes(queue.sortKey)),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_drop_down),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(expanded = sortExpanded, onDismissRequest = { sortExpanded = false }) {
                TaskStatus.sortKeys.forEach { key ->
                    DropdownMenuItem(
                        text = { Text(stringResource(taskSortLabelRes(key))) },
                        trailingIcon = {
                            if (key == queue.sortKey) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        },
                        onClick = {
                            sortExpanded = false
                            if (key != queue.sortKey) {
                                queue.sortKey = key
                                queue.sortDesc = TaskStatus.sortDescDefault[key] ?: false
                            }
                        },
                    )
                }
            }
        }
        IconButton(
            onClick = { queue.sortDesc = !queue.sortDesc },
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                painter = painterResource(
                    if (queue.sortDesc) R.drawable.ic_arrow_downward else R.drawable.ic_arrow_upward
                ),
                contentDescription = stringResource(
                    if (queue.sortDesc) R.string.btn_order_to_asc else R.string.btn_order_to_desc
                ),
                modifier = Modifier.size(18.dp),
            )
        }
        IconButton(
            onClick = {
                queue.sortKey = "added"
                queue.sortDesc = false
            },
            enabled = !queue.isDefaultSort(),
            modifier = Modifier.size(36.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_restart),
                contentDescription = stringResource(R.string.btn_sort_reset),
                modifier = Modifier.size(18.dp),
            )
        }

        var filterExpanded by remember { mutableStateOf(false) }
        Box {
            ToolBox(onClick = { filterExpanded = true }) {
                Text(
                    text = filterLabelText(queue.statusFilter),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
                Icon(
                    painter = painterResource(R.drawable.ic_arrow_drop_down),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            }
            DropdownMenu(expanded = filterExpanded, onDismissRequest = { filterExpanded = false }) {
                (listOf(TaskStatus.FILTER_ALL) + TaskStatus.filterable).forEach { key ->
                    DropdownMenuItem(
                        text = { Text(filterLabelText(key)) },
                        trailingIcon = {
                            if (key == queue.statusFilter) {
                                Icon(
                                    painter = painterResource(R.drawable.ic_check),
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        },
                        onClick = {
                            filterExpanded = false
                            queue.statusFilter = key
                        },
                    )
                }
            }
        }

        Spacer(Modifier.weight(1f))
        Text(
            text = if (queue.keyword.isNotEmpty() || queue.statusFilter != TaskStatus.FILTER_ALL) {
                stringResource(R.string.tasks_count_filtered, queue.shown, queue.total)
            } else {
                stringResource(R.string.tasks_count, queue.total)
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** 来源筛选胶囊：全部 / 禁漫 / Pixiv（默认全部）。 */
@Composable
private fun TaskSourceChips(queue: QueueState) {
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
            val active = queue.sourceFilter == value
            Surface(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .clickable {
                        if (queue.sourceFilter != value) {
                            queue.sourceFilter = value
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

/** 任务卡上的来源角标（JM / Pixiv）。 */
@Composable
private fun TaskSourceBadge(source: String) {
    val isPixiv = source.equals("pixiv", ignoreCase = true)
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = if (isPixiv) MaterialTheme.colorScheme.secondaryContainer
        else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        tonalElevation = 0.dp,
    ) {
        Text(
            text = stringResource(if (isPixiv) R.string.source_name_pixiv else R.string.source_name_jm),
            style = MaterialTheme.typography.labelSmall,
            color = if (isPixiv) MaterialTheme.colorScheme.onSecondaryContainer
            else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
            maxLines = 1,
        )
    }
}

/** 工具控件统一的小方框（描边 + 圆角，与探索页一致）。 */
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

/** 一张任务卡片：勾选框 + 序号 + 名称 + 状态、进度条、详情行与操作按钮。 */
@Composable
private fun TaskCard(
    task: TaskItem,
    checked: Boolean,
    onToggle: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onRetry: () -> Unit,
    onRemove: () -> Unit,
    onCancel: () -> Unit,
    onOpenFolder: () -> Unit,
    onMergeRetry: () -> Unit,
    onMergeSkip: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // 勾选框：用于批量暂停 / 继续 / 取消（页面上方有全选框）
            Checkbox(checked = checked, onCheckedChange = { onToggle() })
            Text(
                text = "#%04d".format(task.seq),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(6.dp))
            TaskSourceBadge(task.source)
            Spacer(Modifier.width(6.dp))
            Text(
                // 单章任务在名称后面补上章节，一眼能分出是同一本子的哪一章
                text = if (task.chapter.isEmpty()) {
                    task.name.ifEmpty { task.albumId }
                } else {
                    "%s · %s".format(task.name.ifEmpty { task.albumId }, task.chapter)
                },
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (task.illustType == IllustType.UGOIRA) {
                Spacer(Modifier.width(6.dp))
                UgoiraTextBadge()
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = stringResource(statusLabelRes(task.status)),
                style = MaterialTheme.typography.labelSmall,
                color = statusLabelColor(task.status),
                maxLines = 1,
            )
        }

        TaskProgressBar(task)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = detailText(task),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Spacer(Modifier.width(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                when (task.status) {
                    TaskStatus.WAITING -> {}
                    TaskStatus.RUNNING -> IconAction(
                        R.drawable.ic_pause, R.string.btn_pause, onPause
                    )

                    TaskStatus.PAUSED -> IconAction(
                        R.drawable.ic_play, R.string.btn_resume, onResume
                    )

                    TaskStatus.FAILED, TaskStatus.CANCELED -> {
                        IconAction(R.drawable.ic_refresh, R.string.btn_retry, onRetry)
                        IconAction(R.drawable.ic_delete, R.string.btn_remove, onRemove)
                    }

                    TaskStatus.MERGE_FAILED -> {
                        // 下载成功、只是合并失败：只重跑合并，或放弃合并保留分章产物
                        IconAction(R.drawable.ic_refresh, R.string.btn_merge_retry, onMergeRetry)
                        IconAction(R.drawable.ic_check, R.string.btn_merge_skip, onMergeSkip)
                        IconAction(R.drawable.ic_delete, R.string.btn_remove, onRemove)
                    }

                    else -> {
                        IconAction(R.drawable.ic_folder, R.string.btn_open_folder, onOpenFolder)
                        IconAction(R.drawable.ic_delete, R.string.btn_remove, onRemove)
                    }
                }
                when (task.status) {
                    TaskStatus.WAITING, TaskStatus.RUNNING, TaskStatus.PAUSED ->
                        IconAction(R.drawable.ic_close, R.string.btn_cancel_task, onCancel)

                    else -> {}
                }
            }
        }
    }
}

@Composable
private fun IconAction(iconRes: Int, labelRes: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(32.dp)) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = stringResource(labelRes),
            modifier = Modifier.size(18.dp),
        )
    }
}

/**
 * 进度条（自绘，避免不同 Material3 版本里 `LinearProgressIndicator` 参数签名不一致）。
 *
 * 取值规则与桌面版一致：只有「下载中且总页数未知」用半透明的整体填充表示在跑，
 * 其余静止状态一律 0；`progress` 为 null 且非下载中时视为 0。
 */
@Composable
private fun TaskProgressBar(task: TaskItem) {
    val unknown = task.status == TaskStatus.RUNNING && task.pagesTotal == 0
    val fraction = when {
        unknown -> 1f
        task.progress != null -> task.progress.coerceIn(0f, 1f)
        task.status == TaskStatus.DONE -> 1f
        else -> 0f
    }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .fillMaxHeight()
                .background(
                    if (unknown) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                )
        )
    }
}

/** 详情行：进度 / 速度 / 剩余时间，或失败原因（与桌面版 `_detail_text` 一致）。 */
@Composable
private fun detailText(task: TaskItem): String {
    if (task.status == TaskStatus.FAILED) {
        return task.error.ifEmpty { stringResource(R.string.status_error_hint, "") }
    }
    if (task.status == TaskStatus.MERGE_FAILED) {
        return stringResource(R.string.task_merge_failed_detail, task.error)
    }
    val parts = mutableListOf<String>()
    when (task.status) {
        TaskStatus.WAITING -> {
            parts.add(stringResource(R.string.task_status_waiting))
            if (task.pagesTotal > 0) {
                parts.add(stringResource(R.string.task_pages_total, task.pagesTotal))
            }
        }

        TaskStatus.RUNNING -> {
            parts.add(pagesText(task))
            if (task.byteRate > 0) {
                parts.add(stringResource(R.string.task_speed, formatSize(task.byteRate)))
            }
            parts.add(
                if (task.eta != null) {
                    stringResource(R.string.task_eta, formatDuration(task.eta))
                } else {
                    stringResource(R.string.task_eta_unknown)
                }
            )
        }

        else -> {
            parts.add(pagesText(task))
            if (task.status == TaskStatus.DONE && task.pdfCount > 0) {
                parts.add(stringResource(R.string.task_pdf_count, task.pdfCount))
            }
        }
    }
    // 刚暂停 / 取消时上一轮可能还在收尾（已发出的请求没法瞬间掐断），如实说明
    if (task.inflight &&
        (task.status == TaskStatus.PAUSED || task.status == TaskStatus.WAITING)
    ) {
        parts.add(stringResource(R.string.task_wrap_up))
    }
    return parts.joinToString(" · ")
}

@Composable
private fun pagesText(task: TaskItem): String {
    if (task.pagesTotal <= 0) {
        // 总页数还没拿到时，至少给一个「已下载 X MB」的实感（不再只有干等）
        return if (task.bytesDone > 0) {
            stringResource(R.string.task_bytes_done, formatSize(task.bytesDone.toDouble()))
        } else {
            stringResource(R.string.task_pages_unknown)
        }
    }
    return stringResource(
        R.string.task_pages_progress,
        minOf(task.pagesDone, task.pagesTotal),
        task.pagesTotal,
    )
}

@Composable
private fun statusLabelColor(status: String): Color = when (status) {
    TaskStatus.RUNNING, TaskStatus.DONE -> Color(0xFF27AE60)
    TaskStatus.FAILED -> MaterialTheme.colorScheme.error
    TaskStatus.MERGE_FAILED -> Color(0xFFE08A00)
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private fun statusLabelRes(status: String): Int = when (status) {
    TaskStatus.RUNNING -> R.string.task_status_running
    TaskStatus.PAUSED -> R.string.task_status_paused
    TaskStatus.DONE -> R.string.task_status_done
    TaskStatus.FAILED -> R.string.task_status_failed
    TaskStatus.MERGE_FAILED -> R.string.task_status_merge_failed
    TaskStatus.CANCELED -> R.string.task_status_canceled
    else -> R.string.task_status_waiting
}

private fun taskSortLabelRes(key: String): Int = when (key) {
    "id" -> R.string.task_sort_id
    "name" -> R.string.task_sort_name
    "progress" -> R.string.task_sort_progress
    else -> R.string.task_sort_added
}

@Composable
private fun filterLabelText(key: String): String =
    if (key == TaskStatus.FILTER_ALL) {
        stringResource(R.string.task_filter_all)
    } else {
        stringResource(statusLabelRes(key))
    }