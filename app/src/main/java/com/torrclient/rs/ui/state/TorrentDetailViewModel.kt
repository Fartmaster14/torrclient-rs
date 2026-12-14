package com.torrclient.rs.ui.state

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.torrclient.rs.core.network.TorrServerApiClient
import com.torrclient.rs.core.network.dto.PosterSearchItemDto
import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.core.network.dto.TorrentStat
import com.torrclient.rs.core.network.searchPosters
import com.torrclient.rs.core.player.ExternalPlayerLauncher
import com.torrclient.rs.core.player.KodiPlaybackSelector
import com.torrclient.rs.core.player.PlayerLaunchResult
import com.torrclient.rs.core.settings.AppPreferencesRepository
import com.torrclient.rs.data.repository.TorrentRepository
import com.torrclient.rs.ui.common.Formatters
import com.torrclient.rs.ui.common.TorrentTitleCleaner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

@Immutable
data class TorrentDetailUiState(
    val hash: String = "",
    val torrent: TorrentCardUi? = null,
    val files: List<TorrentFileUi> = emptyList(),
    val resumeFileId: Int = 1,
    val resumeTimecodeSec: Double = 0.0,
    val isWaking: Boolean = false,
    val isSearchingPosters: Boolean = false,
    val posterCandidates: List<PosterSearchItemDto> = emptyList(),
    val errorMessage: String? = null,
)

private data class DetailTransient(
    val isWaking: Boolean = false,
    val isSearchingPosters: Boolean = false,
    val posterCandidates: List<PosterSearchItemDto> = emptyList(),
    val errorMessage: String? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
class TorrentDetailViewModel(
    private val repository: TorrentRepository,
    private val api: TorrServerApiClient,
    private val playerLauncher: ExternalPlayerLauncher,
    private val preferencesRepository: AppPreferencesRepository,
    private val pollDelayMs: Long = 1_000L,
    private val maxMetadataPolls: Int = 45,
    private val maxWakeDurationMs: Long = 45_000L,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) : ViewModel() {

    private val activeHash = MutableStateFlow<String?>(null)
    private val transient = MutableStateFlow(DetailTransient())
    private var wakeJob: Job? = null
    private var posterSearchJob: Job? = null

    val uiState: StateFlow<TorrentDetailUiState> = activeHash
        .flatMapLatest { hash ->
            if (hash == null) {
                flowOf(TorrentDetailUiState())
            } else {
                combine(
                    repository.observeTorrent(hash),
                    repository.viewedForTorrent(hash),
                    transient,
                ) { entity, viewedList, tr ->
                    val decodedStats = entity?.fileStats().orEmpty()
                    val card = entity?.toCardUi(viewedList, decodedStats)
                    val viewedByIndex = viewedList.associateBy { it.fileIndex }
                    val files = decodedStats.map { stat ->
                        val v = viewedByIndex[stat.id]
                        TorrentFileUi(
                            id = stat.id,
                            rawPath = stat.path,
                            displayName = TorrentTitleCleaner.cleanFileName(stat.path),
                            sizeBytes = stat.length,
                            sizeFormatted = Formatters.formatBytes(stat.length),
                            isWatched = v != null,
                            timecodeSec = v?.timecode ?: 0.0,
                            timecodeFormatted = v?.timecode?.let { Formatters.formatDuration(it) }.orEmpty(),
                        )
                    }
                    val (resumeId, resumeTc) = computeResumeTarget(files)
                    TorrentDetailUiState(
                        hash = hash,
                        torrent = card,
                        files = files,
                        resumeFileId = resumeId,
                        resumeTimecodeSec = resumeTc,
                        isWaking = tr.isWaking,
                        isSearchingPosters = tr.isSearchingPosters,
                        posterCandidates = tr.posterCandidates,
                        errorMessage = tr.errorMessage,
                    )
                }
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000),
            initialValue = TorrentDetailUiState(),
        )

    fun clear() {
        wakeJob?.cancel()
        wakeJob = null
        posterSearchJob?.cancel()
        posterSearchJob = null
        activeHash.value = null
        transient.value = DetailTransient()
    }

    fun load(hash: String) {
        wakeJob?.cancel()
        posterSearchJob?.cancel()
        activeHash.value = hash
        transient.value = DetailTransient(isWaking = true, errorMessage = null)
        wakeJob = viewModelScope.launch {
            val deadlineMs = nowMs() + maxWakeDurationMs
            try {
                var status = repository.wakeAndGetTorrent(hash)
                try {
                    repository.refreshViewed(hash = hash)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                }
                var attempts = 0
                while (
                    isActive &&
                    activeHash.value == hash &&
                    (status.fileStats.isEmpty() || status.stat in TorrentStat.ADDED..TorrentStat.GETTING_INFO) &&
                    attempts < maxMetadataPolls &&
                    nowMs() < deadlineMs
                ) {
                    delay(pollDelayMs)
                    if (!isActive || activeHash.value != hash) return@launch
                    attempts++
                    status = repository.wakeAndGetTorrent(hash)
                }
                if (activeHash.value != hash) return@launch
                if (status.fileStats.isNotEmpty()) {
                    transient.update { it.copy(isWaking = false, errorMessage = null) }
                } else {
                    transient.update {
                        it.copy(
                            isWaking = false,
                            errorMessage = "Не удалось получить метаданные торрента (нет пиров или таймаут)",
                        )
                    }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                if (activeHash.value == hash) {
                    transient.update {
                        it.copy(
                            isWaking = false,
                            errorMessage = err.message ?: "Не удалось пробудить торрент",
                        )
                    }
                }
            }
        }
    }

    fun playFile(fileId: Int) {
        val state = uiState.value
        val targetHash = state.hash
        if (targetHash.isBlank() || activeHash.value != targetHash) return
        val file = state.files.firstOrNull { it.id == fileId } ?: return
        val torrent = state.torrent ?: return
        val fileStats = state.files.map { TorrentFileStat(id = it.id, path = it.rawPath, length = it.sizeBytes) }
        viewModelScope.launch {
            val prefs = preferencesRepository.preferences.first()
            val result = playerLauncher.wakeAndPlay(
                hash = torrent.hash,
                fileId = file.id,
                filePath = file.rawPath,
                title = "${torrent.displayTitle} — ${file.displayName}",
                posterUrl = torrent.posterUrl,
                target = prefs.selectedPlayer,
                usePlayShortcutPath = prefs.usePlayShortcutPath,
                resumeTimecodeSec = file.timecodeSec,
                kodiPlaylistEnabled = prefs.kodiPlaylistEnabled,
                fileStats = fileStats,
                torrentName = torrent.displayTitle,
            )
            if (result is PlayerLaunchResult.NoPlayerAvailable && activeHash.value == targetHash) {
                transient.update { it.copy(errorMessage = "Не найден внешний видеоплеер") }
            }
        }
    }

    fun launchPlaylist() {
        val hash = activeHash.value ?: return
        if (hash.isBlank()) return
        viewModelScope.launch {
            val prefs = preferencesRepository.preferences.first()
            playerLauncher.launchPlaylist(hash = hash, fromLast = true, target = prefs.selectedPlayer)
        }
    }

    fun markWatched(fileId: Int) {
        val hash = activeHash.value ?: return
        if (hash.isBlank()) return
        viewModelScope.launch {
            runCatching { repository.markViewed(hash, fileId, 0.0) }
                .onFailure { err ->
                    if (activeHash.value == hash) transient.update { it.copy(errorMessage = err.message) }
                }
        }
    }

    fun clearWatched(fileId: Int) {
        val hash = activeHash.value ?: return
        if (hash.isBlank()) return
        viewModelScope.launch {
            runCatching { repository.clearViewed(hash, fileId) }
                .onFailure { err ->
                    if (activeHash.value == hash) transient.update { it.copy(errorMessage = err.message) }
                }
        }
    }

    fun dropFromRam() {
        val hash = activeHash.value ?: return
        if (hash.isBlank()) return
        viewModelScope.launch {
            runCatching { repository.dropTorrent(hash) }
                .onFailure { err ->
                    if (activeHash.value == hash) transient.update { it.copy(errorMessage = err.message) }
                }
        }
    }

    fun removeTorrent(onRemoved: () -> Unit = {}) {
        val hash = activeHash.value ?: return
        if (hash.isBlank()) return
        viewModelScope.launch {
            runCatching { repository.removeTorrent(hash) }
                .onSuccess { if (activeHash.value == hash) onRemoved() }
                .onFailure { err ->
                    if (activeHash.value == hash) transient.update { it.copy(errorMessage = err.message) }
                }
        }
    }

    fun searchPosters(query: String? = null) {
        val hash = activeHash.value ?: return
        val q = query ?: uiState.value.torrent?.displayTitle.orEmpty()
        if (q.isBlank()) return
        posterSearchJob?.cancel()
        transient.update { it.copy(isSearchingPosters = true, posterCandidates = emptyList()) }
        posterSearchJob = viewModelScope.launch {
            try {
                val list = api.searchPosters(q)
                if (activeHash.value == hash) {
                    transient.update { it.copy(posterCandidates = list, isSearchingPosters = false) }
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                if (activeHash.value == hash) {
                    transient.update { it.copy(isSearchingPosters = false, errorMessage = err.message) }
                }
            }
        }
    }

    fun applyPoster(posterUrl: String) {
        val hash = activeHash.value ?: return
        if (hash.isBlank()) return
        viewModelScope.launch {
            runCatching { repository.updateTorrentMetadata(hash, poster = posterUrl) }
                .onSuccess { if (activeHash.value == hash) clearPosterCandidates() }
                .onFailure { err ->
                    if (activeHash.value == hash) transient.update { it.copy(errorMessage = err.message) }
                }
        }
    }

    fun clearPosterCandidates() {
        transient.update { it.copy(posterCandidates = emptyList(), isSearchingPosters = false) }
    }

    fun clearError() {
        transient.update { it.copy(errorMessage = null) }
    }

    private fun computeResumeTarget(files: List<TorrentFileUi>): Pair<Int, Double> {
        if (files.isEmpty()) return 1 to 0.0
        val playable = files.filter { KodiPlaybackSelector.isPlayableMedia(it.rawPath) }.ifEmpty { files }
        val inProgress = playable.lastOrNull { it.timecodeSec > 0.0 }
        if (inProgress != null) return inProgress.id to inProgress.timecodeSec
        val lastWatchedIdx = playable.indexOfLast { it.isWatched }
        if (lastWatchedIdx in 0 until playable.lastIndex) {
            return playable[lastWatchedIdx + 1].id to 0.0
        }
        return playable.first().id to 0.0
    }
}
