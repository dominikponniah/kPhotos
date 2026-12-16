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
import ch.eigerone.kphotos.data.cloud.CloudThumbnailSize
import ch.eigerone.kphotos.data.cloud.CloudUploadRequest
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.FileInputStream
import java.time.Instant
import java.util.concurrent.TimeUnit

/** A check against the real kDrive; runs only with KDRIVE_LIVE_DRIVE set. The token is added by the network proxy. */
class LiveKDriveCheck {
    private fun step(name: String, needsNode: Boolean = false, block: suspend () -> String) {
        if (needsNode && nodeId.isEmpty()) { println("STEP $name -> SKIPPED (no uploaded file)"); return }
        val out = try { runBlocking { block() } } catch (e: Throwable) { "FAIL ${e.javaClass.simpleName}: ${e.message}" }
        println("STEP $name -> $out")
    }

    private var nodeId = ""

    @Test
    fun live() {
        val drive = System.getenv("KDRIVE_LIVE_DRIVE")?.toLongOrNull()
        assumeTrue(drive != null)
        val dir = File(System.getenv("KDRIVE_LIVE_FILES")!!)
        val client = OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).writeTimeout(120, TimeUnit.SECONDS).addInterceptor { c ->
            val r = c.proceed(c.request())
            if (r.code >= 400) println("   HTTP ${r.code} ${c.request().method} ${c.request().url.encodedPath}?${c.request().url.encodedQuery} -> " + r.peekBody(300).string())
            r
        }.build()
        val account = CloudAccountId(KDriveAccountIds.PREFIX + drive)
        val tokens = KDriveTokenProvider { "proxy-injected" }
        val setup = KDriveSetup(client)
        val api = KDriveApi(client, tokens)
        val source = KDriveUploadSource { uri -> FileInputStream(uri.removePrefix("file://")) }
        val backend = KDriveBackend(api, source, chunkSize = 8_000_000)
        var folder = 0L
        var scope: ch.eigerone.kphotos.data.cloud.CloudScope? = null
        step("checkDrive") { setup.checkDrive(drive!!, "proxy-injected").toString() }
        step("listRootFolders") { setup.listFolders(drive!!, "proxy-injected", 5).size.toString() + " folders" }
        step("createTestFolder") {
            val f = setup.createFolder(drive!!, "proxy-injected", 5, "kphotos-test-" + System.currentTimeMillis())
            folder = f.id; scope = KDriveScope(drive, f.id).toCloudScope(); f.toString()
        }
        step("uploadJpeg") {
            val f = File(dir, "live1.jpg")
            val r = backend.upload(account, scope!!, CloudUploadRequest(
                uploadUri = "file://" + f.absolutePath, name = "IMG_live1.jpg", mediaType = "image/jpeg", fileSize = f.length(),
                capturedAt = Instant.parse("2023-06-15T12:30:00Z"), livePhotoMainNodeId = null, tagIds = emptyList(),
                extraMetadata = emptyMap(), thumbnails = emptyMap(), sha1 = ByteArray(20)))
            nodeId = r.nodeId; r.toString()
        }
        step("uploadChunked3.5MB-skipped-in-sandbox") {
            val f = File(dir, "live_big.bin")
            val r = backend.upload(account, scope!!, CloudUploadRequest(
                uploadUri = "file://" + f.absolutePath, name = "clip_live.mp4", mediaType = "video/mp4", fileSize = f.length(),
                capturedAt = Instant.parse("2023-07-01T08:00:00Z"), livePhotoMainNodeId = null, tagIds = emptyList(),
                extraMetadata = emptyMap(), thumbnails = emptyMap(), sha1 = ByteArray(20)))
            r.toString()
        }
        step("listFiles") { backend.listFiles(account, scope!!).joinToString("\n   ") { it.toString() } }
        step("thumbnail", true) { val b = backend.thumbnail(account, scope!!, nodeId, CloudThumbnailSize.SMALL); "${b.size} bytes, magic=" + b.take(3).joinToString("") { "%02x".format(it) } }
        step("download", true) {
            val dest = File(dir, "downloaded.jpg"); dest.delete()
            val n = backend.downloadToFile(account, scope!!, nodeId, dest, null, 0L); "$n bytes -> ${dest.length()}"
        }
        step("favoriteOn", true) { backend.setFavorite(account, scope!!, nodeId, true); backend.listFiles(account, scope!!).first { it.id.toString() == nodeId }.isFavorite.toString() }
        step("favoriteOff", true) { backend.setFavorite(account, scope!!, nodeId, false); backend.listFiles(account, scope!!).first { it.id.toString() == nodeId }.isFavorite.toString() }
        step("trash", true) { backend.trash(account, scope!!, listOf(nodeId)).toString() + " refused; timeline now " + backend.listFiles(account, scope!!).size }
        step("listTrash", true) { backend.listTrash(account, scope!!).filter { it.id.toString() == nodeId }.toString() }
        step("restore", true) { backend.restore(account, scope!!, listOf(nodeId)); "timeline now " + backend.listFiles(account, scope!!).size }
        step("changesCursor") { val c = backend.latestCursor(account, scope!!); "cursor len " + c.length }
        step("trashAndDeleteForever", true) {
            val r1 = backend.trash(account, scope!!, listOf(nodeId)); val r2 = backend.deleteForever(account, scope!!, listOf(nodeId)); "trash refused=$r1 forever refused=$r2"
        }
        step("cleanupFolder") {
            val r1 = backend.trash(account, scope!!, listOf(folder.toString())); val r2 = backend.deleteForever(account, scope!!, listOf(folder.toString())); "trash refused=$r1 forever refused=$r2"
        }
    }
}
