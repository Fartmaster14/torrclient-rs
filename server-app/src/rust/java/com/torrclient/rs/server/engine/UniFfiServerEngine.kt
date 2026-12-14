package com.torrclient.rs.server.engine

import uniffi.torrserver_core.FfiServerConfig
import uniffi.torrserver_core.FfiServerException
import uniffi.torrserver_core.ServerLifecycleCallback
import uniffi.torrserver_core.getServerVersion
import uniffi.torrserver_core.isServerRunning
import uniffi.torrserver_core.startServer
import uniffi.torrserver_core.stopServer

/**
 * Adapter bridging [LocalServerEngine] to the UniFFI-generated Rust core (`libtorrserver_core.so`).
 * Compiled only when `-PuseRustCore=true`.
 */
class UniFfiServerEngine(
    private val onStopped: (String) -> Unit,
) : LocalServerEngine {

    private val lifecycleCallback = object : ServerLifecycleCallback {
        override fun onStopped(reason: String) {
            this@UniFfiServerEngine.onStopped(reason)
        }
    }

    override fun start(config: ServerConfig) {
        val ffiConfig = FfiServerConfig(
            bindAddr = config.bindAddr,
            dataDir = config.dataDir,
            readOnly = config.readOnly,
            httpAuth = config.httpAuth,
            searchWithoutAuth = config.searchWithoutAuth,
            workerThreads = config.workerThreads.coerceIn(1, 255).toUByte(),
        )
        try {
            startServer(ffiConfig, lifecycleCallback)
        } catch (_: FfiServerException.AlreadyRunning) {
            // Idempotent when already running inside :server.
        }
    }

    override fun stop() {
        stopServer()
    }

    override fun isRunning(): Boolean = isServerRunning()

    override fun version(): String = getServerVersion()
}
