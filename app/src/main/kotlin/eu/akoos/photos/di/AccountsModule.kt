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

package eu.akoos.photos.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import eu.akoos.photos.data.account.AppAccounts
import eu.akoos.photos.data.account.ProtonAppAccounts
import javax.inject.Singleton

/** Binds the account view the app uses. Today it is Proton's; a kDrive account replaces or joins it later. */
@Module
@InstallIn(SingletonComponent::class)
abstract class AccountsModule {
    @Binds
    @Singleton
    abstract fun bindAppAccounts(impl: ProtonAppAccounts): AppAccounts
}
