import groovy.json.JsonSlurper
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

val localProps = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

fun resolveSdkParam(cliKey: String, localKey: String, envKey: String, fallback: String? = null): String? {
    val cli = gradle.startParameter.projectProperties[cliKey]?.takeIf { it.isNotBlank() }
    val local = localProps.getProperty(localKey)?.takeIf { it.isNotBlank() }
    val env = System.getenv(envKey)?.takeIf { it.isNotBlank() }
    val prop = (project.findProperty(cliKey) as? String)?.takeIf { it.isNotBlank() }
    return cli ?: local ?: env ?: prop ?: fallback
}

val useRustCore = resolveSdkParam("useRustCore", "useRustCore", "USE_RUST_CORE", "false")!!
    .toBooleanStrictOrNull()
    ?: throw GradleException("Invalid useRustCore value. Expected 'true' or 'false'.")
val rawSdkPath = resolveSdkParam("torrserverSdkDir", "torrserver.sdk.dir", "TORRSERVER_SDK_DIR", "../torrserver-rs/dist/android")!!
val requestedAbis = resolveSdkParam("rustAbis", "rust.abis", "RUST_ABIS", null)
    ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()

// Public torrserver-rs release artifact: -PtorrserverSdkDir=release downloads
// torrserver-android-sdk.zip from GitHub Releases and verifies its SHA-256.
val torrserverSdkVersion = resolveSdkParam(
    "torrserverSdkVersion", "torrserver.sdk.version", "TORRSERVER_SDK_VERSION", "0.1.1",
)!!
val torrserverSdkRepo = resolveSdkParam(
    "torrserverSdkRepo", "torrserver.sdk.repo", "TORRSERVER_SDK_REPO", "Fartmaster14/torrserver-rs",
)!!
val torrserverSdkTag = resolveSdkParam(
    "torrserverSdkTag", "torrserver.sdk.tag", "TORRSERVER_SDK_TAG", "v$torrserverSdkVersion",
)!!
val torrserverSdkUrl = resolveSdkParam(
    "torrserverSdkUrl", "torrserver.sdk.url", "TORRSERVER_SDK_URL",
    "https://github.com/$torrserverSdkRepo/releases/download/$torrserverSdkTag/torrserver-android-sdk.zip",
)!!
val torrserverSdkChecksumsUrl = resolveSdkParam(
    "torrserverSdkChecksumsUrl", "torrserver.sdk.checksumsUrl", "TORRSERVER_SDK_CHECKSUMS_URL",
    torrserverSdkUrl.substringBeforeLast('/') + "/SHA256SUMS.txt",
)!!
val expectedSdkSha256 = resolveSdkParam(
    "torrserverSdkSha256", "torrserver.sdk.sha256", "TORRSERVER_SDK_SHA256", null,
)

val useReleaseSdk = rawSdkPath == "release"
val releaseSdkZip = rootProject.layout.buildDirectory.file("rust-sdk/torrserver-android-sdk.zip")
val rawSdkFile = if (useReleaseSdk) releaseSdkZip.get().asFile else rootProject.file(rawSdkPath)
val isZipSdk = useReleaseSdk || rawSdkPath.lowercase().endsWith(".zip")
val unpackedDir = project.layout.buildDirectory.dir("generated/rustSdk/unpacked")
val genJniLibsDir = project.layout.buildDirectory.dir("generated/rustSdk/jniLibs")
val genKotlinDir = project.layout.buildDirectory.dir("generated/rustSdk/kotlin")

fun resolveSdkRoot(base: File): File = when {
    File(base, "kotlin").isDirectory || File(base, "jniLibs").isDirectory -> base
    File(base, "dist/android/kotlin").isDirectory -> File(base, "dist/android")
    else -> base
}

fun parseMetadataJson(text: String?): Pair<String, String> {
    val clean = text?.trimStart('\uFEFF')?.trim()
    if (clean.isNullOrEmpty()) return "unknown" to "unknown"
    @Suppress("UNCHECKED_CAST")
    val map = JsonSlurper().parseText(clean) as? Map<String, Any?> ?: return "unknown" to "unknown"
    val ver = (map["version"] as? String)?.takeIf { it.isNotBlank() } ?: "unknown"
    val sha = (map["commit"] as? String ?: map["git_commit"] as? String)
        ?.takeIf { it.isNotBlank() } ?: "unknown"
    return ver to sha
}

fun sha256Hex(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { input ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

fun httpConnection(url: String): HttpURLConnection =
    (URI(url).toURL().openConnection() as HttpURLConnection).apply {
        instanceFollowRedirects = true
        connectTimeout = 30_000
        readTimeout = 180_000
        setRequestProperty("User-Agent", "torrclient-rs-gradle")
    }

fun httpGetText(url: String): String {
    val connection = httpConnection(url)
    try {
        val code = connection.responseCode
        if (code !in 200..299) throw GradleException("HTTP $code while reading '$url'.")
        return connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}

fun httpDownload(url: String, destination: File) {
    val connection = httpConnection(url)
    try {
        val code = connection.responseCode
        if (code !in 200..299) throw GradleException("HTTP $code while downloading '$url'.")
        connection.inputStream.use { input ->
            destination.outputStream().use { output -> input.copyTo(output) }
        }
    } finally {
        connection.disconnect()
    }
}

fun parseChecksum(text: String, assetName: String): String? =
    text.lineSequence()
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .mapNotNull { line ->
            val parts = line.split(Regex("\\s+"), limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val name = parts[1].trimStart('*').substringAfterLast('/')
            if (name.equals(assetName, ignoreCase = true)) parts[0].lowercase() else null
        }
        .firstOrNull()

var rustVersion = "stub"
var rustCommit = "stub"
var discoveredAbis: List<String> = emptyList()

if (useRustCore) {
    if (isZipSdk && rawSdkFile.isFile) {
        ZipFile(rawSdkFile).use { zip ->
            val metaEntry = zip.getEntry("metadata.json") ?: zip.getEntry("dist/android/metadata.json")
            val metaText = metaEntry?.let { zip.getInputStream(it).bufferedReader().readText() }
            val (v, c) = parseMetadataJson(metaText)
            rustVersion = v
            rustCommit = c
            discoveredAbis = zip.entries().asSequence()
                .map { it.name }
                .mapNotNull { name ->
                    Regex("(?:^|dist/android/)jniLibs/([^/]+)/libtorrserver_core\\.so$")
                        .find(name)?.groupValues?.get(1)
                }.distinct().sorted().toList()
        }
    } else if (!isZipSdk && rawSdkFile.isDirectory) {
        val sdkRoot = resolveSdkRoot(rawSdkFile)
        val metaFile = File(sdkRoot, "metadata.json")
        val (v, c) = parseMetadataJson(if (metaFile.isFile) metaFile.readText() else null)
        rustVersion = v
        rustCommit = c
        discoveredAbis = File(sdkRoot, "jniLibs").listFiles()
            ?.filter { it.isDirectory && File(it, "libtorrserver_core.so").let { so -> so.isFile && so.length() > 0 } }
            ?.map { it.name }?.sorted().orEmpty()
    } else {
        rustVersion = if (useReleaseSdk) torrserverSdkVersion else "unknown"
        rustCommit = if (useReleaseSdk) "release" else "unknown"
    }
}

val resolvedAbis: List<String> = when {
    !useRustCore -> emptyList()
    requestedAbis.isNotEmpty() -> requestedAbis
    discoveredAbis.isNotEmpty() -> discoveredAbis
    // The archive is fetched later in this invocation: keep ABI filters non-empty so the
    // JNA AAR cannot leak foreign ABIs into the APK. validateRustAndroidSdk re-checks the SDK.
    useReleaseSdk -> listOf("arm64-v8a", "armeabi-v7a")
    else -> emptyList()
}

extra["useRustCore"] = useRustCore
extra["rustCoreVersion"] = rustVersion
extra["rustCoreCommit"] = rustCommit
extra["rustResolvedAbis"] = resolvedAbis
extra["rustGenJniLibsDir"] = genJniLibsDir
extra["rustGenKotlinDir"] = genKotlinDir

val fetchRustSdkTask = tasks.register("fetchRustAndroidSdk") {
    group = "distribution"
    description = "Downloads torrserver-rs Android SDK from a public GitHub Release and verifies SHA-256."
    inputs.property("sdkUrl", torrserverSdkUrl)
    inputs.property("checksumsUrl", torrserverSdkChecksumsUrl)
    inputs.property("expectedSha256", expectedSdkSha256 ?: "")
    outputs.file(releaseSdkZip)
    // Always re-verify the cached archive (8 MB hash) instead of trusting Gradle up-to-date checks.
    outputs.upToDateWhen { false }
    doLast {
        val target = releaseSdkZip.get().asFile
        target.parentFile.mkdirs()
        // Both :app and :server-app apply this script; serialize access to the shared archive.
        val lockFile = File(target.parentFile, "${target.name}.lock")
        RandomAccessFile(lockFile, "rw").use { lockRaf ->
            lockRaf.channel.use { channel ->
                channel.lock().use {
                    val expected = expectedSdkSha256?.lowercase() ?: run {
                        val sums = httpGetText(torrserverSdkChecksumsUrl)
                        parseChecksum(sums, "torrserver-android-sdk.zip")
                            ?: throw GradleException(
                                "No torrserver-android-sdk.zip checksum in '$torrserverSdkChecksumsUrl'. " +
                                    "Pass -PtorrserverSdkSha256=<sha256>.",
                            )
                    }
                    if (target.isFile && sha256Hex(target) == expected) {
                        logger.lifecycle("Rust SDK is already downloaded and verified: ${target.absolutePath}")
                        return@doLast
                    }
                    val part = File(target.parentFile, "${target.name}.part")
                    if (part.exists()) part.delete()
                    logger.lifecycle("Downloading $torrserverSdkUrl ...")
                    httpDownload(torrserverSdkUrl, part)
                    val actual = sha256Hex(part)
                    if (actual != expected) {
                        part.delete()
                        throw GradleException(
                            "SHA-256 mismatch for '$torrserverSdkUrl': expected $expected, got $actual.",
                        )
                    }
                    if (target.exists() && !target.delete()) {
                        throw GradleException("Cannot replace '${target.absolutePath}'.")
                    }
                    if (!part.renameTo(target)) {
                        throw GradleException("Cannot move '${part.absolutePath}' to '${target.absolutePath}'.")
                    }
                    logger.lifecycle("Rust SDK ready: ${target.absolutePath} (sha256=$actual)")
                }
            }
        }
    }
}

if (useRustCore) {
    dependencies.add("implementation", "net.java.dev.jna:jna:5.15.0@aar")

    val unpackTask = if (isZipSdk) {
        tasks.register<Sync>("unpackRustAndroidSdk") {
            if (useReleaseSdk) dependsOn(fetchRustSdkTask)
            from(zipTree(rawSdkFile))
            into(unpackedDir)
        }
    } else null

    val validateTask = tasks.register("validateRustAndroidSdk") {
        if (useReleaseSdk) dependsOn(fetchRustSdkTask)
        if (unpackTask != null) dependsOn(unpackTask)
        doLast {
            if (!rawSdkFile.exists()) {
                throw GradleException(
                    "Rust Android SDK not found at '${rawSdkFile.absolutePath}'. " +
                        "Build dist/android/ in torrserver-rs, pass -PtorrserverSdkDir=<path|release>, " +
                        "or use -PuseRustCore=false."
                )
            }
            val sdkRoot = if (isZipSdk) resolveSdkRoot(unpackedDir.get().asFile) else resolveSdkRoot(rawSdkFile)
            val ktFile = File(sdkRoot, "kotlin/uniffi/torrserver_core/torrserver_core.kt")
            if (!ktFile.isFile || ktFile.length() == 0L) {
                throw GradleException(
                    "Missing UniFFI Kotlin bindings at '${ktFile.absolutePath}'. Rebuild dist/android/ in torrserver-rs."
                )
            }
            val available = File(sdkRoot, "jniLibs").listFiles()
                ?.filter { it.isDirectory && File(it, "libtorrserver_core.so").let { s -> s.isFile && s.length() > 0 } }
                ?.map { it.name }?.toSet().orEmpty()
            if (available.isEmpty()) {
                throw GradleException(
                    "No non-empty libtorrserver_core.so found under '${File(sdkRoot, "jniLibs").absolutePath}'. Rebuild in torrserver-rs."
                )
            }
            val missingRequested = requestedAbis.filterNot { it in available }
            if (missingRequested.isNotEmpty()) {
                throw GradleException(
                    "Requested rustAbis $missingRequested missing from '${File(sdkRoot, "jniLibs").absolutePath}'. Available: $available."
                )
            }
            val isRelease = gradle.taskGraph.allTasks.any { it.name.contains("Release", ignoreCase = true) }
            if (isRelease) {
                val active = if (requestedAbis.isNotEmpty()) requestedAbis.toSet() else available
                val requiredRelease = listOf("arm64-v8a", "armeabi-v7a")
                val missingRel = requiredRelease.filterNot { it in active }
                if (missingRel.isNotEmpty()) {
                    throw GradleException(
                        "Release build with useRustCore=true requires ABIs $requiredRelease (missing $missingRel; active: $active)."
                    )
                }
            }
            if (!File(sdkRoot, "metadata.json").isFile) {
                logger.warn("RUST SDK: metadata.json not found in '${sdkRoot.absolutePath}'; using 'unknown'.")
            }
        }
    }

    val syncJniTask = tasks.register<Sync>("syncRustAndroidJniLibs") {
        dependsOn(validateTask)
        val sdkRootProvider = provider { if (isZipSdk) resolveSdkRoot(unpackedDir.get().asFile) else resolveSdkRoot(rawSdkFile) }
        from(sdkRootProvider.map { File(it, "jniLibs") }) {
            if (requestedAbis.isNotEmpty()) {
                requestedAbis.forEach { abi -> include("$abi/libtorrserver_core.so") }
            } else {
                include("*/libtorrserver_core.so")
            }
        }
        into(genJniLibsDir)
    }

    val syncKotlinTask = tasks.register<Sync>("syncRustAndroidKotlin") {
        dependsOn(validateTask)
        val sdkRootProvider = provider { if (isZipSdk) resolveSdkRoot(unpackedDir.get().asFile) else resolveSdkRoot(rawSdkFile) }
        from(sdkRootProvider.map { File(it, "kotlin") })
        into(genKotlinDir)
    }

    val syncTask = tasks.register("syncRustAndroidSdk") {
        dependsOn(syncJniTask, syncKotlinTask)
    }

    tasks.configureEach {
        if (name == "preBuild" ||
            (name.startsWith("compile") && name.endsWith("Kotlin")) ||
            (name.startsWith("merge") && name.endsWith("JniLibFolders"))
        ) {
            dependsOn(syncTask)
        }
    }
}

tasks.register("verifyApkNativeLibs") {
    group = "verification"
    description = "Verifies libtorrserver_core.so and libjnidispatch.so inside assembled APKs (STORED + 16KB ELF alignment)."
    mustRunAfter(tasks.matching { it.name in setOf("assembleDebug", "assembleRelease", "packageDebug", "packageRelease") })
    doLast {
        if (!useRustCore) {
            throw GradleException("verifyApkNativeLibs requires -PuseRustCore=true.")
        }
        val apkDir = project.layout.buildDirectory.dir("outputs/apk").get().asFile
        val reqNames = gradle.startParameter.taskNames.map { it.lowercase() }
        val wantDebug = reqNames.any { it.contains("debug") }
        val wantRelease = reqNames.any { it.contains("release") }
        val apks = apkDir.walkTopDown().filter { file ->
            if (!file.isFile || file.extension != "apk") return@filter false
            val p = file.absolutePath.lowercase()
            when {
                wantDebug && !wantRelease -> p.contains("${File.separator}debug${File.separator}")
                wantRelease && !wantDebug -> p.contains("${File.separator}release${File.separator}")
                else -> true
            }
        }.toList()
        if (apks.isEmpty()) {
            throw GradleException("No APK found under '${apkDir.absolutePath}'. Run assembleDebug or assembleRelease first.")
        }
        val ndkHome = System.getenv("ANDROID_NDK_HOME")?.let { File(it) }
        val readelf = ndkHome?.takeIf { it.isDirectory }?.let { ndk ->
            ndk.walkTopDown().firstOrNull { it.isFile && (it.name == "llvm-readelf.exe" || it.name == "llvm-readelf") }
        }
        fun readLeU16(buf: ByteArray, offset: Int): Int =
            (buf[offset].toInt() and 0xFF) or ((buf[offset + 1].toInt() and 0xFF) shl 8)

        fun readLeU32(buf: ByteArray, offset: Int): Long =
            (buf[offset].toLong() and 0xFFL) or
                ((buf[offset + 1].toLong() and 0xFFL) shl 8) or
                ((buf[offset + 2].toLong() and 0xFFL) shl 16) or
                ((buf[offset + 3].toLong() and 0xFFL) shl 24)

        fun readZipDataOffsets(apkFile: File): Map<String, Long> {
            val offsets = linkedMapOf<String, Long>()
            RandomAccessFile(apkFile, "r").use { raf ->
                val fileLen = raf.length()
                val searchWindow = minOf(fileLen, 65_557L).toInt()
                val tail = ByteArray(searchWindow)
                raf.seek(fileLen - searchWindow)
                raf.readFully(tail)
                var eocdPos = -1
                for (i in searchWindow - 22 downTo 0) {
                    if (readLeU32(tail, i) == 0x06054b50L) {
                        val commentLen = readLeU16(tail, i + 20)
                        if (i + 22 + commentLen == searchWindow) {
                            eocdPos = i
                            break
                        }
                    }
                }
                if (eocdPos < 0) {
                    throw GradleException("EOCD header not found in '${apkFile.name}'.")
                }
                val cdSize = readLeU32(tail, eocdPos + 12)
                val cdOffset = readLeU32(tail, eocdPos + 16)
                val cdBytes = ByteArray(cdSize.toInt())
                raf.seek(cdOffset)
                raf.readFully(cdBytes)

                val lfhHeader = ByteArray(30)
                var cursor = 0
                while (cursor + 46 <= cdBytes.size) {
                    val sig = readLeU32(cdBytes, cursor)
                    if (sig != 0x02014b50L) {
                        throw GradleException("Invalid central directory signature at $cursor in '${apkFile.name}'.")
                    }
                    val nameLen = readLeU16(cdBytes, cursor + 28)
                    val extraLen = readLeU16(cdBytes, cursor + 30)
                    val commentLen = readLeU16(cdBytes, cursor + 32)
                    val localHeaderOffset = readLeU32(cdBytes, cursor + 42)
                    val entryName = String(cdBytes, cursor + 46, nameLen, Charsets.UTF_8)
                    if (entryName.startsWith("lib/") && entryName.endsWith(".so")) {
                        raf.seek(localHeaderOffset)
                        raf.readFully(lfhHeader)
                        if (readLeU32(lfhHeader, 0) != 0x04034b50L) {
                            throw GradleException("Invalid local file header for '$entryName' in '${apkFile.name}'.")
                        }
                        val localNameLen = readLeU16(lfhHeader, 26)
                        val localExtraLen = readLeU16(lfhHeader, 28)
                        val dataOffset = localHeaderOffset + 30L + localNameLen + localExtraLen
                        offsets[entryName] = dataOffset
                    }
                    cursor += 46 + nameLen + extraLen + commentLen
                }
            }
            return offsets
        }

        val pageAligned64Abis = setOf("arm64-v8a", "x86_64")
        val coveredAbis = linkedSetOf<String>()
        apks.forEach { apk ->
            logger.lifecycle("Verifying native libs in ${apk.name} ...")
            val dataOffsets = readZipDataOffsets(apk)
            ZipFile(apk).use { zip ->
                val apkAbis = zip.entries().asSequence()
                    .map { it.name }
                    .mapNotNull { name ->
                        Regex("^lib/([^/]+)/[^/]+\\.so$").find(name)?.groupValues?.get(1)
                    }
                    .distinct()
                    .sorted()
                    .toList()
                if (apkAbis.isEmpty()) {
                    throw GradleException("No native ABIs found under 'lib/' in ${apk.name}")
                }
                val unexpected = apkAbis.filterNot { it in resolvedAbis }
                if (unexpected.isNotEmpty()) {
                    throw GradleException("Unexpected ABIs $unexpected in ${apk.name} (expected subset of $resolvedAbis)")
                }
                apkAbis.forEach { abi ->
                    coveredAbis.add(abi)
                    val is64Bit = abi in pageAligned64Abis
                    val corePath = "lib/$abi/libtorrserver_core.so"
                    val jnaPath = "lib/$abi/libjnidispatch.so"
                    listOf(corePath, jnaPath).forEach { path ->
                        val entry = zip.getEntry(path)
                            ?: throw GradleException("Missing '$path' in ${apk.name}")
                        if (entry.method != ZipEntry.STORED) {
                            throw GradleException("'$path' in ${apk.name} is compressed (${entry.method}); must be STORED.")
                        }
                        if (is64Bit) {
                            val dataOffset = dataOffsets[path]
                                ?: throw GradleException("Could not determine ZIP data offset for '$path' in ${apk.name}")
                            if (dataOffset % 16_384L != 0L) {
                                throw GradleException(
                                    "'$path' data offset $dataOffset in ${apk.name} is not 16 KiB aligned (mod 16384 = ${dataOffset % 16_384L}).",
                                )
                            }
                        }
                    }
                    if (is64Bit && readelf != null) {
                        val checkedLibs = listOf(corePath, jnaPath)
                        checkedLibs.forEach { libPath ->
                            val tmpSo = File.createTempFile("so-check-$abi-", ".so")
                            try {
                                zip.getInputStream(zip.getEntry(libPath)).use { input ->
                                    tmpSo.outputStream().use { out -> input.copyTo(out) }
                                }
                                val proc = ProcessBuilder(readelf.absolutePath, "-l", tmpSo.absolutePath)
                                    .redirectErrorStream(true).start()
                                val out = proc.inputStream.bufferedReader().readText()
                                val exit = proc.waitFor()
                                if (exit != 0) throw GradleException("llvm-readelf failed on $libPath:\n$out")
                                val loadAligns = out.lines()
                                    .filter { it.trimStart().startsWith("LOAD") }
                                    .mapNotNull { Regex("0x[0-9a-fA-F]+$").find(it.trim())?.value }
                                val allValid16k = loadAligns.isNotEmpty() && loadAligns.all { alignHex ->
                                    val value = java.lang.Long.decode(alignHex)
                                    value >= 0x4000L && (value and (value - 1L)) == 0L
                                }
                                if (!allValid16k) {
                                    throw GradleException("$libPath LOAD alignment is $loadAligns (expected power-of-two >= 0x4000).")
                                }
                                logger.lifecycle("  OK $abi ($libPath): STORED + 16K ZIP offset + llvm-readelf align=${loadAligns.distinct()}")
                            } finally {
                                tmpSo.delete()
                            }
                        }
                    } else if (is64Bit) {
                        logger.lifecycle("  OK $abi: STORED + 16K ZIP offset (llvm-readelf skipped; ANDROID_NDK_HOME not set)")
                    } else {
                        logger.lifecycle("  OK $abi: STORED")
                    }
                }
            }
        }
        val missingAbis = resolvedAbis.filterNot { it in coveredAbis }
        if (missingAbis.isNotEmpty()) {
            throw GradleException("Missing requested ABIs $missingAbis across assembled APKs (covered: $coveredAbis)")
        }
    }
}
