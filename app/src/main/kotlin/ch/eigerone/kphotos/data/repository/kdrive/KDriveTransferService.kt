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

import android.content.Context
import android.net.Uri
import dagger.hilt.android.qualifiers.ApplicationContext
import ch.eigerone.kphotos.data.cloud.CloudThumbnailSize
import ch.eigerone.kphotos.data.cloud.CloudUploadRequest
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveBackend
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveConfig
import ch.eigerone.kphotos.data.cloud.kdrive.Xxh3Hasher
import ch.eigerone.kphotos.data.db.dao.PhotoListingDao
import ch.eigerone.kphotos.data.db.entity.PhotoListingEntity
import ch.eigerone.kphotos.data.localcrypto.CachedOriginal
import ch.eigerone.kphotos.data.localcrypto.LocalFiles
import ch.eigerone.kphotos.data.localcrypto.PlainContent
import ch.eigerone.kphotos.data.repository.drive.CloudDeleteOutcome
import ch.eigerone.kphotos.data.repository.drive.CloudRestoreOutcome
import ch.eigerone.kphotos.data.repository.drive.CloudTrashOutcome
import ch.eigerone.kphotos.domain.entity.CloudPhoto
import ch.eigerone.kphotos.domain.entity.CloudTrashItem
import ch.eigerone.kphotos.domain.entity.LocalMediaItem
import ch.eigerone.kphotos.util.SQL_CHUNK_SIZE
import ch.eigerone.kphotos.util.cachedBlobFile
import ch.eigerone.kphotos.util.safeFileId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Download, upload and trash for the signed-in kDrive; the timeline rows stay in step with each. */
@Singleton
class KDriveTransferService @Inject constructor(
    private val backend: KDriveBackend,
    private val timeline: KDriveTimelineService,
    private val dao: PhotoListingDao,
    private val tagSync: KDriveTagService,
    private val trashEvents: ch.eigerone.kphotos.data.repository.CloudTrashEvents,
    @ApplicationContext private val context: Context,
) {
    private val downloadLocks = ConcurrentHashMap<String, Mutex>()

    private fun configOf(userId: String): KDriveConfig =
        timeline.configFor(userId) ?: error("not the signed-in kDrive account")

    /**
     * The full-size file of [photo] in the app cache, the same `cache/fullres` place and name the Proton path uses.
     * A cached copy of the right size is reused; the download goes to a `.tmp` file that is renamed only when whole.
     */
    suspend fun download(userId: String, photo: CloudPhoto, onProgress: ((Long, Long) -> Unit)?): CachedOriginal {
        val config = configOf(userId)
        val lock = downloadLocks.computeIfAbsent(photo.linkId) { Mutex() }
        return lock.withLock {
            withContext(Dispatchers.IO) {
                val dir = File(context.cacheDir, "fullres").also { it.mkdirs() }
                val out = cachedBlobFile(dir, safeFileId(photo.linkId), photo.mimeType)
                if (out.isFile && out.length() > 0) {
                    val have = LocalFiles.plainLength(out)
                    if (have > 0 && (photo.sizeBytes == 0L || have == photo.sizeBytes)) {
                        onProgress?.invoke(have, have)
                        return@withContext CachedOriginal(out)
                    }
                    out.delete()
                }
                val tmp = File(dir, "${out.name}.tmp")
                tmp.delete()
                try {
                    backend.downloadToFile(config.account, config.scope, photo.linkId, tmp, onProgress, photo.sizeBytes)
                    if (!tmp.renameTo(out)) {
                        tmp.inputStream().use { src -> out.outputStream().use { dst -> src.copyTo(dst) } }
                        tmp.delete()
                    }
                } catch (e: Throwable) {
                    tmp.delete()
                    throw e
                }
                CachedOriginal(out)
            }
        }.also { downloadLocks.remove(photo.linkId, lock) }
    }

    /**
     * Uploads [item] (the bytes at [uploadUri]) under the library folder and returns the kDrive file id. The row is added
     * to the timeline right away from what is known here; the next refresh replaces it with what kDrive reports.
     */
    suspend fun upload(
        userId: String,
        item: LocalMediaItem,
        sha1Hex: String,
        uploadUri: String,
        onProgress: ((doneBytes: Long, totalBytes: Long) -> Unit)?,
    ): String {
        val config = configOf(userId)
        // Local-encrypted bytes must never go up as they are.
        PlainContent.requirePlain(context, uploadUri)
        val size = measure(uploadUri) ?: item.sizeBytes
        val takenMs = item.dateTaken.takeIf { it > 0 }
        val result = backend.upload(
            config.account,
            config.scope,
            CloudUploadRequest(
                uploadUri = uploadUri,
                name = item.displayName,
                mediaType = item.mimeType,
                fileSize = size,
                capturedAt = takenMs?.let { Instant.ofEpochMilli(it) },
                livePhotoMainNodeId = null,
                tagIds = emptyList(),
                extraMetadata = emptyMap(),
                thumbnails = emptyMap<CloudThumbnailSize, ByteArray>(),
                sha1 = hexToBytes(sha1Hex),
                onProgress = onProgress,
            ),
        )
        dao.upsertAll(
            listOf(
                PhotoListingEntity(
                    linkId = result.nodeId,
                    shareId = config.driveId.toString(),
                    volumeId = config.driveId.toString(),
                    userId = userId,
                    captureTime = (takenMs ?: System.currentTimeMillis()) / 1000,
                    displayName = item.displayName,
                    mimeType = item.mimeType,
                    sizeBytes = size,
                    revisionId = result.revisionId,
                ),
            ),
        )
        return result.nodeId
    }

    suspend fun trash(userId: String, linkIds: List<String>): CloudTrashOutcome {
        val config = configOf(userId)
        val done = LinkedHashSet<String>()
        val refused = backend.trash(config.account, config.scope, linkIds) { done += it }
        forget(userId, done)
        trashEvents.moved(done.size)
        return CloudTrashOutcome(trashedLinkIds = done, failedLinkIds = refused)
    }

    suspend fun deleteForever(userId: String, linkIds: List<String>): CloudDeleteOutcome {
        val config = configOf(userId)
        val done = LinkedHashSet<String>()
        val refused = backend.deleteForever(config.account, config.scope, linkIds) { done += it }
        trashEvents.moved(-done.size)
        return CloudDeleteOutcome(deletedLinkIds = done, failedLinkIds = refused)
    }

    suspend fun restore(userId: String, linkIds: List<String>): CloudRestoreOutcome {
        val config = configOf(userId)
        val restored = LinkedHashSet<String>()
        val failed = LinkedHashSet<String>()
        for (id in linkIds) {
            try {
                backend.restore(config.account, config.scope, listOf(id))
                restored += id
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed += id
            }
        }
        trashEvents.moved(-restored.size)
        val refreshFailed = try {
            timeline.refresh(userId)
            false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            true
        }
        return CloudRestoreOutcome(restoredLinkIds = restored, failedLinkIds = failed, galleryRefreshFailed = refreshFailed)
    }

    /** Renames the file in place on kDrive; the row follows only once kDrive took it. */
    suspend fun rename(userId: String, photo: CloudPhoto, newName: String) {
        val trimmed = newName.trim()
        require(trimmed.isNotEmpty()) { "Name cannot be empty" }
        val config = configOf(userId)
        backend.rename(config.account, config.scope, photo.linkId, trimmed)
        dao.getByLinkId(photo.linkId)?.let { dao.upsertAll(listOf(it.copy(displayName = trimmed))) }
    }

    /** The full-size file of [photo] for a background reader (face and search indexing). */
    suspend fun downloadFullResPhoto(userId: ch.eigerone.kphotos.domain.entity.UserId, photo: CloudPhoto): CachedOriginal =
        download(userId.id, photo, null)

    /** As [discardPartialDownload], for a caller that holds only the id and type. */
    fun discardPartialDownload(linkId: String, mimeType: String) {
        val dir = File(context.cacheDir, "fullres")
        if (downloadLocks[linkId]?.isLocked == true) return
        File(dir, "${cachedBlobFile(dir, safeFileId(linkId), mimeType).name}.tmp").delete()
    }

    /** Clears a cached original left by a stopped download. */
    fun discardPartialDownload(photo: CloudPhoto) {
        val dir = File(context.cacheDir, "fullres")
        val blob = cachedBlobFile(dir, safeFileId(photo.linkId), photo.mimeType)
        if (downloadLocks[photo.linkId]?.isLocked == true) return
        File(dir, "${blob.name}.tmp").delete()
    }

    private suspend fun forget(userId: String, ids: Collection<String>) {
        if (ids.isEmpty()) return
        ids.toList().chunked(SQL_CHUNK_SIZE).forEach { dao.deleteByLinkIds(userId, it) }
    }

    private fun measure(uri: String): Long? = runCatching {
        context.contentResolver.openAssetFileDescriptor(Uri.parse(uri), "r")?.use { it.length }?.takeIf { it >= 0 }
    }.getOrNull()

    private fun hexToBytes(hex: String): ByteArray {
        if (hex.length % 2 != 0) return ByteArray(0)
        return ByteArray(hex.length / 2) { i -> hex.substring(2 * i, 2 * i + 2).toInt(16).toByte() }
    }

    /**
     * The kDrive file that holds exactly the bytes at [localUri]: only files of the same size are looked at, and each is
     * compared by kDrive's own content hash against the xxh3 of the local file. Null when none matches or when kDrive
     * cannot give a hash, so a doubtful case is uploaded, never skipped.
     */
    suspend fun findByContent(userId: String, sizeBytes: Long, localUri: String): String? {
        val config = configOf(userId)
        if (sizeBytes <= 0) return null
        val candidates = dao.ownStreamBySize(userId, sizeBytes)
        if (candidates.isEmpty()) return null
        val local = localHash(localUri) ?: return null
        for (candidate in candidates.take(MAX_HASH_CANDIDATES)) {
            val remote = backend.contentHash(config.account, config.scope, candidate.linkId) ?: continue
            if (remote.equals(local, ignoreCase = true)) return candidate.linkId
        }
        return null
    }

    private suspend fun localHash(uri: String): String? = withContext(Dispatchers.IO) {
        try {
            val input = context.contentResolver.openInputStream(Uri.parse(uri)) ?: return@withContext null
            input.use {
                val hasher = Xxh3Hasher()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = it.read(buffer)
                    if (n < 0) break
                    hasher.update(buffer, 0, n)
                }
                Xxh3Hasher.format(hasher.digest())
            }
        } catch (e: java.io.IOException) {
            null
        }
    }

    /**
     * A second file with the bytes of [photo] under [newName] (the editor's "save as copy"): the original is
     * downloaded, then uploaded under the new name. Returns the new kDrive file id; the row joins the timeline at once.
     */
    suspend fun copyAs(userId: String, photo: CloudPhoto, newName: String): String {
        val config = configOf(userId)
        val original = download(userId, photo, null)
        val size = original.plainLength
        val takenMs = photo.captureTimeMs.takeIf { it > 0 }
        val result = withContext(Dispatchers.IO) {
            original.withPlainFile(context) { plain ->
                backend.upload(
                    config.account,
                    config.scope,
                    CloudUploadRequest(
                        uploadUri = Uri.fromFile(plain).toString(),
                        name = newName,
                        mediaType = photo.mimeType,
                        fileSize = size,
                        capturedAt = takenMs?.let { Instant.ofEpochMilli(it) },
                        livePhotoMainNodeId = null,
                        tagIds = emptyList(),
                        extraMetadata = emptyMap(),
                        thumbnails = emptyMap<CloudThumbnailSize, ByteArray>(),
                        sha1 = ByteArray(0),
                        onProgress = null,
                    ),
                )
            }
        }
        dao.upsertAll(
            listOf(
                PhotoListingEntity(
                    linkId = result.nodeId,
                    shareId = config.driveId.toString(),
                    volumeId = config.driveId.toString(),
                    userId = userId,
                    captureTime = (takenMs ?: System.currentTimeMillis()) / 1000,
                    displayName = newName,
                    mimeType = photo.mimeType,
                    sizeBytes = size,
                    revisionId = result.revisionId,
                ),
            ),
        )
        return result.nodeId
    }

    /** The favorite goes to kDrive; the row follows only when kDrive took it. */
    suspend fun setFavorite(userId: String, photo: CloudPhoto, favorite: Boolean): Boolean {
        val config = configOf(userId)
        try {
            backend.setFavorite(config.account, config.scope, photo.linkId, favorite)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return false
        }
        writeTag(photo.linkId, FAVORITE_TAG, favorite)
        return true
    }

    /**
     * Tag 0 is the favorite. Other tags (screenshot, video type, ...) have no kDrive field, so they are kept in this
     * device's table and travel to other devices through a small file in ".kphotos" ([KDriveTagService]).
     */
    suspend fun setTag(userId: String, photo: CloudPhoto, tagId: Int, add: Boolean): Boolean {
        if (tagId == FAVORITE_TAG) return setFavorite(userId, photo, add)
        writeTag(photo.linkId, tagId, add)
        tagSync.record(userId, photo.linkId, tagId, add)
        return true
    }

    private suspend fun writeTag(linkId: String, tagId: Int, add: Boolean) {
        val csv = dao.getTagsCsv(linkId).orEmpty()
        val tags = csv.split(',').mapNotNull { it.toIntOrNull() }.toMutableSet()
        if (add) tags += tagId else tags -= tagId
        dao.setTagsCsv(linkId, tags.sorted().joinToString(","))
    }

    /** What is in the kDrive trash, as the trash screen lists it. */
    suspend fun trashItems(userId: String): List<CloudTrashItem> {
        val config = configOf(userId)
        return backend.listTrash(config.account, config.scope).map {
            CloudTrashItem(
                linkId = it.id.toString(), captureTime = it.captureTimeSec, thumbnailUrl = null, thumbnailToken = null,
                encNodeKey = null, encNodePassphrase = null, contentKeyPacket = null, parentLinkId = null,
                volumeId = config.driveId.toString(), shareId = config.driveId.toString(), revisionId = it.revision,
                mimeType = it.mimeType, sizeBytes = it.sizeBytes, name = it.name,
            )
        }
    }

    private companion object {
        const val FAVORITE_TAG = 0
        const val MAX_HASH_CANDIDATES = 8
    }
}
