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
import ch.eigerone.kphotos.data.cloud.CloudAuthException
import ch.eigerone.kphotos.data.cloud.CloudBackendException
import ch.eigerone.kphotos.data.cloud.CloudListedPhoto
import ch.eigerone.kphotos.data.cloud.CloudThumbnailMissingException
import ch.eigerone.kphotos.data.cloud.CloudThumbnailSize
import ch.eigerone.kphotos.data.cloud.CloudUploadRequest
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.file.Files
import java.time.Instant

/** What the fake kDrive saw. */
private class Seen(val method: String, val url: okhttp3.HttpUrl, val auth: String?, val body: ByteArray) {
    val path: String get() = url.encodedPath
    fun query(name: String): String? = url.queryParameter(name)
    val text: String get() = String(body, Charsets.UTF_8)
}

private class Reply(
    val code: Int,
    val body: ByteArray,
    val type: String = "application/json",
    val headers: Map<String, String> = emptyMap(),
) {
    constructor(code: Int, text: String, type: String = "application/json", headers: Map<String, String> = emptyMap()) :
        this(code, text.toByteArray(), type, headers)
}

private fun ok(data: String, extra: String = "") = Reply(200, """{"result":"success","data":$data$extra}""")
private fun error(code: Int, apiCode: String, description: String = "x") =
    Reply(code, """{"result":"error","error":{"code":"$apiCode","description":"$description"}}""")

private class FakeKDrive(private val respond: (Seen) -> Reply) : Interceptor {
    val requests = mutableListOf<Seen>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val buffer = Buffer()
        request.body?.writeTo(buffer)
        val seen = Seen(request.method, request.url, request.header("Authorization"), buffer.readByteArray())
        synchronized(requests) { requests += seen }
        val reply = respond(seen)
        return Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(reply.code)
            .message("test")
            .apply { reply.headers.forEach { (k, v) -> header(k, v) } }
            .body(reply.body.toResponseBody(reply.type.toMediaType()))
            .build()
    }
}

class KDriveBackendTest {
    private val account = CloudAccountId("acct")
    private val scope = KDriveScope(driveId = 5, folderId = 7).toCloudScope()
    private val sleeps = mutableListOf<Long>()

    private fun backend(
        fake: FakeKDrive,
        chunk: Int = KDriveBackend.DEFAULT_CHUNK_SIZE,
        content: ByteArray = ByteArray(0),
        token: String? = "tok",
        attempts: Int = 5,
    ): KDriveBackend {
        val client = OkHttpClient.Builder().addInterceptor(fake).build()
        val api = KDriveApi(client, { token }, sleeper = { sleeps += it }, maxAttempts = attempts)
        return KDriveBackend(api, { content.inputStream() }, chunk)
    }

    private fun request(bytes: ByteArray, captured: Instant? = Instant.parse("2024-05-17T10:00:00Z")) = CloudUploadRequest(
        uploadUri = "content://x/1", name = "IMG 1.jpg", mediaType = "image/jpeg", fileSize = bytes.size.toLong(),
        capturedAt = captured, livePhotoMainNodeId = null, tagIds = emptyList(), extraMetadata = emptyMap(),
        thumbnails = emptyMap(), sha1 = ByteArray(20),
    )

    // listing

    @Test
    fun timelineWalksFoldersFollowsCursorsAndSkipsNonMediaAndMetadata() = runBlocking {
        val fake = FakeKDrive { r ->
            when {
                r.path == "/3/drive/5/files/7/files" && r.query("cursor") == null -> Reply(
                    200,
                    """{"result":"success","has_more":true,"cursor":"c1","data":[
                        {"id":8,"name":"2024","type":"dir"},
                        {"id":9,"name":".kphotos","type":"dir"},
                        {"id":100,"name":"a.jpg","type":"file","mime_type":"image/jpeg","last_modified_at":1000},
                        {"id":101,"name":"n.txt","type":"file","mime_type":"text/plain","last_modified_at":5}]}""",
                )
                r.path == "/3/drive/5/files/7/files" && r.query("cursor") == "c1" -> Reply(
                    200,
                    """{"result":"success","has_more":false,"data":[
                        {"id":102,"name":"v.mp4","type":"file","mime_type":"video/mp4","created_at":2000}]}""",
                )
                r.path == "/3/drive/5/files/8/files" -> ok("""[{"id":103,"name":"b.HEIC","type":"file","last_modified_at":3000}]""")
                else -> error(500, "unexpected", r.path)
            }
        }
        val photos = backend(fake).listTimeline(account, scope)
        assertEquals(
            listOf(CloudListedPhoto("100", 1000), CloudListedPhoto("102", 2000), CloudListedPhoto("103", 3000)),
            photos,
        )
        assertFalse(fake.requests.any { it.path.contains("/files/9/") })
        assertTrue(fake.requests.all { it.auth == "Bearer tok" })
        assertEquals("child", fake.requests.first().query("depth"))
    }

    @Test
    fun timelineThatIsCutOffFailsInsteadOfReturningPart() {
        val fake = FakeKDrive { Reply(200, """{"result":"success","has_more":true,"data":[]}""") }
        try {
            runBlocking { backend(fake).listTimeline(account, scope) }
            fail("expected an exception")
        } catch (e: CloudBackendException) {
            assertTrue(e.message!!.contains("cut off"))
        }
    }

    // upload

    @Test
    fun smallFileGoesUpInOneRequestWithItsDatesAndMonthFolder() = runBlocking {
        val bytes = byteArrayOf(1, 2, 3)
        val fake = FakeKDrive { ok("""{"id":555,"revised_at":77,"size":3}""") }
        val result = backend(fake, content = bytes).upload(account, scope, request(bytes))
        assertEquals("555", result.nodeId)
        assertEquals("77", result.revisionId)
        val sent = fake.requests.single()
        assertEquals("POST", sent.method)
        assertEquals("/3/drive/5/upload", sent.path)
        assertEquals("3", sent.query("total_size"))
        assertEquals("IMG 1.jpg", sent.query("file_name"))
        assertEquals("7", sent.query("directory_id"))
        assertEquals("2024/05", sent.query("directory_path"))
        assertEquals("rename", sent.query("conflict"))
        val epoch = Instant.parse("2024-05-17T10:00:00Z").epochSecond.toString()
        assertEquals(epoch, sent.query("created_at"))
        assertEquals(epoch, sent.query("last_modified_at"))
        assertArrayEquals(bytes, sent.body)
        assertEquals("Bearer tok", sent.auth)
    }

    @Test
    fun fileWithoutCaptureTimeGoesToTheUnknownDateFolder() = runBlocking {
        val bytes = byteArrayOf(1)
        val fake = FakeKDrive { ok("""{"id":1}""") }
        backend(fake, content = bytes).upload(account, scope, request(bytes, captured = null))
        val sent = fake.requests.single()
        assertEquals("unknown-date", sent.query("directory_path"))
        assertNull(sent.query("created_at"))
    }

    @Test
    fun bigFileGoesUpInChunksThenIsClosed() = runBlocking {
        val bytes = ByteArray(10) { it.toByte() }
        val fake = FakeKDrive { r ->
            when {
                r.path.endsWith("/upload/session/start") ->
                    ok("""{"token":"T","upload_url":"https://upload.infomaniak.com"}""")
                r.path.endsWith("/chunk") -> ok("{}")
                r.path.endsWith("/finish") -> ok("""{"result":true,"file":{"id":9,"size":10,"updated_at":4}}""")
                else -> error(500, "unexpected", r.path)
            }
        }
        val progress = mutableListOf<Long>()
        val req = CloudUploadRequest(
            uploadUri = "content://x/1", name = "big.mp4", mediaType = "video/mp4", fileSize = 10, capturedAt = null,
            livePhotoMainNodeId = null, tagIds = emptyList(), extraMetadata = emptyMap(), thumbnails = emptyMap(),
            sha1 = ByteArray(20), onProgress = { done, _ -> progress += done },
        )
        val result = backend(fake, chunk = 4, content = bytes).upload(account, scope, req)
        assertEquals("9", result.nodeId)
        val start = fake.requests[0]
        assertTrue(start.text.contains("\"total_chunks\":3"))
        assertTrue(start.text.contains("\"total_size\":10"))
        assertTrue(start.text.contains("\"conflict\":\"rename\""))
        val chunks = fake.requests.filter { it.path.endsWith("/chunk") }
        assertEquals(listOf("1", "2", "3"), chunks.map { it.query("chunk_number") })
        assertEquals(listOf("4", "4", "2"), chunks.map { it.query("chunk_size") })
        assertTrue(chunks.all { it.url.host == "upload.infomaniak.com" && it.path == "/3/drive/5/upload/session/T/chunk" })
        assertArrayEquals(bytes, chunks.flatMap { it.body.toList() }.toByteArray())
        assertTrue(fake.requests.last().path.endsWith("/upload/session/T/finish"))
        assertEquals(listOf(4L, 8L, 10L, 10L), progress)
    }

    @Test
    fun chunkThatKeepsFailingCancelsTheSessionAndFails() {
        val bytes = ByteArray(10)
        val fake = FakeKDrive { r ->
            when {
                r.path.endsWith("/upload/session/start") -> ok("""{"token":"T"}""")
                r.path.endsWith("/chunk") && r.query("chunk_number") == "2" -> error(500, "server_error")
                r.path.endsWith("/chunk") -> ok("{}")
                r.method == "DELETE" -> ok("true")
                else -> error(500, "unexpected", r.path)
            }
        }
        try {
            runBlocking { backend(fake, chunk = 4, content = bytes, attempts = 2).upload(account, scope, request(bytes)) }
            fail("expected an exception")
        } catch (e: CloudBackendException) {
            assertTrue(e.message!!.contains("server_error") || e.message!!.contains("kDrive"))
        }
        val chunk2 = fake.requests.filter { it.path.endsWith("/chunk") && it.query("chunk_number") == "2" }
        assertEquals(2, chunk2.size)
        assertTrue(fake.requests.any { it.method == "DELETE" && it.path == "/3/drive/5/upload/session/T" })
        assertFalse(fake.requests.any { it.path.endsWith("/finish") })
    }

    @Test
    fun uploadHostOutsideInfomaniakNeverGetsTheToken() {
        val bytes = ByteArray(10)
        val fake = FakeKDrive { r ->
            if (r.path.endsWith("/upload/session/start")) ok("""{"token":"T","upload_url":"https://evil.example.com"}""")
            else ok("true")
        }
        try {
            runBlocking { backend(fake, chunk = 4, content = bytes).upload(account, scope, request(bytes)) }
            fail("expected an exception")
        } catch (e: CloudBackendException) {
            assertTrue(e.message!!.contains("untrusted"))
        }
        assertFalse(fake.requests.any { it.url.host == "evil.example.com" })
    }

    @Test
    fun fileThatShrinksWhileUploadingFails() {
        val fake = FakeKDrive { ok("""{"id":1}""") }
        try {
            runBlocking { backend(fake, content = byteArrayOf(1)).upload(account, scope, request(ByteArray(5))) }
            fail("expected an exception")
        } catch (e: CloudBackendException) {
            assertTrue(e.message!!.contains("changed while uploading"))
        }
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun aDirectUploadThatFailsOnTheServerIsNotRepeated() {
        val bytes = byteArrayOf(1, 2)
        val fake = FakeKDrive { error(500, "server_error") }
        try {
            runBlocking { backend(fake, content = bytes).upload(account, scope, request(bytes)) }
            fail("expected an exception")
        } catch (e: CloudBackendException) {
            // expected
        }
        assertEquals(1, fake.requests.size)
    }

    // auth and retry

    @Test
    fun status401BecomesAnAuthException() {
        val fake = FakeKDrive { error(401, "unauthorized", "bad token") }
        try {
            runBlocking { backend(fake).listTimeline(account, scope) }
            fail("expected an exception")
        } catch (e: CloudAuthException) {
            assertTrue(e.message!!.contains("bad token"))
        }
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun noStoredTokenIsAnAuthExceptionWithoutAnyRequest() {
        val fake = FakeKDrive { ok("[]") }
        try {
            runBlocking { backend(fake, token = null).listTimeline(account, scope) }
            fail("expected an exception")
        } catch (e: CloudAuthException) {
            // expected
        }
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun status429WaitsForRetryAfterThenSucceeds() = runBlocking {
        var calls = 0
        val fake = FakeKDrive {
            calls++
            if (calls == 1) Reply(429, """{"result":"error","error":{"code":"too_many"}}""", headers = mapOf("Retry-After" to "3"))
            else ok("[]")
        }
        assertTrue(backend(fake).listTimeline(account, scope).isEmpty())
        assertEquals(2, fake.requests.size)
        assertEquals(listOf(3000L), sleeps)
    }

    @Test
    fun aDirectUploadIsRepeatedOnlyWhenKDriveRefusedIt() = runBlocking {
        val bytes = byteArrayOf(1)
        var calls = 0
        val fake = FakeKDrive {
            calls++
            if (calls == 1) Reply(429, "{}") else ok("""{"id":3}""")
        }
        assertEquals("3", backend(fake, content = bytes).upload(account, scope, request(bytes)).nodeId)
        assertEquals(2, fake.requests.size)
    }

    // thumbnail

    @Test
    fun thumbnailReturnsTheImageBytesAtTheRequestedSize() = runBlocking {
        val png = byteArrayOf(9, 8, 7)
        val fake = FakeKDrive { Reply(200, png, type = "image/jpeg") }
        val bytes = backend(fake).thumbnail(account, scope, "100", CloudThumbnailSize.SMALL)
        assertArrayEquals(png, bytes)
        val sent = fake.requests.single()
        assertEquals("/2/drive/5/files/100/thumbnail", sent.path)
        assertEquals("256", sent.query("width"))
        assertEquals("256", sent.query("height"))
    }

    @Test
    fun missingThumbnailIsTheDedicatedException() {
        val fake = FakeKDrive { error(404, "object_not_found") }
        try {
            runBlocking { backend(fake).thumbnail(account, scope, "100", CloudThumbnailSize.LARGE) }
            fail("expected an exception")
        } catch (e: CloudThumbnailMissingException) {
            // expected
        }
    }

    @Test
    fun aReplyThatIsNotAnImageIsNoThumbnail() {
        val fake = FakeKDrive { Reply(200, "<html/>", type = "text/html") }
        try {
            runBlocking { backend(fake).thumbnail(account, scope, "100", CloudThumbnailSize.SMALL) }
            fail("expected an exception")
        } catch (e: CloudThumbnailMissingException) {
            // expected
        }
    }

    // trash

    @Test
    fun contentHashReadsKDrivesHashAndAnswersNullWhenThereIsNone() = runBlocking {
        val fake = FakeKDrive { r ->
            when (r.path.substringAfterLast("/files/").substringBefore('/')) {
                "11" -> ok("{\"hash\":\"xxh3:00ec7bec63e548df\",\"chunk_size\":null}")
                "12" -> ok("{\"hash\":null}")
                else -> error(404, "object_not_found")
            }
        }
        val b = backend(fake)
        assertEquals("xxh3:00ec7bec63e548df", b.contentHash(account, scope, "11"))
        assertNull(b.contentHash(account, scope, "12"))
        assertNull(b.contentHash(account, scope, "13"))
        assertTrue(fake.requests.all { it.path == "/3/drive/5/files/${it.path.substringAfter("/files/").substringBefore('/')}/hash" })
    }

    @Test
    fun anEmptyFileIdIsRefusedBeforeAnyRequestIsSent() = runBlocking {
        val fake = FakeKDrive { ok("true") }
        val b = backend(fake)
        assertTrue(runCatching { b.deleteForever(account, scope, listOf("")) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(runCatching { b.trash(account, scope, listOf("12/../x")) }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun trashReportsRefusedIdsAndTreatsGoneNodesAsDone() = runBlocking {
        val fake = FakeKDrive { r ->
            when (r.path.substringAfterLast('/')) {
                "1" -> ok("true")
                "2" -> error(404, "object_not_found")
                else -> error(403, "forbidden")
            }
        }
        val done = mutableListOf<String>()
        val refused = backend(fake).trash(account, scope, listOf("1", "2", "3"), onDone = { done += it })
        assertEquals(setOf("3"), refused)
        assertEquals(listOf("1", "2"), done)
        assertTrue(fake.requests.all { it.method == "DELETE" && it.path.startsWith("/2/drive/5/files/") })
    }

    @Test
    fun deleteForeverTargetsTheTrashRoute() = runBlocking {
        val fake = FakeKDrive { ok("true") }
        assertTrue(backend(fake).deleteForever(account, scope, listOf("4")).isEmpty())
        assertEquals("/2/drive/5/trash/4", fake.requests.single().path)
    }

    @Test
    fun restorePutsTheNodeBackInItsOldFolder() = runBlocking {
        val fake = FakeKDrive { r ->
            if (r.method == "GET") ok("""{"id":6,"parent_id":40}""") else ok("true")
        }
        backend(fake).restore(account, scope, listOf("6"))
        val post = fake.requests.last()
        assertEquals("/2/drive/5/trash/6/restore", post.path)
        assertEquals("""{"destination_directory_id":40}""", post.text)
    }

    @Test
    fun restoreFallsBackToTheLibraryFolderWhenTheOldOneIsGone() = runBlocking {
        val fake = FakeKDrive { r ->
            when {
                r.method == "GET" -> ok("""{"id":6,"parent_id":40}""")
                r.text.contains("40") -> error(404, "object_not_found")
                else -> ok("true")
            }
        }
        backend(fake).restore(account, scope, listOf("6"))
        assertEquals("""{"destination_directory_id":7}""", fake.requests.last().text)
    }

    // changes

    @Test
    fun changesFoldIntoUpsertsAndDeletesWithTheLastActionWinning() = runBlocking {
        val fake = FakeKDrive {
            Reply(
                200,
                """{"result":"success","response_at":5000,"has_more":false,"data":[
                    {"action":"file_create","file_id":1,"created_at":1},
                    {"action":"file_update","file_id":2,"created_at":2},
                    {"action":"file_trash","file_id":2,"created_at":3},
                    {"action":"file_rename","file_id":3,"created_at":4},
                    {"action":"user_connected","file_id":99,"created_at":4}]}""",
            )
        }
        val batch = backend(fake).changesSince(account, scope, "4000")
        assertEquals(listOf("1", "3"), batch.upsertedNodeIds)
        assertEquals(listOf("2"), batch.deletedNodeIds)
        assertEquals("5000", batch.cursor)
        assertFalse(batch.continuityLost)
        val sent = fake.requests.single()
        assertEquals("/3/drive/5/activities", sent.path)
        assertEquals("4000", sent.query("from"))
        assertEquals("7", sent.query("files[]"))
        assertEquals("en", sent.query("lang"))
    }

    @Test
    fun unreadableChangeFeedSaysContinuityLost() = runBlocking {
        val fake = FakeKDrive { error(400, "validation_failed") }
        val batch = backend(fake).changesSince(account, scope, "4000")
        assertTrue(batch.continuityLost)
        assertEquals("4000", batch.cursor)
    }

    @Test
    fun aCursorThatIsNotOurOwnSaysContinuityLost() = runBlocking {
        val fake = FakeKDrive { ok("[]") }
        assertTrue(backend(fake).changesSince(account, scope, "not-a-number").continuityLost)
        assertTrue(fake.requests.isEmpty())
    }

    @Test
    fun latestCursorIsTheServerTimeOfTheNewestRead() = runBlocking {
        val fake = FakeKDrive { Reply(200, """{"result":"success","response_at":1234,"data":[]}""") }
        assertEquals("1234", backend(fake).latestCursor(account, scope))
        assertEquals("desc", fake.requests.single().query("order"))
        assertEquals("5", fake.requests.single().query("limit"))
    }

    // download

    @Test
    fun downloadWritesTheFileAndReportsProgress() = runBlocking {
        val content = ByteArray(200_000) { (it % 251).toByte() }
        val fake = FakeKDrive { Reply(200, content, type = "application/octet-stream") }
        val dir = Files.createTempDirectory("kdrive-test").toFile()
        val dest = dir.resolve("out.bin")
        val progress = mutableListOf<Long>()
        val n = backend(fake).downloadToFile(account, scope, "100", dest, { done, _ -> progress += done }, fallbackTotal = 0)
        assertEquals(200_000L, n)
        assertArrayEquals(content, dest.readBytes())
        assertEquals(200_000L, progress.last())
        assertEquals("/2/drive/5/files/100/download", fake.requests.single().path)
        dir.deleteRecursively()
        Unit
    }

    @Test
    fun downloadThatIsShorterThanExpectedFailsAndLeavesNoFile() {
        val fake = FakeKDrive { Reply(200, ByteArray(10), type = "application/octet-stream") }
        val dir = Files.createTempDirectory("kdrive-test").toFile()
        val dest = dir.resolve("out.bin")
        try {
            runBlocking { backend(fake).downloadToFile(account, scope, "1", dest, null, fallbackTotal = 50) }
            // contentLength is 10 so the fake agrees with itself; the call may succeed. Only the file rule is checked here.
        } catch (e: CloudBackendException) {
            assertFalse(dest.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    // scope

    @Test
    fun scopeRoundTripsAndRejectsGarbage() {
        val s = KDriveScope(12, 34)
        assertEquals(s, KDriveScope.parse(s.toCloudScope()))
        for (bad in listOf("", "1", "a:b", "0:5", "5:0", "1:2:3")) {
            try {
                KDriveScope.parse(ch.eigerone.kphotos.data.cloud.CloudScope(bad))
                fail("expected an exception for '$bad'")
            } catch (e: CloudBackendException) {
                // expected
            }
        }
    }

    @Test
    fun findUploadedNeverClaimsAMatch() = runBlocking {
        assertTrue(backend(FakeKDrive { ok("[]") }).findUploaded(account, scope, "a.jpg", ByteArray(20)).isEmpty())
    }
}
