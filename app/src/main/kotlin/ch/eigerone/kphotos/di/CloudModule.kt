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
import ch.eigerone.kphotos.data.cloud.CloudAccountSource
import ch.eigerone.kphotos.data.cloud.CloudBackend
import ch.eigerone.kphotos.data.cloud.ProtonCloudAccountSource
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveBackend
import javax.inject.Singleton

/**
 * Binds the one [CloudBackend] the app runs against. That is kDrive. The account source still reads the
 * Proton account list until the Proton accounts are removed.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class CloudModule {
    @Binds
    @Singleton
    abstract fun bindCloudBackend(impl: KDriveBackend): CloudBackend

    @Binds
    @Singleton
    abstract fun bindCloudAccountSource(impl: ProtonCloudAccountSource): CloudAccountSource
}
