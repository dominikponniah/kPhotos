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

package ch.eigerone.kphotos.data.repository

import android.content.Context
import android.util.Log
import ch.eigerone.kphotos.data.db.AppDatabase
import ch.eigerone.kphotos.data.db.dao.DayMetaDao
import ch.eigerone.kphotos.data.db.dao.ListingSweepSnapshotDao
import ch.eigerone.kphotos.data.db.dao.PerceptualHashDao
import ch.eigerone.kphotos.data.db.dao.SyncStateDao
import ch.eigerone.kphotos.data.db.entity.sentCopiesBesideOriginals
import ch.eigerone.kphotos.data.hidden.HiddenStorageManager
import ch.eigerone.kphotos.data.offline.OfflineStorageManager
import ch.eigerone.kphotos.domain.repository.VaultWipe
import ch.eigerone.kphotos.data.db.dao.AlbumPhotoMembershipDao
import ch.eigerone.kphotos.data.db.dao.CloudAlbumDao
import ch.eigerone.kphotos.data.db.entity.CloudAlbumEntity
import ch.eigerone.kphotos.domain.entity.Album
import ch.eigerone.kphotos.domain.entity.SharedPhoto
import ch.eigerone.kphotos.data.repository.drive.ThumbnailUrlStore
import ch.eigerone.kphotos.data.mlsync.MlDriveFileKind
import ch.eigerone.kphotos.data.sharedbackup.FirstScanDriveGate
import ch.eigerone.kphotos.data.face.FaceIndexingScheduler
import ch.eigerone.kphotos.data.semantic.SemanticIndexingScheduler
import ch.eigerone.kphotos.util.flatMapSqlChunks
import ch.eigerone.kphotos.util.safeFileId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import ch.eigerone.kphotos.data.db.dao.PhotoListingDao
import ch.eigerone.kphotos.data.db.entity.PhotoListingDisplayRow
import ch.eigerone.kphotos.data.db.entity.toCloudPhotos
import ch.eigerone.kphotos.data.preferences.SettingsKeys
import ch.eigerone.kphotos.data.preferences.settingsDataStore
import ch.eigerone.kphotos.data.repository.drive.CloudListingSource
import ch.eigerone.kphotos.domain.entity.CloudPhoto
import ch.eigerone.kphotos.util.SQL_CHUNK_SIZE
import ch.eigerone.kphotos.util.StartupReadHold
import ch.eigerone.kphotos.util.combineSqlChunks
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import me.proton.core.domain.entity.UserId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Reads of the local photo listing (Room) that do not depend on any cloud backend: the library as the
 * timeline shows it, photos by id, and the ids hidden through hidden albums or single hides. Both the
 * kDrive and the remaining Proton code read through here, so the repository no longer needs the Proton
 * implementation for them.
 */
@Singleton
class LocalCloudRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    @ch.eigerone.kphotos.di.AppScope appScope: CoroutineScope,
    db: AppDatabase,
    readHold: StartupReadHold,
    private val photoListingDao: PhotoListingDao,
    private val albumPhotoMembershipDao: AlbumPhotoMembershipDao,
    private val cloudAlbumDao: CloudAlbumDao,
    private val thumbnailUrlStore: ThumbnailUrlStore,
    private val videoDurationBackfillScheduler: VideoDurationBackfillScheduler,
    private val localExifBackfillScheduler: LocalExifBackfillScheduler,
    private val faceIndexingScheduler: FaceIndexingScheduler,
    private val semanticIndexingScheduler: SemanticIndexingScheduler,
    private val firstScanGate: dagger.Lazy<FirstScanDriveGate>,
    private val cloudGpsBackfillScheduler: CloudGpsBackfillScheduler,
    private val faceDao: ch.eigerone.kphotos.data.db.dao.FaceDao,
    private val personDao: ch.eigerone.kphotos.data.db.dao.PersonDao,
    private val faceScanDao: ch.eigerone.kphotos.data.db.dao.FaceScanDao,
    private val notPersonDao: ch.eigerone.kphotos.data.db.dao.NotPersonDao,
    private val personCoverDao: ch.eigerone.kphotos.data.db.dao.PersonCoverDao,
    private val personManualPhotoDao: ch.eigerone.kphotos.data.db.dao.PersonManualPhotoDao,
    private val clusterSummaryDao: ch.eigerone.kphotos.data.db.dao.ClusterSummaryDao,
    private val personNameDao: ch.eigerone.kphotos.data.db.dao.PersonNameDao,
    private val personHiddenDao: ch.eigerone.kphotos.data.db.dao.PersonHiddenDao,
    private val albumOrderDao: ch.eigerone.kphotos.data.db.dao.AlbumOrderDao,
    private val faceCurationTimeDao: ch.eigerone.kphotos.data.db.dao.FaceCurationTimeDao,
    private val photoLabels: ch.eigerone.kphotos.data.label.PhotoLabelRepository,
    private val listingSweepSnapshotDao: ListingSweepSnapshotDao,
    private val syncStateDao: SyncStateDao,
    private val dayMetaDao: DayMetaDao,
    private val perceptualHashDao: PerceptualHashDao,
    private val offlineStore: OfflineStorageManager,
    private val hiddenStore: HiddenStorageManager,
    private val transferCenter: ch.eigerone.kphotos.data.transfer.TransferCenter,
    private val widgetSignOut: ch.eigerone.kphotos.widget.PhotoWidgetSignOut,
    private val mlSyncSignOut: ch.eigerone.kphotos.data.mlsync.MlSyncSignOut,
    private val driveFolderMemory: ch.eigerone.kphotos.data.mlsync.DriveFolderMemory,
    private val pendingMetadataEditDao: ch.eigerone.kphotos.data.db.dao.PendingMetadataEditDao,
    private val importStagedDao: ch.eigerone.kphotos.data.db.dao.ImportStagedDao,
    private val importHistoryDao: ch.eigerone.kphotos.data.db.dao.ImportHistoryDao,
    private val importUploadedDao: ch.eigerone.kphotos.data.db.dao.ImportUploadedDao,
    private val importAlbumMemberDao: ch.eigerone.kphotos.data.db.dao.ImportAlbumMemberDao,
    private val photoLocationDao: ch.eigerone.kphotos.data.db.dao.PhotoLocationDao,
) {
    private val photoOrder = compareByDescending<CloudPhoto> { it.captureTimeMs }.thenBy { it.linkId }

    /** The own-stream listing per user, read once per settled change and shared by every collector. */
    private val cloudListing = CloudListingSource(
        scope = appScope,
        changes = { db.invalidationTracker.createFlow("photo_listing", emitInitialState = true).map { } },
        read = { userId ->
            readHold.await()
            photoListingDao.getOwnStreamLite(userId).toCloudPhotos()
        },
        onReadFailure = { Log.w(TAG, "cloud photo listing read failed: ${it.message}") },
    )

    fun observeCloudPhotos(userId: UserId): Flow<List<CloudPhoto>> = cloudListing.observe(userId.id)

    suspend fun cloudPhotosCaptured(userId: UserId, fromSec: Long, untilSec: Long): List<CloudPhoto> =
        photoListingDao.getOwnStreamLiteCaptured(userId.id, fromSec, untilSec).toCloudPhotos()

    suspend fun cloudPhotosByLinkIds(userId: UserId, linkIds: Collection<String>): List<CloudPhoto> =
        linkIds.distinct().chunked(SQL_CHUNK_SIZE)
            .flatMap { photoListingDao.getOwnStreamLiteByLinkIds(userId.id, it) }
            .toCloudPhotos()

    /** Chunked so an album larger than SQLite's host-variable cap resolves instead of failing the statement. */
    fun observePhotosByLinkIds(linkIds: List<String>): Flow<List<CloudPhoto>> =
        linkIds.combineSqlChunks(compareByDescending<PhotoListingDisplayRow> { it.captureTime }) { chunk ->
            photoListingDao.observeDisplayRowsByLinkIds(chunk)
        }.map { list -> list.map { it.toDomain() } }

    /** Members of hidden albums plus the individually hidden photos; empty when nothing is hidden. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeHiddenAlbumMemberLinkIds(): Flow<Set<String>> {
        val albumMemberLinkIds = context.settingsDataStore.data
            .map { it[SettingsKeys.HIDDEN_ALBUM_IDS] ?: emptySet() }
            .distinctUntilChanged()
            .flatMapLatest { hiddenIds ->
                if (hiddenIds.isEmpty()) flowOf(emptySet())
                else albumPhotoMembershipDao.observeAssociatedPhotoLinkIdsForAlbums(hiddenIds).map { it.toSet() }
            }
        val hiddenCloudPhotoIds = context.settingsDataStore.data
            .map { it[SettingsKeys.HIDDEN_CLOUD_PHOTO_IDS] ?: emptySet() }
            .distinctUntilChanged()
        return combine(albumMemberLinkIds, hiddenCloudPhotoIds) { members, photos ->
            when {
                members.isEmpty() -> photos
                photos.isEmpty() -> members
                else -> members + photos
            }
        }
            .distinctUntilChanged()
            .catch { emit(emptySet()) }
    }


    /** The cached owned albums with covers rehydrated from the local DB and the on-disk thumbnail cache. */
    suspend fun loadAlbumsCached(): List<Album> = withContext(Dispatchers.IO) {
        runCatching { hydrateOwnedAlbums(cloudAlbumDao.getOwned()) }.getOrElse { e ->
            Log.w(TAG, "loadAlbumsCached: failed (${e.message}), returning empty")
            emptyList()
        }
    }

    /** Live version of [loadAlbumsCached]. */
    fun observeAlbumsCached(): Flow<List<Album>> = cloudAlbumDao.observeOwned()
        .map { entities ->
            withContext(Dispatchers.IO) {
                runCatching { hydrateOwnedAlbums(entities) }.getOrElse { e ->
                    Log.w(TAG, "observeAlbumsCached: failed (${e.message}), returning empty")
                    emptyList()
                }
            }
        }
        .distinctUntilChanged()

    private suspend fun hydrateOwnedAlbums(entities: List<CloudAlbumEntity>): List<Album> {
        val thumbnailCacheDir = File(context.cacheDir, "thumbnails")
        val hiddenAlbumIds = runCatching { context.settingsDataStore.data.first()[SettingsKeys.HIDDEN_ALBUM_IDS] }.getOrNull().orEmpty()
        val hiddenCoverIds = runCatching { observeHiddenAlbumMemberLinkIds().first() }.getOrNull().orEmpty()
        return entities.map { entity ->
            val domain = entity.toDomain()
            val coverUrl = resolveVisibleCoverThumbnail(domain.linkId, domain.coverLinkId, domain.linkId in hiddenAlbumIds, hiddenCoverIds, thumbnailCacheDir)
            domain.copy(coverThumbnailUrl = coverUrl)
        }
    }

    /** Every cached album someone else shared with this user, read from the cache with no network call. */
    suspend fun loadSharedWithMeAlbumsCached(): List<Album> = withContext(Dispatchers.IO) {
        runCatching {
            val thumbnailCacheDir = File(context.cacheDir, "thumbnails")
            val hiddenCoverIds = runCatching { observeHiddenAlbumMemberLinkIds().first() }.getOrNull().orEmpty()
            cloudAlbumDao.getSharedWithMe()
                .map { it.toDomain() }
                .map { album ->
                    album.copy(
                        coverThumbnailUrl = resolveVisibleCoverThumbnail(
                            album.linkId, album.coverLinkId, false, hiddenCoverIds, thumbnailCacheDir,
                        )
                    )
                }
        }.getOrElse { e ->
            Log.w(TAG, "loadSharedWithMeAlbumsCached: failed (${e.message}), returning empty")
            emptyList()
        }
    }

    suspend fun loadSharedAddableAlbumsCached(): List<Album> =
        loadSharedWithMeAlbumsCached().filter { it.canAddPhotos }

    suspend fun getCachedAlbumIdsForPhoto(photoLinkId: String): Set<String> = withContext(Dispatchers.IO) {
        runCatching {
            albumPhotoMembershipDao.observeAlbumIdsForPhotos(setOf(photoLinkId)).first()
                .mapTo(HashSet()) { it.albumLinkId }
        }.getOrDefault(emptySet())
    }

    /** The cached photos of an album through the membership table, newest first. */
    suspend fun loadAlbumPhotosCached(albumLinkId: String): List<CloudPhoto> = withContext(Dispatchers.IO) {
        val photoLinkIds = albumPhotoMembershipDao.getPhotoLinkIds(albumLinkId)
        if (photoLinkIds.isEmpty()) return@withContext emptyList()
        val rowsByLinkId = photoLinkIds.flatMapSqlChunks { photoListingDao.getByLinkIds(it) }
            .associateBy { it.linkId }
        val thumbnailCacheDir = File(context.cacheDir, "thumbnails")
        photoLinkIds.mapNotNull { linkId ->
            val entity = rowsByLinkId[linkId] ?: return@mapNotNull null
            val photo = entity.toDomain()
            val cachedJpg = File(thumbnailCacheDir, "thumb_${safeFileId(photo.linkId)}.jpg")
            val diskHit = cachedJpg.exists() && cachedJpg.length() > 0L
            val currentUrl = photo.thumbnailUrl
            val resolvedUrl = when {
                diskHit -> "file://${cachedJpg.absolutePath}"
                currentUrl != null && !currentUrl.startsWith("file://") -> currentUrl
                else -> null
            }
            if (resolvedUrl == currentUrl) photo else photo.copy(thumbnailUrl = resolvedUrl)
        }.sortedWith(photoOrder)
    }

    /** The server cover unless that photo is hidden; then the first visible member with a thumbnail. */
    private suspend fun resolveVisibleCoverThumbnail(
        albumLinkId: String,
        coverLinkId: String?,
        albumIsHidden: Boolean,
        hiddenIds: Set<String>,
        thumbnailCacheDir: File,
    ): String? {
        if (coverLinkId == null) return null
        if (albumIsHidden) return thumbnailUrlForLink(coverLinkId, thumbnailCacheDir)
        if (coverLinkId !in hiddenIds) return thumbnailUrlForLink(coverLinkId, thumbnailCacheDir)
        for (memberLinkId in runCatching { albumPhotoMembershipDao.getPhotoLinkIds(albumLinkId) }.getOrNull().orEmpty()) {
            if (memberLinkId in hiddenIds) continue
            thumbnailUrlForLink(memberLinkId, thumbnailCacheDir)?.let { return it }
        }
        return null
    }

    private suspend fun thumbnailUrlForLink(linkId: String, thumbnailCacheDir: File): String? =
        photoListingDao.getByLinkId(linkId)?.thumbnailUrl
            ?: File(thumbnailCacheDir, "thumb_${safeFileId(linkId)}.jpg")
                .takeIf { it.exists() && it.length() > 0 }
                ?.let { "file://${it.absolutePath}" }

    /** The shared-by-me photos in the caller's order; rows the DB does not hold yet are dropped. */
    fun observeSharedByMePhotos(linkIds: List<String>): Flow<List<SharedPhoto>> =
        linkIds.combineSqlChunks(compareByDescending<PhotoListingDisplayRow> { it.captureTime }) { chunk ->
            photoListingDao.observeDisplayRowsByLinkIds(chunk)
        }.map { rows ->
            val byId = rows.associateBy { it.linkId }
            linkIds.mapNotNull { id ->
                byId[id]?.let { row ->
                    SharedPhoto(
                        linkId = row.linkId,
                        displayName = row.displayName,
                        isVideo = row.mimeType.startsWith("video/"),
                        thumbnailUrl = row.thumbnailUrl,
                    )
                }
            }
        }

    /** Drops every cached thumbnail url, in the database and in memory, so cells decode again. */
    suspend fun clearCachedThumbnailUrls() {
        photoListingDao.clearCachedThumbnailUrls()
        thumbnailUrlStore.clear()
    }

    suspend fun backfillVideoDurations(userId: UserId) = videoDurationBackfillScheduler.backfillAll(userId)

    suspend fun backfillLocalExif(userId: UserId) = localExifBackfillScheduler.backfillAll(userId)

    suspend fun backfillFaces(userId: UserId?) {
        // A first scan waiting for the faces other devices saved starts the walk itself once they are in.
        if (firstScanGate.get().holds(MlDriveFileKind.FACES)) return
        faceIndexingScheduler.indexAll(userId)
    }

    suspend fun backfillSemantic(userId: UserId?) {
        if (firstScanGate.get().holds(MlDriveFileKind.SEARCH)) return
        semanticIndexingScheduler.indexAll(userId)
    }

    /**
     * Everything a sign-out removes from this phone for [userId]: the ML sync run, face and search data, labels,
     * cached listing rows, albums, offline pins, the hidden vault files [vault] names, decrypted caches and
     * transfer history. [trashCopies] is handed the ids of corrected edit copies still queued whose originals
     * are still in the cloud, so the caller can send them to the cloud trash.
     */
    suspend fun clearCacheForSignOut(userId: UserId, vault: VaultWipe, trashCopies: suspend (List<String>) -> Unit) {
        // First and awaited: an ML sync run writes the account's face data, which goes below.
        runCatching { mlSyncSignOut.stopFor(userId) }
        runCatching { cloudGpsBackfillScheduler.stop() }
        runCatching { faceIndexingScheduler.reset() }
        runCatching { semanticIndexingScheduler.reset(userId) }
        runCatching { faceDao.clearForUser(userId.id) }
        runCatching { personDao.clearForUser(userId.id) }
        runCatching { faceScanDao.clearForUser(userId.id) }
        runCatching { notPersonDao.clearForUser(userId.id) }
        runCatching { personCoverDao.clearForUser(userId.id) }
        runCatching { personManualPhotoDao.clearForUser(userId.id) }
        runCatching { clusterSummaryDao.clearForUser(userId.id) }
        runCatching { personNameDao.clearStates(userId.id) }
        runCatching { personNameDao.clearChanges(userId.id) }
        runCatching { personHiddenDao.clearForUser(userId.id) }
        runCatching { albumOrderDao.deleteForUser(userId.id) }
        runCatching { faceCurationTimeDao.clearForUser(userId.id) }
        runCatching { photoLabels.clearForUser(userId) }
        runCatching { driveFolderMemory.clearUser(userId.id) }
        runCatching {
            val rows = pendingMetadataEditDao.getAll().filter { it.userId == userId.id && it.newLinkId != null }
            if (rows.isNotEmpty()) {
                val listed = rows.map { it.linkId }.flatMapSqlChunks { photoListingDao.listedLinkIds(userId.id, it) }.toSet()
                val copies = sentCopiesBesideOriginals(rows, userId.id, listed)
                if (copies.isNotEmpty()) trashCopies(copies)
            }
        }
        runCatching { pendingMetadataEditDao.clear() }
        runCatching { importStagedDao.deleteAll() }
        runCatching { importHistoryDao.deleteAll() }
        runCatching { importUploadedDao.deleteAll() }
        runCatching { importAlbumMemberDao.deleteAll() }
        runCatching { mlSyncSignOut.wipePlaintext() }
        runCatching { thumbnailUrlStore.clear() }
        runCatching { photoListingDao.deleteAll(userId.id) }
        runCatching { listingSweepSnapshotDao.clearForUser(userId.id) }
        runCatching { syncStateDao.deleteAll(userId.id) }
        runCatching { dayMetaDao.deleteAll(userId.id) }
        runCatching { photoLocationDao.deleteForUser(userId.id) }
        runCatching { cloudAlbumDao.clearAll() }
        runCatching { albumPhotoMembershipDao.clearAll() }
        runCatching { offlineStore.clearAllAndUnpin() }
        runCatching {
            when (vault) {
                VaultWipe.None -> Unit
                is VaultWipe.Only -> hiddenStore.deleteVaultFiles(vault.uris)
            }
        }
        runCatching { perceptualHashDao.clearAll() }
        // Decrypted image caches and the upload resume dirs hold plaintext and are not partitioned by user.
        listOf("fullres", "fullres-session", "thumbnails", "import_thumbs", "coil_cache").forEach {
            runCatching { File(context.cacheDir, it).deleteRecursively() }
        }
        runCatching { ch.eigerone.kphotos.data.ml.VideoPreviewStore.dirOf(context).deleteRecursively() }
        runCatching {
            context.cacheDir.listFiles()
                ?.filter { it.isDirectory && it.name.startsWith("upload_") }
                ?.forEach { it.deleteRecursively() }
        }
        runCatching { transferCenter.clearHistory() }
        runCatching { widgetSignOut.clear(userId) }
    }

    private companion object {
        const val TAG = "LocalCloudRepository"
    }
}
