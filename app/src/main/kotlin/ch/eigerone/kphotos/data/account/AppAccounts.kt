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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import me.proton.core.accountmanager.domain.AccountManager
import ch.eigerone.kphotos.domain.entity.UserId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The part of account management the app's screens and workers use: which account is the current one, and
 * signing it out. It exists so the app does not depend on one cloud's account manager: Proton's
 * [AccountManager] stands behind it today, and a kDrive account can stand behind it too.
 *
 * The account is identified by Proton Core's [UserId], which is only a string. A kDrive account gets an id
 * of its own (see the kDrive account source), so the code that keys data per account keeps working.
 */
interface AppAccounts {
    /** The current account's id, or null when none is signed in. Emits again on sign-in, sign-out and switch. */
    fun getPrimaryUserId(): Flow<UserId?>

    /** Signs the account out. */
    suspend fun disableAccount(userId: UserId)
}

/** The Proton account manager behind [AppAccounts]. It adds no behaviour. */
@Singleton
class ProtonAppAccounts @Inject constructor(
    private val accountManager: AccountManager,
) : AppAccounts {
    override fun getPrimaryUserId(): Flow<UserId?> = accountManager.getPrimaryUserId().map { it?.let { id -> UserId(id.id) } }

    override suspend fun disableAccount(userId: UserId) {
        accountManager.disableAccount(me.proton.core.domain.entity.UserId(userId.id))
    }
}
