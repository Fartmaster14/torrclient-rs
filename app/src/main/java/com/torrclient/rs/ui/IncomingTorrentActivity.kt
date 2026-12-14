package com.torrclient.rs.ui

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.tv.material3.Text
import coil3.SingletonImageLoader
import com.torrclient.rs.App
import com.torrclient.rs.core.intent.IncomingLinkResult
import com.torrclient.rs.core.intent.IncomingTorrentRequest
import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.core.network.dto.TorrentStatus
import com.torrclient.rs.core.player.KodiPlaybackSelector
import com.torrclient.rs.di.AppContainer
import com.torrclient.rs.ui.common.Formatters
import com.torrclient.rs.ui.common.PosterImage
import com.torrclient.rs.ui.common.TorrentTitleCleaner
import com.torrclient.rs.ui.state.PreloadViewModel
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.CinemaTheme
import com.torrclient.rs.ui.tv.TvActionCard
import com.torrclient.rs.ui.tv.TvDrawerButton
import com.torrclient.rs.ui.tv.TvPreloadOverlay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private sealed interface IncomingOverlayPhase {
    data object Idle : IncomingOverlayPhase
    data class Loading(val message: String) : IncomingOverlayPhase
    data class EpisodePicker(
        val hash: String,
        val torrentTitle: String,
        val posterUrl: String,
        val allFiles: List<TorrentFileStat>,
        val playableFiles: List<TorrentFileStat>,
    ) : IncomingOverlayPhase
    data class Error(val message: String) : IncomingOverlayPhase
}

class IncomingTorrentActivity : ComponentActivity() {

    private val appContainer: AppContainer
        get() = (application as App).appContainer

    private lateinit var preloadViewModel: PreloadViewModel
    private var currentRequest by mutableStateOf<IncomingTorrentRequest?>(null)
    private var phase by mutableStateOf<IncomingOverlayPhase>(IncomingOverlayPhase.Idle)
    private var currentSaveToDb by mutableStateOf(true)
    private var activeJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SingletonImageLoader.setSafe { appContainer.imageLoader }
        preloadViewModel = viewModelOf { appContainer.createPreloadViewModel() }

        val parsed = appContainer.incomingLinkHandler.parseIntent(intent)
        if (parsed == null) {
            finish()
            return
        }
        currentRequest = parsed

        setContent {
            CinemaTheme {
                val request = currentRequest ?: return@CinemaTheme
                val preloadState by preloadViewModel.uiState.collectAsState()
                if (preloadState.isVisible) {
                    TvPreloadOverlay(
                        state = preloadState,
                        onLaunchNow = { preloadViewModel.launchNow() },
                        onCancel = { cancelAndFinish() },
                    )
                } else {
                    IncomingTorrentModal(
                        request = request,
                        phase = phase,
                        onAddAndPlay = { startPlayFlow(request, saveToDb = true) },
                        onPlayOnly = { startPlayFlow(request, saveToDb = false) },
                        onAddOnly = { startAddOnlyFlow(request) },
                        onPickFile = { ep, file ->
                            launchPreload(ep.hash, file, ep.torrentTitle, ep.posterUrl, ep.allFiles, saveToDb = currentSaveToDb)
                        },
                        onCancel = { cancelAndFinish() },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        activeJob?.cancel()
        activeJob = null
        preloadViewModel.replaceOrReset()
        val parsed = appContainer.incomingLinkHandler.parseIntent(intent)
        if (parsed == null) {
            finish()
            return
        }
        currentRequest = parsed
        currentSaveToDb = true
        phase = IncomingOverlayPhase.Idle
    }

    override fun onDestroy() {
        activeJob?.cancel()
        activeJob = null
        super.onDestroy()
    }

    private fun cancelAndFinish() {
        activeJob?.cancel()
        activeJob = null
        preloadViewModel.cancel()
        finish()
    }

    private fun startPlayFlow(request: IncomingTorrentRequest, saveToDb: Boolean) {
        activeJob?.cancel()
        currentSaveToDb = saveToDb
        activeJob = lifecycleScope.launch {
            phase = IncomingOverlayPhase.Loading("Добавление торрента…")
            val submitResult = appContainer.incomingLinkHandler.submitRequest(request, saveToDb = saveToDb)
            if (submitResult !is IncomingLinkResult.Added || submitResult.torrents.isEmpty()) {
                val msg = (submitResult as? IncomingLinkResult.Failed)?.message ?: "Не удалось добавить торрент"
                phase = IncomingOverlayPhase.Error(msg)
                return@launch
            }

            var status = submitResult.torrents.first()
            val hash = status.hash
            if (hash.isBlank()) {
                phase = IncomingOverlayPhase.Error("Сервер вернул пустой hash торрента")
                return@launch
            }

            if (status.fileStats.isEmpty()) {
                phase = IncomingOverlayPhase.Loading("Получение метаданных…")
            }
            var attempts = 0
            while (isActive && status.fileStats.isEmpty() && attempts < MAX_METADATA_POLLS) {
                delay(METADATA_POLL_DELAY_MS)
                attempts++
                val refreshed = runCatching {
                    appContainer.torrentRepository.wakeAndGetTorrent(hash, persistToCache = saveToDb)
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                }.getOrNull()
                if (refreshed != null) {
                    status = refreshed
                }
            }

            if (status.fileStats.isEmpty()) {
                phase = IncomingOverlayPhase.Error("Не удалось получить метаданные торрента (нет пиров или таймаут)")
                return@launch
            }

            val effectiveTitle = resolveDisplayTitle(request, status)
            val effectivePoster = request.poster.ifBlank { status.poster }
            val explicitFile = request.fileIndex?.let { idx -> status.fileStats.firstOrNull { it.id == idx } }
            val playable = status.fileStats
                .filter { KodiPlaybackSelector.isPlayableMedia(it.path) }
                .ifEmpty { status.fileStats }

            if (explicitFile != null) {
                launchPreload(hash, explicitFile, effectiveTitle, effectivePoster, status.fileStats, saveToDb = saveToDb)
            } else if (playable.size <= 1) {
                launchPreload(hash, playable.first(), effectiveTitle, effectivePoster, status.fileStats, saveToDb = saveToDb)
            } else {
                phase = IncomingOverlayPhase.EpisodePicker(
                    hash = hash,
                    torrentTitle = effectiveTitle,
                    posterUrl = effectivePoster,
                    allFiles = status.fileStats,
                    playableFiles = playable,
                )
            }
        }
    }

    private fun startAddOnlyFlow(request: IncomingTorrentRequest) {
        activeJob?.cancel()
        currentSaveToDb = true
        activeJob = lifecycleScope.launch {
            phase = IncomingOverlayPhase.Loading("Добавление торрента…")
            when (val res = appContainer.incomingLinkHandler.submitRequest(request, saveToDb = true)) {
                is IncomingLinkResult.Added -> {
                    Toast.makeText(this@IncomingTorrentActivity, "Торрент добавлен", Toast.LENGTH_SHORT).show()
                    finish()
                }
                is IncomingLinkResult.Failed -> {
                    phase = IncomingOverlayPhase.Error(res.message)
                }
                IncomingLinkResult.Ignored -> {
                    finish()
                }
            }
        }
    }

    private fun launchPreload(
        hash: String,
        file: TorrentFileStat,
        torrentTitle: String,
        posterUrl: String,
        allFiles: List<TorrentFileStat>,
        saveToDb: Boolean,
    ) {
        val fileDisplay = TorrentTitleCleaner.cleanFileName(file.path)
        preloadViewModel.startPreload(
            hash = hash,
            fileId = file.id,
            filePath = file.path,
            title = "$torrentTitle — $fileDisplay",
            posterUrl = posterUrl,
            resumeTimecodeSec = 0.0,
            fileStats = allFiles,
            torrentName = torrentTitle,
            persistToCache = saveToDb,
            onFinished = { finish() },
        )
    }

    private fun resolveDisplayTitle(request: IncomingTorrentRequest, status: TorrentStatus): String {
        val raw = request.title.ifBlank { status.title.ifBlank { status.name } }
        return TorrentTitleCleaner.clean(
            rawTitle = raw,
            fallbackName = status.name.ifBlank { status.hash.take(12) },
        ).displayTitle
    }

    private inline fun <reified T : ViewModel> viewModelOf(crossinline create: () -> T): T {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <VM : ViewModel> create(modelClass: Class<VM>): VM = create() as VM
        }
        return ViewModelProvider(this, factory)[T::class.java]
    }

    private companion object {
        const val METADATA_POLL_DELAY_MS = 1_000L
        const val MAX_METADATA_POLLS = 45
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun IncomingTorrentModal(
    request: IncomingTorrentRequest,
    phase: IncomingOverlayPhase,
    onAddAndPlay: () -> Unit,
    onPlayOnly: () -> Unit,
    onAddOnly: () -> Unit,
    onPickFile: (IncomingOverlayPhase.EpisodePicker, TorrentFileStat) -> Unit,
    onCancel: () -> Unit,
) {
    BackHandler(onBack = onCancel)
    val primaryFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val closeFocus = remember { FocusRequester() }
    val listFocus = remember { FocusRequester() }

    LaunchedEffect(phase) {
        when (phase) {
            IncomingOverlayPhase.Idle -> runCatching { primaryFocus.requestFocus() }
            is IncomingOverlayPhase.Loading -> runCatching { cancelFocus.requestFocus() }
            is IncomingOverlayPhase.EpisodePicker -> runCatching { listFocus.requestFocus() }
            is IncomingOverlayPhase.Error -> runCatching { closeFocus.requestFocus() }
        }
    }

    val rawHeader = request.title.ifBlank {
        request.uriString.substringAfterLast('/').substringBefore('?').ifBlank { request.uriString }
    }
    val headerTitle = remember(rawHeader) {
        TorrentTitleCleaner.clean(rawTitle = rawHeader, fallbackName = rawHeader).displayTitle
    }
    val subtitle = remember(request.category, request.scheme) {
        listOfNotNull(
            request.category.takeIf { it.isNotBlank() },
            request.scheme.uppercase(),
        ).joinToString(" • ")
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(CinemaColors.BgOverlay),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(520.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(CinemaColors.BgSurface)
                .border(1.dp, CinemaColors.BorderSubtle, RoundedCornerShape(16.dp))
                .padding(24.dp)
                .focusProperties {
                    onExit = { cancelFocusChange() }
                }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (request.poster.isNotBlank()) {
                    PosterImage(
                        posterUrl = request.poster,
                        hash = request.uriString,
                        title = headerTitle,
                        modifier = Modifier.width(84.dp),
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = headerTitle,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CinemaColors.TextPrimary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            fontSize = 12.sp,
                            color = CinemaColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            when (phase) {
                IncomingOverlayPhase.Idle -> {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        TvDrawerButton(
                            label = "Добавить и играть",
                            primary = true,
                            modifier = Modifier.focusRequester(primaryFocus),
                            onClick = onAddAndPlay,
                        )
                        TvDrawerButton(
                            label = "Играть",
                            onClick = onPlayOnly,
                        )
                        TvDrawerButton(
                            label = "Добавить",
                            onClick = onAddOnly,
                        )
                    }
                }

                is IncomingOverlayPhase.Loading -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(
                            color = CinemaColors.AccentBrand,
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(20.dp),
                        )
                        Text(
                            text = phase.message,
                            fontSize = 14.sp,
                            color = CinemaColors.TextSecondary,
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    TvDrawerButton(
                        label = "Отмена",
                        modifier = Modifier.focusRequester(cancelFocus),
                        onClick = onCancel,
                    )
                }

                is IncomingOverlayPhase.EpisodePicker -> {
                    Text(
                        text = "Выберите файл (${phase.playableFiles.size})",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = CinemaColors.TextPrimary,
                    )
                    LazyColumn(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                            .focusRequester(listFocus)
                            .focusRestorer(),
                    ) {
                        items(phase.playableFiles, key = { it.id }) { file ->
                            TvActionCard(
                                title = TorrentTitleCleaner.cleanFileName(file.path),
                                trailingText = Formatters.formatBytes(file.length),
                                onClick = { onPickFile(phase, file) },
                            )
                        }
                    }
                }

                is IncomingOverlayPhase.Error -> {
                    Text(
                        text = phase.message,
                        fontSize = 14.sp,
                        color = CinemaColors.StatusError,
                    )
                    TvDrawerButton(
                        label = "Закрыть",
                        primary = true,
                        modifier = Modifier.focusRequester(closeFocus),
                        onClick = onCancel,
                    )
                }
            }
        }
    }
}
