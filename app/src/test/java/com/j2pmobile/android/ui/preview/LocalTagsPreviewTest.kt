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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import com.j2pmobile.android.R
import com.j2pmobile.android.TagFolder
import com.j2pmobile.android.TagItem
import com.j2pmobile.android.ui.Jm2pdfTheme
import com.j2pmobile.android.ui.StatusKind
import com.j2pmobile.android.ui.TagFavoriteContent
import com.j2pmobile.android.ui.TagFavoritesSection
import com.j2pmobile.android.ui.ThemeMode
import com.j2pmobile.android.ui.components.TagCollectDialogBody
import com.j2pmobile.android.ui.components.TagSearchChoiceDialog
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Task 2.18 统一标签收藏 / 跨源双选搜索渲染预览：静态假数据，不出网、不依赖 Python。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = "zh-rCN-w411dp-h891dp-xxxhdpi")
class LocalTagsPreviewTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val folders = listOf(
        TagFolder(id = "1", name = "默认收藏夹", isDefault = true),
        TagFolder(id = "f1", name = "插画", isDefault = false),
        TagFolder(id = "f2", name = "小说收藏", isDefault = false),
    )

    private fun mixedItems() = listOf(
        TagItem("オリジナル", "1", "默认收藏夹", "jm", 1_766_300_000L),
        TagItem("女の子", "f1", "插画", "pixiv", 1_766_200_000L),
        TagItem("漫画", "1", "默认收藏夹", "jm", 1_766_100_000L),
        TagItem("風景", "f1", "插画", "pixiv", 1_766_000_000L),
        TagItem("旧数据标签", "1", "", "jm", 0L),
        TagItem("短編集", "f2", "小说收藏", "pixiv", 1_765_900_000L),
    )

    private fun pixivItems() = mixedItems().filter { it.source == "pixiv" }

    @Test
    fun tags_full_page_all_light() {
        render("preview_tags_full_all_light.png") {
            TagFavoriteContent(
                items = mixedItems(),
                folders = folders,
                folderId = "0",
                folderName = "",
                source = "all",
                uiPage = 1,
                totalPages = 2,
                total = 12,
                loading = false,
                hintRes = R.string.tag_favorite_loading,
                hintArg = null,
                hintVisible = false,
                statusRes = R.string.status_tag_loaded,
                statusArg = null,
                statusKind = StatusKind.OK,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun tags_full_page_pixiv_filter_light() {
        render("preview_tags_full_pixiv_light.png") {
            TagFavoriteContent(
                items = pixivItems(),
                folders = folders,
                folderId = "0",
                folderName = "",
                source = "pixiv",
                uiPage = 1,
                totalPages = 1,
                total = 3,
                loading = false,
                hintRes = R.string.tag_favorite_loading,
                hintArg = null,
                hintVisible = false,
                statusRes = R.string.status_tag_loaded,
                statusArg = null,
                statusKind = StatusKind.OK,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }

    @Test
    fun tags_account_preview_light() {
        render("preview_tags_account_preview_light.png") {
            Column(
                modifier = Modifier.fillMaxSize().padding(12.dp),
            ) {
                TagFavoritesSection(
                    expanded = true,
                    onToggleExpanded = {},
                    items = mixedItems().take(6),
                    error = null,
                    onOpenTagFavorites = {},
                    onOpenJmTagSearch = {},
                    onOpenPixivTagSearch = {},
                )
            }
        }
    }

    @Test
    fun tags_search_choice_dialog_light() {
        composeRule.setContent {
            Jm2pdfTheme(mode = ThemeMode.LIGHT) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    TagSearchChoiceDialog(
                        tagName = "オリジナル",
                        onDismiss = {},
                        onSearchJm = {},
                        onSearchPixiv = {},
                    )
                }
            }
        }
        composeRule.onNode(isDialog()).captureRoboImage("preview_tags_search_dialog_light.png")
    }

    @Test
    fun tags_collect_dialog_light() {
        // AlertDialog 内的 OutlinedTextField 会让 Robolectric 空闲等待超时：改为在主内容中渲染同款卡片核对排版
        render("preview_tags_collect_dialog_light.png") {
            Column(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.Center,
            ) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    tonalElevation = 2.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.tag_collect_title),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        TagCollectDialogBody(
                            tagName = "女の子",
                            folders = folders,
                            selected = "f1",
                            onSelect = {},
                            loading = false,
                            error = null,
                            newFolderName = "",
                            onNewFolderNameChange = {},
                            newFolderBusy = false,
                            onNewFolder = {},
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End,
                        ) {
                            TextButton(onClick = {}) {
                                Text(stringResource(R.string.btn_cancel))
                            }
                            TextButton(onClick = {}) {
                                Text(stringResource(R.string.btn_confirm))
                            }
                        }
                    }
                }
            }
        }
    }

    private fun render(file: String, content: @Composable () -> Unit) {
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
        composeRule.onRoot().captureRoboImage(file)
    }
}
