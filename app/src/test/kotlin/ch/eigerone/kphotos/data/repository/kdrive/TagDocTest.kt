/*
 * kPhotos, a fork of Photos for Proton (Copyright (C) 2026 Akoos <https://akoos.eu>,
 * https://github.com/gitakoos/proton-photos).
 *
 * This file is part of kPhotos.
 *
 * kPhotos is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License version 3 as
 * published by the Free Software Foundation.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */


package ch.eigerone.kphotos.data.repository.kdrive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TagDocTest {
    @Test
    fun newestEntryWinsAndRemovalWinsATie() {
        val a = TagDoc(device = "a").with("1", 5, true, 1).with("1", 6, true, 4).with("2", 5, true, 7)
        val b = TagDoc(device = "b").with("1", 5, false, 3).with("1", 6, false, 4)
        val m = TagDoc.merge("a", listOf(a, b))
        assertEquals(false, m.tags.getValue("1").getValue("5").inAlbum)
        assertEquals(false, m.tags.getValue("1").getValue("6").inAlbum)
        assertEquals(true, m.tags.getValue("2").getValue("5").inAlbum)
        assertEquals(m.tags, TagDoc.merge("a", listOf(b, a)).tags)
    }

    @Test
    fun roundTripAndGarbage() {
        val d = TagDoc(device = "a").with("9", 3, true, 2)
        assertEquals(d, TagDoc.decode(d.encode()))
        assertNull(TagDoc.decode("nope".toByteArray()))
    }
}
