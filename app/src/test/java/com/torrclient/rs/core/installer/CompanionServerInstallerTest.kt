package com.torrclient.rs.core.installer

import android.content.ContextWrapper
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import com.torrclient.rs.core.network.AuthGuardState
import com.torrclient.rs.core.network.DynamicHostInterceptor
import com.torrclient.rs.core.network.TlsTrustManager
import com.torrclient.rs.core.network.TorrServerApiClient
import com.torrclient.rs.core.player.CompanionServerInfo
import com.torrclient.rs.core.player.LocalServerController
import com.torrclient.rs.core.profiles.ProfileRepository
import com.torrclient.rs.core.profiles.SecretCipher
import com.torrclient.rs.core.settings.AppPreferencesRepository
import com.torrclient.rs.ui.state.ServerAdminViewModel
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class CompanionServerInstallerTest {

    private var mainDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()

    @Before
    fun setupMain() {
        mainDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(mainDispatcher)
    }

    @After
    fun tearDownMain() {
        Dispatchers.resetMain()
        mainDispatcher.close()
    }

    @Test
    fun `CompanionAssetSelector prioritizes supportedAbis falls back to universal and resolves relative URLs`() {
        val manifest = ServerManifestDto(
            version = "0.1.0",
            versionCode = 1L,
            apks = mapOf(
                "arm64-v8a" to ServerApkAssetDto("server-arm64.apk", "aaaa", 100L),
                "armeabi-v7a" to ServerApkAssetDto("server-arm32.apk", "bbbb", 90L),
                "universal" to ServerApkAssetDto("https://cdn.example.com/universal.apk", "cccc", 120L),
            ),
        )
        val manifestUrl = "http://192.0.2.50:8080/dist/server-manifest.json"

        val arm32 = CompanionAssetSelector.select(listOf("armeabi-v7a"), manifestUrl, manifest)
        assertNotNull(arm32)
        assertEquals("armeabi-v7a", arm32!!.first)
        assertEquals("http://192.0.2.50:8080/dist/server-arm32.apk", arm32.second.url)

        val arm64 = CompanionAssetSelector.select(listOf("arm64-v8a", "armeabi-v7a"), manifestUrl, manifest)
        assertNotNull(arm64)
        assertEquals("arm64-v8a", arm64!!.first)
        assertEquals("http://192.0.2.50:8080/dist/server-arm64.apk", arm64.second.url)

        val fallback = CompanionAssetSelector.select(listOf("x86"), manifestUrl, manifest)
        assertNotNull(fallback)
        assertEquals("universal", fallback!!.first)
        assertEquals("https://cdn.example.com/universal.apk", fallback.second.url)
    }

    @Test
    fun `downloadAndVerify succeeds on valid SHA-256 and cleans up on mismatch or blank hash`() = runBlocking {
        val payload = ByteArray(64 * 1024) { (it % 251).toByte() }
        val expectedSha = MessageDigest.getInstance("SHA-256")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }

        val server = MockWebServer()
        server.start()
        val tempDir = File("build/tmp/installer-test").apply { mkdirs() }
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val installer = CompanionServerInstaller(context = ContextWrapper(null))

            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
            val okFile = File(tempDir, "valid.apk")
            val progressReports = mutableListOf<Pair<Float, Long>>()
            val resultFile = installer.downloadAndVerify(
                asset = ServerApkAssetDto(
                    url = "$baseUrl/companion.apk",
                    sha256 = expectedSha.uppercase(),
                    size = payload.size.toLong(),
                ),
                destFile = okFile,
            ) { progress, read, _ ->
                progressReports.add(progress to read)
            }
            assertTrue(resultFile.isFile)
            assertEquals(payload.size.toLong(), resultFile.length())
            assertTrue(progressReports.isNotEmpty())
            assertEquals(1.0f, progressReports.last().first, 0.0001f)
            assertEquals(payload.size.toLong(), progressReports.last().second)

            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))
            val mismatchFile = File(tempDir, "mismatch.apk")
            try {
                installer.downloadAndVerify(
                    asset = ServerApkAssetDto(
                        url = "$baseUrl/companion.apk",
                        sha256 = "0".repeat(64),
                        size = payload.size.toLong(),
                    ),
                    destFile = mismatchFile,
                )
                fail("Expected IOException on SHA-256 mismatch")
            } catch (_: IOException) {
                assertFalse(mismatchFile.exists())
            }

            val blankFile = File(tempDir, "blank.apk")
            try {
                installer.downloadAndVerify(
                    asset = ServerApkAssetDto(
                        url = "$baseUrl/companion.apk",
                        sha256 = "   ",
                        size = payload.size.toLong(),
                    ),
                    destFile = blankFile,
                )
                fail("Expected IOException on blank SHA-256")
            } catch (_: IOException) {
                assertFalse(blankFile.exists())
            }
        } finally {
            tempDir.deleteRecursively()
            server.shutdown()
        }
    }

    @Test
    fun `startInstall rejects APK when signer verification fails deletes temp file and emits Failed`() = runBlocking {
        val payload = ByteArray(1024) { (it % 127).toByte() }
        val sha256 = MessageDigest.getInstance("SHA-256")
            .digest(payload)
            .joinToString("") { "%02x".format(it) }

        val server = MockWebServer()
        server.start()
        val tempDir = File("build/tmp/installer-sig-test-${System.nanoTime()}").apply { mkdirs() }
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val manifestJson = """
                {
                  "version": "0.1.0",
                  "version_code": 1,
                  "apks": {
                    "universal": {
                      "url": "$baseUrl/companion.apk",
                      "sha256": "$sha256",
                      "size": ${payload.size}
                    }
                  }
                }
            """.trimIndent()
            server.enqueue(MockResponse().setResponseCode(200).setBody(manifestJson))
            server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(payload)))

            val testContext = object : ContextWrapper(null) {
                override fun getCacheDir(): File = tempDir
            }
            val installer = CompanionServerInstaller(
                context = testContext,
                verifyApkSignature = { false },
            )

            installer.startInstall("$baseUrl/server-manifest.json")

            val apkFile = CompanionServerInstaller.cachedApkFile(testContext)
            assertFalse(apkFile.exists())
            val state = CompanionInstallBus.state.value
            assertTrue(state is CompanionInstallState.Failed)
            assertEquals("Подпись APK не совпадает с клиентом", (state as CompanionInstallState.Failed).message)
        } finally {
            CompanionInstallBus.emit(CompanionInstallState.Idle)
            tempDir.deleteRecursively()
            server.shutdown()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `reconcileInstallPermissionOnResume and ServerAdminViewModel handle resume transition and duplicate clicks`() = runBlocking {
        val fallback = "https://example.com/server.apk"
        // Denial preserves NeedsInstallPermission.
        val deniedState = CompanionInstallState.NeedsInstallPermission(fallback)
        assertEquals(deniedState, reconcileInstallPermissionOnResume(deniedState, canRequestPackageInstalls = false))

        // Grant clears NeedsInstallPermission -> Idle.
        assertEquals(CompanionInstallState.Idle, reconcileInstallPermissionOnResume(deniedState, canRequestPackageInstalls = true))

        // Unrelated states remain untouched regardless of permission flag.
        val activeDl = CompanionInstallState.Downloading(0.4f, 40L, 100L)
        assertEquals(activeDl, reconcileInstallPermissionOnResume(activeDl, canRequestPackageInstalls = true))
        assertEquals(CompanionInstallState.Installed, reconcileInstallPermissionOnResume(CompanionInstallState.Installed, canRequestPackageInstalls = true))

        // ServerAdminViewModel: NeedsInstallPermission -> onResumeCheckInstallPermission(true) -> click starts once,
        // and duplicate click during Downloading is ignored.
        val repoScope = CoroutineScope(SupervisorJob() + mainDispatcher)
        val viewModelStore = ViewModelStore()
        val manifestFetches = AtomicInteger(0)
        val manifestFetched = CompletableDeferred<Unit>()
        val server = MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse {
                manifestFetches.incrementAndGet()
                manifestFetched.complete(Unit)
                return MockResponse().setResponseCode(500)
            }
        }
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val dataStore = InMemoryPrefsStore()
            val prefsRepo = AppPreferencesRepository(dataStore)
            prefsRepo.setServerManifestUrl("$baseUrl/server-manifest.json")
            val cipher = object : SecretCipher {
                override fun encrypt(plainText: String) = plainText
                override fun decrypt(cipherText: String) = cipherText
            }
            val profileRepo = ProfileRepository(InMemoryPrefsStore(), cipher, repoScope)
            val authGuard = AuthGuardState()
            val client = TorrServerApiClient.buildDefaultClient(
                DynamicHostInterceptor(profileRepo, authGuard),
                TlsTrustManager(profileRepo),
            )
            val controller = object : LocalServerController {
                override val companionInfo: StateFlow<CompanionServerInfo> = MutableStateFlow(CompanionServerInfo())
                override val isServerReachable: StateFlow<Boolean> = MutableStateFlow(false)
                override fun refreshCompanionInfo() = companionInfo.value
                override suspend fun ensureRunningAndReady(baseUrl: String) = false
                override fun startLocalServer(bindAddr: String) = Unit
                override suspend fun stopLocalServer() = true
                override suspend fun configureAutoStart(enabled: Boolean, localBindAddr: String?) = true
            }
            val vm = ViewModelProvider(
                viewModelStore,
                object : ViewModelProvider.Factory {
                    @Suppress("UNCHECKED_CAST")
                    override fun <T : ViewModel> create(modelClass: Class<T>): T = ServerAdminViewModel(
                        api = TorrServerApiClient(client),
                        profileRepository = profileRepo,
                        authGuardState = authGuard,
                        localServerController = controller,
                        companionInstaller = CompanionServerInstaller(ContextWrapper(null)),
                        preferencesRepository = prefsRepo,
                    ) as T
                },
            )[ServerAdminViewModel::class.java]

            CompanionInstallBus.emit(CompanionInstallState.NeedsInstallPermission(fallback))
            vm.onResumeCheckInstallPermission(canInstall = false)
            assertEquals(CompanionInstallState.NeedsInstallPermission(fallback), CompanionInstallBus.state.value)

            vm.onResumeCheckInstallPermission(canInstall = true)
            assertEquals(CompanionInstallState.Idle, CompanionInstallBus.state.value)

            // Duplicate click while Downloading is ignored (zero new manifest fetches).
            CompanionInstallBus.emit(activeDl)
            vm.installOrUpdateCompanion()
            assertEquals(0, manifestFetches.get())
            assertEquals(activeDl, CompanionInstallBus.state.value)

            // Once Idle, installOrUpdateCompanion proceeds once.
            CompanionInstallBus.emit(CompanionInstallState.Idle)
            vm.installOrUpdateCompanion()
            withTimeout(5_000L) { manifestFetched.await() }
            assertEquals(1, manifestFetches.get())
        } finally {
            viewModelStore.clear()
            repoScope.cancel()
            CompanionInstallBus.emit(CompanionInstallState.Idle)
            server.shutdown()
        }
    }

    private class InMemoryPrefsStore : DataStore<Preferences> {
        private val mutex = Mutex()
        private val state = MutableStateFlow(emptyPreferences())
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences =
            mutex.withLock { transform(state.value).also { state.value = it } }
    }
}
