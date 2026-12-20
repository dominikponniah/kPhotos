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

package ch.eigerone.kphotos.data.repository

import ch.eigerone.kphotos.data.db.dao.PhotoLocationDao
import ch.eigerone.kphotos.data.db.entity.PhotoLocationEntity
import ch.eigerone.kphotos.domain.entity.UserId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The GPS fix kept for a cloud photo. kDrive has no encrypted attributes to read a position from, so the only
 * source is what this device already stored (read from the file's EXIF); a photo with none yields null.
 */
@Singleton
class PhotoLocationResolver @Inject constructor(
    private val photoLocationDao: PhotoLocationDao,
) {
    suspend fun resolve(userId: UserId, linkId: String): PhotoLocationEntity? = photoLocationDao.getById(userId.id, linkId)
}
