package com.torrclient.rs.core.installer

import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.IntentCompat
import com.torrclient.rs.App
import java.util.concurrent.Executors

class CompanionInstallReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent == null) return
        val appContext = context.applicationContext
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        when (status) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirmIntent = IntentCompat.getParcelableExtra(
                    intent,
                    Intent.EXTRA_INTENT,
                    Intent::class.java,
                )
                if (confirmIntent != null) {
                    confirmIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    runCatching {
                        context.startActivity(confirmIntent)
                        CompanionInstallBus.emit(CompanionInstallState.AwaitingUserConfirmation)
                    }.onFailure { err ->
                        deleteCachedApkAsync(appContext)
                        CompanionInstallBus.emit(
                            CompanionInstallState.Failed(err.message ?: "Не удалось открыть экран установки"),
                        )
                    }
                } else {
                    deleteCachedApkAsync(appContext)
                    CompanionInstallBus.emit(CompanionInstallState.Failed("Не получен экран подтверждения установки"))
                }
            }

            PackageInstaller.STATUS_SUCCESS -> {
                deleteCachedApkAsync(appContext)
                (appContext as? App)?.appContainer?.localServerController?.refreshCompanionInfo()
                CompanionInstallBus.emit(CompanionInstallState.Installed)
            }

            else -> {
                deleteCachedApkAsync(appContext)
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
                    ?.takeIf { it.isNotBlank() }
                    ?: "Ошибка установки ($status)"
                CompanionInstallBus.emit(CompanionInstallState.Failed(msg))
            }
        }
    }

    private fun deleteCachedApkAsync(context: Context) {
        val pending = goAsync()
        cleanupExecutor.execute {
            try {
                runCatching { CompanionServerInstaller.cachedApkFile(context).delete() }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val cleanupExecutor = Executors.newSingleThreadExecutor()
        fun openUnknownSourcesSettings(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return try {
                context.startActivity(intent)
                true
            } catch (_: ActivityNotFoundException) {
                false
            }
        }
    }
}
