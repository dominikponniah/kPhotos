/*
 * Photos for Proton
 * Copyright (C) 2026 Akoos <https://akoos.eu>
 *
 * Source:  https://github.com/gitakoos/proton-photos
 * Website: https://www.photosforproton.eu
 *
 * This file is part of Photos for Proton.
 *
 * Photos for Proton is free software: you can redistribute it and/or modify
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

package ch.eigerone.kphotos.data.mlsync

import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.datastore.preferences.core.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveBackend
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveConfig
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveHttpException
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveMetaFile
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveMetadataStore
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveSettings
import ch.eigerone.kphotos.data.preferences.SettingsKeys
import ch.eigerone.kphotos.data.preferences.settingsDataStore
import ch.eigerone.kphotos.util.SyncDiagnostics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import ch.eigerone.kphotos.domain.entity.UserId
import java.io.File
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** Outcome of an [MlDriveStore] call. No exception ever reaches the caller. */
sealed interface MlDriveResult<out T> {
    data class Ok<out T>(val value: T) : MlDriveResult<T>

    /** The Drive copy cannot be used on this device. Not produced for kDrive; kept for callers that handle it. */
    data object NotCapable : MlDriveResult<Nothing>

    /** The Drive data folder does not exist; only [MlDriveStore.folder] ever creates it. */
    data object FolderMissing : MlDriveResult<Nothing>

    /**
     * The file changed between the lookup and the upload: the revision compare-and-swap lost, another
     * upload of it was open, or the name appeared meanwhile. List again and retry later.
     */
    data object Conflict : MlDriveResult<Nothing>

    /** Anything else. [cause] is a class name or one of the constants below, never a message. */
    data class Failed(val cause: String) : MlDriveResult<Nothing> {
        companion object {
            /** A node of the wrong type (a file where a folder belongs, or the reverse) holds the name. */
            const val NAME_TAKEN = "NameTaken"

            /** Drive kept one or more of the files a trash asked for. */
            const val TRASH_REFUSED = "TrashRefused"

            /** The name is not one of this install's own file names. */
            const val FOREIGN_NAME = "ForeignName"

            /** The local file to upload does not exist. */
            const val NO_LOCAL_FILE = "NoLocalFile"

            /** The download arrived but could not be verified. */
            const val VERIFICATION_ISSUE = "VerificationIssue"
        }
    }
}

/** A Drive data folder. [nodeUid] is the kDrive folder id: never store it in sync_state or photo_listing. */
data class MlDriveFolder(val nodeUid: String)

/** A finished upload: the file's node, its new active revision, and whether the file was created. */
data class MlDriveUpload(val nodeUid: String, val revisionUid: String, val createdFile: Boolean)

/**
 * The signed-in user's kDrive copy of the app's own data, kept under the library's ".kphotos" folder in one
 * sub-folder per [DriveDataFolder]: the machine-learning data in "ML data", the labels in "Labels", and so on.
 *
 * Each install writes only its own files (named with its [deviceId], see [DriveDataFolder.deviceIdOf]) and
 * replaces them as new versions of the same file, so a name never changes; every install of the account can
 * list and download all of them. The sub-folders are created only by [folder] with `createIfMissing`, which
 * callers reach after the user agreed; every other call treats a missing folder as "nothing stored".
 *
 * Log lines carry class names, never names, paths or ids.
 */
@Singleton
class MlDriveStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: KDriveSettings,
    private val files: KDriveMetadataStore,
) {
    private val folderMutex = Mutex()
    private val uploadMutex = Mutex()
    private val deviceIdMutex = Mutex()
    private val knownFolders = HashMap<String, Long>()

    @Volatile
    private var cachedDeviceId: String? = null

    /** This device's model name, which another device shows next to this install's snapshots. */
    val deviceLabel: String
        get() = MlDriveNaming.deviceLabel(Build.MODEL)

    /**
     * This install's id, created the first time it is asked for and kept in
     * [SettingsKeys.ML_SYNC_DEVICE_ID] across sign-outs. A new one is made from the phone's Android id
     * ([stableDeviceId]), which stays the same across a reinstall of the app on the same phone, so a
     * reinstall writes on in its earlier files instead of leaving them behind next to a new set; an
     * install that already has an id keeps it. Throws the preferences store's IOException when the value
     * can be neither read nor written.
     */
    suspend fun deviceId(): String {
        cachedDeviceId?.let { return it }
        return deviceIdMutex.withLock {
            cachedDeviceId ?: run {
                val saved = context.settingsDataStore.edit { prefs ->
                    val stored = prefs[SettingsKeys.ML_SYNC_DEVICE_ID]
                    if (stored == null || !MlDriveNaming.isDeviceId(stored)) {
                        prefs[SettingsKeys.ML_SYNC_DEVICE_ID] = MlDriveNaming.stableDeviceId(
                            Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID),
                        )
                    }
                }[SettingsKeys.ML_SYNC_DEVICE_ID]
                checkNotNull(saved).also { cachedDeviceId = it }
            }
        }
    }

    /**
     * The [area] folder, or `Ok(null)` when it does not exist and [createIfMissing] is false. With
     * [createIfMissing], whichever of the two folders is missing is created.
     */
    suspend fun folder(
        userId: UserId,
        createIfMissing: Boolean,
        area: DriveDataFolder = DriveDataFolder.ML,
    ): MlDriveResult<MlDriveFolder?> = call("folder", userId) { cfg ->
        val id = areaFolder(cfg, area, createIfMissing)
        MlDriveResult.Ok(id?.let { MlDriveFolder(it.toString()) })
    }

    /** Every live file in the [area] folder, whatever its name, or an empty list when the folder does not exist. */
    suspend fun list(userId: UserId, area: DriveDataFolder = DriveDataFolder.ML): MlDriveResult<List<MlDriveFile>> =
        call("list", userId) { cfg ->
            val dir = areaFolder(cfg, area, create = false) ?: return@call MlDriveResult.Ok(emptyList())
            MlDriveResult.Ok(files.list(cfg.account, cfg.scope, dir, "").map { it.toMlFile() })
        }

    /**
     * Stores [localFile] as [name] in the [area] folder: a new file the first time, afterwards a new version of the
     * existing file. [name] must be one of this install's own file names, so one install never overwrites
     * another's file. Uploads run one at a time.
     */
    suspend fun upload(
        userId: UserId,
        name: String,
        localFile: File,
        mediaType: String,
        area: DriveDataFolder = DriveDataFolder.ML,
    ): MlDriveResult<MlDriveUpload> = call("upload", userId) { cfg ->
        if (area.deviceIdOf(name) != deviceId()) return@call MlDriveResult.Failed(MlDriveResult.Failed.FOREIGN_NAME)
        if (!localFile.isFile) return@call MlDriveResult.Failed(MlDriveResult.Failed.NO_LOCAL_FILE)
        uploadMutex.withLock {
            val dir = areaFolder(cfg, area, create = false) ?: return@call MlDriveResult.FolderMissing
            val existing = files.list(cfg.account, cfg.scope, dir, name).firstOrNull { it.name == name }
            val stored = uploadWithRetries(cfg, dir, name, localFile)
            MlDriveResult.Ok(MlDriveUpload(nodeUid = stored.toString(), revisionUid = stored.toString(), createdFile = existing == null))
        }
    }

    /**
     * An upload right after another one often fails at once with a network error and goes through when made again a
     * moment later, so it is sent again after a short wait each time.
     */
    private suspend fun uploadWithRetries(cfg: KDriveConfig, dir: Long, name: String, localFile: File): Long {
        var attempt = 0
        while (true) {
            try {
                files.writeFile(cfg.account, cfg.scope, dir, name, localFile)
                return files.list(cfg.account, cfg.scope, dir, name).firstOrNull { it.name == name }?.id
                    ?: throw IOException("the stored file is not listed")
            } catch (t: Throwable) {
                currentCoroutineContext().ensureActive()
                if (isConflict(t) || attempt >= UPLOAD_RETRY_WAITS_MS.size) throw t
                SyncDiagnostics.log("drive data: upload failed, trying again: ${t.javaClass.simpleName}")
                delay(UPLOAD_RETRY_WAITS_MS[attempt++])
            }
        }
    }

    /** Moves the files [nodeUids] (ones [list] returned) to the kDrive trash. Ok when every one went, or was gone already. */
    suspend fun trash(userId: UserId, nodeUids: List<String>): MlDriveResult<Unit> = call("trash", userId) { cfg ->
        if (nodeUids.isEmpty()) return@call MlDriveResult.Ok(Unit)
        val ids = nodeUids.mapNotNull { it.toLongOrNull() }
        if (ids.size != nodeUids.size) return@call MlDriveResult.Failed(MlDriveResult.Failed.TRASH_REFUSED)
        val gone = files.trash(cfg.account, cfg.scope, ids)
        if (gone.size == ids.size) MlDriveResult.Ok(Unit) else MlDriveResult.Failed(MlDriveResult.Failed.TRASH_REFUSED)
    }

    /**
     * Downloads the file [revisionUid] (an [MlDriveFile.activeRevisionUid], here the file id) into [destFile], which is
     * replaced only after the whole file arrived.
     */
    suspend fun download(userId: UserId, revisionUid: String, destFile: File): MlDriveResult<Unit> =
        call("download", userId) { cfg ->
            val id = revisionUid.toLongOrNull() ?: return@call MlDriveResult.Failed(MlDriveResult.Failed.VERIFICATION_ISSUE)
            files.download(cfg.account, cfg.scope, id, destFile)
            MlDriveResult.Ok(Unit)
        }

    /** The sub-folder for [area], through the ids found before while they still hold. */
    private suspend fun areaFolder(cfg: KDriveConfig, area: DriveDataFolder, create: Boolean): Long? =
        folderMutex.withLock {
            val key = "${cfg.driveId}:${cfg.folderId}:${area.name}"
            knownFolders[key]?.let { return@withLock it }
            val base = files.ensureDirectory(cfg.account, cfg.scope, cfg.folderId, KDriveBackend.METADATA_DIR, create) ?: return@withLock null
            val dir = files.ensureDirectory(cfg.account, cfg.scope, base, area.folderName, create) ?: return@withLock null
            dir.also { knownFolders[key] = it }
        }

    /** Runs [block] for the signed-in kDrive account [userId] off the main thread and folds every failure into a result. */
    private suspend fun <T> call(operation: String, userId: UserId, block: suspend (KDriveConfig) -> MlDriveResult<T>): MlDriveResult<T> =
        withContext(Dispatchers.IO) {
            val cfg = settings.config.value?.takeIf { it.account.value == userId.id } ?: return@withContext MlDriveResult.NotCapable
            try {
                block(cfg)
            } catch (t: Throwable) {
                ensureActive()
                // Class names only, so the line is safe in a shared diagnostics log.
                SyncDiagnostics.log("drive data: $operation failed: ${t.javaClass.simpleName}")
                if (t is Error && t !is AssertionError) throw t
                knownFolders.clear()
                if (isConflict(t)) MlDriveResult.Conflict else MlDriveResult.Failed(t.javaClass.simpleName.take(MAX_NAME_LENGTH))
            }
        }

    private fun isConflict(t: Throwable) = t is KDriveHttpException && t.status == HTTP_CONFLICT

    private fun KDriveMetaFile.toMlFile() = MlDriveFile(
        nodeUid = id.toString(),
        name = name,
        sizeBytes = sizeBytes,
        activeRevisionUid = id.toString(),
        serverModifiedAtMs = modifiedSec * 1000L,
        serverCreatedAtMs = createdSec * 1000L,
        claimedModifiedAtMs = modifiedSec.takeIf { it > 0L }?.times(1000L),
    )

    private companion object {
        /** The waits before an upload that failed with a network error is made again, one per further try. */
        val UPLOAD_RETRY_WAITS_MS = longArrayOf(2_000L, 5_000L)
        const val MAX_NAME_LENGTH = 80
        const val HTTP_CONFLICT = 409
    }
}
