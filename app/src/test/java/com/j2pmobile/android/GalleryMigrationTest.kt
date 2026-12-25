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
import org.junit.Test

class GalleryMigrationTest {

    @Test
    fun uniqueDisplayName_keepsFreeName() {
        assertEquals("b.jpg", GalleryMigration.uniqueDisplayName("b.jpg", setOf("a.jpg")))
    }

    @Test
    fun uniqueDisplayName_appendsSuffixBeforeExtension() {
        val used = setOf("1462837-00003.jpg", "1462837-00003-1.jpg")
        assertEquals(
            "1462837-00003-2.jpg",
            GalleryMigration.uniqueDisplayName("1462837-00003.jpg", used),
        )
    }

    @Test
    fun uniqueDisplayName_handlesNameWithoutExtension() {
        assertEquals("cover-2", GalleryMigration.uniqueDisplayName("cover", setOf("cover", "cover-1")))
    }
}
