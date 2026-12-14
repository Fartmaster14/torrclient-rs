package com.torrclient.rs.core.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class CacheItemStateDto(
    val Id: Int = 0,
    val Length: Long = 0L,
    val Size: Long = 0L,
    val Completed: Boolean = false,
    val Priority: Int = 0,
)

@Serializable
data class CacheReaderStateDto(
    val Start: Int = 0,
    val End: Int = 0,
    val Reader: Int = 0,
)

@Serializable
data class CacheStateDto(
    val Hash: String = "",
    val Capacity: Long = 0L,
    val Filled: Long = 0L,
    val PiecesLength: Long = 0L,
    val PiecesCount: Int = 0,
    val Torrent: TorrentStatus? = null,
    val Pieces: Map<Int, CacheItemStateDto> = emptyMap(),
    val Readers: List<CacheReaderStateDto> = emptyList(),
)

@Serializable
data class TmdbConfigDto(
    @SerialName("APIKey") val APIKey: String = "",
    @SerialName("APIURL") val APIURL: String = "https://api.themoviedb.org",
    @SerialName("ImageURL") val ImageURL: String = "https://image.tmdb.org",
    @SerialName("ImageURLRu") val ImageURLRu: String = "https://imagetmdb.com",
)

@Serializable
data class TorznabConfigDto(
    val Host: String = "",
    val Key: String = "",
    val Name: String = "",
)

@Serializable
data class BTSetsDto(
    val CacheSize: Long = 67_108_864L,
    val ReaderReadAHead: Int = 95,
    val PreloadCache: Int = 50,
    val UseDisk: Boolean = false,
    val TorrentsSavePath: String = "",
    val RemoveCacheOnDrop: Boolean = false,
    val ForceEncrypt: Boolean = false,
    val RetrackersMode: Int = 1,
    val TrackersListURL: String = "",
    val DefaultTrackers: String = "",
    val TorrentDisconnectTimeout: Int = 30,
    val EnableDebug: Boolean = false,
    val EnableDLNA: Boolean = false,
    val EnableBonjour: Boolean = true,
    val FriendlyName: String = "",
    val EnableRutorSearch: Boolean = false,
    val EnableTorznabSearch: Boolean = false,
    val TorznabUrls: List<TorznabConfigDto> = emptyList(),
    val TMDBSettings: TmdbConfigDto = TmdbConfigDto(),
    val EnableIPv6: Boolean = false,
    val DisableTCP: Boolean = false,
    val DisableUTP: Boolean = false,
    val DisableUPNP: Boolean = false,
    val DisableDHT: Boolean = false,
    val DisablePEX: Boolean = false,
    val DisableUpload: Boolean = false,
    val DownloadRateLimit: Int = 0,
    val UploadRateLimit: Int = 0,
    val ConnectionsLimit: Int = 25,
    val PeersListenPort: Int = 0,
    val EnableLPD: Boolean = true,
    val LPDIPv6: Boolean = false,
    val SslPort: Int = 0,
    val SslCert: String = "",
    val SslKey: String = "",
    val ResponsiveMode: Boolean = true,
    val ShowFSActiveTorr: Boolean = true,
    val StoreSettingsInJson: Boolean = true,
    val StoreViewedInJson: Boolean = false,
    val TrackTimecode: Boolean = false,
    val MergeAllM3U: Boolean = false,
    val TorrServeCompat: Boolean = true,
)
