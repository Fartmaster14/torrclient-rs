package com.torrclient.rs.core.network

import com.torrclient.rs.core.profiles.ActiveProfileProvider
import com.torrclient.rs.core.profiles.ActiveProfileSnapshot
import com.torrclient.rs.core.profiles.ResolvedServerProfile
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.data.db.TorrentEntity
import com.torrclient.rs.data.db.ViewedEntity
import com.torrclient.rs.data.polling.AdaptivePoller
import com.torrclient.rs.data.repository.TorrentLocalStore
import com.torrclient.rs.data.repository.TorrentRepository
import java.math.BigInteger
import java.security.Principal
import java.security.PublicKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TlsAndPollingTest {

    @Test
    fun `TlsTrustManager rejects untrusted cert unless SHA-256 pin matches profile`() {
        val cert = FakeX509Certificate(byteArrayOf(1, 2, 3, 4, 5))
        val expectedHex = TlsTrustManager.sha256Hex(cert)
        val expectedColon = TlsTrustManager.formatFingerprint(expectedHex)

        val rejectingSystemTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
                throw CertificateException("self-signed")
            }
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

        var currentPin = ""
        val provider = object : ActiveProfileProvider {
            override fun currentActive(): ResolvedServerProfile = ResolvedServerProfile(
                profile = ServerProfile(id = "ssl", name = "SSL", url = "https://nas:8091", certPinSha256 = currentPin),
                plainPassword = "",
            )
        }
        val tm = TlsTrustManager(provider, rejectingSystemTm)

        try {
            tm.checkServerTrusted(arrayOf(cert), "RSA")
            fail("Expected UntrustedServerCertificateException")
        } catch (ex: UntrustedServerCertificateException) {
            assertEquals(expectedColon, ex.sha256Pin)
        }

        currentPin = expectedColon.lowercase()
        tm.checkServerTrusted(arrayOf(cert), "RSA")
    }

    @Test
    fun `AdaptivePoller syncs server into repository preserving localPosterPath and stops on AuthGuard`() = runTest {
        val server = createMockTorrServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val provider = object : ActiveProfileProvider {
                override fun currentActive(): ResolvedServerProfile = ResolvedServerProfile(
                    profile = ServerProfile(id = "local", name = "Local", url = baseUrl, isLocal = true),
                    plainPassword = "",
                )
            }
            val guard = AuthGuardState()
            val client = OkHttpClient.Builder()
                .addInterceptor(DynamicHostInterceptor(provider, guard))
                .build()
            val api = TorrServerApiClient(client)
            val store = InMemoryTorrentStore()
            val repo = TorrentRepository(api, store)

            val seeded = repo.refreshTorrents()
            assertEquals(7, seeded.size)
            val firstHash = seeded.first().hash
            repo.updateLocalPosterPath(firstHash, "/data/files/tv_posters/$firstHash.jpg")

            val resumed = MutableStateFlow(true)
            var ticks = 0
            val blockedTriggered = CompletableDeferred<Unit>()
            val poller = AdaptivePoller(
                repository = repo,
                authGuardState = guard,
                activeIntervalMs = 10L,
                idleIntervalMs = 10L,
                sleepMs = {
                    ticks++
                    if (ticks >= 2) {
                        guard.onUnauthorized("local")
                        blockedTriggered.complete(Unit)
                    }
                },
            )
            val job = launch { poller.pollWhile(resumed) }
            blockedTriggered.await()
            val ticksAtBlock = ticks
            kotlinx.coroutines.delay(50)
            assertEquals(ticksAtBlock, ticks)
            job.cancelAndJoin()

            assertTrue(ticks >= 2)
            assertEquals("/data/files/tv_posters/$firstHash.jpg", store.getTorrent(firstHash)?.localPosterPath)
            assertEquals(4, repo.viewed.first().size)
        } finally {
            server.shutdown()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `AdaptivePoller auto-resumes pollWhile after clearAll and RateLimited window expiry`() = runTest {
        val server = createMockTorrServer(varyTorrentsPerPoll = true)
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val provider = object : ActiveProfileProvider {
                override fun currentActive(): ResolvedServerProfile = ResolvedServerProfile(
                    profile = ServerProfile(id = "local", name = "Local", url = baseUrl, isLocal = true),
                    plainPassword = "",
                )
            }
            val guard = AuthGuardState(nowMs = { testScheduler.currentTime })
            val client = OkHttpClient.Builder()
                .addInterceptor(DynamicHostInterceptor(provider, guard))
                .build()
            val api = TorrServerApiClient(client)
            val store = InMemoryTorrentStore()
            val repo = TorrentRepository(api, store)

            val resumed = MutableStateFlow(true)
            val sleepHistory = mutableListOf<Long>()
            var polls = 0
            val initialPoll = CompletableDeferred<Unit>()
            var resumeAfterUnauthTarget = Int.MAX_VALUE
            val resumedAfterUnauth = CompletableDeferred<Unit>()
            var resumeAfterRateLimitTarget = Int.MAX_VALUE
            val resumedAfterRateLimit = CompletableDeferred<Unit>()

            store.onReplace = {
                polls++
                if (polls == 1) initialPoll.complete(Unit)
                if (polls >= resumeAfterUnauthTarget) resumedAfterUnauth.complete(Unit)
                if (polls >= resumeAfterRateLimitTarget) resumedAfterRateLimit.complete(Unit)
            }

            val poller = AdaptivePoller(
                repository = repo,
                authGuardState = guard,
                activeIntervalMs = 50L,
                idleIntervalMs = 50L,
                sleepMs = { ms ->
                    sleepHistory.add(ms)
                    delay(ms)
                },
            )
            val job = launch { poller.pollWhile(resumed) }

            initialPoll.await()
            guard.onUnauthorized("local")
            val pollsAtUnauth = polls
            delay(200L)
            assertEquals(pollsAtUnauth, polls)
            assertTrue(guard.status.value is AuthBlockStatus.Unauthorized)

            resumeAfterUnauthTarget = pollsAtUnauth + 1
            guard.clearAll()
            resumedAfterUnauth.await()
            assertEquals(AuthBlockStatus.None, guard.status.value)

            val pollsBeforeRateLimit = polls
            resumeAfterRateLimitTarget = pollsBeforeRateLimit + 1
            guard.onRateLimited("local", retryAfterHeader = "2")
            resumedAfterRateLimit.await()

            assertTrue(sleepHistory.contains(2_000L))
            assertEquals(AuthBlockStatus.None, guard.status.value)
            assertTrue(polls > pollsBeforeRateLimit)
            job.cancelAndJoin()
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `TorrentRepository deduplicates identical refreshTorrents JSON and invalidates on mutations`() = runTest {
        val server = createMockTorrServer()
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val provider = object : ActiveProfileProvider {
                override fun currentActive(): ResolvedServerProfile = ResolvedServerProfile(
                    profile = ServerProfile(id = "local", name = "Local", url = baseUrl, isLocal = true),
                    plainPassword = "",
                )
            }
            val client = OkHttpClient.Builder()
                .addInterceptor(DynamicHostInterceptor(provider, AuthGuardState()))
                .build()
            val api = TorrServerApiClient(client)
            val store = InMemoryTorrentStore()
            var replaceCount = 0
            store.onReplace = { replaceCount++ }
            val repo = TorrentRepository(api, store)

            val first = repo.refreshTorrents()
            val second = repo.refreshTorrents()

            assertEquals(7, first.size)
            assertEquals(first, second)
            assertEquals(1, replaceCount)

            repo.dropTorrent(first.first().hash)
            assertEquals(2, replaceCount)

            repo.removeTorrent(first[1].hash)
            repo.refreshTorrents()
            assertEquals(3, replaceCount)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `profile switch A to B while A poll is in flight leaves only B rows and fetches B viewed`() = runBlocking {
        val aPollInFlight = CompletableDeferred<Unit>()
        val releaseAPoll = CountDownLatch(1)
        val bViewedFetched = CompletableDeferred<Unit>()
        val aResponseReturned = CompletableDeferred<Unit>()

        val serverA = MockWebServer()
        serverA.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                return when {
                    request.path?.startsWith("/torrents") == true -> {
                        aPollInFlight.complete(Unit)
                        releaseAPoll.await(5, TimeUnit.SECONDS)
                        aResponseReturned.complete(Unit)
                        MockResponse().setResponseCode(200).setBody(
                            """[{"hash":"shared1","title":"From A","name":"From A.mkv","stat":3}]""",
                        )
                    }
                    request.path?.startsWith("/viewed") == true -> {
                        MockResponse().setResponseCode(200).setBody(
                            """[{"hash":"shared1","file_index":1,"timecode":999.0}]""",
                        )
                    }
                    else -> MockResponse().setResponseCode(200).setBody(body)
                }
            }
        }
        val bTorrentsCalls = AtomicInteger(0)
        val bViewedCalls = AtomicInteger(0)
        val serverB = MockWebServer()
        serverB.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.startsWith("/torrents") == true -> {
                    bTorrentsCalls.incrementAndGet()
                    MockResponse().setResponseCode(200).setBody(
                        """[{"hash":"shared1","title":"From B","name":"From B.mkv","stat":3}]""",
                    )
                }
                request.path?.startsWith("/viewed") == true -> {
                    bViewedCalls.incrementAndGet()
                    bViewedFetched.complete(Unit)
                    MockResponse().setResponseCode(200).setBody(
                        """[{"hash":"shared1","file_index":2,"timecode":123.5}]""",
                    )
                }
                else -> MockResponse().setResponseCode(404)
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
            val authGuard = AuthGuardState()
            val okHttp = TorrServerApiClient.buildDefaultClient(
                DynamicHostInterceptor(provider, authGuard),
                TlsTrustManager(provider),
            )
            val api = TorrServerApiClient(okHttp)
            val store = InMemoryTorrentStore()
            val repo = TorrentRepository(api, store, activeSnapshots = snapshotFlow)
            val poller = AdaptivePoller(
                repository = repo,
                authGuardState = authGuard,
                profileSnapshots = snapshotFlow,
                activeIntervalMs = 20L,
                idleIntervalMs = 20L,
                sleepMs = { delay(it) },
            )
            val isResumed = MutableStateFlow(true)
            val pollJob = launch { poller.pollWhile(isResumed) }
            try {
                withTimeout(5_000L) { aPollInFlight.await() }

                // Switch profile A -> B while A's /torrents call is stalled.
                snapshotFlow.value = ActiveProfileSnapshot(
                    revision = 2L,
                    profile = ServerProfile(id = "profB", name = "B", url = baseB),
                    plainPassword = "",
                    isLoaded = true,
                )

                withTimeout(5_000L) { bViewedFetched.await() }
                withTimeout(5_000L) {
                    store.observeViewed().first { rows ->
                        rows.any { it.hash == "shared1" && it.fileIndex == 2 }
                    }
                }

                // Release stalled response from A last and give coroutine loop time to process/drop it.
                releaseAPoll.countDown()
                withTimeout(5_000L) { aResponseReturned.await() }
                delay(80L)

                val torrents = store.observeTorrents().first()
                assertEquals(1, torrents.size)
                assertEquals("From B", torrents.first().title)

                val viewed = store.observeViewed().first()
                assertEquals(1, viewed.size)
                assertEquals(2, viewed.first().fileIndex)
                assertEquals(123.5, viewed.first().timecode, 0.01)
                assertTrue(bTorrentsCalls.get() >= 1)
                assertTrue(bViewedCalls.get() >= 1)
            } finally {
                pollJob.cancelAndJoin()
            }
        } finally {
            serverA.shutdown()
            serverB.shutdown()
        }
    }

    private fun createMockTorrServer(varyTorrentsPerPoll: Boolean = false): MockWebServer = MockWebServer().apply {
        fun buildTorrentsJson(pollSeq: Int): String = (1..7).joinToString(prefix = "[", postfix = "]") { idx ->
            val ts = if (varyTorrentsPerPoll) idx + pollSeq * 100 else idx
            """{"hash":"hash$idx","title":"Title $idx","name":"Name $idx","stat":5,"torrent_size":1000000,"timestamp":$ts}"""
        }
        val viewedJson = (1..4).joinToString(prefix = "[", postfix = "]") { idx ->
            """{"hash":"hash$idx","file_index":1,"timecode":10.0}"""
        }
        var torrentPollCount = 0
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                return when (request.path) {
                    "/torrents" -> MockResponse().setResponseCode(200).setBody(buildTorrentsJson(torrentPollCount++))
                    "/viewed" -> MockResponse().setResponseCode(200).setBody(viewedJson)
                    "/echo" -> MockResponse().setResponseCode(200).setBody("MatriX.150.rs-0.1.0")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
    }

    private class InMemoryTorrentStore : TorrentLocalStore {
        var onReplace: (() -> Unit)? = null
        private val torrentsFlow = MutableStateFlow<List<TorrentEntity>>(emptyList())
        private val viewedFlow = MutableStateFlow<List<ViewedEntity>>(emptyList())

        override fun observeTorrents(): Flow<List<TorrentEntity>> = torrentsFlow
        override fun observeViewed(): Flow<List<ViewedEntity>> = viewedFlow
        override fun observeViewedByHash(hash: String): Flow<List<ViewedEntity>> =
            viewedFlow.map { list -> list.filter { it.hash == hash } }

        override suspend fun getTorrent(hash: String): TorrentEntity? =
            torrentsFlow.value.firstOrNull { it.hash == hash }

        override suspend fun replaceAllTorrents(items: List<TorrentEntity>) {
            val existing = torrentsFlow.value.associateBy { it.hash }
            torrentsFlow.value = items.map { item ->
                val prev = existing[item.hash]
                if (prev != null && item.localPosterPath.isEmpty() && prev.localPosterPath.isNotEmpty() && prev.poster == item.poster) {
                    item.copy(localPosterPath = prev.localPosterPath)
                } else {
                    item
                }
            }
            onReplace?.invoke()
        }

        override suspend fun upsertTorrent(item: TorrentEntity) {
            torrentsFlow.value = torrentsFlow.value.filterNot { it.hash == item.hash } + item
        }

        override suspend fun upsertTorrents(items: List<TorrentEntity>) {
            val map = torrentsFlow.value.associateBy { it.hash }.toMutableMap()
            items.forEach { map[it.hash] = it }
            torrentsFlow.value = map.values.toList()
        }

        override suspend fun updateLocalPosterPath(hash: String, localPath: String) {
            torrentsFlow.value = torrentsFlow.value.map {
                if (it.hash == hash) it.copy(localPosterPath = localPath) else it
            }
        }

        override suspend fun deleteTorrent(hash: String) {
            torrentsFlow.value = torrentsFlow.value.filterNot { it.hash == hash }
            viewedFlow.value = viewedFlow.value.filterNot { it.hash == hash }
        }

        override suspend fun clearAllTorrents() {
            torrentsFlow.value = emptyList()
        }

        override suspend fun replaceAllViewed(items: List<ViewedEntity>) {
            viewedFlow.value = items
        }

        override suspend fun upsertViewed(item: ViewedEntity) {
            viewedFlow.value = viewedFlow.value.filterNot { it.hash == item.hash && it.fileIndex == item.fileIndex } + item
        }

        override suspend fun deleteViewed(hash: String, fileIndex: Int) {
            viewedFlow.value = if (fileIndex == -1) {
                viewedFlow.value.filterNot { it.hash == hash }
            } else {
                viewedFlow.value.filterNot { it.hash == hash && it.fileIndex == fileIndex }
            }
        }

        override suspend fun clearAllViewed() {
            viewedFlow.value = emptyList()
        }
    }

    private class FakeX509Certificate(private val raw: ByteArray) : X509Certificate() {
        override fun getEncoded(): ByteArray = raw
        override fun getSubjectX500Principal(): X500Principal = X500Principal("CN=torrserver.local")
        override fun getIssuerX500Principal(): X500Principal = X500Principal("CN=torrserver.local")
        override fun verify(key: PublicKey?) = Unit
        override fun verify(key: PublicKey?, sigProvider: String?) = Unit
        override fun toString(): String = "FakeX509Certificate"
        override fun getPublicKey(): PublicKey = throw UnsupportedOperationException()
        override fun getCriticalExtensionOIDs(): MutableSet<String>? = null
        override fun getNonCriticalExtensionOIDs(): MutableSet<String>? = null
        override fun getExtensionValue(oid: String?): ByteArray? = null
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun checkValidity() = Unit
        override fun checkValidity(date: Date?) = Unit
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getIssuerDN(): Principal = issuerX500Principal
        @Suppress("OVERRIDE_DEPRECATION")
        override fun getSubjectDN(): Principal = subjectX500Principal
        override fun getNotBefore(): Date = Date(0)
        override fun getNotAfter(): Date = Date(Long.MAX_VALUE)
        override fun getTBSCertificate(): ByteArray = raw
        override fun getSignature(): ByteArray = ByteArray(0)
        override fun getSigAlgName(): String = "SHA256withRSA"
        override fun getSigAlgOID(): String = "1.2.840.113549.1.1.11"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
    }
}
