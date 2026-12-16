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

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Seals small secrets (the kDrive token) so they are not kept in plain text. */
interface SecretCipher {
    fun seal(plain: ByteArray): ByteArray

    /** Throws [GeneralSecurityException] when [sealed] was altered or sealed with another key. */
    @Throws(GeneralSecurityException::class)
    fun open(sealed: ByteArray): ByteArray
}

/**
 * AES-256-GCM. The cipher makes the IV itself: the Android Keystore refuses an IV the caller supplies (keys are
 * created with randomized encryption required). Sealed bytes are IV (12) followed by ciphertext and tag.
 */
class AesGcmCipher(private val key: () -> SecretKey) : SecretCipher {
    override fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val iv = cipher.iv
        if (iv == null || iv.size != IV_BYTES) throw GeneralSecurityException("unexpected IV length")
        return iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray {
        if (sealed.size <= IV_BYTES) throw GeneralSecurityException("sealed data too short")
        val cipher = Cipher.getInstance(TRANSFORM).apply {
            init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed.copyOfRange(0, IV_BYTES)))
        }
        return cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/** The app's AES key in the Android Keystore: created once, never leaves the secure hardware or Keystore process. */
object AndroidKeystoreKey {
    private const val PROVIDER = "AndroidKeyStore"

    @Synchronized
    fun getOrCreate(alias: String): SecretKey {
        val store = KeyStore.getInstance(PROVIDER).apply { load(null) }
        (store.getKey(alias, null) as? SecretKey)?.let { return it }
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).apply { init(spec) }.generateKey()
    }
}

/** A small string key-value store, so the settings can be tested without Android. */
interface KeyValueStore {
    fun get(key: String): String?

    /** Writes all entries in one step; a null value removes the key. */
    fun putAll(entries: Map<String, String?>)
}

class SharedPreferencesStore(private val prefs: SharedPreferences) : KeyValueStore {
    override fun get(key: String): String? = prefs.getString(key, null)

    override fun putAll(entries: Map<String, String?>) {
        val editor = prefs.edit()
        entries.forEach { (k, v) -> if (v == null) editor.remove(k) else editor.putString(k, v) }
        // commit(): a sign-in must be on disk before the app reports it signed in.
        editor.commit()
    }
}
