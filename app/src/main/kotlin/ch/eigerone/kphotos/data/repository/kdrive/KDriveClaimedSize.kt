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


package ch.eigerone.kphotos.data.repository.kdrive

import ch.eigerone.kphotos.domain.repository.DriveCopyClaimedSize
import ch.eigerone.kphotos.domain.repository.DriveCopyXAttr
import ch.eigerone.kphotos.domain.entity.UserId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * kDrive files carry no "declared size" next to their bytes, so there is nothing to compare a copy's length
 * with: the answer is always "cannot be read", and a copy is never marked as lacking the end of its file.
 */
@Singleton
class KDriveClaimedSize @Inject constructor() : DriveCopyClaimedSize {
    override suspend fun claimedSize(userId: UserId, linkId: String, fetchIfUncached: Boolean, fresh: DriveCopyXAttr?): Long? = null
}
