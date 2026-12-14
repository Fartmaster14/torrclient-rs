package com.torrclient.rs.core.installer

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ServerApkAssetDto(
    val url: String = "",
    val sha256: String = "",
    val size: Long = 0L,
)

@Serializable
data class ServerManifestDto(
    val version: String = "",
    @SerialName("version_code") val versionCode: Long = 0L,
    val apks: Map<String, ServerApkAssetDto> = emptyMap(),
)
