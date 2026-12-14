package com.torrclient.rs.core.player

import android.content.ComponentName
import android.content.ContextWrapper
import android.os.IBinder
import com.torrclient.rs.core.network.ServerReadinessProbe
import java.lang.reflect.Proxy
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CompanionServerControllerTest {

    @Test
    fun `ensureRunningAndReady returns true when echo responds even if companion is not installed`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("MatriX.150.rs-0.1.0"))
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val controller = CompanionServerController(
                context = ContextWrapper(null),
                readinessProbe = ServerReadinessProbe(),
            )
            assertFalse(controller.companionInfo.value.installed)
            assertTrue(controller.ensureRunningAndReady(baseUrl))
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `ensureRunningAndReady returns false cleanly when neither echo nor companion is present`() = runTest {
        val server = MockWebServer()
        server.start()
        val deadBaseUrl = server.url("/").toString().trimEnd('/')
        server.shutdown()

        val controller = CompanionServerController(
            context = ContextWrapper(null),
            readinessProbe = ServerReadinessProbe(),
        )
        assertFalse(controller.companionInfo.value.installed)
        assertFalse(controller.ensureRunningAndReady(deadBaseUrl))
    }

    @Test
    fun `isServerReachable transitions false to true on echo and resets to false on stopLocalServer`() = runTest {
        val server = MockWebServer()
        server.enqueue(MockResponse().setResponseCode(200).setBody("MatriX.150.rs-0.1.0"))
        server.start()
        try {
            val baseUrl = server.url("/").toString().trimEnd('/')
            val controller = CompanionServerController(
                context = ContextWrapper(null),
                readinessProbe = ServerReadinessProbe(),
            )
            assertFalse(controller.isServerReachable.value)
            assertTrue(controller.ensureRunningAndReady(baseUrl))
            assertTrue(controller.isServerReachable.value)

            controller.stopLocalServer()
            assertFalse(controller.isServerReachable.value)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun `executeIpcBindAndSend handles bind false and SecurityException with one guarded unbind and zero sends`() = runTest {
        var falseUnbindCalls = 0
        var falseSendCalls = 0
        val falseReply = executeIpcBindAndSend(
            timeoutMs = 50L,
            bind = { false },
            unbind = { falseUnbindCalls++ },
            sendAndAwaitAck = { _, _ ->
                falseSendCalls++
                IpcReply(acked = true)
            },
        )
        assertFalse(falseReply.acked)
        assertFalse(falseReply.ok)
        assertEquals(1, falseUnbindCalls)
        assertEquals(0, falseSendCalls)

        var secUnbindCalls = 0
        var secSendCalls = 0
        val secReply = executeIpcBindAndSend(
            timeoutMs = 50L,
            bind = { throw SecurityException("Permission denied") },
            unbind = { secUnbindCalls++ },
            sendAndAwaitAck = { _, _ ->
                secSendCalls++
                IpcReply(acked = true)
            },
        )
        assertFalse(secReply.acked)
        assertFalse(secReply.ok)
        assertEquals(1, secUnbindCalls)
        assertEquals(0, secSendCalls)
    }

    @Test
    fun `executeIpcBindAndSend returns ACK with rootKeepAlive and always unbinds`() = runTest {
        var unbindCalls = 0
        val reply = executeIpcBindAndSend(
            timeoutMs = 200L,
            bind = { conn ->
                conn.onServiceConnected(ComponentName("pkg", "cls"), fakeBinder())
                true
            },
            unbind = { unbindCalls++ },
            sendAndAwaitAck = { _, _ -> IpcReply(acked = true, rootKeepAlive = true) },
        )
        assertTrue(reply.acked)
        assertEquals(true, reply.rootKeepAlive)
        assertEquals(1, unbindCalls)
    }

    @Test
    fun `executeIpcBindAndSend returns acked false on ACK timeout and disconnect and guarantees unbind`() = runTest {
        var timeoutUnbindCalls = 0
        val neverAck = CompletableDeferred<IpcReply>()
        val timedOutReply = executeIpcBindAndSend(
            timeoutMs = 25L,
            bind = { conn ->
                conn.onServiceConnected(ComponentName("pkg", "cls"), fakeBinder())
                true
            },
            unbind = { timeoutUnbindCalls++ },
            sendAndAwaitAck = { _, _ -> neverAck.await() },
        )
        assertFalse(timedOutReply.acked)
        assertEquals(1, timeoutUnbindCalls)

        var disconnectUnbindCalls = 0
        val disconnectedReply = executeIpcBindAndSend(
            timeoutMs = 200L,
            bind = { conn ->
                conn.onServiceConnected(ComponentName("pkg", "cls"), fakeBinder())
                conn.onServiceDisconnected(ComponentName("pkg", "cls"))
                true
            },
            unbind = { disconnectUnbindCalls++ },
            sendAndAwaitAck = { _, registerDisconnect ->
                val deferred = CompletableDeferred<IpcReply>()
                registerDisconnect { deferred.complete(IpcReply(acked = false)) }
                deferred.await()
            },
        )
        assertFalse(disconnectedReply.acked)
        assertEquals(1, disconnectUnbindCalls)
    }

    @Test
    fun `configureRootKeepAlive and readKeepAliveStatus use companion IPC as source of truth`() = runTest {
        var storedRootKeepAlive = false
        val recordedCalls = mutableListOf<Pair<Int, Map<String, Any>>>()
        val controller = CompanionServerController(
            context = ContextWrapper(null),
            readinessProbe = ServerReadinessProbe(),
            ipcTransport = CompanionIpcTransport { what, payload ->
                recordedCalls.add(what to payload)
                when (what) {
                    ServerIpcContract.MSG_CONFIGURE -> {
                        val enabled = payload[ServerIpcContract.KEY_ROOT_KEEP_ALIVE] as Boolean
                        storedRootKeepAlive = enabled
                        IpcReply(acked = true, rootKeepAlive = storedRootKeepAlive)
                    }
                    ServerIpcContract.MSG_GET_STATUS -> {
                        IpcReply(acked = true, rootKeepAlive = storedRootKeepAlive)
                    }
                    else -> IpcReply(acked = false)
                }
            },
            companionInstalled = true,
        )

        assertTrue(controller.configureRootKeepAlive(true))
        assertEquals(
            ServerIpcContract.MSG_CONFIGURE to mapOf(ServerIpcContract.KEY_ROOT_KEEP_ALIVE to true),
            recordedCalls.last(),
        )

        // Companion returns true even when local app fallback is stale false.
        val status = controller.readKeepAliveStatus(fallbackRootKeepAlive = false)
        assertTrue(status.rootKeepAliveEnabled)
        assertEquals(ServerIpcContract.MSG_GET_STATUS, recordedCalls.last().first)

        // Failing transport falls back cleanly.
        val failingController = CompanionServerController(
            context = ContextWrapper(null),
            readinessProbe = ServerReadinessProbe(),
            ipcTransport = CompanionIpcTransport { _, _ -> IpcReply(acked = false, rootKeepAlive = null) },
            companionInstalled = true,
        )
        assertFalse(failingController.configureRootKeepAlive(true))
        assertTrue(failingController.readKeepAliveStatus(fallbackRootKeepAlive = true).rootKeepAliveEnabled)
    }

    private fun fakeBinder(): IBinder =
        Proxy.newProxyInstance(
            IBinder::class.java.classLoader,
            arrayOf(IBinder::class.java),
        ) { _, _, _ -> null } as IBinder
}
