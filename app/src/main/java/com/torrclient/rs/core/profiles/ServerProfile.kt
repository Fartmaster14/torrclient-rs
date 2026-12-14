package com.torrclient.rs.core.profiles

import kotlinx.serialization.Serializable

@Serializable
data class ServerProfile(
    val id: String,
    val name: String,
    val url: String,
    val isLocal: Boolean = false,
    val username: String = "",
    val encryptedPassword: String = "",
    val certPinSha256: String = "",
) {
    companion object {
        const val LOCAL_ID = "local"
        const val DEFAULT_LOCAL_URL = "http://127.0.0.1:8090"

        fun defaultLocal(): ServerProfile = ServerProfile(
            id = LOCAL_ID,
            name = "Локальный",
            url = DEFAULT_LOCAL_URL,
            isLocal = true,
        )
    }
}
