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

import ch.eigerone.kphotos.data.repository.DrivePhotoRepositoryImpl
import ch.eigerone.kphotos.data.repository.drive.CloudDeleteOutcome
import ch.eigerone.kphotos.data.repository.drive.CloudRestoreOutcome
import ch.eigerone.kphotos.data.repository.drive.CloudTrashOutcome
import ch.eigerone.kphotos.data.repository.drive.UploadPhase
import ch.eigerone.kphotos.data.repository.drive.UploadXAttrMetadata
import ch.eigerone.kphotos.data.localcrypto.CachedOriginal
import ch.eigerone.kphotos.data.api.dto.BatchLinkDto
import ch.eigerone.kphotos.domain.entity.CloudPhoto
import ch.eigerone.kphotos.domain.entity.LocalMediaItem
import ch.eigerone.kphotos.domain.entity.Album
import ch.eigerone.kphotos.domain.entity.AlbumChild
import ch.eigerone.kphotos.domain.entity.CloudTrashItem
import ch.eigerone.kphotos.domain.entity.PendingInvitation
import ch.eigerone.kphotos.domain.entity.SharedPhoto
import ch.eigerone.kphotos.domain.repository.DrivePhotoRepository
import me.proton.core.domain.entity.UserId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The repository the app injects. Every call goes to the Proton implementation unless the account is the signed-in
 * kDrive (id "kdrive:<drive id>"): for that account the methods below answer from kDrive. The kDrive slice so far
 * covers the timeline, thumbnails, full-size download, upload and delete/restore by id. What kDrive has no counterpart for (cloud albums, sharing, invitations)
 * answers "none" and its screens stay empty. Everything not listed here still reaches the Proton implementation
 * and is not yet ported (favorites, tags, listing the cloud trash, share links): see docs/KDRIVE_PORT.md.
 */
@Singleton
class RoutingDrivePhotoRepository @Inject constructor(
    private val proton: DrivePhotoRepositoryImpl,
    private val local: ch.eigerone.kphotos.data.repository.LocalCloudRepository,
    private val kdrive: KDriveTimelineService,
    private val transfer: KDriveTransferService,
    private val albums: KDriveAlbumService,
    private val tagSync: KDriveTagService,
    private val albumOrder: KDriveAlbumOrderService,
    private val report: KDriveSyncReport,
) : DrivePhotoRepository by proton {

    override fun observeCloudPhotos(userId: UserId) = local.observeCloudPhotos(userId)

    override suspend fun cloudPhotosCaptured(userId: UserId, fromSec: Long, untilSec: Long) =
        local.cloudPhotosCaptured(userId, fromSec, untilSec)

    override suspend fun cloudPhotosByLinkIds(userId: UserId, linkIds: Collection<String>) =
        local.cloudPhotosByLinkIds(userId, linkIds)

    override fun observePhotosByLinkIds(linkIds: List<String>) = local.observePhotosByLinkIds(linkIds)

    override fun observeHiddenAlbumMemberLinkIds() = local.observeHiddenAlbumMemberLinkIds()

    override suspend fun loadAlbumsCached() = local.loadAlbumsCached()

    override fun observeAlbumsCached() = local.observeAlbumsCached()

    override suspend fun loadSharedWithMeAlbumsCached() = local.loadSharedWithMeAlbumsCached()

    override suspend fun loadSharedAddableAlbumsCached() = local.loadSharedAddableAlbumsCached()

    override suspend fun loadAlbumPhotosCached(albumLinkId: String) = local.loadAlbumPhotosCached(albumLinkId)

    override suspend fun getCachedAlbumIdsForPhoto(photoLinkId: String) = local.getCachedAlbumIdsForPhoto(photoLinkId)

    override fun observeSharedByMePhotos(linkIds: List<String>) = local.observeSharedByMePhotos(linkIds)

    override suspend fun clearCachedThumbnailUrls() = local.clearCachedThumbnailUrls()

    override suspend fun backfillLocalExif(userId: UserId) = local.backfillLocalExif(userId)

    override suspend fun backfillFaces(userId: UserId?) = local.backfillFaces(userId)

    override suspend fun backfillSemantic(userId: UserId?) = local.backfillSemantic(userId)

    override suspend fun copyCloudPhotoAs(userId: UserId, photo: CloudPhoto, newName: String): String =
        if (userId.isKDrive()) transfer.copyAs(userId.id, photo, newName) else proton.copyCloudPhotoAs(userId, photo, newName)

    // kDrive has no counterpart for sharing, so these never reach the Proton code for a kDrive account: reads
    // answer "none", changes are refused. The screens that would call them are hidden for kDrive.
    private fun unsupported(what: String): Nothing =
        throw UnsupportedOperationException("$what is not supported on kDrive")

    override suspend fun createAlbumShareLink(userId: UserId, albumLinkId: String) =
        if (userId.isKDrive()) unsupported("album share links") else proton.createAlbumShareLink(userId, albumLinkId)

    override suspend fun createPhotoShareLink(userId: UserId, photoLinkId: String) =
        if (userId.isKDrive()) unsupported("photo share links") else proton.createPhotoShareLink(userId, photoLinkId)

    override suspend fun getPhotoPublicLink(userId: UserId, photoLinkId: String) =
        if (userId.isKDrive()) null else proton.getPhotoPublicLink(userId, photoLinkId)

    override suspend fun revokePhotoShareLink(userId: UserId, photoLinkId: String) =
        if (userId.isKDrive()) unsupported("photo share links") else proton.revokePhotoShareLink(userId, photoLinkId)

    override suspend fun setPhotoLinkPassword(userId: UserId, photoLinkId: String, password: String?) =
        if (userId.isKDrive()) unsupported("share link passwords") else proton.setPhotoLinkPassword(userId, photoLinkId, password)

    override suspend fun setPhotoLinkExpiration(userId: UserId, photoLinkId: String, expiresAt: Long?) =
        if (userId.isKDrive()) unsupported("share link expiry") else proton.setPhotoLinkExpiration(userId, photoLinkId, expiresAt)

    override suspend fun inviteToAlbum(userId: UserId, albumLinkId: String, email: String, permissions: Int) =
        if (userId.isKDrive()) unsupported("album invitations") else proton.inviteToAlbum(userId, albumLinkId, email, permissions)

    override suspend fun deleteShare(userId: UserId, shareId: String) =
        if (userId.isKDrive()) unsupported("sharing") else proton.deleteShare(userId, shareId)

    override suspend fun leaveSharedAlbum(userId: UserId, shareId: String, albumLinkId: String) =
        if (userId.isKDrive()) unsupported("shared albums") else proton.leaveSharedAlbum(userId, shareId, albumLinkId)

    override suspend fun revokeShareUrlOnly(userId: UserId, shareId: String) =
        if (userId.isKDrive()) unsupported("share links") else proton.revokeShareUrlOnly(userId, shareId)

    override suspend fun changeMemberPermission(userId: UserId, shareId: String, memberId: String, permissions: Int) =
        if (userId.isKDrive()) unsupported("members") else proton.changeMemberPermission(userId, shareId, memberId, permissions)

    override suspend fun changeInvitationPermission(userId: UserId, shareId: String, invitationId: String, permissions: Int) =
        if (userId.isKDrive()) unsupported("invitations") else proton.changeInvitationPermission(userId, shareId, invitationId, permissions)

    override suspend fun loadShareInvitations(userId: UserId, shareId: String) =
        if (userId.isKDrive()) emptyList() else proton.loadShareInvitations(userId, shareId)

    override suspend fun revokeShareInvitation(userId: UserId, shareId: String, invitationId: String) =
        if (userId.isKDrive()) unsupported("invitations") else proton.revokeShareInvitation(userId, shareId, invitationId)

    override suspend fun loadShareMembers(userId: UserId, shareId: String) =
        if (userId.isKDrive()) emptyList() else proton.loadShareMembers(userId, shareId)

    override suspend fun removeShareMember(userId: UserId, shareId: String, memberId: String) =
        if (userId.isKDrive()) unsupported("members") else proton.removeShareMember(userId, shareId, memberId)

    override suspend fun declineInvitation(userId: UserId, invitationId: String) =
        if (userId.isKDrive()) unsupported("invitations") else proton.declineInvitation(userId, invitationId)

    override suspend fun acceptInvitation(userId: UserId, invitationId: String) =
        if (userId.isKDrive()) unsupported("invitations") else proton.acceptInvitation(userId, invitationId)

    private fun UserId.isKDrive() = kdrive.configFor(id) != null

    override suspend fun getVolumeId(userId: UserId): String =
        kdrive.configFor(userId.id)?.driveId?.toString() ?: proton.getVolumeId(userId)

    override suspend fun getShareId(userId: UserId, volumeId: String): String =
        if (userId.isKDrive()) volumeId else proton.getShareId(userId, volumeId)

    override suspend fun refreshCloudPhotos(userId: UserId, force: Boolean) {
        if (userId.isKDrive()) refreshKDrive(userId) else proton.refreshCloudPhotos(userId, force)
    }

    override suspend fun refreshCloudPhotosIncremental(userId: UserId) {
        // kDrive has no cheap cursor in this slice, so an incremental refresh is a full listing.
        if (userId.isKDrive()) refreshKDrive(userId) else proton.refreshCloudPhotosIncremental(userId)
    }

    /**
     * The timeline first, then labels, albums and album order, each on its own: one failing never blocks the others.
     * The timeline's own failure still reaches the caller; the others are reported (see [KDriveSyncReport]).
     */
    private suspend fun refreshKDrive(userId: UserId) {
        report.track(KDriveSyncArea.Timeline, rethrow = true) { kdrive.refresh(userId.id) }
        report.track(KDriveSyncArea.Labels) { tagSync.sync(userId.id) }
        syncAlbums(userId)
    }

    private suspend fun syncAlbums(userId: UserId) {
        report.track(KDriveSyncArea.Albums) { albums.sync(userId.id) }
        report.track(KDriveSyncArea.Order) { albumOrder.sync(userId.id) }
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

    // Albums are the app's own (see KDriveAlbumService); sharing and invitations have no kDrive counterpart and stay empty.
    override suspend fun loadAlbums(userId: UserId): List<Album> {
        if (!userId.isKDrive()) return proton.loadAlbums(userId)
        syncAlbums(userId)
        return proton.loadAlbumsCached()
    }

    override suspend fun createDriveAlbum(userId: UserId, name: String): Album =
        if (userId.isKDrive()) albums.createAlbum(userId.id, name) else proton.createDriveAlbum(userId, name)

    override suspend fun renameAlbum(userId: UserId, albumLinkId: String, newName: String) {
        if (userId.isKDrive()) albums.renameAlbum(userId.id, albumLinkId, newName) else proton.renameAlbum(userId, albumLinkId, newName)
    }

    override suspend fun setAlbumCover(userId: UserId, albumLinkId: String, coverPhotoLinkId: String) {
        if (userId.isKDrive()) albums.setCover(userId.id, albumLinkId, coverPhotoLinkId) else proton.setAlbumCover(userId, albumLinkId, coverPhotoLinkId)
    }

    override suspend fun deleteAlbum(userId: UserId, albumLinkId: String, deletePhotosToo: Boolean) {
        if (!userId.isKDrive()) return proton.deleteAlbum(userId, albumLinkId, deletePhotosToo)
        val held = albums.deleteAlbum(userId.id, albumLinkId)
        if (deletePhotosToo && held.isNotEmpty()) transfer.trash(userId.id, held.toList())
    }

    override suspend fun addPhotosToAlbum(userId: UserId, albumLinkId: String, photoLinkIds: List<String>): DrivePhotoRepository.AddPhotosToAlbumResult =
        if (userId.isKDrive()) albums.addPhotos(userId.id, albumLinkId, photoLinkIds) else proton.addPhotosToAlbum(userId, albumLinkId, photoLinkIds)

    override suspend fun removePhotosFromAlbum(userId: UserId, albumLinkId: String, photoLinkIds: List<String>): List<String> =
        if (userId.isKDrive()) albums.removePhotos(userId.id, albumLinkId, photoLinkIds) else proton.removePhotosFromAlbum(userId, albumLinkId, photoLinkIds)

    override suspend fun loadAlbumChildren(userId: UserId, albumLinkId: String): List<AlbumChild> {
        if (!userId.isKDrive()) return proton.loadAlbumChildren(userId, albumLinkId)
        return loadAlbumPhotos(userId, albumLinkId).map { AlbumChild(linkId = it.linkId, captureTime = it.captureTime, addedTime = null) }
    }

    override suspend fun loadAlbumPhotos(
        userId: UserId,
        albumLinkId: String,
        volumeId: String?,
        sharingShareId: String?,
        onLinkIdsResolved: ((List<String>) -> Unit)?,
    ): List<CloudPhoto> {
        if (!userId.isKDrive()) return proton.loadAlbumPhotos(userId, albumLinkId, volumeId, sharingShareId, onLinkIdsResolved)
        onLinkIdsResolved?.invoke(albums.photoIds(userId.id, albumLinkId).toList())
        return proton.loadAlbumPhotosCached(albumLinkId)
    }

    override suspend fun loadSharedWithMeAlbums(userId: UserId): List<Album> =
        if (userId.isKDrive()) emptyList() else proton.loadSharedWithMeAlbums(userId)

    override suspend fun loadSharedByMePhotos(userId: UserId): List<SharedPhoto> =
        if (userId.isKDrive()) emptyList() else proton.loadSharedByMePhotos(userId)

    override suspend fun loadPendingInvitations(userId: UserId): List<PendingInvitation> =
        if (userId.isKDrive()) emptyList() else proton.loadPendingInvitations(userId)

    override suspend fun getAlbumMemberships(userId: UserId): Map<String, String> =
        if (userId.isKDrive()) albums.primaryAlbumNames(userId.id) else proton.getAlbumMemberships(userId)

    override suspend fun getAlbumIdsByPhoto(userId: UserId): Map<String, Set<String>> =
        if (userId.isKDrive()) albums.albumsByPhoto(userId.id) else proton.getAlbumIdsByPhoto(userId)

    override suspend fun getVerifiedAlbumIdsByPhoto(userId: UserId): Map<String, Set<String>> =
        if (userId.isKDrive()) albums.albumsByPhoto(userId.id) else proton.getVerifiedAlbumIdsByPhoto(userId)

    override suspend fun prefetchAlbumsMembership(userId: UserId, albums: List<Album>) {
        if (!userId.isKDrive()) proton.prefetchAlbumsMembership(userId, albums)
    }

    override suspend fun prefetchSharedAlbumsMembership(userId: UserId, albums: List<Album>) {
        if (!userId.isKDrive()) proton.prefetchSharedAlbumsMembership(userId, albums)
    }

    override suspend fun prefetchSharedAlbumCovers(userId: UserId, albums: List<Album>) {
        if (!userId.isKDrive()) proton.prefetchSharedAlbumCovers(userId, albums)
    }

    override suspend fun getCloudTrash(userId: UserId): List<CloudTrashItem> =
        if (userId.isKDrive()) transfer.trashItems(userId.id) else proton.getCloudTrash(userId)

    override suspend fun setCloudFavorite(userId: UserId, photo: CloudPhoto, favorite: Boolean): Boolean =
        if (userId.isKDrive()) transfer.setFavorite(userId.id, photo, favorite) else proton.setCloudFavorite(userId, photo, favorite)

    override suspend fun setCloudTag(userId: UserId, photo: CloudPhoto, tagId: Int, add: Boolean): Boolean =
        if (userId.isKDrive()) transfer.setTag(userId.id, photo, tagId, add) else proton.setCloudTag(userId, photo, tagId, add)

    override suspend fun downloadFullResPhoto(
        userId: UserId,
        photo: CloudPhoto,
        preResolvedLinkDetail: BatchLinkDto?,
        onProgress: ((doneBytes: Long, totalBytes: Long) -> Unit)?,
    ): CachedOriginal =
        if (userId.isKDrive()) transfer.download(userId.id, photo, onProgress)
        else proton.downloadFullResPhoto(userId, photo, preResolvedLinkDetail, onProgress)

    override fun discardPartialDownload(photo: CloudPhoto) {
        proton.discardPartialDownload(photo)
        transfer.discardPartialDownload(photo)
    }

    // A kDrive file carries no Proton xAttr, so the metadata argument is not used; a replaced photo is a new file.
    override suspend fun uploadFile(
        userId: UserId,
        item: LocalMediaItem,
        sha1HexContentDigest: String,
        uploadUri: String,
        xAttrMetadata: UploadXAttrMetadata,
        onProgress: ((phase: UploadPhase, doneBytes: Long, totalBytes: Long) -> Unit)?,
    ): String =
        if (userId.isKDrive()) {
            transfer.upload(userId.id, item, sha1HexContentDigest, uploadUri) { done, total ->
                onProgress?.invoke(UploadPhase.Uploading, done, total)
            }
        } else {
            proton.uploadFile(userId, item, sha1HexContentDigest, uploadUri, xAttrMetadata, onProgress)
        }

    override suspend fun uploadFileLinked(
        userId: UserId,
        item: LocalMediaItem,
        sha1HexContentDigest: String,
        uploadUri: String,
        xAttrMetadata: UploadXAttrMetadata,
        mainPhotoLinkId: String?,
        extraTags: Set<Int>,
        onProgress: ((phase: UploadPhase, doneBytes: Long, totalBytes: Long) -> Unit)?,
    ): String =
        if (userId.isKDrive()) {
            uploadFile(userId, item, sha1HexContentDigest, uploadUri, xAttrMetadata, onProgress)
        } else {
            proton.uploadFileLinked(userId, item, sha1HexContentDigest, uploadUri, xAttrMetadata, mainPhotoLinkId, extraTags, onProgress)
        }

    override suspend fun trashThumbnailUri(userId: UserId, linkId: String): String? =
        if (userId.isKDrive()) kdrive.trashThumbnail(userId.id, linkId) else proton.trashThumbnailUri(userId, linkId)

    override suspend fun findUploadedByContent(userId: UserId, name: String, sizeBytes: Long, localUri: String): String? =
        if (userId.isKDrive()) transfer.findByContent(userId.id, sizeBytes, localUri)
        else proton.findUploadedByContent(userId, name, sizeBytes, localUri)

    override suspend fun deleteFiles(userId: UserId, linkIds: List<String>): CloudTrashOutcome =
        if (userId.isKDrive()) transfer.trash(userId.id, linkIds) else proton.deleteFiles(userId, linkIds)

    override suspend fun deleteFromCloudForever(userId: UserId, linkIds: List<String>): CloudDeleteOutcome =
        if (userId.isKDrive()) transfer.deleteForever(userId.id, linkIds) else proton.deleteFromCloudForever(userId, linkIds)

    override suspend fun restoreFromCloudTrash(userId: UserId, linkIds: List<String>): CloudRestoreOutcome =
        if (userId.isKDrive()) transfer.restore(userId.id, linkIds) else proton.restoreFromCloudTrash(userId, linkIds)
}
