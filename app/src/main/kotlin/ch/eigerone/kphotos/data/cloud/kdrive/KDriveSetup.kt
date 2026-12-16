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
import ch.eigerone.kphotos.data.cloud.CloudBackendException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** What the sign-in screen shows about a drive. */
data class KDriveInfo(val id: Long, val name: String)

/** A folder the user can pick as the parent of the photo library. */
data class KDriveFolder(val id: Long, val name: String)

@Serializable
internal class KDriveDto(val id: Long, val name: String? = null)

@Serializable
private class KCreateDirectory(val name: String)

/**
 * The calls the sign-in screen makes before any account is stored: check the drive, list folders, create a folder.
 * It uses the candidate [token], which is only held for these calls (the caller stores it after a successful check).
 */
class KDriveSetup(private val client: OkHttpClient, private val baseUrl: String = KDriveApi.DEFAULT_BASE_URL) {
    private fun apiFor(driveId: Long, token: String) =
        KDriveApi(client, { account -> if (account == accountOf(driveId)) token else null }, baseUrl.toHttpUrl())

    private fun accountOf(driveId: Long) = CloudAccountId(KDriveAccountIds.PREFIX + driveId)

    /** Confirms that [token] can open the drive; throws [ch.eigerone.kphotos.data.cloud.CloudAuthException] for a bad token. */
    suspend fun checkDrive(driveId: Long, token: String): KDriveInfo {
        val api = apiFor(driveId, token)
        val url = api.baseUrl.newBuilder().addPathSegments("2/drive/$driveId").build()
        val reply = api.getJson(accountOf(driveId), url) { kDriveJson.decodeFromString<KEnvelope<KDriveDto>>(it) }
        requireSuccess(reply.result, reply.error, "drive check")
        val data = reply.data ?: throw CloudBackendException("kDrive returned no drive")
        return KDriveInfo(data.id, data.name.orEmpty())
    }

    /** The folders directly inside [parentId] (1 is the drive root), sorted by name. */
    suspend fun listFolders(driveId: Long, token: String, parentId: Long): List<KDriveFolder> {
        val api = apiFor(driveId, token)
        val folders = ArrayList<KDriveFolder>()
        var cursor: String? = null
        do {
            val url = api.baseUrl.newBuilder()
                .addPathSegments("3/drive/$driveId/files/$parentId/files")
                .addQueryParameter("limit", "200")
                .addQueryParameter("type[]", "dir")
                .apply { cursor?.let { addQueryParameter("cursor", it) } }
                .build()
            val page = api.getJson(accountOf(driveId), url) { kDriveJson.decodeFromString<KEnvelope<List<KFile>>>(it) }
            requireSuccess(page.result, page.error, "folder list")
            // The "type" filter is not relied on: only directories are kept.
            page.data.orEmpty().filter { it.isDirectory }.forEach { folders += KDriveFolder(it.id, it.name.orEmpty()) }
            if (page.hasMore && page.cursor == null) throw CloudBackendException("kDrive folder list was cut off")
            cursor = if (page.hasMore) page.cursor else null
        } while (cursor != null)
        return folders.sortedBy { it.name.lowercase() }
    }

    /** Creates a folder named [name] inside [parentId] and returns it. */
    suspend fun createFolder(driveId: Long, token: String, parentId: Long, name: String): KDriveFolder {
        require(name.isNotBlank()) { "empty folder name" }
        val api = apiFor(driveId, token)
        val url = api.baseUrl.newBuilder().addPathSegments("3/drive/$driveId/files/$parentId/directory").build()
        val body = kDriveJson.encodeToString(KCreateDirectory(name.trim()))
        val created = api.send(
            accountOf(driveId),
            // A repeated create could make a second folder, so only a refusal (429) is repeated.
            KDriveRetry.REFUSED_ONLY,
            { Request.Builder().url(url).post(body.toRequestBody("application/json".toMediaType())).build() },
        ) { kDriveJson.decodeFromString<KEnvelope<KFile>>(it.text()) }
        requireSuccess(created.result, created.error, "folder create")
        val file = created.data ?: throw CloudBackendException("kDrive returned no folder")
        return KDriveFolder(file.id, file.name ?: name.trim())
    }
}
