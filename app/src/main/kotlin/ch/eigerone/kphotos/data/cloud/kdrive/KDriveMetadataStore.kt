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
import ch.eigerone.kphotos.data.cloud.CloudScope
import kotlinx.serialization.encodeToString
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import javax.inject.Inject

/** A small file in the ".kphotos" folder, with the size and times kDrive reports (epoch seconds, 0 when unknown). */
data class KDriveMetaFile(val id: Long, val name: String, val sizeBytes: Long = 0L, val modifiedSec: Long = 0L, val createdSec: Long = 0L)

@Serializable
private class KMakeDirectory(val name: String)

/**
 * Reads and writes the app's own small files in the library's ".kphotos" folder (albums today). Every call
 * names the account and scope, so it works for whichever drive is signed in.
 */
class KDriveMetadataStore @Inject constructor(private val api: KDriveApi, private val backend: KDriveBackend) {

    /** The id of ".kphotos" below the library folder; it is created when missing. */
    suspend fun directory(account: CloudAccountId, scope: CloudScope): Long {
        val s = KDriveScope.parse(scope)
        return ensureDirectory(account, scope, s.folderId, KDriveBackend.METADATA_DIR, create = true)
            ?: throw CloudBackendException("kDrive has no metadata folder")
    }

    /**
     * The folder [name] inside [parentId], or null when it is missing and [create] is false. With [create] a missing
     * one is made; a folder another device made in the meantime is found again.
     */
    suspend fun ensureDirectory(account: CloudAccountId, scope: CloudScope, parentId: Long, name: String, create: Boolean): Long? {
        val s = KDriveScope.parse(scope)
        require(parentId > 0) { "not a kDrive folder id" }
        findDirectory(account, s, parentId, name)?.let { return it }
        if (!create) return null
        val url = api.baseUrl.newBuilder().addPathSegments("3/drive/${s.driveId}/files/$parentId/directory").build()
        val body = kDriveJson.encodeToString(KMakeDirectory(name)).toRequestBody(JSON)
        return try {
            val reply = api.send(account, KDriveRetry.REFUSED_ONLY, { Request.Builder().url(url).post(body).build() }) {
                kDriveJson.decodeFromString<KEnvelope<KFile>>(it.text())
            }
            requireSuccess(reply.result, reply.error, "metadata folder")
            reply.data?.id ?: throw CloudBackendException("kDrive returned no folder")
        } catch (e: KDriveHttpException) {
            // Another device made it first.
            if (e.apiCode == "destination_already_exists") findDirectory(account, s, parentId, name) ?: throw e else throw e
        }
    }

    private suspend fun findDirectory(account: CloudAccountId, s: KDriveScope, parentId: Long, name: String): Long? =
        children(account, s, parentId, dirsOnly = true).firstOrNull { it.isDirectory && it.name == name }?.id

    /** The files in [dirId] whose name starts with [prefix]. */
    suspend fun list(account: CloudAccountId, scope: CloudScope, dirId: Long, prefix: String): List<KDriveMetaFile> {
        val s = KDriveScope.parse(scope)
        return children(account, s, dirId, dirsOnly = false)
            .filter { !it.isDirectory && it.name?.startsWith(prefix) == true }
            .map { KDriveMetaFile(it.id, it.name.orEmpty(), it.size ?: 0L, it.lastModifiedAt ?: 0L, it.createdAt ?: 0L) }
    }

    /** The content of file [fileId]. The files are small, so they are read whole. */
    suspend fun read(account: CloudAccountId, scope: CloudScope, fileId: Long): ByteArray {
        val s = KDriveScope.parse(scope)
        require(fileId > 0) { "not a kDrive file id" }
        val url = api.baseUrl.newBuilder().addPathSegments("2/drive/${s.driveId}/files/$fileId/download").build()
        return api.send(account, KDriveRetry.ANY, { Request.Builder().url(url).get().build() }) {
            it.body?.bytes() ?: throw CloudBackendException("kDrive sent no content")
        }
    }

    /** Writes [bytes] as [name] in [dirId]; a file of that name gets a new version, so the id stays. */
    suspend fun write(account: CloudAccountId, scope: CloudScope, dirId: Long, name: String, bytes: ByteArray) {
        val s = KDriveScope.parse(scope)
        require(dirId > 0) { "not a kDrive folder id" }
        val url = api.baseUrl.newBuilder()
            .addPathSegments("3/drive/${s.driveId}/upload")
            .addQueryParameter("total_size", bytes.size.toString())
            .addQueryParameter("file_name", name)
            .addQueryParameter("directory_id", dirId.toString())
            .addQueryParameter("conflict", "version")
            .build()
        val body = bytes.toRequestBody(OCTET)
        // The same bytes written twice are the same file, so a repeat after a network error is safe.
        val reply = api.send(account, KDriveRetry.ANY, { Request.Builder().url(url).post(body).build() }) {
            kDriveJson.decodeFromString<KEnvelope<KFile>>(it.text())
        }
        requireSuccess(reply.result, reply.error, "metadata write")
    }

    /** Stores the device file [file] as [name] in [dirId] (new version when the name exists); large files go in chunks. */
    suspend fun writeFile(account: CloudAccountId, scope: CloudScope, dirId: Long, name: String, file: java.io.File) {
        backend.putFile(account, scope, dirId, name, file)
    }

    /** Copies file [fileId] into [dest], through a partial file so [dest] is only replaced by a complete download. */
    suspend fun download(account: CloudAccountId, scope: CloudScope, fileId: Long, dest: java.io.File) {
        require(fileId > 0) { "not a kDrive file id" }
        val partial = java.io.File(dest.absoluteFile.parentFile, dest.name + ".part")
        dest.absoluteFile.parentFile?.mkdirs()
        backend.downloadToFile(account, scope, fileId.toString(), partial, null, 0L)
        java.nio.file.Files.move(partial.toPath(), dest.absoluteFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
    }

    /** Moves the files to the kDrive trash; returns the ids that went. */
    suspend fun trash(account: CloudAccountId, scope: CloudScope, fileIds: List<Long>): Set<String> =
        backend.trash(account, scope, fileIds.map { it.toString() }) { }

    private suspend fun children(account: CloudAccountId, s: KDriveScope, dirId: Long, dirsOnly: Boolean): List<KFile> {
        val out = ArrayList<KFile>()
        var cursor: String? = null
        do {
            val url: HttpUrl = api.baseUrl.newBuilder()
                .addPathSegments("3/drive/${s.driveId}/files/$dirId/files")
                .addQueryParameter("limit", "1000")
                .apply {
                    if (dirsOnly) addQueryParameter("type[]", "dir")
                    cursor?.let { addQueryParameter("cursor", it) }
                }
                .build()
            val page = api.getJson(account, url) { kDriveJson.decodeFromString<KEnvelope<List<KFile>>>(it) }
            requireSuccess(page.result, page.error, "metadata list")
            out += page.data.orEmpty()
            if (page.hasMore && page.cursor == null) throw CloudBackendException("kDrive listing was cut off")
            cursor = if (page.hasMore) page.cursor else null
        } while (cursor != null)
        return out
    }

    private companion object {
        val JSON = "application/json".toMediaType()
        val OCTET = "application/octet-stream".toMediaType()
    }
}
