package com.torrclient.rs.core.network.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class TlsRuntimeStatusDto(
    val enabled: Boolean = false,
    val active: Boolean = false,
    val port: Int? = null,
    @SerialName("listen_addrs") val listenAddrs: List<String> = emptyList(),
    @SerialName("ssl_only") val sslOnly: Boolean = false,
    @SerialName("last_error") val lastError: String? = null,
)

@Serializable
data class NetworkStatusDto(
    @SerialName("upnp_enabled") val upnpEnabled: Boolean = false,
    @SerialName("upnp_state") val upnpState: String = "",
    @SerialName("upnp_last_error") val upnpLastError: String? = null,
    @SerialName("upnp_error_count") val upnpErrorCount: Long = 0L,
    @SerialName("upnp_success_count") val upnpSuccessCount: Long = 0L,
    @SerialName("upnp_last_attempt_unix") val upnpLastAttemptUnix: Long? = null,
    @SerialName("mapped_port") val mappedPort: Int? = null,
    @SerialName("local_ip") val localIp: String? = null,
    @SerialName("listen_port") val listenPort: Int? = null,
    @SerialName("incoming_connections") val incomingConnections: Long = 0L,
    @SerialName("active_peers") val activePeers: Int = 0,
    @SerialName("total_peers") val totalPeers: Int = 0,
    @SerialName("dht_enabled") val dhtEnabled: Boolean = false,
    @SerialName("utp_enabled") val utpEnabled: Boolean = false,
    @SerialName("tcp_enabled") val tcpEnabled: Boolean = false,
    val tls: TlsRuntimeStatusDto = TlsRuntimeStatusDto(),
)

@Serializable
data class UpdateCheckDto(
    @SerialName("current_version") val currentVersion: String = "",
    @SerialName("latest_version") val latestVersion: String = "",
    @SerialName("update_available") val updateAvailable: Boolean = false,
    @SerialName("release_url") val releaseUrl: String = "",
    @SerialName("published_at") val publishedAt: String = "",
    val notes: String = "",
    @SerialName("asset_name") val assetName: String? = null,
    @SerialName("asset_size") val assetSize: Long? = null,
    @SerialName("has_checksums") val hasChecksums: Boolean = false,
    @SerialName("can_self_update") val canSelfUpdate: Boolean = false,
    @SerialName("self_update_reason") val selfUpdateReason: String? = null,
)

@Serializable
data class UpdateApplyDto(
    val status: String = "",
    val version: String = "",
)

@Serializable
data class PosterSearchItemDto(
    val poster: String = "",
    val title: String = "",
    val year: String? = null,
    val source: String = "",
)

@Serializable
data class PosterSearchResponseDto(
    val results: List<PosterSearchItemDto> = emptyList(),
)

@Serializable
data class SubsTrackDto(
    val index: Int = 0,
    val label: String = "",
    val url: String = "",
)
