package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionDebugConsoleCapability
import app.linkpoint.core.model.RegionDebugConsoleEntryKind
import app.linkpoint.core.model.RegionDebugConsoleError
import app.linkpoint.core.model.RegionDebugConsoleStore
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.SimEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class RegionDebugConsoleTest {

    @Test
    fun capsWantedIncludesSimConsoleAsyncAndSimConsoleForSecondLifeAndOpenSim() {
        assertTrue(Caps.CAP_SIM_CONSOLE_ASYNC in Caps.WANTED)
        assertTrue(Caps.CAP_SIM_CONSOLE in Caps.WANTED)

        val slCaps = Caps.wantedFor(GridPlatform.SECOND_LIFE)
        assertTrue(Caps.CAP_SIM_CONSOLE_ASYNC in slCaps)
        assertTrue(Caps.CAP_SIM_CONSOLE in slCaps)

        val openSimCaps = Caps.wantedFor(GridPlatform.OPENSIM)
        assertTrue(Caps.CAP_SIM_CONSOLE_ASYNC in openSimCaps)
        assertTrue(Caps.CAP_SIM_CONSOLE in openSimCaps)
    }

    @Test
    fun eventQueuePreservesScalarStringBodyForSimConsoleResponseAndMapBodyForExistingEvents() = runBlocking {
        val pollCount = AtomicInteger(0)
        val http = FakeHttp { _, _ ->
            if (pollCount.getAndIncrement() == 0) {
                val payload = mapOf(
                    "id" to 1,
                    "events" to listOf(
                        mapOf(
                            "message" to "SimConsoleResponse",
                            "body" to "Region: Aurelia Sandbox (1000, 1000)\nFPS: 44.8",
                        ),
                        mapOf(
                            "message" to "AlertMessage",
                            "body" to mapOf(
                                "AlertData" to listOf(mapOf("Message" to "Hello estate")),
                            ),
                        ),
                    ),
                )
                HttpResponse(200, Llsd.toXml(payload).toByteArray(Charsets.UTF_8))
            } else {
                HttpResponse(404, ByteArray(0))
            }
        }
        val received = CopyOnWriteArrayList<SimEvent>()
        val eqScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val _ = EventQueue(
                http = http,
                url = "http://opensim.example:9000/CAPS/EQG/test",
                baseBackoffMs = 0L,
                minHeldPollMs = 0L,
            ).run(
                scope = eqScope,
                onEvent = { received += it },
            )
        } finally {
            eqScope.cancel()
        }

        assertEquals(2, received.size)
        val consoleEvent = received[0]
        assertEquals("SimConsoleResponse", consoleEvent.message)
        assertEquals("Region: Aurelia Sandbox (1000, 1000)\nFPS: 44.8", consoleEvent.bodyString)
        assertEquals("Region: Aurelia Sandbox (1000, 1000)\nFPS: 44.8", consoleEvent.rawBody)
        assertTrue(consoleEvent.body.isEmpty())

        val alertEvent = received[1]
        assertEquals("AlertMessage", alertEvent.message)
        assertNull(alertEvent.bodyString)
        assertTrue(alertEvent.body.containsKey("AlertData"))
    }

    @Test
    fun viewerSessionPostsLlsdStringToSimConsoleAsyncVerbatimAndHandlesSimConsoleResponse() = runBlocking {
        val seenRequests = CopyOnWriteArrayList<Pair<String, String>>()
        val http = FakeHttp { url, body ->
            seenRequests += url to body
            HttpResponse(200, Llsd.toXml(null).toByteArray(Charsets.UTF_8))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val asyncCapUrl = "http://opensim.example:9000/CAPS/sim-console-async-verbatim"
            val session = createConfiguredSession(
                http = http,
                scope = scope,
                connected = true,
                isEstateManager = true,
                regionName = "Aurelia Sandbox",
                caps = mapOf(
                    Caps.CAP_SIM_CONSOLE_ASYNC to asyncCapUrl,
                    Caps.CAP_SIM_CONSOLE to "http://opensim.example:9000/CAPS/sim-console-legacy",
                ),
            )

            assertEquals(RegionDebugConsoleCapability.SIM_CONSOLE_ASYNC, session.activeSimConsoleCapability())
            assertTrue(session.hasSimConsoleCapability())

            val sent = session.sendRegionDebugConsoleCommand("get region_info")
            assertTrue(sent)
            assertEquals(1, seenRequests.size)
            // Capability URL (including http:// scheme, host, port, path) MUST be preserved verbatim.
            assertEquals(asyncCapUrl, seenRequests[0].first)
            assertEquals("get region_info", Llsd.parseXml(seenRequests[0].second))
            assertTrue(session.regionDebugConsoleState.value.pendingCommand)

            session.onEvent(
                SimEvent(
                    message = "SimConsoleResponse",
                    body = emptyMap(),
                    rawBody = "Region: Aurelia Sandbox (1000, 1000)\nFPS: 44.8",
                ),
            )

            val state = session.regionDebugConsoleState.value
            assertFalse(state.pendingCommand)
            assertEquals(2, state.entries.size)
            assertEquals(RegionDebugConsoleEntryKind.COMMAND, state.entries[0].kind)
            assertEquals("get region_info", state.entries[0].text)
            assertEquals(RegionDebugConsoleEntryKind.RESPONSE, state.entries[1].kind)
            assertEquals("Region: Aurelia Sandbox (1000, 1000)\nFPS: 44.8", state.entries[1].text)
            assertEquals(listOf("get region_info"), state.commandHistory)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun viewerSessionFallsBackToSynchronousSimConsoleWhenAsyncAbsent() = runBlocking {
        val seenUrls = CopyOnWriteArrayList<String>()
        val http = FakeHttp { url, body ->
            seenUrls += url
            val cmd = Llsd.parseXml(body) as? String ?: ""
            HttpResponse(200, Llsd.toXml("Sync reply for: $cmd").toByteArray(Charsets.UTF_8))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val syncCapUrl = "http://opensim.example:9000/CAPS/sim-console-sync"
            val session = createConfiguredSession(
                http = http,
                scope = scope,
                connected = true,
                isEstateManager = true,
                regionName = "OpenSim Sandbox",
                caps = mapOf(
                    Caps.CAP_SIM_CONSOLE to syncCapUrl,
                ),
            )

            assertEquals(RegionDebugConsoleCapability.SIM_CONSOLE, session.activeSimConsoleCapability())
            val sent = session.sendRegionDebugConsoleCommand("help")
            assertTrue(sent)
            assertEquals(listOf(syncCapUrl), seenUrls.toList())

            val state = session.regionDebugConsoleState.value
            assertFalse(state.pendingCommand)
            assertEquals(2, state.entries.size)
            assertEquals(RegionDebugConsoleEntryKind.COMMAND, state.entries[0].kind)
            assertEquals("help", state.entries[0].text)
            assertEquals(RegionDebugConsoleEntryKind.RESPONSE, state.entries[1].kind)
            assertEquals("Sync reply for: help", state.entries[1].text)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun viewerSessionRecordsErrorsForMissingCapNonManagerAndHttpFailure() = runBlocking {
        val http = FakeHttp { _, _ ->
            HttpResponse(500, "Internal Error".toByteArray(Charsets.UTF_8))
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val nonManagerSession = createConfiguredSession(
                http = http,
                scope = scope,
                connected = true,
                isEstateManager = false,
                regionName = "Restricted Region",
                caps = mapOf(Caps.CAP_SIM_CONSOLE_ASYNC to "https://sim.secondlife.com/caps/async"),
            )
            assertFalse(nonManagerSession.sendRegionDebugConsoleCommand("help"))
            val nonManagerEntry = nonManagerSession.regionDebugConsoleState.value.entries.last()
            assertEquals(RegionDebugConsoleEntryKind.ERROR, nonManagerEntry.kind)
            assertEquals(RegionDebugConsoleError.PermissionDenied, nonManagerEntry.errorReason)

            val disconnectedSession = createConfiguredSession(
                http = http,
                scope = scope,
                connected = false,
                isEstateManager = true,
                regionName = "Offline Region",
                caps = mapOf(Caps.CAP_SIM_CONSOLE_ASYNC to "https://sim.secondlife.com/caps/async"),
            )
            assertFalse(disconnectedSession.sendRegionDebugConsoleCommand("help"))
            val disconnectedEntry = disconnectedSession.regionDebugConsoleState.value.entries.last()
            assertEquals(RegionDebugConsoleEntryKind.ERROR, disconnectedEntry.kind)
            assertEquals(RegionDebugConsoleError.NotConnected, disconnectedEntry.errorReason)

            val noCapSession = createConfiguredSession(
                http = http,
                scope = scope,
                connected = true,
                isEstateManager = true,
                regionName = "NoCap Region",
                caps = emptyMap(),
            )
            assertEquals(RegionDebugConsoleCapability.NONE, noCapSession.activeSimConsoleCapability())
            assertFalse(noCapSession.sendRegionDebugConsoleCommand("help"))
            val noCapEntry = noCapSession.regionDebugConsoleState.value.entries.last()
            assertEquals(RegionDebugConsoleEntryKind.ERROR, noCapEntry.kind)
            assertEquals(RegionDebugConsoleError.CapabilityUnavailable, noCapEntry.errorReason)

            val errorSession = createConfiguredSession(
                http = http,
                scope = scope,
                connected = true,
                isEstateManager = true,
                regionName = "Error Region",
                caps = mapOf(Caps.CAP_SIM_CONSOLE_ASYNC to "https://sim.secondlife.com/caps/async"),
            )
            assertFalse(errorSession.sendRegionDebugConsoleCommand("get top_scripts"))
            val entries = errorSession.regionDebugConsoleState.value.entries
            assertEquals(2, entries.size)
            assertEquals(RegionDebugConsoleEntryKind.COMMAND, entries[0].kind)
            assertEquals(RegionDebugConsoleEntryKind.ERROR, entries[1].kind)
            assertTrue(entries[1].text.contains("HTTP 500"))
            assertEquals(
                RegionDebugConsoleError.HttpError(Caps.CAP_SIM_CONSOLE_ASYNC, 500),
                entries[1].errorReason,
            )
            assertFalse(errorSession.regionDebugConsoleState.value.pendingCommand)

            val throwingHttp = FakeHttp { _, _ -> throw RuntimeException("connection reset") }
            val throwSession = createConfiguredSession(
                http = throwingHttp,
                scope = scope,
                connected = true,
                isEstateManager = true,
                regionName = "Throw Region",
                caps = mapOf(Caps.CAP_SIM_CONSOLE_ASYNC to "https://sim.secondlife.com/caps/async"),
            )
            assertFalse(throwSession.sendRegionDebugConsoleCommand("help"))
            assertEquals(
                RegionDebugConsoleError.RequestFailed("connection reset"),
                throwSession.regionDebugConsoleState.value.entries.last().errorReason,
            )

            val blankThrowHttp = FakeHttp { _, _ -> throw RuntimeException("") }
            val blankThrowSession = createConfiguredSession(
                http = blankThrowHttp,
                scope = scope,
                connected = true,
                isEstateManager = true,
                regionName = "Unknown Throw Region",
                caps = mapOf(Caps.CAP_SIM_CONSOLE_ASYNC to "https://sim.secondlife.com/caps/async"),
            )
            assertFalse(blankThrowSession.sendRegionDebugConsoleCommand("help"))
            assertEquals(
                RegionDebugConsoleError.Unknown,
                blankThrowSession.regionDebugConsoleState.value.entries.last().errorReason,
            )
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun regionDebugConsoleStoreCapsEntriesAndInsertsRegionDivider() {
        val store = RegionDebugConsoleStore(maxEntries = 5, maxHistory = 3)
        repeat(7) { idx ->
            val _ = store.appendCommand("cmd_$idx", timestampMs = idx.toLong(), regionName = "Region A")
        }
        val capped = store.snapshot()
        assertEquals(5, capped.entries.size)
        assertEquals("cmd_2", capped.entries.first().text)
        assertEquals("cmd_6", capped.entries.last().text)
        assertEquals(listOf("cmd_4", "cmd_5", "cmd_6"), capped.commandHistory)
        assertTrue(capped.pendingCommand)

        val crossed = store.onRegionChanged("Region B", timestampMs = 100L)
        assertFalse(crossed.pendingCommand)
        assertEquals("Region B", crossed.regionName)
        assertEquals(RegionDebugConsoleEntryKind.REGION_DIVIDER, crossed.entries.last().kind)
        assertEquals("Region B", crossed.entries.last().text)

        val cleared = store.clearTranscript()
        assertTrue(cleared.entries.isEmpty())
        assertEquals(listOf("cmd_4", "cmd_5", "cmd_6"), cleared.commandHistory)
    }

    @Suppress("UNCHECKED_CAST")
    private fun createConfiguredSession(
        http: Http,
        scope: CoroutineScope,
        connected: Boolean,
        isEstateManager: Boolean,
        regionName: String,
        caps: Map<String, String>,
    ): ViewerSession {
        val session = ViewerSession(
            http = http,
            scope = scope,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )

        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value =
            if (connected) ConnectionState.CONNECTED else ConnectionState.DISCONNECTED

        val agentField = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        agentField.isAccessible = true
        agentField.set(session, UUID.fromString("11111111-1111-1111-1111-111111111111"))

        val regionField = ViewerSession::class.java.getDeclaredField("_region")
        regionField.isAccessible = true
        (regionField.get(session) as MutableStateFlow<RegionInfo?>).value = RegionInfo(
            name = regionName,
            access = 13,
            handle = 0x1000L,
            isEstateManager = isEstateManager,
        )

        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities")
        capsField.isAccessible = true
        (capsField.get(session) as MutableStateFlow<Map<String, String>>).value = caps

        return session
    }

    private class FakeHttp(
        private val onPost: (url: String, body: String) -> HttpResponse,
    ) : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = onPost(url, String(body, Charsets.UTF_8))
    }
}
