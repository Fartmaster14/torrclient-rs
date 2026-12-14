package com.torrclient.rs.ui.state

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.torrclient.rs.core.player.CompanionServerInfo
import com.torrclient.rs.core.player.LocalServerController
import com.torrclient.rs.core.player.PlayerTarget
import com.torrclient.rs.core.profiles.ProfileRepository
import com.torrclient.rs.core.settings.AppPreferencesRepository
import com.torrclient.rs.core.settings.PosterScale
import com.torrclient.rs.core.settings.UiModeOverride
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Immutable
data class SettingsUiState(
    val selectedPlayer: PlayerTarget = PlayerTarget.SYSTEM,
    val uiModeOverride: UiModeOverride = UiModeOverride.AUTO,
    val posterScale: PosterScale = PosterScale.MEDIUM,
    val autoStartOnBoot: Boolean = false,
    val usePlayShortcutPath: Boolean = false,
    val kodiPlaylistEnabled: Boolean = true,
    val companionInfo: CompanionServerInfo = CompanionServerInfo(),
)

class SettingsViewModel(
    private val preferencesRepository: AppPreferencesRepository,
    private val localServerController: LocalServerController,
    private val profileRepository: ProfileRepository,
) : ViewModel() {

    init {
        viewModelScope.launch {
            localServerController.companionInfo
                .map { it.installed }
                .distinctUntilChanged()
                .collect { installed ->
                    if (installed) {
                        syncAutoStartFromCompanion()
                    }
                }
        }
        refreshCompanionSettings()
    }

    val uiState: StateFlow<SettingsUiState> = combine(
        preferencesRepository.preferences,
        localServerController.companionInfo,
    ) { prefs, companion ->
        SettingsUiState(
            selectedPlayer = prefs.selectedPlayer,
            uiModeOverride = prefs.uiModeOverride,
            posterScale = prefs.posterScale,
            autoStartOnBoot = prefs.autoStartOnBoot,
            usePlayShortcutPath = prefs.usePlayShortcutPath,
            kodiPlaylistEnabled = prefs.kodiPlaylistEnabled,
            companionInfo = companion,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SettingsUiState(companionInfo = localServerController.companionInfo.value),
    )

    fun refreshCompanionSettings() {
        viewModelScope.launch {
            localServerController.refreshCompanionInfo()
            syncAutoStartFromCompanion()
        }
    }

    private suspend fun syncAutoStartFromCompanion() {
        val currentPref = preferencesRepository.preferences.first().autoStartOnBoot
        val remoteAutoStart = localServerController.readCompanionBootAutoStart(fallback = currentPref)
        if (remoteAutoStart != currentPref) {
            preferencesRepository.setAutoStartOnBoot(remoteAutoStart)
        }
    }

    fun setPlayer(target: PlayerTarget) {
        viewModelScope.launch { preferencesRepository.setSelectedPlayer(target) }
    }

    fun setUiModeOverride(mode: UiModeOverride) {
        viewModelScope.launch { preferencesRepository.setUiModeOverride(mode) }
    }

    fun setPosterScale(scale: PosterScale) {
        viewModelScope.launch { preferencesRepository.setPosterScale(scale) }
    }

    fun setAutoStartOnBoot(enabled: Boolean) {
        viewModelScope.launch {
            val localProfile = profileRepository.profiles.first().firstOrNull { it.isLocal }
            val port = localProfile?.url?.toHttpUrlOrNull()?.port ?: 8090
            val acked = localServerController.configureAutoStart(
                enabled = enabled,
                localBindAddr = "0.0.0.0:$port",
            )
            if (acked) {
                preferencesRepository.setAutoStartOnBoot(enabled)
            }
        }
    }

    fun setUsePlayShortcutPath(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setUsePlayShortcutPath(enabled) }
    }

    fun setKodiPlaylistEnabled(enabled: Boolean) {
        viewModelScope.launch { preferencesRepository.setKodiPlaylistEnabled(enabled) }
    }
}
