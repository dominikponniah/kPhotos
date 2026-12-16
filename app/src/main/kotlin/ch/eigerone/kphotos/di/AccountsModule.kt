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

package ch.eigerone.kphotos.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import ch.eigerone.kphotos.data.account.AppAccounts
import ch.eigerone.kphotos.data.account.SwitchingAppAccounts
import javax.inject.Singleton

/** Binds the account view the app uses: a signed-in kDrive wins, otherwise the Proton account. */
@Module
@InstallIn(SingletonComponent::class)
abstract class AccountsModule {
    @Binds
    @Singleton
    abstract fun bindAppAccounts(impl: SwitchingAppAccounts): AppAccounts
}
