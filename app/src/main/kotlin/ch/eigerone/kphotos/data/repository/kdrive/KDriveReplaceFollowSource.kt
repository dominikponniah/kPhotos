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

import ch.eigerone.kphotos.data.db.dao.PhotoListingDao
import ch.eigerone.kphotos.data.offline.ReplaceFollowSource
import ch.eigerone.kphotos.data.offline.ReplaceLinkFacts
import ch.eigerone.kphotos.domain.entity.CloudPhoto
import ch.eigerone.kphotos.util.flatMapSqlChunks
import ch.eigerone.kphotos.domain.entity.UserId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * [ReplaceFollowSource] over kDrive's file listing and the timeline rows. kDrive records no "replaces" mark,
 * so a replaced photo is only found by name and capture time. A link kDrive no longer lists is left out of
 * the facts, which the follower reads as "not known", never as "trashed".
 */
@Singleton
class KDriveReplaceFollowSource @Inject constructor(
    private val linkDetails: KDriveLinkDetails,
    private val photoListingDao: PhotoListingDao,
) : ReplaceFollowSource {

    override suspend fun facts(userId: UserId, linkIds: Collection<String>): Map<String, ReplaceLinkFacts> {
        if (linkIds.isEmpty()) return emptyMap()
        return linkDetails.batchFetchLinkDetails(userId, "", linkIds.distinct(), strict = true).mapValues { (_, dto) ->
            ReplaceLinkFacts(
                linkId = dto.link.linkId,
                live = true,
                trashed = false,
                createTime = 0L,
                trashTime = 0L,
                name = dto.link.name,
                captureTime = dto.photo?.captureTime ?: 0L,
                mark = null,
                sha1 = null,
                mimeType = dto.link.mimeType.orEmpty(),
            )
        }
    }

    override suspend fun listed(userId: UserId, linkIds: Collection<String>): Set<String> =
        linkIds.toList().flatMapSqlChunks { photoListingDao.listedLinkIds(userId.id, it) }.toSet()

    override suspend fun sameNamed(userId: UserId, names: Collection<String>): List<String> {
        val exact = names.toSet()
        return exact.map { it.lowercase() }.distinct()
            .flatMapSqlChunks { photoListingDao.ownStreamByLowerNames(userId.id, it) }
            .filter { it.displayName in exact }
            .map { it.linkId }
    }

    override suspend fun sameCaptured(userId: UserId, captureTime: Long, limit: Int): List<String> =
        photoListingDao.ownStreamLinkIdsCapturedAt(userId.id, captureTime, limit)

    override suspend fun photoOf(userId: UserId, facts: ReplaceLinkFacts): CloudPhoto =
        photoListingDao.getByLinkId(facts.linkId)?.toDomain() ?: CloudPhoto(
            linkId = facts.linkId,
            shareId = "",
            volumeId = "",
            captureTime = facts.captureTime,
            displayName = facts.name.orEmpty(),
            mimeType = facts.mimeType,
            sizeBytes = 0L,
            thumbnailUrl = null,
            revisionId = "",
        )
}
