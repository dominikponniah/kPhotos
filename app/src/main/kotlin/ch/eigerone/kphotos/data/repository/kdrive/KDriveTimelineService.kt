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
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import ch.eigerone.kphotos.data.cloud.CloudThumbnailSize
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveBackend
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveConfig
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveListedFile
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveSettings
import ch.eigerone.kphotos.data.db.dao.PhotoListingDao
import androidx.datastore.preferences.core.edit
import ch.eigerone.kphotos.data.db.entity.PhotoListingEntity
import ch.eigerone.kphotos.data.preferences.SettingsKeys
import ch.eigerone.kphotos.data.preferences.settingsDataStore
import ch.eigerone.kphotos.data.repository.drive.ThumbnailUrlStore
import ch.eigerone.kphotos.data.repository.drive.cachedThumbnailFile
import ch.eigerone.kphotos.di.AppScope
import ch.eigerone.kphotos.util.SQL_CHUNK_SIZE
import ch.eigerone.kphotos.util.safeFileId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The kDrive timeline: lists the library folder and keeps the same `photo_listing` rows the Proton path
 * writes, so the gallery reads them unchanged. Thumbnails come from kDrive's own thumbnail endpoint and are kept
 * as files under `cache/thumbnails`.
 */
@Singleton
class KDriveTimelineService @Inject constructor(
    private val backend: KDriveBackend,
    private val settings: KDriveSettings,
    private val dao: PhotoListingDao,
    private val thumbnailUrls: ThumbnailUrlStore,
    @ApplicationContext private val context: Context,
    @AppScope private val appScope: CoroutineScope,
) {
    private val refreshLock = Mutex()
    private val thumbnailSlots = Semaphore(THUMBNAIL_PARALLELISM)
    private val inFlight = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    /** The signed-in kDrive when [userId] is its account id, else null (the id belongs to another account). */
    fun configFor(userId: String): KDriveConfig? = settings.config.value?.takeIf { it.account.value == userId }

    /**
     * Re-reads the library folder and brings the table in line with it. A listing that fails or is cut off throws
     * before anything is written, so a failed refresh never deletes rows.
     */
    suspend fun refresh(userId: String) {
        val config = configFor(userId) ?: return
        refreshLock.withLock {
            val listed = backend.listFiles(config.account, config.scope)
            val existing = HashMap<String, PhotoListingEntity>()
            listed.map { it.id.toString() }.chunked(SQL_CHUNK_SIZE).forEach { chunk ->
                dao.getByLinkIds(chunk).forEach { existing[it.linkId] = it }
            }
            val rows = listed.map { toRow(userId, config, it, existing[it.id.toString()]) }
            if (rows.isNotEmpty()) rows.chunked(SQL_CHUNK_SIZE).forEach { dao.upsertAll(it) }
            val keep = listed.mapTo(HashSet()) { it.id.toString() }
            val gone = dao.getAllLinkIds(userId).filter { it !in keep }
            if (gone.isNotEmpty()) {
                gone.chunked(SQL_CHUNK_SIZE).forEach { dao.deleteByLinkIds(userId, it) }
                thumbnailUrls.remove(gone)
                gone.forEach { thumbnailFile(it).delete() }
            }
            // The whole library was listed: tell the backup that the cloud side is complete. Without this flag the
            // upload waits for a listing it never gets and no photo is ever sent (the Proton walk sets it the same way).
            context.settingsDataStore.edit { it[SettingsKeys.photoListingEverCompleteKey(userId, config.driveId.toString())] = true }
        }
    }

    private fun toRow(userId: String, config: KDriveConfig, file: KDriveListedFile, old: PhotoListingEntity?): PhotoListingEntity {
        val linkId = file.id.toString()
        val unchanged = old != null && old.revisionId == file.revision
        if (old != null && !unchanged) thumbnailFile(linkId).delete()
        return PhotoListingEntity(
            linkId = linkId,
            shareId = config.driveId.toString(),
            volumeId = config.driveId.toString(),
            userId = userId,
            captureTime = file.captureTimeSec,
            displayName = file.name,
            mimeType = file.mimeType,
            sizeBytes = file.sizeBytes,
            revisionId = file.revision,
            thumbnailUrl = if (unchanged) old?.thumbnailUrl else null,
            tagsCsv = tagsOf(old?.tagsCsv.orEmpty(), file.isFavorite),
            durationMs = old?.durationMs,
        )
    }

    /** The tag list with the favorite tag (0) set from kDrive when it said; other tags are kept on this device only. */
    private fun tagsOf(csv: String, favorite: Boolean?): String {
        if (favorite == null) return csv
        val tags = csv.split(',').mapNotNull { it.toIntOrNull() }.toMutableSet()
        if (favorite) tags += FAVORITE_TAG else tags -= FAVORITE_TAG
        return tags.sorted().joinToString(",")
    }

    /** Fetches the thumbnail of [linkId] in the background; a thumbnail already on disk is not fetched again. */
    fun requestThumbnail(userId: String, linkId: String) {
        val config = configFor(userId) ?: return
        if (!inFlight.add(linkId)) return
        appScope.launch {
            try {
                thumbnailSlots.withPermit {
                    val dir = File(context.cacheDir, "thumbnails").also { it.mkdirs() }
                    val url = cachedThumbnailFile(dir, thumbnailFile(linkId).name, linkId) {
                        backend.thumbnail(config.account, config.scope, linkId, CloudThumbnailSize.SMALL)
                    }
                    thumbnailUrls.persist(linkId, url)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A file without a thumbnail, or a network error: the cell keeps its placeholder and asks again later.
                Log.d(TAG, "thumbnail $linkId not fetched: ${e.javaClass.simpleName}")
            } finally {
                inFlight.remove(linkId)
            }
        }
    }

    /** Writes [jpeg], the preview just made of video [linkId], as its thumbnail file and shows it at once. */
    fun showVideoPreview(linkId: String, jpeg: ByteArray) {
        appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val target = thumbnailFile(linkId)
            runCatching {
                target.parentFile?.mkdirs()
                ch.eigerone.kphotos.data.localcrypto.CacheFiles.write(target, jpeg, tempPrefix = "thumb_dec_${safeFileId(linkId)}_")
            }.onSuccess { thumbnailUrls.persist(linkId, "file://${target.absolutePath}") }
                .onFailure { Log.w(TAG, "video preview $linkId not written: ${it.message}") }
        }
    }

    /** The thumbnail of [linkId] as a file now, fetched once and then kept; null when kDrive has none. */
    suspend fun thumbnailNow(userId: String, linkId: String): String? = trashThumbnail(userId, linkId)

    /** A thumbnail for a trashed file, kept as a file; null when kDrive has none. Not tied to a timeline row. */
    suspend fun trashThumbnail(userId: String, linkId: String): String? {
        val config = configFor(userId) ?: return null
        return try {
            thumbnailSlots.withPermit {
                val dir = File(context.cacheDir, "thumbnails").also { it.mkdirs() }
                cachedThumbnailFile(dir, thumbnailFile(linkId).name, linkId) {
                    backend.thumbnail(config.account, config.scope, linkId, CloudThumbnailSize.SMALL)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }

    fun requestThumbnails(userId: String, linkIds: Collection<String>) = linkIds.forEach { requestThumbnail(userId, it) }

    /** Asks for the thumbnail of every row that has none yet. */
    fun backfillThumbnails(userId: String) {
        if (configFor(userId) == null) return
        appScope.launch {
            val missing = dao.getAllLinkIds(userId).chunked(SQL_CHUNK_SIZE)
                .flatMap { chunk -> dao.getByLinkIds(chunk).filter { it.thumbnailUrl == null } }
            missing.forEach { requestThumbnail(userId, it.linkId) }
        }
    }

    private fun thumbnailFile(linkId: String) = File(File(context.cacheDir, "thumbnails"), "thumb_${safeFileId(linkId)}.jpg")

    private companion object {
        const val TAG = "KDriveTimeline"
        const val FAVORITE_TAG = 0
        const val THUMBNAIL_PARALLELISM = 4
    }
}
