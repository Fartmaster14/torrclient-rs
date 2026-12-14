package com.torrclient.rs.core.network

import com.torrclient.rs.core.network.dto.NetworkStatusDto
import com.torrclient.rs.core.network.dto.PosterSearchItemDto
import com.torrclient.rs.core.network.dto.PosterSearchResponseDto
import com.torrclient.rs.core.network.dto.SubsTrackDto
import com.torrclient.rs.core.network.dto.TorrServerJson
import com.torrclient.rs.core.network.dto.UpdateApplyDto
import com.torrclient.rs.core.network.dto.UpdateCheckDto
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

data class SpeedTestResult(
    val bytesDownloaded: Long,
    val elapsedMs: Long,
    val megabitsPerSecond: Double,
)

suspend fun TorrServerApiClient.getNetworkStatus(): NetworkStatusDto {
    val raw = executeText(Request.Builder().url("${TorrServerApiClient.BASE}/network/status").get().build())
    return TorrServerJson.decodeFromString(raw)
}

suspend fun TorrServerApiClient.getStat(): String =
    executeText(Request.Builder().url("${TorrServerApiClient.BASE}/stat").get().build())

suspend fun TorrServerApiClient.downloadSpeedTest(sizeMb: Int = 32): SpeedTestResult {
    val clamped = sizeMb.coerceIn(1, 4096)
    val speedClient = client.newBuilder()
        .readTimeout(120, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        .build()
    return withContext(ioDispatcher) {
        val req = Request.Builder().url("${TorrServerApiClient.BASE}/download/$clamped").get().build()
        val startNs = System.nanoTime()
        var totalBytes = 0L
        speedClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw ApiException(resp.code, parseErrorMessage(resp.code, resp.body?.string().orEmpty()))
            }
            val source = resp.body?.source() ?: throw IOException("Empty speedtest response")
            val buf = ByteArray(64 * 1024)
            while (true) {
                val read = source.read(buf)
                if (read <= 0) break
                totalBytes += read
            }
        }
        val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L).coerceAtLeast(1L)
        val mbps = (totalBytes * 8.0) / (elapsedMs / 1000.0) / 1_000_000.0
        SpeedTestResult(totalBytes, elapsedMs, mbps)
    }
}

suspend fun TorrServerApiClient.shutdownServer() {
    executeText(Request.Builder().url("${TorrServerApiClient.BASE}/shutdown").get().build())
}

/**
 * Triggers `POST /restart`, waits 1.2s, and polls `GET /echo` every 1s up to 45s.
 */
suspend fun TorrServerApiClient.restartServerAndWaitReady(
    initialDelayMs: Long = 1_200L,
    pollIntervalMs: Long = 1_000L,
    maxWaitMs: Long = 45_000L,
): String {
    executeText(
        Request.Builder()
            .url("${TorrServerApiClient.BASE}/restart")
            .post(ByteArray(0).toRequestBody(null))
            .build(),
    )
    delay(initialDelayMs)
    val deadline = System.nanoTime() + maxWaitMs * 1_000_000L
    var lastError: Throwable? = null
    while (true) {
        try {
            val ver = echo()
            if (ver.isNotEmpty()) return ver
        } catch (t: Throwable) {
            lastError = t
        }
        if (System.nanoTime() >= deadline) {
            throw IOException("Server did not return after restart within ${maxWaitMs}ms", lastError)
        }
        delay(pollIntervalMs)
    }
}

suspend fun TorrServerApiClient.checkUpdate(force: Boolean = false): UpdateCheckDto {
    val suffix = if (force) "?force=1" else ""
    val raw = executeText(Request.Builder().url("${TorrServerApiClient.BASE}/update/check$suffix").get().build())
    return TorrServerJson.decodeFromString(raw)
}

suspend fun TorrServerApiClient.applyUpdate(): UpdateApplyDto {
    val raw = executeText(
        Request.Builder()
            .url("${TorrServerApiClient.BASE}/update/apply")
            .post(ByteArray(0).toRequestBody(null))
            .build(),
    )
    return TorrServerJson.decodeFromString(raw)
}

suspend fun TorrServerApiClient.searchPosters(query: String): List<PosterSearchItemDto> {
    val truncated = truncateUtf8(query.trim(), 256)
    if (truncated.isEmpty()) return emptyList()
    val encoded = URLEncoder.encode(truncated, StandardCharsets.UTF_8.name())
    val searchClient = client.newBuilder()
        .readTimeout(8, TimeUnit.SECONDS)
        .callTimeout(8, TimeUnit.SECONDS)
        .build()
    val raw = executeText(
        Request.Builder().url("${TorrServerApiClient.BASE}/poster/search?q=$encoded").get().build(),
        clientOverride = searchClient,
    )
    return TorrServerJson.decodeFromString<PosterSearchResponseDto>(raw).results
}

suspend fun TorrServerApiClient.getSubtitles(hash: String, fileId: Int): List<SubsTrackDto> {
    val raw = executeText(Request.Builder().url("${TorrServerApiClient.BASE}/subs/$hash/$fileId").get().build())
    return TorrServerJson.decodeFromString(raw)
}

private fun truncateUtf8(text: String, maxBytes: Int): String {
    val bytes = text.toByteArray(StandardCharsets.UTF_8)
    if (bytes.size <= maxBytes) return text
    var end = maxBytes
    while (end > 0 && (bytes[end].toInt() and 0xC0) == 0x80) {
        end--
    }
    return String(bytes, 0, end, StandardCharsets.UTF_8)
}
