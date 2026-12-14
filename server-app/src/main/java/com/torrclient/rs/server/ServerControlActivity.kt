package com.torrclient.rs.server

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.widget.Button
import android.widget.CheckBox
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class ServerControlActivity : Activity() {

    private var uiScope: CoroutineScope? = null
    private var stateJob: Job? = null
    private var bindingChecks = false
    private var viewsInitialized = false
    private var isBatteryTrampoline = false
    private var batteryPromptStartedAtMs = 0L

    private lateinit var tvStatus: TextView
    private lateinit var tvUrl: TextView
    private lateinit var tvEngineInfo: TextView
    private lateinit var btnToggleServer: Button
    private lateinit var cbAutoStart: CheckBox
    private lateinit var btnBatteryOpt: Button
    private lateinit var btnAccessibility: Button
    private lateinit var cbRootKeepAlive: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (handleBatteryExemptionIntent(intent)) {
            return
        }
        setContentView(R.layout.activity_server_control)

        tvStatus = findViewById(R.id.tvStatus)
        tvUrl = findViewById(R.id.tvUrl)
        tvEngineInfo = findViewById(R.id.tvEngineInfo)
        btnToggleServer = findViewById(R.id.btnToggleServer)
        cbAutoStart = findViewById(R.id.cbAutoStart)
        btnBatteryOpt = findViewById(R.id.btnBatteryOpt)
        btnAccessibility = findViewById(R.id.btnAccessibility)
        cbRootKeepAlive = findViewById(R.id.cbRootKeepAlive)
        viewsInitialized = true

        tvEngineInfo.text = if (BuildConfig.USE_RUST_CORE) {
            "torrserver-rs ${BuildConfig.RUST_CORE_VERSION} (${BuildConfig.RUST_CORE_COMMIT})"
        } else {
            "StubServerEngine (dev)"
        }

        syncKeepAliveUi()
        cbAutoStart.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingChecks) {
                ServerPrefs.setAutoStartOnBoot(this, isChecked)
            }
        }
        btnBatteryOpt.setOnClickListener {
            openBatteryOptimizationSettings(asTrampoline = false)
        }
        btnAccessibility.setOnClickListener {
            openAccessibilitySettings()
        }
        cbRootKeepAlive.setOnCheckedChangeListener { _, isChecked ->
            if (!bindingChecks) {
                ServerPrefs.setRootKeepAlive(this, isChecked)
                if (isChecked && TorrServerService.runningState.value) {
                    val appCtx = applicationContext
                    uiScope?.launch(Dispatchers.IO) {
                        RootKeepAliveHelper.apply(Process.myPid(), appCtx.packageName)
                    }
                }
            }
        }

        btnToggleServer.setOnClickListener {
            if (TorrServerService.runningState.value) {
                startService(TorrServerService.createStopIntent(this))
            } else {
                val bindAddr = ServerPrefs.getBindAddr(this)
                ContextCompat.startForegroundService(
                    this,
                    TorrServerService.createStartIntent(this, bindAddr = bindAddr),
                )
            }
        }
        btnToggleServer.requestFocus()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleBatteryExemptionIntent(intent)
    }

    override fun onStart() {
        super.onStart()
        if (isBatteryTrampoline || isFinishing || !viewsInitialized) {
            return
        }
        syncKeepAliveUi()
        val scope = MainScope()
        uiScope = scope
        stateJob = scope.launch {
            TorrServerService.runningState.collect { running ->
                renderState(running)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (isBatteryTrampoline || isFinishing || !viewsInitialized) {
            return
        }
        syncKeepAliveUi()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_BATTERY_OPT) {
            val elapsed = SystemClock.elapsedRealtime() - batteryPromptStartedAtMs
            if (!isIgnoringBatteryOptimizations() && elapsed < FAST_DISMISS_THRESHOLD_MS) {
                launchBatteryFallbackSettings(showToastOnFail = !isBatteryTrampoline)
            }
            if (isBatteryTrampoline) {
                finish()
            } else if (viewsInitialized && !isFinishing) {
                syncKeepAliveUi()
            }
        }
    }

    private fun syncKeepAliveUi() {
        bindingChecks = true
        cbAutoStart.isChecked = ServerPrefs.isAutoStartOnBoot(this)
        cbRootKeepAlive.isChecked = ServerPrefs.isRootKeepAlive(this)
        bindingChecks = false

        btnBatteryOpt.setText(
            if (isIgnoringBatteryOptimizations()) {
                R.string.keep_alive_battery_exempt
            } else {
                R.string.keep_alive_battery_restricted
            },
        )
        btnAccessibility.setText(
            if (isAccessibilityEnabled()) {
                R.string.keep_alive_accessibility_on
            } else {
                R.string.keep_alive_accessibility_off
            },
        )
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = runCatching { getSystemService(POWER_SERVICE) as? PowerManager }.getOrNull()
        return runCatching { pm?.isIgnoringBatteryOptimizations(packageName) == true }.getOrDefault(false)
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabledServices = runCatching {
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        }.getOrNull() ?: return false
        val fullComponent = "$packageName/${ServerIpcContract.ACCESSIBILITY_SERVICE_CLASS}"
        val shortClass = if (ServerIpcContract.ACCESSIBILITY_SERVICE_CLASS.startsWith("$packageName.")) {
            ServerIpcContract.ACCESSIBILITY_SERVICE_CLASS.removePrefix(packageName)
        } else {
            ".${ServerIpcContract.ACCESSIBILITY_SERVICE_CLASS.substringAfterLast('.')}"
        }
        val shortComponent = "$packageName/$shortClass"
        return enabledServices
            .split(':')
            .any { entry ->
                val trimmed = entry.trim()
                trimmed == fullComponent || trimmed == shortComponent
            }
    }

    private fun handleBatteryExemptionIntent(incoming: Intent?): Boolean {
        if (incoming?.action != ServerIpcContract.ACTION_REQUEST_BATTERY_EXEMPTION) {
            return false
        }
        openBatteryOptimizationSettings(asTrampoline = true)
        return true
    }

    private fun openBatteryOptimizationSettings(asTrampoline: Boolean) {
        if (asTrampoline) {
            isBatteryTrampoline = true
        }
        if (isIgnoringBatteryOptimizations()) {
            launchBatteryFallbackSettings(showToastOnFail = !asTrampoline)
            if (asTrampoline) {
                finish()
            }
            return
        }

        val reqIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:$packageName")
        }
        if (resolvesToRealActivity(reqIntent)) {
            batteryPromptStartedAtMs = SystemClock.elapsedRealtime()
            @Suppress("DEPRECATION")
            val launched = runCatching {
                startActivityForResult(reqIntent, REQ_BATTERY_OPT)
                true
            }.getOrDefault(false)
            if (launched) {
                return
            }
        }

        launchBatteryFallbackSettings(showToastOnFail = !asTrampoline)
        if (asTrampoline) {
            finish()
        }
    }

    private fun launchBatteryFallbackSettings(showToastOnFail: Boolean) {
        val batteryListIntent = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        val batteryListIsStub = !resolvesToRealActivity(batteryListIntent)
        val fallbacks = listOf(
            batteryListIntent,
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            },
            Intent(Settings.ACTION_SETTINGS),
        ).filter { resolvesToRealActivity(it) }
        val launched = launchFirstAvailable(fallbacks)
        if (launched && batteryListIsStub && showToastOnFail) {
            Toast.makeText(this, R.string.keep_alive_battery_tv_hint, Toast.LENGTH_LONG).show()
        } else if (!launched && showToastOnFail) {
            Toast.makeText(this, R.string.keep_alive_battery_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun openAccessibilitySettings() {
        val candidates = listOf(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        ).filter { resolvesToRealActivity(it) }
        if (!launchFirstAvailable(candidates)) {
            Toast.makeText(this, R.string.keep_alive_accessibility_unavailable, Toast.LENGTH_SHORT).show()
        }
    }

    private fun resolvesToRealActivity(intent: Intent): Boolean {
        val info = runCatching {
            packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
        }.getOrNull() ?: return false
        return !isStubActivityName(info.activityInfo?.name)
    }

    private fun isStubActivityName(className: String?): Boolean {
        val trimmed = className?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        return trimmed.endsWith("EmptyStubActivity", ignoreCase = true) ||
            trimmed.contains("StubActivity", ignoreCase = true)
    }

    private fun launchFirstAvailable(intents: List<Intent>): Boolean {
        for (candidate in intents) {
            val launched = runCatching {
                startActivity(candidate)
                true
            }.getOrDefault(false)
            if (launched) return true
        }
        return false
    }

    override fun onStop() {
        stateJob?.cancel()
        stateJob = null
        uiScope?.cancel()
        uiScope = null
        super.onStop()
    }

    private fun renderState(running: Boolean) {
        val bindAddr = ServerPrefs.getBindAddr(this)
        val port = bindAddr.substringAfterLast(':', "8090").toIntOrNull() ?: 8090
        val ip = resolveLocalIpv4()
        tvUrl.text = "http://$ip:$port"
        if (running) {
            tvStatus.setText(R.string.server_status_running)
            tvStatus.setTextColor(0xFF22C55E.toInt())
            btnToggleServer.setText(R.string.server_action_stop)
        } else {
            tvStatus.setText(R.string.server_status_stopped)
            tvStatus.setTextColor(0xFFEF4444.toInt())
            btnToggleServer.setText(R.string.server_action_start)
        }
    }

    private fun resolveLocalIpv4(): String {
        val interfaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
            ?: return "127.0.0.1"
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            if (!runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)) continue
            val addrs = iface.inetAddresses
            while (addrs.hasMoreElements()) {
                val addr = addrs.nextElement()
                if (addr is Inet4Address && !addr.isLoopbackAddress) {
                    return addr.hostAddress ?: continue
                }
            }
        }
        return "127.0.0.1"
    }

    private companion object {
        const val REQ_BATTERY_OPT = 1001
        const val FAST_DISMISS_THRESHOLD_MS = 350L
    }
}
