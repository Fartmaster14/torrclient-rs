package com.torrclient.rs.core.installer

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.Signature
import android.os.Build
import com.torrclient.rs.core.network.dto.TorrServerJson
import com.torrclient.rs.core.player.ServerIpcContract
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

sealed interface CompanionInstallState {
    data object Idle : CompanionInstallState
    data object CheckingManifest : CompanionInstallState
    data class Downloading(val progress: Float, val bytesRead: Long, val totalBytes: Long) : CompanionInstallState
    data object Verifying : CompanionInstallState
    data object AwaitingUserConfirmation : CompanionInstallState
    data class NeedsInstallPermission(val fallbackUrl: String) : CompanionInstallState
    data object Installed : CompanionInstallState
    data class Failed(val message: String, val fallbackUrl: String? = null) : CompanionInstallState
}

object CompanionInstallBus {
    private val _state = MutableStateFlow<CompanionInstallState>(CompanionInstallState.Idle)
    val state: StateFlow<CompanionInstallState> = _state.asStateFlow()

    fun emit(next: CompanionInstallState) {
        _state.value = next
    }
}

internal fun reconcileInstallPermissionOnResume(
    current: CompanionInstallState,
    canRequestPackageInstalls: Boolean,
): CompanionInstallState = when {
    current is CompanionInstallState.NeedsInstallPermission && canRequestPackageInstalls ->
        CompanionInstallState.Idle
    else -> current
}

object CompanionAssetSelector {
    fun select(
        supportedAbis: List<String>,
        manifestUrl: String,
        manifest: ServerManifestDto,
    ): Pair<String, ServerApkAssetDto>? {
        val selectedKey = supportedAbis.firstOrNull { abi -> manifest.apks.containsKey(abi) }
            ?: if (manifest.apks.containsKey(UNIVERSAL_ABI)) UNIVERSAL_ABI else null
            ?: return null
        val rawAsset = manifest.apks[selectedKey] ?: return null
        if (rawAsset.url.isBlank()) return null

        val resolvedUrl = manifestUrl.toHttpUrlOrNull()
            ?.resolve(rawAsset.url.trim())
            ?.toString()
            ?: rawAsset.url.trim()
        return selectedKey to rawAsset.copy(url = resolvedUrl)
    }

    private const val UNIVERSAL_ABI = "universal"
}

class CompanionServerInstaller(
    private val context: Context,
    private val client: OkHttpClient = defaultPlainClient(),
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val verifyApkSignature: (File) -> Boolean = { defaultVerifyOwnSigner(context, it) },
) {
    suspend fun fetchManifest(url: String): ServerManifestDto = withContext(ioDispatcher) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) {
            throw IOException("URL манифеста не задан")
        }
        val req = Request.Builder().url(cleanUrl).get().build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IOException("Ошибка загрузки манифеста (HTTP ${resp.code})")
            }
            val body = resp.body?.string()?.trim().orEmpty()
            if (body.isEmpty()) {
                throw IOException("Пустой server-manifest.json")
            }
            TorrServerJson.decodeFromString<ServerManifestDto>(body)
        }
    }

    suspend fun downloadAndVerify(
        asset: ServerApkAssetDto,
        destFile: File,
        onProgress: (progress: Float, bytesRead: Long, totalBytes: Long) -> Unit = { _, _, _ -> },
    ): File = withContext(ioDispatcher) {
        val expectedSha = asset.sha256.trim()
        if (expectedSha.isEmpty()) {
            destFile.delete()
            throw IOException("В манифесте отсутствует SHA-256")
        }
        if (asset.url.isBlank()) {
            destFile.delete()
            throw IOException("В манифесте отсутствует URL APK")
        }

        destFile.parentFile?.mkdirs()
        if (destFile.exists()) {
            destFile.delete()
        }

        try {
            val req = Request.Builder().url(asset.url).get().build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IOException("Ошибка загрузки APK (HTTP ${resp.code})")
                }
                val body = resp.body ?: throw IOException("Пустое тело ответа APK")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: asset.size.coerceAtLeast(0L)
                val digest = MessageDigest.getInstance("SHA-256")
                var bytesRead = 0L

                body.byteStream().use { input ->
                    destFile.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            digest.update(buffer, 0, read)
                            bytesRead += read
                            val progress = if (totalBytes > 0L) {
                                (bytesRead.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            } else {
                                0f
                            }
                            onProgress(progress, bytesRead, totalBytes)
                        }
                        output.flush()
                    }
                }

                val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
                if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                    throw IOException("Ошибка проверки SHA-256: файл повреждён или подменён")
                }
            }
            destFile
        } catch (t: Throwable) {
            destFile.delete()
            throw t
        }
    }

    suspend fun startInstall(manifestUrl: String) {
        val cleanUrl = manifestUrl.trim()
        if (cleanUrl.isEmpty()) {
            CompanionInstallBus.emit(CompanionInstallState.Failed("Укажите URL манифеста сервера"))
            return
        }

        var selectedUrl: String? = null
        try {
            CompanionInstallBus.emit(CompanionInstallState.CheckingManifest)
            val manifest = fetchManifest(cleanUrl)
            val (_, asset) = CompanionAssetSelector.select(
                supportedAbis = (Build.SUPPORTED_ABIS ?: emptyArray()).toList(),
                manifestUrl = cleanUrl,
                manifest = manifest,
            ) ?: throw IOException("Нет подходящего APK для ABI (${(Build.SUPPORTED_ABIS ?: emptyArray()).joinToString()})")

            selectedUrl = asset.url
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                CompanionInstallBus.emit(CompanionInstallState.NeedsInstallPermission(fallbackUrl = asset.url))
                return
            }

            CompanionInstallBus.emit(CompanionInstallState.Downloading(0f, 0L, asset.size))
            val apkFile = cachedApkFile(context)
            downloadAndVerify(asset, apkFile) { progress, read, total ->
                CompanionInstallBus.emit(CompanionInstallState.Downloading(progress, read, total))
            }

            CompanionInstallBus.emit(CompanionInstallState.Verifying)
            val signatureValid = withContext(ioDispatcher) { verifyApkSignature(apkFile) }
            if (!signatureValid) {
                apkFile.delete()
                CompanionInstallBus.emit(CompanionInstallState.Failed("Подпись APK не совпадает с клиентом"))
                return
            }
            commitPackageInstallerSession(apkFile)
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            CompanionInstallBus.emit(
                CompanionInstallState.Failed(
                    message = t.message ?: "Не удалось установить локальный сервер",
                    fallbackUrl = selectedUrl,
                ),
            )
        }
    }

    private suspend fun commitPackageInstallerSession(apkFile: File) = withContext(ioDispatcher) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                setAppPackageName(ServerIpcContract.PACKAGE_NAME)
            }
            setSize(apkFile.length())
        }
        val sessionId = installer.createSession(params)
        val session = installer.openSession(sessionId)
        try {
            session.openWrite("companion.apk", 0L, apkFile.length()).use { out ->
                apkFile.inputStream().use { input ->
                    input.copyTo(out)
                }
                session.fsync(out)
            }
            val callbackIntent = Intent(context, CompanionInstallReceiver::class.java)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                REQUEST_CODE_INSTALL,
                callbackIntent,
                flags,
            )
            CompanionInstallBus.emit(CompanionInstallState.AwaitingUserConfirmation)
            session.commit(pendingIntent.intentSender)
        } catch (t: Throwable) {
            runCatching { session.abandon() }
            apkFile.delete()
            throw t
        }
    }

    companion object {
        private const val REQUEST_CODE_INSTALL = 4101

        fun cachedApkFile(context: Context): File =
            File(File(context.cacheDir, "server_apk"), "companion.apk")

        fun defaultPlainClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

        fun defaultVerifyOwnSigner(context: Context, apkFile: File): Boolean = runCatching {
            val pm = context.packageManager
            val ownDigests = extractSignerDigests(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
                } else {
                    @Suppress("DEPRECATION")
                    pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNATURES)
                },
            )
            val archiveInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNING_CERTIFICATES)
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageArchiveInfo(apkFile.absolutePath, PackageManager.GET_SIGNATURES)
            } ?: return false
            val apkDigests = extractSignerDigests(archiveInfo)
            ownDigests.isNotEmpty() && apkDigests.isNotEmpty() && apkDigests.all { it in ownDigests }
        }.getOrDefault(false)

        private fun extractSignerDigests(pkgInfo: android.content.pm.PackageInfo): Set<String> {
            val signatures: Array<Signature> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val info = pkgInfo.signingInfo ?: return emptySet()
                if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
            } else {
                @Suppress("DEPRECATION")
                pkgInfo.signatures
            } ?: return emptySet()

            val md = MessageDigest.getInstance("SHA-256")
            return signatures.map { sig ->
                md.reset()
                md.digest(sig.toByteArray()).joinToString("") { "%02x".format(it) }
            }.toSet()
        }
    }
}
