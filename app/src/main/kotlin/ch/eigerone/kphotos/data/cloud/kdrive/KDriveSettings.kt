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


package ch.eigerone.kphotos.data.cloud.kdrive

import ch.eigerone.kphotos.data.cloud.CloudAccountId
import ch.eigerone.kphotos.data.cloud.CloudScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.GeneralSecurityException
import java.util.Base64

/** The signed-in kDrive: which drive, and the folder photos are kept under. The token is not part of it. */
data class KDriveConfig(val driveId: Long, val folderId: Long, val folderName: String) {
    val account: CloudAccountId get() = CloudAccountId(KDriveAccountIds.PREFIX + driveId)
    val scope: CloudScope get() = KDriveScope(driveId, folderId).toCloudScope()
}

object KDriveAccountIds {
    /** Account ids of kDrive accounts start with this, so they never clash with a Proton user id. */
    const val PREFIX = "kdrive:"

    fun isKDrive(id: String): Boolean = id.startsWith(PREFIX)
}

/**
 * The kDrive sign-in: token (sealed with [cipher]), drive id and the chosen parent folder. [config] is null
 * when signed out, and also when a stored token cannot be opened any more (for example after the Keystore key was
 * lost on a restore): the user then signs in again. The token never appears in [config] and never leaves this class
 * except through [tokenFor], to the one account it belongs to.
 */
class KDriveSettings(
    private val store: KeyValueStore,
    private val cipher: SecretCipher,
) : KDriveTokenProvider {
    private val _config = MutableStateFlow(load())
    val config: StateFlow<KDriveConfig?> = _config.asStateFlow()

    @Synchronized
    fun signIn(token: String, config: KDriveConfig) {
        require(token.isNotBlank()) { "empty token" }
        store.putAll(
            mapOf(
                KEY_TOKEN to Base64.getEncoder().encodeToString(cipher.seal(token.trim().toByteArray(Charsets.UTF_8))),
                KEY_DRIVE to config.driveId.toString(),
                KEY_FOLDER to config.folderId.toString(),
                KEY_FOLDER_NAME to config.folderName,
            ),
        )
        _config.value = config
    }

    /** Moves the library to another parent folder of the same drive. */
    @Synchronized
    fun changeFolder(folderId: Long, folderName: String) {
        val current = _config.value ?: return
        val next = current.copy(folderId = folderId, folderName = folderName)
        store.putAll(mapOf(KEY_FOLDER to folderId.toString(), KEY_FOLDER_NAME to folderName))
        _config.value = next
    }

    @Synchronized
    fun signOut() {
        store.putAll(mapOf(KEY_TOKEN to null, KEY_DRIVE to null, KEY_FOLDER to null, KEY_FOLDER_NAME to null))
        _config.value = null
    }

    override suspend fun tokenFor(account: CloudAccountId): String? {
        val current = _config.value ?: return null
        if (account != current.account) return null
        return readToken()
    }

    private fun readToken(): String? {
        val sealed = store.get(KEY_TOKEN) ?: return null
        return try {
            String(cipher.open(Base64.getDecoder().decode(sealed)), Charsets.UTF_8)
        } catch (e: GeneralSecurityException) {
            null
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun load(): KDriveConfig? {
        val drive = store.get(KEY_DRIVE)?.toLongOrNull()
        val folder = store.get(KEY_FOLDER)?.toLongOrNull()
        if (drive == null || folder == null || store.get(KEY_TOKEN) == null) return null
        if (readToken() == null) {
            // The token cannot be opened: forget the sign-in instead of keeping an account nothing can use.
            store.putAll(mapOf(KEY_TOKEN to null, KEY_DRIVE to null, KEY_FOLDER to null, KEY_FOLDER_NAME to null))
            return null
        }
        return KDriveConfig(drive, folder, store.get(KEY_FOLDER_NAME).orEmpty())
    }

    private companion object {
        const val KEY_TOKEN = "token"
        const val KEY_DRIVE = "drive_id"
        const val KEY_FOLDER = "folder_id"
        const val KEY_FOLDER_NAME = "folder_name"
    }
}
