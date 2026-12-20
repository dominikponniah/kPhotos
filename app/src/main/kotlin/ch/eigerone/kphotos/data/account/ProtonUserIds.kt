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


package ch.eigerone.kphotos.data.account

import ch.eigerone.kphotos.domain.entity.UserId

/** The Proton Core id for the Proton login code that still runs; goes away with the Proton Core libraries. */
fun UserId.toProton(): me.proton.core.domain.entity.UserId = me.proton.core.domain.entity.UserId(id)

/** The app's id for a Proton Core id. */
fun me.proton.core.domain.entity.UserId.toApp(): UserId = UserId(id)
