package com.torrclient.rs.ui.state

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.torrclient.rs.core.network.AuthBlockStatus
import com.torrclient.rs.core.network.AuthGuardState
import com.torrclient.rs.core.network.StaleProfileRequestException
import com.torrclient.rs.core.network.TorrServerApiClient
import com.torrclient.rs.core.network.UploadTorrentFile
import com.torrclient.rs.core.network.dto.PosterSearchItemDto
import com.torrclient.rs.core.network.searchPosters
import com.torrclient.rs.core.player.LocalServerController
import com.torrclient.rs.core.profiles.ProfileRepository
import com.torrclient.rs.core.profiles.ServerProfile
import com.torrclient.rs.data.repository.TorrentRepository
import com.torrclient.rs.di.ScopedReachability
import com.torrclient.rs.di.ServerReachability
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@Immutable
data class HomeUiState(
    val torrents: List<TorrentCardUi> = emptyList(),
    val activeProfile: ServerProfile = ServerProfile.defaultLocal(),
    val authBlock: AuthBlockStatus = AuthBlockStatus.None,
    val isRefreshing: Boolean = false,
    val localServerRunning: Boolean = false,
    val serverVersion: String = "",
    val errorMessage: String? = null,
    val posterSearchTargetHash: String? = null,
    val posterSearchQuery: String = "",
    val posterSearchResults: List<PosterSearchItemDto> = emptyList(),
    val isSearchingPosters: Boolean = false,
)

private data class HomeTransientState(
    val isRefreshing: Boolean = false,
    val localServerRunning: Boolean = false,
    val serverVersion: String = "",
    val errorMessage: String? = null,
    val posterSearchTargetHash: String? = null,
    val posterSearchQuery: String = "",
    val posterSearchResults: List<PosterSearchItemDto> = emptyList(),
    val isSearchingPosters: Boolean = false,
)

class HomeViewModel(
    private val repository: TorrentRepository,
    private val api: TorrServerApiClient,
    private val profileRepository: ProfileRepository,
    private val authGuardState: AuthGuardState,
    private val localServerController: LocalServerController,
    private val scopedReachability: MutableStateFlow<ScopedReachability>? = null,
) : ViewModel() {

    private val transient = MutableStateFlow(HomeTransientState())

    private val cardsFlow = combine(
        repository.torrents,
        repository.viewed,
    ) { entities, viewedList ->
        val viewedByHash = viewedList.groupBy { it.hash }
        entities.map { entity ->
            entity.toCardUi(viewedByHash[entity.hash].orEmpty())
        }
    }.flowOn(Dispatchers.Default)

    init {
        viewModelScope.launch {
            localServerController.isServerReachable.collect { reachable ->
                if (!reachable && profileRepository.activeProfile.first().isLocal) {
                    transient.update { it.copy(localServerRunning = false, serverVersion = "") }
                }
            }
        }
    }

    val uiState: StateFlow<HomeUiState> = combine(
        combine(
            cardsFlow,
            profileRepository.activeProfile,
            authGuardState.status,
        ) { cards, profile, auth ->
            Triple(cards, profile, auth)
        },
        combine(
            localServerController.isServerReachable,
            scopedReachability ?: flowOf(null),
            transient,
        ) { isReachable, scoped, tr ->
            Triple(isReachable, scoped, tr)
        },
    ) { (cards, profile, auth), (isReachable, scoped, tr) ->
        val matchingScoped = scoped?.takeIf { it.profileId == profile.id }?.state
        val effectiveLocalRunning = when (matchingScoped) {
            is ServerReachability.Online -> true
            is ServerReachability.Offline,
            is ServerReachability.Stopping -> false
            null -> if (profile.isLocal) isReachable else tr.localServerRunning
        }
        val effectiveServerVersion = when (matchingScoped) {
            is ServerReachability.Online -> matchingScoped.version
            is ServerReachability.Offline,
            is ServerReachability.Stopping -> ""
            null -> if (profile.isLocal && !isReachable) "" else tr.serverVersion
        }
        HomeUiState(
            torrents = cards,
            activeProfile = profile,
            authBlock = auth,
            isRefreshing = tr.isRefreshing,
            localServerRunning = effectiveLocalRunning,
            serverVersion = effectiveServerVersion,
            errorMessage = tr.errorMessage,
            posterSearchTargetHash = tr.posterSearchTargetHash,
            posterSearchQuery = tr.posterSearchQuery,
            posterSearchResults = tr.posterSearchResults,
            isSearchingPosters = tr.isSearchingPosters,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    fun refresh() {
        viewModelScope.launch {
            transient.update { it.copy(isRefreshing = true, errorMessage = null) }
            try {
                val active = profileRepository.awaitActive().profile
                if (active.isLocal) {
                    val ready = localServerController.ensureRunningAndReady(active.url)
                    transient.update { it.copy(localServerRunning = ready) }
                    if (!ready) {
                        updateReachabilityIfActive(active.id, ServerReachability.Offline)
                    }
                }
                val ver = try {
                    api.echo()
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    ""
                }
                if (ver.isNotEmpty()) {
                    updateReachabilityIfActive(active.id, ServerReachability.Online(ver))
                    transient.update { it.copy(serverVersion = ver, localServerRunning = true) }
                } else {
                    updateReachabilityIfActive(active.id, ServerReachability.Offline)
                }
                repository.refreshAll()
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: StaleProfileRequestException) {
                // Profile switched while refresh was in flight.
            } catch (err: Throwable) {
                transient.update { it.copy(errorMessage = err.message ?: "Ошибка обновления") }
            } finally {
                transient.update { it.copy(isRefreshing = false) }
            }
        }
    }

    fun addMagnet(link: String) {
        val clean = link.trim()
        if (clean.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val active = profileRepository.awaitActive().profile
                if (active.isLocal) {
                    localServerController.ensureRunningAndReady(active.url)
                }
                repository.addMagnet(clean)
            }.onFailure { err ->
                transient.update { it.copy(errorMessage = err.message ?: "Не удалось добавить magnet") }
            }
        }
    }

    fun uploadTorrents(files: List<UploadTorrentFile>) {
        if (files.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                val active = profileRepository.awaitActive().profile
                if (active.isLocal) {
                    localServerController.ensureRunningAndReady(active.url)
                }
                repository.uploadTorrents(files)
            }.onFailure { err ->
                transient.update { it.copy(errorMessage = err.message ?: "Не удалось загрузить .torrent") }
            }
        }
    }

    fun dropTorrent(hash: String) {
        viewModelScope.launch {
            runCatching { repository.dropTorrent(hash) }
                .onFailure { err -> transient.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun removeTorrent(hash: String) {
        viewModelScope.launch {
            runCatching { repository.removeTorrent(hash) }
                .onFailure { err -> transient.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun searchPostersFor(hash: String, initialQuery: String) {
        transient.update {
            it.copy(
                posterSearchTargetHash = hash,
                posterSearchQuery = initialQuery,
                posterSearchResults = emptyList(),
                isSearchingPosters = true,
            )
        }
        viewModelScope.launch {
            runCatching { api.searchPosters(initialQuery) }
                .onSuccess { results ->
                    transient.update { it.copy(posterSearchResults = results, isSearchingPosters = false) }
                }
                .onFailure { err ->
                    transient.update { it.copy(isSearchingPosters = false, errorMessage = err.message) }
                }
        }
    }

    fun applyPoster(hash: String, posterUrl: String) {
        viewModelScope.launch {
            runCatching { repository.updateTorrentMetadata(hash, poster = posterUrl) }
                .onSuccess { dismissPosterSearch() }
                .onFailure { err -> transient.update { it.copy(errorMessage = err.message) } }
        }
    }

    fun dismissPosterSearch() {
        transient.update {
            it.copy(
                posterSearchTargetHash = null,
                posterSearchQuery = "",
                posterSearchResults = emptyList(),
                isSearchingPosters = false,
            )
        }
    }

    fun startLocalServer() {
        viewModelScope.launch {
            val active = profileRepository.awaitActive().profile
            val ready = localServerController.ensureRunningAndReady(active.url)
            transient.update { it.copy(localServerRunning = ready) }
            if (ready) {
                refresh()
            } else {
                updateReachabilityIfActive(active.id, ServerReachability.Offline)
            }
        }
    }

    fun stopLocalServer() {
        viewModelScope.launch {
            updateReachabilityIfActive(ServerProfile.LOCAL_ID, ServerReachability.Stopping)
            val stopped = localServerController.stopLocalServer()
            if (stopped) {
                updateReachabilityIfActive(ServerProfile.LOCAL_ID, ServerReachability.Offline)
                transient.update { it.copy(localServerRunning = false, serverVersion = "") }
            } else {
                updateReachabilityIfActive(ServerProfile.LOCAL_ID, ServerReachability.Offline)
                transient.update { it.copy(errorMessage = "Не удалось остановить локальный сервер") }
            }
        }
    }

    private fun updateReachabilityIfActive(profileId: String, state: ServerReachability) {
        val currentId = profileRepository.activeProfileSnapshot.value.profile.id
        if (currentId == profileId) {
            scopedReachability?.value = ScopedReachability(profileId, state)
        }
    }

    fun reportExternalError(message: String) {
        if (message.isBlank()) return
        transient.update { it.copy(errorMessage = message) }
    }

    fun clearError() {
        transient.update { it.copy(errorMessage = null) }
    }
}
