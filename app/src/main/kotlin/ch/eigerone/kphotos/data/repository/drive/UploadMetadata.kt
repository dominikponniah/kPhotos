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

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream

/** Phase reported by an upload's progress callback. Each phase emits its own 0 to totalBytes curve. */
enum class UploadPhase { Encrypting, Uploading }

/**
 * Source-derived metadata for an upload, resolved before any strip pass and already gated against the user's
 * metadata-strip settings. All fields are nullable; a null block is simply left out.
 *
 *  - [latitude]/[longitude]: present only when GPS is NOT stripped.
 *  - [cameraOrientation]: raw EXIF orientation (1..8).
 *  - [cameraCaptureTimeIso]: ISO_INSTANT capture time.
 *  - [cameraDevice]: EXIF model, present only when camera info is NOT stripped.
 *  - [subjectCoordinates]: [Top,Left,Bottom,Right] from EXIF SubjectArea.
 *  - [displayWidth]/[displayHeight]: rotation-corrected dimensions.
 *  - [durationMillis]: video length read from the source container.
 *  - [replacesLinkId]: the photo this upload takes the place of; null for any other upload.
 */
data class UploadXAttrMetadata(
    val latitude: Double? = null,
    val longitude: Double? = null,
    val cameraOrientation: Int? = null,
    val cameraCaptureTimeIso: String? = null,
    val cameraDevice: String? = null,
    val subjectCoordinates: IntArray? = null,
    val displayWidth: Int? = null,
    val displayHeight: Int? = null,
    val durationMillis: Long? = null,
    val replacesLinkId: String? = null,
)

/** The longest edge of a grid thumbnail. */
internal const val THUMBNAIL_DEFAULT_MAX_PX = 512

/** The size budget of a grid thumbnail. */
internal const val THUMBNAIL_DEFAULT_MAX_BYTES = 64 * 1024

/** Compresses [bitmap] to JPEG, stepping quality down until the result fits [maxBytes] or the floor is hit. */
internal fun compressJpegToBudget(bitmap: Bitmap, maxBytes: Int): ByteArray {
    var bytes = ByteArray(0)
    for (q in intArrayOf(90, 80, 70, 60, 50, 40, 30, 20, 10)) {
        bytes = ByteArrayOutputStream().use { out ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, q, out); out.toByteArray()
        }
        if (bytes.size <= maxBytes) break
    }
    return bytes
}
