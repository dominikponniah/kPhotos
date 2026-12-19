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
import ch.eigerone.kphotos.data.cloud.CloudBackend
import ch.eigerone.kphotos.data.cloud.CloudBackendException
import ch.eigerone.kphotos.data.cloud.CloudBackendId
import ch.eigerone.kphotos.data.cloud.CloudChangeBatch
import ch.eigerone.kphotos.data.cloud.CloudListedPhoto
import ch.eigerone.kphotos.data.cloud.CloudScope
import ch.eigerone.kphotos.data.cloud.CloudThumbnailMissingException
import ch.eigerone.kphotos.data.cloud.CloudThumbnailSize
import ch.eigerone.kphotos.data.cloud.CloudUploadRequest
import ch.eigerone.kphotos.data.cloud.CloudUploadResult
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.time.ZoneOffset

/**
 * The Infomaniak kDrive implementation of [CloudBackend], against the public kDrive API (OpenAPI spec 3.x/2.x
 * paths as the spec names them). Account id keys the token ([KDriveTokenProvider]); scope is a [KDriveScope].
 *
 * Choices worth knowing:
 * - Photos are uploaded as plain files below the chosen folder in YYYY/MM (kDrive creates the sub-folders from
 *   directory_path). Nothing is encrypted.
 * - Uploads use conflict=rename so two different photos with the same name never overwrite each other. Skipping
 *   a photo already uploaded is the app's job (its local ledger): kDrive hashes files with XXH3 and the app holds
 *   SHA-1, so [findUploaded] cannot compare content and returns nothing.
 * - Chunk and file hashes are not sent (optional in the API); the finished file's size is checked instead.
 * - The timeline is built by listing folders one level at a time, since listing the drive root with depth
 *   unlimited is refused by kDrive. The ".kphotos" folder (app metadata) is skipped.
 */
class KDriveBackend(
    private val api: KDriveApi,
    private val source: KDriveUploadSource,
    private val chunkSize: Int = DEFAULT_CHUNK_SIZE,
) : CloudBackend {

    override val id: CloudBackendId = CloudBackendId.KDRIVE

    override suspend fun listTimeline(account: CloudAccountId, scope: CloudScope): List<CloudListedPhoto> =
        listFiles(account, scope).map { CloudListedPhoto(it.id.toString(), it.captureTimeSec) }

    /** Every photo and video below the scope folder, with what the timeline table keeps about it. */
    suspend fun listFiles(account: CloudAccountId, scope: CloudScope): List<KDriveListedFile> {
        val s = KDriveScope.parse(scope)
        val photos = ArrayList<KDriveListedFile>()
        val pending = ArrayDeque<Long>().apply { add(s.folderId) }
        while (pending.isNotEmpty()) {
            val dir = pending.removeFirst()
            var cursor: String? = null
            do {
                val page = api.getJson(account, childrenUrl(s, dir, cursor)) {
                    kDriveJson.decodeFromString<KEnvelope<List<KFile>>>(it)
                }
                requireSuccess(page.result, page.error, "listing")
                for (file in page.data.orEmpty()) {
                    when {
                        file.isDirectory -> if (file.name != METADATA_DIR) pending.add(file.id)
                        isMedia(file) -> photos += KDriveListedFile(
                            id = file.id,
                            name = file.name.orEmpty(),
                            mimeType = file.mimeType ?: mimeFromName(file.name),
                            sizeBytes = file.size ?: 0L,
                            captureTimeSec = file.lastModifiedAt ?: file.createdAt ?: 0L,
                            revision = (file.lastModifiedAt ?: file.updatedAt ?: file.createdAt ?: 0L).toString(),
                            isFavorite = file.isFavorite,
                        )
                    }
                }
                if (page.hasMore && page.cursor == null) throw CloudBackendException("kDrive listing was cut off")
                cursor = if (page.hasMore) page.cursor else null
            } while (cursor != null)
        }
        return photos
    }

    override suspend fun thumbnail(
        account: CloudAccountId,
        scope: CloudScope,
        nodeId: String,
        size: CloudThumbnailSize,
    ): ByteArray {
        val s = KDriveScope.parse(scope)
        val px = when (size) {
            CloudThumbnailSize.SMALL -> SMALL_THUMBNAIL_PX
            CloudThumbnailSize.LARGE -> LARGE_THUMBNAIL_PX
        }.toString()
        val url = api.baseUrl.newBuilder()
            .addPathSegments("2/drive/${s.driveId}/files/${nodeSegment(nodeId)}/thumbnail")
            .addQueryParameter("width", px)
            .addQueryParameter("height", px)
            .build()
        return try {
            api.send(account, KDriveRetry.ANY, { Request.Builder().url(url).get().build() }) { response ->
                val type = response.body?.contentType()?.toString().orEmpty()
                val bytes = response.body?.bytes() ?: ByteArray(0)
                if (bytes.isEmpty() || !type.startsWith("image/")) throw CloudThumbnailMissingException("kDrive sent no thumbnail")
                bytes
            }
        } catch (e: KDriveHttpException) {
            if (e.isNotFound) throw CloudThumbnailMissingException("kDrive has no thumbnail for $nodeId") else throw e
        }
    }

    override suspend fun upload(account: CloudAccountId, scope: CloudScope, request: CloudUploadRequest): CloudUploadResult {
        val s = KDriveScope.parse(scope)
        val directory = directoryPathOf(request.capturedAt)
        val total = request.fileSize
        if (total < 0) throw CloudBackendException("negative file size")
        val file = try {
            source.open(request.uploadUri).use { input ->
                val target = UploadTarget(s.folderId, directory, "rename")
                if (total <= chunkSize) uploadDirect(account, s, request, target, input) else uploadInChunks(account, s, request, target, input)
            }
        } catch (e: IOException) {
            throw CloudBackendException("cannot read the file to upload", e)
        }
        request.onProgress?.invoke(total, total)
        return CloudUploadResult(
            nodeId = file.id.toString(),
            revisionId = (file.revisedAt ?: file.updatedAt ?: file.lastModifiedAt ?: 0L).toString(),
        )
    }

    /** Where an upload goes and what happens when the name is taken. */
    private class UploadTarget(val directoryId: Long, val directoryPath: String?, val conflict: String)

    /**
     * Stores the device file [file] as [name] in the folder [directoryId], for the app's own small files: a file
     * of that name gets a new version, so its id stays. Large files go in chunks like a photo does.
     */
    suspend fun putFile(account: CloudAccountId, scope: CloudScope, directoryId: Long, name: String, file: File): KDriveListedFile {
        val s = KDriveScope.parse(scope)
        require(directoryId > 0) { "not a kDrive folder id" }
        val total = file.length()
        val request = CloudUploadRequest(
            uploadUri = file.toURI().toString(), name = name, mediaType = "application/octet-stream", fileSize = total,
            capturedAt = null, livePhotoMainNodeId = null, tagIds = emptyList(), extraMetadata = emptyMap(),
            thumbnails = emptyMap(), sha1 = ByteArray(0),
        )
        val target = UploadTarget(directoryId, null, "version")
        val stored = try {
            file.inputStream().use { input ->
                if (total <= chunkSize) uploadDirect(account, s, request, target, input) else uploadInChunks(account, s, request, target, input)
            }
        } catch (e: IOException) {
            throw CloudBackendException("cannot read the file to upload", e)
        }
        return KDriveListedFile(
            id = stored.id, name = stored.name.orEmpty(), mimeType = stored.mimeType.orEmpty(), sizeBytes = stored.size ?: total,
            captureTimeSec = stored.lastModifiedAt ?: 0L, revision = (stored.revisedAt ?: stored.updatedAt ?: 0L).toString(),
        )
    }

    private suspend fun uploadDirect(
        account: CloudAccountId,
        s: KDriveScope,
        request: CloudUploadRequest,
        target: UploadTarget,
        input: InputStream,
    ): KFile {
        val bytes = readExactly(input, request.fileSize.toInt())
        request.onRead?.invoke(bytes.size.toLong(), request.fileSize)
        val url = api.baseUrl.newBuilder()
            .addPathSegments("3/drive/${s.driveId}/upload")
            .addQueryParameter("total_size", request.fileSize.toString())
            .addQueryParameter("file_name", request.name)
            .addQueryParameter("directory_id", target.directoryId.toString())
            .apply { target.directoryPath?.let { addQueryParameter("directory_path", it) } }
            .addQueryParameter("conflict", target.conflict)
            .apply { dates(request.capturedAt).forEach { (k, v) -> addQueryParameter(k, v) } }
            .build()
        val body = bytes.toRequestBody(OCTET_STREAM)
        val reply = api.send(account, KDriveRetry.REFUSED_ONLY, { Request.Builder().url(url).post(body).build() }) {
            kDriveJson.decodeFromString<KEnvelope<KFile>>(it.text())
        }
        requireSuccess(reply.result, reply.error, "upload")
        return reply.data ?: throw CloudBackendException("kDrive named no file for the upload")
    }

    private suspend fun uploadInChunks(
        account: CloudAccountId,
        s: KDriveScope,
        request: CloudUploadRequest,
        target: UploadTarget,
        input: InputStream,
    ): KFile {
        val total = request.fileSize
        val chunks = ((total + chunkSize - 1) / chunkSize).toInt()
        val startBody = buildString {
            append('{')
            append("\"conflict\":${jsonString(target.conflict)},")
            append("\"directory_id\":${target.directoryId},")
            target.directoryPath?.let { append("\"directory_path\":${jsonString(it)},") }
            append("\"file_name\":${jsonString(request.name)},")
            dates(request.capturedAt).forEach { (k, v) -> append("\"$k\":$v,") }
            append("\"total_chunks\":$chunks,")
            append("\"total_size\":$total")
            append('}')
        }.toRequestBody(JSON)
        val startUrl = api.baseUrl.newBuilder().addPathSegments("3/drive/${s.driveId}/upload/session/start").build()
        val start = api.send(account, KDriveRetry.REFUSED_ONLY, { Request.Builder().url(startUrl).post(startBody).build() }) {
            kDriveJson.decodeFromString<KEnvelope<KSessionStart>>(it.text())
        }
        requireSuccess(start.result, start.error, "upload session")
        val token = start.data?.token ?: throw CloudBackendException("kDrive opened no upload session")
        val uploadBase = start.data.uploadUrl?.let { raw ->
            raw.toHttpUrlOrNull()?.takeIf { api.isTrustedHost(it) } ?: throw CloudBackendException("kDrive named an untrusted upload host")
        } ?: api.baseUrl
        try {
            var sent = 0L
            for (number in 1..chunks) {
                val length = minOf(chunkSize.toLong(), total - sent).toInt()
                val bytes = readExactly(input, length)
                request.onRead?.invoke(sent + length, total)
                val chunkUrl = uploadBase.newBuilder()
                    .addPathSegments("3/drive/${s.driveId}/upload/session/$token/chunk")
                    .addQueryParameter("chunk_number", number.toString())
                    .addQueryParameter("chunk_size", length.toString())
                    .build()
                val body = bytes.toRequestBody(OCTET_STREAM)
                val reply = api.send(account, KDriveRetry.ANY, { Request.Builder().url(chunkUrl).post(body).build() }) {
                    kDriveJson.decodeFromString<KEnvelope<kotlinx.serialization.json.JsonElement>>(it.text())
                }
                requireSuccess(reply.result, reply.error, "upload chunk $number")
                sent += length
                request.onProgress?.invoke(sent, total)
            }
            val finishUrl = api.baseUrl.newBuilder().addPathSegments("3/drive/${s.driveId}/upload/session/$token/finish").build()
            val empty = ByteArray(0).toRequestBody(JSON)
            val finish = api.send(account, KDriveRetry.REFUSED_ONLY, { Request.Builder().url(finishUrl).post(empty).build() }) {
                kDriveJson.decodeFromString<KEnvelope<KSessionFinish>>(it.text())
            }
            requireSuccess(finish.result, finish.error, "closing the upload")
            if (finish.data?.result == false) throw CloudBackendException("kDrive did not commit the upload: ${finish.data.message}")
            val file = finish.data?.file ?: throw CloudBackendException("kDrive named no file for the upload")
            if (file.size != null && file.size != total) throw CloudBackendException("kDrive stored ${file.size} bytes, expected $total")
            return file
        } catch (e: Throwable) {
            withContext(NonCancellable) { cancelSession(account, s, token) }
            throw e
        }
    }

    private suspend fun cancelSession(account: CloudAccountId, s: KDriveScope, token: String) {
        val url = api.baseUrl.newBuilder().addPathSegments("3/drive/${s.driveId}/upload/session/$token").build()
        runCatching { api.send(account, KDriveRetry.ANY, { Request.Builder().url(url).delete().build() }) { } }
    }

    /** kDrive hashes content with XXH3 while the app holds SHA-1, so there is nothing to compare. */
    override suspend fun findUploaded(account: CloudAccountId, scope: CloudScope, name: String, sha1: ByteArray): List<CloudUploadResult> =
        emptyList()

    override suspend fun downloadToFile(
        account: CloudAccountId,
        scope: CloudScope,
        nodeId: String,
        dest: File,
        onProgress: ((doneBytes: Long, totalBytes: Long) -> Unit)?,
        fallbackTotal: Long,
    ): Long {
        val s = KDriveScope.parse(scope)
        val url = api.baseUrl.newBuilder().addPathSegments("2/drive/${s.driveId}/files/${nodeSegment(nodeId)}/download").build()
        try {
            return api.send(account, KDriveRetry.ANY, { Request.Builder().url(url).get().build() }) { response ->
                val body = response.body ?: throw CloudBackendException("kDrive sent no content")
                val expected = body.contentLength().takeIf { it > 0 } ?: fallbackTotal
                var done = 0L
                val buffer = ByteArray(COPY_BUFFER)
                dest.outputStream().use { out ->
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            onProgress?.invoke(done, if (expected > 0) expected else done)
                        }
                    }
                }
                if (expected > 0 && done != expected) throw CloudBackendException("download incomplete: $done of $expected bytes")
                done
            }
        } catch (e: Throwable) {
            dest.delete()
            if (e is IOException) throw CloudBackendException("download failed", e)
            throw e
        }
    }

    override suspend fun trash(account: CloudAccountId, scope: CloudScope, nodeIds: List<String>, onDone: (String) -> Unit): Set<String> {
        val s = KDriveScope.parse(scope)
        return deleteEach(account, nodeIds, onDone) { id -> "2/drive/${s.driveId}/files/${nodeSegment(id)}" }
    }

    override suspend fun deleteForever(account: CloudAccountId, scope: CloudScope, nodeIds: List<String>, onDone: (String) -> Unit): Set<String> {
        val s = KDriveScope.parse(scope)
        return deleteEach(account, nodeIds, onDone) { id -> "2/drive/${s.driveId}/trash/${nodeSegment(id)}" }
    }

    private suspend fun deleteEach(
        account: CloudAccountId,
        nodeIds: List<String>,
        onDone: (String) -> Unit,
        path: (String) -> String,
    ): Set<String> {
        val refused = LinkedHashSet<String>()
        for (id in nodeIds) {
            val url = api.baseUrl.newBuilder().addPathSegments(path(id)).build()
            try {
                val reply = api.send(account, KDriveRetry.ANY, { Request.Builder().url(url).delete().build() }) {
                    kDriveJson.decodeFromString<KEnvelope<kotlinx.serialization.json.JsonElement>>(it.text())
                }
                if (reply.result == "error") refused += id else onDone(id)
            } catch (e: KDriveHttpException) {
                if (e.isNotFound) onDone(id) else refused += id
            }
        }
        return refused
    }

    override suspend fun restore(account: CloudAccountId, scope: CloudScope, nodeIds: List<String>) {
        val s = KDriveScope.parse(scope)
        for (id in nodeIds) {
            val trashedUrl = api.baseUrl.newBuilder().addPathSegments("3/drive/${s.driveId}/trash/${nodeSegment(id)}").build()
            val trashed = api.getJson(account, trashedUrl) { kDriveJson.decodeFromString<KEnvelope<KFile>>(it) }
            val destinations = listOfNotNull(trashed.data?.parentId, s.folderId).distinct()
            var last: KDriveHttpException? = null
            var done = false
            for (destination in destinations) {
                try {
                    postRestore(account, s, id, destination)
                    done = true
                    break
                } catch (e: KDriveHttpException) {
                    last = e
                }
            }
            if (!done) throw last ?: CloudBackendException("kDrive could not restore $id")
        }
    }

    private suspend fun postRestore(account: CloudAccountId, s: KDriveScope, id: String, destination: Long) {
        val url = api.baseUrl.newBuilder().addPathSegments("2/drive/${s.driveId}/trash/${nodeSegment(id)}/restore").build()
        val body = "{\"destination_directory_id\":$destination}".toRequestBody(JSON)
        val reply = api.send(account, KDriveRetry.REFUSED_ONLY, { Request.Builder().url(url).post(body).build() }) {
            kDriveJson.decodeFromString<KEnvelope<kotlinx.serialization.json.JsonElement>>(it.text())
        }
        requireSuccess(reply.result, reply.error, "restore")
    }

    override suspend fun latestCursor(account: CloudAccountId, scope: CloudScope): String {
        val s = KDriveScope.parse(scope)
        val page = fetchActivities(account, s, from = null, cursor = null, descending = true, limit = 5)
        requireSuccess(page.result, page.error, "activities")
        return (page.responseAt ?: Instant.now().epochSecond).toString()
    }

    /**
     * The cursor is the server time (epoch seconds) of the last read. kDrive's activity feed has a cursor of its
     * own for paging; this one only says where to start the next read. When the feed cannot be read, the batch
     * says [CloudChangeBatch.continuityLost] and the caller lists the library again.
     */
    override suspend fun changesSince(account: CloudAccountId, scope: CloudScope, cursor: String): CloudChangeBatch {
        val s = KDriveScope.parse(scope)
        val from = cursor.toLongOrNull() ?: return CloudChangeBatch(emptyList(), emptyList(), cursor, continuityLost = true)
        val state = LinkedHashMap<Long, Boolean>() // file id -> true = (re)read, false = gone
        var next: String? = null
        var newCursor: Long? = null
        try {
            do {
                val page = fetchActivities(account, s, from = from, cursor = next, descending = false, limit = 1000)
                requireSuccess(page.result, page.error, "activities")
                if (newCursor == null) newCursor = page.responseAt
                for (activity in page.data.orEmpty()) {
                    val fileId = activity.fileId ?: continue
                    when (activity.action) {
                        in UPSERT_ACTIONS -> state[fileId] = true
                        in DELETE_ACTIONS -> state[fileId] = false
                    }
                }
                if (page.hasMore && page.cursor == null) return CloudChangeBatch(emptyList(), emptyList(), cursor, continuityLost = true)
                next = if (page.hasMore) page.cursor else null
            } while (next != null)
        } catch (e: KDriveHttpException) {
            return CloudChangeBatch(emptyList(), emptyList(), cursor, continuityLost = true)
        }
        return CloudChangeBatch(
            upsertedNodeIds = state.filterValues { it }.keys.map { it.toString() },
            deletedNodeIds = state.filterValues { !it }.keys.map { it.toString() },
            cursor = (newCursor ?: from).toString(),
        )
    }

    private suspend fun fetchActivities(
        account: CloudAccountId,
        s: KDriveScope,
        from: Long?,
        cursor: String?,
        descending: Boolean,
        limit: Int,
    ): KEnvelope<List<KActivity>> {
        val url = api.baseUrl.newBuilder()
            .addPathSegments("3/drive/${s.driveId}/activities")
            .addQueryParameter("lang", "en")
            .addQueryParameter("files[]", s.folderId.toString())
            .addQueryParameter("order", if (descending) "desc" else "asc")
            .addQueryParameter("limit", limit.toString())
            .apply {
                if (from != null) addQueryParameter("from", from.toString())
                if (cursor != null) addQueryParameter("cursor", cursor)
            }
            .build()
        return api.getJson(account, url) { kDriveJson.decodeFromString<KEnvelope<List<KActivity>>>(it) }
    }

    /**
     * A kDrive file id as a path segment. Only a positive number passes: an empty id would turn
     * `DELETE trash/<id>` into `DELETE trash/`, which empties the whole trash.
     */
    private fun nodeSegment(id: String): String {
        require(id.toLongOrNull()?.let { it > 0 } == true) { "not a kDrive file id" }
        return id
    }

    private fun childrenUrl(s: KDriveScope, directory: Long, cursor: String?): HttpUrl =
        api.baseUrl.newBuilder()
            .addPathSegments("3/drive/${s.driveId}/files/$directory/files")
            .addQueryParameter("depth", "child")
            // is_favorite is only part of the answer when asked for.
            .addQueryParameter("with", "is_favorite")
            .addQueryParameter("limit", LIST_LIMIT.toString())
            .apply { if (cursor != null) addQueryParameter("cursor", cursor) }
            .build()

    private fun dates(capturedAt: Instant?): List<Pair<String, String>> =
        capturedAt?.epochSecond?.let { listOf("created_at" to it.toString(), "last_modified_at" to it.toString()) }.orEmpty()

    companion object {
        /** 8 MB: above the 1 MB minimum, small enough to hold in memory for a re-send. */
        const val DEFAULT_CHUNK_SIZE = 8_000_000
        const val METADATA_DIR = ".kphotos"
        private const val LIST_LIMIT = 1000
        private const val COPY_BUFFER = 64 * 1024
        private const val SMALL_THUMBNAIL_PX = 256
        private const val LARGE_THUMBNAIL_PX = 1280
        private val OCTET_STREAM = "application/octet-stream".toMediaType()
        private val JSON = "application/json".toMediaType()
        private val UPSERT_ACTIONS = setOf("file_create", "file_update", "file_move", "file_rename", "file_restore")
        private val DELETE_ACTIONS = setOf("file_trash", "file_delete", "file_move_out")
        private val MEDIA_EXTENSIONS = setOf(
            "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif", "bmp", "dng", "cr2", "cr3", "nef", "arw", "orf", "rw2", "jxl",
            "mp4", "mov", "m4v", "3gp", "mkv", "webm", "avi",
        )
    }

    /** kDrive's content hash of a file ("xxh3:" and 16 hex digits), or null when it has none or cannot say. */
    suspend fun contentHash(account: CloudAccountId, scope: CloudScope, nodeId: String): String? {
        val s = KDriveScope.parse(scope)
        val url = api.baseUrl.newBuilder().addPathSegments("3/drive/${s.driveId}/files/${nodeSegment(nodeId)}/hash").build()
        return try {
            val reply = api.getJson(account, url) { kDriveJson.decodeFromString<KEnvelope<KHash>>(it) }
            if (reply.result == "success") reply.data?.hash?.takeIf { it.startsWith("xxh3:") } else null
        } catch (e: KDriveHttpException) {
            null
        }
    }

    /** Marks or unmarks a file as a favorite. */
    suspend fun setFavorite(account: CloudAccountId, scope: CloudScope, nodeId: String, favorite: Boolean) {
        val s = KDriveScope.parse(scope)
        val url = api.baseUrl.newBuilder().addPathSegments("2/drive/${s.driveId}/files/${nodeSegment(nodeId)}/favorite").build()
        val request = { Request.Builder().url(url).apply { if (favorite) post("".toRequestBody(JSON)) else delete() }.build() }
        val reply = api.send(account, KDriveRetry.ANY, request) {
            kDriveJson.decodeFromString<KEnvelope<kotlinx.serialization.json.JsonElement>>(it.text())
        }
        requireSuccess(reply.result, reply.error, "favorite")
    }

    /** Renames a file in place; the id, the folder and the bytes stay. */
    suspend fun rename(account: CloudAccountId, scope: CloudScope, nodeId: String, newName: String) {
        val s = KDriveScope.parse(scope)
        val url = api.baseUrl.newBuilder().addPathSegments("2/drive/${s.driveId}/files/${nodeSegment(nodeId)}/rename").build()
        val body = kotlinx.serialization.json.buildJsonObject {
            put("name", kotlinx.serialization.json.JsonPrimitive(newName))
        }.toString().toRequestBody(JSON)
        val reply = api.send(account, KDriveRetry.REFUSED_ONLY, { Request.Builder().url(url).post(body).build() }) {
            kDriveJson.decodeFromString<KEnvelope<kotlinx.serialization.json.JsonElement>>(it.text())
        }
        requireSuccess(reply.result, reply.error, "rename")
    }

    /** The photos and videos in the drive's trash (kDrive's trash list is drive-wide, not per folder). */
    suspend fun listTrash(account: CloudAccountId, scope: CloudScope): List<KDriveListedFile> {
        val s = KDriveScope.parse(scope)
        val items = ArrayList<KDriveListedFile>()
        var cursor: String? = null
        do {
            val url = api.baseUrl.newBuilder()
                .addPathSegments("3/drive/${s.driveId}/trash")
                .addQueryParameter("limit", LIST_LIMIT.toString())
                .apply { if (cursor != null) addQueryParameter("cursor", cursor) }
                .build()
            val page = api.getJson(account, url) { kDriveJson.decodeFromString<KEnvelope<List<KFile>>>(it) }
            requireSuccess(page.result, page.error, "trash listing")
            for (file in page.data.orEmpty()) {
                if (!file.isDirectory && isMedia(file)) {
                    items += KDriveListedFile(
                        id = file.id,
                        name = file.name.orEmpty(),
                        mimeType = file.mimeType ?: mimeFromName(file.name),
                        sizeBytes = file.size ?: 0L,
                        captureTimeSec = file.lastModifiedAt ?: file.createdAt ?: 0L,
                        revision = (file.lastModifiedAt ?: file.updatedAt ?: file.createdAt ?: 0L).toString(),
                    )
                }
            }
            if (page.hasMore && page.cursor == null) throw CloudBackendException("kDrive trash listing was cut off")
            cursor = if (page.hasMore) page.cursor else null
        } while (cursor != null)
        return items
    }

    private fun mimeFromName(name: String?): String = when (name?.substringAfterLast('.', "")?.lowercase()) {
        "jpg", "jpeg" -> "image/jpeg"
        "png" -> "image/png"
        "gif" -> "image/gif"
        "webp" -> "image/webp"
        "heic" -> "image/heic"
        "heif" -> "image/heif"
        "avif" -> "image/avif"
        "mp4", "m4v" -> "video/mp4"
        "mov" -> "video/quicktime"
        "webm" -> "video/webm"
        "mkv" -> "video/x-matroska"
        "3gp" -> "video/3gpp"
        else -> "application/octet-stream"
    }

    private fun isMedia(file: KFile): Boolean {
        val mime = file.mimeType
        if (mime != null) return mime.startsWith("image/") || mime.startsWith("video/")
        return file.name?.substringAfterLast('.', "")?.lowercase() in MEDIA_EXTENSIONS
    }

    private fun directoryPathOf(capturedAt: Instant?): String {
        val date = capturedAt?.atZone(ZoneOffset.UTC) ?: return "unknown-date"
        return "%04d/%02d".format(date.year, date.monthValue)
    }

    private fun readExactly(input: InputStream, length: Int): ByteArray {
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(bytes, read, length - read)
            if (n < 0) throw CloudBackendException("the file ended after $read of $length bytes; it changed while uploading")
            read += n
        }
        return bytes
    }

    private fun jsonString(value: String): String = kDriveJson.encodeToString(kotlinx.serialization.serializer<String>(), value)
}

internal fun requireSuccess(result: String?, error: KError?, what: String) {
    if (result != "success") {
        throw CloudBackendException("kDrive $what failed: ${error?.description ?: error?.code ?: result ?: "no result"}")
    }
}
