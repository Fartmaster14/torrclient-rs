package com.torrclient.rs.core.player

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import androidx.core.content.ContextCompat
import com.torrclient.rs.core.network.ServerReadinessProbe
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object ServerIpcContract {
    const val PACKAGE_NAME = "com.torrclient.rs.server"
    const val SERVICE_CLASS = "com.torrclient.rs.server.TorrServerService"
    const val PERMISSION = "com.torrclient.rs.permission.CONTROL_SERVER"
    const val MSG_START = 1
    const val MSG_STOP = 2
    const val MSG_CONFIGURE = 3
    const val MSG_GET_STATUS = 4
    const val MSG_ACK = 100
    const val KEY_ACK_OK = "ack_ok"
    const val KEY_ACK_ERROR = "ack_error"
    const val KEY_BIND_ADDR = "bind_addr"
    const val KEY_AUTO_START = "auto_start"
    const val KEY_READ_ONLY = "read_only"
    const val KEY_HTTP_AUTH = "http_auth"
    const val KEY_WORKER_THREADS = "worker_threads"
    const val KEY_ROOT_KEEP_ALIVE = "root_keep_alive"
    const val ACTION_REQUEST_BATTERY_EXEMPTION = "com.torrclient.rs.server.ACTION_REQUEST_BATTERY_EXEMPTION"
    const val ACCESSIBILITY_SERVICE_CLASS = "com.torrclient.rs.server.KeepAliveAccessibilityService"
}

internal data class IpcReply(
    val acked: Boolean,
    val ok: Boolean = acked,
    val error: String? = null,
    val rootKeepAlive: Boolean? = null,
    val autoStartOnBoot: Boolean? = null,
)

internal fun interface CompanionIpcTransport {
    suspend fun send(what: Int, payload: Map<String, Any>): IpcReply
}

internal suspend fun executeIpcBindAndSend(
    timeoutMs: Long,
    bind: (ServiceConnection) -> Boolean,
    unbind: (ServiceConnection) -> Unit,
    sendAndAwaitAck: suspend (binder: IBinder, registerDisconnect: (() -> Unit) -> Unit) -> IpcReply?,
): IpcReply {
    var attemptedBind = false
    var conn: ServiceConnection? = null
    var disconnectedBeforeSend = false
    var disconnectListener: (() -> Unit)? = null
    return try {
        val binder = withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<IBinder?> { cont ->
                val serviceConn = object : ServiceConnection {
                    override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                        if (cont.isActive) {
                            cont.resume(service)
                        }
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        disconnectedBeforeSend = true
                        disconnectListener?.invoke()
                        if (cont.isActive) {
                            cont.resume(null)
                        }
                    }

                    override fun onBindingDied(name: ComponentName?) {
                        disconnectedBeforeSend = true
                        disconnectListener?.invoke()
                        if (cont.isActive) {
                            cont.resume(null)
                        }
                    }

                    override fun onNullBinding(name: ComponentName?) {
                        disconnectedBeforeSend = true
                        disconnectListener?.invoke()
                        if (cont.isActive) {
                            cont.resume(null)
                        }
                    }
                }
                conn = serviceConn
                attemptedBind = true
                val bound = runCatching { bind(serviceConn) }.getOrDefault(false)
                if (!bound && cont.isActive) {
                    cont.resume(null)
                }
            }
        } ?: return IpcReply(acked = false)

        if (disconnectedBeforeSend) {
            return IpcReply(acked = false)
        }
        val ackedResult = withTimeoutOrNull(timeoutMs) {
            sendAndAwaitAck(binder) { callback ->
                disconnectListener = callback
                if (disconnectedBeforeSend) {
                    callback()
                }
            }
        }
        ackedResult ?: IpcReply(acked = false)
    } finally {
        val activeConn = conn
        if (attemptedBind && activeConn != null) {
            runCatching { unbind(activeConn) }
        }
    }
}

class CompanionServerController private constructor(
    private val context: Context,
    private val readinessProbe: ServerReadinessProbe,
    private val ioDispatcher: CoroutineDispatcher,
    private val scope: CoroutineScope,
    private val customIpcTransport: CompanionIpcTransport?,
    private val companionInstalledOverride: Boolean?,
) : LocalServerController {

    constructor(
        context: Context,
        readinessProbe: ServerReadinessProbe,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    ) : this(
        context = context,
        readinessProbe = readinessProbe,
        ioDispatcher = ioDispatcher,
        scope = scope,
        customIpcTransport = null,
        companionInstalledOverride = null,
    )

    internal constructor(
        context: Context,
        readinessProbe: ServerReadinessProbe,
        ipcTransport: CompanionIpcTransport,
        companionInstalled: Boolean = true,
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + ioDispatcher),
    ) : this(
        context = context,
        readinessProbe = readinessProbe,
        ioDispatcher = ioDispatcher,
        scope = scope,
        customIpcTransport = ipcTransport,
        companionInstalledOverride = companionInstalled,
    )

    private val _companionInfo = MutableStateFlow(readCompanionInfo())
    override val companionInfo: StateFlow<CompanionServerInfo> = _companionInfo.asStateFlow()

    private val _isServerReachable = MutableStateFlow(false)
    override val isServerReachable: StateFlow<Boolean> = _isServerReachable.asStateFlow()

    override fun refreshCompanionInfo(): CompanionServerInfo {
        val info = readCompanionInfo()
        _companionInfo.value = info
        return info
    }

    override suspend fun ensureRunningAndReady(baseUrl: String): Boolean {
        val quickReady = try {
            readinessProbe.awaitReady(baseUrl, timeoutMs = 200L)
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
        if (quickReady) {
            _isServerReachable.value = true
            return true
        }
        val info = refreshCompanionInfo()
        if (!info.installed) {
            _isServerReachable.value = false
            return false
        }
        val port = baseUrl.toHttpUrlOrNull()?.port ?: 8090
        val sent = startServiceOrFallback("0.0.0.0:$port")
        if (!sent) {
            _isServerReachable.value = false
            return false
        }
        val ready = try {
            readinessProbe.awaitReady(baseUrl, timeoutMs = 8_000L)
            true
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
        _isServerReachable.value = ready
        return ready
    }

    override fun startLocalServer(bindAddr: String) {
        scope.launch {
            if (!refreshCompanionInfo().installed) {
                _isServerReachable.value = false
                return@launch
            }
            startServiceOrFallback(bindAddr)
        }
    }

    override suspend fun stopLocalServer(): Boolean {
        if (!refreshCompanionInfo().installed) {
            _isServerReachable.value = false
            return false
        }
        val stopIntent = Intent(ACTION_STOP).apply {
            component = ComponentName(ServerIpcContract.PACKAGE_NAME, ServerIpcContract.SERVICE_CLASS)
        }
        val stoppedDirectly = try {
            context.startService(stopIntent) != null
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        }
        val delivered = if (stoppedDirectly) {
            true
        } else {
            val reply = sendIpcMessage(
                what = ServerIpcContract.MSG_STOP,
                payload = emptyMap(),
            )
            reply.acked && reply.ok
        }
        if (delivered) {
            _isServerReachable.value = false
        }
        return delivered
    }

    override suspend fun configureAutoStart(enabled: Boolean, localBindAddr: String?): Boolean {
        if (!refreshCompanionInfo().installed) return false
        val payload = buildMap<String, Any> {
            put(ServerIpcContract.KEY_AUTO_START, enabled)
            val cleanBind = localBindAddr?.trim()?.takeIf { it.isNotEmpty() }
            if (cleanBind != null) {
                put(ServerIpcContract.KEY_BIND_ADDR, cleanBind)
            }
        }
        val reply = sendIpcMessage(
            what = ServerIpcContract.MSG_CONFIGURE,
            payload = payload,
        )
        return reply.acked && reply.ok
    }

    override suspend fun configureRootKeepAlive(enabled: Boolean): Boolean {
        if (!refreshCompanionInfo().installed) return false
        val reply = sendIpcMessage(
            what = ServerIpcContract.MSG_CONFIGURE,
            payload = mapOf(ServerIpcContract.KEY_ROOT_KEEP_ALIVE to enabled),
        )
        return reply.acked && reply.ok
    }

    override suspend fun readCompanionBootAutoStart(fallback: Boolean): Boolean =
        withContext(ioDispatcher) {
            if (!refreshCompanionInfo().installed) return@withContext fallback
            val reply = sendIpcMessage(
                what = ServerIpcContract.MSG_GET_STATUS,
                payload = emptyMap(),
            )
            if (reply.acked && reply.ok && reply.autoStartOnBoot != null) {
                reply.autoStartOnBoot
            } else {
                fallback
            }
        }

    override suspend fun readKeepAliveStatus(fallbackRootKeepAlive: Boolean): KeepAliveStatus =
        withContext(ioDispatcher) {
            val installed = refreshCompanionInfo().installed
            val rootKeepAlive = if (installed) {
                val reply = sendIpcMessage(
                    what = ServerIpcContract.MSG_GET_STATUS,
                    payload = emptyMap(),
                )
                reply.rootKeepAlive ?: fallbackRootKeepAlive
            } else {
                fallbackRootKeepAlive
            }
            KeepAliveStatusHelper.readStatus(context, rootKeepAlive)
        }

    private fun readCompanionInfo(): CompanionServerInfo {
        if (companionInstalledOverride != null) {
            return CompanionServerInfo(installed = companionInstalledOverride)
        }
        val pkgInfo = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    ServerIpcContract.PACKAGE_NAME,
                    PackageManager.PackageInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(ServerIpcContract.PACKAGE_NAME, 0)
            }
        }.getOrNull() ?: return CompanionServerInfo(installed = false)

        val versionCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            pkgInfo.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            pkgInfo.versionCode.toLong()
        }
        return CompanionServerInfo(
            installed = true,
            versionName = pkgInfo.versionName.orEmpty(),
            versionCode = versionCode,
        )
    }

    private suspend fun startServiceOrFallback(bindAddr: String): Boolean {
        val startIntent = Intent(ACTION_START).apply {
            component = ComponentName(ServerIpcContract.PACKAGE_NAME, ServerIpcContract.SERVICE_CLASS)
            putExtra(EXTRA_BIND_ADDR, bindAddr)
        }
        val component = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(startIntent)
            } else {
                context.startService(startIntent)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
        if (component != null) {
            return true
        }
        val reply = sendIpcMessage(
            what = ServerIpcContract.MSG_START,
            payload = mapOf(ServerIpcContract.KEY_BIND_ADDR to bindAddr),
        )
        return reply.acked && reply.ok
    }

    private suspend fun sendIpcMessage(what: Int, payload: Map<String, Any>): IpcReply {
        customIpcTransport?.let { transport ->
            return transport.send(what, payload)
        }
        val intent = Intent().setClassName(ServerIpcContract.PACKAGE_NAME, ServerIpcContract.SERVICE_CLASS)
        val bindFlags = Context.BIND_AUTO_CREATE or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) Context.BIND_INCLUDE_CAPABILITIES else 0)
        val bundle = Bundle().apply {
            payload.forEach { (key, value) ->
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is String -> putString(key, value)
                }
            }
        }
        return executeIpcBindAndSend(
            timeoutMs = BIND_TIMEOUT_MS,
            bind = { conn -> context.bindService(intent, conn, bindFlags) },
            unbind = { conn -> context.unbindService(conn) },
            sendAndAwaitAck = { binder, registerDisconnect ->
                val messenger = Messenger(binder)
                val ackDeferred = CompletableDeferred<IpcReply>()
                registerDisconnect { ackDeferred.complete(IpcReply(acked = false)) }
                val replyMessenger = Messenger(
                    object : Handler(Looper.getMainLooper()) {
                        override fun handleMessage(msg: Message) {
                            if (msg.what == ServerIpcContract.MSG_ACK) {
                                val data = msg.data
                                val ok = data?.getBoolean(ServerIpcContract.KEY_ACK_OK, true) ?: true
                                val error = if (!ok) data?.getString(ServerIpcContract.KEY_ACK_ERROR) else null
                                val rootKeepAlive = if (data != null && data.containsKey(ServerIpcContract.KEY_ROOT_KEEP_ALIVE)) {
                                    data.getBoolean(ServerIpcContract.KEY_ROOT_KEEP_ALIVE)
                                } else {
                                    null
                                }
                                val autoStartOnBoot = if (data != null && data.containsKey(ServerIpcContract.KEY_AUTO_START)) {
                                    data.getBoolean(ServerIpcContract.KEY_AUTO_START)
                                } else {
                                    null
                                }
                                ackDeferred.complete(
                                    IpcReply(
                                        acked = true,
                                        ok = ok,
                                        error = error,
                                        rootKeepAlive = rootKeepAlive,
                                        autoStartOnBoot = autoStartOnBoot,
                                    ),
                                )
                            }
                        }
                    },
                )
                val msg = Message.obtain(null, what).apply {
                    data = bundle
                    replyTo = replyMessenger
                }
                val sent = runCatching {
                    messenger.send(msg)
                    true
                }.getOrDefault(false)
                if (!sent) {
                    IpcReply(acked = false)
                } else {
                    ackDeferred.await()
                }
            },
        )
    }

    private companion object {
        const val BIND_TIMEOUT_MS = 3_000L
        const val ACTION_START = "com.torrclient.rs.server.ACTION_START"
        const val ACTION_STOP = "com.torrclient.rs.server.ACTION_STOP"
        const val EXTRA_BIND_ADDR = "extra_bind_addr"
    }
}
