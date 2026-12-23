package app.linkpoint.viewer

import android.app.Service
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.os.Build
import android.os.PowerManager
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.NetworkMonitor
import app.linkpoint.viewer.net.AndroidConnectivityObserver
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class McpBridgeServiceConnectivityObserverTest {

    private class TestableMcpBridgeService(
        workerDispatcher: CoroutineDispatcher,
        private val nextRequest: StartRequest,
        private val relayNetworkMonitorOverride: NetworkMonitor? = null,
        private val relayConnectivityObserverFactory: ((NetworkMonitor) -> AndroidConnectivityObserver)? = null,
        private val relayClientFactory: (
            (
                String,
                String,
                McpLocalServer,
                String?,
                () -> Boolean,
                (McpRelayConnectionState) -> Unit,
            ) -> McpOkHttpRelayClient
        )? = null,
    ) : McpBridgeService() {
        override val ioDispatcher: CoroutineDispatcher = workerDispatcher
        val createdObserverCount = AtomicInteger(0)

        override fun readStartRequest(intent: Intent): StartRequest = nextRequest

        override fun persistStartPrefs(request: StartRequest) = Unit

        override fun startForegroundNow(text: String) = Unit

        override fun stopForegroundNotification() = Unit

        override fun requestStopSelf() = Unit

        override fun requestStopSelf(startId: Int) = Unit

        override fun setMcpEnabledPref(enabled: Boolean) = Unit

        override fun updateNotification(text: String) = Unit

        override fun createRelayNetworkMonitor(): NetworkMonitor = relayNetworkMonitorOverride ?: super.createRelayNetworkMonitor()

        override fun createRelayConnectivityObserver(
            networkMonitor: NetworkMonitor,
        ): AndroidConnectivityObserver {
            createdObserverCount.incrementAndGet()
            return relayConnectivityObserverFactory?.invoke(networkMonitor)
                ?: super.createRelayConnectivityObserver(networkMonitor)
        }

        override fun createRelayClient(
            rawRelayUrl: String,
            relayRegistrationToken: String,
            mcpServer: McpLocalServer,
            clientToken: String?,
            isOnlineProvider: () -> Boolean,
            onStateChanged: (McpRelayConnectionState) -> Unit,
        ): McpOkHttpRelayClient = relayClientFactory?.invoke(
            rawRelayUrl,
            relayRegistrationToken,
            mcpServer,
            clientToken,
            isOnlineProvider,
            onStateChanged,
        ) ?: super.createRelayClient(
            rawRelayUrl = rawRelayUrl,
            relayRegistrationToken = relayRegistrationToken,
            mcpServer = mcpServer,
            clientToken = clientToken,
            isOnlineProvider = isOnlineProvider,
            onStateChanged = onStateChanged,
        )
    }

    private class RecordingRelaySocket(private val req: Request) : WebSocket {
        val sentMessages = CopyOnWriteArrayList<String>()

        @Volatile var cancelled = false

        @Volatile var closed = false

        override fun request(): Request = req
        override fun queueSize(): Long = 0L
        override fun send(text: String): Boolean {
            sentMessages += text
            return true
        }
        override fun send(bytes: ByteString): Boolean = true
        override fun close(code: Int, reason: String?): Boolean {
            closed = true
            return true
        }
        override fun cancel() {
            cancelled = true
            closed = true
        }
    }

    private class RecordingRelayWebSocketFactory : WebSocket.Factory {
        val createdSockets = CopyOnWriteArrayList<RecordingRelaySocket>()

        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
            val socket = RecordingRelaySocket(request)
            createdSockets += socket
            return socket
        }
    }

    private data class FakeObserverHarness(
        val monitor: BasicNetworkMonitor,
        val observer: AndroidConnectivityObserver,
        val networkRegisterCount: AtomicInteger,
        val networkUnregisterCount: AtomicInteger,
        val dozeRegisterCount: AtomicInteger,
        val dozeUnregisterCount: AtomicInteger,
    )

    private val noOpBridge = object : McpSessionBridge {
        override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult = McpExecutionResult(text = "{}")

        override suspend fun readResource(uri: String): McpExecutionResult = McpExecutionResult(text = "{}")

        override fun onKillSwitchTriggered() = Unit
    }

    @Before
    fun setUp() {
        McpRuntime.policyController = McpPolicyController()
        McpRuntime.sessionBridge = noOpBridge
        McpRuntime.isSessionConnected = { false }
        McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
        McpRuntime.updateRelayState(McpRelayConnectionState())
    }

    @After
    fun tearDown() {
        McpRuntime.policyController = null
        McpRuntime.sessionBridge = null
        McpRuntime.isSessionConnected = { false }
        McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
        McpRuntime.updateRelayState(McpRelayConnectionState())
    }

    private fun createObserverHarness(
        initialOnline: Boolean = true,
        deepIdleProvider: () -> Boolean = { false },
        lightIdleProvider: () -> Boolean = { false },
    ): FakeObserverHarness {
        val monitor = BasicNetworkMonitor(initialOnline = initialOnline)
        val netReg = AtomicInteger(0)
        val netUnreg = AtomicInteger(0)
        val dozeReg = AtomicInteger(0)
        val dozeUnreg = AtomicInteger(0)
        val observer = AndroidConnectivityObserver(
            connectivityAccess = null,
            networkMonitor = monitor,
            registrar = object : AndroidConnectivityObserver.NetworkCallbackRegistrar {
                override fun register(callback: ConnectivityManager.NetworkCallback) {
                    netReg.incrementAndGet()
                }

                override fun unregister(callback: ConnectivityManager.NetworkCallback) {
                    netUnreg.incrementAndGet()
                }
            },
            dozeStateAccess = object : AndroidConnectivityObserver.DozeStateAccess {
                override fun isDeviceIdleMode(): Boolean = deepIdleProvider()
                override fun isDeviceLightIdleMode(): Boolean = lightIdleProvider()
            },
            dozeReceiverRegistrar = object : AndroidConnectivityObserver.DozeReceiverRegistrar {
                override fun register(receiver: BroadcastReceiver, actions: List<String>) {
                    dozeReg.incrementAndGet()
                }

                override fun unregister(receiver: BroadcastReceiver) {
                    dozeUnreg.incrementAndGet()
                }
            },
            sdkIntProvider = { Build.VERSION_CODES.TIRAMISU },
        )
        return FakeObserverHarness(monitor, observer, netReg, netUnreg, dozeReg, dozeUnreg)
    }

    private fun internetRelayStartRequest(): McpBridgeService.StartRequest = McpBridgeService.StartRequest(
        action = null,
        enabled = true,
        accessScope = McpAccessScope.INTERNET_RELAY,
        port = 0,
        rawPublicUrl = "",
        hasPublicUrlExtra = false,
        rawRelayUrl = "wss://relay.example.com/mcp-relay",
        hasRelayUrlExtra = true,
        bearerToken = "0123456789abcdef0123456789abcdef",
        relayToken = "fedcba9876543210fedcba9876543210",
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `loopback scope does not instantiate or start connectivity observer`() = runTest {
        val service = TestableMcpBridgeService(
            workerDispatcher = StandardTestDispatcher(testScheduler),
            nextRequest = McpBridgeService.StartRequest(
                action = null,
                enabled = true,
                accessScope = McpAccessScope.LOOPBACK,
                port = 0,
                rawPublicUrl = "",
                hasPublicUrlExtra = false,
                rawRelayUrl = "",
                hasRelayUrlExtra = false,
                bearerToken = "0123456789abcdef0123456789abcdef",
                relayToken = "",
            ),
        )
        try {
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(Intent(), 0, 80))
            runCurrent()

            assertTrue(McpRuntime.status.value is McpRuntimeStatus.Running)
            assertEquals(0, service.createdObserverCount.get())
            assertFalse(service.hasActiveRelayConnectivityObserver())
            assertFalse(service.hasActiveRelayConnectivityCollectors())
        } finally {
            service.onDestroy()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `internet relay debounces rapid networkGeneration bursts and recovers on Doze exit when online`() = runTest {
        val harness = createObserverHarness(initialOnline = true)
        val wsFactory = RecordingRelayWebSocketFactory()
        val service = TestableMcpBridgeService(
            workerDispatcher = StandardTestDispatcher(testScheduler),
            nextRequest = internetRelayStartRequest(),
            relayNetworkMonitorOverride = harness.monitor,
            relayConnectivityObserverFactory = { harness.observer },
            relayClientFactory = { url, relayToken, mcpServer, clientToken, isOnlineProvider, onStateChanged ->
                McpOkHttpRelayClient(
                    rawRelayUrl = url,
                    relayRegistrationToken = relayToken,
                    mcpServer = mcpServer,
                    clientToken = clientToken,
                    onStateChanged = onStateChanged,
                    webSocketFactory = wsFactory,
                    isOnlineProvider = isOnlineProvider,
                )
            },
        )
        try {
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(Intent(), 0, 81))
            runCurrent()

            assertEquals(1, harness.networkRegisterCount.get())
            assertEquals(1, harness.dozeRegisterCount.get())
            assertTrue(service.hasActiveRelayConnectivityObserver())
            assertTrue(service.hasActiveRelayConnectivityCollectors())
            assertEquals("Initial relay dial must create 1 socket", 1, wsFactory.createdSockets.size)

            // Burst 3 rapid networkGeneration increments inside the 300ms debounce window.
            harness.monitor.notifyNetworkHandover()
            advanceTimeBy(100L)
            runCurrent()
            harness.monitor.notifyNetworkHandover()
            advanceTimeBy(100L)
            runCurrent()
            harness.monitor.notifyNetworkHandover()
            advanceTimeBy(299L)
            runCurrent()
            assertEquals(
                "Rapid networkGeneration bursts must not trigger recovery before 300ms debounce elapses",
                1,
                wsFactory.createdSockets.size,
            )

            advanceTimeBy(1L)
            runCurrent()
            assertEquals(
                "Debounced networkGeneration burst must trigger exactly one relay recovery",
                2,
                wsFactory.createdSockets.size,
            )
            assertTrue("Previous socket must be cancelled on handover recovery", wsFactory.createdSockets[0].cancelled)
            assertTrue(
                "Handover recovery must never send mcp_revoke",
                wsFactory.createdSockets[0].sentMessages.none { it.contains("mcp_revoke") },
            )

            // Deep Doze exit while online triggers immediate recovery without waiting for debounce.
            harness.observer.onDozeBroadcast(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            runCurrent()
            assertEquals(
                "Doze exit while online must immediately recover the relay",
                3,
                wsFactory.createdSockets.size,
            )
            assertTrue("Stalled socket must be cancelled on Doze exit", wsFactory.createdSockets[1].cancelled)
            assertTrue(
                "Doze exit recovery must never send mcp_revoke",
                wsFactory.createdSockets[1].sentMessages.none { it.contains("mcp_revoke") },
            )

            // Going offline pauses the relay and suppresses Doze recovery until online returns.
            harness.monitor.setOnlineStatus(false)
            runCurrent()
            assertTrue("Active socket must be cancelled on offline transition", wsFactory.createdSockets[2].cancelled)
            assertEquals(McpRelayStatus.WaitingForNetwork, McpRuntime.relayState.value.status)

            harness.observer.onDozeBroadcast(PowerManager.ACTION_DEVICE_IDLE_MODE_CHANGED)
            runCurrent()
            assertEquals(
                "Doze exit while offline must not dial",
                3,
                wsFactory.createdSockets.size,
            )
        } finally {
            service.onDestroy()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `stopServerAndRelay, onTimeout, and onDestroy unregister observer and cancel collection jobs`() = runTest {
        fun startRelayService(startId: Int): Pair<TestableMcpBridgeService, FakeObserverHarness> {
            val harness = createObserverHarness(initialOnline = true)
            val wsFactory = RecordingRelayWebSocketFactory()
            val service = TestableMcpBridgeService(
                workerDispatcher = StandardTestDispatcher(testScheduler),
                nextRequest = internetRelayStartRequest(),
                relayNetworkMonitorOverride = harness.monitor,
                relayConnectivityObserverFactory = { harness.observer },
                relayClientFactory = { url, relayToken, mcpServer, clientToken, isOnlineProvider, onStateChanged ->
                    McpOkHttpRelayClient(
                        rawRelayUrl = url,
                        relayRegistrationToken = relayToken,
                        mcpServer = mcpServer,
                        clientToken = clientToken,
                        onStateChanged = onStateChanged,
                        webSocketFactory = wsFactory,
                        isOnlineProvider = isOnlineProvider,
                    )
                },
            )
            assertEquals(Service.START_NOT_STICKY, service.onStartCommand(Intent(), 0, startId))
            runCurrent()
            assertTrue(service.hasActiveRelayConnectivityObserver())
            assertTrue(service.hasActiveRelayConnectivityCollectors())
            return service to harness
        }

        // 1. Direct stopServerAndRelay()
        val (service1, harness1) = startRelayService(90)
        try {
            service1.stopServerAndRelay()
            assertFalse(service1.hasActiveRelayConnectivityObserver())
            assertFalse(service1.hasActiveRelayConnectivityCollectors())
            assertEquals(1, harness1.networkUnregisterCount.get())
            assertEquals(1, harness1.dozeUnregisterCount.get())
            assertNull(harness1.observer.onDozeExit)
        } finally {
            service1.onDestroy()
        }

        // 2. Foreground service onTimeout()
        val (service2, harness2) = startRelayService(91)
        try {
            service2.onTimeout(91, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            assertFalse(service2.hasActiveRelayConnectivityObserver())
            assertFalse(service2.hasActiveRelayConnectivityCollectors())
            assertEquals(1, harness2.networkUnregisterCount.get())
            assertEquals(1, harness2.dozeUnregisterCount.get())
            assertNull(harness2.observer.onDozeExit)
        } finally {
            service2.onDestroy()
        }

        // 3. Service onDestroy()
        val (service3, harness3) = startRelayService(92)
        service3.onDestroy()
        assertFalse(service3.hasActiveRelayConnectivityObserver())
        assertFalse(service3.hasActiveRelayConnectivityCollectors())
        assertEquals(1, harness3.networkUnregisterCount.get())
        assertEquals(1, harness3.dozeUnregisterCount.get())
        assertNull(harness3.observer.onDozeExit)
    }
}
