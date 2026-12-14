package com.torrclient.rs.ui.common

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TorrentTitleCleanerTest {

    @Test
    fun `extracts 4K DV HDR HEVC badges and cleans tracker tail`() {
        val result = TorrentTitleCleaner.clean(
            rawTitle = "",
            fallbackName = "Dune.Part.Two.2024.2160p.WEB-DL.Dolby.Vision.HDR10.HEVC.DDP5.1-GROUP.mkv",
        )
        assertEquals("Dune Part Two 2024", result.displayTitle)
        assertEquals("4K", result.primaryBadgeOrNull())
        assertEquals(listOf("4K", "DV", "HDR", "HEVC"), result.badges)
    }

    @Test
    fun `extracts 1080p badge and cleans episode filename`() {
        val cleaned = TorrentTitleCleaner.cleanFileName("Severance.S01E04.1080p.ATVP.WEB-DL.x264.mkv")
        assertEquals("Severance S01E04", cleaned)

        val badges = TorrentTitleCleaner.extractBadges("Blade_Runner_2049_1080p_BDRemux_x265")
        assertEquals(listOf("1080p", "HEVC"), badges)
    }

    @Test
    fun `strips tracker pipe metadata while keeping badges after pipe`() {
        val result = TorrentTitleCleaner.clean(
            rawTitle = "Зверь / The Beast (2026) WEB-DL-HEVC 2160p | 4K | HDR | D, P | HDRezka Studio",
        )
        assertEquals("Зверь / The Beast (2026)", result.displayTitle)
        assertEquals(listOf("4K", "HDR", "HEVC"), result.badges)
    }

    @Test
    fun `formatters convert bytesPerSec to MB_s and format durations`() {
        assertEquals("10.0 MB/s", Formatters.formatSpeed(10.0 * 1024.0 * 1024.0))
        assertEquals("512 KB/s", Formatters.formatSpeed(512.0 * 1024.0))
        assertEquals("0.0 MB/s", Formatters.formatSpeed(0.0))
        assertEquals("23:40", Formatters.formatDuration(1420.5))
        assertEquals("1:01:05", Formatters.formatDuration(3665.0))
        assertTrue(Formatters.formatBytes(18_450_000_000L).endsWith("GB"))
    }

    private fun CleanedTorrentTitle.primaryBadgeOrNull(): String? = primaryResolutionBadge
}
