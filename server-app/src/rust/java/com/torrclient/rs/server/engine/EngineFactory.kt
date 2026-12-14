package com.torrclient.rs.server.engine

object EngineFactory {
    fun create(onStopped: (String) -> Unit): LocalServerEngine = UniFfiServerEngine(onStopped)
}
