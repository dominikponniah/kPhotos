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
import eu.akoos.photos.data.cloud.CloudAccountSource
import eu.akoos.photos.data.cloud.CloudBackend
import eu.akoos.photos.data.cloud.ProtonCloudAccountSource
import eu.akoos.photos.data.cloud.ProtonCloudBackend
import javax.inject.Singleton

/**
 * Binds the one [CloudBackend] the app runs against. Today that is Proton, so behaviour is unchanged. The
 * kDrive implementation replaces these two bindings (or sits behind a switch) in a later phase.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class CloudModule {
    @Binds
    @Singleton
    abstract fun bindCloudBackend(impl: ProtonCloudBackend): CloudBackend

    @Binds
    @Singleton
    abstract fun bindCloudAccountSource(impl: ProtonCloudAccountSource): CloudAccountSource
}
