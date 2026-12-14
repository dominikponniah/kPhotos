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

package eu.akoos.photos.data.cloud

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import me.proton.core.accountmanager.domain.AccountManager
import javax.inject.Inject
import javax.inject.Singleton

/** Which cloud account the app is signed in to right now, or null when signed out. */
interface CloudAccountSource {
    val backendId: CloudBackendId

    /** The signed-in account; emits again on sign-in, sign-out and account switch. */
    fun observeAccount(): Flow<CloudAccountId?>
}

/** The primary Proton account of the app's account manager. */
@Singleton
class ProtonCloudAccountSource @Inject constructor(
    private val accountManager: AccountManager,
) : CloudAccountSource {
    override val backendId: CloudBackendId = CloudBackendId.PROTON

    override fun observeAccount(): Flow<CloudAccountId?> =
        accountManager.getPrimaryUserId().map { userId -> userId?.let { CloudAccountId(it.id) } }
}
