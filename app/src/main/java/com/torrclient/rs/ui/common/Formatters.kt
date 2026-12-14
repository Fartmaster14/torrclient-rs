package com.torrclient.rs.ui.common

import com.torrclient.rs.core.network.dto.TorrentStat
import java.util.Locale

object Formatters {

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "—"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        val tb = gb * 1024.0
        return when {
            bytes >= tb -> String.format(Locale.US, "%.2f TB", bytes / tb)
            bytes >= gb -> String.format(Locale.US, "%.1f GB", bytes / gb)
            bytes >= mb -> String.format(Locale.US, "%.0f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    /**
     * Formats TorrServer speed (`download_speed` / `upload_speed`, strictly bytes/sec).
     */
    fun formatSpeed(bytesPerSec: Double): String {
        if (bytesPerSec <= 0.0) return "0.0 MB/s"
        val mbPerSec = bytesPerSec / (1024.0 * 1024.0)
        return if (mbPerSec >= 1.0) {
            String.format(Locale.US, "%.1f MB/s", mbPerSec)
        } else {
            val kbPerSec = bytesPerSec / 1024.0
            String.format(Locale.US, "%.0f KB/s", kbPerSec)
        }
    }

    fun formatDuration(seconds: Double): String {
        val total = seconds.toLong().coerceAtLeast(0L)
        if (total <= 0L) return ""
        val h = total / 3600L
        val m = (total % 3600L) / 60L
        val s = total % 60L
        return if (h > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", h, m, s)
        } else {
            String.format(Locale.US, "%d:%02d", m, s)
        }
    }

    fun formatStatLabel(stat: Int): String = when (stat) {
        TorrentStat.ADDED -> "Добавлен"
        TorrentStat.GETTING_INFO -> "Метаданные"
        TorrentStat.PRELOAD -> "Буферизация"
        TorrentStat.WORKING -> "Активен"
        TorrentStat.CLOSED -> "Закрыт"
        TorrentStat.IN_DB -> "В базе"
        else -> "Неизвестно"
    }
}
