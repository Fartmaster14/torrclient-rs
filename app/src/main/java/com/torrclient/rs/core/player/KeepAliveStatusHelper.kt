package com.torrclient.rs.core.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.compose.runtime.Immutable

@Immutable
data class KeepAliveStatus(
    val batteryExempt: Boolean = false,
    val accessibilityEnabled: Boolean = false,
    val rootKeepAliveEnabled: Boolean = false,
)

object KeepAliveStatusHelper {

    fun isAccessibilityEnabled(
        enabledServices: String?,
        packageName: String,
        serviceClass: String,
    ): Boolean {
        if (enabledServices.isNullOrBlank()) return false
        val shortClass = if (serviceClass.startsWith("$packageName.")) {
            serviceClass.removePrefix(packageName)
        } else {
            ".${serviceClass.substringAfterLast('.')}"
        }
        val fullComponent = "$packageName/$serviceClass"
        val shortComponent = "$packageName/$shortClass"
        return enabledServices
            .split(':')
            .any { entry ->
                val trimmed = entry.trim()
                trimmed == fullComponent || trimmed == shortComponent
            }
    }

    fun readStatus(context: Context, rootKeepAliveEnabled: Boolean): KeepAliveStatus {
        val pm = runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
        val batteryExempt = runCatching {
            pm?.isIgnoringBatteryOptimizations(ServerIpcContract.PACKAGE_NAME) == true
        }.getOrDefault(false)
        val enabledServices = runCatching {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull()
        val accessibilityEnabled = isAccessibilityEnabled(
            enabledServices = enabledServices,
            packageName = ServerIpcContract.PACKAGE_NAME,
            serviceClass = ServerIpcContract.ACCESSIBILITY_SERVICE_CLASS,
        )
        return KeepAliveStatus(
            batteryExempt = batteryExempt,
            accessibilityEnabled = accessibilityEnabled,
            rootKeepAliveEnabled = rootKeepAliveEnabled,
        )
    }

    fun openBatteryExemption(context: Context): Boolean {
        val pkg = ServerIpcContract.PACKAGE_NAME
        val pm = runCatching { context.getSystemService(Context.POWER_SERVICE) as? PowerManager }.getOrNull()
        val alreadyExempt = runCatching { pm?.isIgnoringBatteryOptimizations(pkg) == true }.getOrDefault(false)
        val directReqIntent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$pkg"),
        )
        val hasDirectBatteryPrompt = resolvesToRealActivity(context, directReqIntent)

        val candidates = if (hasDirectBatteryPrompt) {
            batteryExemptionActionOrder(alreadyExempt).mapNotNull { action ->
                when (action) {
                    ServerIpcContract.ACTION_REQUEST_BATTERY_EXEMPTION -> Intent(action).apply {
                        setClassName(pkg, "$pkg.ServerControlActivity")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS -> Intent(action).apply {
                        data = Uri.parse("package:$pkg")
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }.takeIf { resolvesToRealActivity(context, it) }
                    else -> Intent(action).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }.takeIf { resolvesToRealActivity(context, it) }
                }
            }
        } else {
            listOf(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                    data = Uri.parse("package:$pkg")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
                Intent(Settings.ACTION_SETTINGS).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                },
            ).filter { resolvesToRealActivity(context, it) }
        }

        val launched = tryLaunchFirst(context, candidates)
        if (launched && !hasDirectBatteryPrompt) {
            runCatching {
                Toast.makeText(
                    context,
                    "Откройте Спецдоступ → Энергосбережение, включите Root-удержание или выдайте через adb",
                    Toast.LENGTH_LONG,
                ).show()
            }
        }
        return launched
    }

    fun openAccessibilitySettings(context: Context): Boolean {
        val candidates = listOf(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            Intent(Settings.ACTION_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        ).filter { resolvesToRealActivity(context, it) }
        return tryLaunchFirst(context, candidates)
    }

    private fun resolvesToRealActivity(context: Context, intent: Intent): Boolean {
        val info = runCatching {
            context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrNull() ?: return false
        return !isStubActivityName(info.activityInfo?.name)
    }

    private fun tryLaunchFirst(context: Context, intents: List<Intent>): Boolean {
        for (intent in intents) {
            try {
                context.startActivity(intent)
                return true
            } catch (_: ActivityNotFoundException) {
                // Try fallback settings screen.
            } catch (_: SecurityException) {
                // Try fallback settings screen.
            }
        }
        return false
    }
}

internal fun isStubActivityName(className: String?): Boolean {
    val trimmed = className?.trim().orEmpty()
    if (trimmed.isEmpty()) return false
    return trimmed.endsWith("EmptyStubActivity", ignoreCase = true) ||
        trimmed.contains("StubActivity", ignoreCase = true)
}

internal fun batteryExemptionActionOrder(alreadyExempt: Boolean): List<String> =
    if (alreadyExempt) {
        listOf(
            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
    } else {
        listOf(
            ServerIpcContract.ACTION_REQUEST_BATTERY_EXEMPTION,
            Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS,
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Settings.ACTION_SETTINGS,
        )
    }
