package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.parcel.BanLineKind
import app.linkpoint.core.parcel.ParcelPropertiesProtocol
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import app.linkpoint.core.parcel.ParcelPropertiesRoute
import app.linkpoint.core.parcel.ParcelPropertiesSessionState
import app.linkpoint.core.parcel.parseParcelPropertiesEvent
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class ParcelPropertiesRoutingTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun scope() = liveIoTestScope()

    private fun login(port: Int, agent: UUID, seed: String) = LoginResult(
        agentId = agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 88,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = seed,
        firstName = "Parcel",
        lastName = "Router",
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
        parcelFlags: Long,
        sequenceId: Int? = null,
        requestResult: Int? = null,
        ownerId: UUID? = null,
        mediaUrl: String = "",
        aabbMin: List<Double>? = null,
        aabbMax: List<Double>? = null,
    ): Map<String, Any> {
        val data = linkedMapOf<String, Any>(
            "LocalID" to localId,
            "Name" to name,
            "ParcelFlags" to parcelFlags,
            "Area" to 512,
        )
        if (sequenceId != null) data["SequenceID"] = sequenceId
        if (requestResult != null) data["RequestResult"] = requestResult
        if (ownerId != null) data["OwnerID"] = ownerId
        if (mediaUrl.isNotEmpty()) data["MediaURL"] = mediaUrl
        if (aabbMin != null) data["AABBMin"] = aabbMin
        if (aabbMax != null) data["AABBMax"] = aabbMax
        return mapOf(
            "message" to "ParcelProperties",
            "body" to mapOf("ParcelData" to listOf(data)),
        )
    }

    @Test
    fun protocolRoutesAllSequenceIdsAndRequestResults() {
        // Non-zero RequestResult is always ignored
        assertEquals(
            ParcelPropertiesRoute.IGNORE,
            ParcelPropertiesProtocol.route(
                sequenceId = ParcelPropertiesProtocol.SEQ_SELECTED_PARCEL,
                requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_MULTIPLE,
                pendingIntent = null,
            ),
        )
        assertEquals(
            ParcelPropertiesRoute.IGNORE,
            ParcelPropertiesProtocol.route(
                sequenceId = 1,
                requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_NO_DATA,
                pendingIntent = ParcelPropertiesRequestIntent.CURRENT_PARCEL_REFRESH,
            ),
        )

        // Omitted or -10000 SequenceID routes to active parcel
        assertEquals(
            ParcelPropertiesRoute.ACTIVE_PARCEL,
            ParcelPropertiesProtocol.route(null, null, null),
        )
        assertEquals(
            ParcelPropertiesRoute.ACTIVE_PARCEL,
            ParcelPropertiesProtocol.route(ParcelPropertiesProtocol.SEQ_SELECTED_PARCEL, 0, null),
        )

        // Collision and hovered SequenceIDs route only to restricted overlay
        for (seq in listOf(
            ParcelPropertiesProtocol.SEQ_COLLISION_NOT_IN_GROUP,
            ParcelPropertiesProtocol.SEQ_COLLISION_BANNED,
            ParcelPropertiesProtocol.SEQ_COLLISION_NOT_ON_LIST,
            ParcelPropertiesProtocol.SEQ_HOVERED_PARCEL,
        )) {
            assertEquals(
                "Expected RESTRICTED_OVERLAY_ONLY for SequenceID=$seq",
                ParcelPropertiesRoute.RESTRICTED_OVERLAY_ONLY,
                ParcelPropertiesProtocol.route(seq, 0, null),
            )
        }

        // Positive SequenceID routes by pending intent or ignores when unmatched
        assertEquals(
            ParcelPropertiesRoute.ACTIVE_PARCEL,
            ParcelPropertiesProtocol.route(7, 0, ParcelPropertiesRequestIntent.CURRENT_PARCEL_REFRESH),
        )
        assertEquals(
            ParcelPropertiesRoute.INSPECTED_PARCEL,
            ParcelPropertiesProtocol.route(8, 0, ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY),
        )
        assertEquals(
            ParcelPropertiesRoute.IGNORE,
            ParcelPropertiesProtocol.route(9, 0, null),
        )
        assertEquals(
            ParcelPropertiesRoute.IGNORE,
            ParcelPropertiesProtocol.route(0, 0, null),
        )
        assertEquals(
            ParcelPropertiesRoute.IGNORE,
            ParcelPropertiesProtocol.route(-99_999, 0, null),
        )
    }

    @Test
    fun pendingRequestTrackerEvictsOldestBeyondBoundAndClears() {
        val state = ParcelPropertiesSessionState(maxPendingRequests = 3)
        val s1 = state.allocateSequenceId(ParcelPropertiesRequestIntent.CURRENT_PARCEL_REFRESH)
        val s2 = state.allocateSequenceId(ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY)
        val s3 = state.allocateSequenceId(ParcelPropertiesRequestIntent.CURRENT_PARCEL_REFRESH)
        val s4 = state.allocateSequenceId(ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY)

        assertEquals(3, state.pendingRequestCount())
        assertNull("Oldest entry s1 should have been evicted", state.consumeIntent(s1))
        assertEquals(ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY, state.consumeIntent(s2))
        assertNull("Consuming s2 a second time must return null", state.consumeIntent(s2))
        assertEquals(ParcelPropertiesRequestIntent.CURRENT_PARCEL_REFRESH, state.consumeIntent(s3))

        state.clearOnRegionChangeOrDisconnect()
        assertEquals(0, state.pendingRequestCount())
        assertNull(state.consumeIntent(s4))
        assertNull(state.inspectedParcel.value)
    }

    @Test
    fun collisionAndHoveredEventsUpdateOverlayWithoutMutatingActiveParcelOrFlight() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val eq = ScriptedEventQueue()
            val otherOwner = UUID(9, 9)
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
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                // Establish active fly-enabled parcel with media
                eq.enqueue(
                    parcelEvent(
                        localId = 10,
                        name = "Fly Home",
                        parcelFlags = ParcelFlags.ALLOW_FLY or ParcelFlags.ALLOW_OTHER_SCRIPTS,
                        sequenceId = ParcelPropertiesProtocol.SEQ_SELECTED_PARCEL,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                        ownerId = sim.agent,
                        mediaUrl = "https://media.example/home.mp4",
                    ),
                )
                val _ = session.parcel.awaitStateValue(what = "active parcel 10") { it?.takeIf { p -> p.localId == 10 } }
                val activeRevBefore = session.parcelPropertiesRevision.awaitState(what = "active rev >= 1") { it >= 1L }
                assertTrue(session.parcelAllowsFly.value)
                assertEquals("https://media.example/home.mp4", session.parcelMedia.value?.url)

                // Collision (-20000, -30000, -40000) and hovered (-50000) with ALLOW_FLY unset
                val overlayCases = listOf(
                    Triple(ParcelPropertiesProtocol.SEQ_COLLISION_NOT_IN_GROUP, 21, 0.0),
                    Triple(ParcelPropertiesProtocol.SEQ_COLLISION_BANNED, 22, 16.0),
                    Triple(ParcelPropertiesProtocol.SEQ_COLLISION_NOT_ON_LIST, 23, 32.0),
                    Triple(ParcelPropertiesProtocol.SEQ_HOVERED_PARCEL, 24, 48.0),
                )
                for ((seqId, localId, xMin) in overlayCases) {
                    val overlayVersionBefore = session.parcelOverlayVersion.value
                    eq.enqueue(
                        parcelEvent(
                            localId = localId,
                            name = "Restricted Neighbor $localId",
                            parcelFlags = ParcelFlags.USE_BAN_LIST, // ALLOW_FLY unset
                            sequenceId = seqId,
                            requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                            ownerId = otherOwner,
                            mediaUrl = "https://media.example/neighbor-$localId.mp4",
                            aabbMin = listOf(xMin, 0.0, 0.0),
                            aabbMax = listOf(xMin + 8.0, 8.0, 20.0),
                        ),
                    )
                    val _ = session.parcelOverlayVersion.awaitState(what = "overlay bump for seq $seqId") {
                        it > overlayVersionBefore
                    }
                    val cellX = (xMin / 4.0).toInt()
                    assertEquals(
                        "Expected ban line overlay for seq $seqId",
                        BanLineKind.NO_ENTRY_YELLOW,
                        session.parcelOverlaySnapshot.value.banKindAt(cellX, 0),
                    )
                }

                // Active parcel, flight, revision, media, and inspectedParcel remain completely intact
                assertEquals(10, session.parcel.value?.localId)
                assertEquals("Fly Home", session.parcel.value?.name)
                assertEquals(activeRevBefore, session.parcelPropertiesRevision.value)
                assertTrue("Collision/hovered events must not clear parcelAllowsFly", session.parcelAllowsFly.value)
                assertEquals("https://media.example/home.mp4", session.parcelMedia.value?.url)
                assertNull(session.inspectedParcel.value)
            } finally {
                eq.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun nonZeroRequestResultLeavesActiveParcelAndFlightUnchanged() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val eq = ScriptedEventQueue()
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
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                eq.enqueue(
                    parcelEvent(
                        localId = 12,
                        name = "Sky Deck",
                        parcelFlags = ParcelFlags.ALLOW_FLY,
                        sequenceId = ParcelPropertiesProtocol.SEQ_SELECTED_PARCEL,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                    ),
                )
                val _ = session.parcel.awaitStateValue(what = "active parcel 12") { it?.takeIf { p -> p.localId == 12 } }
                val revBefore = session.parcelPropertiesRevision.awaitState(what = "active rev >= 1") { it >= 1L }

                // Enqueue non-single replies followed by a sentinel inspected reply to fence EventQueue delivery
                eq.enqueue(
                    parcelEvent(
                        localId = 77,
                        name = "Multiple Selection",
                        parcelFlags = 0L,
                        sequenceId = ParcelPropertiesProtocol.SEQ_SELECTED_PARCEL,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_MULTIPLE,
                    ),
                )
                eq.enqueue(
                    parcelEvent(
                        localId = 78,
                        name = "No Data",
                        parcelFlags = 0L,
                        sequenceId = ParcelPropertiesProtocol.SEQ_SELECTED_PARCEL,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_NO_DATA,
                    ),
                )

                assertTrue(
                    session.requestParcelProperties(
                        west = 0f,
                        south = 0f,
                        east = 16f,
                        north = 16f,
                        intent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
                    ),
                )
                val reqBody = sim.awaitPacket(Msg.ParcelPropertiesRequest)
                val reader = WireReader(reqBody)
                val _ = reader.uuid() // agentId
                val _ = reader.uuid() // sessionId
                val sentinelSeq = reader.s32()
                eq.enqueue(
                    parcelEvent(
                        localId = 99,
                        name = "Fence Inspected",
                        parcelFlags = 0L,
                        sequenceId = sentinelSeq,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                    ),
                )
                val _ = session.inspectedParcel.awaitStateValue(what = "fence inspected parcel") {
                    it?.takeIf { p -> p.localId == 99 }
                }

                assertEquals(12, session.parcel.value?.localId)
                assertEquals(revBefore, session.parcelPropertiesRevision.value)
                assertTrue(session.parcelAllowsFly.value)
            } finally {
                eq.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun inspectedQueryUpdatesInspectedParcelWhileKeepingAutoPilotFlightAndCurrentRefreshUpdatesActive() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val eq = ScriptedEventQueue()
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
            val session = createTestViewerSession(http, sc)
            try {
                session.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))

                // Active fly-enabled parcel (omitted SequenceID compatibility)
                eq.enqueue(
                    parcelEvent(
                        localId = 30,
                        name = "Current Fly Parcel",
                        parcelFlags = ParcelFlags.ALLOW_FLY,
                        ownerId = sim.agent,
                    ),
                )
                val _ = session.parcel.awaitStateValue(what = "active parcel 30") { it?.takeIf { p -> p.localId == 30 } }
                val activeRevAfterInit = session.parcelPropertiesRevision.awaitState(what = "active rev >= 1") { it >= 1L }
                val _ = session.parcelAllowsFly.awaitState(what = "active parcel allows fly") { it }
                assertTrue(session.parcelAllowsFly.value)

                // 1. Remote grid inspection query for a no-fly parcel
                sim.packets.clear()
                assertTrue(
                    session.requestParcelProperties(
                        west = 64f,
                        south = 64f,
                        east = 96f,
                        north = 96f,
                        snapSelection = false,
                        intent = ParcelPropertiesRequestIntent.INSPECTED_PARCEL_QUERY,
                    ),
                )
                val inspectReqBody = sim.awaitPacket(Msg.ParcelPropertiesRequest)
                val inspectReader = WireReader(inspectReqBody)
                val _ = inspectReader.uuid()
                val _ = inspectReader.uuid()
                val inspectSeq = inspectReader.s32()
                assertTrue(inspectSeq >= 1)

                eq.enqueue(
                    parcelEvent(
                        localId = 44,
                        name = "Remote No-Fly Lot",
                        parcelFlags = 0L,
                        sequenceId = inspectSeq,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                    ),
                )
                val inspected = session.inspectedParcel.awaitStateValue(what = "inspected parcel 44") {
                    it?.takeIf { p -> p.localId == 44 }
                }
                assertEquals("Remote No-Fly Lot", inspected.name)
                val inspectedRev = session.inspectedParcelPropertiesRevision.awaitState(
                    what = "inspected rev >= 1",
                ) { it >= 1L }
                assertEquals(1L, inspectedRev)

                // Active parcel and Auto-Pilot flight stay enabled
                assertEquals(30, session.parcel.value?.localId)
                assertEquals(activeRevAfterInit, session.parcelPropertiesRevision.value)
                assertTrue(session.parcelAllowsFly.value)
                session.startAutoPilotTo(x = 140f, y = 140f, z = 120f, label = "High Platform")
                val _ = session.isFlying.awaitState(what = "AutoPilot flight enabled") { it }
                assertTrue(session.isFlying.value)
                session.stopAutoPilot("Test complete")

                // 2. divideParcel follow-up request routes to inspectedParcel without disrupting active flight
                sim.packets.clear()
                val divResult = session.divideParcel(64f, 64f, 80f, 80f)
                assertNotNull(divResult)
                val divPropBody = sim.awaitPacket(Msg.ParcelPropertiesRequest)
                val divReader = WireReader(divPropBody)
                val _ = divReader.uuid()
                val _ = divReader.uuid()
                val divSeq = divReader.s32()
                eq.enqueue(
                    parcelEvent(
                        localId = 45,
                        name = "Subdivided Lot",
                        parcelFlags = 0L,
                        sequenceId = divSeq,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                    ),
                )
                val subdivided = session.inspectedParcel.awaitStateValue(what = "subdivided parcel 45") {
                    it?.takeIf { p -> p.localId == 45 }
                }
                assertEquals("Subdivided Lot", subdivided.name)
                assertEquals(30, session.parcel.value?.localId)
                assertTrue(session.parcelAllowsFly.value)

                // 3. Current-parcel refresh (retry / media reload) updates active parcel & revision
                sim.packets.clear()
                assertTrue(
                    session.requestParcelProperties(
                        west = 124f,
                        south = 124f,
                        east = 128f,
                        north = 128f,
                        snapSelection = false,
                        intent = ParcelPropertiesRequestIntent.CURRENT_PARCEL_REFRESH,
                    ),
                )
                val refreshBody = sim.awaitPacket(Msg.ParcelPropertiesRequest)
                val refreshReader = WireReader(refreshBody)
                val _ = refreshReader.uuid()
                val _ = refreshReader.uuid()
                val refreshSeq = refreshReader.s32()
                eq.enqueue(
                    parcelEvent(
                        localId = 30,
                        name = "Current Fly Parcel Refreshed",
                        parcelFlags = 0L,
                        sequenceId = refreshSeq,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                        ownerId = sim.agent,
                    ),
                )
                val refreshed = session.parcel.awaitStateValue(what = "refreshed active parcel") {
                    it?.takeIf { p -> p.name == "Current Fly Parcel Refreshed" }
                }
                assertEquals(30, refreshed.localId)
                val activeRevAfterRefresh = session.parcelPropertiesRevision.awaitState(
                    what = "refreshed active rev",
                ) { it >= activeRevAfterInit + 1L }
                assertEquals(activeRevAfterInit + 1L, activeRevAfterRefresh)
                val _ = session.parcelAllowsFly.awaitState(what = "refreshed parcel disallows fly") { !it }
                assertFalse(session.parcelAllowsFly.value)

                // 4. Stale / unmatched positive SequenceID is ignored
                eq.enqueue(
                    parcelEvent(
                        localId = 999,
                        name = "Stale Positive Seq",
                        parcelFlags = ParcelFlags.ALLOW_FLY,
                        sequenceId = 99_999,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                    ),
                )
                delay(120)
                assertEquals(30, session.parcel.value?.localId)
                assertEquals(activeRevAfterInit + 1L, session.parcelPropertiesRevision.value)
                assertFalse(session.parcelAllowsFly.value)
            } finally {
                eq.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun activeParcelDwellAutoRequestPreservationAndFiltering() = runBlocking {
        FakeSim().use { sim ->
            val sc = scope()
            val eq = ScriptedEventQueue()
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
            val session = createTestViewerSession(http, sc)
            try {
                // Calling requestParcelDwell() while disconnected must be a safe no-op.
                session.requestParcelDwell()

                session.connect(login(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                val parcelAId = UUID.fromString("aaaaaaaa-0000-0000-0000-000000000001")
                val parcelBId = UUID.fromString("bbbbbbbb-0000-0000-0000-000000000002")

                // 1. Active non-public parcel load auto-requests ParcelDwellRequest.
                sim.packets.clear()
                eq.enqueue(
                    parcelEvent(
                        localId = 10,
                        name = "Sunset Harbor Plaza",
                        parcelFlags = ParcelFlags.ALLOW_FLY,
                        sequenceId = ParcelPropertiesProtocol.SEQ_SELECTED_PARCEL,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                        ownerId = sim.agent,
                    ),
                )
                val loadedA = session.parcel.awaitStateValue(what = "active parcel 10") { it?.takeIf { p -> p.localId == 10 } }
                assertNull(loadedA.dwell)
                val reqBody = sim.awaitPacket(Msg.ParcelDwellRequest)
                val reqReader = WireReader(reqBody)
                assertEquals(sim.agent, reqReader.uuid())
                val _ = reqReader.uuid() // sessionId
                assertEquals(10, reqReader.s32())
                assertEquals(Messages.NULL_UUID, reqReader.uuid())

                // 2. Stale localId reply is ignored.
                sim.inject(
                    Outgoing(
                        Msg.ParcelDwellReply,
                        WireWriter().uuid(sim.agent).s32(999).uuid(parcelBId).f32(9999f).toByteArray(),
                        true,
                    ),
                )
                delay(100)
                assertNull(session.parcel.value?.dwell)

                // 3. Non-finite and negative dwell replies are ignored.
                for (badDwell in listOf(Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, -1f)) {
                    sim.inject(
                        Outgoing(
                            Msg.ParcelDwellReply,
                            WireWriter().uuid(sim.agent).s32(10).uuid(parcelAId).f32(badDwell).toByteArray(),
                            true,
                        ),
                    )
                }
                delay(100)
                assertNull(session.parcel.value?.dwell)

                // 4. Valid ParcelDwellReply updates active parcel dwell.
                sim.inject(
                    Outgoing(
                        Msg.ParcelDwellReply,
                        WireWriter().uuid(sim.agent).s32(10).uuid(parcelAId).f32(1482f).toByteArray(),
                        true,
                    ),
                )
                val withDwell = session.parcel.awaitStateValue(what = "parcel 10 dwell 1482") {
                    it?.takeIf { p -> p.localId == 10 && p.dwell == 1482f }
                }
                assertEquals(1482f, withDwell.dwell)

                // 5. Same-parcel ParcelProperties refresh preserves existing dwell.
                eq.enqueue(
                    parcelEvent(
                        localId = 10,
                        name = "Sunset Harbor Plaza Renamed",
                        parcelFlags = ParcelFlags.ALLOW_FLY,
                        sequenceId = ParcelPropertiesProtocol.SEQ_SELECTED_PARCEL,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                        ownerId = sim.agent,
                    ),
                )
                val refreshedA = session.parcel.awaitStateValue(what = "refreshed parcel 10") {
                    it?.takeIf { p -> p.name == "Sunset Harbor Plaza Renamed" }
                }
                assertEquals(1482f, refreshedA.dwell)
                // Drain the dwell refresh request triggered by parcel 10 before testing public parcel 20.
                val _ = sim.awaitPacket(Msg.ParcelDwellRequest)

                // 6. Crossing to a different parcel resets dwell to null; public parcel skips auto-request.
                sim.packets.clear()
                eq.enqueue(
                    parcelEvent(
                        localId = 20,
                        name = "Public Road",
                        parcelFlags = ParcelFlags.ALLOW_FLY,
                        sequenceId = ParcelPropertiesProtocol.SEQ_SELECTED_PARCEL,
                        requestResult = ParcelPropertiesProtocol.REQUEST_RESULT_SUCCESS,
                        ownerId = null,
                    ),
                )
                val publicParcel = session.parcel.awaitStateValue(what = "public parcel 20") {
                    it?.takeIf { p -> p.localId == 20 }
                }
                assertNull(publicParcel.dwell)
                delay(100)
                val dwellRequestsForPublicParcel = sim.packets.filter { (id, body) ->
                    if (id != Msg.ParcelDwellRequest) return@filter false
                    val reader = WireReader(body)
                    val _ = reader.uuid()
                    val _ = reader.uuid()
                    reader.s32() == 20
                }
                assertTrue(
                    "Public parcel must not auto-send ParcelDwellRequest",
                    dwellRequestsForPublicParcel.isEmpty(),
                )
            } finally {
                eq.close()
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun parseParcelPropertiesEventPopulatesSimWideAndBonusCapacity() {
        val body = mapOf(
            "ParcelData" to listOf(
                mapOf(
                    "LocalID" to 42,
                    "Name" to "Multi-Parcel Estate",
                    "Area" to 512,
                    "MaxPrims" to 117,
                    "TotalPrims" to 150,
                    "SimWideMaxPrims" to 500,
                    "SimWideTotalPrims" to 350,
                    "ParcelPrimBonus" to 2.0,
                    "ParcelFlags" to ParcelFlags.CREATE_OBJECTS,
                ),
            ),
        )
        val parsed = parseParcelPropertiesEvent(
            eventBody = body,
            parseVec3 = { null },
            mediaParser = { _, _ -> null },
        )
        assertNotNull(parsed)
        val info = parsed!!.info
        assertEquals(117, info.maxPrims)
        assertEquals(150, info.totalPrims)
        assertEquals(500, info.simWideMaxPrims)
        assertEquals(350, info.simWideTotalPrims)
        assertEquals(2.0f, info.parcelPrimBonus)
        // Sim-wide pool takes precedence even though per-parcel totalPrims > maxPrims.
        assertEquals(150, info.effectiveRemainingPrims())

        // Without sim-wide pool, bonus multiplier scales base maxPrims (117 * 2.0 = 234; 234 - 150 = 84).
        val bonusOnly = info.copy(simWideMaxPrims = null, simWideTotalPrims = null)
        assertEquals(84, bonusOnly.effectiveRemainingPrims())

        // Without sim-wide pool or bonus (legacy/OpenSim), falls back to raw maxPrims - totalPrims.
        val legacyParcel = ParcelInfo(
            localId = 43,
            name = "Legacy OpenSim",
            description = "",
            areaSqm = 512,
            ownerId = null,
            maxPrims = 117,
            totalPrims = 40,
            musicUrl = "",
            mediaUrl = "",
        )
        assertEquals(77, legacyParcel.effectiveRemainingPrims())

        // OpenSim placeholder zero sim-wide fields degrade cleanly to per-parcel capacity.
        val zeroSimWidePlaceholder = legacyParcel.copy(simWideMaxPrims = 0, simWideTotalPrims = 0)
        assertEquals(77, zeroSimWidePlaceholder.effectiveRemainingPrims())
    }

    @Test
    fun parseParcelPropertiesEventDecodesAvatarSoundFlagsAndDefaultsWhenAbsent() {
        fun parseWith(fields: Map<String, Any>): ParcelInfo {
            val parcelData = linkedMapOf<String, Any>(
                "LocalID" to 55,
                "Name" to "Sound Stage",
                "Area" to 1024,
                "ParcelFlags" to ParcelFlags.ALLOW_FLY,
            )
            parcelData.putAll(fields)
            val parsed = parseParcelPropertiesEvent(
                eventBody = mapOf("ParcelData" to listOf(parcelData)),
                parseVec3 = { null },
                mediaParser = { _, _ -> null },
            )
            assertNotNull(parsed)
            return parsed!!.info
        }

        // Absent fields default both to true and leave haveNewParcelLimitData false
        val legacy = parseWith(emptyMap())
        assertTrue(legacy.anyAvSounds)
        assertTrue(legacy.groupAvSounds)
        assertFalse(legacy.haveNewParcelLimitData)

        // Boolean values decoded accurately
        val groupOnly = parseWith(mapOf("AnyAVSounds" to false, "GroupAVSounds" to true))
        assertFalse(groupOnly.anyAvSounds)
        assertTrue(groupOnly.groupAvSounds)
        assertTrue(groupOnly.haveNewParcelLimitData)

        val muted = parseWith(mapOf("AnyAVSounds" to false, "GroupAVSounds" to false))
        assertFalse(muted.anyAvSounds)
        assertFalse(muted.groupAvSounds)
        assertTrue(muted.haveNewParcelLimitData)

        // Numeric 1/0 values decoded accurately
        val numericGroup = parseWith(mapOf("AnyAVSounds" to 0, "GroupAVSounds" to 1))
        assertFalse(numericGroup.anyAvSounds)
        assertTrue(numericGroup.groupAvSounds)
        assertTrue(numericGroup.haveNewParcelLimitData)

        val numericAll = parseWith(mapOf("AnyAVSounds" to 1, "GroupAVSounds" to 1))
        assertTrue(numericAll.anyAvSounds)
        assertTrue(numericAll.groupAvSounds)
        assertTrue(numericAll.haveNewParcelLimitData)
    }
}
