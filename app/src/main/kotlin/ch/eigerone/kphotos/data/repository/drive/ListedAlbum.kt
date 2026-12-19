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


package ch.eigerone.kphotos.data.repository.drive

import ch.eigerone.kphotos.data.api.dto.AlbumDto

/** One of this user's own albums, carrying exactly the fields of the album list the app reads. */
internal data class ListedAlbum(
    val linkId: String,
    val photoCount: Int,
    val coverLinkId: String?,
    /** Epoch seconds, as the album list sends it. */
    val lastActivityTime: Long?,
)

/** An entry of the app's own album list, cut to the fields it reads. */
internal fun AlbumDto.toListedAlbum(): ListedAlbum = ListedAlbum(
    linkId = linkId,
    photoCount = photoCount,
    coverLinkId = coverLinkId,
    lastActivityTime = lastActivityTime,
)
