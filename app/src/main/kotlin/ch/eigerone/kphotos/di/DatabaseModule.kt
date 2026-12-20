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

import android.content.Context
import androidx.room.Room
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import ch.eigerone.kphotos.data.db.dao.FaceCurationTimeDao
import ch.eigerone.kphotos.data.db.dao.LocalExifCheckDao
import ch.eigerone.kphotos.data.db.dao.AlbumOrderDao
import ch.eigerone.kphotos.data.db.dao.PendingCloudCompressDao
import ch.eigerone.kphotos.data.db.AppDatabase
import ch.eigerone.kphotos.data.db.Migrations
import ch.eigerone.kphotos.data.db.encryption.EncryptedOpenHelperFactory
import ch.eigerone.kphotos.data.db.dao.AlbumPhotoMembershipDao
import ch.eigerone.kphotos.data.db.dao.CloudAlbumDao
import ch.eigerone.kphotos.data.db.dao.ClusterSummaryDao
import ch.eigerone.kphotos.data.db.dao.DayMetaDao
import ch.eigerone.kphotos.data.db.dao.FaceDao
import ch.eigerone.kphotos.data.db.dao.FaceScanDao
import ch.eigerone.kphotos.data.db.dao.ImageEmbeddingDao
import ch.eigerone.kphotos.data.db.dao.PhotoTextDao
import ch.eigerone.kphotos.data.db.dao.ImportAlbumMemberDao
import ch.eigerone.kphotos.data.db.dao.ImportHistoryDao
import ch.eigerone.kphotos.data.db.dao.ImportStagedDao
import ch.eigerone.kphotos.data.db.dao.ImportUploadedDao
import ch.eigerone.kphotos.data.db.dao.ListingSweepSnapshotDao
import ch.eigerone.kphotos.data.db.dao.LocalTagDao
import ch.eigerone.kphotos.data.db.dao.PerceptualHashDao
import ch.eigerone.kphotos.data.db.dao.NotPersonDao
import ch.eigerone.kphotos.data.db.dao.PersonDao
import ch.eigerone.kphotos.data.db.dao.PersonCoverDao
import ch.eigerone.kphotos.data.db.dao.PendingMetadataEditDao
import ch.eigerone.kphotos.data.db.dao.PersonManualPhotoDao
import ch.eigerone.kphotos.data.db.dao.PersonHiddenDao
import ch.eigerone.kphotos.data.db.dao.PersonNameDao
import ch.eigerone.kphotos.data.db.dao.PhotoLabelDao
import ch.eigerone.kphotos.data.db.dao.DriveCopyAppliedDao
import ch.eigerone.kphotos.data.db.dao.PhotoListingDao
import ch.eigerone.kphotos.data.db.dao.PhotoLocationDao
import ch.eigerone.kphotos.data.db.dao.SyncStateDao
import ch.eigerone.kphotos.data.db.dao.UploadAlbumTargetDao
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class DatabaseModule {

    @Binds
    abstract fun bindLabelWriteGate(gate: ch.eigerone.kphotos.data.label.WorkLabelWriteGate): ch.eigerone.kphotos.data.label.LabelWriteGate

    companion object {

        @Provides
        @Singleton
        fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "proton_photos.db")
                .openHelperFactory(EncryptedOpenHelperFactory(context))
                .addMigrations(*Migrations.ALL)
                .build()

        // @Singleton on each DAO so we don't allocate a fresh wrapper per injection;
        // the underlying [AppDatabase] is @Singleton and DAOs are stateless wrappers,
        // so caching one instance per app lifetime is correct and cheaper.
        @Provides
        @Singleton
        fun provideSyncStateDao(db: AppDatabase): SyncStateDao = db.syncStateDao()

        @Provides
        @Singleton
        fun providePhotoListingDao(db: AppDatabase): PhotoListingDao = db.photoListingDao()

        @Provides
        @Singleton
        fun provideDayMetaDao(db: AppDatabase): DayMetaDao = db.dayMetaDao()

        @Provides
        @Singleton
        fun provideCloudAlbumDao(db: AppDatabase): CloudAlbumDao = db.cloudAlbumDao()

        @Provides
        @Singleton
        fun provideAlbumPhotoMembershipDao(db: AppDatabase): AlbumPhotoMembershipDao =
            db.albumPhotoMembershipDao()

        @Provides
        @Singleton
        fun provideLocalTagDao(db: AppDatabase): LocalTagDao = db.localTagDao()

        @Provides
        @Singleton
        fun providePhotoLocationDao(db: AppDatabase): PhotoLocationDao = db.photoLocationDao()

        @Provides
        @Singleton
        fun providePerceptualHashDao(db: AppDatabase): PerceptualHashDao = db.perceptualHashDao()

        @Provides
        @Singleton
        fun provideUploadAlbumTargetDao(db: AppDatabase): UploadAlbumTargetDao =
            db.uploadAlbumTargetDao()

        @Provides
        @Singleton
        fun providePendingMetadataEditDao(db: AppDatabase): PendingMetadataEditDao =
            db.pendingMetadataEditDao()

        @Provides
        @Singleton
        fun providePendingCloudCompressDao(db: AppDatabase): PendingCloudCompressDao =
            db.pendingCloudCompressDao()

        @Provides
        @Singleton
        fun provideImportStagedDao(db: AppDatabase): ImportStagedDao =
            db.importStagedDao()

        @Provides
        @Singleton
        fun provideImportHistoryDao(db: AppDatabase): ImportHistoryDao =
            db.importHistoryDao()

        @Provides
        @Singleton
        fun provideImportUploadedDao(db: AppDatabase): ImportUploadedDao =
            db.importUploadedDao()

        @Provides
        @Singleton
        fun provideImportAlbumMemberDao(db: AppDatabase): ImportAlbumMemberDao =
            db.importAlbumMemberDao()

        @Provides
        @Singleton
        fun provideListingSweepSnapshotDao(db: AppDatabase): ListingSweepSnapshotDao =
            db.listingSweepSnapshotDao()

        @Provides
        @Singleton
        fun provideFaceDao(db: AppDatabase): FaceDao = db.faceDao()

        @Provides
        @Singleton
        fun providePersonDao(db: AppDatabase): PersonDao = db.personDao()

        @Provides
        @Singleton
        fun provideFaceScanDao(db: AppDatabase): FaceScanDao = db.faceScanDao()

        @Provides
        @Singleton
        fun providePersonManualPhotoDao(db: AppDatabase): PersonManualPhotoDao = db.personManualPhotoDao()

        @Provides
        @Singleton
        fun provideNotPersonDao(db: AppDatabase): NotPersonDao = db.notPersonDao()

        @Provides
        @Singleton
        fun providePersonCoverDao(db: AppDatabase): PersonCoverDao = db.personCoverDao()

        @Provides
        @Singleton
        fun providePersonNameDao(db: AppDatabase): PersonNameDao = db.personNameDao()

        @Provides
        @Singleton
        fun providePersonHiddenDao(db: AppDatabase): PersonHiddenDao = db.personHiddenDao()

        @Provides
        @Singleton
        fun provideFaceCurationTimeDao(db: AppDatabase): FaceCurationTimeDao = db.faceCurationTimeDao()

        @Provides
        @Singleton
        fun provideLocalExifCheckDao(db: AppDatabase): LocalExifCheckDao = db.localExifCheckDao()

        @Provides
        @Singleton
        fun provideAlbumOrderDao(db: AppDatabase): AlbumOrderDao = db.albumOrderDao()

        @Provides
        @Singleton
        fun provideClusterSummaryDao(db: AppDatabase): ClusterSummaryDao = db.clusterSummaryDao()

        @Provides
        @Singleton
        fun provideImageEmbeddingDao(db: AppDatabase): ImageEmbeddingDao = db.imageEmbeddingDao()

        @Provides
        @Singleton
        fun providePhotoTextDao(db: AppDatabase): PhotoTextDao = db.photoTextDao()

        @Provides
        @Singleton
        fun providePhotoLabelDao(db: AppDatabase): PhotoLabelDao = db.photoLabelDao()

        @Provides
        @Singleton
        fun provideDriveCopyAppliedDao(db: AppDatabase): DriveCopyAppliedDao = db.driveCopyAppliedDao()
    }
}
