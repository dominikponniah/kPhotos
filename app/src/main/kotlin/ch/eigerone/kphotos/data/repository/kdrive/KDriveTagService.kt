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
import ch.eigerone.kphotos.data.db.dao.PhotoListingDao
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
 * Keeps the labels other than the favorite in step across devices, through a small file per device in ".kphotos"
 * (see [TagDoc]). The label column of the timeline table stays the thing the screens read; this class only
 * writes into it what the merged file says. A change is applied on this device first and sent right after; when
 * kDrive is out of reach it goes out with the next sync.
 */
@Singleton
class KDriveTagService @Inject constructor(
    private val settings: KDriveSettings,
    private val store: KDriveMetadataStore,
    private val dao: PhotoListingDao,
    private val report: KDriveSyncReport,
    @ApplicationContext private val context: Context,
) {
    private val lock = Mutex()
    private var metaDir: Long? = null

    private fun config(userId: String): KDriveConfig? = settings.config.value?.takeIf { it.account.value == userId }

    /** Records that [photoId] got or lost [tagId] and sends it to kDrive when it can. */
    suspend fun record(userId: String, photoId: String, tagId: Int, present: Boolean) {
        val cfg = config(userId) ?: return
        lock.withLock {
            val doc = loadLocal(cfg).with(photoId, tagId, present, System.currentTimeMillis())
            saveLocal(cfg, doc)
            try {
                store.write(cfg.account, cfg.scope, directory(cfg), fileName(doc.device), doc.encode())
                report.ok(KDriveSyncArea.Labels)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "labels not sent to kDrive now: ${e.javaClass.simpleName}")
                metaDir = null
                report.failed(KDriveSyncArea.Labels, e)
            }
        }
    }

    /** Merges every device's file with this device's, writes the result into the timeline rows and sends this device's file if it differs. */
    suspend fun sync(userId: String) {
        val cfg = config(userId) ?: return
        lock.withLock {
            var local = loadLocal(cfg)
            // Labels set on this device before they were synced are taken in once, so they are not lost to a remote change.
            val now = System.currentTimeMillis()
            for (row in dao.getTaggedRows(userId)) {
                for (tag in row.tagsCsv.split(',').mapNotNull { it.toIntOrNull() }.filter { it != FAVORITE_TAG }) {
                    if (local.tags[row.linkId]?.containsKey(tag.toString()) != true) local = local.with(row.linkId, tag, true, now)
                }
            }
            val dir = directory(cfg)
            val files = store.list(cfg.account, cfg.scope, dir, PREFIX)
            val remotes = files.mapNotNull { f -> TagDoc.decode(store.read(cfg.account, cfg.scope, f.id)) }
            val merged = TagDoc.merge(local.device, listOf(local) + remotes)
            saveLocal(cfg, merged)
            apply(merged)
            val own = fileName(local.device)
            val remoteOwn = files.firstOrNull { it.name == own }?.let { TagDoc.decode(store.read(cfg.account, cfg.scope, it.id)) }
            if (remoteOwn == null || !remoteOwn.sameContentAs(merged)) store.write(cfg.account, cfg.scope, dir, own, merged.encode())
        }
    }

    private suspend fun apply(doc: TagDoc) {
        if (doc.tags.isEmpty()) return
        for (chunk in doc.tags.keys.chunked(SQL_CHUNK)) {
            for (row in dao.getTags(chunk)) {
                val entries = doc.tags[row.linkId] ?: continue
                val tags = row.tagsCsv.split(',').mapNotNull { it.toIntOrNull() }.toMutableSet()
                for ((tag, rec) in entries) {
                    val id = tag.toIntOrNull()?.takeIf { it != FAVORITE_TAG } ?: continue
                    if (rec.inAlbum) tags += id else tags -= id
                }
                val csv = tags.sorted().joinToString(",")
                if (csv != row.tagsCsv) dao.setTagsCsv(row.linkId, csv)
            }
        }
    }

    private suspend fun directory(cfg: KDriveConfig): Long =
        metaDir ?: store.directory(cfg.account, cfg.scope).also { metaDir = it }

    private fun fileName(device: String) = "$PREFIX$device.json"

    private suspend fun loadLocal(cfg: KDriveConfig): TagDoc = withContext(Dispatchers.IO) {
        val file = localFile(cfg)
        val doc = if (file.exists()) TagDoc.decode(file.readBytes()) else null
        (doc ?: TagDoc()).copy(device = deviceId())
    }

    private suspend fun saveLocal(cfg: KDriveConfig, doc: TagDoc) = withContext(Dispatchers.IO) {
        val file = localFile(cfg)
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeBytes(doc.encode())
        if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
    }

    private fun localFile(cfg: KDriveConfig) = File(context.filesDir, "kdrive_tags_${cfg.driveId}.json")

    // Same device id as the albums use, so a device has one name across all its files.
    private fun deviceId(): String {
        val file = File(context.filesDir, "kdrive_device_id")
        file.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        return UUID.randomUUID().toString().also { file.writeText(it) }
    }

    private companion object {
        const val PREFIX = "tags."
        const val TAG = "KDriveTags"
        const val FAVORITE_TAG = 0
        const val SQL_CHUNK = 500
    }
}
