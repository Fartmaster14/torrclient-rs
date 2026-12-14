import java.io.File
import java.util.Properties
import java.util.zip.ZipFile

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val serverManifestUrl: String = (
    gradle.startParameter.projectProperties["serverManifestUrl"]
        ?: localProperties.getProperty("server.manifest.url")
        ?: (project.findProperty("serverManifestUrl") as? String)
        ?: ""
    ).trim()
val escapedServerManifestUrl = serverManifestUrl
    .replace("\\", "\\\\")
    .replace("\"", "\\\"")

// Production signing comes from CI secrets (or local gradle properties); debug signing is the fallback.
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
    namespace = "com.torrclient.rs"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "com.torrclient.rs"
        minSdk = 24
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "SERVER_MANIFEST_URL", "\"$escapedServerManifestUrl\"")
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
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    debugImplementation(libs.androidx.compose.ui.tooling)

    implementation(libs.androidx.tv.material)

    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)

    implementation(libs.androidx.room3.runtime)
    ksp(libs.androidx.room3.compiler)
    implementation(libs.androidx.datastore.preferences)

    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.tvprovider)
    implementation(libs.androidx.profileinstaller)

    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)

    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.core.ktx)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}

tasks.register("verifyAppNoForbiddenNativeLibs") {
    group = "verification"
    description = "Verifies :app APKs contain zero Rust, JNA, or SQLite native .so libraries (invariant I3)."
    mustRunAfter(tasks.matching { it.name in setOf("assembleDebug", "assembleRelease", "packageDebug", "packageRelease") })
    doLast {
        val apkDir = project.layout.buildDirectory.dir("outputs/apk").get().asFile
        val reqNames = gradle.startParameter.taskNames.map { it.lowercase() }
        val wantDebug = reqNames.any { it.contains("debug") || it == "check" }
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
            throw GradleException("No :app APK found under '${apkDir.absolutePath}'. Run assembleDebug or assembleRelease first.")
        }
        val forbiddenRegex = Regex("""^lib/.+/(libtorrserver_core|libjnidispatch|libsqlite.*)\.so$""")
        apks.forEach { apk ->
            val forbidden = ZipFile(apk).use { zip ->
                zip.entries().asSequence()
                    .map { it.name }
                    .filter { forbiddenRegex.matches(it) }
                    .sorted()
                    .toList()
            }
            if (forbidden.isNotEmpty()) {
                throw GradleException("Forbidden native libraries found in ${apk.name}: $forbidden")
            }
            logger.lifecycle("  OK ${apk.name}: no forbidden Rust/JNA/SQLite .so libs")
        }
    }
}
