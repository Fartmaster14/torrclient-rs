package com.torrclient.rs.server

import android.content.Context
import android.provider.Settings

internal object ServerPrefs {
    private const val PREFS_NAME = "torrserver_companion_prefs"
    private const val KEY_BIND_ADDR = "bind_addr"
    private const val KEY_AUTO_START_ON_BOOT = "auto_start_on_boot"
    private const val KEY_ROOT_KEEP_ALIVE = "root_keep_alive"
    private const val KEY_DESIRED_RUNNING = "desired_running"
    private const val KEY_DESIRED_BOOT_COUNT = "desired_boot_count"
    const val DEFAULT_BIND_ADDR = "0.0.0.0:8090"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getBindAddr(context: Context): String =
        prefs(context).getString(KEY_BIND_ADDR, DEFAULT_BIND_ADDR)
            ?.takeIf { it.isNotBlank() }
            ?: DEFAULT_BIND_ADDR

    fun setBindAddr(context: Context, bindAddr: String) {
        val clean = bindAddr.trim().takeIf { it.isNotBlank() } ?: return
        prefs(context).edit().putString(KEY_BIND_ADDR, clean).apply()
    }

    fun isAutoStartOnBoot(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_START_ON_BOOT, false)

    fun setAutoStartOnBoot(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_START_ON_BOOT, enabled).apply()
    }

    fun isRootKeepAlive(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ROOT_KEEP_ALIVE, false)

    fun setRootKeepAlive(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ROOT_KEEP_ALIVE, enabled).apply()
    }

    fun currentBootCount(context: Context): Int =
        runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0)
        }.getOrDefault(0)

    fun markDesiredRunning(
        context: Context,
        running: Boolean,
        bootCount: Int = currentBootCount(context),
    ) {
        prefs(context).edit()
            .putBoolean(KEY_DESIRED_RUNNING, running)
            .putInt(KEY_DESIRED_BOOT_COUNT, if (running) bootCount else -1)
            .apply()
    }

    fun wasRunningInCurrentBoot(
        context: Context,
        bootCount: Int = currentBootCount(context),
    ): Boolean {
        val p = prefs(context)
        return p.getBoolean(KEY_DESIRED_RUNNING, false) &&
            p.getInt(KEY_DESIRED_BOOT_COUNT, -1) == bootCount
    }
}
