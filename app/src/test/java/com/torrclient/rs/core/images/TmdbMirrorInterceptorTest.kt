package com.torrclient.rs.core.images

import java.net.InetAddress
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Test

class TmdbMirrorInterceptorTest {

    @Test
    fun `falls back from image tmdb org to mirror on 403 and 500`() {
        val primary = MockWebServer()
        val mirror = MockWebServer()
        primary.enqueue(MockResponse().setResponseCode(403))
        mirror.enqueue(MockResponse().setResponseCode(200).setBody("mirror-ok-403"))
        primary.enqueue(MockResponse().setResponseCode(502))
        mirror.enqueue(MockResponse().setResponseCode(200).setBody("mirror-ok-502"))
        primary.start()
        mirror.start()

        try {
            val dns = object : Dns {
                override fun lookup(hostname: String): List<InetAddress> =
                    if (hostname.equals("image.tmdb.org", ignoreCase = true)) {
                        listOf(InetAddress.getByName("127.0.0.1"))
                    } else {
                        Dns.SYSTEM.lookup(hostname)
                    }
            }
            val client = OkHttpClient.Builder()
                .dns(dns)
                .addInterceptor(
                    TmdbMirrorInterceptor(
                        mirrorHost = "127.0.0.1",
                        mirrorScheme = "http",
                        mirrorPort = mirror.port,
                    ),
                )
                .build()

            val req = Request.Builder()
                .url("http://image.tmdb.org:${primary.port}/t/p/w500/abc.jpg")
                .build()

            client.newCall(req).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("mirror-ok-403", resp.body!!.string())
            }
            client.newCall(req).execute().use { resp ->
                assertEquals(200, resp.code)
                assertEquals("mirror-ok-502", resp.body!!.string())
            }
            assertEquals("/t/p/w500/abc.jpg", mirror.takeRequest().path)
        } finally {
            primary.shutdown()
            mirror.shutdown()
        }
    }
}
