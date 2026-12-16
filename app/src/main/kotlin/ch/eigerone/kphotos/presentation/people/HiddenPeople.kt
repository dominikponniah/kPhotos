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

package ch.eigerone.kphotos.presentation.people

import ch.eigerone.kphotos.data.db.entity.PhotoLocationEntity
import ch.eigerone.kphotos.data.face.FaceIndexingScheduler
import ch.eigerone.kphotos.domain.usecase.GetGalleryItemsUseCase
import ch.eigerone.kphotos.domain.usecase.ObservePeopleUseCase
import ch.eigerone.kphotos.domain.usecase.ShowPersonUseCase
import ch.eigerone.kphotos.presentation.common.UndoAction
import ch.eigerone.kphotos.presentation.common.UndoController
import ch.eigerone.kphotos.presentation.gallery.PersonUi
import ch.eigerone.kphotos.presentation.gallery.toPersonUi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import ch.eigerone.kphotos.data.account.AppAccounts
import javax.inject.Inject

/**
 * The people the user hid, for the two screens that list them (the Hidden section of People and the excluded
 * faces), and the one way either shows one again. Works signed out, the account being the local partition then.
 */
class HiddenPeople @Inject constructor(
    private val accountManager: AppAccounts,
    private val observePeopleUseCase: ObservePeopleUseCase,
    private val getGalleryItems: GetGalleryItemsUseCase,
    private val showPersonUseCase: ShowPersonUseCase,
    private val faceIndexingScheduler: FaceIndexingScheduler,
    private val undoController: UndoController,
    private val peopleVisibility: PeopleVisibility,
) {

    /** The hidden people, most-photographed first; a never-named group reads as unnamed. Empty while the people
     *  surfaces are not shown ([PeopleVisibility]), the same gate every people surface holds. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(): Flow<List<PersonUi>> = combine(
        peopleVisibility.visible(),
        accountManager.getPrimaryUserId(),
    ) { faceOn, userId -> faceOn to userId }
        .flatMapLatest { (faceOn, userId) ->
            if (!faceOn) flowOf(emptyList())
            else observePeopleUseCase(
                userId,
                if (userId == null) getGalleryItems.invokeLocalOnly() else getGalleryItems.invoke(userId),
                hiddenOnly = true,
            ).map { list -> list.mapNotNull { it.toPersonUi() } }
        }

    /**
     * Show a hidden person again. A never-named group has its reserved label taken off, so the grouping is asked
     * to run again; the change is offered on the shared undo bar, whose Undo hides the person once more.
     */
    suspend fun show(personId: Long) {
        val userId = accountManager.getPrimaryUserId().first()
        val account = userId?.id ?: PhotoLocationEntity.LOCAL_USER
        if (showPersonUseCase(account, personId)) faceIndexingScheduler.requestRecluster(userId)
        undoController.offer(UndoAction.PersonVisibility(listOf(personId), nowHidden = false))
    }
}
