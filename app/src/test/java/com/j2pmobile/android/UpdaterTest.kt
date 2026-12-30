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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class UpdaterTest {

    @Test
    fun downloadOptionsPutsOfficialDownloadFirstAndKeepsGitHub() {
        val assetName = "J2P-Mobile-v2.6.2.apk"
        val assetUrl =
            "https://github.com/WisadelZ/Clovera-Android/releases/download/v2.6.2/$assetName"
        val options = Updater.downloadOptions(
            assetUrl = assetUrl,
            available = emptyList(),
            sources = listOf(
                Updater.Source("gh-proxy.com", "https://gh-proxy.com/", prefix = "https://gh-proxy.com/"),
            ),
            assetName = assetName,
            officialLabel = "官方下载",
        )

        assertEquals("官方下载", options.first().name)
        assertEquals("https://clovera.wisadelz.cn/api/release/$assetName", options.first().url)
        assertEquals(-1L, options.first().latencyMs)
        assertEquals(listOf("官方下载", "gh-proxy.com", "GitHub"), options.map { it.name })
        assertEquals("https://gh-proxy.com/$assetUrl", options[1].url)
        assertEquals(assetUrl, options.last().url)
    }

    @Test
    fun noticeUsesR2PathOnly() {
        assertEquals("https://clovera.wisadelz.cn/api/notice.json", Updater.NOTICE_URL)
        assertTrue(!Updater.NOTICE_URL.contains("getproxy.wisadelz.cn"))
    }

    @Test
    fun betaVersionsOrderBeforeFinalAndByNumber() {
        assertTrue(Updater.isNewer("v3.0.0", "v3.0.0-beta.1"))
        assertFalse(Updater.isNewer("v3.0.0-beta.1", "v3.0.0"))
        assertTrue(Updater.isNewer("v3.0.0-beta.2", "v3.0.0-beta.1"))
        assertTrue(Updater.isNewer("v3.0.0-beta.10", "v3.0.0-beta.2"))
        assertTrue(Updater.isNewer("v3.0.0-beta.1", "v2.6.1"))
        assertFalse(Updater.isNewer("v2.6.1", "v3.0.0-beta.1"))
    }
}
