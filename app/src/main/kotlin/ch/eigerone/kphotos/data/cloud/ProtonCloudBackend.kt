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

package ch.eigerone.kphotos.data.cloud

import ch.eigerone.kphotos.data.sdk.EventBatch
import ch.eigerone.kphotos.data.sdk.SdkDownloadException
import ch.eigerone.kphotos.data.sdk.SdkEventException
import ch.eigerone.kphotos.data.sdk.SdkEventOps
import ch.eigerone.kphotos.data.sdk.SdkListedPhoto
import ch.eigerone.kphotos.data.sdk.SdkListingException
import ch.eigerone.kphotos.data.sdk.SdkListingOps
import ch.eigerone.kphotos.data.sdk.SdkPhotoDownloadOps
import ch.eigerone.kphotos.data.sdk.SdkPhotoUpload
import ch.eigerone.kphotos.data.sdk.SdkPhotoUploadOps
import ch.eigerone.kphotos.data.sdk.SdkThumbnailMissingException
import ch.eigerone.kphotos.data.sdk.SdkTrashException
import ch.eigerone.kphotos.data.sdk.SdkTrashOps
import ch.eigerone.kphotos.data.sdk.SdkUploadException
import ch.eigerone.kphotos.data.sdk.SdkUploadResult
import me.proton.core.domain.entity.UserId
import me.proton.drive.sdk.entity.PhotoTag
import me.proton.drive.sdk.entity.ThumbnailType
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The Proton Drive implementation of [CloudBackend]: a thin adapter over the Drive SDK operations the app
 * already runs ([SdkListingOps] and the other Sdk*Ops). It adds no behaviour. Account id is the Proton user id,
 * scope is the photo volume id, node id is the link id.
 *
 * This is the SDK path only. The app's own REST fallback and the database writes around it stay in
 * the existing services ([ch.eigerone.kphotos.data.repository.drive]); they do not go through this class yet.
 * Run through [ch.eigerone.kphotos.data.sdk.SdkRouting] by the existing callers; this adapter does not consult it.
 */
@Singleton
class ProtonCloudBackend @Inject constructor(
    private val listing: SdkListingOps,
    private val upload: SdkPhotoUploadOps,
    private val download: SdkPhotoDownloadOps,
    private val trash: SdkTrashOps,
    private val events: SdkEventOps,
) : CloudBackend {

    override val id: CloudBackendId = CloudBackendId.PROTON

    override suspend fun listTimeline(account: CloudAccountId, scope: CloudScope): List<CloudListedPhoto> =
        cloudCall { listing.timeline(account.toUserId(), scope.value).map { it.toCloud() } }

    override suspend fun thumbnail(
        account: CloudAccountId,
        scope: CloudScope,
        nodeId: String,
        size: CloudThumbnailSize,
    ): ByteArray = cloudCall { listing.thumbnail(account.toUserId(), scope.value, nodeId, size.toSdk()) }

    override suspend fun upload(account: CloudAccountId, scope: CloudScope, request: CloudUploadRequest): CloudUploadResult =
        cloudCall { upload.upload(account.toUserId(), request.toSdkUpload()).toCloud() }

    override suspend fun findUploaded(
        account: CloudAccountId,
        scope: CloudScope,
        name: String,
        sha1: ByteArray,
    ): List<CloudUploadResult> = cloudCall { upload.findUploaded(account.toUserId(), name, sha1).map { it.toCloud() } }

    override suspend fun downloadToFile(
        account: CloudAccountId,
        scope: CloudScope,
        nodeId: String,
        dest: File,
        onProgress: ((doneBytes: Long, totalBytes: Long) -> Unit)?,
        fallbackTotal: Long,
    ): Long = cloudCall { download.streamToFile(account.toUserId(), scope.value, nodeId, dest, onProgress, fallbackTotal) }

    override suspend fun trash(
        account: CloudAccountId,
        scope: CloudScope,
        nodeIds: List<String>,
        onDone: (String) -> Unit,
    ): Set<String> = cloudCall { trash.moveToTrash(account.toUserId(), scope.value, nodeIds, onDone) }

    override suspend fun deleteForever(
        account: CloudAccountId,
        scope: CloudScope,
        nodeIds: List<String>,
        onDone: (String) -> Unit,
    ): Set<String> = cloudCall { trash.deleteForever(account.toUserId(), scope.value, nodeIds, onDone) }

    override suspend fun restore(account: CloudAccountId, scope: CloudScope, nodeIds: List<String>) {
        cloudCall { trash.restore(account.toUserId(), scope.value, nodeIds) }
    }

    override suspend fun latestCursor(account: CloudAccountId, scope: CloudScope): String =
        cloudCall { events.latestCursor(account.toUserId(), scope.value) }

    override suspend fun changesSince(account: CloudAccountId, scope: CloudScope, cursor: String): CloudChangeBatch =
        cloudCall { events.changesSince(account.toUserId(), scope.value, cursor).toCloud() }
}

/**
 * Runs [block] and turns the Drive SDK ops' own failure types into [CloudBackendException]. Cancellation and
 * every other throwable pass through untouched.
 */
internal inline fun <T> cloudCall(block: () -> T): T = try {
    block()
} catch (e: SdkThumbnailMissingException) {
    throw CloudThumbnailMissingException(e.message ?: "no thumbnail")
} catch (e: SdkListingException) {
    throw CloudBackendException(e.message ?: "listing failed", e)
} catch (e: SdkUploadException) {
    throw CloudBackendException(e.message ?: "upload failed", e)
} catch (e: SdkDownloadException) {
    throw CloudBackendException(e.message ?: "download failed", e)
} catch (e: SdkTrashException) {
    throw CloudBackendException(e.message ?: "trash failed", e)
} catch (e: SdkEventException) {
    throw CloudBackendException(e.message ?: "event feed failed", e)
}

internal fun CloudAccountId.toUserId(): UserId = UserId(value)

internal fun CloudThumbnailSize.toSdk(): ThumbnailType = when (this) {
    CloudThumbnailSize.SMALL -> ThumbnailType.THUMBNAIL
    CloudThumbnailSize.LARGE -> ThumbnailType.PREVIEW
}

internal fun SdkListedPhoto.toCloud(): CloudListedPhoto = CloudListedPhoto(nodeId = linkId, captureTimeSec = captureTime)

internal fun SdkUploadResult.toCloud(): CloudUploadResult = CloudUploadResult(nodeId = linkId, revisionId = revisionId)

internal fun EventBatch.toCloud(): CloudChangeBatch = CloudChangeBatch(
    upsertedNodeIds = upserts,
    deletedNodeIds = deletes,
    cursor = cursor,
    continuityLost = continuityLost,
)

internal fun CloudUploadRequest.toSdkUpload(): SdkPhotoUpload = SdkPhotoUpload(
    uploadUri = uploadUri,
    name = name,
    mediaType = mediaType,
    fileSize = fileSize,
    time = capturedAt,
    mainPhotoUid = livePhotoMainNodeId,
    tags = tagIds.mapNotNull { PhotoTag.fromLong(it.toLong()) },
    additionalMetadata = extraMetadata,
    thumbnails = thumbnails.mapKeys { (size, _) -> size.toSdk() },
    sha1 = sha1,
    onProgress = onProgress,
    onRead = onRead,
    matchingBefore = matchingBefore?.map { SdkUploadResult(linkId = it.nodeId, revisionId = it.revisionId) },
)
