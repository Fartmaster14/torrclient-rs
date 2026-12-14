package com.torrclient.rs.ui.common

object BtSetsOptions {
    private const val MIB = 1024L * 1024L

    val cacheSizePresets: List<Long> = listOf(
        32L * MIB,
        64L * MIB,
        128L * MIB,
        256L * MIB,
        512L * MIB,
        1024L * MIB,
        2048L * MIB,
    )

    val readAheadPresets: List<Int> = listOf(50, 75, 90, 95, 100)
    val preloadCachePresets: List<Int> = listOf(0, 25, 50, 75, 100)
    val connectionsPresets: List<Int> = listOf(15, 25, 50, 100, 200)
    val downloadRatePresetsKbps: List<Int> = listOf(0, 5120, 10240, 25600, 51200)
    val uploadRatePresetsKbps: List<Int> = listOf(0, 1024, 5120, 10240, 25600)
    val disconnectTimeoutPresets: List<Int> = listOf(15, 30, 60, 120, 300)

    fun <T : Comparable<T>> nextPreset(current: T, presets: List<T>): T {
        if (presets.isEmpty()) return current
        val exactIdx = presets.indexOf(current)
        if (exactIdx >= 0) {
            return presets[(exactIdx + 1) % presets.size]
        }
        return presets.firstOrNull { it > current } ?: presets.first()
    }

    fun retrackersLabel(mode: Int): String = when (mode) {
        0 -> "Не добавлять"
        1 -> "Добавить"
        2 -> "Удалить"
        3 -> "Заменить"
        else -> "Режим $mode"
    }

    fun rateLimitLabel(kbps: Int): String =
        if (kbps <= 0) "Без лимита" else "${kbps / 1024} МБ/с"
}
