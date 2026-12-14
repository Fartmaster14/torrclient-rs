package com.torrclient.rs.core.network

import com.torrclient.rs.core.network.dto.ApiErrorDto
import com.torrclient.rs.core.network.dto.BTSetsDto
import com.torrclient.rs.core.network.dto.CacheStateDto
import com.torrclient.rs.core.network.dto.TorrServerJson
import com.torrclient.rs.core.network.dto.TorrentStatus
import com.torrclient.rs.core.network.dto.ViewedDto
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

class ApiException(
    val code: Int,
    val serverMessage: String,
) : IOException("HTTP $code: $serverMessage")

data class UploadTorrentFile(
    val fileName: String,
    val bytes: ByteArray,
)

class TorrServerApiClient(
    internal val client: OkHttpClient,
    internal val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    internal val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val settingsMutex = Mutex()

    suspend fun echo(): String = executeText(Request.Builder().url("$BASE/echo").get().build()).trim()

    suspend fun listTorrentsRaw(requestScope: ProfileRequestScope? = null): String =
        postJsonText("/torrents", buildJsonObject { put("action", "list") }, requestScope)

    suspend fun listTorrents(requestScope: ProfileRequestScope? = null): List<TorrentStatus> =
        TorrServerJson.decodeFromString(listTorrentsRaw(requestScope))

    suspend fun getTorrent(
        hash: String,
        requestScope: ProfileRequestScope? = null,
    ): TorrentStatus =
        postJsonDecode("/torrents", buildJsonObject {
            put("action", "get")
            put("hash", hash)
        }, requestScope)

    suspend fun addTorrent(
        link: String,
        title: String = "",
        poster: String = "",
        category: String = "",
        data: String = "",
        saveToDb: Boolean = true,
    ): TorrentStatus = postJsonDecode("/torrents", buildJsonObject {
        put("action", "add")
        put("link", link)
        if (title.isNotEmpty()) put("title", title)
        if (poster.isNotEmpty()) put("poster", poster)
        if (category.isNotEmpty()) put("category", category)
        if (data.isNotEmpty()) put("data", data)
        put("save_to_db", saveToDb)
    })

    suspend fun updateTorrent(
        hash: String,
        title: String? = null,
        poster: String? = null,
        category: String? = null,
        data: String? = null,
    ) {
        postJsonUnit("/torrents", buildJsonObject {
            put("action", "set")
            put("hash", hash)
            title?.let { put("title", it) }
            poster?.let { put("poster", it) }
            category?.let { put("category", it) }
            data?.let { put("data", it) }
        })
    }

    suspend fun removeTorrent(hash: String) {
        postJsonUnit("/torrents", buildJsonObject {
            put("action", "rem")
            put("hash", hash)
        })
    }

    suspend fun dropTorrent(hash: String) {
        postJsonUnit("/torrents", buildJsonObject {
            put("action", "drop")
            put("hash", hash)
        })
    }

    suspend fun wipeTorrents() {
        postJsonUnit("/torrents", buildJsonObject { put("action", "wipe") })
    }

    suspend fun uploadTorrents(
        files: List<UploadTorrentFile>,
        save: Boolean = true,
        title: String = "",
        category: String = "",
        poster: String = "",
        data: String = "",
    ): List<TorrentStatus> {
        require(files.isNotEmpty()) { "At least one .torrent file is required" }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            files.forEach { file ->
                addFormDataPart(
                    "file",
                    file.fileName,
                    file.bytes.toRequestBody("application/x-bittorrent".toMediaType()),
                )
            }
            addFormDataPart("save", save.toString())
            if (title.isNotEmpty()) addFormDataPart("title", title)
            if (category.isNotEmpty()) addFormDataPart("category", category)
            if (poster.isNotEmpty()) addFormDataPart("poster", poster)
            if (data.isNotEmpty()) addFormDataPart("data", data)
        }.build()

        val raw = executeText(Request.Builder().url("$BASE/torrent/upload").post(body).build())
        return parsePolymorphicUploadResponse(raw)
    }

    suspend fun listViewed(
        hash: String = "",
        requestScope: ProfileRequestScope? = null,
    ): List<ViewedDto> =
        postJsonDecode("/viewed", buildJsonObject {
            put("action", "list")
            put("hash", hash)
        }, requestScope)

    suspend fun setViewed(hash: String, fileIndex: Int, timecode: Double = 0.0) {
        postJsonUnit("/viewed", buildJsonObject {
            put("action", "set")
            put("hash", hash)
            put("file_index", fileIndex)
            put("timecode", timecode)
        })
    }

    suspend fun removeViewed(hash: String, fileIndex: Int = -1) {
        postJsonUnit("/viewed", buildJsonObject {
            put("action", "rem")
            put("hash", hash)
            put("file_index", fileIndex)
        })
    }

    suspend fun getCacheState(
        hash: String,
        requestScope: ProfileRequestScope? = null,
    ): CacheStateDto =
        postJsonDecode("/cache", buildJsonObject {
            put("action", "get")
            put("hash", hash)
        }, requestScope)

    private suspend fun getSettingsRawUnlocked(requestScope: ProfileRequestScope? = null): JsonObject {
        val raw = postJsonText("/settings", buildJsonObject { put("action", "get") }, requestScope)
        return TorrServerJson.parseToJsonElement(raw).jsonObject
    }

    suspend fun getSettingsRaw(requestScope: ProfileRequestScope? = null): JsonObject =
        settingsMutex.withLock { getSettingsRawUnlocked(requestScope) }

    suspend fun getSettings(requestScope: ProfileRequestScope? = null): BTSetsDto =
        TorrServerJson.decodeFromJsonElement(getSettingsRaw(requestScope))

    /**
     * Read-modify-write update: fetches full `BTSets`, merges modified keys while preserving
     * unknown fields, and posts `action: "set"`.
     */
    suspend fun updateSettings(
        requestScope: ProfileRequestScope? = null,
        mutator: (JsonObject) -> JsonObject,
    ) {
        settingsMutex.withLock {
            val current = getSettingsRawUnlocked(requestScope)
            val updated = mutator(current)
            postJsonUnit(
                "/settings",
                buildJsonObject {
                    put("action", "set")
                    put("sets", updated)
                },
                requestScope,
            )
        }
    }

    suspend fun updateSettings(
        patch: JsonObject,
        requestScope: ProfileRequestScope? = null,
    ) {
        updateSettings(requestScope) { current ->
            JsonObject(current + patch)
        }
    }

    suspend fun resetSettingsDefault(requestScope: ProfileRequestScope? = null) {
        settingsMutex.withLock {
            postJsonUnit("/settings", buildJsonObject { put("action", "def") }, requestScope)
        }
    }

    internal suspend inline fun <reified T> postJsonDecode(
        path: String,
        payload: JsonObject,
        requestScope: ProfileRequestScope? = null,
    ): T {
        val raw = postJsonText(path, payload, requestScope)
        return TorrServerJson.decodeFromString(raw)
    }

    internal suspend fun postJsonUnit(
        path: String,
        payload: JsonObject,
        requestScope: ProfileRequestScope? = null,
    ) {
        postJsonText(path, payload, requestScope)
    }

    internal suspend fun postJsonText(
        path: String,
        payload: JsonObject,
        requestScope: ProfileRequestScope? = null,
    ): String {
        val body = TorrServerJson.encodeToString(payload).toRequestBody(jsonMedia)
        val request = Request.Builder()
            .url("$BASE$path")
            .post(body)
            .apply {
                if (requestScope != null) {
                    tag(ProfileRequestScope::class.java, requestScope)
                }
            }
            .build()
        return executeText(request)
    }

    internal suspend fun executeText(request: Request, clientOverride: OkHttpClient = client): String =
        suspendCancellableCoroutine { cont ->
            val call = clientOverride.newCall(request)
            cont.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        response.use { resp ->
                            val text = resp.body?.string().orEmpty()
                            if (!resp.isSuccessful) {
                                if (cont.isActive) {
                                    cont.resumeWithException(
                                        ApiException(resp.code, parseErrorMessage(resp.code, text)),
                                    )
                                }
                            } else if (cont.isActive) {
                                cont.resume(text)
                            }
                        }
                    } catch (t: Throwable) {
                        if (cont.isActive) {
                            cont.resumeWithException(t)
                        }
                    }
                }
            })
        }

    internal fun parseErrorMessage(code: Int, rawBody: String): String {
        val parsed = runCatching {
            TorrServerJson.decodeFromString<ApiErrorDto>(rawBody).error
        }.getOrNull()?.takeIf { it.isNotBlank() }
        if (parsed != null) return parsed
        return when (code) {
            403 -> "Сервер в режиме только чтения или требуется Basic Auth для удалённого управления"
            401 -> "Требуется авторизация (401)"
            429 -> "Слишком много неудачных попыток авторизации (429)"
            else -> rawBody.ifBlank { "HTTP $code" }
        }
    }

    companion object {
        internal const val BASE = "http://torrserver.local"

        fun parsePolymorphicUploadResponse(rawJson: String): List<TorrentStatus> {
            val element = TorrServerJson.parseToJsonElement(rawJson)
            return when (element) {
                is JsonArray -> TorrServerJson.decodeFromJsonElement<List<TorrentStatus>>(element)
                is JsonObject -> listOf(TorrServerJson.decodeFromJsonElement<TorrentStatus>(element))
                else -> emptyList()
            }
        }

        fun buildDefaultClient(
            hostInterceptor: DynamicHostInterceptor,
            tlsTrustManager: TlsTrustManager,
        ): OkHttpClient = OkHttpClient.Builder()
            .addInterceptor(hostInterceptor)
            .sslSocketFactory(tlsTrustManager.createSslSocketFactory(), tlsTrustManager)
            .hostnameVerifier(tlsTrustManager.hostnameVerifier())
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }
}
