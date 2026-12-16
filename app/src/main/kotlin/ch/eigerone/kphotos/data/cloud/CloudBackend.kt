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

import java.io.File
import java.time.Instant

/** Which cloud a [CloudBackend] talks to. */
enum class CloudBackendId { PROTON, KDRIVE }

/** The signed-in account, as an opaque id the backend understands (Proton: the user id; kDrive: the user id or token owner). */
@JvmInline value class CloudAccountId(val value: String)

/**
 * Where the photo library lives inside the account, as an opaque id (Proton: the photo volume id; kDrive: the
 * drive id together with the chosen parent folder, see the backend). Callers never look inside it.
 */
@JvmInline value class CloudScope(val value: String)

/** A thumbnail size. A backend maps these to what its API offers. */
enum class CloudThumbnailSize { SMALL, LARGE }

/** A photo as a listing names it: its node id and its capture time in epoch seconds. */
data class CloudListedPhoto(val nodeId: String, val captureTimeSec: Long)

/** A photo the backend committed: its node id and the revision it was committed as. */
data class CloudUploadResult(val nodeId: String, val revisionId: String)

/**
 * Everything one upload carries. [tagIds] are the app's own photo tag ids (Proton's tag numbers: favorite,
 * live photo, and so on); a backend without tags ignores them. [extraMetadata] is opaque to callers and
 * only a backend that has a place for it keeps it.
 */
class CloudUploadRequest(
    val uploadUri: String,
    val name: String,
    val mediaType: String,
    val fileSize: Long,
    val capturedAt: Instant?,
    /** The still a Live Photo's video joins, as a node id; null for any other file. */
    val livePhotoMainNodeId: String?,
    val tagIds: List<Int>,
    val extraMetadata: Map<String, ByteArray>,
    val thumbnails: Map<CloudThumbnailSize, ByteArray>,
    val sha1: ByteArray,
    val onProgress: ((doneBytes: Long, totalBytes: Long) -> Unit)? = null,
    val onRead: ((readBytes: Long, totalBytes: Long) -> Unit)? = null,
    /**
     * The photos with this name and content already in the cloud before the upload ([CloudBackend.findUploaded]),
     * or null when that lookup failed.
     */
    val matchingBefore: List<CloudUploadResult>? = null,
)

/**
 * What changed in the library since a cursor: nodes to (re)read, nodes that are gone, the cursor to store
 * once they are applied. [continuityLost] means the backend could not hand over the changes since the
 * cursor, so the caller resyncs from a full listing.
 */
data class CloudChangeBatch(
    val upsertedNodeIds: List<String>,
    val deletedNodeIds: List<String>,
    val cursor: String,
    val continuityLost: Boolean = false,
)

/** The backend cannot do this on this device or account right now. The caller may fall back or tell the user. */
open class CloudBackendException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

/** The backend refused the stored credentials (expired, revoked or wrong). Sign in again; retrying will not help. */
class CloudAuthException(message: String) : CloudBackendException(message)

/** The backend has no thumbnail of this size for the node. This is not an error to retry. */
class CloudThumbnailMissingException(message: String) : CloudBackendException(message)

/**
 * The narrow set of cloud operations the app needs, independent of Proton or kDrive: list, upload, download,
 * thumbnails, trash, change feed. Ids are the backend's own strings. Everything is all or nothing: an
 * operation either returns the whole result or throws a [CloudBackendException].
 */
interface CloudBackend {
    val id: CloudBackendId

    /** Every photo in [scope] with its capture time. */
    suspend fun listTimeline(account: CloudAccountId, scope: CloudScope): List<CloudListedPhoto>

    /** The bytes of a node's thumbnail, or throws [CloudThumbnailMissingException]. */
    suspend fun thumbnail(account: CloudAccountId, scope: CloudScope, nodeId: String, size: CloudThumbnailSize): ByteArray

    /** Uploads one photo or video. Throws [CloudBackendException] when it could not be committed. */
    suspend fun upload(account: CloudAccountId, scope: CloudScope, request: CloudUploadRequest): CloudUploadResult

    /** The uploads already in the cloud with this name and SHA-1, to avoid a duplicate. */
    suspend fun findUploaded(account: CloudAccountId, scope: CloudScope, name: String, sha1: ByteArray): List<CloudUploadResult>

    /** Streams a node's full bytes into [dest] and returns how many it wrote. */
    suspend fun downloadToFile(
        account: CloudAccountId,
        scope: CloudScope,
        nodeId: String,
        dest: File,
        onProgress: ((doneBytes: Long, totalBytes: Long) -> Unit)?,
        fallbackTotal: Long,
    ): Long

    /** Moves nodes to the trash. Returns the ids the backend refused; [onDone] is called per accepted id. */
    suspend fun trash(account: CloudAccountId, scope: CloudScope, nodeIds: List<String>, onDone: (String) -> Unit = {}): Set<String>

    /** Deletes trashed nodes permanently; only the listed ones, never the whole trash. Returns the refused ids. */
    suspend fun deleteForever(account: CloudAccountId, scope: CloudScope, nodeIds: List<String>, onDone: (String) -> Unit = {}): Set<String>

    suspend fun restore(account: CloudAccountId, scope: CloudScope, nodeIds: List<String>)

    /** The newest change cursor, to follow changes from now on. */
    suspend fun latestCursor(account: CloudAccountId, scope: CloudScope): String

    /** The changes since [cursor]. */
    suspend fun changesSince(account: CloudAccountId, scope: CloudScope, cursor: String): CloudChangeBatch
}
