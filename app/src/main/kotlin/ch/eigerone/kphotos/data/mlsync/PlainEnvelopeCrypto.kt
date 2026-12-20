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


package ch.eigerone.kphotos.data.mlsync

import ch.eigerone.kphotos.domain.entity.UserId
import java.security.MessageDigest
import javax.inject.Inject

/**
 * The [EnvelopeCrypto] for kDrive accounts: no encryption, as decided for this port. The snapshot files in
 * `.kphotos/` are therefore readable by anyone who can read the drive. The envelope's integrity check stays:
 * its trailer carries a SHA-256 over the chunk hashes, so a damaged or cut-off file is refused as corrupt.
 * There are no keys, so the key objects below are placeholders and every snapshot opens for every account.
 */
class PlainEnvelopeCrypto @Inject constructor() : EnvelopeCrypto {

    @Suppress("UNUSED_PARAMETER")
    suspend fun sealKeys(userId: UserId): EnvelopeSealKeys = EnvelopeSealKeys(recipientPublicKey = PLAIN, signingKey = ByteArray(1))

    @Suppress("UNUSED_PARAMETER")
    suspend fun openKeys(userId: UserId, refreshAddresses: Boolean = false, includeDisabled: Boolean = false): EnvelopeOpenKeys =
        EnvelopeOpenKeys(listOf(ByteArray(1)), listOf(PLAIN))

    override fun generateSessionKey(): ByteArray = ByteArray(1)

    override fun wrapSessionKey(sessionKey: ByteArray, recipientPublicKey: String): ByteArray = sessionKey.copyOf()

    override fun unwrapSessionKey(wrappedKey: ByteArray, decryptionKey: ByteArray): ByteArray? = wrappedKey.copyOf()

    override fun encryptChunk(plain: ByteArray, sessionKey: ByteArray): ByteArray = plain.copyOf()

    override fun decryptChunk(cipher: ByteArray, sessionKey: ByteArray): ByteArray? = cipher.copyOf()

    override fun sign(data: ByteArray, signingKey: ByteArray): ByteArray = digest(data)

    override fun verify(data: ByteArray, signature: ByteArray, verificationKeys: List<String>): Boolean =
        MessageDigest.isEqual(digest(data), signature)

    private fun digest(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    private companion object {
        const val PLAIN = "plain"
    }
}
