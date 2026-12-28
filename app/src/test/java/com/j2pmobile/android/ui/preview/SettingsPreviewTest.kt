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
import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodes
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.R
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.SettingsCategory
import com.j2pmobile.android.ui.SettingsScreen
import com.j2pmobile.android.ui.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 设置页渲染预览：首页 7 类分类卡片、账号与平台二级页、网络代理二级页（H10-2）。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h2200dp-xxxhdpi")
class SettingsPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun settings_export_backup_light() {
        render("preview_settings_export_backup_light.png") {
            SettingsScreen(
                themeMode = ThemeMode.LIGHT,
                onThemeModeChange = {},
                onRecreate = {},
                onClearCache = {},
                isDownloadActive = { false },
                onCheckUpdate = {},
                onLocalDataImported = {},
                sfwEnabled = false,
                onSfwToggle = {},
                autoLoad = false,
            )
        }
    }

    @Test
    fun settings_category_account_platform_light() {
        render("preview_settings_category_account_platform_light.png") {
            SettingsScreen(
                themeMode = ThemeMode.LIGHT,
                onThemeModeChange = {},
                onRecreate = {},
                onClearCache = {},
                isDownloadActive = { false },
                onCheckUpdate = {},
                onLocalDataImported = {},
                sfwEnabled = false,
                onSfwToggle = {},
                category = SettingsCategory.ACCOUNT_PLATFORM,
                autoLoad = false,
            )
        }
    }

    /** 第四轮真机反馈 H10-2：设置分类 7 类，「网络」排在「账号与平台」与「数据与备份」之间。 */
    @Test
    fun settings_categories_have_seven_entries_in_order() {
        assertEquals(
            listOf(
                SettingsCategory.GENERAL,
                SettingsCategory.ACCOUNT_PLATFORM,
                SettingsCategory.NETWORK,
                SettingsCategory.DATA_BACKUP,
                SettingsCategory.STORAGE,
                SettingsCategory.UPDATE,
                SettingsCategory.ABOUT,
            ),
            SettingsCategory.values().toList(),
        )
    }

    /** 第四轮真机反馈 H10-2：设置首页按枚举渲染 7 张分类卡片（含「网络」，不含二级页内容）。 */
    @Test
    fun settings_home_shows_seven_categories() {
        mount { SettingsScreenFixture() }
        listOf(
            R.string.settings_category_general,
            R.string.settings_category_account_platform,
            R.string.settings_category_network,
            R.string.settings_category_data_backup,
            R.string.settings_category_storage,
            R.string.section_update,
            R.string.about_title,
        ).forEach { assertTextRendered(context.getString(it)) }
        val proxyNodes = composeRule.onAllNodesWithText(
            context.getString(R.string.settings_proxy_group),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        assertTrue("设置首页不应渲染二级页的代理分组", proxyNodes.isEmpty())
    }

    /** 第四轮真机反馈 H10-2：「网络」二级页在同一张卡片内完整渲染代理表单，默认值对齐 core/config.py。 */
    @Test
    fun settings_category_network_shows_proxy_form() {
        mount { SettingsScreenFixture(category = SettingsCategory.NETWORK) }
        listOf(
            R.string.settings_proxy_group,
            R.string.settings_proxy_enabled,
            R.string.settings_proxy_protocol,
            R.string.settings_proxy_host,
            R.string.settings_proxy_port,
            R.string.settings_proxy_save,
            R.string.settings_proxy_test,
            R.string.settings_proxy_note,
        ).forEach { assertTextRendered(context.getString(it)) }
        assertTextRendered("HTTP")
        assertTextRendered("SOCKS5")
        // 启用开关（Switch）
        val switches = composeRule.onAllNodes(isToggleable()).fetchSemanticsNodes()
        assertTrue("应渲染代理启用开关", switches.isNotEmpty())
        // 表单默认值：enabled=false、type=http、host=127.0.0.1、port=7890
        assertTextRendered("127.0.0.1")
        assertTextRendered("7890")
    }

    @Composable
    private fun SettingsScreenFixture(category: SettingsCategory? = null) {
        SettingsScreen(
            themeMode = ThemeMode.LIGHT,
            onThemeModeChange = {},
            onRecreate = {},
            onClearCache = {},
            isDownloadActive = { false },
            onCheckUpdate = {},
            onLocalDataImported = {},
            sfwEnabled = false,
            onSfwToggle = {},
            category = category,
            autoLoad = false,
        )
    }

    /** 仅挂载组合（不录 PNG、不联网），供断言类测试使用。 */
    private fun mount(content: @Composable () -> Unit) {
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
        composeRule.waitForIdle()
    }

    private fun render(file: String, content: @Composable () -> Unit) {
        mount(content)
        composeRule.onRoot().captureRoboImage(file)
    }

    /** 断言某段文案至少有一个语义节点渲染出来（不依赖合并树）。 */
    private fun assertTextRendered(text: String) {
        val nodes = composeRule.onAllNodesWithText(text, useUnmergedTree = true)
            .fetchSemanticsNodes()
        assertTrue("未找到文案：$text", nodes.isNotEmpty())
    }
}
