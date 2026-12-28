package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.parcel.ParcelPropertiesProtocol
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ParcelPropertiesRegionEntryFallbackTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun scope() = liveIoTestScope()

    private fun login(port: Int, agent: UUID, seed: String) = LoginResult(
        agentId = agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 91,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = seed,
        firstName = "Fallback",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun parcelEvent(
        localId: Int,
        name: String,
        sequenceId: Int? = null,
        requestResult: Int? = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
        musicUrl: String = "",
        mediaUrl: String = "",
    ): Map<String, Any> {
        val data = linkedMapOf<String, Any>(
            "LocalID" to localId,
            "Name" to name,
            "ParcelFlags" to ParcelFlags.ALLOW_FLY,
            "Area" to 512,
        )
        if (sequenceId != null) data["SequenceID"] = sequenceId
        if (requestResult != null) data["RequestResult"] = requestResult
        if (musicUrl.isNotEmpty()) data["MusicURL"] = musicUrl
        if (mediaUrl.isNotEmpty()) data["MediaURL"] = mediaUrl
        return mapOf(
            "message" to "ParcelProperties",
            "body" to mapOf("ParcelData" to listOf(data)),
        )
    }

    private data class ParsedParcelRequest(
        val sequenceId: Int,
        val west: Float,
        val south: Float,
        val east: Float,
        val north: Float,
        val snapSelection: Boolean,
    )

    private fun parseParcelRequest(body: ByteArray): ParsedParcelRequest {
        val reader = WireReader(body)
        val _ = reader.uuid() // agentId
        val _ = reader.uuid() // sessionId
        val sequenceId = reader.s32()
        val west = reader.f32()
        val south = reader.f32()
        val east = reader.f32()
        val north = reader.f32()
        val snapSelection = reader.u8() != 0
        return ParsedParcelRequest(
            sequenceId = sequenceId,
            west = west,
            south = south,
            east = east,
            north = north,
            snapSelection = snapSelection,
        )
    }

    @Test
    fun regionEntrySchedulesFallbackAroundAgentPositionAndPopulatesActiveParcel() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val eq = ScriptedEventQueue()
            val clock = FakeMonotonicClock(1_000L)
            val http = FakeHttp { url, _ ->
                when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq")).toByteArray(),
                    )

                    url.endsWith("/eq") -> eq.pollResponse()

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc).apply {
                parcelPropertiesFallbackInitialDelayMs = 1_500L
                parcelPropertiesFallbackRetryIntervalMs = 2_000L
                parcelPropertiesFallbackMaxAttempts = 3
                parcelPropertiesFallbackDelay = clock::awaitDelay
            }
            try {
                session.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                session._agentPosition.value = Vec3(130.5f, 46.2f, 25f)
                clock.awaitWaiter()

                // No request should fire before the initial grace delay expires.
                assertTrue(sim.packets.none { it.first == Msg.ParcelPropertiesRequest })

                sim.packets.clear()
                clock.advanceBy(1_500L)
                val req = parseParcelRequest(sim.awaitPacket(Msg.ParcelPropertiesRequest))
                assertTrue("Fallback sequenceId must be positive", req.sequenceId > 0)
                assertEquals(128f, req.west, 0.001f)
                assertEquals(44f, req.south, 0.001f)
                assertEquals(132f, req.east, 0.001f)
                assertEquals(48f, req.north, 0.001f)
                assertEquals(false, req.snapSelection)

                // Reply with the fallback SequenceID: routes to ACTIVE_PARCEL and cancels remaining retries.
                eq.enqueue(
                    parcelEvent(
                        localId = 17,
                        name = "Recovered Parcel",
                        sequenceId = req.sequenceId,
                        musicUrl = "http://radio.test/linkpoint-stream.mp3",
                        mediaUrl = "http://media.test/linkpoint-clip.mp4",
                    ),
                )
                val parcel = session.parcel.awaitStateValue(what = "recovered parcel") {
                    it?.takeIf { p -> p.localId == 17 }
                }
                assertEquals("Recovered Parcel", parcel.name)
                assertEquals("http://radio.test/linkpoint-stream.mp3", parcel.musicUrl)
                assertEquals("http://media.test/linkpoint-clip.mp4", parcel.mediaUrl)

                clock.awaitNoWaiters()
                sim.packets.clear()
                clock.advanceBy(10_000L)
                assertTrue(
                    "No further fallback requests should be sent after parcel arrives",
                    sim.packets.none { it.first == Msg.ParcelPropertiesRequest },
                )
            } finally {
                eq.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun regionEntryFallbackStopsAfterBoundedMaxAttemptsWhenSimulatorIsQuiet() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val eq = ScriptedEventQueue()
            val clock = FakeMonotonicClock(1_000L)
            val http = FakeHttp { url, _ ->
                when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq")).toByteArray(),
                    )

                    url.endsWith("/eq") -> eq.pollResponse()

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc).apply {
                parcelPropertiesFallbackInitialDelayMs = 1_500L
                parcelPropertiesFallbackRetryIntervalMs = 2_000L
                parcelPropertiesFallbackMaxAttempts = 3
                parcelPropertiesFallbackDelay = clock::awaitDelay
            }
            try {
                session.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                val observedSequences = mutableListOf<Int>()

                clock.awaitWaiter()
                sim.packets.clear()
                clock.advanceBy(1_500L)
                observedSequences += parseParcelRequest(sim.awaitPacket(Msg.ParcelPropertiesRequest)).sequenceId

                clock.awaitWaiter()
                sim.packets.clear()
                clock.advanceBy(2_000L)
                observedSequences += parseParcelRequest(sim.awaitPacket(Msg.ParcelPropertiesRequest)).sequenceId

                clock.awaitWaiter()
                sim.packets.clear()
                clock.advanceBy(2_000L)
                observedSequences += parseParcelRequest(sim.awaitPacket(Msg.ParcelPropertiesRequest)).sequenceId

                // After 3 attempts, the fallback job completes with no further waiters or packets.
                clock.awaitNoWaiters()
                assertEquals(3, observedSequences.distinct().size)
                assertEquals(listOf(1_500L, 2_000L, 2_000L), clock.recordedDelays)
                assertNull(session.parcel.value)

                sim.packets.clear()
                clock.advanceBy(60_000L)
                assertTrue(
                    "Fallback must stay bounded and never send a 4th attempt",
                    sim.packets.none { it.first == Msg.ParcelPropertiesRequest },
                )
            } finally {
                eq.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun pushedParcelPropertiesCancelsFallbackBeforeFirstAttempt() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val eq = ScriptedEventQueue()
            val clock = FakeMonotonicClock(1_000L)
            val http = FakeHttp { url, _ ->
                when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq")).toByteArray(),
                    )

                    url.endsWith("/eq") -> eq.pollResponse()

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc).apply {
                parcelPropertiesFallbackInitialDelayMs = 1_500L
                parcelPropertiesFallbackRetryIntervalMs = 2_000L
                parcelPropertiesFallbackMaxAttempts = 3
                parcelPropertiesFallbackDelay = clock::awaitDelay
            }
            try {
                session.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                clock.awaitWaiter()

                eq.enqueue(
                    parcelEvent(
                        localId = 5,
                        name = "Simulator Pushed Parcel",
                        sequenceId = ParcelPropertiesProtocol.SEQ_SELECTED_PARCEL,
                    ),
                )
                val parcel = session.parcel.awaitStateValue(what = "pushed parcel 5") {
                    it?.takeIf { p -> p.localId == 5 }
                }
                assertEquals("Simulator Pushed Parcel", parcel.name)

                clock.awaitNoWaiters()
                sim.packets.clear()
                clock.advanceBy(10_000L)
                assertTrue(
                    "Fallback must be cancelled when simulator push arrives first",
                    sim.packets.none { it.first == Msg.ParcelPropertiesRequest },
                )
            } finally {
                eq.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun inspectedParcelQueryDoesNotCancelFallbackOrOverwriteActiveParcel() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val eq = ScriptedEventQueue()
            val clock = FakeMonotonicClock(1_000L)
            val http = FakeHttp { url, _ ->
                when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq")).toByteArray(),
                    )

                    url.endsWith("/eq") -> eq.pollResponse()

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc).apply {
                parcelPropertiesFallbackInitialDelayMs = 1_500L
                parcelPropertiesFallbackRetryIntervalMs = 2_000L
                parcelPropertiesFallbackMaxAttempts = 2
                parcelPropertiesFallbackDelay = clock::awaitDelay
            }
            try {
                session.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                clock.awaitWaiter()

                sim.packets.clear()
                assertTrue(
                    session.requestParcelProperties(
                        west = 0f,
                        south = 0f,
                        east = 16f,
                        north = 16f,
                        intent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
                    ),
                )
                val inspectReq = parseParcelRequest(sim.awaitPacket(Msg.ParcelPropertiesRequest))
                eq.enqueue(
                    parcelEvent(
                        localId = 88,
                        name = "Remote Inspected Parcel",
                        sequenceId = inspectReq.sequenceId,
                    ),
                )
                val inspected = session.inspectedParcel.awaitStateValue(what = "inspected parcel 88") {
                    it?.takeIf { p -> p.localId == 88 }
                }
                assertEquals("Remote Inspected Parcel", inspected.name)
                assertNull("Inspected reply must not populate active parcel", session.parcel.value)
                assertEquals("Fallback waiter must remain active", 1, clock.activeWaiters)

                sim.packets.clear()
                clock.advanceBy(1_500L)
                val fallbackReq = parseParcelRequest(sim.awaitPacket(Msg.ParcelPropertiesRequest))
                eq.enqueue(
                    parcelEvent(
                        localId = 19,
                        name = "Active Fallback Parcel",
                        sequenceId = fallbackReq.sequenceId,
                    ),
                )
                val active = session.parcel.awaitStateValue(what = "active parcel 19") {
                    it?.takeIf { p -> p.localId == 19 }
                }
                assertEquals("Active Fallback Parcel", active.name)
                clock.awaitNoWaiters()
            } finally {
                eq.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun disconnectCancelsPendingFallbackImmediately() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val eq = ScriptedEventQueue()
            val clock = FakeMonotonicClock(1_000L)
            val http = FakeHttp { url, _ ->
                when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq")).toByteArray(),
                    )

                    url.endsWith("/eq") -> eq.pollResponse()

                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val session = createTestViewerSession(http, sc).apply {
                parcelPropertiesFallbackInitialDelayMs = 1_500L
                parcelPropertiesFallbackRetryIntervalMs = 2_000L
                parcelPropertiesFallbackMaxAttempts = 3
                parcelPropertiesFallbackDelay = clock::awaitDelay
            }
            try {
                session.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                clock.awaitWaiter()

                sim.packets.clear()
                session.logout()
                clock.awaitNoWaiters()

                clock.advanceBy(10_000L)
                assertTrue(
                    "Disconnect must cancel fallback and send no ParcelPropertiesRequest",
                    sim.packets.none { it.first == Msg.ParcelPropertiesRequest },
                )
            } finally {
                eq.close()
                sc.cancel()
            }
        }
    }

    @Test
    fun regionChangeCancelsOldFallbackAndSchedulesFreshFallbackForNewRegion() = runBlocking {
        FakeSim().use { simA ->
            FakeSim(agent = simA.agent).use { simB ->
                val sc = scope()
                val eqA = ScriptedEventQueue()
                val eqB = ScriptedEventQueue()
                val clock = FakeMonotonicClock(1_000L)
                val http = FakeHttp { url, _ ->
                    when {
                        url.endsWith("/seed-a") -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq-a")).toByteArray(),
                        )

                        url.endsWith("/seed-b") -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq-b")).toByteArray(),
                        )

                        url.endsWith("/eq-a") -> eqA.pollResponse()

                        url.endsWith("/eq-b") -> eqB.pollResponse()

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }
                val session = createTestViewerSession(http, sc).apply {
                    parcelPropertiesFallbackInitialDelayMs = 1_500L
                    parcelPropertiesFallbackRetryIntervalMs = 2_000L
                    parcelPropertiesFallbackMaxAttempts = 2
                    parcelPropertiesFallbackDelay = clock::awaitDelay
                }
                try {
                    session.connect(login(simA.socket.localPort, simA.agent, "https://caps.test/seed-a"))
                    clock.awaitWaiter()
                    assertEquals(1, clock.delayInvocations)

                    simA.packets.clear()
                    simB.packets.clear()
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = simB.socket.localPort,
                        seedCapability = "https://caps.test/seed-b",
                        startCapabilities = true,
                    )
                    eqA.close()

                    // Wait for the new region's fallback timer to register.
                    withTimeoutOrNullCheck(2_000L) {
                        while (clock.delayInvocations < 2) {
                            kotlinx.coroutines.delay(10)
                        }
                    }
                    assertEquals(1, clock.activeWaiters)

                    clock.advanceBy(1_500L)
                    val reqB = parseParcelRequest(simB.awaitPacket(Msg.ParcelPropertiesRequest))
                    assertTrue(reqB.sequenceId > 0)
                    assertTrue(
                        "Old region simulator must not receive fallback request after region change",
                        simA.packets.none { it.first == Msg.ParcelPropertiesRequest },
                    )

                    eqB.enqueue(
                        parcelEvent(
                            localId = 202,
                            name = "New Region Parcel",
                            sequenceId = reqB.sequenceId,
                        ),
                    )
                    val newParcel = session.parcel.awaitStateValue(what = "new region parcel 202") {
                        it?.takeIf { p -> p.localId == 202 }
                    }
                    assertEquals("New Region Parcel", newParcel.name)
                    clock.awaitNoWaiters()
                } finally {
                    eqA.close()
                    eqB.close()
                    session.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test
    fun fallbackCellAroundPositionSanitizesNullAndNonFiniteCoordinates() {
        assertEquals(ParcelSelectionBounds(128f, 128f, 132f, 132f), parcelPropertiesFallbackCellAround(null))
        assertEquals(
            ParcelSelectionBounds(128f, 128f, 132f, 132f),
            parcelPropertiesFallbackCellAround(Vec3(Float.NaN, Float.POSITIVE_INFINITY, 20f)),
        )
        assertEquals(
            ParcelSelectionBounds(0f, 252f, 4f, 256f),
            parcelPropertiesFallbackCellAround(Vec3(0f, 256f, 20f)),
        )
    }

    private suspend fun withTimeoutOrNullCheck(timeoutMs: Long, block: suspend () -> Unit) {
        kotlinx.coroutines.withTimeout(timeoutMs) {
            block()
        }
    }
}
