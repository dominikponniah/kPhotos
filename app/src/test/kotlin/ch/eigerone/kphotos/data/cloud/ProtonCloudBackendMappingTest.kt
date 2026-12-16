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

package ch.eigerone.kphotos.data.cloud

import ch.eigerone.kphotos.data.sdk.EventBatch
import ch.eigerone.kphotos.data.sdk.SdkDownloadException
import ch.eigerone.kphotos.data.sdk.SdkEventException
import ch.eigerone.kphotos.data.sdk.SdkListedPhoto
import ch.eigerone.kphotos.data.sdk.SdkListingException
import ch.eigerone.kphotos.data.sdk.SdkThumbnailMissingException
import ch.eigerone.kphotos.data.sdk.SdkTrashException
import ch.eigerone.kphotos.data.sdk.SdkUploadException
import ch.eigerone.kphotos.data.sdk.SdkUploadResult
import me.proton.drive.sdk.entity.ThumbnailType
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.time.Instant

class ProtonCloudBackendMappingTest {

    @Test
    fun thumbnailSizesMapToTheSdkTypes() {
        assertEquals(ThumbnailType.THUMBNAIL, CloudThumbnailSize.SMALL.toSdk())
        assertEquals(ThumbnailType.PREVIEW, CloudThumbnailSize.LARGE.toSdk())
    }

    @Test
    fun accountIdBecomesTheProtonUserId() {
        assertEquals("u-1", CloudAccountId("u-1").toUserId().id)
    }

    @Test
    fun listedPhotoKeepsIdAndCaptureTime() {
        assertEquals(CloudListedPhoto("link-9", 1_700_000_000L), SdkListedPhoto("link-9", 1_700_000_000L).toCloud())
    }

    @Test
    fun uploadResultKeepsLinkAndRevision() {
        assertEquals(CloudUploadResult("l", "r"), SdkUploadResult("l", "r").toCloud())
    }

    @Test
    fun eventBatchKeepsEverythingIncludingLostContinuity() {
        val batch = EventBatch(upserts = listOf("a", "b"), deletes = listOf("c"), cursor = "cur-2", continuityLost = true)
        assertEquals(CloudChangeBatch(listOf("a", "b"), listOf("c"), "cur-2", true), batch.toCloud())
    }

    @Test
    fun uploadRequestCarriesItsFieldsToTheSdkUpload() {
        val sha1 = byteArrayOf(1, 2, 3)
        val thumb = byteArrayOf(9)
        val request = CloudUploadRequest(
            uploadUri = "content://x/1",
            name = "IMG_1.jpg",
            mediaType = "image/jpeg",
            fileSize = 42L,
            capturedAt = Instant.ofEpochSecond(1_700_000_000L),
            livePhotoMainNodeId = "main-uid",
            tagIds = emptyList(),
            extraMetadata = mapOf("k" to byteArrayOf(7)),
            thumbnails = mapOf(CloudThumbnailSize.SMALL to thumb),
            sha1 = sha1,
            matchingBefore = listOf(CloudUploadResult("l", "r")),
        )
        val sdk = request.toSdkUpload()
        assertEquals("content://x/1", sdk.uploadUri)
        assertEquals("IMG_1.jpg", sdk.name)
        assertEquals("image/jpeg", sdk.mediaType)
        assertEquals(42L, sdk.fileSize)
        assertEquals(Instant.ofEpochSecond(1_700_000_000L), sdk.time)
        assertEquals("main-uid", sdk.mainPhotoUid)
        assertTrue(sdk.tags.isEmpty())
        assertArrayEquals(sha1, sdk.sha1)
        assertArrayEquals(thumb, sdk.thumbnails.getValue(ThumbnailType.THUMBNAIL))
        assertEquals(listOf(SdkUploadResult("l", "r")), sdk.matchingBefore)
    }

    @Test
    fun missingThumbnailBecomesTheDedicatedCloudException() {
        try {
            cloudCall { throw SdkThumbnailMissingException("none") }
            fail("expected an exception")
        } catch (e: CloudThumbnailMissingException) {
            assertEquals("none", e.message)
        }
    }

    @Test
    fun otherSdkFailuresBecomeCloudBackendExceptionsKeepingTheCause() {
        val failures: List<Throwable> = listOf(
            SdkListingException("l"),
            SdkUploadException("u"),
            SdkDownloadException("d"),
            SdkTrashException("t"),
            SdkEventException("e"),
        )
        for (failure in failures) {
            try {
                cloudCall { throw failure }
                fail("expected an exception for ${failure.message}")
            } catch (e: CloudBackendException) {
                assertFalse(e is CloudThumbnailMissingException)
                assertSame(failure, e.cause)
                assertEquals(failure.message, e.message)
            }
        }
    }

    @Test
    fun unrelatedFailuresPassThroughUntouched() {
        val boom = IllegalArgumentException("boom")
        try {
            cloudCall { throw boom }
            fail("expected an exception")
        } catch (e: IllegalArgumentException) {
            assertSame(boom, e)
        }
    }

    @Test
    fun successfulCallsReturnTheirValue() {
        assertEquals(5, cloudCall { 5 })
    }
}
