package com.torrclient.rs.core.network

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ServerReadinessProbeTest {

    @Test
    fun `awaitReady succeeds immediately when echo returns 200`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("MatriX.150.rs-0.1.0\n"))
        server.start()
        try {
            val sleeps = mutableListOf<Long>()
            val probe = ServerReadinessProbe(
                ioDispatcher = Dispatchers.IO,
                sleepMs = { sleeps.add(it) },
            )
            val version = probe.awaitReady(server.url("/").toString(), timeoutMs = 2_000L)
            assertEquals("MatriX.150.rs-0.1.0", version)
            assertTrue(sleeps.isEmpty())
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `awaitReady uses exponential backoff 40 80 160 250 before succeeding`() = runTest {
        val server = MockWebServer()
        repeat(4) { server.enqueue(MockResponse().setResponseCode(503).setBody("starting")) }
        server.enqueue(MockResponse().setResponseCode(200).setBody(""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("torrserver-rs/0.1.0"))
        server.start()
        try {
            var fakeNow = 0L
            val sleeps = mutableListOf<Long>()
            val probe = ServerReadinessProbe(
                ioDispatcher = Dispatchers.IO,
                nowMs = { fakeNow },
                sleepMs = { ms ->
                    sleeps.add(ms)
                    fakeNow += ms
                },
            )
            val version = probe.awaitReady(server.url("/").toString(), timeoutMs = 2_000L)
            assertEquals("torrserver-rs/0.1.0", version)
            assertEquals(listOf(40L, 80L, 160L, 250L, 250L), sleeps)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `awaitReady throws ServerReadinessTimeoutException after timeout`() = runTest {
        val server = MockWebServer()
        repeat(10) { server.enqueue(MockResponse().setResponseCode(503)) }
        server.start()
        try {
            var fakeNow = 0L
            val sleeps = mutableListOf<Long>()
            val probe = ServerReadinessProbe(
                ioDispatcher = Dispatchers.IO,
                nowMs = { fakeNow },
                sleepMs = { ms ->
                    sleeps.add(ms)
                    fakeNow += ms
                },
            )
            try {
                probe.awaitReady(server.url("/").toString(), timeoutMs = 400L)
                fail("Expected ServerReadinessTimeoutException")
            } catch (ex: ServerReadinessTimeoutException) {
                assertTrue(ex.message!!.contains("400ms"))
                assertEquals(listOf(40L, 80L, 160L, 120L), sleeps)
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `awaitReady respects coroutine cancellation`() = runTest {
        val server = MockWebServer()
        repeat(5) { server.enqueue(MockResponse().setResponseCode(503)) }
        server.start()
        try {
            val probe = ServerReadinessProbe(ioDispatcher = Dispatchers.IO)
            val job = async {
                probe.awaitReady(server.url("/").toString(), timeoutMs = 5_000L)
            }
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            try {
                job.await()
                fail("Expected CancellationException")
            } catch (_: CancellationException) {
                // expected
            }
        } finally {
            server.shutdown()
        }
    }
}
