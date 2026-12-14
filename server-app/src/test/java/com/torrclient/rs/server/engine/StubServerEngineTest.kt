package com.torrclient.rs.server.engine

import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StubServerEngineTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `stub server seeds 7 torrents serves endpoints and stops on shutdown`() = runTest {
        val stopLatch = CountDownLatch(1)
        var stopReason: String? = null
        val engine = StubServerEngine { reason ->
            stopReason = reason
            stopLatch.countDown()
        }
        engine.start(ServerConfig(bindAddr = "127.0.0.1:0", dataDir = "build/tmp/stub"))
        try {
            assertTrue(engine.isRunning())
            val baseUrl = "http://127.0.0.1:${engine.actualPort}"
            val echo = awaitEcho(baseUrl, timeoutMs = 2_000L)
            assertEquals("MatriX.150.rs-0.1.0", echo)

            val listArr = json.parseToJsonElement(postJson("$baseUrl/torrents", """{"action":"list"}""")).jsonArray
            assertEquals(7, listArr.size)
            val withoutPoster = listArr.count { it.jsonObject["poster"] == null }
            assertTrue(withoutPoster >= 2)

            val series = listArr.first { it.jsonObject["file_stats"]?.jsonArray?.size == 10 }.jsonObject
            val seriesHash = series["hash"]!!.jsonPrimitive.content

            val viewedArr = json.parseToJsonElement(
                postJson("$baseUrl/viewed", """{"action":"list","hash":""}"""),
            ).jsonArray
            assertEquals(4, viewedArr.size)
            assertTrue(viewedArr.any {
                it.jsonObject["hash"]?.jsonPrimitive?.content == seriesHash &&
                    it.jsonObject["file_index"]?.jsonPrimitive?.int == 4
            })

            val dormant = listArr.first { it.jsonObject["stat"]?.jsonPrimitive?.int == 5 }.jsonObject
            val dormantHash = dormant["hash"]!!.jsonPrimitive.content
            val woken = json.parseToJsonElement(
                postJson("$baseUrl/torrents", """{"action":"get","hash":"$dormantHash"}"""),
            ).jsonObject
            assertEquals(3, woken["stat"]?.jsonPrimitive?.int)

            val cache = json.parseToJsonElement(
                postJson("$baseUrl/cache", """{"action":"get","hash":"$dormantHash"}"""),
            ).jsonObject
            assertEquals(dormantHash, cache["Hash"]?.jsonPrimitive?.content)

            val settings = json.parseToJsonElement(
                postJson("$baseUrl/settings", """{"action":"get"}"""),
            ).jsonObject
            assertTrue(settings.containsKey("CacheSize"))

            assertTrue(getText("$baseUrl/stat").contains("Torrents: 7"))
            assertTrue(getText("$baseUrl/network/status").contains("listen_port"))
            assertTrue(getText("$baseUrl/poster/search?q=Dune").contains("results"))

            getText("$baseUrl/shutdown")
            assertTrue(stopLatch.await(3, TimeUnit.SECONDS))
            assertEquals("shutdown", stopReason)
            assertFalse(engine.isRunning())
        } finally {
            engine.stop()
        }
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
            delay(40L)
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
            connectTimeout = 2_000
            readTimeout = 2_000
        }
        try {
            assertEquals(200, conn.responseCode)
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
