package com.torrclient.rs.server

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import androidx.core.content.ContextCompat

/**
 * Zero-CPU AccessibilityService used solely to raise process priority and respawn
 * [TorrServerService] after an LMK kill when it was expected to stay running.
 */
class KeepAliveAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        if (!TorrServerService.runningState.value) {
            val bootCount = ServerPrefs.currentBootCount(this)
            val shouldStart = ServerPrefs.wasRunningInCurrentBoot(this, bootCount)
            if (shouldStart) {
                val bindAddr = ServerPrefs.getBindAddr(this)
                runCatching {
                    ContextCompat.startForegroundService(
                        this,
                        TorrServerService.createStartIntent(this, bindAddr = bindAddr),
                    )
                }
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit
}
