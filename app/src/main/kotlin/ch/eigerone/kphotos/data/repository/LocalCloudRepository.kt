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
import ch.eigerone.kphotos.data.db.dao.AlbumPhotoMembershipDao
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
) {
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

    private companion object {
        const val TAG = "LocalCloudRepository"
    }
}
