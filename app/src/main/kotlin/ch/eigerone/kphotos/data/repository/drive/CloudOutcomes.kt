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


package ch.eigerone.kphotos.data.repository.drive

/** Per-link result of a restore-from-trash batch. [failedLinkIds] are the links that stayed in the trash.
 *  [galleryRefreshFailed] is true when the restore itself worked but the follow-up refresh could not run, so
 *  the restored photos reappear only after a manual pull-to-refresh. */
data class CloudRestoreOutcome(
    val restoredLinkIds: Set<String>,
    val failedLinkIds: Set<String>,
    val galleryRefreshFailed: Boolean,
)

/** Per-link result of a permanent-delete batch. [failedLinkIds] are the links that remain in the trash. */
data class CloudDeleteOutcome(
    val deletedLinkIds: Set<String>,
    val failedLinkIds: Set<String>,
)

/** Per-link result of a move-to-trash batch. [failedLinkIds] are the links that are still in the cloud. */
data class CloudTrashOutcome(
    val trashedLinkIds: Set<String>,
    val failedLinkIds: Set<String>,
)

/** A cloud photo that cannot be opened because the cloud no longer holds it. */
class PhotoUnavailableException(message: String) : IllegalStateException(message)

/** A download that the server answered with an HTTP error [httpCode]. */
class CdnBlockHttpException(val httpCode: Int, message: String) : IllegalStateException(message)
