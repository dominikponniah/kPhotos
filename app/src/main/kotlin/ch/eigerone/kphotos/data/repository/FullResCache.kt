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

import android.content.Context
import android.util.Log
import ch.eigerone.kphotos.domain.entity.CloudPhoto
import ch.eigerone.kphotos.util.safeFileId
import java.io.File

/** The on-disk cache of full-size photos opened from the cloud: where a photo's file lives and when it goes. */
object FullResCache {
    private const val TAG = "FullResCache"

    /**
     * Full-res cache TTL — files older than this are reclaimed on the next prune pass.
     * 30 minutes gives the swipe-back-to-same-photo flow free reuse while bounding the
     * disk footprint for casual browsing. Anything still wanted past the window is
     * re-downloaded on demand.
     */
    const val FULLRES_TTL_MS: Long = 30L * 60L * 1000L
    // Download resume scratch (dec_*.bin / .tmp) is kept far longer than a finalized blob so a
    // paused or resumable download survives, but not forever: a deep clean reclaims scratch
    // abandoned beyond this age so a swiped-away large download cannot strand cache indefinitely.
    const val RESUME_TTL_MS: Long = 7L * 24L * 60L * 60L * 1000L

    /**
     * Returns the canonical on-disk path for the full-res blob of [photo], or null when
     * the mime-type can't be mapped to a file extension. Same derivation as [doDownload]
     * — `<cacheDir>/fullres/<linkId>.<ext>` — kept in the companion so any caller (the
     * downloader, a pre-flight cache check, the viewer's metered-network gate) ends up
     * agreeing on exactly one filename.
     */
    fun fullResFile(context: Context, photo: CloudPhoto): File? {
        if (ch.eigerone.kphotos.util.mimeToFileExtension(photo.mimeType).isEmpty()) return null
        val cacheDir = File(context.cacheDir, "fullres")
        return ch.eigerone.kphotos.util.cachedBlobFile(cacheDir, safeFileId(photo.linkId), photo.mimeType)
    }

    /**
     * True when the full-res blob for [photo] is already on disk with non-zero size.
     * Cheap synchronous filesystem stat — safe to call from the UI dispatcher. Used by
     * the viewer's metered-network gate to skip the wifi-only prompt when nothing
     * actually needs fetching.
     */
    fun isFullResCached(context: Context, photo: CloudPhoto): Boolean {
        val file = fullResFile(context, photo) ?: return false
        return file.exists() && file.length() > 0 && !ch.eigerone.kphotos.data.localcrypto.VaultFiles.isLocked(context, file)
    }

    /**
     * Sweeps `cacheDir/fullres/` for FINAL output files older than [FULLRES_TTL_MS]
     * and deletes them. Per-block scratch (`dec_*.bin`, `.tmp`) belongs to an in-flight or
     * resumable download, so a normal sweep leaves it; a [deepClean] pass additionally
     * reclaims resume scratch older than [RESUME_TTL_MS] (a swiped-away large download can
     * otherwise strand GBs of `dec_*.bin`). Only the periodic worker passes [deepClean] so the
     * synchronous startup and viewer-close callers stay cheap. A `.hashes` sidecar
     * adjacent to a swept blob is also removed; an orphan sidecar would never be
     * consulted again (the blob it described is gone) and just wastes inodes.
     *
     * When [networkAvailable] is false the sweep is a no-op so cached photos remain
     * viewable while the device is offline. TTL eviction resumes the next time this
     * runs with a live network.
     */
    fun pruneStaleFullResCache(
        context: android.content.Context,
        networkAvailable: Boolean,
        deepClean: Boolean = false,
    ) {
        if (!networkAvailable) {
            Log.d(TAG, "pruneStaleFullResCache: skipping — offline grace")
            return
        }
        val cacheDir = File(context.cacheDir, "fullres")
        if (!cacheDir.isDirectory) return
        val now = System.currentTimeMillis()
        val cutoff = now - FULLRES_TTL_MS
        val resumeCutoff = now - RESUME_TTL_MS
        var deleted = 0
        cacheDir.listFiles()?.forEach { f ->
            if (!f.isFile) return@forEach
            val name = f.name
            // dec_* (resume state) and .tmp (in-flight publish) belong to an in-flight or
            // resumable download; enc_* is transient per-block scratch deleted inline after
            // decrypt, so an old enc_* is an orphan from a crash mid-block that the TTL cutoff
            // sweeps like a finalized blob. A deep clean reclaims resume scratch abandoned past
            // RESUME_TTL_MS; deleting a stale one is safe because the resume scan only trusts a
            // dec_* that still exists with length > 0 and re-fetches a missing block.
            if (name.startsWith("dec_") || name.endsWith(".tmp")) {
                if (deepClean && f.lastModified() in 1..resumeCutoff && f.delete()) deleted++
                return@forEach
            }
            if (f.lastModified() in 1..cutoff) {
                if (f.delete()) deleted++
                // Wipe the linkId.hashes sidecar alongside any swept blob so we don't
                // leave behind orphaned hash files describing data the OS no longer
                // has.  Mirror name pattern: `<linkId>.<ext>` → `<linkId>.hashes`.
                if (!name.endsWith(".hashes")) {
                    val base = name.substringBeforeLast('.')
                    if (base.isNotEmpty()) {
                        val sidecar = File(cacheDir, "$base.hashes")
                        if (sidecar.exists()) sidecar.delete()
                    }
                }
            }
        }
        if (deleted > 0) Log.d(TAG, "pruneStaleFullResCache: removed $deleted stale fullres file(s)")
    }
}
