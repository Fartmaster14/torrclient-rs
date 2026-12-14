package com.torrclient.rs.core.network

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.coroutines.coroutineContext

class ServerReadinessTimeoutException(
    baseUrl: String,
    timeoutMs: Long,
    cause: Throwable? = null,
) : IOException("Server at $baseUrl did not become ready within ${timeoutMs}ms", cause)

/**
 * Coroutine probe polling `GET /echo` with exponential backoff (40 -> 80 -> 160 -> 250ms).
 */
class ServerReadinessProbe(
    private val client: OkHttpClient = defaultProbeClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val sleepMs: suspend (Long) -> Unit = { delay(it) },
) {

    suspend fun awaitReady(
        baseUrl: String,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
    ): String {
        val echoUrl = baseUrl.trimEnd('/') + "/echo"
        val deadlineMs = nowMs() + timeoutMs
        var backoffMs = INITIAL_BACKOFF_MS
        var lastError: Throwable? = null

        while (true) {
            coroutineContext.ensureActive()
            val remainingBeforeProbe = deadlineMs - nowMs()
            if (remainingBeforeProbe <= 0L) {
                throw ServerReadinessTimeoutException(baseUrl, timeoutMs, lastError)
            }
            val callTimeoutMs = minOf(MAX_CALL_TIMEOUT_MS, remainingBeforeProbe.coerceAtLeast(1L))
            val result = probeOnce(echoUrl, callTimeoutMs)
            if (result.isSuccess) {
                return result.getOrThrow()
            }
            lastError = result.exceptionOrNull()

            val remainingMs = deadlineMs - nowMs()
            if (remainingMs <= 0L) {
                throw ServerReadinessTimeoutException(baseUrl, timeoutMs, lastError)
            }

            val waitMs = minOf(backoffMs, remainingMs)
            sleepMs(waitMs)
            backoffMs = (backoffMs * 2L).coerceAtMost(MAX_BACKOFF_MS)
        }
    }

    private suspend fun probeOnce(echoUrl: String, callTimeoutMs: Long): Result<String> = withContext(ioDispatcher) {
        try {
            val request = Request.Builder().url(echoUrl).get().build()
            val callClient = if (callTimeoutMs >= MAX_CALL_TIMEOUT_MS) {
                client
            } else {
                client.newBuilder()
                    .callTimeout(callTimeoutMs, TimeUnit.MILLISECONDS)
                    .build()
            }
            callClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Unexpected HTTP ${response.code} from /echo")
                }
                val body = response.body?.string()?.trim().orEmpty()
                if (body.isEmpty()) {
                    throw IOException("Empty /echo response body")
                }
                Result.success(body)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    companion object {
        const val INITIAL_BACKOFF_MS = 40L
        const val MAX_BACKOFF_MS = 250L
        const val DEFAULT_TIMEOUT_MS = 8_000L
        const val MAX_CALL_TIMEOUT_MS = 500L

        fun defaultProbeClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(250, TimeUnit.MILLISECONDS)
            .readTimeout(250, TimeUnit.MILLISECONDS)
            .callTimeout(500, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()
    }
}
