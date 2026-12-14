package com.torrclient.rs.ui.state

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.torrclient.rs.core.network.ApiException
import com.torrclient.rs.core.network.AuthBlockedException
import com.torrclient.rs.core.network.AuthGuardState
import com.torrclient.rs.core.network.ProfileRequestScope
import com.torrclient.rs.core.network.StaleProfileRequestException
import com.torrclient.rs.core.network.TorrServerApiClient
import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.core.network.dto.TorrentStat
import com.torrclient.rs.core.player.ExternalPlayerLauncher
import com.torrclient.rs.core.player.LocalServerController
import com.torrclient.rs.core.player.PlayerLaunchResult
import com.torrclient.rs.core.player.PlayerTarget
import com.torrclient.rs.core.player.StreamUrlBuilder
import com.torrclient.rs.core.profiles.ActiveProfileProvider
import com.torrclient.rs.core.settings.AppPreferencesRepository
import com.torrclient.rs.data.polling.AdaptivePoller
import com.torrclient.rs.ui.common.Formatters
import java.io.EOFException
import java.io.IOException
import java.net.ProtocolException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

@Immutable
data class PreloadUiState(
    val isVisible: Boolean = false,
    val hash: String = "",
    val fileId: Int = 1,
    val filePath: String = "",
    val title: String = "",
    val posterUrl: String = "",
    val resumeTimecodeSec: Double = 0.0,
    val fileStats: List<TorrentFileStat> = emptyList(),
    val torrentName: String = "",
    val statString: String = "",
    val progressFraction: Float = 0f,
    val loadedBytes: Long = 0L,
    val preloadTargetBytes: Long = 0L,
    val downloadSpeedBytesPerSec: Double = 0.0,
    val activePeers: Int = 0,
    val totalPeers: Int = 0,
    val connectedSeeders: Int = 0,
    val cachePieceFlags: List<Boolean> = emptyList(),
    val errorMessage: String? = null,
) {
    val speedFormatted: String get() = Formatters.formatSpeed(downloadSpeedBytesPerSec)
    val bufferFormatted: String get() = if (preloadTargetBytes > 0L) {
        "${Formatters.formatBytes(loadedBytes)} / ${Formatters.formatBytes(preloadTargetBytes)}"
    } else {
        Formatters.formatBytes(loadedBytes)
    }
}

class PreloadViewModel(
    private val api: TorrServerApiClient,
    private val okHttpClient: OkHttpClient,
    private val profileProvider: ActiveProfileProvider,
    private val authGuardState: AuthGuardState,
    private val localServerController: LocalServerController,
    private val playerLauncher: ExternalPlayerLauncher,
    private val preferencesRepository: AppPreferencesRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val maxPreloadDurationMs: Long = DEFAULT_PRELOAD_TIMEOUT_MS,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
    private val launchAction: suspend (
        hash: String,
        fileId: Int,
        filePath: String,
        title: String,
        posterUrl: String,
        target: PlayerTarget,
        usePlayShortcutPath: Boolean,
        resumeTimecodeSec: Double,
        persistToCache: Boolean,
        kodiPlaylistEnabled: Boolean,
        fileStats: List<TorrentFileStat>,
        torrentName: String,
    ) -> PlayerLaunchResult = { hash, fileId, filePath, title, posterUrl, target, usePlayShortcutPath, resumeTimecodeSec, persistToCache, kodiPlaylistEnabled, fileStats, torrentName ->
        playerLauncher.wakeAndPlay(
            hash = hash,
            fileId = fileId,
            filePath = filePath,
            title = title,
            posterUrl = posterUrl,
            target = target,
            usePlayShortcutPath = usePlayShortcutPath,
            resumeTimecodeSec = resumeTimecodeSec,
            skipWake = fileStats.isNotEmpty(),
            persistToCache = persistToCache,
            kodiPlaylistEnabled = kodiPlaylistEnabled,
            fileStats = fileStats,
            torrentName = torrentName,
        )
    },
) : ViewModel() {

    private class ActiveRequest(
        val id: Long,
        val persistToCache: Boolean,
        val onFinished: () -> Unit,
    ) {
        @Volatile var preloadJob: Job? = null
        @Volatile var preloadCall: Call? = null
        @Volatile var launchJob: Job? = null
        val launched = AtomicBoolean(false)
        val preloadRequestDone = AtomicBoolean(false)
        val preloadRequestFailed = AtomicBoolean(false)
        val preloadRequestError = AtomicReference<String?>(null)
        val finishedCalled = AtomicBoolean(false)

        fun invokeFinishedOnce() {
            if (finishedCalled.compareAndSet(false, true)) {
                onFinished()
            }
        }
    }

    private val _uiState = MutableStateFlow(PreloadUiState())
    val uiState: StateFlow<PreloadUiState> = _uiState.asStateFlow()

    private val requestIdCounter = AtomicLong(0L)
    @Volatile private var activeRequestId: Long = 0L
    @Volatile private var activeRequest: ActiveRequest? = null

    fun startPreload(
        hash: String,
        fileId: Int,
        filePath: String,
        title: String,
        posterUrl: String,
        resumeTimecodeSec: Double = 0.0,
        fileStats: List<TorrentFileStat> = emptyList(),
        torrentName: String = "",
        persistToCache: Boolean = true,
        onFinished: () -> Unit = {},
    ) {
        replaceOrReset()
        val reqId = requestIdCounter.incrementAndGet()
        val req = ActiveRequest(id = reqId, persistToCache = persistToCache, onFinished = onFinished)
        activeRequest = req
        activeRequestId = reqId

        _uiState.value = PreloadUiState(
            isVisible = true,
            hash = hash,
            fileId = fileId,
            filePath = filePath,
            title = title,
            posterUrl = posterUrl,
            resumeTimecodeSec = resumeTimecodeSec,
            fileStats = fileStats,
            torrentName = torrentName,
            statString = "Подготовка буфера…",
        )

        req.preloadJob = viewModelScope.launch {
            val snap = profileProvider.activeSnapshot()
            val active = snap?.profile ?: profileProvider.awaitActive().profile
            val requestScope = snap?.takeIf { it.isLoaded }?.let {
                ProfileRequestScope(it.profile.id, it.revision)
            } ?: ProfileRequestScope(active.id)

            if (active.isLocal) {
                localServerController.ensureRunningAndReady(active.url)
            }
            if (activeRequestId != req.id || !isActive) return@launch

            launch(ioDispatcher) {
                try {
                    val preloadUrl = StreamUrlBuilder.buildPreloadUrl(TorrServerApiClient.BASE, hash, fileId)
                    val request = Request.Builder()
                        .url(preloadUrl)
                        .tag(ProfileRequestScope::class.java, requestScope)
                        .get()
                        .build()
                    val call = okHttpClient.newCall(request)
                    req.preloadCall = call
                    if (activeRequestId != req.id) {
                        call.cancel()
                    } else {
                        call.execute().use { resp ->
                            if (!resp.isSuccessful) {
                                req.preloadRequestFailed.set(true)
                                req.preloadRequestError.set("Ошибка предзагрузки (HTTP ${resp.code})")
                            } else {
                                resp.body?.close()
                            }
                        }
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (ioEx: IOException) {
                    val isCanceled = req.preloadCall?.isCanceled() == true || activeRequestId != req.id
                    val isNormalClose = ioEx is EOFException ||
                        ioEx is ProtocolException ||
                        ioEx.message?.contains("unexpected end of stream", ignoreCase = true) == true
                    if (!isCanceled && !isNormalClose) {
                        req.preloadRequestFailed.set(true)
                        req.preloadRequestError.set(ioEx.message ?: "Ошибка сети при предзагрузке")
                    }
                } catch (t: Throwable) {
                    if (activeRequestId == req.id) {
                        req.preloadRequestFailed.set(true)
                        req.preloadRequestError.set(t.message ?: "Ошибка предзагрузки")
                    }
                } finally {
                    req.preloadRequestDone.set(true)
                }
            }

            val deadlineMs = nowMs() + maxPreloadDurationMs
            while (isActive && activeRequestId == req.id && _uiState.value.isVisible) {
                if (authGuardState.isBlocked(active.id)) {
                    if (activeRequestId == req.id) {
                        _uiState.update { it.copy(errorMessage = "Требуется авторизация на сервере") }
                    }
                    break
                }
                if (nowMs() >= deadlineMs) {
                    if (activeRequestId == req.id) {
                        _uiState.update { it.copy(errorMessage = "Превышено время ожидания буферизации") }
                    }
                    break
                }
                if (req.preloadRequestFailed.get()) {
                    if (activeRequestId == req.id) {
                        _uiState.update {
                            it.copy(errorMessage = req.preloadRequestError.get() ?: "Ошибка предзагрузки")
                        }
                    }
                    break
                }

                try {
                    val status = api.getTorrent(hash, requestScope = requestScope)
                    if (activeRequestId != req.id || !isActive) break

                    val target = status.preloadSize
                    val buffered = status.preloadedBytes.coerceAtLeast(status.loadedSize)
                    val fraction = if (target > 0L) {
                        (buffered.toFloat() / target.toFloat()).coerceIn(0f, 1f)
                    } else if (status.stat == TorrentStat.WORKING) {
                        1f
                    } else {
                        0f
                    }
                    val ready = (target > 0L && buffered >= target) ||
                        (req.preloadRequestDone.get() && !req.preloadRequestFailed.get() && target == 0L && status.stat == TorrentStat.WORKING && buffered > 0L)

                    val cache = if (!ready) {
                        try {
                            api.getCacheState(hash, requestScope = requestScope)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            null
                        }
                    } else {
                        null
                    }
                    if (activeRequestId != req.id || !isActive) break

                    val pieceFlags = cache?.Pieces?.let { pieces ->
                        if (pieces.isEmpty()) {
                            emptyList()
                        } else {
                            pieces.entries.asSequence()
                                .take(MAX_CACHE_PIECES)
                                .sortedBy { it.key }
                                .map { it.value.Completed }
                                .toList()
                        }
                    }.orEmpty()

                    if (activeRequestId == req.id) {
                        _uiState.update {
                            it.copy(
                                statString = status.statString.ifBlank { Formatters.formatStatLabel(status.stat) },
                                progressFraction = fraction,
                                loadedBytes = buffered,
                                preloadTargetBytes = target,
                                downloadSpeedBytesPerSec = status.downloadSpeed,
                                activePeers = status.activePeers,
                                totalPeers = status.totalPeers,
                                connectedSeeders = status.connectedSeeders,
                                cachePieceFlags = pieceFlags,
                            )
                        }
                    }

                    if (ready && activeRequestId == req.id) {
                        launchPlayerAndClose(req)
                        break
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: StaleProfileRequestException) {
                    break
                } catch (authEx: AuthBlockedException) {
                    if (activeRequestId == req.id) {
                        _uiState.update { it.copy(errorMessage = authEx.message ?: "Запрос заблокирован авторизацией") }
                    }
                    break
                } catch (apiEx: ApiException) {
                    if (activeRequestId == req.id) {
                        _uiState.update { it.copy(errorMessage = apiEx.serverMessage.ifBlank { apiEx.message ?: "Ошибка сервера" }) }
                    }
                    if (apiEx.code in 400..499) {
                        break
                    }
                } catch (t: Throwable) {
                    if (activeRequestId == req.id) {
                        _uiState.update { it.copy(errorMessage = t.message ?: "Ошибка буферизации") }
                    }
                }
                delay(AdaptivePoller.PRELOAD_INTERVAL_MS)
            }
        }
    }

    fun launchNow() {
        val req = activeRequest ?: return
        req.preloadCall?.cancel()
        req.preloadJob?.cancel()
        launchPlayerAndClose(req)
    }

    fun replaceOrReset() {
        val prev = activeRequest
        activeRequest = null
        activeRequestId = requestIdCounter.incrementAndGet()
        if (prev != null) {
            prev.preloadCall?.cancel()
            prev.preloadJob?.cancel()
            prev.launchJob?.cancel()
        }
        _uiState.update { it.copy(isVisible = false) }
    }

    fun cancel() {
        val prev = activeRequest
        replaceOrReset()
        prev?.invokeFinishedOnce()
    }

    private fun launchPlayerAndClose(req: ActiveRequest) {
        if (activeRequestId != req.id) return
        if (!req.launched.compareAndSet(false, true)) return
        val snap = _uiState.value
        req.preloadCall?.cancel()
        _uiState.update { it.copy(isVisible = false) }

        req.launchJob = viewModelScope.launch {
            var completedNormally = false
            try {
                if (activeRequestId != req.id || !isActive) return@launch
                val prefs = preferencesRepository.preferences.first()
                if (activeRequestId != req.id || !isActive) return@launch
                val result = launchAction(
                    snap.hash,
                    snap.fileId,
                    snap.filePath,
                    snap.title,
                    snap.posterUrl,
                    prefs.selectedPlayer,
                    prefs.usePlayShortcutPath,
                    snap.resumeTimecodeSec,
                    req.persistToCache,
                    prefs.kodiPlaylistEnabled,
                    snap.fileStats,
                    snap.torrentName,
                )
                if (result is PlayerLaunchResult.NoPlayerAvailable && activeRequestId == req.id) {
                    _uiState.update { it.copy(errorMessage = "Не найден внешний видеоплеер") }
                }
                completedNormally = true
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                if (activeRequestId == req.id) {
                    _uiState.update { it.copy(errorMessage = t.message ?: "Ошибка запуска плеера") }
                }
                completedNormally = true
            } finally {
                if (completedNormally && activeRequestId == req.id) {
                    if (activeRequest === req) {
                        activeRequest = null
                    }
                    req.invokeFinishedOnce()
                }
            }
        }
    }

    override fun onCleared() {
        replaceOrReset()
        super.onCleared()
    }

    companion object {
        const val DEFAULT_PRELOAD_TIMEOUT_MS = 60_000L
        const val MAX_CACHE_PIECES = 32
    }
}
