package com.torrclient.rs.core.intent

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import com.torrclient.rs.core.network.UploadTorrentFile
import com.torrclient.rs.core.network.dto.TorrentStatus
import com.torrclient.rs.core.player.LocalServerController
import com.torrclient.rs.core.profiles.ActiveProfileProvider
import com.torrclient.rs.data.repository.TorrentRepository
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.URLDecoder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class IncomingTorrentRequest(
    val uriString: String,
    val scheme: String,
    val title: String = "",
    val poster: String = "",
    val category: String = "",
    val data: String = "",
    val fileIndex: Int? = null,
)

private val SUPPORTED_SCHEMES = setOf("magnet", "content", "file", "http", "https")

internal fun parseIncomingTorrentData(
    action: String?,
    uriString: String?,
    extrasTitle: String? = null,
    extrasPoster: String? = null,
    extrasCategory: String? = null,
    extrasData: String? = null,
    extrasFileIndex: Int? = null,
): IncomingTorrentRequest? {
    if (action != Intent.ACTION_VIEW) return null
    val trimmedUri = uriString?.trim().orEmpty()
    if (trimmedUri.isEmpty() || !trimmedUri.contains(':')) return null

    val scheme = trimmedUri.substringBefore(':').lowercase()
    if (scheme !in SUPPORTED_SCHEMES) return null

    val rawTitle = extrasTitle?.trim().orEmpty()
    val resolvedTitle = if (rawTitle.isNotEmpty()) {
        rawTitle
    } else if (scheme == "magnet") {
        extractMagnetDisplayName(trimmedUri).orEmpty()
    } else {
        ""
    }

    return IncomingTorrentRequest(
        uriString = trimmedUri,
        scheme = scheme,
        title = resolvedTitle,
        poster = extrasPoster?.trim().orEmpty(),
        category = extrasCategory?.trim().orEmpty(),
        data = extrasData?.trim().orEmpty(),
        fileIndex = extrasFileIndex?.takeIf { it > 0 },
    )
}

private fun extractMagnetDisplayName(magnetUri: String): String? {
    val query = magnetUri.substringAfter('?', "")
    if (query.isBlank()) return null
    for (part in query.split('&')) {
        val eqIdx = part.indexOf('=')
        if (eqIdx <= 0) continue
        val key = part.substring(0, eqIdx)
        if (!key.equals("dn", ignoreCase = true)) continue
        val encoded = part.substring(eqIdx + 1)
        if (encoded.isBlank()) continue
        val decoded = runCatching { URLDecoder.decode(encoded, "UTF-8") }.getOrElse { encoded }
        if (decoded.isNotBlank()) return decoded.trim()
    }
    return null
}

sealed interface IncomingLinkResult {
    data object Ignored : IncomingLinkResult
    data class Added(val torrents: List<TorrentStatus>) : IncomingLinkResult
    data class Failed(val message: String) : IncomingLinkResult
}

class IncomingLinkHandler(
    private val context: Context,
    private val profileProvider: ActiveProfileProvider,
    private val localServerController: LocalServerController,
    private val repository: TorrentRepository,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    fun parseIntent(intent: Intent?): IncomingTorrentRequest? {
        if (intent == null) return null
        return parseIncomingTorrentData(
            action = intent.action,
            uriString = intent.dataString ?: intent.data?.toString(),
            extrasTitle = intent.getStringExtra("title") ?: intent.getStringExtra("Title"),
            extrasPoster = intent.getStringExtra("poster") ?: intent.getStringExtra("Poster"),
            extrasCategory = intent.getStringExtra("category") ?: intent.getStringExtra("Category"),
            extrasData = intent.getStringExtra("data") ?: intent.getStringExtra("Data"),
            extrasFileIndex = readIntExtra(intent, "file_index", "id", "index"),
        )
    }

    suspend fun submitRequest(
        request: IncomingTorrentRequest,
        saveToDb: Boolean,
    ): IncomingLinkResult = try {
        ensureActiveServerReady()
        when (request.scheme) {
            "magnet", "http", "https" -> {
                val added = repository.addMagnet(
                    link = request.uriString,
                    title = request.title,
                    poster = request.poster,
                    category = request.category,
                    data = request.data,
                    saveToDb = saveToDb,
                )
                IncomingLinkResult.Added(listOf(added))
            }
            "content", "file" -> {
                val uri = Uri.parse(request.uriString)
                val (fileName, bytes) = readTorrentBytes(uri)
                val added = repository.uploadTorrents(
                    files = listOf(UploadTorrentFile(fileName, bytes)),
                    save = saveToDb,
                    title = request.title,
                    category = request.category,
                    poster = request.poster,
                    data = request.data,
                )
                IncomingLinkResult.Added(added)
            }
            else -> IncomingLinkResult.Ignored
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (ex: Throwable) {
        IncomingLinkResult.Failed(ex.message ?: "Не удалось добавить торрент")
    }

    suspend fun handleIntent(intent: Intent?): IncomingLinkResult {
        if (intent == null || intent.action != Intent.ACTION_VIEW) {
            return IncomingLinkResult.Ignored
        }
        val uri = intent.data ?: return IncomingLinkResult.Ignored
        return handleUri(uri)
    }

    suspend fun handleUri(uri: Uri): IncomingLinkResult {
        val scheme = uri.scheme?.lowercase().orEmpty()
        return when (scheme) {
            "magnet" -> addMagnetLink(uri.toString())
            "content", "file" -> uploadTorrentUri(uri)
            else -> IncomingLinkResult.Ignored
        }
    }

    suspend fun addMagnetLink(link: String): IncomingLinkResult {
        val trimmed = link.trim()
        if (!trimmed.startsWith("magnet:", ignoreCase = true)) {
            return IncomingLinkResult.Failed("Некорректная magnet-ссылка")
        }
        return try {
            ensureActiveServerReady()
            val added = repository.addMagnet(trimmed)
            IncomingLinkResult.Added(listOf(added))
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Throwable) {
            IncomingLinkResult.Failed(ex.message ?: "Не удалось добавить magnet")
        }
    }

    suspend fun uploadTorrentUri(uri: Uri): IncomingLinkResult {
        return try {
            ensureActiveServerReady()
            val (fileName, bytes) = readTorrentBytes(uri)
            val added = repository.uploadTorrents(listOf(UploadTorrentFile(fileName, bytes)))
            IncomingLinkResult.Added(added)
        } catch (ce: CancellationException) {
            throw ce
        } catch (ex: Throwable) {
            IncomingLinkResult.Failed(ex.message ?: "Не удалось загрузить .torrent")
        }
    }

    private fun readIntExtra(intent: Intent, vararg keys: String): Int? {
        val extras = intent.extras ?: return null
        for (key in keys) {
            val raw = extras.get(key) ?: continue
            val parsed = when (raw) {
                is Number -> raw.toInt()
                is String -> raw.trim().toIntOrNull()
                else -> null
            }
            if (parsed != null && parsed > 0) return parsed
        }
        return null
    }

    private suspend fun ensureActiveServerReady() {
        val profile = profileProvider.awaitActive().profile
        if (profile.isLocal) {
            val ready = localServerController.ensureRunningAndReady(profile.url)
            if (!ready) {
                throw IOException("Локальный TorrServer не запустился вовремя")
            }
        }
    }

    private suspend fun readTorrentBytes(uri: Uri): Pair<String, ByteArray> = withContext(ioDispatcher) {
        val resolver = context.contentResolver
        val fileName = queryDisplayName(resolver, uri) ?: "upload.torrent"
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > MAX_UPLOAD_BYTES) {
                    throw IOException("Размер .torrent превышает лимит 32 MiB")
                }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: throw IOException("Не удалось прочитать файл .torrent")
        fileName to bytes
    }

    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
        if (uri.scheme == "file") return uri.lastPathSegment
        return runCatching {
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    companion object {
        const val MAX_UPLOAD_BYTES = 32L * 1024L * 1024L

        fun extractMagnetFromText(text: String?): String? {
            if (text.isNullOrBlank()) return null
            val match = Regex("magnet:\\?[^\\s\"'<>]+", RegexOption.IGNORE_CASE).find(text)
            return match?.value
        }
    }
}
