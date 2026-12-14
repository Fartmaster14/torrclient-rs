package com.torrclient.rs.server.engine

interface LocalServerEngine {
    fun start(config: ServerConfig)
    fun stop()
    fun isRunning(): Boolean
    fun version(): String
}
