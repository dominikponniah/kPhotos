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


package ch.eigerone.kphotos.data.account

import ch.eigerone.kphotos.data.cloud.kdrive.AesGcmCipher
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveConfig
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveSettings
import ch.eigerone.kphotos.data.cloud.kdrive.KeyValueStore
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import ch.eigerone.kphotos.domain.entity.UserId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import javax.crypto.KeyGenerator

class SwitchingAppAccountsTest {
    private val store = object : KeyValueStore {
        val map = HashMap<String, String>()
        override fun get(key: String) = map[key]
        override fun putAll(entries: Map<String, String?>) {
            entries.forEach { (k, v) -> if (v == null) map.remove(k) else map[k] = v }
        }
    }
    private val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
    private val settings = KDriveSettings(store, AesGcmCipher({ key }))
    private val protonId = MutableStateFlow<UserId?>(UserId("proton-user"))
    private val proton = mockk<ProtonAppAccounts>(relaxed = true) { every { getPrimaryUserId() } returns protonId }
    private val kdriveAccounts = KDriveAppAccounts(settings)
    private val switching = SwitchingAppAccounts(proton, kdriveAccounts)

    @Test
    fun protonIsUsedWhileNoKDriveIsSignedIn() = runBlocking {
        assertEquals(UserId("proton-user"), switching.getPrimaryUserId().first())
    }

    @Test
    fun aSignedInKDriveWinsAndHasAStableSyntheticId() = runBlocking {
        settings.signIn("tok", KDriveConfig(42, 7, "Photos"))
        assertEquals(UserId("kdrive:42"), switching.getPrimaryUserId().first())
    }

    @Test
    fun signingOutOfKDriveFallsBackToProton() = runBlocking {
        settings.signIn("tok", KDriveConfig(42, 7, "Photos"))
        switching.disableAccount(UserId("kdrive:42"))
        assertNull(settings.config.value)
        assertEquals(UserId("proton-user"), switching.getPrimaryUserId().first())
        coVerify(exactly = 0) { proton.disableAccount(any()) }
    }

    @Test
    fun aProtonIdGoesToProtonAndLeavesKDriveAlone() = runBlocking {
        settings.signIn("tok", KDriveConfig(42, 7, "Photos"))
        switching.disableAccount(UserId("proton-user"))
        coVerify(exactly = 1) { proton.disableAccount(UserId("proton-user")) }
        assertEquals(42L, settings.config.value?.driveId)
    }

    @Test
    fun aKDriveIdThatIsNotTheSignedInDriveChangesNothing() = runBlocking {
        settings.signIn("tok", KDriveConfig(42, 7, "Photos"))
        switching.disableAccount(UserId("kdrive:99"))
        assertEquals(42L, settings.config.value?.driveId)
    }
}
