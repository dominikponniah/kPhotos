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

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** The parts of the kDrive sync that can fail on their own. */
enum class KDriveSyncArea { Timeline, Albums, Order, Labels }

/** What went wrong in one part of the sync: the area and a short text (exception kind and kDrive's own message, never a token). */
data class KDriveSyncFailure(val area: KDriveSyncArea, val text: String)

/**
 * Where the kDrive sync reports failures, so the app can show them instead of only logging. A part that succeeds
 * clears its own entry; [dismiss] hides the current ones until the next failure.
 */
@Singleton
class KDriveSyncReport @Inject constructor() {
    private val _failures = MutableStateFlow<Map<KDriveSyncArea, String>>(emptyMap())
    val failures: StateFlow<Map<KDriveSyncArea, String>> = _failures.asStateFlow()

    fun ok(area: KDriveSyncArea) = _failures.update { it - area }

    fun failed(area: KDriveSyncArea, e: Throwable) {
        val message = e.message?.take(MAX_TEXT)?.let { ": $it" }.orEmpty()
        _failures.update { it + (area to e.javaClass.simpleName + message) }
    }

    fun dismiss() = _failures.update { emptyMap() }

    /** Runs [block] and records its outcome under [area]; a failure is kept, not thrown, unless [rethrow] is set. Cancellation always passes. */
    suspend fun <T> track(area: KDriveSyncArea, rethrow: Boolean = false, block: suspend () -> T): T? =
        try {
            block().also { ok(area) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(area, e)
            if (rethrow) throw e
            null
        }

    private companion object {
        const val MAX_TEXT = 200
    }
}
