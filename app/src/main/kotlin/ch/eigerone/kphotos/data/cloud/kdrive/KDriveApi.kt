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


package ch.eigerone.kphotos.data.cloud.kdrive

import ch.eigerone.kphotos.data.cloud.CloudAccountId
import ch.eigerone.kphotos.data.cloud.CloudAuthException
import ch.eigerone.kphotos.data.cloud.CloudBackendException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** The bearer token for an account, or null when none is stored. */
fun interface KDriveTokenProvider {
    suspend fun tokenFor(account: CloudAccountId): String?
}

/** kDrive answered with an error status. [status] is the HTTP code, [apiCode] kDrive's own error code when it sent one. */
class KDriveHttpException(val status: Int, val apiCode: String?, message: String) : CloudBackendException(message) {
    /** The node (or route) is not there. */
    val isNotFound: Boolean get() = status == 404 || apiCode == "object_not_found"
}

/** How a request may be repeated after a failure. */
enum class KDriveRetry {
    /** Safe to repeat on a network error or a server error: reads, deletes, chunk re-sends. */
    ANY,

    /** Repeat only when kDrive says it refused the request (429): an upload that could already have been committed. */
    REFUSED_ONLY,
}

/**
 * The kDrive HTTP layer: one authenticated call with retry. It adds the bearer token, waits and repeats on
 * 408, 429, 500, 502, 503, 504 and 509 (the codes rclone's kDrive backend repeats), honours Retry-After, and turns
 * 401 into [CloudAuthException]. The token goes only to [baseUrl] and to hosts [isTrustedHost] accepts.
 */
class KDriveApi(
    private val client: OkHttpClient,
    private val tokens: KDriveTokenProvider,
    val baseUrl: HttpUrl = DEFAULT_BASE_URL.toHttpUrl(),
    private val sleeper: suspend (Long) -> Unit = { delay(it) },
    private val maxAttempts: Int = 5,
) {
    /** A host the token may be sent to: the API host itself, or a host below infomaniak.com. */
    fun isTrustedHost(url: HttpUrl): Boolean {
        val sameAsApi = url.host == baseUrl.host && url.scheme == baseUrl.scheme && url.port == baseUrl.port
        val belowInfomaniak = url.isHttps && (url.host == "infomaniak.com" || url.host.endsWith(".infomaniak.com"))
        return sameAsApi || belowInfomaniak
    }

    /**
     * Sends the request [build] makes and returns [handle]'s result. [build] runs again for every attempt so a
     * body is fresh each time; the request it returns must target a trusted host. [handle] reads the response
     * body, which is closed afterwards.
     */
    suspend fun <T> send(
        account: CloudAccountId,
        retry: KDriveRetry,
        build: () -> Request,
        handle: suspend (Response) -> T,
    ): T {
        val token = tokens.tokenFor(account) ?: throw CloudAuthException("no kDrive token stored")
        var attempt = 0
        while (true) {
            attempt++
            val request = build()
            if (!isTrustedHost(request.url)) throw CloudBackendException("refusing to send the kDrive token to ${request.url.host}")
            val outcome: Result<Response> = try {
                Result.success(client.newCall(request.newBuilder().header("Authorization", "Bearer $token").build()).await())
            } catch (e: IOException) {
                Result.failure(e)
            }
            val response = outcome.getOrNull()
            if (response == null) {
                val cause = outcome.exceptionOrNull() as IOException
                if (retry == KDriveRetry.ANY && attempt < maxAttempts) {
                    sleeper(backoffMs(attempt, null))
                    continue
                }
                throw CloudBackendException("kDrive is not reachable", cause)
            }
            val status = response.code
            if (status in 200..299) {
                return response.use { withContext(Dispatchers.IO) { handle(it) } }
            }
            val retryAfter = response.header("Retry-After")
            val errorBody = response.use { withContext(Dispatchers.IO) { runCatching { it.text() }.getOrDefault("") } }
            val repeatable = status in RETRY_STATUSES && (retry == KDriveRetry.ANY || status == 429)
            if (repeatable && attempt < maxAttempts) {
                sleeper(backoffMs(attempt, retryAfter))
                continue
            }
            throw errorOf(status, errorBody)
        }
    }

    /** A GET that returns the parsed JSON body. */
    suspend fun <T> getJson(account: CloudAccountId, url: HttpUrl, parse: (String) -> T): T =
        send(account, KDriveRetry.ANY, { Request.Builder().url(url).get().build() }) { parse(it.text()) }

    private fun errorOf(status: Int, body: String): CloudBackendException {
        val parsed = runCatching { kDriveJson.decodeFromString<KEnvelope<Unit>>(body).error }.getOrNull()
        val text = parsed?.description ?: parsed?.code ?: "HTTP $status"
        return when (status) {
            401 -> CloudAuthException("kDrive refused the token ($text)")
            else -> KDriveHttpException(status, parsed?.code, "kDrive: $text")
        }
    }

    private fun backoffMs(attempt: Int, retryAfter: String?): Long {
        val seconds = retryAfter?.trim()?.toLongOrNull()
        if (seconds != null && seconds >= 0) return (seconds * 1000).coerceAtMost(MAX_BACKOFF_MS)
        return (BASE_BACKOFF_MS shl (attempt - 1).coerceAtMost(5)).coerceAtMost(MAX_BACKOFF_MS)
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://api.infomaniak.com"
        private val RETRY_STATUSES = setOf(408, 429, 500, 502, 503, 504, 509)
        private const val BASE_BACKOFF_MS = 500L
        private const val MAX_BACKOFF_MS = 15_000L
    }
}

/** The response body as text; empty when there is none. */
internal fun Response.text(): String = body?.string().orEmpty()

private suspend fun Call.await(): Response = suspendCancellableCoroutine { cont ->
    cont.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (cont.isActive) cont.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}
