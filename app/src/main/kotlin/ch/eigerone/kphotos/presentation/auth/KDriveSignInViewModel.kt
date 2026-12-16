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


package ch.eigerone.kphotos.presentation.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import ch.eigerone.kphotos.data.cloud.CloudAuthException
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveConfig
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveFolder
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveSettings
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveSetup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class KDriveSignInError { BAD_INPUT, BAD_TOKEN, FAILED }

data class KDriveSignInState(
    val step: Step = Step.CREDENTIALS,
    val busy: Boolean = false,
    val error: KDriveSignInError? = null,
    /** The kind and message of an unexpected failure, for the user to read out; never holds the token. */
    val detail: String? = null,
    val driveName: String = "",
    /** The folder being looked at, with the way back to the drive root. */
    val path: List<KDriveFolder> = emptyList(),
    val folders: List<KDriveFolder> = emptyList(),
) {
    enum class Step { CREDENTIALS, FOLDER }
}

/**
 * The kDrive sign-in: token and drive id, then the parent folder for the photo library. The token is held in
 * memory only until [finish] stores it; it is never logged or put in the UI state.
 */
@HiltViewModel
class KDriveSignInViewModel @Inject constructor(
    private val setup: KDriveSetup,
    private val settings: KDriveSettings,
) : ViewModel() {
    private val _state = MutableStateFlow(KDriveSignInState())
    val state: StateFlow<KDriveSignInState> = _state.asStateFlow()

    private var token = ""
    private var driveId = 0L

    fun connect(tokenInput: String, driveInput: String) {
        val id = driveInput.trim().toLongOrNull()
        if (tokenInput.isBlank() || id == null || id <= 0) {
            _state.update { it.copy(error = KDriveSignInError.BAD_INPUT) }
            return
        }
        run {
            val info = setup.checkDrive(id, tokenInput.trim())
            token = tokenInput.trim()
            driveId = id
            val root = setup.listFolders(id, token, ROOT)
            _state.update {
                it.copy(step = KDriveSignInState.Step.FOLDER, driveName = info.name, path = emptyList(), folders = root)
            }
        }
    }

    fun open(folder: KDriveFolder) = run {
        val children = setup.listFolders(driveId, token, folder.id)
        _state.update { it.copy(path = it.path + folder, folders = children) }
    }

    fun up() {
        val path = _state.value.path
        if (path.isEmpty()) return
        val parent = path.dropLast(1)
        run {
            val children = setup.listFolders(driveId, token, parent.lastOrNull()?.id ?: ROOT)
            _state.update { it.copy(path = parent, folders = children) }
        }
    }

    fun createHere(name: String) {
        val here = _state.value.path.lastOrNull()?.id ?: ROOT
        run {
            setup.createFolder(driveId, token, here, name)
            val children = setup.listFolders(driveId, token, here)
            _state.update { it.copy(folders = children) }
        }
    }

    /**
     * Keeps the library in a folder named "Photos" inside the folder being looked at (the drive root when none is
     * open): an existing one is used, otherwise it is created. The photos' year/month folders go below it.
     */
    fun finish() {
        // kDrive's root only holds the "Private" and shared spaces and takes no new folders: a folder must be open.
        if (_state.value.path.isEmpty()) {
            _state.update { it.copy(error = KDriveSignInError.BAD_INPUT) }
            return
        }
        run { finishIn(_state.value.path.last().id) }
    }

    private suspend fun finishIn(parentId: Long) {
        // Read the folder again: the list on screen can be older than a Photos folder an earlier attempt created.
        val library = setup.listFolders(driveId, token, parentId).firstOrNull { it.name.equals(LIBRARY_FOLDER, ignoreCase = true) }
            ?: setup.createFolder(driveId, token, parentId, LIBRARY_FOLDER)
        settings.signIn(token, KDriveConfig(driveId, library.id, library.name))
        token = ""
    }

    private fun run(block: suspend () -> Unit) {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null, detail = null) }
        viewModelScope.launch {
            try {
                block()
                _state.update { it.copy(busy = false) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: CloudAuthException) {
                _state.update { it.copy(busy = false, error = KDriveSignInError.BAD_TOKEN) }
            } catch (e: Exception) {
                android.util.Log.w("KDriveSignIn", "sign-in step failed", e)
                val detail = (e.javaClass.simpleName + ": " + e.message.orEmpty() + (e.cause?.let { " / " + it.javaClass.simpleName + ": " + it.message.orEmpty() } ?: "")).take(300)
                _state.update { it.copy(busy = false, error = KDriveSignInError.FAILED, detail = detail) }
            }
        }
    }

    private companion object {
        /** kDrive's root directory has file id 1. */
        const val ROOT = 1L
        const val LIBRARY_FOLDER = "Photos"
    }
}
