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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlbumDocTest {
    private fun doc(device: String, albums: Map<String, AlbumRec> = emptyMap(), members: Map<String, Map<String, MemberRec>> = emptyMap()) =
        AlbumDoc(device = device, albums = albums, members = members)

    @Test
    fun newestEntryWinsPerAlbumAndPhoto() {
        val a = doc("a", mapOf("x" to AlbumRec("Old", t = 1)), mapOf("x" to mapOf("1" to MemberRec(1, true), "2" to MemberRec(1, true))))
        val b = doc("b", mapOf("x" to AlbumRec("New", t = 5)), mapOf("x" to mapOf("1" to MemberRec(3, false), "3" to MemberRec(2, true))))
        val live = AlbumDoc.merge("a", listOf(a, b)).live().single()
        assertEquals("New", live.rec.name)
        assertEquals(setOf("2", "3"), live.photoIds)
        assertEquals(5L, live.lastChangeMs)
    }

    @Test
    fun deletionAndRemovalWinATieAndNeverDependOnOrder() {
        val a = doc("a", mapOf("x" to AlbumRec("A", t = 4)), mapOf("x" to mapOf("1" to MemberRec(4, true))))
        val b = doc("b", mapOf("x" to AlbumRec("A", t = 4, deleted = true)), mapOf("x" to mapOf("1" to MemberRec(4, false))))
        assertEquals(AlbumDoc.merge("a", listOf(a, b)), AlbumDoc.merge("a", listOf(b, a)).copy(device = "a"))
        assertTrue(AlbumDoc.merge("a", listOf(a, b)).live().isEmpty())
    }

    @Test
    fun aLaterRecreateOfADeletedAlbumLives() {
        val gone = doc("a", mapOf("x" to AlbumRec("A", t = 2, deleted = true)))
        val back = doc("b", mapOf("x" to AlbumRec("A2", t = 9)))
        assertEquals("A2", AlbumDoc.merge("a", listOf(gone, back)).live().single().rec.name)
    }

    @Test
    fun encodeDecodeRoundTripAndGarbage() {
        val d = doc("a", mapOf("x" to AlbumRec("Reise", cover = "7", t = 3)), mapOf("x" to mapOf("7" to MemberRec(3, true))))
        assertEquals(d, AlbumDoc.decode(d.encode()))
        assertNull(AlbumDoc.decode("not json".toByteArray()))
        assertNotNull(AlbumDoc.decode("""{"v":1,"future":true}""".toByteArray()))
    }

    @Test
    fun withMembersAddsAndRemoves() {
        val d = AlbumDoc().withAlbum("x", AlbumRec("A", t = 1), 1).withMembers("x", listOf("1", "2"), true, 2).withMembers("x", listOf("1"), false, 3)
        assertEquals(setOf("2"), d.live().single().photoIds)
    }
}
