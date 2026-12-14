package com.torrclient.rs.ui.state

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import com.torrclient.rs.core.network.AuthGuardState
import com.torrclient.rs.core.network.DynamicHostInterceptor
import com.torrclient.rs.core.network.TlsTrustManager
import com.torrclient.rs.core.network.TorrServerApiClient
import com.torrclient.rs.core.player.CompanionServerInfo
import com.torrclient.rs.core.player.ExternalPlayerLauncher
import com.torrclient.rs.core.player.LocalServerController
import com.torrclient.rs.core.profiles.ActiveProfileProvider
import com.torrclient.rs.core.profiles.ResolvedServerProfile
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.core.settings.AppPreferencesRepository
import com.torrclient.rs.data.db.TorrentEntity
import com.torrclient.rs.data.db.ViewedEntity
import com.torrclient.rs.data.db.isEquivalentTorrentEntity
import com.torrclient.rs.data.db.mergeTorrentEntity
import com.torrclient.rs.data.repository.TorrentLocalStore
import com.torrclient.rs.data.repository.TorrentRepository
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TorrentDetailViewModelTest {

    private val mainDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    @Test
    fun `load polls across GETTING_INFO until WORKING populates fileStats`() = runBlocking {
        val getCalls = AtomicInteger(0)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.startsWith("/torrents") == true -> {
                    val call = getCalls.incrementAndGet()
                    if (call < 3) {
                        MockResponse().setResponseCode(200).setBody(
                            """{"hash":"h1","name":"Dune","stat":1,"stat_string":"Torrent getting info","file_stats":[]}""",
                        )
                    } else {
                        MockResponse().setResponseCode(200).setBody(
                            """{"hash":"h1","name":"Dune","stat":3,"stat_string":"Torrent working","torrent_size":1024,"file_stats":[{"id":1,"path":"Dune.mkv","length":1024}]}""",
                        )
                    }
                }
                request.path?.startsWith("/viewed") == true -> MockResponse().setResponseCode(200).setBody("[]")
                else -> MockResponse().setResponseCode(200).setBody("")
            }
        }
        server.start()
        try {
            val vm = createViewModel(server.url("/").toString().trimEnd('/'), pollDelayMs = 10L, maxMetadataPolls = 5)
            val collector = launch { vm.uiState.collect {} }
            try {
                vm.load("h1")
                val finalState = withTimeout(5_000L) {
                    vm.uiState.first { !it.isWaking && it.files.isNotEmpty() }
                }
                assertEquals(1, finalState.files.size)
                assertEquals("Dune", finalState.files.first().displayName)
                assertNull(finalState.errorMessage)
                assertTrue(getCalls.get() >= 3)
            } finally {
                collector.cancel()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `load surfaces timeout error when metadata stays empty and recovers on retry`() = runBlocking {
        val getCalls = AtomicInteger(0)
        val server = MockWebServer()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when {
                request.path?.startsWith("/torrents") == true -> {
                    val call = getCalls.incrementAndGet()
                    if (call <= 4) {
                        MockResponse().setResponseCode(200).setBody(
                            """{"hash":"h2","name":"Slow","stat":1,"stat_string":"Torrent getting info","file_stats":[]}""",
                        )
                    } else {
                        MockResponse().setResponseCode(200).setBody(
                            """{"hash":"h2","name":"Slow","stat":3,"stat_string":"Torrent working","file_stats":[{"id":1,"path":"Slow.mkv","length":2048}]}""",
                        )
                    }
                }
                request.path?.startsWith("/viewed") == true -> MockResponse().setResponseCode(200).setBody("[]")
                else -> MockResponse().setResponseCode(200).setBody("")
            }
        }
        server.start()
        try {
            val vm = createViewModel(server.url("/").toString().trimEnd('/'), pollDelayMs = 10L, maxMetadataPolls = 3)
            val collector = launch { vm.uiState.collect {} }
            try {
                vm.load("h2")
                val timeoutState = withTimeout(5_000L) {
                    while (vm.uiState.value.isWaking || vm.uiState.value.errorMessage == null) {
                        delay(10L)
                    }
                    vm.uiState.value
                }
                assertFalse(timeoutState.isWaking)
                assertTrue(timeoutState.files.isEmpty())
                assertNotNull(timeoutState.errorMessage)

                // Retry recovers once server starts returning fileStats.
                vm.load("h2")
                val recovered = withTimeout(5_000L) {
                    vm.uiState.first { !it.isWaking && it.files.isNotEmpty() }
                }
                assertEquals(1, recovered.files.size)
                assertNull(recovered.errorMessage)
            } finally {
                collector.cancel()
            }
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `mergeTorrentEntity preserves metadata on sparse wakes skips equivalent writes and clears poster cache on URL change`() {
        val full = TorrentEntity(
            hash = "h10",
            title = "Inception",
            name = "Inception.mkv",
            category = "movie",
            poster = "https://img/1.jpg",
            data = "",
            timestamp = 100L,
            stat = 3,
            statString = "Torrent working",
            torrentSize = 1_000_000L,
            loadedSize = 50_000L,
            preloadSize = 10_000L,
            preloadedBytes = 10_000L,
            downloadSpeed = 0.0,
            uploadSpeed = 0.0,
            totalPeers = 5,
            pendingPeers = 0,
            activePeers = 3,
            connectedSeeders = 2,
            halfOpenPeers = 0,
            fileStatsJson = """[{"id":1,"path":"Inception.mkv","length":1000000}]""",
            localPosterPath = "content://com.torrclient.rs.posters/h10_1.jpg",
            updatedAtMs = 1_000L,
        )

        // Two sparse/empty wakes with the same poster URL preserve fileStatsJson and localPosterPath,
        // and equivalence check detects no write needed (ignoring updatedAtMs).
        val sparseWake1 = full.copy(fileStatsJson = "", localPosterPath = "", updatedAtMs = 2_000L)
        val merged1 = mergeTorrentEntity(full, sparseWake1)
        assertEquals(full.fileStatsJson, merged1.fileStatsJson)
        assertEquals(full.localPosterPath, merged1.localPosterPath)
        assertTrue(isEquivalentTorrentEntity(full, merged1))

        val sparseWake2 = full.copy(fileStatsJson = "   ", localPosterPath = "", updatedAtMs = 3_000L)
        val merged2 = mergeTorrentEntity(merged1, sparseWake2)
        assertEquals(full.fileStatsJson, merged2.fileStatsJson)
        assertEquals(full.localPosterPath, merged2.localPosterPath)
        assertTrue(isEquivalentTorrentEntity(merged1, merged2))

        // Changed poster URL clears stale localPosterPath and marks entity non-equivalent for persistence.
        val posterChanged = sparseWake2.copy(poster = "https://img/2.jpg", updatedAtMs = 4_000L)
        val merged3 = mergeTorrentEntity(merged2, posterChanged)
        assertEquals("", merged3.localPosterPath)
        assertEquals(full.fileStatsJson, merged3.fileStatsJson)
        assertFalse(isEquivalentTorrentEntity(merged2, merged3))
    }

    private fun createViewModel(
        baseUrl: String,
        pollDelayMs: Long,
        maxMetadataPolls: Int,
    ): TorrentDetailViewModel {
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
        val store = InMemoryTorrentLocalStore()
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
        val launcher = ExternalPlayerLauncher(ContextWrapper(null), profileProvider, repo, controller)
        val prefs = AppPreferencesRepository(InMemoryPreferencesDataStore())
        return TorrentDetailViewModel(
            repository = repo,
            api = api,
            playerLauncher = launcher,
            preferencesRepository = prefs,
            pollDelayMs = pollDelayMs,
            maxMetadataPolls = maxMetadataPolls,
        )
    }

    private class InMemoryPreferencesDataStore : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock { transform(state.value).also { state.value = it } }
    }

    private class InMemoryTorrentLocalStore : TorrentLocalStore {
        private val torrentsState = MutableStateFlow<List<TorrentEntity>>(emptyList())
        private val viewedState = MutableStateFlow<List<ViewedEntity>>(emptyList())
        override fun observeTorrents(): Flow<List<TorrentEntity>> = torrentsState
        override fun observeTorrent(hash: String): Flow<TorrentEntity?> =
            torrentsState.map { list -> list.firstOrNull { it.hash == hash } }
        override fun observeViewed(): Flow<List<ViewedEntity>> = viewedState
        override fun observeViewedByHash(hash: String): Flow<List<ViewedEntity>> =
            viewedState.map { list -> list.filter { it.hash == hash } }
        override suspend fun getTorrent(hash: String): TorrentEntity? =
            torrentsState.value.firstOrNull { it.hash == hash }
        override suspend fun replaceAllTorrents(items: List<TorrentEntity>) { torrentsState.value = items }
        override suspend fun upsertTorrent(item: TorrentEntity) {
            torrentsState.value = torrentsState.value.filterNot { it.hash == item.hash } + item
        }
        override suspend fun upsertTorrents(items: List<TorrentEntity>) {
            val incomingHashes = items.mapTo(HashSet()) { it.hash }
            torrentsState.value = torrentsState.value.filterNot { it.hash in incomingHashes } + items
        }
        override suspend fun updateLocalPosterPath(hash: String, localPath: String) = Unit
        override suspend fun deleteTorrent(hash: String) {
            torrentsState.value = torrentsState.value.filterNot { it.hash == hash }
        }
        override suspend fun clearAllTorrents() { torrentsState.value = emptyList() }
        override suspend fun replaceAllViewed(items: List<ViewedEntity>) { viewedState.value = items }
        override suspend fun upsertViewed(item: ViewedEntity) { viewedState.value = viewedState.value + item }
        override suspend fun deleteViewed(hash: String, fileIndex: Int) = Unit
        override suspend fun clearAllViewed() { viewedState.value = emptyList() }
    }
}
