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


package ch.eigerone.kphotos.data.repository.drive

import android.content.Context
import android.util.Log
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import ch.eigerone.kphotos.data.db.AppDatabase
import ch.eigerone.kphotos.data.db.dao.AlbumPhotoMembershipDao
import ch.eigerone.kphotos.data.db.dao.CloudAlbumDao
import ch.eigerone.kphotos.data.db.dao.ListingSweepSnapshotDao
import ch.eigerone.kphotos.data.db.dao.PhotoListingDao
import ch.eigerone.kphotos.data.db.entity.AlbumPhotoMembershipEntity
import ch.eigerone.kphotos.data.db.entity.PhotoListingDisplayRow
import ch.eigerone.kphotos.data.db.entity.keepingGpsCheckOf
import ch.eigerone.kphotos.data.db.entity.toCloudPhotos
import ch.eigerone.kphotos.data.preferences.SettingsKeys
import ch.eigerone.kphotos.data.preferences.settingsDataStore
import ch.eigerone.kphotos.domain.entity.CloudPhoto
import ch.eigerone.kphotos.domain.entity.DriveNotFoundException
import ch.eigerone.kphotos.util.FreshQueryGate
import ch.eigerone.kphotos.util.combineSqlChunks
import ch.eigerone.kphotos.util.flatMapSqlChunks
import ch.eigerone.kphotos.util.forEachSqlChunk
import ch.eigerone.kphotos.util.retryBackoffMs
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Wait after a change before the listing is read again, so the several writes one step of a refresh
 *  or a backup makes land in one read. The sync-row copy waits as long. */
internal const val CLOUD_LISTING_SETTLE_MS = 250L

/**
 * Shortest pause between the end of one change-driven read of the listing and the start of the next.
 * A read of a large library can take longer than this, so the pause runs from the end of the read
 * rather than its start: however fast the table is written, there is an idle gap between two
 * whole-library reads.
 */
internal const val CLOUD_LISTING_MIN_INTERVAL_MS = 1_000L

/** How long the listing outlives its last collector, so moving between screens reuses it instead of
 *  reading again. After that it is dropped. The gallery feed keeps the same window. */
internal const val CLOUD_LISTING_STOP_TIMEOUT_MS = 5_000L

/**
 * The listing copies behind [PhotoStreamService.observeCloudPhotos], one per user, each shared by
 * every collector of that user through one StateFlow.
 *
 * [changes] signals a write to the table and also emits once as soon as it listens, the way Room's
 * invalidation flow does; [read] loads one user's listing. The first read runs as soon as the
 * listener is in place. After that a burst of writes settles into one read, a change-driven read
 * starts [CLOUD_LISTING_MIN_INTERVAL_MS] after the previous read ended at the earliest, and a write
 * landing during a read is always read afterwards. Reads never overlap, a re-read equal to the held
 * copy does not reach collectors again, and a failed read keeps the held copy and is retried after a
 * pause. The copy is dropped [CLOUD_LISTING_STOP_TIMEOUT_MS] after the last collector leaves.
 */
internal class CloudListingSource<T : Any>(
    private val scope: CoroutineScope,
    private val changes: () -> Flow<Unit>,
    private val read: suspend (userId: String) -> T,
    private val onReadFailure: (Throwable) -> Unit = {},
) {
    private val users = ConcurrentHashMap<String, UserListing>()

    /** [userId]'s listing, kept current as the table changes. A new collector gets the copy already
     *  held at once, which can trail a write still settling. */
    fun observe(userId: String): Flow<T> = users.computeIfAbsent(userId) { UserListing(it) }.shared

    private inner class UserListing(userId: String) {
        private val gate = FreshQueryGate(scope) { read(userId) }

        private val latest: StateFlow<T?> = channelFlow<T> {
            // Subscribed before the first read can finish, so no result is missed.
            launch(start = CoroutineStart.UNDISPATCHED) { gate.results.collect { send(it) } }
            val pending = Channel<Unit>(Channel.CONFLATED)
            launch {
                flow { emitAll(changes()) }
                    .retryWhen { cause, attempt ->
                        // A write made while nothing listens goes unsignalled, so read what the
                        // table holds now and listen again after a pause.
                        onReadFailure(cause)
                        pending.trySend(Unit)
                        delay(retryBackoffMs(attempt))
                        true
                    }
                    .collect { pending.trySend(Unit) }
            }
            // Runs from the end of each read for the minimum interval; null until the first.
            var interval: Job? = null
            var failedReads = 0L
            while (true) {
                pending.receive()
                // The first signal means the listener is in place, so the first read runs at once.
                if (interval != null) {
                    delay(CLOUD_LISTING_SETTLE_MS)
                    interval.join()
                    // A write signalled before the read begins is in what the read sees.
                    pending.tryReceive()
                }
                try {
                    gate.fresh()
                    failedReads = 0L
                } catch (e: Throwable) {
                    // Out of memory is no failure to retry: the next whole read would run out again.
                    if (e is VirtualMachineError || e is kotlinx.coroutines.CancellationException) throw e
                    ensureActive()
                    onReadFailure(e)
                    val pauseMs = retryBackoffMs(failedReads++)
                    launch {
                        delay(pauseMs)
                        pending.trySend(Unit)
                    }
                }
                interval = launch { delay(CLOUD_LISTING_MIN_INTERVAL_MS) }
            }
        }.stateIn(
            scope,
            SharingStarted.WhileSubscribed(CLOUD_LISTING_STOP_TIMEOUT_MS, replayExpirationMillis = 0L),
            null,
        )

        val shared: Flow<T> = latest.filterNotNull()
    }
}
