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

package ch.eigerone.kphotos.data.repository

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import javax.inject.Inject
import javax.inject.Singleton

/**
 * How many photos each finished trash (+), restore or permanent delete (-) moved in or out of the cloud trash, so a
 * cached trash count and the album grid follow at once instead of waiting for their next fetch.
 */
@Singleton
class CloudTrashEvents @Inject constructor() {
    private val _changes = MutableSharedFlow<Int>(extraBufferCapacity = 16)
    val changes: SharedFlow<Int> = _changes.asSharedFlow()

    fun moved(delta: Int) {
        if (delta != 0) _changes.tryEmit(delta)
    }
}
