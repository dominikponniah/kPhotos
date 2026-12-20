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

package ch.eigerone.kphotos.data.db

import androidx.room.Database
import androidx.room.RoomDatabase
import ch.eigerone.kphotos.data.db.dao.FaceCurationTimeDao
import ch.eigerone.kphotos.data.db.dao.LocalExifCheckDao
import ch.eigerone.kphotos.data.db.dao.AlbumOrderDao
import ch.eigerone.kphotos.data.db.dao.PendingCloudCompressDao
import ch.eigerone.kphotos.data.db.entity.FaceCurationTimeEntity
import ch.eigerone.kphotos.data.db.entity.LocalExifCheckEntity
import ch.eigerone.kphotos.data.db.entity.AlbumOrderStateEntity
import ch.eigerone.kphotos.data.db.entity.AlbumPhotoOrderEntity
import ch.eigerone.kphotos.data.db.entity.PendingCloudCompressEntity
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
import ch.eigerone.kphotos.data.db.dao.PersonCoverDao
import ch.eigerone.kphotos.data.db.dao.PersonDao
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
import ch.eigerone.kphotos.data.db.entity.AlbumPhotoMembershipEntity
import ch.eigerone.kphotos.data.db.entity.CloudAlbumEntity
import ch.eigerone.kphotos.data.db.entity.ClusterSummaryEntity
import ch.eigerone.kphotos.data.db.entity.DayMetaEntity
import ch.eigerone.kphotos.data.db.entity.FaceEntity
import ch.eigerone.kphotos.data.db.entity.FaceScanEntity
import ch.eigerone.kphotos.data.db.entity.ImageEmbeddingEntity
import ch.eigerone.kphotos.data.db.entity.PhotoTextEntity
import ch.eigerone.kphotos.data.db.entity.ImportAlbumMemberEntity
import ch.eigerone.kphotos.data.db.entity.ImportHistoryEntity
import ch.eigerone.kphotos.data.db.entity.ImportStagedEntity
import ch.eigerone.kphotos.data.db.entity.ImportUploadedEntity
import ch.eigerone.kphotos.data.db.entity.ListingSweepSnapshotEntity
import ch.eigerone.kphotos.data.db.entity.LocalTagEntity
import ch.eigerone.kphotos.data.db.entity.PerceptualHashEntity
import ch.eigerone.kphotos.data.db.entity.PendingMetadataEditEntity
import ch.eigerone.kphotos.data.db.entity.NotPersonEntity
import ch.eigerone.kphotos.data.db.entity.PersonCoverEntity
import ch.eigerone.kphotos.data.db.entity.PersonEntity
import ch.eigerone.kphotos.data.db.entity.PersonManualPhotoEntity
import ch.eigerone.kphotos.data.db.entity.PersonNameChangeEntity
import ch.eigerone.kphotos.data.db.entity.PersonHiddenEntity
import ch.eigerone.kphotos.data.db.entity.PersonNameStateEntity
import ch.eigerone.kphotos.data.db.entity.PhotoLabelEntity
import ch.eigerone.kphotos.data.db.entity.PhotoLabelNameEntity
import ch.eigerone.kphotos.data.db.entity.PhotoLabelStateEntity
import ch.eigerone.kphotos.data.db.entity.PhotoLabelDeletedEntity
import ch.eigerone.kphotos.data.db.entity.DriveCopyAppliedEntity
import ch.eigerone.kphotos.data.db.entity.PhotoListingEntity
import ch.eigerone.kphotos.data.db.entity.PhotoLocationEntity
import ch.eigerone.kphotos.data.db.entity.SyncStateEntity
import ch.eigerone.kphotos.data.db.entity.UploadAlbumTargetEntity

@Database(
    entities = [
        SyncStateEntity::class,
        PhotoListingEntity::class,
        DayMetaEntity::class,
        CloudAlbumEntity::class,
        AlbumPhotoMembershipEntity::class,
        LocalTagEntity::class,
        PhotoLocationEntity::class,
        PerceptualHashEntity::class,
        UploadAlbumTargetEntity::class,
        PendingMetadataEditEntity::class,
        PendingCloudCompressEntity::class,
        ImportStagedEntity::class,
        ImportHistoryEntity::class,
        ImportUploadedEntity::class,
        ImportAlbumMemberEntity::class,
        ListingSweepSnapshotEntity::class,
        FaceEntity::class,
        PersonEntity::class,
        FaceScanEntity::class,
        PersonManualPhotoEntity::class,
        NotPersonEntity::class,
        PersonCoverEntity::class,
        ClusterSummaryEntity::class,
        ImageEmbeddingEntity::class,
        PhotoTextEntity::class,
        PhotoLabelEntity::class,
        PhotoLabelNameEntity::class,
        PhotoLabelStateEntity::class,
        PhotoLabelDeletedEntity::class,
        DriveCopyAppliedEntity::class,
        PersonNameStateEntity::class,
        PersonHiddenEntity::class,
        PersonNameChangeEntity::class,
        FaceCurationTimeEntity::class,
        LocalExifCheckEntity::class,
        AlbumPhotoOrderEntity::class,
        AlbumOrderStateEntity::class,
    ],
    version = 64,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun syncStateDao(): SyncStateDao
    abstract fun photoListingDao(): PhotoListingDao
    abstract fun dayMetaDao(): DayMetaDao
    abstract fun cloudAlbumDao(): CloudAlbumDao
    abstract fun albumPhotoMembershipDao(): AlbumPhotoMembershipDao
    abstract fun localTagDao(): LocalTagDao
    abstract fun photoLocationDao(): PhotoLocationDao
    abstract fun perceptualHashDao(): PerceptualHashDao
    abstract fun uploadAlbumTargetDao(): UploadAlbumTargetDao
    abstract fun pendingMetadataEditDao(): PendingMetadataEditDao
    abstract fun pendingCloudCompressDao(): PendingCloudCompressDao
    abstract fun importStagedDao(): ImportStagedDao
    abstract fun importHistoryDao(): ImportHistoryDao
    abstract fun importUploadedDao(): ImportUploadedDao
    abstract fun importAlbumMemberDao(): ImportAlbumMemberDao
    abstract fun listingSweepSnapshotDao(): ListingSweepSnapshotDao
    abstract fun faceDao(): FaceDao
    abstract fun personDao(): PersonDao
    abstract fun faceScanDao(): FaceScanDao
    abstract fun personManualPhotoDao(): PersonManualPhotoDao
    abstract fun notPersonDao(): NotPersonDao
    abstract fun personCoverDao(): PersonCoverDao
    abstract fun clusterSummaryDao(): ClusterSummaryDao
    abstract fun imageEmbeddingDao(): ImageEmbeddingDao
    abstract fun photoTextDao(): PhotoTextDao
    abstract fun photoLabelDao(): PhotoLabelDao
    abstract fun driveCopyAppliedDao(): DriveCopyAppliedDao
    abstract fun personNameDao(): PersonNameDao
    abstract fun personHiddenDao(): PersonHiddenDao
    abstract fun faceCurationTimeDao(): FaceCurationTimeDao
    abstract fun localExifCheckDao(): LocalExifCheckDao
    abstract fun albumOrderDao(): AlbumOrderDao
}
