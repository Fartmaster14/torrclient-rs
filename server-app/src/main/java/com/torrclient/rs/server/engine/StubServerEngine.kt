package com.torrclient.rs.server.engine

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

class StubServerEngine(
    private val onStopped: (String) -> Unit = {},
) : LocalServerEngine {

    private val running = AtomicBoolean(false)
    private val stateLock = Any()
    private val json = Json { ignoreUnknownKeys = true; coerceInputValues = true }

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var executor: ExecutorService? = null
    @Volatile private var activeConfig: ServerConfig? = null

    @Volatile var actualPort: Int = -1
        private set

    private var torrents = StubSeedData.initialTorrents()
    private var viewed = StubSeedData.initialViewed()
    private var settings = StubSeedData.defaultSettings()

    override fun start(config: ServerConfig) {
        if (running.get()) return
        val hostPart = config.bindAddr.substringBeforeLast(':', missingDelimiterValue = "0.0.0.0")
            .ifBlank { "0.0.0.0" }
        val bindAddr = InetAddress.getByName(hostPart)
        val socket = ServerSocket(config.port(), 64, bindAddr)
        val pool = Executors.newCachedThreadPool { r ->
            Thread(r, "stub-torrserver").apply { isDaemon = true }
        }
        synchronized(stateLock) {
            torrents = StubSeedData.initialTorrents()
            viewed = StubSeedData.initialViewed()
            settings = StubSeedData.defaultSettings()
        }
        activeConfig = config
        serverSocket = socket
        executor = pool
        actualPort = socket.localPort
        running.set(true)

        pool.execute {
            while (running.get() && !socket.isClosed) {
                try {
                    val client = socket.accept()
                    pool.execute { handleClient(client) }
                } catch (_: Throwable) {
                    break
                }
            }
        }
    }

    override fun stop() {
        if (!running.getAndSet(false)) return
        runCatching { serverSocket?.close() }
        serverSocket = null
        executor?.shutdownNow()
        executor = null
        actualPort = -1
    }

    override fun isRunning(): Boolean = running.get()

    override fun version(): String = SERVER_VERSION

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            s.soTimeout = 5_000
            val input = BufferedInputStream(s.getInputStream())
            val requestLine = readLine(input) ?: return
            val parts = requestLine.split(' ')
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val rawTarget = parts[1]
            val path = rawTarget.substringBefore('?')
            val query = rawTarget.substringAfter('?', missingDelimiterValue = "")

            var contentLength = 0
            while (true) {
                val header = readLine(input) ?: break
                if (header.isEmpty()) break
                val colon = header.indexOf(':')
                if (colon > 0 && header.substring(0, colon).trim().equals("Content-Length", true)) {
                    contentLength = header.substring(colon + 1).trim().toIntOrNull() ?: 0
                }
            }

            val bodyBytes = if (contentLength > 0) readExact(input, contentLength) else ByteArray(0)
            val bodyStr = bodyBytes.toString(StandardCharsets.UTF_8)

            val (status, contentType, respBody) = route(method, path, query, bodyStr)
            val respBytes = respBody.toByteArray(StandardCharsets.UTF_8)
            val headerBytes = buildString {
                append("HTTP/1.1 ").append(status).append("\r\n")
                append("Content-Type: ").append(contentType).append("\r\n")
                append("Content-Length: ").append(respBytes.size).append("\r\n")
                append("Connection: close\r\n\r\n")
            }.toByteArray(StandardCharsets.US_ASCII)

            val out = s.getOutputStream()
            out.write(headerBytes)
            out.write(respBytes)
            out.flush()
        }
    }

    private fun route(method: String, path: String, query: String, body: String): Triple<String, String, String> {
        return when {
            method == "GET" && path == "/echo" ->
                Triple("200 OK", "text/plain; charset=utf-8", SERVER_VERSION)

            method == "POST" && path == "/torrents" -> handleTorrents(body)
            method == "POST" && path == "/viewed" -> handleViewed(body)
            method == "POST" && path == "/settings" -> handleSettings(body)
            method == "POST" && path == "/cache" -> handleCache(body)
            method == "GET" && path == "/stream" -> handleStream(query)

            method == "GET" && path == "/network/status" ->
                Triple("200 OK", "application/json", networkStatusJson())

            method == "GET" && path == "/stat" ->
                Triple("200 OK", "text/plain; charset=utf-8", buildStatText())

            method == "GET" && path == "/poster/search" ->
                Triple("200 OK", "application/json", posterSearchJson(query))

            method == "GET" && path == "/shutdown" -> {
                if (activeConfig?.readOnly == true) {
                    errorJson("403 Forbidden", "read-only mode")
                } else {
                    executor?.execute {
                        stop()
                        onStopped("shutdown")
                    }
                    Triple("200 OK", "application/json", """{"status":"stopping"}""")
                }
            }

            else -> errorJson("404 Not Found", "not found: $method $path")
        }
    }

    private fun handleTorrents(body: String): Triple<String, String, String> {
        val obj = parseObj(body) ?: return errorJson("400 Bad Request", "invalid json")
        val action = obj.str("action")
        val isMutating = action in setOf("add", "set", "rem", "drop", "wipe")
        if (isMutating && activeConfig?.readOnly == true) {
            return errorJson("403 Forbidden", "read-only mode")
        }
        synchronized(stateLock) {
            return when (action) {
                "list" -> {
                    val arr = buildJsonArray { torrents.values.forEach { add(it.toJson()) } }
                    Triple("200 OK", "application/json", arr.toString())
                }

                "get" -> {
                    val hash = obj.str("hash").orEmpty()
                    val t = torrents[hash] ?: return errorJson("404 Not Found", "torrent not found")
                    if (t.stat == 5) {
                        t.stat = 3
                        t.statString = "Torrent working"
                    }
                    Triple("200 OK", "application/json", t.toJson().toString())
                }

                "add" -> {
                    val link = obj.str("link").orEmpty()
                    if (link.isBlank()) return errorJson("400 Bad Request", "missing link")
                    val hash = extractHash(link)
                    val title = obj.str("title").orEmpty().ifBlank { "Added Torrent ($hash)" }
                    val created = torrents.getOrPut(hash) {
                        StubTorrent(
                            hash = hash,
                            title = title,
                            name = "$title.mkv",
                            category = obj.str("category").orEmpty(),
                            poster = obj.str("poster").orEmpty(),
                            data = obj.str("data").orEmpty(),
                            timestamp = System.currentTimeMillis() / 1000L,
                            stat = 3,
                            statString = "Torrent working",
                            torrentSize = 4_294_967_296L,
                            loadedSize = 0L,
                            preloadSize = 0L,
                            preloadedBytes = 0L,
                            downloadSpeed = 0.0,
                            uploadSpeed = 0.0,
                            totalPeers = 8,
                            pendingPeers = 1,
                            activePeers = 4,
                            connectedSeeders = 3,
                            halfOpenPeers = 0,
                            files = listOf(StubFile(1, "$title.mkv", 4_294_967_296L)),
                        )
                    }
                    Triple("200 OK", "application/json", created.toJson().toString())
                }

                "set" -> {
                    val t = torrents[obj.str("hash").orEmpty()]
                        ?: return errorJson("404 Not Found", "torrent not found")
                    obj.str("title")?.let { t.title = it }
                    obj.str("poster")?.let { t.poster = it }
                    obj.str("category")?.let { t.category = it }
                    obj.str("data")?.let { t.data = it }
                    Triple("200 OK", "application/json", "{}")
                }

                "drop" -> {
                    val t = torrents[obj.str("hash").orEmpty()]
                        ?: return errorJson("404 Not Found", "torrent not found")
                    t.stat = 5
                    t.statString = "Torrent in db"
                    t.downloadSpeed = 0.0
                    t.uploadSpeed = 0.0
                    t.loadedSize = 0L
                    Triple("200 OK", "application/json", "{}")
                }

                "rem" -> {
                    val hash = obj.str("hash").orEmpty()
                    torrents.remove(hash) ?: return errorJson("404 Not Found", "torrent not found")
                    viewed.removeAll { it.hash == hash }
                    Triple("200 OK", "application/json", "{}")
                }

                "wipe" -> {
                    torrents.clear()
                    viewed.clear()
                    Triple("200 OK", "application/json", "{}")
                }

                else -> errorJson("400 Bad Request", "unknown action: $action")
            }
        }
    }

    private fun handleViewed(body: String): Triple<String, String, String> {
        val obj = parseObj(body) ?: return errorJson("400 Bad Request", "invalid json")
        val action = obj.str("action")
        if ((action == "set" || action == "rem") && activeConfig?.readOnly == true) {
            return errorJson("403 Forbidden", "read-only mode")
        }
        synchronized(stateLock) {
            return when (action) {
                "list" -> {
                    val hash = obj.str("hash").orEmpty()
                    val filtered = if (hash.isEmpty()) viewed else viewed.filter { it.hash == hash }
                    val arr = buildJsonArray { filtered.forEach { add(it.toJson()) } }
                    Triple("200 OK", "application/json", arr.toString())
                }

                "set" -> {
                    val hash = obj.str("hash").orEmpty()
                    val idx = obj["file_index"]?.jsonPrimitive?.intOrNull ?: 1
                    val tc = obj["timecode"]?.jsonPrimitive?.doubleOrNull ?: 0.0
                    viewed.removeAll { it.hash == hash && it.fileIndex == idx }
                    viewed.add(StubViewed(hash, idx, tc))
                    Triple("200 OK", "application/json", "{}")
                }

                "rem" -> {
                    val hash = obj.str("hash").orEmpty()
                    val idx = obj["file_index"]?.jsonPrimitive?.intOrNull ?: -1
                    if (idx == -1) viewed.removeAll { it.hash == hash }
                    else viewed.removeAll { it.hash == hash && it.fileIndex == idx }
                    Triple("200 OK", "application/json", "{}")
                }

                else -> errorJson("400 Bad Request", "unknown action: $action")
            }
        }
    }

    private fun handleSettings(body: String): Triple<String, String, String> {
        val obj = parseObj(body) ?: return errorJson("400 Bad Request", "invalid json")
        val action = obj.str("action")
        if ((action == "set" || action == "def") && activeConfig?.readOnly == true) {
            return errorJson("403 Forbidden", "read-only mode")
        }
        synchronized(stateLock) {
            return when (action) {
                "get" -> Triple("200 OK", "application/json", settings.toString())
                "set" -> {
                    val sets = obj["sets"]?.jsonObject ?: return errorJson("400 Bad Request", "missing sets")
                    settings = sets
                    Triple("200 OK", "application/json", "{}")
                }
                "def" -> {
                    settings = StubSeedData.defaultSettings()
                    Triple("200 OK", "application/json", "{}")
                }
                else -> errorJson("400 Bad Request", "unknown action: $action")
            }
        }
    }

    private fun handleCache(body: String): Triple<String, String, String> {
        val obj = parseObj(body) ?: return errorJson("400 Bad Request", "invalid json")
        if (obj.str("action") != "get") return errorJson("400 Bad Request", "unknown action")
        val hash = obj.str("hash").orEmpty()
        synchronized(stateLock) {
            val t = torrents[hash] ?: return Triple("200 OK", "application/json", "{}")
            if (t.stat == 5) return Triple("200 OK", "application/json", "{}")
            val cache = buildJsonObject {
                put("Hash", t.hash)
                put("Capacity", 67_108_864L)
                put("Filled", t.loadedSize.coerceAtMost(67_108_864L))
                put("PiecesLength", 4_194_304L)
                put("PiecesCount", 16)
                put("Pieces", JsonObject(emptyMap()))
                put("Readers", JsonArray(emptyList()))
            }
            return Triple("200 OK", "application/json", cache.toString())
        }
    }

    private fun handleStream(query: String): Triple<String, String, String> {
        val params = query.split('&')
            .filter { it.isNotEmpty() }
            .associate { pair ->
                val rawKey = pair.substringBefore('=')
                val rawVal = pair.substringAfter('=', missingDelimiterValue = "")
                val key = runCatching { URLDecoder.decode(rawKey, "UTF-8") }.getOrDefault(rawKey)
                val value = runCatching { URLDecoder.decode(rawVal, "UTF-8") }.getOrDefault(rawVal)
                key to value
            }
        if (params.containsKey("preload")) {
            val link = params["link"].orEmpty()
            synchronized(stateLock) {
                val t = torrents[link.lowercase()] ?: torrents[extractHash(link)]
                if (t != null) {
                    val target = t.preloadSize.coerceAtLeast(16_777_216L)
                    if (t.preloadSize <= 0L) {
                        t.preloadSize = target
                    }
                    t.preloadedBytes = target
                    t.loadedSize = maxOf(t.loadedSize, target)
                    t.stat = 3
                    t.statString = "Torrent working"
                }
            }
            return Triple("200 OK", "application/octet-stream", "")
        }
        return Triple("200 OK", "application/octet-stream", "")
    }

    private fun networkStatusJson(): String = buildJsonObject {
        put("listen_port", activeConfig?.port() ?: 8090)
        put("upnp_enabled", true)
        put("upnp_state", "ok")
        put("dht_enabled", true)
        put("utp_enabled", true)
        put("tcp_enabled", true)
        put("active_peers", torrents.values.sumOf { it.activePeers })
        put("total_peers", torrents.values.sumOf { it.totalPeers })
        put("tls", buildJsonObject { put("enabled", false) })
    }.toString()

    private fun buildStatText(): String = synchronized(stateLock) {
        "TorrServer Stub ($SERVER_VERSION)\nTorrents: ${torrents.size}\nViewed: ${viewed.size}\n"
    }

    private fun posterSearchJson(query: String): String {
        val q = query.split('&')
            .firstOrNull { it.startsWith("q=") }
            ?.substringAfter("q=")
            ?.let { URLDecoder.decode(it, "UTF-8") }
            .orEmpty()
        return buildJsonObject {
            put("results", buildJsonArray {
                add(buildJsonObject {
                    put("poster", "https://image.tmdb.org/t/p/w500/1pdfLvkbY9ohJlCjQH2CZjjYVvJ.jpg")
                    put("title", q.ifBlank { "Sample Poster" })
                    put("year", "2024")
                    put("source", "stub")
                })
            })
        }.toString()
    }

    private fun parseObj(body: String): JsonObject? =
        runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()

    private fun JsonObject.str(key: String): String? = this[key]?.jsonPrimitive?.contentOrNull

    private fun errorJson(status: String, msg: String): Triple<String, String, String> =
        Triple(status, "application/json", buildJsonObject { put("error", msg) }.toString())

    private fun extractHash(link: String): String {
        val match = Regex("btih:([a-fA-F0-9]{40})", RegexOption.IGNORE_CASE).find(link)
        if (match != null) return match.groupValues[1].lowercase()
        val digest = MessageDigest.getInstance("SHA-1").digest(link.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun readLine(input: BufferedInputStream): String? {
        val buf = ByteArrayOutputStream()
        var prev = -1
        while (true) {
            val b = input.read()
            if (b == -1) return if (buf.size() == 0) null else buf.toString("ISO_8859_1")
            if (b == '\n'.code) {
                val str = buf.toString("ISO_8859_1")
                return if (prev == '\r'.code) str.dropLast(1) else str
            }
            buf.write(b)
            prev = b
        }
    }

    private fun readExact(input: BufferedInputStream, len: Int): ByteArray {
        val out = ByteArray(len)
        var offset = 0
        while (offset < len) {
            val read = input.read(out, offset, len - offset)
            if (read <= 0) break
            offset += read
        }
        return if (offset == len) out else out.copyOf(offset)
    }

    companion object {
        const val SERVER_VERSION = "MatriX.150.rs-0.1.0"
    }
}
