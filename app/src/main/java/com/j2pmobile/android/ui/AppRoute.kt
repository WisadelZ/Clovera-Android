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

import androidx.annotation.StringRes
import com.j2pmobile.android.R

/**
 * 页面路由：与桌面版 `core.constants` 里的 `ROUTE_*` 一一对应。
 *
 * 页面跳转逻辑保持不变（压栈 / 返回上一级），但「返回主页」按钮已移除 ——
 * 底部导航的四个入口本身就是主页快捷跳转。
 */
enum class AppRoute(@StringRes val titleRes: Int) {
    Explore(R.string.nav_explore),
    Download(R.string.nav_download),
    Explorer(R.string.nav_explorer),
    Account(R.string.nav_account),
    JmAccount(R.string.account_jm_title),
    PixivUserHome(R.string.pixiv_user_home_title),
    // Task 3.7–3.10：个人首页的二级入口（实现前落 PlaceholderScreen）
    PixivBookmarks(R.string.pixiv_user_collection),
    // 第三轮：个人首页「书签」→ 官方しおり（novel marker）页
    PixivNovelMarkers(R.string.pixiv_user_bookmarks),
    // Task 3.11.2：书签页「管理 ›」→ 书签标签管理页
    PixivBookmarkTags(R.string.pixiv_bookmark_tag_manage_title),
    // Task 3.14：作品独立评论页（插画/漫画/小说详情「查看更多」入口）
    PixivComments(R.string.comments_title),
    PixivCollection(R.string.pixiv_user_collection),
    PixivNewWorks(R.string.pixiv_user_new_works),
    PixivFollowing(R.string.pixiv_user_following),
    PixivFollowers(R.string.pixiv_user_followers),
    Album(R.string.album_title),
    Tasks(R.string.btn_tasks),
    Favorite(R.string.favorite_title),
    Settings(R.string.settings_title),
    Sync(R.string.sync_title),
    Reader(R.string.btn_browse),
    ReaderSettings(R.string.reader_settings_title),
    Bookmarks(R.string.reader_bookmarks_title),
    Search(R.string.search_title),
    PixivSearch(R.string.search_title),
    PixivSearchResults(R.string.search_title),
    Ranking(R.string.ranking_title),
    Artist(R.string.artist_title),
    ArtistWorks(R.string.artist_all_works_title),
    NovelDetail(R.string.novel_detail_title),
    NovelReader(R.string.novel_reader_title),
    // 第三轮：小说阅读器顶栏齿轮 → 独立「小说阅读设置」页
    NovelReaderSettings(R.string.novel_reader_settings_title),
    // Task 5.3：Pixiv 系列页（入口=作品 / 小说详情页「查看系列」）
    Series(R.string.series_title),
    TagFavorite(R.string.tag_favorite_title),
    History(R.string.history_title),
    ContinueReading(R.string.continue_reading_title),
    Later(R.string.later_title),
    WebLogin(R.string.pixiv_login_title),
    WebVerify(R.string.pixiv_verify_title);

    companion object {
        /** 底部导航的四个入口：顺序即底部按钮顺序（探索 / 下载 / 资源管理器 / 账号）。 */
        val tabs = listOf(Explore, Download, Explorer, Account)
    }
}