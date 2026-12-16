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

/**
 * The labels (tags) kDrive has no field for, kept per device in ".kphotos/tags.<device>.json" and merged like
 * [AlbumDoc]: per photo and label the newest entry wins, a removal wins a tie. The favorite (tag 0) is not in here:
 * kDrive stores it itself.
 */
@Serializable
data class TagDoc(
    val v: Int = 1,
    val device: String = "",
    val updatedAt: Long = 0L,
    /** photo (kDrive file id) → label id → entry. */
    val tags: Map<String, Map<String, MemberRec>> = emptyMap(),
) {
    fun sameContentAs(other: TagDoc): Boolean = tags == other.tags

    fun encode(): ByteArray = json.encodeToString(serializer(), this).toByteArray(Charsets.UTF_8)

    fun with(photoId: String, tagId: Int, present: Boolean, now: Long): TagDoc {
        val photo = tags[photoId].orEmpty() + (tagId.toString() to MemberRec(now, present))
        return copy(tags = tags + (photoId to photo), updatedAt = now)
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

        fun decode(bytes: ByteArray): TagDoc? =
            runCatching { json.decodeFromString(serializer(), bytes.toString(Charsets.UTF_8)) }.getOrNull()

        fun merge(device: String, docs: List<TagDoc>): TagDoc {
            val out = HashMap<String, HashMap<String, MemberRec>>()
            for (doc in docs) for ((photo, entries) in doc.tags) {
                val target = out.getOrPut(photo) { HashMap() }
                for ((tag, rec) in entries) {
                    val old = target[tag]
                    if (old == null || rec.t > old.t || (rec.t == old.t && !rec.inAlbum && old.inAlbum)) target[tag] = rec
                }
            }
            return TagDoc(device = device, updatedAt = docs.maxOfOrNull { it.updatedAt } ?: 0L, tags = out)
        }
    }
}
