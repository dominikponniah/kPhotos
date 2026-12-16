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

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One album as a device last wrote it. [t] is the wall-clock ms of the last change; the newest change wins. */
@Serializable
data class AlbumRec(
    val name: String,
    val cover: String? = null,
    val t: Long,
    val deleted: Boolean = false,
)

/** Whether a photo is in an album, as of [t]. A removal is kept (inAlbum = false) so it wins over an older add on another device. */
@Serializable
data class MemberRec(val t: Long, val inAlbum: Boolean)

/**
 * The album state kDrive has no native place for: kept as a small JSON file per device in the library's
 * ".kphotos" folder and merged by timestamp. Every device writes only its own file, so two devices never
 * overwrite each other; each reads all files and keeps, per album and per photo, the newest entry.
 */
@Serializable
data class AlbumDoc(
    val v: Int = 1,
    val device: String = "",
    val updatedAt: Long = 0L,
    val albums: Map<String, AlbumRec> = emptyMap(),
    /** albumId → photo (kDrive file id) → membership. */
    val members: Map<String, Map<String, MemberRec>> = emptyMap(),
) {
    /** The state without the bookkeeping fields: what decides whether a file needs to be written again. */
    fun sameContentAs(other: AlbumDoc): Boolean = albums == other.albums && members == other.members

    fun encode(): ByteArray = json.encodeToString(serializer(), this).toByteArray(Charsets.UTF_8)

    /** A live album with its current photos. */
    data class Live(val id: String, val rec: AlbumRec, val photoIds: Set<String>, val lastChangeMs: Long)

    /** Albums not deleted, each with the photos whose newest entry says "in". */
    fun live(): List<Live> = albums.filterValues { !it.deleted }.map { (id, rec) ->
        val mem = members[id].orEmpty()
        Live(id, rec, mem.filterValues { it.inAlbum }.keys, maxOf(rec.t, mem.values.maxOfOrNull { it.t } ?: 0L))
    }

    fun withAlbum(id: String, rec: AlbumRec, now: Long) = copy(albums = albums + (id to rec), updatedAt = now)

    fun withMembers(albumId: String, photoIds: Collection<String>, inAlbum: Boolean, now: Long): AlbumDoc {
        val mem = members[albumId].orEmpty().toMutableMap()
        photoIds.forEach { mem[it] = MemberRec(now, inAlbum) }
        return copy(members = members + (albumId to mem), updatedAt = now)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun decode(bytes: ByteArray): AlbumDoc? =
            runCatching { json.decodeFromString(serializer(), bytes.toString(Charsets.UTF_8)) }.getOrNull()

        /**
         * Merges documents: per album and per photo the entry with the greatest [AlbumRec.t] / [MemberRec.t] wins.
         * On a tie a deletion / removal wins, so the result does not depend on the order of [docs].
         */
        fun merge(device: String, docs: List<AlbumDoc>): AlbumDoc {
            val albums = HashMap<String, AlbumRec>()
            val members = HashMap<String, HashMap<String, MemberRec>>()
            for (doc in docs) {
                for ((id, rec) in doc.albums) {
                    val old = albums[id]
                    if (old == null || rec.t > old.t || (rec.t == old.t && rec.deleted && !old.deleted)) albums[id] = rec
                }
                for ((id, mem) in doc.members) {
                    val target = members.getOrPut(id) { HashMap() }
                    for ((photo, rec) in mem) {
                        val old = target[photo]
                        if (old == null || rec.t > old.t || (rec.t == old.t && !rec.inAlbum && old.inAlbum)) target[photo] = rec
                    }
                }
            }
            return AlbumDoc(device = device, updatedAt = docs.maxOfOrNull { it.updatedAt } ?: 0L, albums = albums, members = members)
        }
    }
}
