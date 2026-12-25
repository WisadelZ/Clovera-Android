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
package com.j2pmobile.android

import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class NetConfigTest {

    @After
    fun tearDown() {
        NetConfig.clear()
    }

    @Test
    fun parsesHttpAndSocks5Proxy() {
        assertEquals(
            NetConfig.Proxy(NetConfig.Type.HTTP, "127.0.0.1", 7890),
            NetConfig.parse(proxyConfig(enabled = true, type = "http", host = "127.0.0.1", port = 7890)),
        )
        assertEquals(
            NetConfig.Proxy(NetConfig.Type.SOCKS, "127.0.0.1", 7897),
            NetConfig.parse(proxyConfig(enabled = true, type = "socks5", host = "127.0.0.1", port = 7897)),
        )
        // 端口写成字符串也接受（YAML 手改常见）
        assertEquals(
            NetConfig.Proxy(NetConfig.Type.HTTP, "proxy.local", 8080),
            NetConfig.parse(proxyConfig(enabled = true, type = "HTTP", host = " proxy.local ", port = "8080")),
        )
    }

    @Test
    fun rejectsDisabledOrInvalidProxyAsDirect() {
        assertNull(NetConfig.parse(proxyConfig(enabled = false, type = "http", host = "127.0.0.1", port = 7890)))
        assertNull(NetConfig.parse(proxyConfig(enabled = true, type = "ftp", host = "127.0.0.1", port = 7890)))
        assertNull(NetConfig.parse(proxyConfig(enabled = true, type = "http", host = "", port = 7890)))
        assertNull(NetConfig.parse(proxyConfig(enabled = true, type = "http", host = "http://x", port = 7890)))
        assertNull(NetConfig.parse(proxyConfig(enabled = true, type = "http", host = "u@x", port = 7890)))
        assertNull(NetConfig.parse(proxyConfig(enabled = true, type = "http", host = "127.0.0.1", port = 0)))
        assertNull(NetConfig.parse(proxyConfig(enabled = true, type = "http", host = "127.0.0.1", port = 70000)))
        assertNull(NetConfig.parse(JSONObject()))
        assertNull(NetConfig.parse(null))
    }

    @Test
    fun refreshesFromConfigResponse() {
        val response = JSONObject()
            .put("ok", true)
            .put("config", proxyConfig(enabled = true, type = "socks5", host = "10.0.0.2", port = 1080))
        NetConfig.refreshFromResponse(response)
        assertEquals(
            NetConfig.Proxy(NetConfig.Type.SOCKS, "10.0.0.2", 1080),
            NetConfig.proxy,
        )
        NetConfig.refreshFromResponse(JSONObject().put("ok", false))
        assertNull(NetConfig.proxy)
    }

    @Test
    fun coverHeadersFollowHostRule() {
        val pixiv = CoverRequest.headers("https://i.pximg.net/c/600x600/img-master/img/2026/01/01/1_p0_master1200.jpg")
        assertEquals(CHROME_UA, pixiv["User-Agent"])
        assertEquals(PIXIV_REFERER, pixiv["Referer"])
        assertEquals(2, pixiv.size)

        val other = CoverRequest.headers("https://example.com/cover.jpg")
        assertEquals(mapOf("User-Agent" to "Mozilla/5.0"), other)
        assertEquals(mapOf("User-Agent" to "Mozilla/5.0"), CoverRequest.headers("not-a-url"))
    }

    @Test
    fun parsesAlbumItemsWithDefaultSourceAndPixivFields() {
        val jmArray = JSONArray().put(
            JSONObject()
                .put("id", "123")
                .put("name", "JM")
                .put("author", "A")
                .put("cover_url", "https://cdn.jm/1.jpg")
        )
        val jm = jmArray.toAlbumItems()
        assertEquals(1, jm.size)
        assertEquals("jm", jm[0].source)
        assertEquals(MediaKind.MANGA, jm[0].kind)
        assertFalse(jm[0].isAnimated)
        assertNull(jm[0].illustType)

        val pixivArray = JSONArray().put(
            JSONObject()
                .put("id", "153634872")
                .put("name", "P")
                .put("author", "B")
                .put("cover_url", "https://i.pximg.net/p.jpg")
                .put("source", "pixiv")
                .put("kind", "illust")
                .put("author_id", "42")
                .put("illust_type", 2)
                .put("r18", true)
                .put("page_count", 3)
                .put("bookmark_count", 99)
                .put("text_count", 1200)
                .put("word_count", 300)
                .put("reading_time", 2)
                .put("tags", JSONArray().put("tag1").put("tag2"))
                .put("rank", 5)
                .put("series_title", "S")
        )
        val item = pixivArray.toAlbumItems().single()
        assertEquals("pixiv", item.source)
        assertEquals(MediaKind.ILLUST, item.kind)
        assertEquals("42", item.authorId)
        assertEquals(2, item.illustType)
        assertTrue(item.isAnimated)
        assertTrue(item.r18)
        assertEquals(3, item.pageCount)
        assertEquals(99, item.bookmarkCount)
        assertEquals(1200, item.textCount)
        assertEquals(300, item.wordCount)
        assertEquals(2, item.readingTime)
        assertEquals(listOf("tag1", "tag2"), item.tags)
        assertEquals(5, item.rank)
        assertEquals("S", item.seriesTitle)

        // 同 id 不同源互不吞并
        val mixed = JSONArray()
            .put(JSONObject().put("id", "1").put("name", "jm"))
            .put(JSONObject().put("id", "1").put("name", "pixiv").put("source", "pixiv"))
        assertEquals(2, mixed.toAlbumItems().size)
    }

    @Test
    fun parsesErrorClassificationAndRetryAfter() {
        val rateLimited = JSONObject()
            .put("ok", false)
            .put("error", "rate limited")
            .put("code", "rate_limited")
            .put("retry_after", 2.2)
        val err = rateLimited.toErr("pixiv")
        assertEquals("rate limited", err.message)
        assertEquals("rate_limited", err.code)
        assertEquals("pixiv", err.source)
        assertEquals(3, err.retryAfter)

        val legacy = JSONObject().put("ok", false).put("error", "old message").toErr()
        assertEquals("old message", legacy.message)
        assertEquals("", legacy.code)
        assertNull(legacy.retryAfter)
        assertEquals("unknown error", JSONObject().put("ok", false).toErr().message)
    }

    @Test
    fun parsesExplorePageDefaultsAndPixivMeta() {
        val jm = JSONObject()
            .put("items", JSONArray().put(JSONObject().put("id", "1")))
            .put("total", 10)
            .put("ui_page", 2)
            .toExplorePageData(2, "jm")
        assertEquals("jm", jm.source)
        assertEquals(2, jm.uiPage)
        assertTrue(jm.hasMore)
        assertNull(jm.accessibleTotal)

        val pixiv = JSONObject()
            .put("items", JSONArray())
            .put("total", 600)
            .put("ui_page", 3)
            .put("source", "pixiv")
            .put("category", "manga")
            .put("capped", true)
            .put("accessible_total", 600)
            .put("last_page", 10)
            .put("max_pages", 10)
            .put("has_more", false)
            .put("content", "illust")
            .put("mode", "weekly")
            .put("date", "20261224")
            .put("prev_date", "20261223")
            .put("next_date", "20261225")
            .put("date_range_text", "12/17-12/24")
            .put("rank_total", 500)
            .put("h_title", "Weekly")
            .toExplorePageData(1, "jm")
        assertEquals("pixiv", pixiv.source)
        assertEquals("manga", pixiv.category)
        assertTrue(pixiv.capped)
        assertEquals(600, pixiv.accessibleTotal)
        assertEquals(10, pixiv.lastPage)
        assertEquals(10, pixiv.maxPages)
        assertFalse(pixiv.hasMore)
        assertEquals("illust", pixiv.content)
        assertEquals("weekly", pixiv.mode)
        assertEquals("20261224", pixiv.date)
        assertEquals("20261223", pixiv.prevDate)
        assertEquals("20261225", pixiv.nextDate)
        assertEquals("12/17-12/24", pixiv.dateRangeText)
        assertEquals(500, pixiv.rankTotal)
        assertEquals("Weekly", pixiv.title)
    }

    @Test
    fun parsesProviderStatesFromBridgeEntry() {
        val entry = JSONObject()
            .put("id", "pixiv")
            .put("name", "Pixiv")
            .put("enabled", true)
            .put("login_mode", "webview_cookie")
            .put("search", JSONObject().put("modes", JSONArray().put("tag")))
            .put("ranking", JSONObject().put("kinds", JSONArray().put("day").put("rookie")))
            .put("media_kinds", JSONArray().put("illust").put("manga").put("novel"))
            .put("ugoira", "play_on_tap")
            .put("requires_auth_for", JSONArray().put("r18"))
            .put("image_headers", JSONObject().put("Referer", PIXIV_REFERER))
            .put(
                "capabilities",
                JSONObject()
                    .put(
                        "search",
                        JSONObject()
                            .put("modes", JSONArray().put("tag").put("title"))
                            .put("sorts", JSONArray().put("latest").put("popular"))
                            .put("times", JSONArray().put("day").put("week"))
                            .put("date_range", true)
                            .put("page_size", 60)
                            .put("max_pages", 10),
                    )
                    .put("ranking", JSONObject().put("kinds", JSONArray().put("day").put("rookie")))
                    .put("multi_chapter", false)
                    .put("preview", true)
                    .put("artist_page", true)
                    .put("media_kinds", JSONArray().put("illust").put("manga").put("novel"))
                    .put("favorite", false)
                    .put("ugoira", "play_on_tap")
                    .put("requires_auth_for", JSONArray().put("r18"))
                    .put("image_headers", JSONObject().put("Referer", PIXIV_REFERER))
                    .put("download_modes", JSONArray().put("merge").put("separate")),
            )
        val states = JSONArray().put(entry).toProviderStates()
        val state = states.single()
        assertEquals("pixiv", state.id)
        assertEquals("Pixiv", state.name)
        assertEquals("webview_cookie", state.loginMode)
        assertEquals(listOf("tag", "title"), state.search.modes)
        assertEquals(listOf("latest", "popular"), state.search.sorts)
        assertEquals(listOf("day", "week"), state.search.times)
        assertTrue(state.search.dateRange)
        assertEquals(60, state.search.pageSize)
        assertEquals(10, state.search.maxPages)
        assertEquals(listOf("day", "rookie"), state.ranking.kinds)
        assertTrue(state.artistPage)
        assertFalse(state.multiChapter)
        assertEquals("play_on_tap", state.ugoira)
        assertEquals(PIXIV_REFERER, state.imageHeaders["Referer"])
        assertEquals(listOf("merge", "separate"), state.downloadModes)
    }

    @Test
    fun parsesNovelDetailBlocks() {
        val raw = JSONObject()
            .put("id", "123")
            .put("title", "T")
            .put("author", "A")
            .put("content", "hello")
            .put("word_count", 100)
            .put("character_count", 300)
            .put("reading_time", 1)
            .put("pages", 2)
            .put("cover_url", "https://i.pximg.net/n.jpg")
            .put("is_r18", false)
            .put("is_login_only", false)
            .put("tags", JSONArray().put("x"))
            .put(
                "blocks",
                JSONArray()
                    .put(JSONObject().put("type", "p").put("text", "hello"))
                    .put(JSONObject().put("type", "image").put("illust_id", "9").put("url", "u")),
            )
        val detail = raw.toNovelDetailData("pixiv")
        assertEquals("pixiv", detail.source)
        assertEquals("123", detail.id)
        assertEquals(100, detail.wordCount)
        assertEquals(300, detail.characterCount)
        assertEquals(1, detail.readingTime)
        assertEquals(2, detail.pages)
        assertEquals(MediaKind.NOVEL, detail.kind)
        assertEquals(2, detail.blocks.size)
        assertEquals("p", detail.blocks[0].type)
        assertEquals("hello", detail.blocks[0].text)
        assertEquals("9", detail.blocks[1].illustId)
    }

    private fun proxyConfig(enabled: Boolean, type: String, host: String, port: Any): JSONObject =
        JSONObject().put(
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
}
