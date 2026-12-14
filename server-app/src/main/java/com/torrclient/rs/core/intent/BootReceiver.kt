package com.torrclient.rs.core.intent

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.torrclient.rs.server.ServerPrefs
import com.torrclient.rs.server.TorrServerService

/**
 * Optionally starts the companion TorrServer foreground service on device boot
 * when enabled in [ServerPrefs].
 */
class BootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != QUICKBOOT_ACTION) {
            return
        }
        val appContext = context.applicationContext
        if (ServerPrefs.isAutoStartOnBoot(appContext)) {
            val bindAddr = ServerPrefs.getBindAddr(appContext)
            runCatching {
                ContextCompat.startForegroundService(
                    appContext,
                    TorrServerService.createStartIntent(appContext, bindAddr = bindAddr),
                )
            }
        } else {
            ServerPrefs.markDesiredRunning(appContext, false)
        }
    }

    private companion object {
        const val QUICKBOOT_ACTION = "android.intent.action.QUICKBOOT_POWERON"
    }
}
