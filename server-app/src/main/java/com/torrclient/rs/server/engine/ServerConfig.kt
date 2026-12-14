package com.torrclient.rs.server.engine

data class ServerConfig(
    val bindAddr: String = "0.0.0.0:8090",
    val dataDir: String,
    val readOnly: Boolean = false,
    val httpAuth: Boolean = false,
    val searchWithoutAuth: Boolean = false,
    val workerThreads: Int = 2,
) {
    fun port(): Int = bindAddr.substringAfterLast(':', missingDelimiterValue = "8090")
        .toIntOrNull()
        ?: 8090
}
