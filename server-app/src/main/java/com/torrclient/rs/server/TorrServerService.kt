package com.torrclient.rs.server

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.core.content.ContextCompat
import com.torrclient.rs.server.engine.EngineFactory
import com.torrclient.rs.server.engine.LocalServerEngine
import com.torrclient.rs.server.engine.ServerConfig
import java.io.File
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * ForegroundService hosting the local TorrServer engine inside the companion APK.
 */
class TorrServerService : Service() {

    private val serviceJob = SupervisorJob()
    private val serviceScope = CoroutineScope(serviceJob + Dispatchers.IO)

    @Volatile private var hasStartedEngine: Boolean = false
    @Volatile private var engineGeneration: Long = 0L
    @Volatile private var latestStartId: Int = 0

    private val engine: LocalServerEngine by lazy {
        EngineFactory.create { _ ->
            EngineCoordinator.enqueueExternalStop(this, engineGeneration)
        }
    }

    private val messenger by lazy {
        Messenger(IncomingHandler())
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    private inner class IncomingHandler : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val data = msg.data
            when (msg.what) {
                ServerIpcContract.MSG_START -> {
                    val bindAddr = data.getString(ServerIpcContract.KEY_BIND_ADDR)
                        ?.takeIf { it.isNotBlank() }
                        ?: ServerPrefs.getBindAddr(applicationContext)
                    ServerPrefs.setBindAddr(applicationContext, bindAddr)
                    val readOnly = data.getBoolean(ServerIpcContract.KEY_READ_ONLY, false)
                    val httpAuth = data.getBoolean(ServerIpcContract.KEY_HTTP_AUTH, false)
                    val workerThreads = data.getInt(ServerIpcContract.KEY_WORKER_THREADS, 2)
                    val startResult = runCatching {
                        ContextCompat.startForegroundService(
                            applicationContext,
                            createStartIntent(
                                context = applicationContext,
                                bindAddr = bindAddr,
                                readOnly = readOnly,
                                httpAuth = httpAuth,
                                workerThreads = workerThreads,
                            ),
                        )
                    }
                    val component = startResult.getOrNull()
                    val err = startResult.exceptionOrNull()
                    val ok = component != null && err == null
                    if (!ok && err != null) {
                        Log.e("TorrServerService", "IncomingHandler failed to start foreground service", err)
                    }
                    val ackBundle = Bundle().apply {
                        putBoolean(ServerIpcContract.KEY_ACK_OK, ok)
                        if (!ok) {
                            putString(
                                ServerIpcContract.KEY_ACK_ERROR,
                                err?.message ?: "startForegroundService returned null component",
                            )
                        }
                    }
                    sendAck(msg.replyTo, ackBundle)
                }

                ServerIpcContract.MSG_STOP -> {
                    EngineCoordinator.enqueueStop(this@TorrServerService, null)
                    val ackBundle = Bundle().apply {
                        putBoolean(ServerIpcContract.KEY_ACK_OK, true)
                    }
                    sendAck(msg.replyTo, ackBundle)
                }

                ServerIpcContract.MSG_CONFIGURE -> {
                    if (data.containsKey(ServerIpcContract.KEY_AUTO_START)) {
                        ServerPrefs.setAutoStartOnBoot(
                            applicationContext,
                            data.getBoolean(ServerIpcContract.KEY_AUTO_START, false),
                        )
                    }
                    data.getString(ServerIpcContract.KEY_BIND_ADDR)
                        ?.takeIf { it.isNotBlank() }
                        ?.let { ServerPrefs.setBindAddr(applicationContext, it) }
                    if (data.containsKey(ServerIpcContract.KEY_ROOT_KEEP_ALIVE)) {
                        val rootEnabled = data.getBoolean(ServerIpcContract.KEY_ROOT_KEEP_ALIVE, false)
                        ServerPrefs.setRootKeepAlive(applicationContext, rootEnabled)
                        if (rootEnabled && _runningState.value) {
                            serviceScope.launch {
                                RootKeepAliveHelper.apply(Process.myPid(), packageName)
                            }
                        }
                    }
                    sendAck(msg.replyTo, statusBundle())
                }

                ServerIpcContract.MSG_GET_STATUS -> {
                    sendAck(msg.replyTo, statusBundle())
                }

                else -> super.handleMessage(msg)
            }
        }

        private fun statusBundle(): Bundle = Bundle().apply {
            putBoolean(ServerIpcContract.KEY_ACK_OK, true)
            putBoolean(ServerIpcContract.KEY_ROOT_KEEP_ALIVE, ServerPrefs.isRootKeepAlive(applicationContext))
            putBoolean(ServerIpcContract.KEY_AUTO_START, ServerPrefs.isAutoStartOnBoot(applicationContext))
        }

        private fun sendAck(replyTo: Messenger?, payload: Bundle? = null) {
            replyTo ?: return
            runCatching {
                val ack = Message.obtain(null, ServerIpcContract.MSG_ACK)
                if (payload != null) {
                    ack.data = payload
                }
                replyTo.send(ack)
            }.onFailure { err ->
                Log.w("TorrServerService", "Failed to send MSG_ACK", err)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
        when (intent?.action) {
            ACTION_STOP -> {
                EngineCoordinator.enqueueStop(this, startId)
                return START_NOT_STICKY
            }
        }

        val config = configFromIntent(intent)
        ServerPrefs.setBindAddr(applicationContext, config.bindAddr)
        val foregroundResult = runCatching { promoteToForeground(config.port()) }
        if (foregroundResult.isFailure) {
            Log.e(
                "TorrServerService",
                "Failed to promote TorrServerService to foreground",
                foregroundResult.exceptionOrNull(),
            )
            _runningState.value = false
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        EngineCoordinator.enqueueStart(this, startId, config)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Keep local server alive when UI task is swiped away.
    }

    override fun onDestroy() {
        releaseLocks()
        val started = hasStartedEngine
        val gen = engineGeneration
        if (started) {
            _runningState.value = false
            EngineCoordinator.enqueueTeardown(this, gen)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteToForeground(port: Int) {
        val notification = ServerNotification.build(this, port)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                ServerNotification.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
            )
        } else {
            startForeground(ServerNotification.NOTIFICATION_ID, notification)
        }
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
    }

    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = runCatching {
                getSystemService(Context.POWER_SERVICE) as? PowerManager
            }.getOrNull()
            if (pm != null) {
                runCatching {
                    wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "torrclient:server_wake").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }
            }
        }
        if (wifiLock == null) {
            val wm = runCatching {
                applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            }.getOrNull()
            if (wm != null) {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    @Suppress("DEPRECATION")
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                runCatching {
                    wifiLock = wm.createWifiLock(mode, "torrclient:server_wifi").apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                }
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun configFromIntent(intent: Intent?): ServerConfig {
        val dataDir = File(filesDir, "torrserver").absolutePath
        val bindAddr = intent?.getStringExtra(EXTRA_BIND_ADDR)?.takeIf { it.isNotBlank() }
            ?: ServerPrefs.getBindAddr(applicationContext)
        return ServerConfig(
            bindAddr = bindAddr,
            dataDir = dataDir,
            readOnly = intent?.getBooleanExtra(EXTRA_READ_ONLY, false) ?: false,
            httpAuth = intent?.getBooleanExtra(EXTRA_HTTP_AUTH, false) ?: false,
            searchWithoutAuth = intent?.getBooleanExtra(EXTRA_SEARCH_WITHOUT_AUTH, false) ?: false,
            workerThreads = intent?.getIntExtra(EXTRA_WORKER_THREADS, 2) ?: 2,
        )
    }

    private sealed interface ServerCommand {
        data class Start(
            val service: TorrServerService,
            val startId: Int,
            val config: ServerConfig,
        ) : ServerCommand

        data class Stop(
            val service: TorrServerService,
            val startId: Int?,
        ) : ServerCommand

        data class ExternalStop(
            val service: TorrServerService,
            val generation: Long,
        ) : ServerCommand

        data class Teardown(
            val service: TorrServerService,
            val generation: Long,
        ) : ServerCommand
    }

    private object EngineCoordinator {
        private val coordinatorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val commands = Channel<ServerCommand>(Channel.UNLIMITED)
        private val generationCounter = AtomicLong(0L)
        @Volatile private var activeGeneration: Long = 0L
        @Volatile private var activeService: TorrServerService? = null

        init {
            coordinatorScope.launch {
                for (cmd in commands) {
                    when (cmd) {
                        is ServerCommand.Start -> handleStart(cmd)
                        is ServerCommand.Stop -> handleStop(cmd)
                        is ServerCommand.ExternalStop -> handleExternalStopCmd(cmd)
                        is ServerCommand.Teardown -> handleTeardown(cmd)
                    }
                }
            }
        }

        fun enqueueStart(service: TorrServerService, startId: Int, config: ServerConfig) {
            commands.trySend(ServerCommand.Start(service, startId, config))
        }

        fun enqueueStop(service: TorrServerService, startId: Int?) {
            commands.trySend(ServerCommand.Stop(service, startId))
        }

        fun enqueueExternalStop(service: TorrServerService, generation: Long) {
            commands.trySend(ServerCommand.ExternalStop(service, generation))
        }

        fun enqueueTeardown(service: TorrServerService, generation: Long) {
            commands.trySend(ServerCommand.Teardown(service, generation))
        }

        private fun handleStart(cmd: ServerCommand.Start) {
            val service = cmd.service
            var generation = 0L
            try {
                File(cmd.config.dataDir).mkdirs()
                val alreadyRunning = service.engine.isRunning()
                generation = if (service.hasStartedEngine && alreadyRunning) {
                    service.engineGeneration
                } else {
                    generationCounter.incrementAndGet()
                }
                activeGeneration = generation
                activeService = service
                service.engineGeneration = generation
                if (!alreadyRunning) {
                    service.hasStartedEngine = true
                    service.acquireLocks()
                    service.engine.start(cmd.config)
                    _runningState.value = true
                    ServerPrefs.markDesiredRunning(service.applicationContext, true)
                    if (ServerPrefs.isRootKeepAlive(service.applicationContext)) {
                        coordinatorScope.launch {
                            RootKeepAliveHelper.apply(Process.myPid(), service.packageName)
                        }
                    }
                } else {
                    service.hasStartedEngine = true
                    _runningState.value = true
                    ServerPrefs.markDesiredRunning(service.applicationContext, true)
                }
            } catch (t: Throwable) {
                Log.e("TorrServerService", "Failed to start local server on ${cmd.config.bindAddr}", t)
                _runningState.value = false
                service.releaseLocks()
                if (generation != 0L && activeGeneration == generation) {
                    activeGeneration = 0L
                }
                service.stopForegroundCompat()
                service.stopSelfResult(cmd.startId)
            }
        }

        private fun handleStop(cmd: ServerCommand.Stop) {
            val service = cmd.service
            ServerPrefs.markDesiredRunning(service.applicationContext, false)
            if (service.hasStartedEngine) {
                runCatching {
                    if (service.engine.isRunning()) {
                        service.engine.stop()
                    }
                }
            }
            if (activeService === service || activeGeneration == service.engineGeneration) {
                activeGeneration = 0L
                _runningState.value = false
            }
            service.releaseLocks()
            service.stopForegroundCompat()
            val stopId = cmd.startId ?: service.latestStartId
            if (stopId != 0) {
                service.stopSelfResult(stopId)
            } else {
                service.stopSelf()
            }
        }

        private fun handleExternalStopCmd(cmd: ServerCommand.ExternalStop) {
            if (cmd.generation == 0L || cmd.generation != activeGeneration) {
                return
            }
            val service = cmd.service
            ServerPrefs.markDesiredRunning(service.applicationContext, false)
            activeGeneration = 0L
            _runningState.value = false
            service.releaseLocks()
            service.stopForegroundCompat()
            val stopId = service.latestStartId
            if (stopId != 0) {
                service.stopSelfResult(stopId)
            } else {
                service.stopSelf()
            }
        }

        private fun handleTeardown(cmd: ServerCommand.Teardown) {
            val service = cmd.service
            if (service.hasStartedEngine) {
                runCatching {
                    if (service.engine.isRunning()) {
                        service.engine.stop()
                    }
                }
            }
            if (cmd.generation != 0L && cmd.generation == activeGeneration) {
                activeGeneration = 0L
                _runningState.value = false
            }
        }
    }

    companion object {
        private val _runningState = MutableStateFlow(false)
        val runningState: StateFlow<Boolean> = _runningState.asStateFlow()

        const val ACTION_START = "com.torrclient.rs.server.ACTION_START"
        const val ACTION_STOP = "com.torrclient.rs.server.ACTION_STOP"

        const val EXTRA_BIND_ADDR = "extra_bind_addr"
        const val EXTRA_READ_ONLY = "extra_read_only"
        const val EXTRA_HTTP_AUTH = "extra_http_auth"
        const val EXTRA_SEARCH_WITHOUT_AUTH = "extra_search_without_auth"
        const val EXTRA_WORKER_THREADS = "extra_worker_threads"

        fun createStartIntent(
            context: Context,
            bindAddr: String = "0.0.0.0:8090",
            readOnly: Boolean = false,
            httpAuth: Boolean = false,
            searchWithoutAuth: Boolean = false,
            workerThreads: Int = 2,
        ): Intent = Intent(context, TorrServerService::class.java).apply {
            action = ACTION_START
            putExtra(EXTRA_BIND_ADDR, bindAddr)
            putExtra(EXTRA_READ_ONLY, readOnly)
            putExtra(EXTRA_HTTP_AUTH, httpAuth)
            putExtra(EXTRA_SEARCH_WITHOUT_AUTH, searchWithoutAuth)
            putExtra(EXTRA_WORKER_THREADS, workerThreads)
        }

        fun createStopIntent(context: Context): Intent =
            Intent(context, TorrServerService::class.java).setAction(ACTION_STOP)
    }
}
