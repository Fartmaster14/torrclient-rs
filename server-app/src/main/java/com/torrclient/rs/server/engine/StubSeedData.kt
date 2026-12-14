package com.torrclient.rs.server.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

internal data class StubFile(
    val id: Int,
    val path: String,
    val length: Long,
)

internal data class StubTorrent(
    val hash: String,
    var title: String,
    var name: String,
    var category: String,
    var poster: String,
    var data: String,
    val timestamp: Long,
    var stat: Int,
    var statString: String,
    val torrentSize: Long,
    var loadedSize: Long,
    var preloadSize: Long,
    var preloadedBytes: Long,
    var downloadSpeed: Double,
    var uploadSpeed: Double,
    var totalPeers: Int,
    var pendingPeers: Int,
    var activePeers: Int,
    var connectedSeeders: Int,
    var halfOpenPeers: Int,
    val files: List<StubFile>,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("hash", hash)
        if (title.isNotEmpty()) put("title", title)
        if (name.isNotEmpty()) put("name", name)
        if (category.isNotEmpty()) put("category", category)
        if (poster.isNotEmpty()) put("poster", poster)
        if (data.isNotEmpty()) put("data", data)
        if (timestamp != 0L) put("timestamp", timestamp)
        if (stat != 0) put("stat", stat)
        if (statString.isNotEmpty()) put("stat_string", statString)
        if (torrentSize != 0L) put("torrent_size", torrentSize)
        if (loadedSize != 0L) put("loaded_size", loadedSize)
        if (preloadSize != 0L) put("preload_size", preloadSize)
        if (preloadedBytes != 0L) put("preloaded_bytes", preloadedBytes)
        if (downloadSpeed != 0.0) put("download_speed", downloadSpeed)
        if (uploadSpeed != 0.0) put("upload_speed", uploadSpeed)
        if (totalPeers != 0) put("total_peers", totalPeers)
        if (pendingPeers != 0) put("pending_peers", pendingPeers)
        if (activePeers != 0) put("active_peers", activePeers)
        if (connectedSeeders != 0) put("connected_seeders", connectedSeeders)
        if (halfOpenPeers != 0) put("half_open_peers", halfOpenPeers)
        if (files.isNotEmpty()) {
            put("file_stats", buildJsonArray {
                files.forEach { f ->
                    add(buildJsonObject {
                        put("id", f.id)
                        put("path", f.path)
                        put("length", f.length)
                    })
                }
            })
        }
    }
}

internal data class StubViewed(
    val hash: String,
    val fileIndex: Int,
    val timecode: Double,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("hash", hash)
        put("file_index", fileIndex)
        put("timecode", timecode)
    }
}

internal object StubSeedData {
    private const val SERIES_HASH = "3c8e7f1a2b4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f"

    fun initialTorrents(): LinkedHashMap<String, StubTorrent> {
        val list = listOf(
            StubTorrent(
                hash = "1a2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f9a0b",
                title = "Dune: Part Two (2024)",
                name = "Dune.Part.Two.2024.2160p.WEB-DL.HDR.HEVC.DDP5.1.mkv",
                category = "movies",
                poster = "https://image.tmdb.org/t/p/w500/1pdfLvkbY9ohJlCjQH2CZjjYVvJ.jpg",
                data = "",
                timestamp = 1_733_500_000L,
                stat = 3,
                statString = "Torrent working",
                torrentSize = 18_450_000_000L,
                loadedSize = 268_435_456L,
                preloadSize = 67_108_864L,
                preloadedBytes = 67_108_864L,
                downloadSpeed = 12_500_000.0,
                uploadSpeed = 1_200_000.0,
                totalPeers = 42,
                pendingPeers = 4,
                activePeers = 18,
                connectedSeeders = 14,
                halfOpenPeers = 2,
                files = listOf(StubFile(1, "Dune.Part.Two.2024.2160p.WEB-DL.HDR.HEVC.mkv", 18_450_000_000L)),
            ),
            StubTorrent(
                hash = "2b3c4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f9a0b1c",
                title = "Blade Runner 2049 (2017)",
                name = "Blade.Runner.2049.2017.1080p.BDRemux.HEVC.mkv",
                category = "movies",
                poster = "",
                data = "",
                timestamp = 1_733_400_000L,
                stat = 5,
                statString = "Torrent in db",
                torrentSize = 32_100_000_000L,
                loadedSize = 0L,
                preloadSize = 0L,
                preloadedBytes = 0L,
                downloadSpeed = 0.0,
                uploadSpeed = 0.0,
                totalPeers = 0,
                pendingPeers = 0,
                activePeers = 0,
                connectedSeeders = 0,
                halfOpenPeers = 0,
                files = listOf(StubFile(1, "Blade.Runner.2049.2017.1080p.BDRemux.HEVC.mkv", 32_100_000_000L)),
            ),
            StubTorrent(
                hash = SERIES_HASH,
                title = "Severance (Season 1)",
                name = "Severance.S01.1080p.ATVP.WEB-DL.DDP5.1.H264",
                category = "series",
                poster = "https://image.tmdb.org/t/p/w500/lFf6LLrQjYldcZItzOkGmMMigP7.jpg",
                data = "",
                timestamp = 1_733_450_000L,
                stat = 3,
                statString = "Torrent working",
                torrentSize = 24_000_000_000L,
                loadedSize = 134_217_728L,
                preloadSize = 33_554_432L,
                preloadedBytes = 33_554_432L,
                downloadSpeed = 6_400_000.0,
                uploadSpeed = 450_000.0,
                totalPeers = 27,
                pendingPeers = 2,
                activePeers = 11,
                connectedSeeders = 9,
                halfOpenPeers = 1,
                files = (1..10).map { ep ->
                    val num = ep.toString().padStart(2, '0')
                    StubFile(ep, "Severance.S01E$num.1080p.ATVP.WEB-DL.mkv", 2_400_000_000L)
                },
            ),
            StubTorrent(
                hash = "4d5e6f7a8b9c0d1e2f3a4b5c6d7e8f9a0b1c2d3e",
                title = "The Matrix (1999)",
                name = "The.Matrix.1999.2160p.DV.HEVC.mkv",
                category = "movies",
                poster = "",
                data = "",
                timestamp = 1_733_300_000L,
                stat = 3,
                statString = "Torrent working",
                torrentSize = 21_500_000_000L,
                loadedSize = 67_108_864L,
                preloadSize = 33_554_432L,
                preloadedBytes = 33_554_432L,
                downloadSpeed = 4_100_000.0,
                uploadSpeed = 300_000.0,
                totalPeers = 19,
                pendingPeers = 1,
                activePeers = 8,
                connectedSeeders = 6,
                halfOpenPeers = 1,
                files = listOf(StubFile(1, "The.Matrix.1999.2160p.DV.HEVC.mkv", 21_500_000_000L)),
            ),
            StubTorrent(
                hash = "5e6f7a8b9c0d1e2f3a4b5c6d7e8f9a0b1c2d3e4f",
                title = "Interstellar (2014)",
                name = "Interstellar.2014.IMAX.2160p.BDRip.HEVC.mkv",
                category = "movies",
                poster = "https://image.tmdb.org/t/p/w500/gEU2QniE6E77NI6lCU6MxlNBvIx.jpg",
                data = "",
                timestamp = 1_733_200_000L,
                stat = 5,
                statString = "Torrent in db",
                torrentSize = 26_800_000_000L,
                loadedSize = 0L,
                preloadSize = 0L,
                preloadedBytes = 0L,
                downloadSpeed = 0.0,
                uploadSpeed = 0.0,
                totalPeers = 0,
                pendingPeers = 0,
                activePeers = 0,
                connectedSeeders = 0,
                halfOpenPeers = 0,
                files = listOf(StubFile(1, "Interstellar.2014.IMAX.2160p.BDRip.HEVC.mkv", 26_800_000_000L)),
            ),
            StubTorrent(
                hash = "6f7a8b9c0d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a",
                title = "Planet Earth III",
                name = "Planet.Earth.III.S01.1080p.WEB-DL",
                category = "series",
                poster = "",
                data = "",
                timestamp = 1_733_100_000L,
                stat = 2,
                statString = "Torrent preload",
                torrentSize = 9_600_000_000L,
                loadedSize = 18_000_000L,
                preloadSize = 33_554_432L,
                preloadedBytes = 18_000_000L,
                downloadSpeed = 5_200_000.0,
                uploadSpeed = 120_000.0,
                totalPeers = 14,
                pendingPeers = 2,
                activePeers = 6,
                connectedSeeders = 5,
                halfOpenPeers = 1,
                files = (1..3).map { ep ->
                    StubFile(ep, "Planet.Earth.III.S01E0$ep.1080p.WEB-DL.mkv", 3_200_000_000L)
                },
            ),
            StubTorrent(
                hash = "7a8b9c0d1e2f3a4b5c6d7e8f9a0b1c2d3e4f5a6b",
                title = "Oppenheimer (2023)",
                name = "Oppenheimer.2023.2160p.UHD.BluRay.HDR10.mkv",
                category = "movies",
                poster = "https://image.tmdb.org/t/p/w500/8Gxv8gSFCU0XGDykEGv7zR1n2ua.jpg",
                data = "",
                timestamp = 1_733_000_000L,
                stat = 3,
                statString = "Torrent working",
                torrentSize = 29_400_000_000L,
                loadedSize = 100_663_296L,
                preloadSize = 67_108_864L,
                preloadedBytes = 67_108_864L,
                downloadSpeed = 9_800_000.0,
                uploadSpeed = 800_000.0,
                totalPeers = 31,
                pendingPeers = 3,
                activePeers = 12,
                connectedSeeders = 10,
                halfOpenPeers = 2,
                files = listOf(StubFile(1, "Oppenheimer.2023.2160p.UHD.BluRay.HDR10.mkv", 29_400_000_000L)),
            ),
        )
        return LinkedHashMap<String, StubTorrent>().apply {
            list.forEach { put(it.hash, it) }
        }
    }

    fun initialViewed(): MutableList<StubViewed> = mutableListOf(
        StubViewed(SERIES_HASH, fileIndex = 1, timecode = 0.0),
        StubViewed(SERIES_HASH, fileIndex = 2, timecode = 0.0),
        StubViewed(SERIES_HASH, fileIndex = 3, timecode = 0.0),
        StubViewed(SERIES_HASH, fileIndex = 4, timecode = 1420.5),
    )

    fun defaultSettings(): JsonObject = buildJsonObject {
        put("CacheSize", 67_108_864L)
        put("ReaderReadAHead", 95)
        put("PreloadCache", 50)
        put("UseDisk", false)
        put("TorrentsSavePath", "")
        put("RemoveCacheOnDrop", false)
        put("RetrackersMode", 1)
        put("TorrentDisconnectTimeout", 30)
        put("ConnectionsLimit", 25)
        put("DownloadRateLimit", 0)
        put("UploadRateLimit", 0)
        put("DisableDHT", false)
        put("DisableUPNP", false)
        put("DisablePEX", false)
        put("DisableUpload", false)
        put("DisableTCP", false)
        put("DisableUTP", false)
        put("EnableIPv6", false)
        put("ForceEncrypt", false)
        put("TrackTimecode", true)
        put("TorrServeCompat", true)
        put("SslPort", 8091)
        put("TorznabUrls", JsonArray(emptyList()))
    }
}
