package com.torrclient.rs.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.zIndex
import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.core.settings.PosterScale
import com.torrclient.rs.ui.state.HomeViewModel
import com.torrclient.rs.ui.state.PreloadViewModel
import com.torrclient.rs.ui.state.ServerAdminViewModel
import com.torrclient.rs.ui.state.SettingsViewModel
import com.torrclient.rs.ui.state.TorrentDetailViewModel
import com.torrclient.rs.ui.theme.CinemaColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

@Composable
fun TvShellScreen(
    homeViewModel: HomeViewModel,
    detailViewModel: TorrentDetailViewModel,
    preloadViewModel: PreloadViewModel,
    serverAdminViewModel: ServerAdminViewModel,
    settingsViewModel: SettingsViewModel,
) {
    var selectedTab by remember { mutableStateOf(TvNavTab.LIBRARY) }
    var selectedHash by remember { mutableStateOf<String?>(null) }
    var lastFocusedHash by rememberSaveable { mutableStateOf<String?>(null) }
    var restoreFocusTrigger by remember { mutableIntStateOf(0) }
    val gridState = rememberLazyGridState()
    val posterScale by remember(settingsViewModel) {
        settingsViewModel.uiState
            .map { it.posterScale }
            .distinctUntilChanged()
    }.collectAsState(initial = PosterScale.MEDIUM)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.BgCanvas),
    ) {
        if (selectedHash != null) {
            val detailState by detailViewModel.uiState.collectAsState()
            TvTorrentDetailScreen(
                state = detailState,
                onBack = {
                    detailViewModel.clear()
                    selectedHash = null
                    if (lastFocusedHash != null) {
                        restoreFocusTrigger++
                    }
                },
                onPlayWithPreload = { file ->
                    val torrent = detailState.torrent ?: return@TvTorrentDetailScreen
                    preloadViewModel.startPreload(
                        hash = torrent.hash,
                        fileId = file.id,
                        filePath = file.rawPath,
                        title = "${torrent.displayTitle} — ${file.displayName}",
                        posterUrl = torrent.posterUrl,
                        resumeTimecodeSec = file.timecodeSec,
                        fileStats = detailState.files.map { TorrentFileStat(id = it.id, path = it.rawPath, length = it.sizeBytes) },
                        torrentName = torrent.displayTitle,
                    )
                },
                onLaunchPlaylist = { detailViewModel.launchPlaylist() },
                onDropFromRam = { detailViewModel.dropFromRam() },
                onSearchPosters = { detailViewModel.searchPosters() },
                onApplyPoster = { url -> detailViewModel.applyPoster(url) },
                onDismissPosters = { detailViewModel.clearPosterCandidates() },
                onRemoveTorrent = {
                    detailViewModel.removeTorrent {
                        detailViewModel.clear()
                        selectedHash = null
                        if (lastFocusedHash != null) {
                            restoreFocusTrigger++
                        }
                    }
                },
                onRetry = { selectedHash?.let { detailViewModel.load(it) } },
            )
        } else {
            Column(modifier = Modifier.fillMaxSize()) {
                TvTopPillBarHost(
                    homeViewModel = homeViewModel,
                    selectedTab = selectedTab,
                    onSelectTab = {
                        if (it == TvNavTab.LIBRARY && selectedTab != TvNavTab.LIBRARY && lastFocusedHash != null) {
                            restoreFocusTrigger++
                        }
                        selectedTab = it
                    },
                    onOpenServer = { selectedTab = TvNavTab.SERVER },
                )
                if (selectedTab == TvNavTab.LIBRARY) {
                    TvLibraryHost(
                        homeViewModel = homeViewModel,
                        gridState = gridState,
                        posterScale = posterScale,
                        lastFocusedHash = lastFocusedHash,
                        onFocusedHashChanged = { lastFocusedHash = it },
                        restoreFocusTrigger = restoreFocusTrigger,
                        onOpenDetail = { hash ->
                            lastFocusedHash = hash
                            detailViewModel.load(hash)
                            selectedHash = hash
                        },
                        onOpenServer = { selectedTab = TvNavTab.SERVER },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                    )
                }
            }

            when (selectedTab) {
                TvNavTab.LIBRARY -> Unit

                TvNavTab.SERVER -> {
                    val adminState by serverAdminViewModel.uiState.collectAsState()
                    TvServerScreen(
                        state = adminState,
                        onBack = {
                            selectedTab = TvNavTab.LIBRARY
                            if (lastFocusedHash != null) {
                                restoreFocusTrigger++
                            }
                        },
                        onRefresh = { serverAdminViewModel.refreshDiagnostics() },
                        onStartLocal = { serverAdminViewModel.startLocalServer() },
                        onStopLocal = { serverAdminViewModel.stopLocalServer() },
                        onSwitchProfile = { serverAdminViewModel.switchProfile(it) },
                        onSaveProfile = { id, name, url, user, pass ->
                            serverAdminViewModel.saveProfile(id, name, url, user, pass)
                        },
                        onDeleteProfile = { serverAdminViewModel.deleteProfile(it) },
                        onUpdateAuth = { user, pass -> serverAdminViewModel.updateActiveCredentials(user, pass) },
                        onTrustCertPin = { serverAdminViewModel.trustPendingCertPin() },
                        onDismissCertPin = { serverAdminViewModel.dismissCertPrompt() },
                        onRestartServer = { serverAdminViewModel.restartServer() },
                        onCheckUpdates = { serverAdminViewModel.checkUpdates(true) },
                        onApplyUpdate = { serverAdminViewModel.applyUpdate() },
                        onSpeedTest = { serverAdminViewModel.runSpeedTest(32) },
                        onUpdateBtSetsPatch = { serverAdminViewModel.updateBtSetsPatch(it) },
                        onResetSettingsDefault = { serverAdminViewModel.resetSettingsDefault() },
                        onSetManifestUrl = { serverAdminViewModel.setManifestUrl(it) },
                        onSaveManifestUrlAndCheck = { serverAdminViewModel.saveManifestUrlAndCheck(it) },
                        onInstallCompanion = { serverAdminViewModel.installOrUpdateCompanion() },
                        onResetInstallState = { serverAdminViewModel.resetInstallState() },
                        onRefreshKeepAlive = { serverAdminViewModel.refreshKeepAliveStatus() },
                        onSetRootKeepAlive = { serverAdminViewModel.setRootKeepAlive(it) },
                        onResumeCheckInstallPermission = { canInstall ->
                            serverAdminViewModel.onResumeCheckInstallPermission(canInstall)
                        },
                        modifier = Modifier.zIndex(3f),
                    )
                }

                TvNavTab.SETTINGS -> {
                    val settingsState by settingsViewModel.uiState.collectAsState()
                    TvSettingsScreen(
                        state = settingsState,
                        onBack = {
                            selectedTab = TvNavTab.LIBRARY
                            if (lastFocusedHash != null) {
                                restoreFocusTrigger++
                            }
                        },
                        onSelectPlayer = { settingsViewModel.setPlayer(it) },
                        onSetUsePlayShortcut = { settingsViewModel.setUsePlayShortcutPath(it) },
                        onSetAutoStartOnBoot = { settingsViewModel.setAutoStartOnBoot(it) },
                        onSetUiModeOverride = { settingsViewModel.setUiModeOverride(it) },
                        onSetPosterScale = { settingsViewModel.setPosterScale(it) },
                        onSetKodiPlaylistEnabled = { settingsViewModel.setKodiPlaylistEnabled(it) },
                        modifier = Modifier.zIndex(3f),
                    )
                }
            }
        }

        TvPreloadOverlayHost(
            preloadViewModel = preloadViewModel,
            modifier = Modifier.zIndex(5f),
        )
    }
}

@Composable
private fun TvTopPillBarHost(
    homeViewModel: HomeViewModel,
    selectedTab: TvNavTab,
    onSelectTab: (TvNavTab) -> Unit,
    onOpenServer: () -> Unit,
) {
    val activeProfileName by remember(homeViewModel) {
        homeViewModel.uiState
            .map { it.activeProfile.name }
            .distinctUntilChanged()
    }.collectAsState(initial = ServerProfile.defaultLocal().name)
    val serverOnline by remember(homeViewModel) {
        homeViewModel.uiState
            .map { it.localServerRunning || it.serverVersion.isNotBlank() }
            .distinctUntilChanged()
    }.collectAsState(initial = false)

    TvTopPillBar(
        selectedTab = selectedTab,
        activeProfileName = activeProfileName,
        serverOnline = serverOnline,
        onSelectTab = onSelectTab,
        onOpenServer = onOpenServer,
        canFocus = selectedTab == TvNavTab.LIBRARY,
    )
}

@Composable
private fun TvLibraryHost(
    homeViewModel: HomeViewModel,
    gridState: LazyGridState,
    posterScale: PosterScale,
    lastFocusedHash: String?,
    onFocusedHashChanged: (String) -> Unit,
    restoreFocusTrigger: Int,
    onOpenDetail: (String) -> Unit,
    onOpenServer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val homeState by homeViewModel.uiState.collectAsState()
    TvLibraryScreen(
        state = homeState,
        onOpenDetail = { card -> onOpenDetail(card.hash) },
        onAddMagnet = { link -> homeViewModel.addMagnet(link) },
        onDropTorrent = { hash -> homeViewModel.dropTorrent(hash) },
        onRemoveTorrent = { hash -> homeViewModel.removeTorrent(hash) },
        onSearchPosters = { hash, title -> homeViewModel.searchPostersFor(hash, title) },
        onApplyPoster = { hash, url -> homeViewModel.applyPoster(hash, url) },
        onDismissPosterSearch = { homeViewModel.dismissPosterSearch() },
        onOpenServerAuth = onOpenServer,
        gridState = gridState,
        posterScale = posterScale,
        lastFocusedHash = lastFocusedHash,
        onFocusedHashChanged = onFocusedHashChanged,
        restoreFocusTrigger = restoreFocusTrigger,
        onOpenServer = onOpenServer,
        modifier = modifier,
    )
}

@Composable
private fun TvPreloadOverlayHost(
    preloadViewModel: PreloadViewModel,
    modifier: Modifier = Modifier,
) {
    val preloadState by preloadViewModel.uiState.collectAsState()
    TvPreloadOverlay(
        state = preloadState,
        onLaunchNow = { preloadViewModel.launchNow() },
        onCancel = { preloadViewModel.cancel() },
        modifier = modifier,
    )
}
