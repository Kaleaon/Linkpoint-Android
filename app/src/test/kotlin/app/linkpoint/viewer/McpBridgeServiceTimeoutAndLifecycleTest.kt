package app.linkpoint.viewer

import android.app.Service
import android.content.pm.ServiceInfo
import app.linkpoint.core.mcp.McpAccessScope
import app.linkpoint.core.mcp.McpExecutionResult
import app.linkpoint.core.mcp.McpLocalServer
import app.linkpoint.core.mcp.McpPolicyController
import app.linkpoint.core.mcp.McpSessionBridge
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class McpBridgeServiceTimeoutAndLifecycleTest {

    private class FakeMcpBridgeService(
        private var currentTimeMs: Long = 1_000_000L,
    ) : McpBridgeService() {
        var stopForegroundCount = 0
        var stopSelfCount = 0
        var stopSelfStartIds = mutableListOf<Int>()
        var lastMcpEnabledPref: Boolean? = null
        var lastNotificationText: String? = null

        fun advanceTimeMs(deltaMs: Long) {
            currentTimeMs += deltaMs
        }

        override fun stopForegroundNotification() {
            stopForegroundCount++
        }

        override fun requestStopSelf() {
            stopSelfCount++
        }

        override fun requestStopSelf(startId: Int) {
            stopSelfStartIds += startId
        }

        override fun setMcpEnabledPref(enabled: Boolean) {
            lastMcpEnabledPref = enabled
        }

        override fun updateNotification(text: String) {
            lastNotificationText = text
        }

        override fun nowMs(): Long = currentTimeMs
    }

    private val noOpBridge = object : McpSessionBridge {
        override suspend fun executeTool(toolName: String, arguments: JsonObject): McpExecutionResult =
            McpExecutionResult(text = "{}")

        override suspend fun readResource(uri: String): McpExecutionResult =
            McpExecutionResult(text = "{}")

        override fun onKillSwitchTriggered() = Unit
    }

    private var activeServer: McpLocalServer? = null

    @Before
    fun setUp() {
        McpRuntime.policyController = null
        McpRuntime.sessionBridge = null
        McpRuntime.isSessionConnected = { false }
        McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
        McpRuntime.updateRelayState(McpRelayConnectionState())
    }

    @After
    fun tearDown() {
        val _ = runCatching { activeServer?.close() }
        activeServer = null
        McpRuntime.policyController = null
        McpRuntime.sessionBridge = null
        McpRuntime.isSessionConnected = { false }
        McpRuntime.updateStatus(McpRuntimeStatus.Stopped)
        McpRuntime.updateRelayState(McpRelayConnectionState())
    }

    private fun startEphemeralServer(clock: () -> Long): McpLocalServer {
        val server = McpLocalServer(
            policy = McpPolicyController(),
            bridge = noOpBridge,
            bearerToken = "0123456789abcdef0123456789abcdef",
            port = 0,
            clock = clock,
        ).start()
        activeServer = server
        return server
    }

    @Test
    fun `onTimeout with fgsType shuts down MCP server, removes foreground notification, and calls stopSelf`() {
        val service = FakeMcpBridgeService()
        val server = startEphemeralServer { service.nowMs() }
        service.server = server
        McpRuntime.updateStatus(
            McpRuntimeStatus.Running(
                endpointUrl = server.endpoint.mcpUrl,
                lanEnabled = false,
                port = server.endpoint.port,
                scope = McpAccessScope.LOOPBACK,
            ),
        )
        McpRuntime.updateRelayState(
            McpRelayConnectionState(active = true, connected = true, statusText = "Connected"),
        )

        service.onTimeout(7, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

        assertNull("MCP server must be closed and cleared on timeout", service.server)
        assertEquals(McpRuntimeStatus.Stopped, McpRuntime.status.value)
        assertFalse(McpRuntime.relayState.value.active)
        assertFalse(McpRuntime.relayState.value.connected)
        assertEquals(false, service.lastMcpEnabledPref)
        assertEquals("Foreground notification must be removed", 1, service.stopForegroundCount)
        assertEquals("stopSelf() must be called unconditionally on timeout", 1, service.stopSelfCount)
    }

    @Test
    fun `onTimeout single-arg fallback also stops service cleanly`() {
        val service = FakeMcpBridgeService()
        val server = startEphemeralServer { service.nowMs() }
        service.server = server
        McpRuntime.updateStatus(
            McpRuntimeStatus.Running(
                endpointUrl = server.endpoint.mcpUrl,
                lanEnabled = false,
                port = server.endpoint.port,
            ),
        )

        service.onTimeout(12)

        assertNull(service.server)
        assertEquals(McpRuntimeStatus.Stopped, McpRuntime.status.value)
        assertEquals(false, service.lastMcpEnabledPref)
        assertEquals(1, service.stopForegroundCount)
        assertEquals(1, service.stopSelfCount)
    }

    @Test
    fun `onTaskRemoved shuts down MCP bridge and stops foreground service`() {
        val service = FakeMcpBridgeService()
        val server = startEphemeralServer { service.nowMs() }
        service.server = server
        McpRuntime.updateStatus(
            McpRuntimeStatus.Running(
                endpointUrl = server.endpoint.mcpUrl,
                lanEnabled = false,
                port = server.endpoint.port,
            ),
        )

        service.onTaskRemoved(null)

        assertNull(service.server)
        assertEquals(McpRuntimeStatus.Stopped, McpRuntime.status.value)
        assertEquals(false, service.lastMcpEnabledPref)
        assertEquals(1, service.stopForegroundCount)
        assertEquals(1, service.stopSelfCount)
    }

    @Test
    fun `onStartCommand with null intent does not restart foreground service and returns START_NOT_STICKY`() {
        val service = FakeMcpBridgeService()

        val result = service.onStartCommand(null, 0, 42)

        assertEquals(Service.START_NOT_STICKY, result)
        assertNull(service.server)
        assertEquals(McpRuntimeStatus.Stopped, McpRuntime.status.value)
        assertEquals(1, service.stopForegroundCount)
        assertEquals(listOf(42), service.stopSelfStartIds)
    }

    @Test
    fun `idle watchdog stops disconnected MCP bridge after 15 minutes of inactivity and resets on request`() {
        val service = FakeMcpBridgeService(currentTimeMs = 10_000L)
        val server = startEphemeralServer { service.nowMs() }
        service.server = server
        McpRuntime.isSessionConnected = { false }
        McpRuntime.updateStatus(
            McpRuntimeStatus.Running(
                endpointUrl = server.endpoint.mcpUrl,
                lanEnabled = false,
                port = server.endpoint.port,
            ),
        )

        // 10 minutes idle while disconnected -> still within 15-minute grace period
        service.advanceTimeMs(10L * 60L * 1_000L)
        assertFalse(service.evaluateIdleWatchdogNow())
        assertNotNull(service.server)
        assertEquals(0, service.stopSelfCount)

        // Incoming MCP JSON-RPC request refreshes lastActivityAtMs
        server.processJsonRpc("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", "TestClient")
        service.advanceTimeMs(10L * 60L * 1_000L)
        assertFalse("Activity should reset idle deadline", service.evaluateIdleWatchdogNow())
        assertNotNull(service.server)

        // 5 more minutes (total 15 min since last request) -> stops proactively
        service.advanceTimeMs(5L * 60L * 1_000L)
        assertTrue(service.evaluateIdleWatchdogNow())
        assertNull(service.server)
        assertEquals(McpRuntimeStatus.Stopped, McpRuntime.status.value)
        assertEquals(false, service.lastMcpEnabledPref)
        assertEquals(1, service.stopForegroundCount)
        assertEquals(1, service.stopSelfCount)
    }

    @Test
    fun `idle watchdog allows longer idle window while connected and stops at 60 minutes`() {
        val service = FakeMcpBridgeService(currentTimeMs = 10_000L)
        val server = startEphemeralServer { service.nowMs() }
        service.server = server
        McpRuntime.isSessionConnected = { true }
        McpRuntime.updateStatus(
            McpRuntimeStatus.Running(
                endpointUrl = server.endpoint.mcpUrl,
                lanEnabled = false,
                port = server.endpoint.port,
            ),
        )

        service.advanceTimeMs(30L * 60L * 1_000L)
        assertFalse("Connected session should not stop after 30 minutes", service.evaluateIdleWatchdogNow())
        assertNotNull(service.server)

        service.advanceTimeMs(30L * 60L * 1_000L)
        assertTrue("Connected session should stop after 60 minutes idle", service.evaluateIdleWatchdogNow())
        assertNull(service.server)
        assertEquals(McpRuntimeStatus.Stopped, McpRuntime.status.value)
        assertEquals(1, service.stopForegroundCount)
        assertEquals(1, service.stopSelfCount)
    }

    @Test
    fun `McpBridgeService declares Android 14 and 15 onTimeout overrides and never uses START_STICKY`() {
        val cls = McpBridgeService::class.java
        val onTimeoutApi35 = cls.getDeclaredMethod("onTimeout", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
        val onTimeoutApi34 = cls.getDeclaredMethod("onTimeout", Int::class.javaPrimitiveType)
        assertNotNull(onTimeoutApi35)
        assertNotNull(onTimeoutApi34)

        val sourceFile = resolveAppFile("src/main/kotlin/app/linkpoint/viewer/McpBridgeService.kt")
        assertTrue("McpBridgeService.kt must exist", sourceFile.exists())
        val source = sourceFile.readText()
        assertFalse("McpBridgeService must not return START_STICKY", source.contains("return START_STICKY"))
    }

    @Test
    fun `AndroidManifest declares McpBridgeService with dataSync type and stopWithTask true`() {
        val manifestFile = resolveAppFile("src/main/AndroidManifest.xml")
        assertTrue("AndroidManifest.xml must exist", manifestFile.exists())

        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(manifestFile)
        val services = doc.getElementsByTagName("service")
        var found = false
        for (i in 0 until services.length) {
            val node = services.item(i)
            val attrs = node.attributes ?: continue
            if (attrs.getNamedItem("android:name")?.nodeValue == ".McpBridgeService") {
                found = true
                assertEquals("false", attrs.getNamedItem("android:exported")?.nodeValue)
                assertEquals("dataSync", attrs.getNamedItem("android:foregroundServiceType")?.nodeValue)
                assertEquals("true", attrs.getNamedItem("android:stopWithTask")?.nodeValue)
            }
        }
        assertTrue("AndroidManifest.xml must declare .McpBridgeService", found)
    }

    private fun resolveAppFile(relativePath: String): File {
        val direct = File(relativePath)
        if (direct.exists()) return direct
        return File("app/$relativePath")
    }
}
