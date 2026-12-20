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

package ch.eigerone.kphotos.data.crypto

import android.util.Base64
import android.util.Log
import ch.eigerone.kphotos.util.toLowerHex
import me.proton.core.crypto.common.context.CryptoContext
import me.proton.core.crypto.common.pgp.PGPHeader
import me.proton.core.crypto.common.pgp.PacketType
import me.proton.core.crypto.common.pgp.SessionKey
import me.proton.core.crypto.common.pgp.SignatureContext
import me.proton.core.crypto.common.pgp.VerificationStatus
import ch.eigerone.kphotos.domain.entity.UserId
import me.proton.core.key.domain.decryptData
import me.proton.core.key.domain.decryptSessionKey
import me.proton.core.key.domain.useKeys
import me.proton.core.user.domain.repository.UserAddressRepository
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Drive signature contexts the server checks against (mirror of android-drive's SignatureContexts).
 * All critical. The SDK exposes contexts ONLY for share-member ops — NodePassphrase, Manifest,
 * ContentKeyPacket, Name and Block sign without one, so we deliberately don't add notations there
 * (doing so produces signatures the server/web client refuse to verify).
 */
internal object DriveSignatureContexts {
    val INVITER = SignatureContext(value = "drive.share-member.inviter", isCritical = true)
    val MEMBER  = SignatureContext(value = "drive.share-member.member", isCritical = true)
    val EXTERNAL = SignatureContext(value = "drive.share-member.external-invitation", isCritical = true)
}

private const val TAG = "DriveCrypto"

/**
 * Extracts (latitude, longitude) from a plaintext XAttr JSON blob produced by [DriveCryptoHelper].
 * The Location block is optional (absent when the photo had no GPS), so a missing/malformed block
 * returns null. Coordinates outside the valid WGS84 ranges, and the 0, 0 written for no fix, are rejected.
 * Pure and main-process safe.
 */
fun parsePhotoLocation(xAttrJson: String): Pair<Double, Double>? = runCatching {
    val location = JSONObject(xAttrJson).optJSONObject("Location") ?: return@runCatching null
    if (!location.has("Latitude") || !location.has("Longitude")) return@runCatching null
    val lat = location.getDouble("Latitude")
    val lon = location.getDouble("Longitude")
    if (ch.eigerone.kphotos.data.db.entity.isUsableGpsFix(lat, lon)) lat to lon else null
}.getOrNull()

/**
 * Whether a plaintext XAttr JSON blob carries a Camera block. This app writes one for every image upload
 * and for the metadata editor's replacement copy, with a Location whenever it means the photo to have a
 * place. Pure and main-process safe.
 */
fun xAttrRecordsCamera(xAttrJson: String): Boolean =
    runCatching { JSONObject(xAttrJson).optJSONObject("Camera") != null }.getOrDefault(false)

/**
 * Whether a cloud photo's own file may give the map a place its XAttr does not hold. Not for an image whose
 * XAttr records a Camera block without a Location: a fix still in its file may be one the user removed, or
 * stripped at upload, where the file itself could not be rewritten, and a removed place always wins. Nor
 * for an image whose XAttr exists but could not be decrypted ([hasXAttr] with a null [xAttrJson]). Pure.
 */
fun fileMayFillPlace(mimeType: String, hasXAttr: Boolean, xAttrJson: String?): Boolean = when {
    !mimeType.startsWith("image/") -> true
    !hasXAttr -> true
    xAttrJson == null -> false
    else -> !xAttrRecordsCamera(xAttrJson)
}

/**
 * Extracts a video's duration, in MILLISECONDS, from the Media block of a plaintext XAttr JSON blob
 * produced by [DriveCryptoHelper]. Drive stores Media.Duration in SECONDS (see the upload path, which
 * divides the source milliseconds by 1000 and writes a trimmed decimal), so the value is read as a
 * number (an int, a long, or a float like 7.5), multiplied by 1000 to restore the
 * milliseconds the UI formats with. The Media block is absent for images and for legacy videos, so a
 * missing/malformed value or a non-positive duration returns null. Pure and main-process safe.
 */
fun parsePhotoDuration(xAttrJson: String): Long? = runCatching {
    val media = JSONObject(xAttrJson).optJSONObject("Media") ?: return@runCatching null
    val raw = media.opt("Duration") ?: return@runCatching null
    val seconds = when (raw) {
        is Number -> raw.toDouble()
        is String -> raw.toDoubleOrNull() ?: return@runCatching null
        else -> return@runCatching null
    }
    if (seconds <= 0.0) return@runCatching null
    Math.round(seconds * 1000.0)
}.getOrNull()

/**
 * The plaintext size an upload declared for its file, the Common.Size of a plaintext XAttr JSON blob: the
 * byte count the uploading client set out to send (the SDK reports it as the revision's claimed size). Drive
 * stores the encrypted blocks apart from it, and the link's own Size counts encrypted storage. A missing,
 * malformed or non-positive value returns null. Pure and main-process safe.
 */
fun parseXAttrClaimedSize(xAttrJson: String): Long? = runCatching {
    val common = JSONObject(xAttrJson).optJSONObject("Common") ?: return@runCatching null
    if (!common.has("Size")) return@runCatching null
    common.getLong("Size").takeIf { it > 0L }
}.getOrNull()

/**
 * The xAttr section a photo uploaded to take another's place carries beside Common, Media, Location and
 * Camera: `"PhotosForProton": {"Replaces": "<link id>"}`, naming the link it replaced. The desktop app writes
 * and reads the same section; Drive keeps it as claimed additional metadata.
 */
const val REPLACES_MARK_SECTION = "PhotosForProton"
const val REPLACES_MARK_KEY = "Replaces"

/** The link id a plaintext XAttr JSON blob says its photo replaced, or null when it carries no mark. Pure. */
fun parseReplacesMark(xAttrJson: String): String? = runCatching {
    val mark = JSONObject(xAttrJson).optJSONObject(REPLACES_MARK_SECTION) ?: return@runCatching null
    (mark.opt(REPLACES_MARK_KEY) as? String)?.takeIf { it.isNotEmpty() }
}.getOrNull()

/** The SHA-1 a plaintext XAttr JSON blob records for its file (Common.Digests.SHA1), lower-cased; null when absent. Pure. */
fun parseXAttrSha1(xAttrJson: String): String? = runCatching {
    val digests = JSONObject(xAttrJson).optJSONObject("Common")?.optJSONObject("Digests") ?: return@runCatching null
    (digests.opt("SHA1") as? String)?.takeIf { it.isNotEmpty() }?.lowercase()
}.getOrNull()

/**
 * The plaintext xAttr JSON of a photo or video upload. Mirrors Drive Android's `XAttrPhotoAdditionalMetadata`
 * field-for-field: Common (ModificationTime/Size/BlockSizes/Digests), Media (Width/Height/Duration), optional
 * Location (Latitude/Longitude) and Camera (CaptureTime/Device/Orientation/SubjectCoordinates), and, for a
 * photo uploaded to take another's place, the [REPLACES_MARK_SECTION] naming the link it replaces. Pure.
 */
internal fun photoXAttrJson(
    modificationTimeIso: String,
    sizeBytes: Long,
    blockSizes: List<Long>,
    width: Int,
    height: Int,
    durationMillis: Long,
    sha1HexDigest: String? = null,
    latitude: Double? = null,
    longitude: Double? = null,
    cameraOrientation: Int? = null,
    cameraCaptureTimeIso: String? = null,
    cameraDevice: String? = null,
    subjectCoordinates: IntArray? = null,
    replacesLinkId: String? = null,
): String {
    val blockSizesJson = blockSizes.joinToString(",", "[", "]")
    // Common.Digests.SHA1 is required: Drive rejects payloads omitting it ("Cannot build photo
    // payload without a content hash"), and it's the same digest the wire ContentHash HMAC uses.
    val digestsClause = if (!sha1HexDigest.isNullOrEmpty()) {
        ""","Digests":{"SHA1":"$sha1HexDigest"}"""
    } else ""
    // Drive's duration is seconds; MediaStore.DURATION is milliseconds. Convert, or every video
    // renders 1000× (a 7 s clip shows as "2:03:45" on the Drive web grid).
    val durationSeconds = durationMillis / 1000.0
    val durationLiteral = if (durationMillis == 0L) "0" else "%.3f".format(java.util.Locale.US, durationSeconds).trimEnd('0').trimEnd('.')
    // Location block, only when the caller supplied coords (i.e. GPS not stripped).
    val locationClause = if (latitude != null && longitude != null &&
        ch.eigerone.kphotos.data.db.entity.isUsableGpsFix(latitude, longitude)
    ) {
        val lat = "%s".format(java.util.Locale.US, latitude)
        val lon = "%s".format(java.util.Locale.US, longitude)
        ""","Location":{"Latitude":$lat,"Longitude":$lon}"""
    } else ""
    // Camera block: Orientation is the raw EXIF orientation int (1..8), NOT degrees, matching
    // XAttr.Camera. Device/CaptureTime/SubjectCoordinates are each optional.
    val cameraClause = if (cameraOrientation != null || cameraCaptureTimeIso != null ||
        cameraDevice != null || subjectCoordinates != null) {
        buildString {
            append(""","Camera":{""")
            val parts = mutableListOf<String>()
            cameraCaptureTimeIso?.let { parts.add(""""CaptureTime":"${jsonEscape(it)}"""") }
            cameraDevice?.let { parts.add(""""Device":"${jsonEscape(it)}"""") }
            cameraOrientation?.let { parts.add(""""Orientation":$it""") }
            subjectCoordinates?.takeIf { it.size == 4 }?.let { rect ->
                parts.add(
                    """"SubjectCoordinates":{"Top":${rect[0]},"Left":${rect[1]},"Bottom":${rect[2]},"Right":${rect[3]}}"""
                )
            }
            append(parts.joinToString(","))
            append("}")
        }
    } else ""
    val replacesClause = replacesLinkId?.takeIf { it.isNotEmpty() }
        ?.let { ""","$REPLACES_MARK_SECTION":{"$REPLACES_MARK_KEY":"${jsonEscape(it)}"}""" }
        .orEmpty()
    return buildString {
        append("""{"Common":{"ModificationTime":"$modificationTimeIso","Size":$sizeBytes,"BlockSizes":$blockSizesJson""")
        append(digestsClause)
        append("""},"Media":{"Width":$width,"Height":$height,"Duration":$durationLiteral}""")
        append(locationClause)
        append(cameraClause)
        append(replacesClause)
        append("}")
    }
}

/** Escapes a string for embedding in a manually-built JSON literal (Device names can carry
 *  quotes/backslashes). Covers the control chars that would otherwise break xAttr parsing. */
private fun jsonEscape(s: String): String = buildString {
    for (c in s) when (c) {
        '\\' -> append("\\\\")
        '"' -> append("\\\"")
        '\n' -> append("\\n")
        '\r' -> append("\\r")
        '\t' -> append("\\t")
        else -> if (c < ' ') append("\\u%04x".format(c.code)) else append(c)
    }
}

data class NodeKeyMaterial(
    val armoredPrivateKey: String,
    val passphraseBytes: ByteArray,
    val publicKeyArmored: String,
    val unlockedKeyBytes: ByteArray,
)

data class AddressSigningKey(
    val email: String,
    val addressId: String,
    val unlockedKeyBytes: ByteArray,
    /** Armored public key of the primary address. Used when we need to encrypt to ourselves. */
    val publicKeyArmored: String,
    /**
     * Server-side ID of the key whose private half is [unlockedKeyBytes]. Required by
     * `POST /drive/photos/volumes` (the `AddressKeyID` field) to tag the new Photos share with the
     * key that signed its passphrase.
     */
    val addressKeyId: String,
)

/** Result of a decrypt-and-verify operation: plaintext bytes plus whether the signature matched. */
data class VerifiedBytes(val data: ByteArray, val verified: Boolean) {
    override fun equals(other: Any?): Boolean = other is VerifiedBytes &&
        data.contentEquals(other.data) && verified == other.verified
    override fun hashCode(): Int = 31 * data.contentHashCode() + verified.hashCode()
}
