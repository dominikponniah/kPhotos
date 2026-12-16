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

import ch.eigerone.kphotos.data.cloud.CloudBackendException
import ch.eigerone.kphotos.data.cloud.CloudScope
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Where the library sits in kDrive: the drive and the parent folder the user chose. The backend's [CloudScope]
 * is "driveId:folderId". Photos go below the folder as YYYY/MM, and app metadata in ".kphotos".
 */
data class KDriveScope(val driveId: Long, val folderId: Long) {
    fun toCloudScope(): CloudScope = CloudScope("$driveId:$folderId")

    companion object {
        fun parse(scope: CloudScope): KDriveScope {
            val parts = scope.value.split(':')
            val drive = parts.getOrNull(0)?.toLongOrNull()
            val folder = parts.getOrNull(1)?.toLongOrNull()
            if (parts.size != 2 || drive == null || folder == null || drive <= 0 || folder <= 0) {
                throw CloudBackendException("not a kDrive scope")
            }
            return KDriveScope(drive, folder)
        }
    }
}

/** The shared JSON reader: kDrive adds fields over time, so unknown ones are ignored. */
internal val kDriveJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
}

@Serializable
internal class KError(
    val code: String? = null,
    val description: String? = null,
)

/** The envelope of every kDrive reply: result, data, and for lists a cursor. */
@Serializable
internal class KEnvelope<T>(
    val result: String? = null,
    val data: T? = null,
    val error: KError? = null,
    val cursor: String? = null,
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("response_at") val responseAt: Long? = null,
)

/** A file or directory as kDrive names it. Only the fields the app reads. */
@Serializable
internal class KFile(
    val id: Long,
    val name: String? = null,
    val type: String? = null,
    val size: Long? = null,
    @SerialName("mime_type") val mimeType: String? = null,
    @SerialName("created_at") val createdAt: Long? = null,
    @SerialName("last_modified_at") val lastModifiedAt: Long? = null,
    @SerialName("revised_at") val revisedAt: Long? = null,
    @SerialName("updated_at") val updatedAt: Long? = null,
    @SerialName("parent_id") val parentId: Long? = null,
    @SerialName("is_favorite") val isFavorite: Boolean? = null,
) {
    val isDirectory: Boolean get() = type == "dir"
}

@Serializable
internal class KSessionStart(
    val token: String? = null,
    @SerialName("upload_url") val uploadUrl: String? = null,
)

@Serializable
internal class KSessionFinish(
    val file: KFile? = null,
    val result: Boolean? = null,
    val message: String? = null,
)

@Serializable
internal class KActivity(
    val action: String? = null,
    @SerialName("file_id") val fileId: Long? = null,
    @SerialName("created_at") val createdAt: Long? = null,
)

/** A photo or video the kDrive listing found: [id] is the kDrive file id, [revision] changes when the file does. */
data class KDriveListedFile(
    val id: Long,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val captureTimeSec: Long,
    val revision: String,
    /** Null when kDrive did not say. */
    val isFavorite: Boolean? = null,
)

/** The content hash of a file, "xxh3:" and 16 hex digits. */
@Serializable
internal class KHash(val hash: String? = null)
