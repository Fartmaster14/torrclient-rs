package com.torrclient.rs.ui.state

import androidx.compose.runtime.Immutable
import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.core.network.dto.TorrentStat
import com.torrclient.rs.data.db.TorrentEntity
import com.torrclient.rs.data.db.ViewedEntity
import com.torrclient.rs.ui.common.Formatters
import com.torrclient.rs.ui.common.TorrentTitleCleaner

@Immutable
data class TorrentCardUi(
    val hash: String,
    val displayTitle: String,
    val rawName: String,
    val category: String,
    val posterUrl: String,
    val localPosterPath: String,
    val stat: Int,
    val statLabel: String,
    val isActive: Boolean,
    val sizeBytes: Long,
    val sizeFormatted: String,
    val fileCount: Int,
    val badges: List<String>,
    val primaryBadge: String?,
    val watchedProgressFraction: Float,
    val watchedCount: Int = 0,
    val isFullyWatched: Boolean = false,
    val timestamp: Long,
)

@Immutable
data class TorrentFileUi(
    val id: Int,
    val rawPath: String,
    val displayName: String,
    val sizeBytes: Long,
    val sizeFormatted: String,
    val isWatched: Boolean,
    val timecodeSec: Double,
    val timecodeFormatted: String,
)

fun TorrentEntity.toCardUi(viewedEntries: List<ViewedEntity>): TorrentCardUi =
    toCardUi(viewedEntries = viewedEntries, decodedFiles = fileStats())

internal fun TorrentEntity.toCardUi(
    viewedEntries: List<ViewedEntity>,
    decodedFiles: List<TorrentFileStat>,
): TorrentCardUi {
    val cleaned = TorrentTitleCleaner.clean(
        rawTitle = title,
        fallbackName = name,
        filePaths = listOfNotNull(decodedFiles.firstOrNull()?.path),
    )
    val fileIds = decodedFiles.mapTo(HashSet(decodedFiles.size)) { it.id }
    val watchedCount = if (fileIds.isEmpty() || viewedEntries.isEmpty()) {
        0
    } else {
        var count = 0
        val seen = HashSet<Int>(viewedEntries.size)
        for (entry in viewedEntries) {
            if (entry.fileIndex in fileIds && seen.add(entry.fileIndex)) {
                count++
            }
        }
        count
    }
    val progress = if (decodedFiles.isEmpty() || watchedCount == 0) {
        0f
    } else {
        (watchedCount.toFloat() / decodedFiles.size.toFloat()).coerceIn(0f, 1f)
    }
    val isFullyWatched = decodedFiles.isNotEmpty() && watchedCount >= decodedFiles.size
    return TorrentCardUi(
        hash = hash,
        displayTitle = cleaned.displayTitle,
        rawName = name.ifBlank { title },
        category = category,
        posterUrl = poster,
        localPosterPath = localPosterPath,
        stat = stat,
        statLabel = Formatters.formatStatLabel(stat),
        isActive = stat in TorrentStat.GETTING_INFO..TorrentStat.WORKING,
        sizeBytes = torrentSize,
        sizeFormatted = Formatters.formatBytes(torrentSize),
        fileCount = decodedFiles.size,
        badges = cleaned.badges,
        primaryBadge = cleaned.primaryResolutionBadge,
        watchedProgressFraction = progress,
        watchedCount = watchedCount,
        isFullyWatched = isFullyWatched,
        timestamp = timestamp,
    )
}
