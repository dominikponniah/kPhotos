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

package ch.eigerone.kphotos.util

import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

/**
 * Coverage for [isTransientApiError] (the shared retry predicate), the [retryWithBackoff] delay
 * math, and the [Response.retryAfterMs] header parser. The predicate is classified by EXCEPTION
 * TYPE, with a message-text fallback last.
 *
 * The backoff growth/cap is asserted through [runTest]'s virtual clock: each retry's `delay(wait)`
 * advances virtual time, so `testScheduler.currentTime` after a fully-exhausted run equals the SUM of the
 * per-attempt waits. Jitter (0..baseMs) is bounded, so the assertions use ranges, not exact equals,
 * for the jittered path and exact equals for the capped tail where jitter is dwarfed by the cap.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RetryWithBackoffTest {


    // ─── isTransientApiError: retryable HTTP statuses ─────────────────────────




    // ─── isTransientApiError: non-retryable client errors ─────────────────────


    // ─── isTransientApiError: network / connectivity ──────────────────────────

    @Test
    fun `raw IOException is transient`() {
        assertTrue(isTransientApiError(IOException("socket reset")))
    }

    @Test
    fun `SocketTimeoutException (an IOException subtype) is transient`() {
        assertTrue(isTransientApiError(SocketTimeoutException("read timed out")))
    }






    // ─── isTransientApiError: message-substring fallback ──────────────────────

    @Test
    fun `bare throwable with 429 in message falls back to transient`() {
        assertTrue(isTransientApiError(RuntimeException("HTTP 429 Too Many Requests")))
    }

    @Test
    fun `bare throwable with an unrelated message is not transient`() {
        assertFalse(isTransientApiError(IllegalStateException("decrypt failed")))
    }

    // ─── retryWithBackoff: attempt accounting ─────────────────────────────────

    @Test
    fun `block that succeeds first try runs exactly once`() = runTest {
        val calls = AtomicInteger(0)
        val result = retryWithBackoff(maxAttempts = 5) { calls.incrementAndGet(); "ok" }
        assertEquals("ok", result)
        assertEquals(1, calls.get())
    }

    @Test
    fun `transient failures retry up to maxAttempts then rethrow`() = runTest {
        val calls = AtomicInteger(0)
        var thrown: Throwable? = null
        try {
            retryWithBackoff(maxAttempts = 4) { calls.incrementAndGet(); throw IOException("reset") }
        } catch (e: Throwable) {
            thrown = e
        }
        // maxAttempts total invocations, then the final failure propagates.
        assertEquals(4, calls.get())
        assertTrue(thrown is IOException)
    }

    @Test
    fun `non-transient failure is not retried`() = runTest {
        val calls = AtomicInteger(0)
        try {
            retryWithBackoff(maxAttempts = 5) { calls.incrementAndGet(); throw IllegalStateException("bad request") }
        } catch (_: Throwable) {
        }
        // A 400 can't be fixed by retrying, so the loop throws on the first attempt.
        assertEquals(1, calls.get())
    }

    @Test
    fun `custom shouldRetry can force a retry of an otherwise-permanent error`() = runTest {
        val calls = AtomicInteger(0)
        try {
            retryWithBackoff(maxAttempts = 3, shouldRetry = { it is IllegalArgumentException }) {
                calls.incrementAndGet(); throw IllegalArgumentException("transient-by-policy")
            }
        } catch (_: Throwable) {
        }
        assertEquals(3, calls.get())
    }

    @Test
    fun `eventual success after transient failures stops retrying`() = runTest {
        val calls = AtomicInteger(0)
        val result = retryWithBackoff(maxAttempts = 5) {
            if (calls.incrementAndGet() < 3) throw IOException("reset") else "recovered"
        }
        assertEquals("recovered", result)
        assertEquals(3, calls.get())
    }

    // ─── retryWithBackoff: delay growth + cap ─────────────────────────────────

    @Test
    fun `backoff between attempts grows exponentially from baseMs`() = runTest {
        // 3 attempts → 2 waits, at attempts 0 and 1: base*2^0 + j0, base*2^1 + j1.
        // jitter j in [0, base). With base=1000 the waits sum to [3000, 5000).
        val base = 1000L
        val start = testScheduler.currentTime
        try {
            retryWithBackoff(maxAttempts = 3, baseMs = base, maxBackoffMs = 1_000_000L) {
                throw IOException("reset")
            }
        } catch (_: Throwable) {
        }
        val elapsed = testScheduler.currentTime - start
        // Lower bound = sum of the un-jittered exponential terms (1000 + 2000).
        assertTrue("elapsed=$elapsed should be >= 3000", elapsed >= 3000L)
        // Upper bound = same + 2 jitter slots, each < base.
        assertTrue("elapsed=$elapsed should be < 5000", elapsed < 5000L)
    }

    @Test
    fun `backoff is capped at maxBackoffMs`() = runTest {
        // With base=1000 and a cap of 1500 the exponential saturates from the SECOND wait on: the
        // first term is `base shl 0` = 1000, still under the cap. The floor is therefore the sum of
        // the capped terms themselves, not cap * waits, which would assume a saturation the first
        // wait never reaches and would then rest on the random jitter to make up the difference.
        val base = 1000L
        val cap = 1500L
        val attempts = 6 // → 5 waits
        val start = testScheduler.currentTime
        try {
            retryWithBackoff(maxAttempts = attempts, baseMs = base, maxBackoffMs = cap) {
                throw IOException("reset")
            }
        } catch (_: Throwable) {
        }
        val elapsed = testScheduler.currentTime - start
        val waits = attempts - 1
        val flooredSum = (0 until waits).sumOf { minOf(base shl it, cap) }
        assertTrue("elapsed=$elapsed should be >= $flooredSum", elapsed >= flooredSum)
        // Jitter adds 0..base on top of every wait, so the whole run stays under the floor plus
        // one base per wait however the draws land.
        assertTrue("elapsed=$elapsed should be < ${flooredSum + base * waits}", elapsed < flooredSum + base * waits)
    }



    // ─── Response.retryAfterMs ────────────────────────────────────────────────

    @Test
    fun `retryAfterMs parses the header seconds into milliseconds`() {
        val response = mockk<Response>()
        every { response.header("Retry-After") } returns "30"
        assertEquals(30_000L, response.retryAfterMs())
    }

    @Test
    fun `retryAfterMs is null when the header is absent or unparsable`() {
        val absent = mockk<Response>()
        every { absent.header("Retry-After") } returns null
        assertNull(absent.retryAfterMs())

        val httpDate = mockk<Response>()
        // An HTTP-date Retry-After (not a plain seconds count) isn't parsed by this helper.
        every { httpDate.header("Retry-After") } returns "Wed, 21 Oct 2026 07:28:00 GMT"
        assertNull(httpDate.retryAfterMs())
    }
}
