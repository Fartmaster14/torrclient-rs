package com.torrclient.rs.core.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.core.profiles.ActiveProfileProvider
import com.torrclient.rs.data.repository.TorrentRepository
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.StateFlow

enum class PlayerTarget(
    val displayName: String,
    val packageName: String?,
) {
    SYSTEM("Системный выбор", null),
    VIMU("Vimu Media Player", "net.gtvbox.videoplayer"),
    MPV("mpv", "is.xyz.mpv"),
    NOVA("Nova Video Player", "org.courville.nova"),
    VLC("VLC", "org.videolan.vlc"),
    MX("MX Player", "com.mxtech.videoplayer.ad"),
    KODI("Kodi", "org.xbmc.kodi"),
}

object KodiPlaybackSelector {
    private val PLAYABLE_EXTENSIONS = setOf(
        "mkv", "mp4", "avi", "mov", "ts", "m2ts", "wmv", "webm",
        "flv", "m4v", "mpg", "mpeg", "vob", "iso",
        "mp3", "flac", "aac", "m4a", "ogg", "opus",
    )
    private val SUBTITLE_EXTENSIONS = setOf("srt", "ass")

    fun isPlayableMedia(path: String): Boolean = extensionOf(path) in PLAYABLE_EXTENSIONS

    fun isExternalSubtitle(path: String): Boolean = extensionOf(path) in SUBTITLE_EXTENSIONS

    fun shouldUseKodiPlaylist(
        target: PlayerTarget,
        kodiPlaylistEnabled: Boolean,
        fileStats: List<TorrentFileStat>,
    ): Boolean {
        if (target != PlayerTarget.KODI || !kodiPlaylistEnabled) return false
        val playableCount = fileStats.count { isPlayableMedia(it.path) }
        val hasSubtitles = fileStats.any { isExternalSubtitle(it.path) }
        return playableCount > 1 || hasSubtitles
    }

    private fun extensionOf(path: String): String =
        path.substringAfterLast('/', path)
            .substringAfterLast('.', "")
            .lowercase()
}

sealed interface PlayerLaunchResult {
    data class Launched(val url: String, val usedFallbackChooser: Boolean = false) : PlayerLaunchResult
    data class NoPlayerAvailable(val target: PlayerTarget) : PlayerLaunchResult
}

data class CompanionServerInfo(
    val installed: Boolean = false,
    val versionName: String = "",
    val versionCode: Long = 0L,
)

interface LocalServerController {
    val companionInfo: StateFlow<CompanionServerInfo>
    val isServerReachable: StateFlow<Boolean>
    fun refreshCompanionInfo(): CompanionServerInfo
    suspend fun ensureRunningAndReady(baseUrl: String): Boolean
    fun startLocalServer(bindAddr: String = "0.0.0.0:8090")
    suspend fun stopLocalServer(): Boolean
    suspend fun configureAutoStart(enabled: Boolean, localBindAddr: String? = null): Boolean
    suspend fun configureRootKeepAlive(enabled: Boolean): Boolean = false
    suspend fun readCompanionBootAutoStart(fallback: Boolean): Boolean = fallback
    suspend fun readKeepAliveStatus(fallbackRootKeepAlive: Boolean): KeepAliveStatus =
        KeepAliveStatus(rootKeepAliveEnabled = fallbackRootKeepAlive)
}

class ExternalPlayerLauncher internal constructor(
    private val context: Context,
    private val profileProvider: ActiveProfileProvider,
    private val repository: TorrentRepository,
    private val localServerController: LocalServerController,
    private val onPlaybackStarted: suspend (hash: String, fileId: Int) -> Unit = { _, _ -> },
    private val customLaunchUrl: ((
        url: String,
        title: String,
        posterUrl: String,
        target: PlayerTarget,
        resumeTimecodeSec: Double,
        mimeType: String,
    ) -> PlayerLaunchResult)? = null,
) {
    constructor(
        context: Context,
        profileProvider: ActiveProfileProvider,
        repository: TorrentRepository,
        localServerController: LocalServerController,
        onPlaybackStarted: suspend (hash: String, fileId: Int) -> Unit = { _, _ -> },
    ) : this(
        context = context,
        profileProvider = profileProvider,
        repository = repository,
        localServerController = localServerController,
        onPlaybackStarted = onPlaybackStarted,
        customLaunchUrl = null,
    )
    suspend fun wakeAndPlay(
        hash: String,
        fileId: Int,
        filePath: String,
        title: String,
        posterUrl: String,
        target: PlayerTarget,
        usePlayShortcutPath: Boolean = false,
        resumeTimecodeSec: Double = 0.0,
        skipWake: Boolean = false,
        persistToCache: Boolean = true,
        kodiPlaylistEnabled: Boolean = true,
        fileStats: List<TorrentFileStat> = emptyList(),
        torrentName: String = "",
    ): PlayerLaunchResult {
        val profile = profileProvider.awaitActive().profile
        if (profile.isLocal) {
            localServerController.ensureRunningAndReady(profile.url)
        }
        val woken = if (!skipWake) {
            // Wake dormant torrent via authenticated POST /torrents action=get before passing clean URL to player.
            try {
                repository.wakeAndGetTorrent(hash, persistToCache = persistToCache)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
        val needsCachedFiles = woken?.fileStats.isNullOrEmpty() && fileStats.isEmpty()
        val needsCachedName = (woken?.title.isNullOrBlank() && woken?.name.isNullOrBlank()) && torrentName.isBlank()
        val cached = if (persistToCache && (needsCachedFiles || needsCachedName)) {
            try {
                repository.getCachedTorrent(hash)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
        } else {
            null
        }
        val effectiveFiles = woken?.fileStats?.takeIf { it.isNotEmpty() }
            ?: fileStats.ifEmpty { cached?.fileStats().orEmpty() }
        val effectiveTorrentName = woken?.title?.ifBlank { woken.name }
            ?.takeIf { it.isNotBlank() }
            ?: torrentName.ifBlank { cached?.title?.ifBlank { cached.name }.orEmpty() }
                .ifBlank { title }

        val useKodiPlaylist = KodiPlaybackSelector.shouldUseKodiPlaylist(
            target = target,
            kodiPlaylistEnabled = kodiPlaylistEnabled,
            fileStats = effectiveFiles,
        )

        val streamUrl = when {
            useKodiPlaylist -> StreamUrlBuilder.buildKodiPlaylistUrl(
                baseUrl = profile.url,
                hash = hash,
                fileId = fileId,
                torrentName = effectiveTorrentName,
            )
            usePlayShortcutPath -> StreamUrlBuilder.buildPlayUrl(profile.url, hash, fileId)
            else -> StreamUrlBuilder.buildStreamUrl(profile.url, hash, fileId, filePath)
        }
        val mimeType = if (useKodiPlaylist) "audio/x-mpegurl" else "video/*"

        coroutineContext.ensureActive()
        val result = customLaunchUrl?.invoke(
            streamUrl,
            title.ifBlank { filePath.substringAfterLast('/') },
            posterUrl,
            target,
            resumeTimecodeSec,
            mimeType,
        ) ?: launchUrl(
            url = streamUrl,
            title = title.ifBlank { filePath.substringAfterLast('/') },
            posterUrl = posterUrl,
            target = target,
            resumeTimecodeSec = resumeTimecodeSec,
            mimeType = mimeType,
        )
        if (result is PlayerLaunchResult.Launched && persistToCache) {
            try {
                onPlaybackStarted(hash, fileId)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
            }
        }
        return result
    }

    fun launchPlaylist(
        hash: String,
        fromLast: Boolean = true,
        target: PlayerTarget = PlayerTarget.SYSTEM,
    ): PlayerLaunchResult {
        val baseUrl = profileProvider.currentActive().profile.url
        val url = StreamUrlBuilder.buildPlaylistUrl(baseUrl, hash, fromLast)
        return launchUrl(url = url, title = "Playlist", posterUrl = "", target = target, mimeType = "audio/x-mpegurl")
    }

    fun launchUrl(
        url: String,
        title: String,
        posterUrl: String,
        target: PlayerTarget,
        resumeTimecodeSec: Double = 0.0,
        mimeType: String = "video/*",
    ): PlayerLaunchResult {
        val baseIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(Uri.parse(url), mimeType)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra("title", title)
            putExtra("forcename", title)
            if (posterUrl.isNotBlank()) {
                putExtra("poster", posterUrl)
            }
            if (resumeTimecodeSec > 0.0) {
                putExtra("position", (resumeTimecodeSec * 1000.0).toInt())
            }
        }

        val candidates = when (target) {
            PlayerTarget.SYSTEM -> emptyList()
            PlayerTarget.MX -> listOf("com.mxtech.videoplayer.pro", "com.mxtech.videoplayer.ad")
            PlayerTarget.KODI -> listOf("org.xbmc.kodi", "net.kodinerds.maven.kodi", "org.xbmc.fandangos")
            else -> listOfNotNull(target.packageName)
        }

        for (pkg in candidates) {
            val targeted = Intent(baseIntent).setPackage(pkg)
            try {
                context.startActivity(targeted)
                return PlayerLaunchResult.Launched(url = url, usedFallbackChooser = false)
            } catch (_: ActivityNotFoundException) {
                // Try next package or fallback to chooser.
            }
        }

        return try {
            val chooser = Intent.createChooser(baseIntent, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
            PlayerLaunchResult.Launched(url = url, usedFallbackChooser = target != PlayerTarget.SYSTEM)
        } catch (_: ActivityNotFoundException) {
            PlayerLaunchResult.NoPlayerAvailable(target)
        }
    }
}
