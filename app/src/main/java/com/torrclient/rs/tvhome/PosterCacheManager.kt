package com.torrclient.rs.tvhome

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.net.Uri
import com.torrclient.rs.core.images.CoilImageLoaderFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request

class PosterCacheManager(
    private val context: Context,
    private val httpClient: OkHttpClient = CoilImageLoaderFactory.createOkHttpClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
) {
    private val postersDir: File
        get() = File(context.filesDir, PosterContentProvider.POSTERS_DIR_NAME).apply { mkdirs() }

    suspend fun ensureCachedPosterUri(
        hash: String,
        posterUrl: String,
        title: String,
    ): Uri? = withContext(ioDispatcher) {
        val safeHash = hash.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "poster" }
        val keyDigest = digest8("$posterUrl|$title")
        val realFile = File(postersDir, "${safeHash}_${keyDigest}.jpg")
        if (realFile.isFile && realFile.length() > 0L) {
            return@withContext publishFileUri(realFile)
        }

        val hasRemoteUrl = isRemoteSafeUrl(posterUrl)
        val fallbackFile = File(postersDir, "${safeHash}_${keyDigest}_fallback.jpg")

        if (hasRemoteUrl) {
            val downloaded = downloadAndDecode(posterUrl)
            if (downloaded != null) {
                val resized = resizeToBounds(downloaded, MAX_WIDTH, MAX_HEIGHT)
                val written = writeBitmapAtomically(realFile, resized)
                if (resized !== downloaded) resized.recycle()
                downloaded.recycle()
                if (written) {
                    runCatching { fallbackFile.delete() }
                    return@withContext publishFileUri(realFile)
                }
            }
            if (fallbackFile.isFile &&
                fallbackFile.length() > 0L &&
                (nowMs() - fallbackFile.lastModified()) < FALLBACK_TTL_MS
            ) {
                return@withContext publishFileUri(fallbackFile)
            }
            val fallbackBmp = generateFallbackBitmap(safeHash, title)
            val written = writeBitmapAtomically(fallbackFile, fallbackBmp)
            fallbackBmp.recycle()
            return@withContext if (written) publishFileUri(fallbackFile) else null
        }

        val fallbackBmp = generateFallbackBitmap(safeHash, title)
        val written = writeBitmapAtomically(realFile, fallbackBmp)
        fallbackBmp.recycle()
        if (written) publishFileUri(realFile) else null
    }

    suspend fun pruneUnused(keepFileNames: Set<String>) = withContext(ioDispatcher) {
        postersDir.listFiles()?.forEach { file ->
            if (file.isFile && !file.name.startsWith(".tmp_") && file.name !in keepFileNames) {
                file.delete()
            }
        }
    }

    private fun publishFileUri(file: File): Uri =
        Uri.parse("content://${context.packageName}.posters/${file.name}")

    private fun digest8(input: String): String {
        val bytes = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return buildString(8) {
            for (i in 0 until 4) {
                append("%02x".format(bytes[i]))
            }
        }
    }

    private fun writeBitmapAtomically(targetFile: File, bitmap: Bitmap): Boolean {
        val tempFile = File(postersDir, ".tmp_${targetFile.name}.${System.nanoTime()}")
        return try {
            val compressed = FileOutputStream(tempFile).use { fos ->
                val ok = bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fos)
                fos.flush()
                ok
            }
            if (!compressed || tempFile.length() <= 0L) {
                false
            } else {
                if (targetFile.exists()) {
                    targetFile.delete()
                }
                tempFile.renameTo(targetFile)
            }
        } catch (_: Throwable) {
            false
        } finally {
            if (tempFile.exists() && tempFile != targetFile) {
                runCatching { tempFile.delete() }
            }
        }
    }

    private fun downloadAndDecode(url: String): Bitmap? = try {
        val req = Request.Builder().url(url).get().build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body ?: return null
            if (body.contentLength() > MAX_DOWNLOAD_BYTES) return null
            val bytes = readBoundedBytes(body.byteStream(), MAX_DOWNLOAD_BYTES) ?: return null
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val sample = calculateInSampleSize(opts.outWidth, opts.outHeight, MAX_WIDTH, MAX_HEIGHT)
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
        }
    } catch (ce: CancellationException) {
        throw ce
    } catch (_: Throwable) {
        null
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                return null
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun resizeToBounds(src: Bitmap, maxW: Int, maxH: Int): Bitmap {
        if (src.width <= maxW && src.height <= maxH) return src
        val ratio = min(maxW.toFloat() / src.width.toFloat(), maxH.toFloat() / src.height.toFloat())
        val targetW = (src.width * ratio).toInt().coerceAtLeast(1)
        val targetH = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, targetW, targetH, true)
    }

    private fun generateFallbackBitmap(hash: String, title: String): Bitmap {
        val w = MAX_WIDTH
        val h = MAX_HEIGHT
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val palettes = arrayOf(
            intArrayOf(0xFF1A2538.toInt(), 0xFF0E131B.toInt()),
            intArrayOf(0xFF281D33.toInt(), 0xFF100E18.toInt()),
            intArrayOf(0xFF1B2E2B.toInt(), 0xFF0D1514.toInt()),
            intArrayOf(0xFF33221D.toInt(), 0xFF141010.toInt()),
        )
        val pair = palettes[abs(hash.hashCode()) % palettes.size]
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), pair[0], pair[1], Shader.TileMode.CLAMP)
        }
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), bgPaint)

        val initials = title.trim().split(' ').filter { it.isNotBlank() }.take(2)
            .mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "TC" }
        val monoPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x24F3F5F8
            textSize = 110f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        canvas.drawText(initials, w / 2f, h / 2f + 36f, monoPaint)
        return bmp
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqW: Int, reqH: Int): Int {
        var inSampleSize = 1
        if (height > reqH || width > reqW) {
            val halfH = height / 2
            val halfW = width / 2
            while ((halfH / inSampleSize) >= reqH && (halfW / inSampleSize) >= reqW) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    companion object {
        const val MAX_WIDTH = 400
        const val MAX_HEIGHT = 600
        const val JPEG_QUALITY = 82
        const val MAX_DOWNLOAD_BYTES = 8L * 1024L * 1024L
        const val FALLBACK_TTL_MS = 3_600_000L

        fun isRemoteSafeUrl(url: String): Boolean {
            if (url.isBlank()) return false
            val lower = url.trim().lowercase()
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
            if (lower.contains("://127.0.0.1") || lower.contains("://localhost")) return false
            return true
        }
    }
}
