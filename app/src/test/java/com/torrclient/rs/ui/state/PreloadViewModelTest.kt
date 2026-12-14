package com.torrclient.rs.ui.state

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.torrclient.rs.core.network.AuthGuardState
import com.torrclient.rs.core.network.DynamicHostInterceptor
import com.torrclient.rs.core.network.TlsTrustManager
import com.torrclient.rs.core.network.TorrServerApiClient
import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.core.player.CompanionServerInfo
import com.torrclient.rs.core.player.ExternalPlayerLauncher
import com.torrclient.rs.core.player.LocalServerController
import com.torrclient.rs.core.player.PlayerLaunchResult
import com.torrclient.rs.core.player.PlayerTarget
import com.torrclient.rs.core.profiles.ActiveProfileProvider
import com.torrclient.rs.core.profiles.ResolvedServerProfile
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.core.settings.AppPreferencesRepository
import com.torrclient.rs.data.db.TorrentEntity
import com.torrclient.rs.data.db.ViewedEntity
import com.torrclient.rs.data.repository.TorrentLocalStore
import com.torrclient.rs.data.repository.TorrentRepository
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PreloadViewModelTest {

    private val testDispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `auto-launch calls launcher with kodiPlaylistEnabled fileStats and torrentName without self-cancellation`() = runBlocking {
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.startsWith("/torrents") == true -> MockResponse().setResponseCode(200).setBody(
                    """{"hash":"h1","name":"Severance","stat":3,"stat_string":"Torrent working","preload_size":1024,"preloaded_bytes":2048,"loaded_size":2048}""",
                )
                request.path?.startsWith("/cache") == true -> MockResponse().setResponseCode(200).setBody(
                    """{"Hash":"h1","Pieces":{}}""",
                )
                else -> MockResponse().setResponseCode(200).setBody("")
            }
        }
        server.start()
        var vm: PreloadViewModel? = null
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val dataStore = InMemoryPreferencesDataStore()
            val prefsRepo = AppPreferencesRepository(dataStore)
            prefsRepo.setSelectedPlayer(PlayerTarget.KODI)
            prefsRepo.setKodiPlaylistEnabled(true)

            val profileProvider = fixedProfileProvider(baseUrl)
            val authGuard = AuthGuardState()
            val okHttp = TorrServerApiClient.buildDefaultClient(
                DynamicHostInterceptor(profileProvider, authGuard),
                TlsTrustManager(profileProvider),
            )
            val api = TorrServerApiClient(okHttp)
            val controller = fakeLocalController()
            val repo = TorrentRepository(api, emptyLocalStore())
            val launcher = ExternalPlayerLauncher(ContextWrapper(null), profileProvider, repo, controller)

            data class LaunchCall(
                val hash: String,
                val target: PlayerTarget,
                val kodiPlaylistEnabled: Boolean,
                val fileStats: List<TorrentFileStat>,
                val torrentName: String,
            )

            val launched = CompletableDeferred<LaunchCall>()
            val finished = CompletableDeferred<Unit>()
            val preloadVm = PreloadViewModel(
                api = api,
                okHttpClient = okHttp,
                profileProvider = profileProvider,
                authGuardState = authGuard,
                localServerController = controller,
                playerLauncher = launcher,
                preferencesRepository = prefsRepo,
                launchAction = { hash, _, _, _, _, target, _, _, _, kodiPlaylistEnabled, fileStats, torrentName ->
                    launched.complete(LaunchCall(hash, target, kodiPlaylistEnabled, fileStats, torrentName))
                    PlayerLaunchResult.Launched("http://test/playlist/Severance.m3u?hash=h1&index=1")
                },
            )
            vm = preloadVm

            val files = listOf(
                TorrentFileStat(1, "S01E01.mkv", 100L),
                TorrentFileStat(2, "S01E02.mkv", 200L),
            )
            preloadVm.startPreload(
                hash = "h1",
                fileId = 1,
                filePath = "S01E01.mkv",
                title = "Severance — S01E01",
                posterUrl = "",
                fileStats = files,
                torrentName = "Severance",
                onFinished = { finished.complete(Unit) },
            )

            val call = withTimeout(5_000L) { launched.await() }
            withTimeout(5_000L) { finished.await() }

            assertEquals("h1", call.hash)
            assertEquals(PlayerTarget.KODI, call.target)
            assertTrue(call.kodiPlaylistEnabled)
            assertEquals(files, call.fileStats)
            assertEquals("Severance", call.torrentName)
            assertFalse(preloadVm.uiState.value.isVisible)
        } finally {
            vm?.cancel()
            server.shutdown()
        }
    }

    @Test
    fun `cancel aborts auto-launch and invokes onFinished`() = runBlocking {
        val firstPoll = CompletableDeferred<Unit>()
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.startsWith("/torrents") == true -> {
                    firstPoll.complete(Unit)
                    MockResponse().setResponseCode(200).setBody(
                        """{"hash":"h2","name":"Slow","stat":2,"stat_string":"Torrent preload","preload_size":10000000,"preloaded_bytes":100,"loaded_size":100}""",
                    )
                }
                request.path?.startsWith("/cache") == true -> MockResponse().setResponseCode(200).setBody(
                    """{"Hash":"h2","Pieces":{}}""",
                )
                else -> MockResponse().setResponseCode(200).setBody("")
            }
        }
        server.start()
        var vm: PreloadViewModel? = null
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val dataStore = InMemoryPreferencesDataStore()
            val prefsRepo = AppPreferencesRepository(dataStore)
            val profileProvider = fixedProfileProvider(baseUrl)
            val authGuard = AuthGuardState()
            val okHttp = TorrServerApiClient.buildDefaultClient(
                DynamicHostInterceptor(profileProvider, authGuard),
                TlsTrustManager(profileProvider),
            )
            val api = TorrServerApiClient(okHttp)
            val controller = fakeLocalController()
            val repo = TorrentRepository(api, emptyLocalStore())
            val launcher = ExternalPlayerLauncher(ContextWrapper(null), profileProvider, repo, controller)

            var launchCount = 0
            var finishedCount = 0
            val preloadVm = PreloadViewModel(
                api = api,
                okHttpClient = okHttp,
                profileProvider = profileProvider,
                authGuardState = authGuard,
                localServerController = controller,
                playerLauncher = launcher,
                preferencesRepository = prefsRepo,
                launchAction = { _, _, _, _, _, _, _, _, _, _, _, _ ->
                    launchCount++
                    PlayerLaunchResult.Launched("http://test/stream")
                },
            )
            vm = preloadVm

            preloadVm.startPreload(
                hash = "h2",
                fileId = 1,
                filePath = "movie.mkv",
                title = "Slow",
                posterUrl = "",
                onFinished = { finishedCount++ },
            )

            withTimeout(5_000L) { firstPoll.await() }
            preloadVm.cancel()

            assertFalse(preloadVm.uiState.value.isVisible)
            assertEquals(0, launchCount)
            assertEquals(1, finishedCount)
        } finally {
            vm?.cancel()
            server.shutdown()
        }
    }

    @Test
    fun `replacing or cancelling while cache call is in flight yields zero stale launches and one user cancel callback`() = runBlocking {
        val aCacheEntered = CountDownLatch(1)
        val releaseACache = CountDownLatch(1)
        val a2CacheEntered = CountDownLatch(1)
        val releaseA2Cache = CountDownLatch(1)
        val aPolls = AtomicInteger(0)

        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                val body = request.body.readUtf8()
                return when {
                    path.startsWith("/torrents") -> {
                        when {
                            body.contains("\"hash\":\"hA\"") -> {
                                val call = aPolls.incrementAndGet()
                                val preloaded = if (call == 1) 40L else 100L
                                val stat = if (call == 1) 2 else 3
                                MockResponse().setResponseCode(200).setBody(
                                    """{"hash":"hA","name":"MovieA","stat":$stat,"preload_size":100,"preloaded_bytes":$preloaded,"loaded_size":$preloaded}""",
                                )
                            }
                            body.contains("\"hash\":\"hB\"") -> MockResponse().setResponseCode(200).setBody(
                                """{"hash":"hB","name":"MovieB","stat":3,"preload_size":100,"preloaded_bytes":100,"loaded_size":100}""",
                            )
                            else -> MockResponse().setResponseCode(200).setBody(
                                """{"hash":"hA2","name":"MovieA2","stat":2,"preload_size":100,"preloaded_bytes":25,"loaded_size":25}""",
                            )
                        }
                    }
                    path.startsWith("/cache") -> {
                        if (body.contains("\"hash\":\"hA\"")) {
                            aCacheEntered.countDown()
                            releaseACache.await(5, TimeUnit.SECONDS)
                            MockResponse().setResponseCode(200).setBody("""{"Hash":"hA","Pieces":{"0":{"Completed":true}}}""")
                        } else {
                            a2CacheEntered.countDown()
                            releaseA2Cache.await(5, TimeUnit.SECONDS)
                            MockResponse().setResponseCode(200).setBody("""{"Hash":"hA2","Pieces":{}}""")
                        }
                    }
                    else -> MockResponse().setResponseCode(200).setBody("")
                }
            }
        }
        server.start()
        var vm: PreloadViewModel? = null
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val prefsRepo = AppPreferencesRepository(InMemoryPreferencesDataStore())
            val profileProvider = fixedProfileProvider(baseUrl)
            val authGuard = AuthGuardState()
            val okHttp = TorrServerApiClient.buildDefaultClient(
                DynamicHostInterceptor(profileProvider, authGuard),
                TlsTrustManager(profileProvider),
            )
            val api = TorrServerApiClient(okHttp)
            val controller = fakeLocalController()
            val repo = TorrentRepository(api, emptyLocalStore())
            val launcher = ExternalPlayerLauncher(ContextWrapper(null), profileProvider, repo, controller)

            val launchHashes = mutableListOf<String>()
            val aFinished = AtomicInteger(0)
            val bFinished = CompletableDeferred<Unit>()
            val a2Finished = AtomicInteger(0)
            val preloadVm = PreloadViewModel(
                api = api,
                okHttpClient = okHttp,
                profileProvider = profileProvider,
                authGuardState = authGuard,
                localServerController = controller,
                playerLauncher = launcher,
                preferencesRepository = prefsRepo,
                launchAction = { hash, _, _, _, _, _, _, _, _, _, _, _ ->
                    launchHashes += hash
                    PlayerLaunchResult.Launched("http://test/$hash")
                },
            )
            vm = preloadVm

            // 1. Start A, wait until A is blocked inside /cache, silently replace with B.
            preloadVm.startPreload(
                hash = "hA",
                fileId = 1,
                filePath = "a.mkv",
                title = "Movie A",
                posterUrl = "",
                onFinished = { aFinished.incrementAndGet() },
            )
            assertTrue(aCacheEntered.await(5, TimeUnit.SECONDS))

            preloadVm.startPreload(
                hash = "hB",
                fileId = 1,
                filePath = "b.mkv",
                title = "Movie B",
                posterUrl = "",
                onFinished = { bFinished.complete(Unit) },
            )
            withTimeout(5_000L) { bFinished.await() }

            // Release stalled A /cache: must produce 0 launches for A, 0 finished callbacks for A, no stale progress.
            releaseACache.countDown()
            kotlinx.coroutines.delay(50L)

            assertEquals(listOf("hB"), launchHashes)
            assertEquals(0, aFinished.get())
            assertEquals("hB", preloadVm.uiState.value.hash)

            // 2. Start A2, wait on /cache, user cancel -> 0 launches and exactly 1 onFinished callback.
            preloadVm.startPreload(
                hash = "hA2",
                fileId = 1,
                filePath = "a2.mkv",
                title = "Movie A2",
                posterUrl = "",
                onFinished = { a2Finished.incrementAndGet() },
            )
            assertTrue(a2CacheEntered.await(5, TimeUnit.SECONDS))
            preloadVm.cancel()
            preloadVm.cancel() // idempotent second cancel still invokes callback once total
            releaseA2Cache.countDown()
            kotlinx.coroutines.delay(50L)

            assertEquals(listOf("hB"), launchHashes)
            assertEquals(1, a2Finished.get())
        } finally {
            vm?.replaceOrReset()
            server.shutdown()
        }
    }

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock {
                transform(state.value).also { state.value = it }
            }
    }

    private fun fixedProfileProvider(baseUrl: String): ActiveProfileProvider = object : ActiveProfileProvider {
        override fun currentActive(): ResolvedServerProfile = ResolvedServerProfile(
            profile = ServerProfile(id = "remote", name = "NAS", url = baseUrl, isLocal = false),
            plainPassword = "",
        )
    }

    private fun fakeLocalController(): LocalServerController = object : LocalServerController {
        override val companionInfo: StateFlow<CompanionServerInfo> = MutableStateFlow(CompanionServerInfo())
        override val isServerReachable: StateFlow<Boolean> = MutableStateFlow(true)
        override fun refreshCompanionInfo(): CompanionServerInfo = companionInfo.value
        override suspend fun ensureRunningAndReady(baseUrl: String): Boolean = true
        override fun startLocalServer(bindAddr: String) = Unit
        override suspend fun stopLocalServer(): Boolean = true
        override suspend fun configureAutoStart(enabled: Boolean, localBindAddr: String?): Boolean = true
    }

    private fun emptyLocalStore(): TorrentLocalStore = object : TorrentLocalStore {
        override fun observeTorrents(): Flow<List<TorrentEntity>> = emptyFlow()
        override fun observeViewed(): Flow<List<ViewedEntity>> = emptyFlow()
        override fun observeViewedByHash(hash: String): Flow<List<ViewedEntity>> = emptyFlow()
        override suspend fun getTorrent(hash: String): TorrentEntity? = null
        override suspend fun replaceAllTorrents(items: List<TorrentEntity>) = Unit
        override suspend fun upsertTorrent(item: TorrentEntity) = Unit
        override suspend fun upsertTorrents(items: List<TorrentEntity>) = Unit
        override suspend fun updateLocalPosterPath(hash: String, localPath: String) = Unit
        override suspend fun deleteTorrent(hash: String) = Unit
        override suspend fun clearAllTorrents() = Unit
        override suspend fun replaceAllViewed(items: List<ViewedEntity>) = Unit
        override suspend fun upsertViewed(item: ViewedEntity) = Unit
        override suspend fun deleteViewed(hash: String, fileIndex: Int) = Unit
        override suspend fun clearAllViewed() = Unit
    }
}
