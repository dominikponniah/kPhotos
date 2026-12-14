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


package eu.akoos.photos.data.repository.kdrive

import eu.akoos.photos.data.repository.DrivePhotoRepositoryImpl
import eu.akoos.photos.domain.entity.Album
import eu.akoos.photos.domain.entity.CloudTrashItem
import eu.akoos.photos.domain.entity.PendingInvitation
import eu.akoos.photos.domain.entity.SharedPhoto
import eu.akoos.photos.domain.repository.DrivePhotoRepository
import me.proton.core.domain.entity.UserId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The repository the app injects. Every call goes to the Proton implementation unless the account is the signed-in
 * kDrive (id "kdrive:<drive id>"): for that account the methods below answer from kDrive. The kDrive slice so far
 * covers the timeline and its thumbnails. What kDrive has no counterpart for (cloud albums, sharing, invitations)
 * answers "none" and its screens stay empty. Everything not listed here still reaches the Proton implementation
 * and is not yet ported (download, upload, trash, delete, favorites): see docs/KDRIVE_PORT.md.
 */
@Singleton
class RoutingDrivePhotoRepository @Inject constructor(
    private val proton: DrivePhotoRepositoryImpl,
    private val kdrive: KDriveTimelineService,
) : DrivePhotoRepository by proton {

    private fun UserId.isKDrive() = kdrive.configFor(id) != null

    override suspend fun getVolumeId(userId: UserId): String =
        kdrive.configFor(userId.id)?.driveId?.toString() ?: proton.getVolumeId(userId)

    override suspend fun getShareId(userId: UserId, volumeId: String): String =
        if (userId.isKDrive()) volumeId else proton.getShareId(userId, volumeId)

    override suspend fun refreshCloudPhotos(userId: UserId, force: Boolean) {
        if (userId.isKDrive()) kdrive.refresh(userId.id) else proton.refreshCloudPhotos(userId, force)
    }

    override suspend fun refreshCloudPhotosIncremental(userId: UserId) {
        // kDrive has no cheap cursor in this slice, so an incremental refresh is a full listing.
        if (userId.isKDrive()) kdrive.refresh(userId.id) else proton.refreshCloudPhotosIncremental(userId)
    }

    override fun requestThumbnailDecrypt(userId: UserId, linkId: String) {
        if (userId.isKDrive()) kdrive.requestThumbnail(userId.id, linkId) else proton.requestThumbnailDecrypt(userId, linkId)
    }

    override fun requestThumbnailDecrypt(userId: UserId, linkIds: List<String>) {
        if (userId.isKDrive()) kdrive.requestThumbnails(userId.id, linkIds) else proton.requestThumbnailDecrypt(userId, linkIds)
    }

    override fun prefetchThumbnailDecrypt(userId: UserId, linkIds: List<String>) {
        if (userId.isKDrive()) kdrive.requestThumbnails(userId.id, linkIds) else proton.prefetchThumbnailDecrypt(userId, linkIds)
    }

    override fun backfillThumbnails(userId: UserId) {
        if (userId.isKDrive()) kdrive.backfillThumbnails(userId.id) else proton.backfillThumbnails(userId)
    }

    // Proton-only background work: nothing to do for kDrive.
    override fun startCloudGpsBackfill(userId: UserId, respectHealthGate: Boolean) {
        if (!userId.isKDrive()) proton.startCloudGpsBackfill(userId, respectHealthGate)
    }

    override suspend fun backfillVideoDurations(userId: UserId) {
        if (!userId.isKDrive()) proton.backfillVideoDurations(userId)
    }

    override suspend fun retryPendingOrphanDeletes(userId: UserId) {
        if (!userId.isKDrive()) proton.retryPendingOrphanDeletes(userId)
    }

    // No kDrive counterpart: cloud albums, sharing, invitations. Empty, not an error.
    override suspend fun loadAlbums(userId: UserId): List<Album> =
        if (userId.isKDrive()) emptyList() else proton.loadAlbums(userId)

    override suspend fun loadSharedWithMeAlbums(userId: UserId): List<Album> =
        if (userId.isKDrive()) emptyList() else proton.loadSharedWithMeAlbums(userId)

    override suspend fun loadSharedByMePhotos(userId: UserId): List<SharedPhoto> =
        if (userId.isKDrive()) emptyList() else proton.loadSharedByMePhotos(userId)

    override suspend fun loadPendingInvitations(userId: UserId): List<PendingInvitation> =
        if (userId.isKDrive()) emptyList() else proton.loadPendingInvitations(userId)

    override suspend fun getAlbumMemberships(userId: UserId): Map<String, String> =
        if (userId.isKDrive()) emptyMap() else proton.getAlbumMemberships(userId)

    override suspend fun getAlbumIdsByPhoto(userId: UserId): Map<String, Set<String>> =
        if (userId.isKDrive()) emptyMap() else proton.getAlbumIdsByPhoto(userId)

    override suspend fun getVerifiedAlbumIdsByPhoto(userId: UserId): Map<String, Set<String>> =
        if (userId.isKDrive()) emptyMap() else proton.getVerifiedAlbumIdsByPhoto(userId)

    override suspend fun prefetchAlbumsMembership(userId: UserId, albums: List<Album>) {
        if (!userId.isKDrive()) proton.prefetchAlbumsMembership(userId, albums)
    }

    override suspend fun prefetchSharedAlbumsMembership(userId: UserId, albums: List<Album>) {
        if (!userId.isKDrive()) proton.prefetchSharedAlbumsMembership(userId, albums)
    }

    override suspend fun prefetchSharedAlbumCovers(userId: UserId, albums: List<Album>) {
        if (!userId.isKDrive()) proton.prefetchSharedAlbumCovers(userId, albums)
    }

    // Trash comes with the trash slice; until then an empty list rather than a Proton call with a kDrive id.
    override suspend fun getCloudTrash(userId: UserId): List<CloudTrashItem> =
        if (userId.isKDrive()) emptyList() else proton.getCloudTrash(userId)
}
