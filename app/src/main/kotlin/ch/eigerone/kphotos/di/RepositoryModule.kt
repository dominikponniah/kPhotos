/*
 * Photos for Proton
 * Copyright (C) 2026 Akoos <https://akoos.eu>
 *
 * Source:  https://github.com/gitakoos/proton-photos
 * Website: https://www.photosforproton.eu
 *
 * This file is part of Photos for Proton.
 *
 * Photos for Proton is free software: you can redistribute it and/or modify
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
import ch.eigerone.kphotos.data.offline.ReplaceFollowSource
import ch.eigerone.kphotos.data.preferences.FreeUpUncheckedStoreImpl
import ch.eigerone.kphotos.data.preferences.ShortCloudCopyStoreImpl
import ch.eigerone.kphotos.data.repository.kdrive.KDriveClaimedSize
import ch.eigerone.kphotos.data.repository.kdrive.KDriveReplaceFollowSource
import ch.eigerone.kphotos.data.repository.LocalMediaRepositoryImpl
import ch.eigerone.kphotos.data.repository.SyncStateRepositoryImpl
import ch.eigerone.kphotos.domain.repository.DrivePhotoRepository
import ch.eigerone.kphotos.domain.repository.FreeUpUncheckedStore
import ch.eigerone.kphotos.domain.repository.DriveCopyClaimedSize
import ch.eigerone.kphotos.domain.repository.ShortCloudCopyStore
import ch.eigerone.kphotos.domain.repository.LocalMediaRepository
import ch.eigerone.kphotos.domain.repository.SyncStateRepository
import ch.eigerone.kphotos.domain.usecase.CloudPhotoExifRewriter
import ch.eigerone.kphotos.domain.usecase.CloudPhotoExifRewriterImpl
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindLocalMediaRepository(impl: LocalMediaRepositoryImpl): LocalMediaRepository

    @Binds
    @Singleton
    abstract fun bindDrivePhotoRepository(impl: ch.eigerone.kphotos.data.repository.kdrive.RoutingDrivePhotoRepository): DrivePhotoRepository

    @Binds
    @Singleton
    abstract fun bindSyncStateRepository(impl: SyncStateRepositoryImpl): SyncStateRepository

    @Binds
    @Singleton
    abstract fun bindCloudPhotoExifRewriter(impl: CloudPhotoExifRewriterImpl): CloudPhotoExifRewriter

    @Binds
    @Singleton
    abstract fun bindFreeUpUncheckedStore(impl: FreeUpUncheckedStoreImpl): FreeUpUncheckedStore

    @Binds
    @Singleton
    abstract fun bindShortCloudCopyStore(impl: ShortCloudCopyStoreImpl): ShortCloudCopyStore

    @Binds
    @Singleton
    abstract fun bindChangedCopyReplaceStore(
        impl: ch.eigerone.kphotos.data.preferences.ChangedCopyReplaceStoreImpl,
    ): ch.eigerone.kphotos.domain.repository.ChangedCopyReplaceStore

    @Binds
    @Singleton
    abstract fun bindDriveCopyClaimedSize(impl: KDriveClaimedSize): DriveCopyClaimedSize

    @Binds
    @Singleton
    abstract fun bindReplaceFollowSource(impl: KDriveReplaceFollowSource): ReplaceFollowSource
}
