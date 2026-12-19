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

import ch.eigerone.kphotos.util.safeFileId
import android.content.Context
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import ch.eigerone.kphotos.crypto.DecryptPriority
import ch.eigerone.kphotos.crypto.DecryptPriorityContext
import ch.eigerone.kphotos.data.db.dao.AlbumPhotoMembershipDao
import ch.eigerone.kphotos.data.db.dao.PhotoListingDao
import ch.eigerone.kphotos.data.db.entity.PhotoListingEntity
import ch.eigerone.kphotos.data.localcrypto.CacheFiles
import ch.eigerone.kphotos.data.ml.VideoPreviewStore
import ch.eigerone.kphotos.data.preferences.SettingsKeys
import ch.eigerone.kphotos.data.preferences.settingsDataStore
import ch.eigerone.kphotos.util.DeviceHealthPolicy
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The file:// url of [fileName] in [cacheDir], fetching its bytes with [fetch] only when the file is missing
 * or empty. The bytes are written encrypted through a `thumb_dec_` work temp, which the temp sweep covers, so a
 * reader never sees a half-written thumbnail.
 */
internal suspend fun cachedThumbnailFile(cacheDir: File, fileName: String, linkId: String, fetch: suspend () -> ByteArray): String {
    val target = File(cacheDir, fileName)
    if (target.exists() && target.length() > 0) return "file://${target.absolutePath}"
    val bytes = fetch()
    try {
        ch.eigerone.kphotos.data.localcrypto.CacheFiles.write(target, bytes, tempPrefix = "thumb_dec_${safeFileId(linkId)}_")
    } catch (e: java.io.IOException) {
        // Another writer of the same thumbnail may have published it first.
        if (!(target.exists() && target.length() > 0)) throw e
    }
    return "file://${target.absolutePath}"
}
