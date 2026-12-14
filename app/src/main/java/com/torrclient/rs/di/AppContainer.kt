package com.torrclient.rs.di

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import coil3.ImageLoader
import com.torrclient.rs.core.images.CoilImageLoaderFactory
import com.torrclient.rs.core.installer.CompanionServerInstaller
import com.torrclient.rs.core.intent.IncomingLinkHandler
import com.torrclient.rs.core.network.AuthGuardState
import com.torrclient.rs.core.network.DynamicHostInterceptor
import com.torrclient.rs.core.network.ServerReadinessProbe
import com.torrclient.rs.core.network.TlsTrustManager
import com.torrclient.rs.core.network.TorrServerApiClient
import com.torrclient.rs.core.player.CompanionServerController
import com.torrclient.rs.core.player.ExternalPlayerLauncher
import com.torrclient.rs.core.profiles.ProfileRepository
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.core.settings.AppPreferencesRepository
import com.torrclient.rs.data.db.AppDatabase
import com.torrclient.rs.data.polling.AdaptivePoller
import com.torrclient.rs.data.repository.RoomTorrentLocalStore
import com.torrclient.rs.data.repository.TorrentRepository
import com.torrclient.rs.tvhome.PosterCacheManager
import com.torrclient.rs.tvhome.TvChannelSyncManager
import com.torrclient.rs.ui.state.HomeViewModel
import com.torrclient.rs.ui.state.PreloadViewModel
import com.torrclient.rs.ui.state.ServerAdminViewModel
import com.torrclient.rs.ui.state.SettingsViewModel
import com.torrclient.rs.ui.state.TorrentDetailViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

sealed interface ServerReachability {
    data object Offline : ServerReachability
    data object Stopping : ServerReachability
    data class Online(val version: String) : ServerReachability
}

data class ScopedReachability(
    val profileId: String,
    val state: ServerReachability,
)

/**
 * Manual dependency container for the thin client UI process.
 */
class AppContainer(
    private val appContext: Context,
) {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val scopedReachability = MutableStateFlow(
        ScopedReachability(ServerProfile.LOCAL_ID, ServerReachability.Offline),
    )

    private val isTvDevice: Boolean by lazy {
        val uiMode = appContext.getSystemService(UiModeManager::class.java)
        uiMode?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION ||
            appContext.packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    val database: AppDatabase by lazy {
        AppDatabase.getInstance(appContext)
    }

    val profileRepository: ProfileRepository by lazy {
        ProfileRepository(appContext)
    }

    val preferencesRepository: AppPreferencesRepository by lazy {
        AppPreferencesRepository(appContext)
    }

    val authGuardState: AuthGuardState by lazy {
        AuthGuardState()
    }

    val tlsTrustManager: TlsTrustManager by lazy {
        TlsTrustManager(profileRepository)
    }

    val dynamicHostInterceptor: DynamicHostInterceptor by lazy {
        DynamicHostInterceptor(profileRepository, authGuardState)
    }

    val okHttpClient: OkHttpClient by lazy {
        TorrServerApiClient.buildDefaultClient(dynamicHostInterceptor, tlsTrustManager)
    }

    val apiClient: TorrServerApiClient by lazy {
        TorrServerApiClient(okHttpClient)
    }

    val torrentRepository: TorrentRepository by lazy {
        TorrentRepository(
            api = apiClient,
            store = RoomTorrentLocalStore(database.torrentDao(), database.viewedDao()),
            activeSnapshots = profileRepository.activeProfileSnapshot,
        )
    }

    val adaptivePoller: AdaptivePoller by lazy {
        AdaptivePoller(
            repository = torrentRepository,
            authGuardState = authGuardState,
            profileSnapshots = profileRepository.activeProfileSnapshot,
        )
    }

    val serverReadinessProbe: ServerReadinessProbe by lazy {
        ServerReadinessProbe()
    }

    val localServerController: CompanionServerController by lazy {
        CompanionServerController(appContext, serverReadinessProbe)
    }

    init {
        appScope.launch {
            profileRepository.activeProfileSnapshot
                .filter { it.isLoaded }
                .map { it.profile.id }
                .distinctUntilChanged()
                .collect { profileId ->
                    scopedReachability.value = ScopedReachability(profileId, ServerReachability.Offline)
                    torrentRepository.onProfileActivated(profileId)
                }
        }
        appScope.launch {
            localServerController.isServerReachable.collect { reachable ->
                val activeId = profileRepository.activeProfileSnapshot.value.profile.id
                if (activeId == ServerProfile.LOCAL_ID && !reachable) {
                    scopedReachability.update { current ->
                        if (current.profileId == ServerProfile.LOCAL_ID && current.state !is ServerReachability.Stopping) {
                            ScopedReachability(ServerProfile.LOCAL_ID, ServerReachability.Offline)
                        } else {
                            current
                        }
                    }
                }
            }
        }
    }

    val companionServerInstaller: CompanionServerInstaller by lazy {
        CompanionServerInstaller(appContext)
    }

    val posterCacheManager: PosterCacheManager by lazy {
        PosterCacheManager(appContext)
    }

    val tvChannelSyncManager: TvChannelSyncManager by lazy {
        TvChannelSyncManager(
            context = appContext,
            torrentDao = database.torrentDao(),
            posterCacheManager = posterCacheManager,
            activeProfileIdProvider = { profileRepository.activeProfileSnapshot.value.profile.id },
        )
    }

    val playerLauncher: ExternalPlayerLauncher by lazy {
        ExternalPlayerLauncher(
            context = appContext,
            profileProvider = profileRepository,
            repository = torrentRepository,
            localServerController = localServerController,
            onPlaybackStarted = { hash, fileId ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isTvDevice) {
                    appScope.launch {
                        runCatching { tvChannelSyncManager.addOrUpdateWatchNext(hash, fileId) }
                    }
                }
            },
        )
    }

    val incomingLinkHandler: IncomingLinkHandler by lazy {
        IncomingLinkHandler(
            context = appContext,
            profileProvider = profileRepository,
            localServerController = localServerController,
            repository = torrentRepository,
        )
    }

    val imageLoader: ImageLoader by lazy {
        CoilImageLoaderFactory.create(appContext)
    }

    fun createHomeViewModel(): HomeViewModel = HomeViewModel(
        repository = torrentRepository,
        api = apiClient,
        profileRepository = profileRepository,
        authGuardState = authGuardState,
        localServerController = localServerController,
        scopedReachability = scopedReachability,
    )

    fun createDetailViewModel(): TorrentDetailViewModel = TorrentDetailViewModel(
        repository = torrentRepository,
        api = apiClient,
        playerLauncher = playerLauncher,
        preferencesRepository = preferencesRepository,
    )

    fun createPreloadViewModel(): PreloadViewModel = PreloadViewModel(
        api = apiClient,
        okHttpClient = okHttpClient,
        profileProvider = profileRepository,
        authGuardState = authGuardState,
        localServerController = localServerController,
        playerLauncher = playerLauncher,
        preferencesRepository = preferencesRepository,
    )

    fun createServerAdminViewModel(): ServerAdminViewModel = ServerAdminViewModel(
        api = apiClient,
        profileRepository = profileRepository,
        authGuardState = authGuardState,
        localServerController = localServerController,
        companionInstaller = companionServerInstaller,
        preferencesRepository = preferencesRepository,
        scopedReachability = scopedReachability,
    )

    fun createSettingsViewModel(): SettingsViewModel = SettingsViewModel(
        preferencesRepository = preferencesRepository,
        localServerController = localServerController,
        profileRepository = profileRepository,
    )
}
