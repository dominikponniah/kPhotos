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

import ch.eigerone.kphotos.data.repository.drive.CloudDeleteOutcome
import ch.eigerone.kphotos.data.repository.drive.CloudRestoreOutcome
import ch.eigerone.kphotos.data.repository.drive.CloudTrashOutcome
import ch.eigerone.kphotos.data.repository.drive.UploadPhase
import ch.eigerone.kphotos.data.repository.drive.UploadXAttrMetadata
import ch.eigerone.kphotos.data.localcrypto.CachedOriginal
import ch.eigerone.kphotos.data.api.dto.BatchLinkDto
import ch.eigerone.kphotos.domain.entity.CloudPhoto
import ch.eigerone.kphotos.domain.entity.ShareInvitation
import ch.eigerone.kphotos.domain.entity.ShareMember
import ch.eigerone.kphotos.domain.repository.VaultWipe
import ch.eigerone.kphotos.domain.entity.LocalMediaItem
import ch.eigerone.kphotos.domain.entity.Album
import ch.eigerone.kphotos.domain.entity.AlbumChild
import ch.eigerone.kphotos.domain.entity.CloudTrashItem
import ch.eigerone.kphotos.domain.entity.PendingInvitation
import ch.eigerone.kphotos.domain.entity.SharedPhoto
import ch.eigerone.kphotos.domain.repository.DrivePhotoRepository
import ch.eigerone.kphotos.domain.entity.UserId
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
    private val local: ch.eigerone.kphotos.data.repository.LocalCloudRepository,
    private val kdrive: KDriveTimelineService,
    private val transfer: KDriveTransferService,
    private val albums: KDriveAlbumService,
    private val tagSync: KDriveTagService,
    private val albumOrder: KDriveAlbumOrderService,
    private val report: KDriveSyncReport,
) : DrivePhotoRepository {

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

    override suspend fun renameCloudPhoto(userId: UserId, photo: CloudPhoto, newName: String) =
        transfer.rename(userId.id, photo, newName)

    override suspend fun copyCloudPhotoAs(userId: UserId, photo: CloudPhoto, newName: String): String =
        transfer.copyAs(userId.id, photo, newName)

    // kDrive has no counterpart for sharing, so these never reach the Proton code for a kDrive account: reads
    // answer "none", changes are refused. The screens that would call them are hidden for kDrive.
    private fun unsupported(what: String): Nothing =
        throw UnsupportedOperationException("$what is not supported on kDrive")

    override suspend fun createAlbumShareLink(userId: UserId, albumLinkId: String) =
        unsupported("album share links")

    override suspend fun createPhotoShareLink(userId: UserId, photoLinkId: String) =
        unsupported("photo share links")

    override suspend fun getPhotoPublicLink(userId: UserId, photoLinkId: String) =
        null

    override suspend fun revokePhotoShareLink(userId: UserId, photoLinkId: String) =
        unsupported("photo share links")

    override suspend fun setPhotoLinkPassword(userId: UserId, photoLinkId: String, password: String?) =
        unsupported("share link passwords")

    override suspend fun setPhotoLinkExpiration(userId: UserId, photoLinkId: String, expiresAt: Long?) =
        unsupported("share link expiry")

    override suspend fun inviteToAlbum(userId: UserId, albumLinkId: String, email: String, permissions: Int) =
        unsupported("album invitations")

    override suspend fun deleteShare(userId: UserId, shareId: String) =
        unsupported("sharing")

    override suspend fun leaveSharedAlbum(userId: UserId, shareId: String, albumLinkId: String) =
        unsupported("shared albums")

    override suspend fun revokeShareUrlOnly(userId: UserId, shareId: String) =
        unsupported("share links")

    override suspend fun changeMemberPermission(userId: UserId, shareId: String, memberId: String, permissions: Int) =
        unsupported("members")

    override suspend fun changeInvitationPermission(userId: UserId, shareId: String, invitationId: String, permissions: Int) =
        unsupported("invitations")

    override suspend fun loadShareInvitations(userId: UserId, shareId: String): List<ShareInvitation> =
        emptyList()

    override suspend fun revokeShareInvitation(userId: UserId, shareId: String, invitationId: String) =
        unsupported("invitations")

    override suspend fun loadShareMembers(userId: UserId, shareId: String): List<ShareMember> =
        emptyList()

    override suspend fun removeShareMember(userId: UserId, shareId: String, memberId: String) =
        unsupported("members")

    override suspend fun declineInvitation(userId: UserId, invitationId: String) =
        unsupported("invitations")

    override suspend fun acceptInvitation(userId: UserId, invitationId: String) =
        unsupported("invitations")

    override suspend fun getVolumeId(userId: UserId): String =
        kdrive.configFor(userId.id)?.driveId?.toString() ?: error("kDrive is not signed in")

    override suspend fun getShareId(userId: UserId, volumeId: String): String =
        volumeId

    override suspend fun refreshCloudPhotos(userId: UserId, force: Boolean) {
        refreshKDrive(userId)
    }

    override suspend fun refreshCloudPhotosIncremental(userId: UserId) {
        // kDrive has no cheap cursor in this slice, so an incremental refresh is a full listing.
        refreshKDrive(userId)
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
        kdrive.requestThumbnail(userId.id, linkId)
    }

    override fun requestThumbnailDecrypt(userId: UserId, linkIds: List<String>) {
        kdrive.requestThumbnails(userId.id, linkIds)
    }

    override fun prefetchThumbnailDecrypt(userId: UserId, linkIds: List<String>) {
        kdrive.requestThumbnails(userId.id, linkIds)
    }

    override fun backfillThumbnails(userId: UserId) {
        kdrive.backfillThumbnails(userId.id)
    }

    // The map's GPS walk reads Proton photo details; kDrive has none, so there is nothing to start.
    override fun startCloudGpsBackfill(userId: UserId, respectHealthGate: Boolean) = Unit

    override suspend fun backfillVideoDurations(userId: UserId) = Unit

    override suspend fun retryPendingOrphanDeletes(userId: UserId) = Unit

    // Albums are the app's own (see KDriveAlbumService); sharing and invitations have no kDrive counterpart and stay empty.
    override suspend fun loadAlbums(userId: UserId): List<Album> {
        syncAlbums(userId)
        return local.loadAlbumsCached()
    }

    override suspend fun createDriveAlbum(userId: UserId, name: String): Album =
        albums.createAlbum(userId.id, name)

    override suspend fun renameAlbum(userId: UserId, albumLinkId: String, newName: String) {
        albums.renameAlbum(userId.id, albumLinkId, newName)
    }

    override suspend fun setAlbumCover(userId: UserId, albumLinkId: String, coverPhotoLinkId: String) {
        albums.setCover(userId.id, albumLinkId, coverPhotoLinkId)
    }

    override suspend fun deleteAlbum(userId: UserId, albumLinkId: String, deletePhotosToo: Boolean) {
        val held = albums.deleteAlbum(userId.id, albumLinkId)
        if (deletePhotosToo && held.isNotEmpty()) transfer.trash(userId.id, held.toList())
    }

    override suspend fun addPhotosToAlbum(userId: UserId, albumLinkId: String, photoLinkIds: List<String>): DrivePhotoRepository.AddPhotosToAlbumResult =
        albums.addPhotos(userId.id, albumLinkId, photoLinkIds)

    override suspend fun removePhotosFromAlbum(userId: UserId, albumLinkId: String, photoLinkIds: List<String>): List<String> =
        albums.removePhotos(userId.id, albumLinkId, photoLinkIds)

    override suspend fun loadAlbumChildren(userId: UserId, albumLinkId: String): List<AlbumChild> {
        return loadAlbumPhotos(userId, albumLinkId).map { AlbumChild(linkId = it.linkId, captureTime = it.captureTime, addedTime = null) }
    }

    override suspend fun loadAlbumPhotos(
        userId: UserId,
        albumLinkId: String,
        volumeId: String?,
        sharingShareId: String?,
        onLinkIdsResolved: ((List<String>) -> Unit)?,
    ): List<CloudPhoto> {
        onLinkIdsResolved?.invoke(albums.photoIds(userId.id, albumLinkId).toList())
        return local.loadAlbumPhotosCached(albumLinkId)
    }

    override suspend fun loadSharedWithMeAlbums(userId: UserId): List<Album> =
        emptyList()

    override suspend fun loadSharedByMePhotos(userId: UserId): List<SharedPhoto> =
        emptyList()

    override suspend fun loadPendingInvitations(userId: UserId): List<PendingInvitation> =
        emptyList()

    override suspend fun getAlbumMemberships(userId: UserId): Map<String, String> =
        albums.primaryAlbumNames(userId.id)

    override suspend fun getAlbumIdsByPhoto(userId: UserId): Map<String, Set<String>> =
        albums.albumsByPhoto(userId.id)

    override suspend fun getVerifiedAlbumIdsByPhoto(userId: UserId): Map<String, Set<String>> =
        albums.albumsByPhoto(userId.id)

    override suspend fun prefetchAlbumsMembership(userId: UserId, albums: List<Album>) = Unit

    override suspend fun prefetchSharedAlbumsMembership(userId: UserId, albums: List<Album>) = Unit

    override suspend fun prefetchSharedAlbumCovers(userId: UserId, albums: List<Album>) = Unit

    override suspend fun getCloudTrash(userId: UserId): List<CloudTrashItem> =
        transfer.trashItems(userId.id)

    override suspend fun setCloudFavorite(userId: UserId, photo: CloudPhoto, favorite: Boolean): Boolean =
        transfer.setFavorite(userId.id, photo, favorite)

    override suspend fun setCloudTag(userId: UserId, photo: CloudPhoto, tagId: Int, add: Boolean): Boolean =
        transfer.setTag(userId.id, photo, tagId, add)

    override suspend fun downloadFullResPhoto(
        userId: UserId,
        photo: CloudPhoto,
        preResolvedLinkDetail: BatchLinkDto?,
        onProgress: ((doneBytes: Long, totalBytes: Long) -> Unit)?,
    ): CachedOriginal =
        transfer.download(userId.id, photo, onProgress)

    override fun discardPartialDownload(photo: CloudPhoto) {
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
        transfer.upload(userId.id, item, sha1HexContentDigest, uploadUri) { done, total ->
            onProgress?.invoke(UploadPhase.Uploading, done, total)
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
        uploadFile(userId, item, sha1HexContentDigest, uploadUri, xAttrMetadata, onProgress)

    override suspend fun trashThumbnailUri(userId: UserId, linkId: String): String? =
        kdrive.trashThumbnail(userId.id, linkId)

    override suspend fun findUploadedByContent(userId: UserId, name: String, sizeBytes: Long, localUri: String): String? =
        transfer.findByContent(userId.id, sizeBytes, localUri)

    override suspend fun deleteFiles(userId: UserId, linkIds: List<String>): CloudTrashOutcome =
        transfer.trash(userId.id, linkIds)

    override suspend fun deleteFromCloudForever(userId: UserId, linkIds: List<String>): CloudDeleteOutcome =
        transfer.deleteForever(userId.id, linkIds)

    override suspend fun restoreFromCloudTrash(userId: UserId, linkIds: List<String>): CloudRestoreOutcome =
        transfer.restore(userId.id, linkIds)

    // Members kDrive has no counterpart for, or that need nothing: stated here instead of reaching other code.
    override suspend fun recordFileLocation(userId: UserId, photo: CloudPhoto, fileUri: String) = Unit

    override suspend fun fileMayFillPlace(userId: UserId, photo: CloudPhoto): Boolean = false

    override fun cloudContentHash(localSha1Hex: String): String? = null

    override suspend fun clearCacheForSignOut(userId: UserId, vault: VaultWipe) =
        local.clearCacheForSignOut(userId, vault) { ids -> transfer.trash(userId.id, ids) }

    override fun cancelThumbnailDecrypt(linkId: String) = Unit

    // Shared albums do not exist on kDrive, so nothing is ever saved from one.
    override suspend fun saveSharedAlbumToOwnLibrary(
        userId: UserId,
        sharingShareId: String,
        sourceAlbumLinkId: String,
        sourceAlbumDecryptedName: String,
        sourceVolumeId: String,
    ): DrivePhotoRepository.SaveSharedAlbumOutcome = unsupported("saving shared albums")

    override fun startSaveSharedAlbumToOwnLibrary(
        userId: UserId,
        sharingShareId: String,
        sourceAlbumLinkId: String,
        sourceAlbumDecryptedName: String,
        sourceVolumeId: String,
    ) = unsupported("saving shared albums")

    override val saveSharedAlbumState: kotlinx.coroutines.flow.StateFlow<DrivePhotoRepository.SaveSharedAlbumProgress> =
        kotlinx.coroutines.flow.MutableStateFlow(DrivePhotoRepository.SaveSharedAlbumProgress.Idle)

    override fun acknowledgeSaveSharedAlbumResult() = Unit

    override fun cancelSaveSharedAlbumToOwnLibrary() = Unit
}
