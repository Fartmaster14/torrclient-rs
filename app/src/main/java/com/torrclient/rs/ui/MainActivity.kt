package com.torrclient.rs.ui

import android.app.UiModeManager
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import coil3.SingletonImageLoader
import com.torrclient.rs.App
import com.torrclient.rs.core.intent.IncomingLinkResult
import com.torrclient.rs.core.settings.UiModeOverride
import com.torrclient.rs.di.AppContainer
import com.torrclient.rs.tvhome.TvChannelSyncWorker
import com.torrclient.rs.ui.mobile.MobileShellScreen
import com.torrclient.rs.ui.state.HomeViewModel
import com.torrclient.rs.ui.state.PreloadViewModel
import com.torrclient.rs.ui.state.ServerAdminViewModel
import com.torrclient.rs.ui.state.SettingsViewModel
import com.torrclient.rs.ui.state.TorrentDetailViewModel
import com.torrclient.rs.ui.theme.CinemaTheme
import com.torrclient.rs.ui.tv.TvShellScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val appContainer: AppContainer
        get() = (application as App).appContainer

    private lateinit var homeViewModel: HomeViewModel
    private lateinit var detailViewModel: TorrentDetailViewModel
    private lateinit var preloadViewModel: PreloadViewModel
    private lateinit var serverAdminViewModel: ServerAdminViewModel
    private lateinit var settingsViewModel: SettingsViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        SingletonImageLoader.setSafe { appContainer.imageLoader }

        homeViewModel = viewModelOf { appContainer.createHomeViewModel() }
        detailViewModel = viewModelOf { appContainer.createDetailViewModel() }
        preloadViewModel = viewModelOf { appContainer.createPreloadViewModel() }
        serverAdminViewModel = viewModelOf { appContainer.createServerAdminViewModel() }
        settingsViewModel = viewModelOf { appContainer.createSettingsViewModel() }

        lifecycleScope.launch {
            appContainer.adaptivePoller.bindToLifecycle(this@MainActivity)
        }

        setContent {
            val settingsState by settingsViewModel.uiState.collectAsState()
            val isTv = when (settingsState.uiModeOverride) {
                UiModeOverride.TV -> true
                UiModeOverride.MOBILE -> false
                UiModeOverride.AUTO -> isTelevisionDevice()
            }

            LaunchedEffect(Unit) {
                homeViewModel.refresh()
                if (isTelevisionDevice()) {
                    TvChannelSyncWorker.schedulePeriodic(applicationContext)
                    delay(5_000L)
                    TvChannelSyncWorker.enqueueImmediate(applicationContext)
                }
            }

            CinemaTheme {
                if (isTv) {
                    TvShellScreen(
                        homeViewModel = homeViewModel,
                        detailViewModel = detailViewModel,
                        preloadViewModel = preloadViewModel,
                        serverAdminViewModel = serverAdminViewModel,
                        settingsViewModel = settingsViewModel,
                    )
                } else {
                    MobileShellScreen(
                        homeViewModel = homeViewModel,
                        detailViewModel = detailViewModel,
                        preloadViewModel = preloadViewModel,
                        serverAdminViewModel = serverAdminViewModel,
                        settingsViewModel = settingsViewModel,
                        onPickTorrentUris = { uris -> uploadPickedUris(uris) },
                    )
                }
            }
        }
    }

    private fun uploadPickedUris(uris: List<Uri>) {
        lifecycleScope.launch {
            uris.forEach { uri ->
                val res = appContainer.incomingLinkHandler.handleUri(uri)
                if (res is IncomingLinkResult.Failed) {
                    homeViewModel.reportExternalError(res.message)
                }
            }
        }
    }

    private fun isTelevisionDevice(): Boolean {
        val uiModeManager = getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) {
            return true
        }
        return packageManager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)
    }

    private inline fun <reified T : ViewModel> viewModelOf(crossinline create: () -> T): T {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <VM : ViewModel> create(modelClass: Class<VM>): VM = create() as VM
        }
        return ViewModelProvider(this, factory)[T::class.java]
    }
}
