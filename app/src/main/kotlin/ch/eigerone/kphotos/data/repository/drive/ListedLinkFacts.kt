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

import ch.eigerone.kphotos.data.api.dto.BatchLinkDto
import ch.eigerone.kphotos.data.api.dto.ThumbnailEntryDto

/** Every thumbnail [detail] lists for its active revision; null when there is no answer or no revision. */
internal fun listedThumbnails(detail: BatchLinkDto?): List<ThumbnailEntryDto>? {
    if (detail == null) return null
    val fileRevision = detail.link.fileProperties?.activeRevision
    val linkRevision = detail.link.activeRevision
    val photoRevision = detail.photo?.activeRevision
    if (fileRevision == null && linkRevision == null && photoRevision == null) return null
    return fileRevision?.thumbnails.orEmpty() + linkRevision?.thumbnails.orEmpty() + photoRevision?.thumbnails.orEmpty()
}

/** The size [detail] gives for its file; null when none is above zero. */
internal fun listedSizeBytes(detail: BatchLinkDto?): Long? =
    listOf(detail?.link?.size, detail?.photo?.activeRevision?.encryptedSize, detail?.photo?.totalEncryptedSize)
        .firstOrNull { it != null && it > 0L }

/** Drive's type of the HD (about 1920 px) thumbnail. */
const val HD_THUMBNAIL_TYPE = 2
