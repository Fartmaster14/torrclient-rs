package com.torrclient.rs.server

object RootKeepAliveHelper {

    fun buildKeepAliveShellCommand(pid: Int, packageName: String): String =
        "echo -900 > /proc/$pid/oom_score_adj; dumpsys deviceidle whitelist +$packageName; cmd appops set $packageName RUN_ANY_IN_BACKGROUND allow"

    fun apply(pid: Int, packageName: String, timeoutMs: Long = 5_000L): Boolean = runCatching {
        val cmd = buildKeepAliveShellCommand(pid, packageName)
        val process = ProcessBuilder("su", "-c", cmd)
            .redirectErrorStream(true)
            .start()
        runCatching { process.outputStream.close() }
        runCatching { process.inputStream.close() }
        val waiter = Thread({ runCatching { process.waitFor() } }, "su-waiter").apply {
            isDaemon = true
            start()
        }
        waiter.join(timeoutMs.coerceAtLeast(1L))
        val finished = !waiter.isAlive
        if (!finished) {
            runCatching { process.destroy() }
            return@runCatching false
        }
        process.exitValue() == 0
    }.getOrDefault(false)
}
