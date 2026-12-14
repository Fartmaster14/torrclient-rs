package com.torrclient.rs.server

import android.content.Context
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TorrServerServiceInstrumentedTest {

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val json = Json { ignoreUnknownKeys = true }

    @After
    fun tearDown() {
        runCatching {
            context.startService(TorrServerService.createStopIntent(context))
        }
    }

    @Test
    fun companionServerStartsRespondsToHttpAndStopsCleanly() = runBlocking {
        val port = 18090
        val baseUrl = "http://127.0.0.1:$port"

        ContextCompat.startForegroundService(
            context,
            TorrServerService.createStartIntent(context, bindAddr = "127.0.0.1:$port"),
        )

        val echo = awaitEcho(baseUrl, timeoutMs = 15_000L)
        assertTrue("Unexpected /echo response: $echo", echo.isNotBlank())

        val torrents = json.parseToJsonElement(postJson("$baseUrl/torrents", """{"action":"list"}""")).jsonArray
        if (!BuildConfig.USE_RUST_CORE) {
            assertEquals(7, torrents.size)
        }
        val sets = json.parseToJsonElement(postJson("$baseUrl/settings", """{"action":"get"}""")).jsonObject
        assertTrue((sets["CacheSize"]?.jsonPrimitive?.longOrNull ?: 0L) > 0L)
        val net = json.parseToJsonElement(getText("$baseUrl/network/status")).jsonObject
        val listenPort = net["listen_port"]?.jsonPrimitive?.intOrNull
        assertTrue(listenPort == null || listenPort > 0)
        assertTrue(getText("$baseUrl/stat").isNotBlank())
        postJson("$baseUrl/viewed", """{"action":"list","hash":""}""")

        context.startService(TorrServerService.createStopIntent(context))
        var stopped = false
        repeat(20) {
            val alive = runCatching { getText("$baseUrl/echo") }.isSuccess
            if (!alive) {
                stopped = true
                return@repeat
            }
            delay(200L)
        }
        assertTrue("Expected companion server on port $port to stop after ACTION_STOP", stopped)
    }

    private suspend fun awaitEcho(baseUrl: String, timeoutMs: Long): String {
        val deadline = System.nanoTime() + timeoutMs * 1_000_000L
        var lastErr: Throwable? = null
        while (System.nanoTime() < deadline) {
            val res = runCatching { getText("$baseUrl/echo").trim() }
            if (res.isSuccess && res.getOrThrow().isNotEmpty()) {
                return res.getOrThrow()
            }
            lastErr = res.exceptionOrNull()
            delay(100L)
        }
        throw AssertionError("Echo timeout at $baseUrl", lastErr)
    }

    private fun postJson(url: String, body: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 2_000
            readTimeout = 2_000
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
        }
        try {
            conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            assertEquals(200, conn.responseCode)
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun getText(url: String): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 500
            readTimeout = 500
        }
        try {
            assertEquals(200, conn.responseCode)
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
