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

import ch.eigerone.kphotos.data.api.dto.BatchLinkDto
import ch.eigerone.kphotos.data.api.dto.LinkCoreDto
import ch.eigerone.kphotos.data.api.dto.LinkPhotoDto
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveBackend
import ch.eigerone.kphotos.domain.entity.UserId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Asks kDrive which of some files it still holds outside its trash.
 *
 * The answer comes from kDrive's own file listing (the route the timeline already uses), so a file that is
 * trashed, deleted or never existed is simply absent. Live Photo companions, tags and a content hash are
 * not reported: kDrive has no such records. Throws when kDrive cannot be asked, so a caller never reads
 * "gone" into a network failure.
 */
@Singleton
class KDriveLinkDetails @Inject constructor(
    private val backend: KDriveBackend,
    private val timeline: KDriveTimelineService,
) {
    /** The files among [linkIds] that kDrive holds, by id. [volumeId] and [strict] only keep the old call shape. */
    @Suppress("UNUSED_PARAMETER")
    suspend fun batchFetchLinkDetails(
        userId: UserId,
        volumeId: String,
        linkIds: List<String>,
        strict: Boolean = false,
    ): Map<String, BatchLinkDto> {
        if (linkIds.isEmpty()) return emptyMap()
        val config = timeline.configFor(userId.id) ?: error("not the signed-in kDrive account")
        val wanted = linkIds.toHashSet()
        val out = HashMap<String, BatchLinkDto>()
        for (f in backend.listFiles(config.account, config.scope)) {
            val id = f.id.toString()
            if (id !in wanted) continue
            out[id] = BatchLinkDto(
                link = LinkCoreDto(
                    linkId = id,
                    type = 2,
                    name = f.name,
                    mimeType = f.mimeType,
                    size = f.sizeBytes,
                    state = 1,
                ),
                photo = LinkPhotoDto(captureTime = f.captureTimeSec),
            )
        }
        return out
    }
}
