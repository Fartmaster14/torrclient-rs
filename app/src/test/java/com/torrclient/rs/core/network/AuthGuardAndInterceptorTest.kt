package com.torrclient.rs.core.network

import com.torrclient.rs.core.profiles.ActiveProfileProvider
import com.torrclient.rs.core.profiles.ResolvedServerProfile
import com.torrclient.rs.core.profiles.ServerProfile
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class AuthGuardAndInterceptorTest {

    @Test
    fun `rewrites base url attaches basic auth and strips auth on echo`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("MatriX.150.rs-0.1.0"))
        server.enqueue(MockResponse().setResponseCode(200).setBody("[]"))
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val provider = FixedProfileProvider(
                ServerProfile(id = "nas", name = "NAS", url = baseUrl, username = "admin"),
                plainPassword = "secret",
            )
            val guard = AuthGuardState()
            val client = OkHttpClient.Builder()
                .addInterceptor(DynamicHostInterceptor(provider, guard))
                .build()

            client.newCall(Request.Builder().url("http://torrserver.local/echo").get().build()).execute().use {
                assertEquals(200, it.code)
            }
            val echoReq = server.takeRequest()
            assertEquals("/echo", echoReq.path)
            assertNull(echoReq.getHeader("Authorization"))

            client.newCall(Request.Builder().url("http://torrserver.local/torrents").get().build()).execute().use {
                assertEquals(200, it.code)
            }
            val apiReq = server.takeRequest()
            assertEquals("/torrents", apiReq.path)
            assertEquals("Basic YWRtaW46c2VjcmV0", apiReq.getHeader("Authorization"))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `401 blocks subsequent requests without hitting server while echo stays allowed`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"unauthorized"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("torrserver-rs/0.1.0"))
        server.start()
        try {
            val provider = FixedProfileProvider(
                ServerProfile(id = "nas", name = "NAS", url = server.url("/").toString().trimEnd('/'), username = "u"),
                plainPassword = "bad",
            )
            val guard = AuthGuardState()
            val client = OkHttpClient.Builder()
                .addInterceptor(DynamicHostInterceptor(provider, guard))
                .build()

            client.newCall(Request.Builder().url("http://torrserver.local/torrents").get().build()).execute().use {
                assertEquals(401, it.code)
            }
            assertTrue(guard.isBlocked("nas"))
            assertTrue(guard.status.value is AuthBlockStatus.Unauthorized)

            try {
                client.newCall(Request.Builder().url("http://torrserver.local/torrents").get().build()).execute()
                fail("Expected AuthBlockedException")
            } catch (_: AuthBlockedException) {
                // expected — no second network request sent
            }
            assertEquals(1, server.requestCount)

            client.newCall(Request.Builder().url("http://torrserver.local/echo").get().build()).execute().use {
                assertEquals(200, it.code)
            }
            assertEquals(2, server.requestCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `429 parses Retry-After header and expires after window`() {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(429).addHeader("Retry-After", "120"))
        server.start()
        try {
            var now = 1_000_000L
            val guard = AuthGuardState(nowMs = { now })
            val provider = FixedProfileProvider(
                ServerProfile(id = "nas", name = "NAS", url = server.url("/").toString().trimEnd('/'), username = "u"),
                plainPassword = "bad",
            )
            val client = OkHttpClient.Builder()
                .addInterceptor(DynamicHostInterceptor(provider, guard))
                .build()

            client.newCall(Request.Builder().url("http://torrserver.local/torrents").get().build()).execute().use {
                assertEquals(429, it.code)
            }
            val status = guard.status.value as AuthBlockStatus.RateLimited
            assertEquals(120L, status.retryAfterSec)
            assertTrue(guard.isBlocked("nas"))
            assertEquals(120L, guard.remainingRetrySeconds())

            now += 120_000L
            assertFalse(guard.isBlocked("nas"))
            assertEquals(AuthBlockStatus.None, guard.status.value)
        } finally {
            server.shutdown()
        }
    }

    private class FixedProfileProvider(
        private val profile: ServerProfile,
        private val plainPassword: String,
    ) : ActiveProfileProvider {
        override fun currentActive(): ResolvedServerProfile = ResolvedServerProfile(profile, plainPassword)
    }
}
