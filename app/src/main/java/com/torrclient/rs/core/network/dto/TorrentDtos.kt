package com.torrclient.rs.core.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val TorrServerJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = false
}

object TorrentStat {
    const val ADDED = 0
    const val GETTING_INFO = 1
    const val PRELOAD = 2
    const val WORKING = 3
    const val CLOSED = 4
    const val IN_DB = 5
}

@Serializable
data class TorrentFileStat(
    val id: Int = 0,
    val path: String = "",
    val length: Long = 0L,
)

@Serializable
data class TorrentStatus(
    val hash: String = "",
    val title: String = "",
    val name: String = "",
    val category: String = "",
    val poster: String = "",
    val data: String = "",
    val timestamp: Long = 0L,
    val stat: Int = 0,
    @SerialName("stat_string") val statString: String = "",
    @SerialName("torrent_size") val torrentSize: Long = 0L,
    @SerialName("loaded_size") val loadedSize: Long = 0L,
    @SerialName("preload_size") val preloadSize: Long = 0L,
    @SerialName("preloaded_bytes") val preloadedBytes: Long = 0L,
    @SerialName("download_speed") val downloadSpeed: Double = 0.0,
    @SerialName("upload_speed") val uploadSpeed: Double = 0.0,
    @SerialName("total_peers") val totalPeers: Int = 0,
    @SerialName("pending_peers") val pendingPeers: Int = 0,
    @SerialName("active_peers") val activePeers: Int = 0,
    @SerialName("connected_seeders") val connectedSeeders: Int = 0,
    @SerialName("half_open_peers") val halfOpenPeers: Int = 0,
    @SerialName("file_stats") val fileStats: List<TorrentFileStat> = emptyList(),
)

@Serializable
data class ViewedDto(
    val hash: String = "",
    @SerialName("file_index") val fileIndex: Int = 0,
    val timecode: Double = 0.0,
)

@Serializable
data class ApiErrorDto(
    val error: String = "",
)
