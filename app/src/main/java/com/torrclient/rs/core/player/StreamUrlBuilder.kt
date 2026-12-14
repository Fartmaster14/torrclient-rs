package com.torrclient.rs.core.player

import java.net.URLEncoder
import java.nio.charset.StandardCharsets

object StreamUrlBuilder {

    fun buildStreamUrl(
        baseUrl: String,
        hash: String,
        fileId: Int,
        filePath: String,
    ): String {
        val cleanBase = baseUrl.trimEnd('/')
        val rawName = filePath.substringAfterLast('/').ifBlank { "video.mkv" }
        val encodedName = URLEncoder.encode(rawName, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "$cleanBase/stream/$encodedName?link=$hash&index=$fileId&play"
    }

    fun buildPlayUrl(
        baseUrl: String,
        hash: String,
        fileId: Int,
    ): String = "${baseUrl.trimEnd('/')}/play/$hash/$fileId"

    fun buildPreloadUrl(
        baseUrl: String,
        hash: String,
        fileId: Int,
    ): String = "${baseUrl.trimEnd('/')}/stream?link=$hash&index=$fileId&preload"

    fun buildPlaylistUrl(
        baseUrl: String,
        hash: String,
        fromLast: Boolean = true,
    ): String {
        val suffix = if (fromLast) "&fromlast" else ""
        return "${baseUrl.trimEnd('/')}/playlist?hash=$hash$suffix"
    }

    fun buildKodiPlaylistUrl(
        baseUrl: String,
        hash: String,
        fileId: Int,
        torrentName: String,
    ): String {
        val cleanBase = baseUrl.trimEnd('/')
        val cleanName = torrentName.trim().removeSuffix(".m3u").ifBlank { hash }
        val encoded = URLEncoder.encode(cleanName, StandardCharsets.UTF_8.name())
            .replace("+", "%20")
        return "$cleanBase/playlist/$encoded.m3u?hash=$hash&index=$fileId"
    }

    fun buildAllPlaylistUrl(baseUrl: String): String =
        "${baseUrl.trimEnd('/')}/playlistall/all.m3u"
}
