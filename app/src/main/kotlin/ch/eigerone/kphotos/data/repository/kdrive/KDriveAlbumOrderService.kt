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

import android.util.Log
import ch.eigerone.kphotos.data.albumorder.AlbumOrderCopyMerge
import ch.eigerone.kphotos.data.albumorder.AlbumOrderRepository
import ch.eigerone.kphotos.data.albumorder.AlbumOrderSnapshotCodec
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveMetadataStore
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveSettings
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Carries the albums' sort choice and hand-made photo order between devices through ".kphotos/order.<device>.json".
 * The file format, the merge rule (later time wins, per album, mode and order each on their own) and the tables
 * are the app's existing album-order sync; this class only moves the files. An album of a device folder
 * ("folder:...") is not synced, nor is an album that no longer exists.
 */
@Singleton
class KDriveAlbumOrderService @Inject constructor(
    private val settings: KDriveSettings,
    private val store: KDriveMetadataStore,
    private val order: AlbumOrderRepository,
    private val albums: KDriveAlbumService,
) {
    private val lock = Mutex()
    private var metaDir: Long? = null

    /** Takes in the other devices' orders, then writes this device's file when it differs from what kDrive holds. */
    suspend fun sync(userId: String) {
        val cfg = settings.config.value?.takeIf { it.account.value == userId } ?: return
        lock.withLock {
            val device = albums.deviceId()
            val state = order.loadSyncState(userId)
            val dir = metaDir ?: store.directory(cfg.account, cfg.scope).also { metaDir = it }
            val files = store.list(cfg.account, cfg.scope, dir, PREFIX)
            val own = "$PREFIX$device.json"
            var changes = AlbumOrderCopyMerge.Changes()
            var remoteOwn: ch.eigerone.kphotos.data.albumorder.AlbumOrderSnapshot? = null
            for (file in files) {
                val copy = AlbumOrderSnapshotCodec.decode(store.read(cfg.account, cfg.scope, file.id)) ?: continue
                if (file.name == own) { remoteOwn = copy; continue }
                changes += AlbumOrderCopyMerge.takeIn(state, copy, readsAs = device, ownDeviceId = device)
            }
            if (!changes.isEmpty) order.apply(userId, changes)
            val live = albums.liveAlbumIds(userId)
            val mine = AlbumOrderCopyMerge.forDrive(state, device, "kPhotos", System.currentTimeMillis(), albums = live)
            if (remoteOwn?.albums != mine.albums) {
                store.write(cfg.account, cfg.scope, dir, own, AlbumOrderSnapshotCodec.encode(mine))
            }
        }
    }

    private companion object {
        const val PREFIX = "order."
        @Suppress("unused") const val TAG = "KDriveAlbumOrder"
    }
}
