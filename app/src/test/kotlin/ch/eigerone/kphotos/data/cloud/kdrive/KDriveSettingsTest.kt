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
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class KDriveSettingsTest {
    private class MemoryStore : KeyValueStore {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun putAll(entries: Map<String, String?>) {
            entries.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        }
    }

    private fun newKey(): SecretKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    private val config = KDriveConfig(driveId = 42, folderId = 7, folderName = "Photos")

    @Test
    fun cipherRoundTripsAndUsesAFreshIvEachTime() {
        val key = newKey()
        val cipher = AesGcmCipher({ key })
        val a = cipher.seal("secret".toByteArray())
        val b = cipher.seal("secret".toByteArray())
        assertFalse(a.contentEquals(b))
        assertEquals("secret", String(cipher.open(a)))
    }

    @Test
    fun cipherRejectsTamperedAndForeignData() {
        val cipher = AesGcmCipher({ newKey() }.let { k -> val key = k(); { key } })
        val sealed = cipher.seal("secret".toByteArray())
        sealed[sealed.size - 1] = (sealed.last().toInt() xor 1).toByte()
        assertTrue(runCatching { cipher.open(sealed) }.exceptionOrNull() is GeneralSecurityException)
        val other = AesGcmCipher({ newKey() }.let { k -> val key = k(); { key } })
        assertTrue(runCatching { other.open(cipher.seal("x".toByteArray())) }.exceptionOrNull() is GeneralSecurityException)
    }

    @Test
    fun tokenIsNotStoredInPlainText() {
        val store = MemoryStore()
        val key = newKey()
        KDriveSettings(store, AesGcmCipher({ key })).signIn("tok-123", config)
        assertTrue(store.map.values.none { it.contains("tok-123") })
    }

    @Test
    fun signInSurvivesARestartAndHandsTheTokenToItsOwnAccountOnly() = runBlocking {
        val store = MemoryStore()
        val key = newKey()
        KDriveSettings(store, AesGcmCipher({ key })).signIn("  tok-123 ", config)
        val again = KDriveSettings(store, AesGcmCipher({ key }))
        assertEquals(config, again.config.value)
        assertEquals("tok-123", again.tokenFor(config.account))
        assertNull(again.tokenFor(CloudAccountId("kdrive:43")))
        assertNull(again.tokenFor(CloudAccountId("someone")))
    }

    @Test
    fun signOutRemovesEverything() = runBlocking {
        val store = MemoryStore()
        val settings = KDriveSettings(store, AesGcmCipher({ newKey().let { k -> k } }.let { val key = newKey(); { key } }))
        settings.signIn("tok", config)
        settings.signOut()
        assertNull(settings.config.value)
        assertNull(settings.tokenFor(config.account))
        assertTrue(store.map.isEmpty())
    }

    @Test
    fun anUnreadableTokenMeansSignedOut() {
        val store = MemoryStore()
        KDriveSettings(store, AesGcmCipher({ newKey() }.let { val key = it(); { key } })).signIn("tok", config)
        val lostKey = KDriveSettings(store, AesGcmCipher({ newKey() }.let { val key = it(); { key } }))
        assertNull(lostKey.config.value)
        assertTrue(store.map.isEmpty())
    }

    @Test
    fun changeFolderKeepsTheTokenAndDrive() = runBlocking {
        val store = MemoryStore()
        val key = newKey()
        val settings = KDriveSettings(store, AesGcmCipher({ key }))
        settings.signIn("tok", config)
        settings.changeFolder(9, "Bilder")
        val again = KDriveSettings(store, AesGcmCipher({ key }))
        assertEquals(KDriveConfig(42, 9, "Bilder"), again.config.value)
        assertNotNull(again.tokenFor(again.config.value!!.account))
        assertEquals("42:9", again.config.value!!.scope.value)
    }

    @Test
    fun aBlankTokenIsRefused() {
        val settings = KDriveSettings(MemoryStore(), AesGcmCipher({ newKey() }.let { val key = it(); { key } }))
        assertTrue(runCatching { settings.signIn("  ", config) }.exceptionOrNull() is IllegalArgumentException)
        assertNull(settings.config.value)
    }
}
