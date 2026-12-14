package com.torrclient.rs.core.network

import com.torrclient.rs.core.network.dto.BTSetsDto
import com.torrclient.rs.core.network.dto.CacheStateDto
import com.torrclient.rs.core.network.dto.NetworkStatusDto
import com.torrclient.rs.core.network.dto.PosterSearchResponseDto
import com.torrclient.rs.core.network.dto.SubsTrackDto
import com.torrclient.rs.core.network.dto.TorrServerJson
import com.torrclient.rs.core.network.dto.TorrentStat
import com.torrclient.rs.core.network.dto.TorrentStatus
import com.torrclient.rs.core.network.dto.UpdateCheckDto
import com.torrclient.rs.core.network.dto.ViewedDto
import com.torrclient.rs.core.profiles.ActiveProfileProvider
import com.torrclient.rs.core.profiles.ActiveProfileSnapshot
import com.torrclient.rs.core.profiles.ResolvedServerProfile
import com.torrclient.rs.core.profiles.ServerProfile
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DtoSerializationTest {

    @Test
    fun `TorrentStatus handles skip_serializing_if defaults and full file_stats`() {
        val minimal = TorrServerJson.decodeFromString<TorrentStatus>("""{"hash":"abc","stat":5}""")
        assertEquals("abc", minimal.hash)
        assertEquals(TorrentStat.IN_DB, minimal.stat)
        assertEquals("", minimal.title)
        assertEquals(0L, minimal.torrentSize)
        assertEquals(0.0, minimal.downloadSpeed, 0.0)
        assertTrue(minimal.fileStats.isEmpty())

        val full = TorrServerJson.decodeFromString<TorrentStatus>(
            """{"hash":"def","title":"Film","stat":3,"download_speed":1048576.5,"file_stats":[{"id":1,"path":"a.mkv","length":2048}]}""",
        )
        assertEquals(1, full.fileStats.size)
        assertEquals(1, full.fileStats.first().id)
        assertEquals("a.mkv", full.fileStats.first().path)
        assertEquals(2048L, full.fileStats.first().length)
    }

    @Test
    fun `CacheStateDto and BTSetsDto handle PascalCase empty dormant object and Go nulls`() {
        val dormantCache = TorrServerJson.decodeFromString<CacheStateDto>("{}")
        assertEquals("", dormantCache.Hash)
        assertTrue(dormantCache.Pieces.isEmpty())

        val activeCache = TorrServerJson.decodeFromString<CacheStateDto>(
            """{"Hash":"h1","Capacity":67108864,"Filled":524288,"PiecesLength":524288,"PiecesCount":10,"Pieces":{"0":{"Id":0,"Length":524288,"Size":524288,"Completed":true,"Priority":5}},"Readers":[{"Start":0,"End":4,"Reader":1}]}""",
        )
        assertEquals("h1", activeCache.Hash)
        assertEquals(true, activeCache.Pieces[0]?.Completed)
        assertEquals(1, activeCache.Readers.first().Reader)

        val sets = TorrServerJson.decodeFromString<BTSetsDto>(
            """{"CacheSize":1073741824,"TorznabUrls":null,"TMDBSettings":null,"TorrServeCompat":null,"UnknownExtra":42}""",
        )
        assertEquals(1_073_741_824L, sets.CacheSize)
        assertTrue(sets.TorznabUrls.isEmpty())
        assertEquals("https://api.themoviedb.org", sets.TMDBSettings.APIURL)
        assertTrue(sets.TorrServeCompat)
    }

    @Test
    fun `Viewed NetworkStatus UpdateCheck PosterSearch Subs DTOs deserialize with defaults`() {
        val viewed = TorrServerJson.decodeFromString<List<ViewedDto>>("""[{"hash":"h","file_index":2}]""")
        assertEquals(2, viewed.first().fileIndex)
        assertEquals(0.0, viewed.first().timecode, 0.0)

        val net = TorrServerJson.decodeFromString<NetworkStatusDto>(
            """{"upnp_enabled":true,"upnp_state":"ok","listen_port":8090,"tls":{"enabled":true,"active":true,"port":8091}}""",
        )
        assertTrue(net.upnpEnabled)
        assertTrue(net.tls.active)
        assertEquals(8091, net.tls.port)

        val upd = TorrServerJson.decodeFromString<UpdateCheckDto>(
            """{"current_version":"0.1.0","latest_version":"0.2.0","update_available":true,"can_self_update":false,"self_update_reason":"disabled"}""",
        )
        assertTrue(upd.updateAvailable)
        assertFalse(upd.canSelfUpdate)

        val posters = TorrServerJson.decodeFromString<PosterSearchResponseDto>(
            """{"results":[{"poster":"https://x/p.jpg","title":"Dune","source":"tmdb"}]}""",
        )
        assertEquals(1, posters.results.size)

        val subs = TorrServerJson.decodeFromString<List<SubsTrackDto>>(
            """[{"index":1,"label":"Russian","url":"/subs/h/1?track=1"}]""",
        )
        assertEquals("Russian", subs.first().label)
    }

    @Test
    fun `uploadTorrents parses both JsonObject and JsonArray polymorphically`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"hash":"single1","title":"One"}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""[{"hash":"multi1"},{"hash":"multi2"}]"""))
        server.start()
        try {
            val api = createTestApi(server)
            val single = api.uploadTorrents(listOf(UploadTorrentFile("one.torrent", byteArrayOf(1, 2, 3))))
            assertEquals(listOf("single1"), single.map { it.hash })

            val multi = api.uploadTorrents(
                listOf(
                    UploadTorrentFile("a.torrent", byteArrayOf(1)),
                    UploadTorrentFile("b.torrent", byteArrayOf(2)),
                ),
            )
            assertEquals(listOf("multi1", "multi2"), multi.map { it.hash })
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `updateSettings performs get before set and preserves unknown fields`() = runTest {
        val server = MockWebServer()
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"CacheSize":67108864,"UseDisk":false,"FutureServerFlag":"keep_me"}""",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody("{}"))
        server.start()
        try {
            val api = createTestApi(server)
            api.updateSettings(buildJsonObject { put("UseDisk", true) })

            val req1 = TorrServerJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            val req2 = TorrServerJson.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
            assertEquals("get", req1["action"]?.jsonPrimitive?.content)
            assertEquals("set", req2["action"]?.jsonPrimitive?.content)

            val sets = req2["sets"]!!.jsonObject
            assertEquals(true, sets["UseDisk"]?.jsonPrimitive?.boolean)
            assertEquals("keep_me", sets["FutureServerFlag"]?.jsonPrimitive?.content)
            assertEquals("67108864", sets["CacheSize"]?.jsonPrimitive?.content)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `concurrent BTSets patches serialize get-merge-set and stale profile switch rejects write before set`() = runBlocking {
        val stateLock = Any()
        var serverSets = """{"CacheSize":67108864,"UseDisk":false,"ConnectionsLimit":25,"FutureFlag":"keep"}"""
        val firstGetEntered = CompletableDeferred<Unit>()
        val releaseFirstGet = CountDownLatch(1)
        val getCalls = AtomicInteger(0)

        val serverA = MockWebServer()
        serverA.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val json = TorrServerJson.parseToJsonElement(request.body.readUtf8()).jsonObject
                return when (json["action"]?.jsonPrimitive?.content) {
                    "get" -> {
                        val callNum = getCalls.incrementAndGet()
                        if (callNum == 1) {
                            firstGetEntered.complete(Unit)
                            releaseFirstGet.await(5, TimeUnit.SECONDS)
                        }
                        val snap = synchronized(stateLock) { serverSets }
                        MockResponse().setResponseCode(200).setBody(snap)
                    }
                    "set" -> {
                        synchronized(stateLock) {
                            serverSets = json["sets"]!!.jsonObject.toString()
                        }
                        MockResponse().setResponseCode(200).setBody("{}")
                    }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val serverB = MockWebServer()
        val serverBWrites = AtomicInteger(0)
        serverB.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val json = TorrServerJson.parseToJsonElement(request.body.readUtf8()).jsonObject
                if (json["action"]?.jsonPrimitive?.content == "set") {
                    serverBWrites.incrementAndGet()
                }
                return MockResponse().setResponseCode(200).setBody("{}")
            }
        }
        serverA.start()
        serverB.start()
        try {
            val baseA = serverA.url("/").toString().trimEnd('/')
            val baseB = serverB.url("/").toString().trimEnd('/')
            val snapshotFlow = MutableStateFlow(
                ActiveProfileSnapshot(
                    revision = 1L,
                    profile = ServerProfile(id = "profA", name = "A", url = baseA),
                    plainPassword = "",
                    isLoaded = true,
                ),
            )
            val provider = object : ActiveProfileProvider {
                override fun currentActive(): ResolvedServerProfile {
                    val s = snapshotFlow.value
                    return ResolvedServerProfile(s.profile, s.plainPassword)
                }

                override fun activeSnapshot(): ActiveProfileSnapshot = snapshotFlow.value
            }
            val api = TorrServerApiClient(
                OkHttpClient.Builder()
                    .addInterceptor(DynamicHostInterceptor(provider, AuthGuardState()))
                    .build(),
            )

            // Part A: delayed first GET while second distinct patch starts concurrently -> both preserved.
            val job1 = async {
                api.updateSettings(
                    buildJsonObject { put("UseDisk", true) },
                    requestScope = ProfileRequestScope("profA", 1L),
                )
            }
            withTimeout(5_000L) { firstGetEntered.await() }
            val job2 = async {
                api.updateSettings(
                    buildJsonObject { put("ConnectionsLimit", 100) },
                    requestScope = ProfileRequestScope("profA", 1L),
                )
            }
            releaseFirstGet.countDown()
            job1.await()
            job2.await()

            val finalSets = TorrServerJson.parseToJsonElement(serverSets).jsonObject
            assertEquals(true, finalSets["UseDisk"]?.jsonPrimitive?.boolean)
            assertEquals("100", finalSets["ConnectionsLimit"]?.jsonPrimitive?.content)
            assertEquals("keep", finalSets["FutureFlag"]?.jsonPrimitive?.content)

            // Part B: profile switches from A -> B before `set` runs -> stale write rejected before hitting server B.
            val staleGetEntered = CompletableDeferred<Unit>()
            val releaseStaleGet = CountDownLatch(1)
            val serverASlowForSwitch = MockWebServer()
            serverASlowForSwitch.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
                override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                    val json = TorrServerJson.parseToJsonElement(request.body.readUtf8()).jsonObject
                    return when (json["action"]?.jsonPrimitive?.content) {
                        "get" -> {
                            staleGetEntered.complete(Unit)
                            releaseStaleGet.await(5, TimeUnit.SECONDS)
                            MockResponse().setResponseCode(200).setBody("""{"UseDisk":false}""")
                        }
                        else -> MockResponse().setResponseCode(200).setBody("{}")
                    }
                }
            }
            serverASlowForSwitch.start()
            try {
                snapshotFlow.value = ActiveProfileSnapshot(
                    revision = 10L,
                    profile = ServerProfile(id = "profA", name = "A", url = serverASlowForSwitch.url("/").toString().trimEnd('/')),
                    plainPassword = "",
                    isLoaded = true,
                )
                val staleJob = async {
                    runCatching {
                        api.updateSettings(
                            buildJsonObject { put("UseDisk", true) },
                            requestScope = ProfileRequestScope("profA", 10L),
                        )
                    }
                }
                withTimeout(5_000L) { staleGetEntered.await() }
                snapshotFlow.value = ActiveProfileSnapshot(
                    revision = 11L,
                    profile = ServerProfile(id = "profB", name = "B", url = baseB),
                    plainPassword = "",
                    isLoaded = true,
                )
                releaseStaleGet.countDown()
                val err = staleJob.await().exceptionOrNull()
                assertTrue("Expected StaleProfileRequestException, got $err", err is StaleProfileRequestException)
                assertEquals(0, serverBWrites.get())
            } finally {
                serverASlowForSwitch.shutdown()
            }
        } finally {
            serverA.shutdown()
            serverB.shutdown()
        }
    }

    private fun createTestApi(server: MockWebServer): TorrServerApiClient {
        val provider = object : ActiveProfileProvider {
            override fun currentActive(): ResolvedServerProfile = ResolvedServerProfile(
                profile = ServerProfile(id = "test", name = "Test", url = server.url("/").toString().trimEnd('/')),
                plainPassword = "",
            )
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(DynamicHostInterceptor(provider, AuthGuardState()))
            .build()
        return TorrServerApiClient(client)
    }
}
