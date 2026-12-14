package com.torrclient.rs.ui.common

data class CleanedTorrentTitle(
    val displayTitle: String,
    val badges: List<String>,
    val primaryResolutionBadge: String?,
)

object TorrentTitleCleaner {

    private val EXT_REGEX = Regex("\\.(mkv|mp4|avi|mov|ts|m2ts|wmv|webm)$", RegexOption.IGNORE_CASE)
    private val GROUP_TAIL_REGEX = Regex("-[A-Za-z0-9]{2,15}$")
    private val EMPTY_BRACKETS_REGEX = Regex("\\(\\s*\\)|\\[\\s*\\]")
    private val MULTI_PIPE_REGEX = Regex("\\|(?:\\s*\\|)+")
    private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

    private val RES_4K_REGEX = Regex("\\b(2160p|4k|uhd)\\b", RegexOption.IGNORE_CASE)
    private val RES_1080P_REGEX = Regex("\\b1080p\\b", RegexOption.IGNORE_CASE)
    private val RES_720P_REGEX = Regex("\\b720p\\b", RegexOption.IGNORE_CASE)
    private val DV_REGEX = Regex("\\b(dolby\\s*vision|dovi|dv)\\b", RegexOption.IGNORE_CASE)
    private val HDR_REGEX = Regex("\\b(hdr10\\+|hdr10|hdr)\\b", RegexOption.IGNORE_CASE)
    private val HEVC_REGEX = Regex("\\b(hevc|h\\s*265|x265)\\b", RegexOption.IGNORE_CASE)
    private val AV1_REGEX = Regex("\\bav1\\b", RegexOption.IGNORE_CASE)

    private val TECH_TOKENS = Regex(
        """(?i)(?:^|[\s.\-_(\[])(?:2160p|1080p|720p|480p|4k|uhd|bdremux|remux|bluray|blu-ray|bdrip|web-dl|webdl|webrip|hdtv|dvdrip|hdr10\+|hdr10|hdr|dolby[\s._-]?vision|dovi|dv|hevc|h\.?265|x265|h\.?264|x264|av1|ddp5\.1|ddp\d\.\d|dd5\.1|eac3|ac3|dts-hd|dts|truehd|atmos|aac|flac|imax|10bit|8bit|atvp|amzn|nf|dsnp|hmax|rus|eng|sub)(?=$|[\s.\-_)\]])""",
    )

    fun clean(rawTitle: String, fallbackName: String = "", filePaths: List<String> = emptyList()): CleanedTorrentTitle {
        val badgeSource = listOf(rawTitle, fallbackName, filePaths.firstOrNull().orEmpty())
            .filter { it.isNotBlank() }
            .joinToString(" ")
        val badges = extractBadges(badgeSource)
        val primaryRes = badges.firstOrNull { it == "4K" || it == "1080p" || it == "720p" }

        val source = rawTitle.ifBlank { fallbackName }.trim()
        val display = cleanString(source)
        return CleanedTorrentTitle(
            displayTitle = display,
            badges = badges,
            primaryResolutionBadge = primaryRes,
        )
    }

    fun cleanFileName(path: String): String {
        val base = path.substringAfterLast('/').substringAfterLast('\\')
        return cleanString(base)
    }

    fun extractBadges(text: String): List<String> {
        if (text.isBlank()) return emptyList()
        val normalized = text.replace('.', ' ').replace('_', ' ')
        val out = mutableListOf<String>()

        when {
            RES_4K_REGEX.containsMatchIn(normalized) -> out.add("4K")
            RES_1080P_REGEX.containsMatchIn(normalized) -> out.add("1080p")
            RES_720P_REGEX.containsMatchIn(normalized) -> out.add("720p")
        }
        if (DV_REGEX.containsMatchIn(normalized)) {
            out.add("DV")
        }
        if (HDR_REGEX.containsMatchIn(normalized)) {
            out.add("HDR")
        }
        if (HEVC_REGEX.containsMatchIn(normalized)) {
            out.add("HEVC")
        } else if (AV1_REGEX.containsMatchIn(normalized)) {
            out.add("AV1")
        }
        return out
    }

    private fun cleanString(input: String): String {
        if (input.isBlank()) return "Без названия"
        var s = EXT_REGEX.replace(input.trim(), "")
        s = MULTI_PIPE_REGEX.replace(s, "|")
        val pipeIdx = s.indexOf('|')
        if (pipeIdx >= 0) {
            val beforePipe = s.substring(0, pipeIdx)
            if (beforePipe.isNotBlank()) {
                s = beforePipe
            }
        }
        s = GROUP_TAIL_REGEX.replace(s.trim(), "")
        s = TECH_TOKENS.replace(s, " ")
        s = s.replace('.', ' ').replace('_', ' ')
        s = EMPTY_BRACKETS_REGEX.replace(s, " ")
        s = MULTI_PIPE_REGEX.replace(s, "|")
        s = MULTI_SPACE_REGEX.replace(s, " ").trim(' ', '-', '|', ':', ',')
        return s.ifBlank {
            EXT_REGEX.replace(input.trim(), "").replace('.', ' ').replace('_', ' ').trim(' ', '-', '|', ':', ',')
                .ifBlank { "Без названия" }
        }
    }
}
