package com.torrclient.rs.core.player

import com.torrclient.rs.core.network.dto.TorrentFileStat
import com.torrclient.rs.ui.common.BtSetsOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamUrlBuilderTest {

    @Test
    fun `builds stream play preload and playlist URLs with encoded filename and play flag`() {
        val streamUrl = StreamUrlBuilder.buildStreamUrl(
            baseUrl = "http://127.0.0.1:8090/",
            hash = "abc123",
            fileId = 4,
            filePath = "Season 1/Severance S01E04.mkv",
        )
        assertEquals(
            "http://127.0.0.1:8090/stream/Severance%20S01E04.mkv?link=abc123&index=4&play",
            streamUrl,
        )

        assertEquals(
            "http://127.0.0.1:8090/play/abc123/4",
            StreamUrlBuilder.buildPlayUrl("http://127.0.0.1:8090", "abc123", 4),
        )
        assertEquals(
            "http://127.0.0.1:8090/stream?link=abc123&index=4&preload",
            StreamUrlBuilder.buildPreloadUrl("http://127.0.0.1:8090", "abc123", 4),
        )
        assertEquals(
            "http://127.0.0.1:8090/playlist?hash=abc123&fromlast",
            StreamUrlBuilder.buildPlaylistUrl("http://127.0.0.1:8090", "abc123", fromLast = true),
        )
    }

    @Test
    fun `buildKodiPlaylistUrl encodes spaces and Russian titles with m3u suffix and index`() {
        assertEquals(
            "http://127.0.0.1:8090/playlist/Dune%20Part%20Two.m3u?hash=h1&index=2",
            StreamUrlBuilder.buildKodiPlaylistUrl(
                baseUrl = "http://127.0.0.1:8090/",
                hash = "h1",
                fileId = 2,
                torrentName = "Dune Part Two.m3u",
            ),
        )

        val ruUrl = StreamUrlBuilder.buildKodiPlaylistUrl(
            baseUrl = "http://127.0.0.1:8090",
            hash = "h2",
            fileId = 1,
            torrentName = "Разделение Сезон 1",
        )
        assertEquals(
            "http://127.0.0.1:8090/playlist/%D0%A0%D0%B0%D0%B7%D0%B4%D0%B5%D0%BB%D0%B5%D0%BD%D0%B8%D0%B5%20%D0%A1%D0%B5%D0%B7%D0%BE%D0%BD%201.m3u?hash=h2&index=1",
            ruUrl,
        )

        assertEquals(
            "http://127.0.0.1:8090/playlist/h3.m3u?hash=h3&index=3",
            StreamUrlBuilder.buildKodiPlaylistUrl(
                baseUrl = "http://127.0.0.1:8090",
                hash = "h3",
                fileId = 3,
                torrentName = "   ",
            ),
        )
    }

    @Test
    fun `KodiPlaybackSelector picks playlist only for enabled Kodi with multi-video or external subtitles`() {
        val multiVideo = listOf(
            TorrentFileStat(1, "S01E01.mkv", 100L),
            TorrentFileStat(2, "S01E02.mp4", 100L),
        )
        val singleVideoWithSrt = listOf(
            TorrentFileStat(1, "Movie.mkv", 100L),
            TorrentFileStat(2, "Movie.ru.srt", 10L),
        )
        val singleVideoWithAss = listOf(
            TorrentFileStat(1, "Anime.mkv", 100L),
            TorrentFileStat(2, "subs/Anime.ASS", 10L),
        )
        val singleVideoWithNfo = listOf(
            TorrentFileStat(1, "Movie.mkv", 100L),
            TorrentFileStat(2, "Movie.nfo", 5L),
        )

        assertTrue(KodiPlaybackSelector.shouldUseKodiPlaylist(PlayerTarget.KODI, true, multiVideo))
        assertTrue(KodiPlaybackSelector.shouldUseKodiPlaylist(PlayerTarget.KODI, true, singleVideoWithSrt))
        assertTrue(KodiPlaybackSelector.shouldUseKodiPlaylist(PlayerTarget.KODI, true, singleVideoWithAss))
        assertFalse(KodiPlaybackSelector.shouldUseKodiPlaylist(PlayerTarget.KODI, true, singleVideoWithNfo))
        assertFalse(KodiPlaybackSelector.shouldUseKodiPlaylist(PlayerTarget.KODI, false, multiVideo))
        assertFalse(KodiPlaybackSelector.shouldUseKodiPlaylist(PlayerTarget.VIMU, true, multiVideo))
        assertFalse(KodiPlaybackSelector.shouldUseKodiPlaylist(PlayerTarget.SYSTEM, true, singleVideoWithSrt))
    }

    @Test
    fun `BtSetsOptions nextPreset wraps around and formats labels`() {
        assertEquals(
            64L * 1024L * 1024L,
            BtSetsOptions.nextPreset(32L * 1024L * 1024L, BtSetsOptions.cacheSizePresets),
        )
        assertEquals(
            32L * 1024L * 1024L,
            BtSetsOptions.nextPreset(2048L * 1024L * 1024L, BtSetsOptions.cacheSizePresets),
        )
        assertEquals(
            128L * 1024L * 1024L,
            BtSetsOptions.nextPreset(96L * 1024L * 1024L, BtSetsOptions.cacheSizePresets),
        )
        assertEquals(50, BtSetsOptions.nextPreset(100, BtSetsOptions.readAheadPresets))

        assertEquals("Не добавлять", BtSetsOptions.retrackersLabel(0))
        assertEquals("Добавить", BtSetsOptions.retrackersLabel(1))
        assertEquals("Удалить", BtSetsOptions.retrackersLabel(2))
        assertEquals("Заменить", BtSetsOptions.retrackersLabel(3))

        assertEquals("Без лимита", BtSetsOptions.rateLimitLabel(0))
        assertEquals("5 МБ/с", BtSetsOptions.rateLimitLabel(5120))
        assertEquals("25 МБ/с", BtSetsOptions.rateLimitLabel(25600))
    }
}
