package com.torrclient.rs.tvhome

import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import com.torrclient.rs.App
import com.torrclient.rs.core.player.KodiPlaybackSelector
import com.torrclient.rs.ui.state.PreloadViewModel
import com.torrclient.rs.ui.theme.CinemaColors
import com.torrclient.rs.ui.theme.CinemaTheme
import com.torrclient.rs.ui.tv.TvPreloadOverlay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Transparent trampoline for `torrclient://play?hash={hash}&id={fileId}` cards on Android TV Home.
 */
class TvPlayTrampolineActivity : ComponentActivity() {

    private var showOverlay by mutableStateOf(false)
    private lateinit var preloadViewModel: PreloadViewModel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val request = parsePlayUri(intent?.data)
        if (request == null) {
            finish()
            return
        }

        val container = (application as App).appContainer
        preloadViewModel = ViewModelProvider(
            this,
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    container.createPreloadViewModel() as T
            },
        )[PreloadViewModel::class.java]

        setContent {
            val preloadState by preloadViewModel.uiState.collectAsState()
            CinemaTheme {
                when {
                    preloadState.isVisible -> TvPreloadOverlay(
                        state = preloadState,
                        onLaunchNow = { preloadViewModel.launchNow() },
                        onCancel = { preloadViewModel.cancel() },
                    )
                    showOverlay -> Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(CinemaColors.BgOverlay),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = CinemaColors.AccentBrand)
                            Spacer(Modifier.height(12.dp))
                            Text("Запуск потока…", color = Color(0xFFF3F5F8), fontSize = 14.sp)
                        }
                    }
                }
            }
        }

        lifecycleScope.launch {
            val overlayJob = launch {
                delay(300L)
                showOverlay = true
            }
            var startedPreload = false
            try {
                val targetProfileId = request.profileId
                if (!targetProfileId.isNullOrBlank()) {
                    val profiles = container.profileRepository.profiles.first()
                    if (profiles.any { it.id == targetProfileId }) {
                        val currentSnap = container.profileRepository.awaitLoadedSnapshot()
                        if (currentSnap.profile.id != targetProfileId) {
                            container.profileRepository.setActiveProfile(targetProfileId)
                            container.profileRepository.activeProfileSnapshot.first {
                                it.isLoaded && it.profile.id == targetProfileId
                            }
                        }
                    }
                }
                val activeProfile = container.profileRepository.awaitActive().profile
                if (activeProfile.isLocal) {
                    container.localServerController.ensureRunningAndReady(activeProfile.url)
                }

                var status = try {
                    container.torrentRepository.wakeAndGetTorrent(request.hash)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    null
                }
                var pollAttempts = 0
                while (
                    isActive &&
                    (status == null || status.fileStats.isEmpty()) &&
                    pollAttempts < MAX_METADATA_POLLS
                ) {
                    delay(METADATA_POLL_DELAY_MS)
                    pollAttempts++
                    val refreshed = try {
                        container.torrentRepository.wakeAndGetTorrent(request.hash)
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        null
                    }
                    if (refreshed != null) {
                        status = refreshed
                    }
                }

                val files = status?.fileStats.orEmpty()
                val explicitFile = files.firstOrNull { it.id == request.fileId }
                val file = explicitFile?.takeIf { KodiPlaybackSelector.isPlayableMedia(it.path) }
                    ?: files.firstOrNull { KodiPlaybackSelector.isPlayableMedia(it.path) }
                    ?: explicitFile
                    ?: files.firstOrNull()
                val effectiveFileId = file?.id ?: request.fileId

                val viewed = try {
                    container.torrentRepository.refreshViewed(hash = request.hash)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (_: Throwable) {
                    container.torrentRepository.viewedForTorrent(request.hash).first()
                        .map { com.torrclient.rs.core.network.dto.ViewedDto(it.hash, it.fileIndex, it.timecode) }
                }
                val resumeTimecode = viewed.firstOrNull { it.fileIndex == effectiveFileId }?.timecode ?: 0.0

                val displayTitle = status?.title?.ifBlank { status.name }.orEmpty()
                overlayJob.cancel()
                showOverlay = false
                startedPreload = true
                preloadViewModel.startPreload(
                    hash = request.hash,
                    fileId = effectiveFileId,
                    filePath = file?.path ?: "video.mkv",
                    title = displayTitle.ifBlank { file?.path?.substringAfterLast('/') ?: "Торрент" },
                    posterUrl = status?.poster.orEmpty(),
                    resumeTimecodeSec = resumeTimecode,
                    fileStats = files,
                    torrentName = status?.name.orEmpty(),
                    onFinished = { finish() },
                )
            } finally {
                overlayJob.cancel()
                if (!startedPreload) {
                    finish()
                }
            }
        }
    }

    data class PlayUriRequest(
        val hash: String,
        val fileId: Int,
        val profileId: String? = null,
    )

    companion object {
        private const val MAX_METADATA_POLLS = 12
        private const val METADATA_POLL_DELAY_MS = 600L

        fun parsePlayUri(uri: Uri?): PlayUriRequest? {
            if (uri == null) return null
            if (!uri.scheme.equals("torrclient", ignoreCase = true)) return null
            if (!uri.host.equals("play", ignoreCase = true)) return null
            val hash = uri.getQueryParameter("hash")?.trim().orEmpty()
            if (hash.isEmpty()) return null
            val fileId = uri.getQueryParameter("id")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val profileId = uri.getQueryParameter("profile")?.trim()?.takeIf { it.isNotEmpty() }
            return PlayUriRequest(hash = hash, fileId = fileId, profileId = profileId)
        }
    }
}
