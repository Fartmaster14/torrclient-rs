import groovy.json.JsonOutput
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
}

apply(from = rootProject.file("gradle/rust-sdk.gradle.kts"))

val useRustCore = extra["useRustCore"] as Boolean
val rustCoreVersion = extra["rustCoreVersion"] as String
val rustCoreCommit = extra["rustCoreCommit"] as String
@Suppress("UNCHECKED_CAST")
val rustResolvedAbis = extra["rustResolvedAbis"] as List<String>
@Suppress("UNCHECKED_CAST")
val rustGenJniLibsDir = extra["rustGenJniLibsDir"] as Provider<Directory>
@Suppress("UNCHECKED_CAST")
val rustGenKotlinDir = extra["rustGenKotlinDir"] as Provider<Directory>

// Production signing comes from CI secrets (or local gradle properties); debug signing is the fallback.
// :app and :server-app MUST share one signer: the companion IPC permission is signature-protected.
val releaseKeystoreFile = (
    System.getenv("ANDROID_KEYSTORE_FILE")
        ?: providers.gradleProperty("androidKeystoreFile").orNull
    )?.takeIf { it.isNotBlank() }?.let { rootProject.file(it) }
val releaseKeystorePassword = (
    System.getenv("ANDROID_KEYSTORE_PASSWORD")
        ?: providers.gradleProperty("androidKeystorePassword").orNull
    )?.takeIf { it.isNotBlank() }
val releaseKeyAlias = (
    System.getenv("ANDROID_KEY_ALIAS")
        ?: providers.gradleProperty("androidKeyAlias").orNull
    )?.takeIf { it.isNotBlank() }
val releaseKeyPassword = (
    System.getenv("ANDROID_KEY_PASSWORD")
        ?: providers.gradleProperty("androidKeyPassword").orNull
    )?.takeIf { it.isNotBlank() }
val hasReleaseSigning = releaseKeystoreFile?.isFile == true &&
    releaseKeystorePassword != null && releaseKeyAlias != null && releaseKeyPassword != null

val appVersionCode = providers.gradleProperty("appVersionCode").orNull?.toIntOrNull() ?: 1
val appVersionName = providers.gradleProperty("appVersionName").orNull?.takeIf { it.isNotBlank() } ?: "0.1.0"

android {
    namespace = "com.torrclient.rs.server"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.torrclient.rs.server"
        minSdk = 24
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("boolean", "USE_RUST_CORE", useRustCore.toString())
        buildConfigField("String", "RUST_CORE_VERSION", "\"$rustCoreVersion\"")
        buildConfigField("String", "RUST_CORE_COMMIT", "\"$rustCoreCommit\"")
    }

    if (useRustCore && rustResolvedAbis.isNotEmpty()) {
        splits {
            abi {
                isEnable = true
                reset()
                include(*rustResolvedAbis.toTypedArray())
                isUniversalApk = false
            }
        }
    }

    sourceSets.named("main") {
        if (useRustCore) {
            kotlin.srcDir("src/rust/java")
            kotlin.srcDir(rustGenKotlinDir.get().asFile)
            jniLibs.srcDir(rustGenJniLibsDir.get().asFile)
        } else {
            kotlin.srcDir("src/stub/java")
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseKeystoreFile
                storePassword = releaseKeystorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                signingConfigs.getByName("debug")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core.ktx)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}

tasks.register("packageServerDist") {
    group = "distribution"
    description = "Copies assembled :server-app APKs to outputs/server-dist/ and generates server-manifest.json."
    mustRunAfter(tasks.matching { it.name in setOf("assembleDebug", "assembleRelease", "packageDebug", "packageRelease") })
    doLast {
        val apkRoot = project.layout.buildDirectory.dir("outputs/apk").get().asFile
        val reqNames = gradle.startParameter.taskNames.map { it.lowercase() }
        val wantDebug = reqNames.any { it.contains("debug") }
        val wantRelease = reqNames.any { it.contains("release") }

        val debugDir = File(apkRoot, "debug")
        val releaseDir = File(apkRoot, "release")
        val chosenDir = when {
            wantRelease && !wantDebug -> releaseDir
            wantDebug && !wantRelease -> debugDir
            releaseDir.isDirectory && releaseDir.listFiles()?.any { it.extension == "apk" } == true -> releaseDir
            else -> debugDir
        }
        val apks = chosenDir.takeIf { it.isDirectory }?.listFiles()
            ?.filter { it.isFile && it.extension == "apk" }
            ?.sortedBy { it.name }
            .orEmpty()
        if (apks.isEmpty()) {
            throw GradleException("No assembled :server-app APKs found under '${chosenDir.absolutePath}'. Run assembleDebug or assembleRelease first.")
        }

        val distDir = project.layout.buildDirectory.dir("outputs/server-dist").get().asFile
        if (distDir.exists()) {
            distDir.deleteRecursively()
        }
        distDir.mkdirs()

        val rawBaseUrl = (
            gradle.startParameter.projectProperties["manifestBaseUrl"]
                ?: (project.findProperty("manifestBaseUrl") as? String)
            )?.trim().orEmpty()
        val baseUrl = rawBaseUrl.trimEnd('/')

        val apksMap = linkedMapOf<String, Map<String, Any>>()
        apks.forEach { apk ->
            val targetApk = File(distDir, apk.name)
            apk.copyTo(targetApk, overwrite = true)

            val detectedAbis = ZipFile(targetApk).use { zip ->
                zip.entries().asSequence()
                    .map { it.name }
                    .mapNotNull { name ->
                        Regex("^lib/([^/]+)/[^/]+\\.so$").find(name)?.groupValues?.get(1)
                    }
                    .distinct()
                    .sorted()
                    .toList()
            }
            val abiKey = when {
                detectedAbis.isEmpty() -> "universal"
                detectedAbis.size == 1 -> detectedAbis.first()
                else -> "universal"
            }

            val digest = MessageDigest.getInstance("SHA-256")
            targetApk.inputStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    digest.update(buf, 0, read)
                }
            }
            val sha256Hex = digest.digest().joinToString("") { "%02x".format(it) }
            val url = if (baseUrl.isNotEmpty()) "$baseUrl/${targetApk.name}" else targetApk.name

            apksMap[abiKey] = linkedMapOf(
                "url" to url,
                "sha256" to sha256Hex,
                "size" to targetApk.length(),
            )
        }

        val manifestPayload = linkedMapOf(
            "version" to (android.defaultConfig.versionName ?: "0.1.0"),
            "version_code" to (android.defaultConfig.versionCode ?: 1),
            "apks" to apksMap,
        )
        val manifestFile = File(distDir, "server-manifest.json")
        manifestFile.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(manifestPayload)), Charsets.UTF_8)
        logger.lifecycle("Packaged ${apks.size} APK(s) + ${manifestFile.name} into '${distDir.absolutePath}'")
    }
}
