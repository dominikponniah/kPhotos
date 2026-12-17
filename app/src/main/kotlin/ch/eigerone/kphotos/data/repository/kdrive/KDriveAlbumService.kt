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
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveConfig
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveMetadataStore
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveSettings
import ch.eigerone.kphotos.data.db.dao.AlbumPhotoMembershipDao
import ch.eigerone.kphotos.data.db.dao.CloudAlbumDao
import ch.eigerone.kphotos.data.db.dao.PhotoListingDao
import ch.eigerone.kphotos.data.db.entity.CloudAlbumEntity
import ch.eigerone.kphotos.domain.entity.Album
import ch.eigerone.kphotos.domain.repository.DrivePhotoRepository.AddPhotosToAlbumResult
import ch.eigerone.kphotos.util.SQL_CHUNK_SIZE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Albums for a kDrive library. kDrive has none, so they live as a small JSON file per device in ".kphotos"
 * (see [AlbumDoc]) and are mirrored into the same Room tables the Proton albums use, so every album screen reads
 * them unchanged. The copy on this device is the working copy: a change is applied here first and sent to
 * kDrive right after; when kDrive is out of reach the change stays here and goes out with the next sync.
 */
@Singleton
class KDriveAlbumService @Inject constructor(
    private val settings: KDriveSettings,
    private val store: KDriveMetadataStore,
    private val albumDao: CloudAlbumDao,
    private val membershipDao: AlbumPhotoMembershipDao,
    private val listingDao: PhotoListingDao,
    private val report: KDriveSyncReport,
    @ApplicationContext private val context: Context,
) {
    private val lock = Mutex()
    private var metaDir: Long? = null

    private fun config(userId: String): KDriveConfig? = settings.config.value?.takeIf { it.account.value == userId }

    /** Reads every device's albums file, merges them with this device's copy, updates the tables and writes this device's file if it differs. */
    suspend fun sync(userId: String) {
        val cfg = config(userId) ?: return
        lock.withLock {
            val local = loadLocal(cfg)
            val dir = directory(cfg)
            val own = fileName(local.device)
            val files = store.list(cfg.account, cfg.scope, dir, PREFIX)
            val remotes = files.mapNotNull { f -> AlbumDoc.decode(store.read(cfg.account, cfg.scope, f.id)) }
            val merged = AlbumDoc.merge(local.device, listOf(local) + remotes)
            saveLocal(cfg, merged)
            applyToRoom(userId, cfg, merged)
            val remoteOwn = files.indexOfFirst { it.name == own }.takeIf { it >= 0 }?.let { AlbumDoc.decode(store.read(cfg.account, cfg.scope, files[it].id)) }
            if (remoteOwn == null || !remoteOwn.sameContentAs(merged)) {
                store.write(cfg.account, cfg.scope, dir, own, merged.encode())
            }
        }
    }

    suspend fun createAlbum(userId: String, name: String): Album {
        val id = ALBUM_PREFIX + UUID.randomUUID()
        val now = System.currentTimeMillis()
        mutate(userId) { it.withAlbum(id, AlbumRec(name = name.trim(), t = now), now) }
        return Album(linkId = id, name = name.trim(), photoCount = 0, coverLinkId = null, lastActivityTimeMs = now, volumeId = config(userId)?.driveId?.toString())
    }

    suspend fun renameAlbum(userId: String, albumId: String, name: String) {
        val now = System.currentTimeMillis()
        mutate(userId) { doc ->
            val rec = doc.albums[albumId]?.takeIf { !it.deleted } ?: return@mutate doc
            doc.withAlbum(albumId, rec.copy(name = name.trim(), t = now), now)
        }
    }

    suspend fun setCover(userId: String, albumId: String, photoId: String) {
        val now = System.currentTimeMillis()
        mutate(userId) { doc ->
            val rec = doc.albums[albumId]?.takeIf { !it.deleted } ?: return@mutate doc
            doc.withAlbum(albumId, rec.copy(cover = photoId, t = now), now)
        }
    }

    /** Deletes the album (the photos stay) and returns the photos it held. */
    suspend fun deleteAlbum(userId: String, albumId: String): Set<String> {
        val now = System.currentTimeMillis()
        var held = emptySet<String>()
        mutate(userId) { doc ->
            val rec = doc.albums[albumId] ?: return@mutate doc
            held = doc.live().firstOrNull { it.id == albumId }?.photoIds.orEmpty()
            doc.withAlbum(albumId, rec.copy(deleted = true, t = now), now)
        }
        return held
    }

    suspend fun addPhotos(userId: String, albumId: String, photoIds: List<String>): AddPhotosToAlbumResult {
        val now = System.currentTimeMillis()
        var already = emptyList<String>()
        var known = false
        mutate(userId) { doc ->
            val live = doc.live().firstOrNull { it.id == albumId } ?: return@mutate doc
            known = true
            already = photoIds.filter { it in live.photoIds }
            val fresh = photoIds.filter { it !in live.photoIds }
            if (fresh.isEmpty()) doc else doc.withMembers(albumId, fresh, true, now)
        }
        return if (known) AddPhotosToAlbumResult(photoIds, emptyList(), already) else AddPhotosToAlbumResult(emptyList(), photoIds, emptyList())
    }

    suspend fun removePhotos(userId: String, albumId: String, photoIds: List<String>): List<String> {
        val now = System.currentTimeMillis()
        var removed = emptyList<String>()
        mutate(userId) { doc ->
            val live = doc.live().firstOrNull { it.id == albumId } ?: return@mutate doc
            removed = photoIds.filter { it in live.photoIds }
            if (removed.isEmpty()) doc else doc.withMembers(albumId, removed, false, now)
        }
        return removed
    }

    /** The ids of the albums that exist, from this device's copy. */
    suspend fun liveAlbumIds(userId: String): Set<String> = lock.withLock {
        val cfg = config(userId) ?: return@withLock emptySet()
        loadLocal(cfg).live().mapTo(HashSet()) { it.id }
    }

    /** photo → the albums holding it. */
    suspend fun albumsByPhoto(userId: String): Map<String, Set<String>> = lock.withLock {
        val cfg = config(userId) ?: return@withLock emptyMap()
        val out = HashMap<String, MutableSet<String>>()
        loadLocal(cfg).live().forEach { a -> a.photoIds.forEach { out.getOrPut(it) { HashSet() } += a.id } }
        out
    }

    /** photo → name of the first album (by name) holding it. */
    suspend fun primaryAlbumNames(userId: String): Map<String, String> = lock.withLock {
        val cfg = config(userId) ?: return@withLock emptyMap()
        val out = HashMap<String, String>()
        loadLocal(cfg).live().sortedBy { it.rec.name.lowercase() }.forEach { a -> a.photoIds.forEach { out.putIfAbsent(it, a.rec.name) } }
        out
    }

    /** The photos of one album, from this device's copy. */
    suspend fun photoIds(userId: String, albumId: String): Set<String> = lock.withLock {
        val cfg = config(userId) ?: return@withLock emptySet()
        loadLocal(cfg).live().firstOrNull { it.id == albumId }?.photoIds.orEmpty()
    }

    private suspend fun mutate(userId: String, change: (AlbumDoc) -> AlbumDoc) {
        val cfg = config(userId) ?: return
        lock.withLock {
            val before = loadLocal(cfg)
            val after = change(before)
            if (after.sameContentAs(before)) return
            saveLocal(cfg, after)
            applyToRoom(userId, cfg, after)
            try {
                store.write(cfg.account, cfg.scope, directory(cfg), fileName(after.device), after.encode())
                report.ok(KDriveSyncArea.Albums)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Out of reach: the change is kept here and the next sync sends it.
                Log.w(TAG, "albums not sent to kDrive now: ${e.javaClass.simpleName}")
                metaDir = null
                report.failed(KDriveSyncArea.Albums, e)
            }
        }
    }

    private suspend fun directory(cfg: KDriveConfig): Long =
        metaDir ?: store.directory(cfg.account, cfg.scope).also { metaDir = it }

    private fun fileName(device: String) = "$PREFIX$device.json"

    private suspend fun loadLocal(cfg: KDriveConfig): AlbumDoc = withContext(Dispatchers.IO) {
        val device = deviceId()
        val file = localFile(cfg)
        val doc = if (file.exists()) AlbumDoc.decode(file.readBytes()) else null
        (doc ?: AlbumDoc()).copy(device = device)
    }

    private suspend fun saveLocal(cfg: KDriveConfig, doc: AlbumDoc) = withContext(Dispatchers.IO) {
        val file = localFile(cfg)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(doc.encode())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    private fun localFile(cfg: KDriveConfig) = File(context.filesDir, "kdrive_albums_${cfg.driveId}.json")

    /** This device's name in every file it writes to ".kphotos". */
    fun deviceId(): String {
        val file = File(context.filesDir, "kdrive_device_id")
        file.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return UUID.randomUUID().toString().also { file.writeText(it) }
    }

    /** Brings the album tables in line with [doc]: live albums in, deleted ones out. Photo rows come from the timeline. */
    private suspend fun applyToRoom(userId: String, cfg: KDriveConfig, doc: AlbumDoc) {
        val live = doc.live()
        val allPhotoIds = live.flatMapTo(HashSet()) { it.photoIds }
        val listed = HashMap<String, Long>()
        allPhotoIds.toList().chunked(SQL_CHUNK_SIZE).forEach { chunk ->
            listingDao.getByLinkIds(chunk).filter { it.userId == userId }.forEach { listed[it.linkId] = it.captureTime }
        }
        val now = System.currentTimeMillis()
        val rows = live.map { a ->
            val present = a.photoIds.filter { it in listed }
            val cover = a.rec.cover?.takeIf { it in listed } ?: present.maxByOrNull { listed.getValue(it) }
            CloudAlbumEntity(
                linkId = a.id,
                name = a.rec.name,
                photoCount = present.size,
                coverLinkId = cover,
                lastActivityTimeMs = a.lastChangeMs,
                volumeId = cfg.driveId.toString(),
                lastFetchedMs = now,
            )
        }
        val liveIds = live.mapTo(HashSet()) { it.id }
        val stale = albumDao.getOwned().map { it.linkId }.filter { it.startsWith(ALBUM_PREFIX) && it !in liveIds }
        stale.forEach { albumDao.deleteByLinkId(it); membershipDao.deleteAllForAlbum(it) }
        if (rows.isNotEmpty()) albumDao.upsertAll(rows)
        live.forEach { a -> membershipDao.replaceAllForAlbum(a.id, a.photoIds.toList()) }
    }

    companion object {
        const val ALBUM_PREFIX = "kalbum-"
        private const val PREFIX = "albums."
        private const val TAG = "KDriveAlbums"
    }
}
