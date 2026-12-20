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

import ch.eigerone.kphotos.data.cloud.kdrive.KDriveAccountIds
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import ch.eigerone.kphotos.domain.entity.UserId
import javax.inject.Inject
import javax.inject.Singleton

/** The signed-in kDrive as an account: id "kdrive:<drive id>". Signing out forgets the token. */
@Singleton
class KDriveAppAccounts @Inject constructor(
    private val settings: KDriveSettings,
) : AppAccounts {
    override fun getPrimaryUserId(): Flow<UserId?> = settings.config.map { config -> config?.let { UserId(it.account.value) } }

    override suspend fun disableAccount(userId: UserId) {
        if (settings.config.value?.account?.value == userId.id) settings.signOut()
    }
}

/**
 * What the app sees while both clouds exist: a signed-in kDrive wins, otherwise the Proton account. Signing out
 * goes to the cloud the account belongs to. Proton is removed in a later phase, then this collapses to kDrive.
 */
@Singleton
class SwitchingAppAccounts @Inject constructor(
    private val proton: ProtonAppAccounts,
    private val kdrive: KDriveAppAccounts,
) : AppAccounts {
    override fun getPrimaryUserId(): Flow<UserId?> =
        combine(kdrive.getPrimaryUserId(), proton.getPrimaryUserId()) { k, p -> k ?: p }.distinctUntilChanged()

    override suspend fun disableAccount(userId: UserId) {
        if (KDriveAccountIds.isKDrive(userId.id)) kdrive.disableAccount(userId) else proton.disableAccount(userId)
    }
}
