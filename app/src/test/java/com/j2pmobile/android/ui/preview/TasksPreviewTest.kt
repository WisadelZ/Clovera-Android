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
package com.j2pmobile.android.ui.preview

import android.app.Application
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.IllustType
import com.j2pmobile.android.QueueStats
import com.j2pmobile.android.TaskItem
import com.j2pmobile.android.TaskStatus
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.QueueState
import com.j2pmobile.android.ui.TasksScreen
import com.j2pmobile.android.ui.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 任务中心渲染预览（Task 4.7.2）：静态假任务，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class TasksPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1100dp-xxxhdpi")
    fun tasks_all_sources_light() {
        val queue = baseQueue(sourceFilter = "all")
        render { TasksScreen(queue = queue) }
        composeRule.onRoot().captureRoboImage("preview_tasks_all.png")
    }

    @Test
    @Config(qualifiers = "zh-rCN-w411dp-h1100dp-xxxhdpi")
    fun tasks_pixiv_filter_light() {
        val queue = baseQueue(sourceFilter = "pixiv")
        render { TasksScreen(queue = queue) }
        composeRule.onRoot().captureRoboImage("preview_tasks_pixiv_filter.png")
    }

    private fun render(content: @androidx.compose.runtime.Composable () -> Unit) {
        composeRule.setContent {
            Jm2pdfTheme(mode = ThemeMode.LIGHT) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    content()
                }
            }
        }
    }

    /**
     * 队列状态与 Python `queue_snapshot` 口径一致：`tasks` 为过滤后的可见列表，
     * `stats / total` 始终是整队计数；`sourceFilter = "pixiv"` 时只保留 Pixiv 任务。
     */
    private fun baseQueue(sourceFilter: String): QueueState {
        val all = fakeTasks()
        val visible = if (sourceFilter == "all") all else all.filter { it.source == sourceFilter }
        return QueueState().apply {
            loaded = true
            paused = false
            this.sourceFilter = sourceFilter
            tasks = visible
            stats = QueueStats(waiting = 1, running = 1, paused = 0, done = 1, failed = 1, canceled = 0, total = 4)
            shown = visible.size
            total = all.size
        }
    }

    /** 避开 MERGE_FAILED：该状态会自动弹出合并失败提示窗，预览不需要弹窗遮挡列表。 */
    private fun fakeTasks(): List<TaskItem> = listOf(
        task(
            id = "jm-350234-1",
            seq = 1,
            albumId = "350234",
            name = "示例本子标题一",
            chapter = "第1话",
            mode = "separate",
            status = TaskStatus.RUNNING,
            pagesDone = 18,
            pagesTotal = 42,
            progress = 0.43f,
            byteRate = 1_258_291.2,
            bytesDone = 12_582_912L,
            eta = 95.0,
            inflight = true,
            outputDir = "/storage/emulated/0/Android/data/com.j2pmobile.android/files/download/350234",
            source = "jm",
        ),
        task(
            id = "pixiv-153634872",
            seq = 2,
            albumId = "153634872",
            name = "示例插画标题一",
            mode = "merge",
            status = TaskStatus.WAITING,
            pagesDone = 0,
            pagesTotal = 5,
            progress = 0f,
            source = "pixiv",
            illustType = IllustType.MULTI,
        ),
        task(
            id = "pixiv-153634873",
            seq = 3,
            albumId = "153634873",
            name = "示例动图标题二",
            mode = "merge",
            status = TaskStatus.DONE,
            pagesDone = 12,
            pagesTotal = 12,
            progress = 1f,
            bytesDone = 20_480_000L,
            pdfCount = 1,
            outputDir = "/storage/emulated/0/Android/data/com.j2pmobile.android/files/download/153634873",
            source = "pixiv",
            illustType = IllustType.UGOIRA,
        ),
        task(
            id = "jm-422251-2",
            seq = 4,
            albumId = "422251",
            name = "示例本子标题二",
            chapter = "第2话",
            mode = "separate",
            status = TaskStatus.FAILED,
            pagesDone = 3,
            pagesTotal = 20,
            progress = 0.15f,
            error = "网络异常：连接超时",
            source = "jm",
        ),
    )

    private fun task(
        id: String,
        seq: Int,
        albumId: String,
        name: String,
        chapter: String = "",
        mode: String,
        status: String,
        pagesDone: Int,
        pagesTotal: Int,
        progress: Float?,
        byteRate: Double = 0.0,
        bytesDone: Long = 0L,
        eta: Double? = null,
        error: String = "",
        pdfCount: Int = 0,
        inflight: Boolean = false,
        outputDir: String = "",
        source: String = "jm",
        illustType: Int? = null,
    ) = TaskItem(
        id = id,
        seq = seq,
        albumId = albumId,
        name = name,
        chapter = chapter,
        mode = mode,
        status = status,
        pagesDone = pagesDone,
        pagesTotal = pagesTotal,
        progress = progress,
        byteRate = byteRate,
        bytesDone = bytesDone,
        eta = eta,
        error = error,
        pdfCount = pdfCount,
        inflight = inflight,
        outputDir = outputDir,
        source = source,
        illustType = illustType,
    )
}
