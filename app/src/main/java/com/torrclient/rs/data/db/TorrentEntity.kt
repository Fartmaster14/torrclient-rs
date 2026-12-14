package com.torrclient.rs.data.db

import androidx.room3.Entity
import androidx.room3.PrimaryKey
import com.torrclient.rs.core.network.dto.TorrServerJson
import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.core.network.dto.TorrentStatus
import kotlinx.serialization.encodeToString

@Entity(tableName = "torrents")
data class TorrentEntity(
    @PrimaryKey val hash: String,
    val title: String,
    val name: String,
    val category: String,
    val poster: String,
    val data: String,
    val timestamp: Long,
    val stat: Int,
    val statString: String,
    val torrentSize: Long,
    val loadedSize: Long,
    val preloadSize: Long,
    val preloadedBytes: Long,
    val downloadSpeed: Double,
    val uploadSpeed: Double,
    val totalPeers: Int,
    val pendingPeers: Int,
    val activePeers: Int,
    val connectedSeeders: Int,
    val halfOpenPeers: Int,
    val fileStatsJson: String,
    val localPosterPath: String = "",
    val updatedAtMs: Long = 0L,
) {
    fun fileStats(): List<TorrentFileStat> {
        if (fileStatsJson.isBlank()) return emptyList()
        return runCatching { TorrServerJson.decodeFromString<List<TorrentFileStat>>(fileStatsJson) }
            .getOrDefault(emptyList())
    }

    fun toDto(): TorrentStatus = TorrentStatus(
        hash = hash,
        title = title,
        name = name,
        category = category,
        poster = poster,
        data = data,
        timestamp = timestamp,
        stat = stat,
        statString = statString,
        torrentSize = torrentSize,
        loadedSize = loadedSize,
        preloadSize = preloadSize,
        preloadedBytes = preloadedBytes,
        downloadSpeed = downloadSpeed,
        uploadSpeed = uploadSpeed,
        totalPeers = totalPeers,
        pendingPeers = pendingPeers,
        activePeers = activePeers,
        connectedSeeders = connectedSeeders,
        halfOpenPeers = halfOpenPeers,
        fileStats = fileStats(),
    )
}

fun TorrentStatus.toEntity(
    localPosterPath: String = "",
    updatedAtMs: Long = System.currentTimeMillis(),
): TorrentEntity = TorrentEntity(
    hash = hash,
    title = title,
    name = name,
    category = category,
    poster = poster,
    data = data,
    timestamp = timestamp,
    stat = stat,
    statString = statString,
    torrentSize = torrentSize,
    loadedSize = loadedSize,
    preloadSize = preloadSize,
    preloadedBytes = preloadedBytes,
    downloadSpeed = downloadSpeed,
    uploadSpeed = uploadSpeed,
    totalPeers = totalPeers,
    pendingPeers = pendingPeers,
    activePeers = activePeers,
    connectedSeeders = connectedSeeders,
    halfOpenPeers = halfOpenPeers,
    fileStatsJson = if (fileStats.isEmpty()) "" else TorrServerJson.encodeToString(fileStats),
    localPosterPath = localPosterPath,
    updatedAtMs = updatedAtMs,
)
