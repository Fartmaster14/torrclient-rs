package com.torrclient.rs.ui.mobile

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.ui.state.HomeViewModel
import com.torrclient.rs.ui.state.PreloadViewModel
import com.torrclient.rs.ui.state.ServerAdminViewModel
import com.torrclient.rs.ui.state.SettingsViewModel
import com.torrclient.rs.ui.state.TorrentDetailViewModel
import com.torrclient.rs.ui.theme.CinemaColors
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private enum class MobileTab(val label: String, val icon: ImageVector) {
    LIBRARY("Библиотека", Icons.Rounded.VideoLibrary),
    SERVER("Сервер", Icons.Rounded.Dns),
    SETTINGS("Настройки", Icons.Rounded.Settings),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MobileShellScreen(
    homeViewModel: HomeViewModel,
    detailViewModel: TorrentDetailViewModel,
    preloadViewModel: PreloadViewModel,
    serverAdminViewModel: ServerAdminViewModel,
    settingsViewModel: SettingsViewModel,
    onPickTorrentUris: (List<Uri>) -> Unit,
) {
    var selectedTab by remember { mutableStateOf(MobileTab.LIBRARY) }
    var selectedHash by remember { mutableStateOf<String?>(null) }
    var showProfileSheet by remember { mutableStateOf(false) }

    val torrentPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            onPickTorrentUris(uris)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(CinemaColors.BgCanvas)) {
        if (selectedHash != null) {
            val detailState by detailViewModel.uiState.collectAsState()
            MobileTorrentDetailScreen(
                state = detailState,
                onBack = {
                    detailViewModel.clear()
                    selectedHash = null
                },
                onPlayWithPreload = { file ->
                    val torrent = detailState.torrent ?: return@MobileTorrentDetailScreen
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
                onApplyPoster = { detailViewModel.applyPoster(it) },
                onDismissPosters = { detailViewModel.clearPosterCandidates() },
                onMarkWatched = { detailViewModel.markWatched(it) },
                onClearWatched = { detailViewModel.clearWatched(it) },
                onRemoveTorrent = {
                    detailViewModel.removeTorrent {
                        detailViewModel.clear()
                        selectedHash = null
                    }
                },
                onRetry = { selectedHash?.let { detailViewModel.load(it) } },
            )
        } else {
            Scaffold(
                containerColor = CinemaColors.BgCanvas,
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = CinemaColors.BgCanvas,
                            titleContentColor = CinemaColors.TextPrimary,
                        ),
                        title = {
                            Text("TorrClient", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                        },
                        actions = {
                            MobileProfileStatusChip(
                                homeViewModel = homeViewModel,
                                serverAdminViewModel = serverAdminViewModel,
                                onClick = { showProfileSheet = true },
                            )
                        },
                    )
                },
                bottomBar = {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        HorizontalDivider(thickness = 1.dp, color = CinemaColors.BorderSubtle)
                        NavigationBar(
                            containerColor = CinemaColors.BgSurface,
                            tonalElevation = 0.dp,
                        ) {
                            MobileTab.entries.forEach { tab ->
                                val selected = tab == selectedTab
                                NavigationBarItem(
                                    selected = selected,
                                    onClick = { selectedTab = tab },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    label = { Text(tab.label, fontSize = 11.sp) },
                                    colors = NavigationBarItemDefaults.colors(
                                        selectedIconColor = CinemaColors.AccentPure,
                                        selectedTextColor = CinemaColors.AccentPure,
                                        unselectedIconColor = CinemaColors.TextMuted,
                                        unselectedTextColor = CinemaColors.TextMuted,
                                        indicatorColor = CinemaColors.BgSurfaceRaised,
                                    ),
                                )
                            }
                        }
                    }
                },
            ) { innerPadding ->
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                ) {
                    when (selectedTab) {
                        MobileTab.LIBRARY -> {
                            val homeState by homeViewModel.uiState.collectAsState()
                            MobileLibraryScreen(
                                state = homeState,
                                onRefresh = { homeViewModel.refresh() },
                                onOpenDetail = { card ->
                                    detailViewModel.load(card.hash)
                                    selectedHash = card.hash
                                },
                                onAddMagnet = { homeViewModel.addMagnet(it) },
                                onPickTorrentFile = {
                                    torrentPicker.launch(arrayOf("application/x-bittorrent", "*/*"))
                                },
                                onDropTorrent = { homeViewModel.dropTorrent(it) },
                                onRemoveTorrent = { homeViewModel.removeTorrent(it) },
                                onSearchPosters = { h, t -> homeViewModel.searchPostersFor(h, t) },
                                onApplyPoster = { h, u -> homeViewModel.applyPoster(h, u) },
                                onDismissPosterSearch = { homeViewModel.dismissPosterSearch() },
                                onOpenServerAuth = { selectedTab = MobileTab.SERVER },
                            )
                        }

                        MobileTab.SERVER -> {
                            val adminState by serverAdminViewModel.uiState.collectAsState()
                            MobileServerScreen(
                                state = adminState,
                                onRefresh = { serverAdminViewModel.refreshDiagnostics() },
                                onStartLocal = { serverAdminViewModel.startLocalServer() },
                                onStopLocal = { serverAdminViewModel.stopLocalServer() },
                                onSwitchProfile = { serverAdminViewModel.switchProfile(it) },
                                onSaveProfile = { id, n, u, usr, p -> serverAdminViewModel.saveProfile(id, n, u, usr, p) },
                                onDeleteProfile = { serverAdminViewModel.deleteProfile(it) },
                                onUpdateAuth = { u, p -> serverAdminViewModel.updateActiveCredentials(u, p) },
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
                            )
                        }

                        MobileTab.SETTINGS -> {
                            val settingsState by settingsViewModel.uiState.collectAsState()
                            MobileSettingsScreen(
                                state = settingsState,
                                onSelectPlayer = { settingsViewModel.setPlayer(it) },
                                onSetUsePlayShortcut = { settingsViewModel.setUsePlayShortcutPath(it) },
                                onSetAutoStartOnBoot = { settingsViewModel.setAutoStartOnBoot(it) },
                                onSetUiModeOverride = { settingsViewModel.setUiModeOverride(it) },
                                onSetPosterScale = { settingsViewModel.setPosterScale(it) },
                                onSetKodiPlaylistEnabled = { settingsViewModel.setKodiPlaylistEnabled(it) },
                            )
                        }
                    }
                }
            }
        }

        MobilePreloadSheetHost(preloadViewModel = preloadViewModel)

        if (showProfileSheet) {
            val adminState by serverAdminViewModel.uiState.collectAsState()
            val homeLocalRunning by remember(homeViewModel) {
                homeViewModel.uiState.map { it.localServerRunning }.distinctUntilChanged()
            }.collectAsState(initial = false)
            MobileQuickProfileSheet(
                profiles = adminState.profiles,
                activeProfile = adminState.activeProfile,
                localServerRunning = adminState.localServerRunning || homeLocalRunning,
                onSwitchProfile = { serverAdminViewModel.switchProfile(it) },
                onStartLocal = { serverAdminViewModel.startLocalServer() },
                onStopLocal = { serverAdminViewModel.stopLocalServer() },
                onDismiss = { showProfileSheet = false },
            )
        }
    }
}

@Composable
private fun MobilePreloadSheetHost(preloadViewModel: PreloadViewModel) {
    val preloadState by preloadViewModel.uiState.collectAsState()
    MobilePreloadSheet(
        state = preloadState,
        onLaunchNow = { preloadViewModel.launchNow() },
        onCancel = { preloadViewModel.cancel() },
    )
}

@Composable
private fun MobileProfileStatusChip(
    homeViewModel: HomeViewModel,
    serverAdminViewModel: ServerAdminViewModel,
    onClick: () -> Unit,
) {
    val activeProfileName by remember(homeViewModel) {
        homeViewModel.uiState.map { it.activeProfile.name }.distinctUntilChanged()
    }.collectAsState(initial = ServerProfile.defaultLocal().name)
    val homeOnline by remember(homeViewModel) {
        homeViewModel.uiState.map { it.localServerRunning || it.serverVersion.isNotBlank() }.distinctUntilChanged()
    }.collectAsState(initial = false)
    val adminOnline by remember(serverAdminViewModel) {
        serverAdminViewModel.uiState.map { it.serverEchoVersion.isNotBlank() }.distinctUntilChanged()
    }.collectAsState(initial = false)
    val isOnline = homeOnline || adminOnline

    Row(
        modifier = Modifier
            .padding(end = 12.dp)
            .clip(CircleShape)
            .background(CinemaColors.BgSurface)
            .border(1.dp, CinemaColors.BorderSubtle, CircleShape)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(if (isOnline) CinemaColors.StatusOnline else CinemaColors.StatusError),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = activeProfileName,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            color = CinemaColors.TextPrimary,
        )
    }
}
