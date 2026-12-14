package com.torrclient.rs.core.intent

import android.content.ContextWrapper
import android.content.Intent
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.torrclient.rs.core.network.AuthGuardState
import com.torrclient.rs.core.network.DynamicHostInterceptor
import com.torrclient.rs.core.network.TlsTrustManager
import com.torrclient.rs.core.network.TorrServerApiClient
import com.torrclient.rs.core.player.CompanionServerInfo
import com.torrclient.rs.core.player.ExternalPlayerLauncher
import com.torrclient.rs.core.player.KodiPlaybackSelector
import com.torrclient.rs.core.player.LocalServerController
import com.torrclient.rs.core.player.PlayerLaunchResult
import com.torrclient.rs.core.profiles.ActiveProfileProvider
import com.torrclient.rs.core.profiles.ResolvedServerProfile
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.core.settings.AppPreferencesRepository
import com.torrclient.rs.data.db.TorrentEntity
import com.torrclient.rs.data.db.ViewedEntity
import com.torrclient.rs.data.repository.TorrentLocalStore
import com.torrclient.rs.data.repository.TorrentRepository
import com.torrclient.rs.ui.state.PreloadViewModel
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingLinkHandlerTest {

    @Test
    fun `parseIncomingTorrentData extracts Lampa extras and decodes magnet dn fallback`() {
        val withExtras = parseIncomingTorrentData(
            action = Intent.ACTION_VIEW,
            uriString = "magnet:?xt=urn:btih:0123456789abcdef&dn=Fallback%20Name",
            extrasTitle = "Dune: Part Two",
            extrasPoster = "https://image.tmdb.org/t/p/w500/dune.jpg",
            extrasCategory = "movie",
            extrasData = "{\"lampa\":true}",
            extrasFileIndex = 2,
        )
        assertNotNull(withExtras)
        assertEquals("magnet", withExtras!!.scheme)
        assertEquals("Dune: Part Two", withExtras.title)
        assertEquals("https://image.tmdb.org/t/p/w500/dune.jpg", withExtras.poster)
        assertEquals("movie", withExtras.category)
        assertEquals("{\"lampa\":true}", withExtras.data)
        assertEquals(2, withExtras.fileIndex)

        val magnetFallback = parseIncomingTorrentData(
            action = Intent.ACTION_VIEW,
            uriString = "magnet:?xt=urn:btih:abcdef&dn=Severance+S01+1080p&tr=udp%3A%2F%2Ftracker.opentrackr.org",
            extrasTitle = "   ",
        )
        assertNotNull(magnetFallback)
        assertEquals("Severance S01 1080p", magnetFallback!!.title)
    }

    @Test
    fun `parseIncomingTorrentData accepts supported schemes and rejects invalid actions or schemes`() {
        for (scheme in listOf("magnet", "content", "file", "http", "https")) {
            val uri = if (scheme == "magnet") "magnet:?xt=urn:btih:123" else "$scheme://example.com/test.torrent"
            val req = parseIncomingTorrentData(Intent.ACTION_VIEW, uri)
            assertNotNull("Expected scheme $scheme to be accepted", req)
            assertEquals(scheme, req!!.scheme)
        }

        assertNull(parseIncomingTorrentData(Intent.ACTION_SEND, "magnet:?xt=urn:btih:123"))
        assertNull(parseIncomingTorrentData(Intent.ACTION_VIEW, null))
        assertNull(parseIncomingTorrentData(Intent.ACTION_VIEW, "   "))
        assertNull(parseIncomingTorrentData(Intent.ACTION_VIEW, "ftp://example.com/file.torrent"))
        assertNull(parseIncomingTorrentData(Intent.ACTION_VIEW, "torrclient://home"))
    }

    @Test
    fun `submitRequest persists to local store only when saveToDb is true`() = runBlocking {
        val recordedBodies = mutableListOf<String>()
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                recordedBodies += request.body.readUtf8()
                return MockResponse().setResponseCode(200).setBody(
                    """{"hash":"h99","title":"Test","name":"Test","stat":3}""",
                )
            }
        }
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val profileProvider = object : ActiveProfileProvider {
                override fun currentActive() = ResolvedServerProfile(
                    profile = ServerProfile(id = "remote", name = "NAS", url = baseUrl, isLocal = false),
                    plainPassword = "",
                )
            }
            val authGuard = AuthGuardState()
            val okHttp = TorrServerApiClient.buildDefaultClient(
                DynamicHostInterceptor(profileProvider, authGuard),
                TlsTrustManager(profileProvider),
            )
            val api = TorrServerApiClient(okHttp)
            val store = RecordingLocalStore()
            val repo = TorrentRepository(api, store)
            val controller = object : LocalServerController {
                override val companionInfo: StateFlow<CompanionServerInfo> = MutableStateFlow(CompanionServerInfo())
                override val isServerReachable: StateFlow<Boolean> = MutableStateFlow(true)
                override fun refreshCompanionInfo() = companionInfo.value
                override suspend fun ensureRunningAndReady(baseUrl: String) = true
                override fun startLocalServer(bindAddr: String) = Unit
                override suspend fun stopLocalServer(): Boolean = true
                override suspend fun configureAutoStart(enabled: Boolean, localBindAddr: String?): Boolean = true
            }
            val handler = IncomingLinkHandler(
                context = ContextWrapper(null),
                profileProvider = profileProvider,
                localServerController = controller,
                repository = repo,
            )

            val req = IncomingTorrentRequest(
                uriString = "magnet:?xt=urn:btih:h99",
                scheme = "magnet",
                title = "Test",
            )

            val playOnlyRes = handler.submitRequest(req, saveToDb = false)
            assertTrue(playOnlyRes is IncomingLinkResult.Added)
            assertTrue(store.upserted.isEmpty())
            assertTrue(recordedBodies.last().contains("\"save_to_db\":false"))

            val saveRes = handler.submitRequest(req, saveToDb = true)
            assertTrue(saveRes is IncomingLinkResult.Added)
            assertEquals(1, store.upserted.size)
            assertEquals("h99", store.upserted.first().hash)
            assertTrue(recordedBodies.last().contains("\"save_to_db\":true"))
        } finally {
            server.shutdown()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `Lampa PlayOnly vs AddAndPlay on prefixed URL uses single prefix skips srt and keeps DB and WatchNext clean on PlayOnly`() = runBlocking {
        val mainDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(mainDispatcher)
        val recordedPaths = mutableListOf<String>()
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                recordedPaths += path
                val torrentJson = """
                    {
                      "hash":"h_lampa",
                      "title":"Lampa Film",
                      "name":"Lampa.Film.mkv",
                      "stat":3,
                      "preload_size":100,
                      "preloaded_bytes":100,
                      "loaded_size":100,
                      "file_stats":[
                        {"id":1,"path":"Lampa.Film.srt","length":1024},
                        {"id":2,"path":"Lampa.Film.mkv","length":2147483648}
                      ]
                    }
                """.trimIndent()
                return when {
                    path == "/torr/torrents" -> MockResponse().setResponseCode(200).setBody(torrentJson)
                    path.startsWith("/torr/stream") -> MockResponse().setResponseCode(200).setBody("")
                    else -> MockResponse().setResponseCode(404).setBody("unexpected path: $path")
                }
            }
        }
        server.start()
        var preloadVm: PreloadViewModel? = null
        try {
            val prefixedBaseUrl = server.url("/torr").toString().trimEnd('/')
            val profileProvider = object : ActiveProfileProvider {
                override fun currentActive() = ResolvedServerProfile(
                    profile = ServerProfile(id = "prefixed", name = "Prefixed NAS", url = prefixedBaseUrl, isLocal = false),
                    plainPassword = "",
                )
            }
            val authGuard = AuthGuardState()
            val okHttp = TorrServerApiClient.buildDefaultClient(
                DynamicHostInterceptor(profileProvider, authGuard),
                TlsTrustManager(profileProvider),
            )
            val api = TorrServerApiClient(okHttp)
            val store = RecordingLocalStore()
            val repo = TorrentRepository(api, store)
            val controller = object : LocalServerController {
                override val companionInfo: StateFlow<CompanionServerInfo> = MutableStateFlow(CompanionServerInfo())
                override val isServerReachable: StateFlow<Boolean> = MutableStateFlow(true)
                override fun refreshCompanionInfo() = companionInfo.value
                override suspend fun ensureRunningAndReady(baseUrl: String) = true
                override fun startLocalServer(bindAddr: String) = Unit
                override suspend fun stopLocalServer(): Boolean = true
                override suspend fun configureAutoStart(enabled: Boolean, localBindAddr: String?): Boolean = true
            }
            val watchNextCalls = AtomicInteger(0)
            var lastWatchNextFileId = -1
            val launchedUrls = mutableListOf<String>()
            val stubContext = ContextWrapper(null)
            val launcher = ExternalPlayerLauncher(
                context = stubContext,
                profileProvider = profileProvider,
                repository = repo,
                localServerController = controller,
                onPlaybackStarted = { _, fileId ->
                    watchNextCalls.incrementAndGet()
                    lastWatchNextFileId = fileId
                },
                customLaunchUrl = { url, _, _, _, _, _ ->
                    launchedUrls += url
                    PlayerLaunchResult.Launched(url)
                },
            )
            val prefsDataStore = InMemoryPrefsDataStore()
            val prefsRepo = AppPreferencesRepository(prefsDataStore)

            val handler = IncomingLinkHandler(
                context = stubContext,
                profileProvider = profileProvider,
                localServerController = controller,
                repository = repo,
            )
            val req = IncomingTorrentRequest(
                uriString = "magnet:?xt=urn:btih:h_lampa",
                scheme = "magnet",
                title = "Lampa Film",
            )

            // 1. "Играть" (Play only, saveToDb = false): single /torr/stream prefix, picks .mkv (id=2),
            // zero Room upserts, and zero WatchNext calls.
            val playOnlyAdded = handler.submitRequest(req, saveToDb = false) as IncomingLinkResult.Added
            val files = playOnlyAdded.torrents.first().fileStats
            val chosenPlayable = files.firstOrNull { KodiPlaybackSelector.isPlayableMedia(it.path) } ?: files.first()
            assertEquals(2, chosenPlayable.id)

            val playOnlyDone = CompletableDeferred<Unit>()
            preloadVm = PreloadViewModel(
                api = api,
                okHttpClient = okHttp,
                profileProvider = profileProvider,
                authGuardState = authGuard,
                localServerController = controller,
                playerLauncher = launcher,
                preferencesRepository = prefsRepo,
            )
            preloadVm.startPreload(
                hash = "h_lampa",
                fileId = chosenPlayable.id,
                filePath = chosenPlayable.path,
                title = "Lampa Film",
                posterUrl = "",
                fileStats = files,
                torrentName = "Lampa Film",
                persistToCache = false,
                onFinished = { playOnlyDone.complete(Unit) },
            )
            withTimeout(5_000L) { playOnlyDone.await() }

            assertTrue(store.upserted.isEmpty())
            assertEquals(0, watchNextCalls.get())
            assertTrue(recordedPaths.any { it.startsWith("/torr/stream?") })
            assertTrue(recordedPaths.none { it.contains("/torr/torr/") })
            val launchUrl = launchedUrls.last()
            assertTrue("Expected stream URL with single /torr prefix, was: $launchUrl", launchUrl.startsWith("$prefixedBaseUrl/stream/"))
            assertTrue(launchUrl.contains("index=2"))

            // 2. "Добавить и играть" (saveToDb = true): persists to store and triggers WatchNext for media id=2.
            val addAndPlayDone = CompletableDeferred<Unit>()
            handler.submitRequest(req, saveToDb = true)
            preloadVm.startPreload(
                hash = "h_lampa",
                fileId = chosenPlayable.id,
                filePath = chosenPlayable.path,
                title = "Lampa Film",
                posterUrl = "",
                fileStats = files,
                torrentName = "Lampa Film",
                persistToCache = true,
                onFinished = { addAndPlayDone.complete(Unit) },
            )
            withTimeout(5_000L) { addAndPlayDone.await() }

            assertEquals(1, store.upserted.size)
            assertEquals("h_lampa", store.upserted.first().hash)
            assertEquals(1, watchNextCalls.get())
            assertEquals(2, lastWatchNextFileId)
        } finally {
            preloadVm?.replaceOrReset()
            Dispatchers.resetMain()
            mainDispatcher.close()
            server.shutdown()
        }
    }

    private class InMemoryPrefsDataStore : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock { transform(state.value).also { state.value = it } }
    }

    private class RecordingLocalStore : TorrentLocalStore {
        val upserted = mutableListOf<TorrentEntity>()
        override fun observeTorrents(): Flow<List<TorrentEntity>> = emptyFlow()
        override fun observeViewed(): Flow<List<ViewedEntity>> = emptyFlow()
        override fun observeViewedByHash(hash: String): Flow<List<ViewedEntity>> = emptyFlow()
        override suspend fun getTorrent(hash: String): TorrentEntity? = upserted.lastOrNull { it.hash == hash }
        override suspend fun replaceAllTorrents(items: List<TorrentEntity>) = Unit
        override suspend fun upsertTorrent(item: TorrentEntity) { upserted += item }
        override suspend fun upsertTorrents(items: List<TorrentEntity>) { upserted += items }
        override suspend fun updateLocalPosterPath(hash: String, localPath: String) = Unit
        override suspend fun deleteTorrent(hash: String) = Unit
        override suspend fun clearAllTorrents() = Unit
        override suspend fun replaceAllViewed(items: List<ViewedEntity>) = Unit
        override suspend fun upsertViewed(item: ViewedEntity) = Unit
        override suspend fun deleteViewed(hash: String, fileIndex: Int) = Unit
        override suspend fun clearAllViewed() = Unit
    }
}
