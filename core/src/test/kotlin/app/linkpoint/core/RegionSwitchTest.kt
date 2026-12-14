package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.model.ChatKind
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.PendingOffer
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.AgentControl
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Teleport and region crossing against two loopback simulators. The viewer learns about both through the
 * event queue capability, so a scripted HTTP fake serves the seed capabilities and the event queues.
 */
class RegionSwitchTest {
    private val loopback = byteArrayOf(127, 0, 0, 1)

    /** Seed capabilities and event queues for any number of fake simulators, keyed by a name. */
    private class Caps {
        val queues = java.util.concurrent.ConcurrentHashMap<String, ConcurrentLinkedQueue<Map<String, Any?>>>()

        fun queue(sim: String) = queues.computeIfAbsent(sim) { ConcurrentLinkedQueue() }

        fun seed(sim: String) = "http://caps.test/$sim/seed"

        fun eq(sim: String) = "http://caps.test/$sim/eq"

        fun http() = FakeHttp { url, _ ->
            val sim = url.removePrefix("http://caps.test/").substringBefore('/')
            when {
                url.endsWith("/seed") -> {
                    HttpResponse(200, Llsd.toXml(mapOf("EventQueueGet" to eq(sim))).toByteArray())
                }

                url.endsWith("/eq") -> {
                    val events = generateSequence { queue(sim).poll() }.toList()
                    if (events.isEmpty()) {
                        delay(30)
                        HttpResponse(499, ByteArray(0))
                    } else {
                        HttpResponse(200, Llsd.toXml(mapOf("id" to 1, "events" to events)).toByteArray())
                    }
                }

                else -> {
                    HttpResponse(404, ByteArray(0))
                }
            }
        }
    }

    private fun login(
        sim: FakeSim,
        seed: String,
    ) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seed,
        firstName = "Test",
        lastName = "Resident",
        regionX = sim.gridX * 256,
        regionY = sim.gridY * 256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private suspend fun <T> eventually(
        timeoutMs: Long = 8000,
        f: () -> T?,
    ): T {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            f()?.let { return it }
            delay(25)
        }
        throw AssertionError("condition not met in ${timeoutMs}ms")
    }

    private fun simEvent(
        name: String,
        key: String,
        sim: FakeSim,
        seed: String,
    ) = mapOf(
        "message" to name,
        "body" to
            mapOf(
                key to
                    listOf(mapOf("SimIP" to loopback, "SimPort" to sim.socket.localPort, "SeedCapability" to seed)),
            ),
    )

    @Test fun teleportByNameMovesTheSessionToTheNewRegion() = runBlocking {
        FakeSim("Origin", 1000, 1001).use { origin ->
            FakeSim("Elsewhere", 2000, 2001).use { target ->
                origin.knownRegions += Triple("Elsewhere", 2000, 2001)
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s =
                    ViewerSession(
                        caps.http(),
                        scope,
                        eventQueueBaseBackoffMs = 20L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        eventQueueMinHeldPollMs = 0L,
                        arrivalGraceMs = 0L,
                    )
                val notices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice>()
                scope.launch { s.notices.collect { notices += it } }
                s.connect(login(origin, caps.seed("origin")))
                eventually { s.region.value?.takeIf { it.name == "Origin" } }
                val firstCircuit = s.currentCircuit

                s.teleport("elsewhere") // lookup is case-insensitive
                eventually { origin.teleportRequests.firstOrNull() }
                assertEquals(listOf((2000L * 256 shl 32) or (2001L * 256)), origin.teleportRequests.toList())

                // A TeleportFinish without a usable Info block must not break the session.
                caps.queue("origin").add(
                    mapOf(
                        "message" to "TeleportFinish",
                        "body" to mapOf("Info" to emptyList<Any>()),
                    ),
                )
                caps.queue("origin").add(simEvent("TeleportFinish", "Info", target, caps.seed("target")))

                val region = eventually { s.region.value?.takeIf { it.name == "Elsewhere" } }
                assertEquals(
                    (2000L * 256 shl 32) or (2001L * 256),
                    eventually {
                        s.region.value
                            ?.handle
                            ?.takeIf { it != 0L }
                    },
                )
                assertEquals(ConnectionState.CONNECTED, s.state.value)
                assertNotNull(region)
                assertTrue(target.received.contains(Msg.UseCircuitCode))
                assertTrue(target.received.contains(Msg.CompleteAgentMovement))
                assertNotSame(firstCircuit, s.currentCircuit)
                eventually { s.capabilities.value["EventQueueGet"]?.takeIf { it == caps.eq("target") } }
                eventually { s.scene.get(5) } // objects streamed by the new region are kept
                assertTrue(notices.any { it is ViewerNotice.Teleport })
                assertTrue("no error notices expected: $notices", notices.none { it is ViewerNotice.Error })

                // Chat now goes to the new simulator, not the old one.
                s.sendChat("after the jump")
                eventually { target.chatSeen.firstOrNull { it == "after the jump" } }
                assertTrue(origin.chatSeen.isEmpty())
                s.logout()
                scope.cancel()
            }
        }
    }

    @Test fun teleportToUnknownRegionThrowsAndStaysPut() = runBlocking {
        FakeSim("Origin").use { origin ->
            val caps = Caps()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val s =
                ViewerSession(
                    caps.http(),
                    scope,
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
            s.connect(login(origin, caps.seed("origin")))
            val ex =
                try {
                    s.teleport("Nowhere")
                    null
                } catch (e: IllegalArgumentException) {
                    e
                }
            assertNotNull(ex)
            assertTrue(ex!!.message!!.contains("Nowhere"))
            delay(50) // a stray request would have reached the fake by now
            assertTrue(origin.teleportRequests.isEmpty())
            assertEquals(ConnectionState.CONNECTED, s.state.value)
            s.logout()
            scope.cancel()
        }
    }

    @Test fun crossingIntoANeighbourSwitchesCircuitAndClearsNearby() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s =
                    ViewerSession(
                        caps.http(),
                        scope,
                        eventQueueBaseBackoffMs = 20L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        eventQueueMinHeldPollMs = 0L,
                    )
                s.connect(login(west, caps.seed("west")))
                eventually { s.region.value?.takeIf { it.name == "West" } }
                eventually { s.scene.get(5) }

                caps.queue("west").add(simEvent("CrossedRegion", "RegionData", east, caps.seed("east")))

                eventually { s.region.value?.takeIf { it.name == "East" } }
                assertEquals(ConnectionState.CONNECTED, s.state.value)
                assertEquals(
                    (1001L * 256 shl 32) or (1001L * 256),
                    eventually {
                        s.region.value
                            ?.handle
                            ?.takeIf { it != 0L }
                    },
                )
                assertTrue(east.received.contains(Msg.UseCircuitCode))
                eventually { s.capabilities.value["EventQueueGet"]?.takeIf { it == caps.eq("east") } }
                s.sendChat("crossed")
                eventually { east.chatSeen.firstOrNull { it == "crossed" } }
                assertTrue(west.chatSeen.isEmpty())
                s.logout()
                scope.cancel()
            }
        }
    }

    private fun lureIm(
        sim: FakeSim,
        lureId: UUID,
    ) = sim.inject(
        Outgoing(
            Msg.ImprovedInstantMessage,
            WireWriter()
                .uuid(UUID(7, 7))
                .uuid(UUID(0, 0))
                .bool(
                    false,
                ).uuid(
                    sim.agent,
                ).u32(
                    0,
                ).uuid(
                    UUID(0, 0),
                ).vec3(
                    0f,
                    0f,
                    0f,
                ).u8(
                    0,
                ).u8(
                    22,
                ).uuid(
                    lureId,
                ).u32(0)
                .str1("Visiting Avatar")
                .str2("Join me at the beach")
                .bin2(ByteArray(0))
                .u32(0)
                .toByteArray(),
            true,
        ),
    )

    @Test fun acceptingALureSendsTheLureIdAndFollowsTheTeleport() = runBlocking {
        FakeSim("Origin", 1000, 1001).use { origin ->
            FakeSim("Beach", 3000, 3001).use { beach ->
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s =
                    ViewerSession(
                        caps.http(),
                        scope,
                        eventQueueBaseBackoffMs = 20L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        eventQueueMinHeldPollMs = 0L,
                        arrivalGraceMs = 0L,
                    )
                s.connect(login(origin, caps.seed("origin")))
                eventually { s.region.value?.takeIf { it.name == "Origin" } }

                val lureId = UUID.randomUUID()
                lureIm(origin, lureId)
                val offer =
                    eventually {
                        s.offers.value
                            .filterIsInstance<PendingOffer.Lure>()
                            .firstOrNull()
                    }
                assertEquals(lureId, offer.id)
                assertEquals("Join me at the beach", offer.text)
                assertEquals("Visiting Avatar", offer.fromName)
                assertTrue(
                    s.chat.value.any {
                        it.kind == ChatKind.SYSTEM &&
                            it.text.contains("offered you a teleport")
                    },
                )

                s.acceptOffer(offer)
                assertTrue("accepted offer is removed", s.offers.value.isEmpty())
                eventually { origin.lureRequests.firstOrNull() }
                assertEquals(listOf(lureId), origin.lureRequests.toList())

                caps.queue("origin").add(simEvent("TeleportFinish", "Info", beach, caps.seed("beach")))
                eventually { s.region.value?.takeIf { it.name == "Beach" } }
                assertEquals(ConnectionState.CONNECTED, s.state.value)
                s.logout()
                scope.cancel()
            }
        }
    }

    @Test fun decliningALureSendsNothingAndDropsTheOffer() = runBlocking {
        FakeSim("Origin").use { origin ->
            val caps = Caps()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val s =
                ViewerSession(
                    caps.http(),
                    scope,
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
            s.connect(login(origin, caps.seed("origin")))
            lureIm(origin, UUID.randomUUID())
            val offer = eventually { s.offers.value.firstOrNull() }
            s.declineOffer(offer)
            assertTrue(s.offers.value.isEmpty())
            delay(50)
            assertTrue(origin.lureRequests.isEmpty())
            s.logout()
            scope.cancel()
        }
    }

    @Test fun teleportHomeSendsAnAllZeroLandmarkAndFollowsTheTeleport() = runBlocking {
        FakeSim("Away", 1000, 1001).use { away ->
            FakeSim("Home", 500, 501).use { home ->
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s =
                    ViewerSession(
                        caps.http(),
                        scope,
                        eventQueueBaseBackoffMs = 20L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        eventQueueMinHeldPollMs = 0L,
                        arrivalGraceMs = 0L,
                    )
                s.connect(login(away, caps.seed("away")))
                eventually { s.region.value?.takeIf { it.name == "Away" } }

                s.teleportHome()
                eventually { away.landmarkRequests.firstOrNull() }
                assertEquals(listOf(UUID(0, 0)), away.landmarkRequests.toList())

                caps.queue("away").add(simEvent("TeleportFinish", "Info", home, caps.seed("home")))
                eventually { s.region.value?.takeIf { it.name == "Home" } }
                assertEquals(
                    (500L * 256 shl 32) or (501L * 256),
                    eventually {
                        s.region.value
                            ?.handle
                            ?.takeIf { it != 0L }
                    },
                )
                s.logout()
                scope.cancel()
            }
        }
    }

    @Test fun teleportFailureIsReportedAndTheSessionStaysInThePlace() = runBlocking {
        FakeSim("Origin").use { origin ->
            val caps = Caps()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val s =
                ViewerSession(
                    caps.http(),
                    scope,
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
            val notices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice>()
            scope.launch(start = CoroutineStart.UNDISPATCHED) { s.notices.collect { notices += it } }
            s.connect(login(origin, caps.seed("origin")))
            eventually { s.region.value?.takeIf { it.name == "Origin" } }
            origin.inject(
                Outgoing(
                    Msg.TeleportFailed,
                    WireWriter()
                        .uuid(origin.agent)
                        .str1("Region is full")
                        .u8(0)
                        .toByteArray(),
                    true,
                ),
            )
            val err = eventually { notices.filterIsInstance<ViewerNotice.Error>().firstOrNull() }
            assertTrue(err.toString(), err.toString().contains("Region is full"))
            assertEquals(ConnectionState.CONNECTED, s.state.value)
            assertEquals("Origin", s.region.value?.name)
            s.logout()
            scope.cancel()
        }
    }

    @Test fun teleportHomeAndLureRequireAConnection() {
        val s =
            ViewerSession(
                Caps().http(),
                CoroutineScope(Dispatchers.Default),
                endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
            )
        assertThrows(IllegalStateException::class.java) { s.teleportHome() }
        assertThrows(
            IllegalStateException::class.java,
        ) { s.acceptOffer(PendingOffer.Lure(UUID.randomUUID(), "x", "y")) }
    }

    private fun enableSimulator(sim: FakeSim) = mapOf(
        "message" to "EnableSimulator",
        "body" to
            mapOf(
                "SimulatorInfo" to
                    listOf(mapOf("Handle" to ByteArray(8), "IP" to loopback, "Port" to sim.socket.localPort)),
            ),
    )

    @Test fun anAnnouncedNeighbourGetsACircuitAndIsPromotedOnCrossing() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s =
                    ViewerSession(
                        caps.http(),
                        scope,
                        eventQueueBaseBackoffMs = 20L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        eventQueueMinHeldPollMs = 0L,
                    )
                s.connect(login(west, caps.seed("west")))
                eventually { s.region.value?.takeIf { it.name == "West" } }
                assertTrue("no circuit to the neighbour before it is announced", east.received.isEmpty())

                // The grid announces the neighbour (twice, as grids do): we open exactly one child circuit.
                caps.queue("west").add(enableSimulator(east))
                caps.queue("west").add(enableSimulator(east))
                eventually { east.received.firstOrNull { it == Msg.UseCircuitCode } }
                eventually { if (caps.queue("west").isEmpty()) true else null }
                delay(50)
                assertEquals(1, east.circuitCodeCount)
                assertFalse(
                    "a child circuit is not a region entry",
                    east.received.contains(Msg.CompleteAgentMovement),
                )
                assertEquals("still in the west", "West", s.region.value?.name)

                caps.queue("west").add(simEvent("CrossedRegion", "RegionData", east, caps.seed("east")))
                eventually { s.region.value?.takeIf { it.name == "East" } }
                assertEquals("the crossing reused the child circuit", 1, east.circuitCodeCount)
                assertTrue(east.received.contains(Msg.CompleteAgentMovement))
                assertEquals(ConnectionState.CONNECTED, s.state.value)
                s.sendChat("over the line")
                eventually { east.chatSeen.firstOrNull { it == "over the line" } }
                s.logout()
                scope.cancel()
            }
        }
    }

    @Test fun neighboursAreDroppedWhenTheSessionEnds() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s =
                    ViewerSession(
                        caps.http(),
                        scope,
                        eventQueueBaseBackoffMs = 20L,
                        pingIntervalMs = 100L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        eventQueueMinHeldPollMs = 0L,
                    )
                s.connect(login(west, caps.seed("west")))
                caps.queue("west").add(enableSimulator(east))
                eventually { east.received.firstOrNull { it == Msg.UseCircuitCode } }
                s.logout()
                val before = east.received.size
                delay(250) // a leaked child circuit would keep acking/pinging
                assertTrue("the child circuit should be closed", east.received.size - before <= 1)
                scope.cancel()
            }
        }
    }

    @Test fun aTeleportWaitsForASilentJustOpenedNeighbourButNotForever() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val nowMs =
                    java.util.concurrent.atomic
                        .AtomicLong(10_000L)
                val waitingOnNeighbour = CompletableDeferred<Unit>()
                val releaseNeighbourWait = CompletableDeferred<Unit>()
                val s =
                    ViewerSession(
                        http = caps.http(),
                        scope = scope,
                        monotonicClock = { nowMs.get() },
                        settleDelay = { ms ->
                            if (ms == 50L) {
                                waitingOnNeighbour.complete(Unit)
                                releaseNeighbourWait.await()
                            }
                        },
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                    )
                s.connect(login(west, caps.seed("west")))
                // Advance past the arrival grace period so only the silent neighbour holds back teleport.
                nowMs.addAndGet(3_000L)
                caps.queue("west").add(enableSimulator(east))
                eventually { east.received.firstOrNull { it == Msg.UseCircuitCode } }

                s.teleportHome()
                withTimeout(3_000) { waitingOnNeighbour.await() }
                assertTrue(
                    "the request is held back while the neighbour has not answered",
                    west.landmarkRequests.isEmpty(),
                )

                // Advance virtual clock past the 3 s neighbour-settle cap and release the settle loop.
                nowMs.addAndGet(3_000L)
                releaseNeighbourWait.complete(Unit)
                eventually { west.landmarkRequests.firstOrNull() }
                s.logout()
                scope.cancel()
            }
        }
    }

    @Test fun aTeleportGoesOutPromptlyOnceTheNeighbourHasAnswered() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                east.greetsOnUseCircuitCode = true
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val nowMs =
                    java.util.concurrent.atomic
                        .AtomicLong(10_000L)
                val pollCount =
                    java.util.concurrent.atomic
                        .AtomicInteger(0)
                val s =
                    ViewerSession(
                        http = caps.http(),
                        scope = scope,
                        eventQueueBaseBackoffMs = 20L,
                        monotonicClock = { nowMs.get() },
                        settleDelay = { ms ->
                            if (ms == 50L) {
                                pollCount.incrementAndGet()
                                delay(10)
                            }
                        },
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        eventQueueMinHeldPollMs = 0L,
                    )
                s.connect(login(west, caps.seed("west")))
                nowMs.addAndGet(3_000L) // past the arrival grace period, so only the neighbour matters
                caps.queue("west").add(enableSimulator(east))
                eventually { east.received.firstOrNull { it == Msg.UseCircuitCode } }
                delay(150) // allow the neighbour's RegionHandshake greeting to be processed
                // Virtual clock stays frozen at openedAt: if the neighbour had not answered, the settle
                // loop would never reach maxWaitMs. Reaching landmarkRequests proves it went out promptly.
                s.teleportHome()
                eventually { west.landmarkRequests.firstOrNull() }
                assertEquals(
                    "Neighbour already answered so settle loop should not wait on silent poll",
                    0,
                    pollCount.get(),
                )
                s.logout()
                scope.cancel()
            }
        }
    }

    @Test fun aTeleportRightAfterArrivingWaitsOutTheGracePeriod() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            val caps = Caps()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val nowMs =
                java.util.concurrent.atomic
                    .AtomicLong(10_000L)
            val graceDelayMs = CompletableDeferred<Long>()
            val releaseGrace = CompletableDeferred<Unit>()
            val s =
                ViewerSession(
                    http = caps.http(),
                    scope = scope,
                    monotonicClock = { nowMs.get() },
                    settleDelay = { ms ->
                        graceDelayMs.complete(ms)
                        releaseGrace.await()
                    },
                    endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                )
            s.connect(login(west, caps.seed("west")))
            s.teleportHome()
            val requestedGrace = withTimeout(3_000) { graceDelayMs.await() }
            assertEquals("Expected arrival grace wait right after arriving", 2_500L, requestedGrace)
            assertTrue(
                "held back so the new region can announce its neighbours first",
                west.landmarkRequests.isEmpty(),
            )
            releaseGrace.complete(Unit)
            eventually { west.landmarkRequests.firstOrNull() }
            s.logout()
            scope.cancel()
        }
    }

    @Test fun aTeleportThatIsAcceptedButNeverConnectsIsRequestedAgainOnce() = runBlocking {
        FakeSim("Away", 1000, 1001).use { away ->
            FakeSim("Home", 500, 501).use { home ->
                // the first arrival is dropped, as OpenSim does into a region with a stale presence
                home.ignoreFirstClients = 1
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s =
                    ViewerSession(
                        caps.http(),
                        scope,
                        handshakeTimeoutMs = 250,
                        eventQueueBaseBackoffMs = 20L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        eventQueueMinHeldPollMs = 0L,
                        arrivalGraceMs = 0L,
                        teleportRetryDelayMs = 50L,
                    )
                val notices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice>()
                scope.launch(start = CoroutineStart.UNDISPATCHED) { s.notices.collect { notices += it } }
                s.connect(login(away, caps.seed("away")))
                eventually { s.region.value?.takeIf { it.name == "Away" } }

                s.teleportHome()
                eventually(12_000) { away.landmarkRequests.firstOrNull() }
                caps.queue("away").add(simEvent("TeleportFinish", "Info", home, caps.seed("home")))

                // The first arrival fails; the viewer asks for the teleport again by itself.
                eventually(12_000) { away.landmarkRequests.takeIf { it.size >= 2 } }
                assertEquals("still in the old region, still connected", "Away", s.region.value?.name)
                assertEquals(ConnectionState.CONNECTED, s.state.value)
                assertTrue(
                    notices.filterIsInstance<ViewerNotice.Teleport>().any { it.text.contains("trying again") },
                )
                assertTrue("a retried teleport is not an error yet", notices.none { it is ViewerNotice.Error })
                // OpenSim reports the abandoned first attempt as failed right after the re-request: that is not the new teleport failing.
                away.inject(
                    Outgoing(
                        Msg.TeleportFailed,
                        WireWriter()
                            .uuid(away.agent)
                            .str1("Problems connecting to destination")
                            .u8(0)
                            .toByteArray(),
                        true,
                    ),
                )
                delay(100)
                assertTrue(
                    "a stale failure must not be shown as an error: $notices",
                    notices.none { it is ViewerNotice.Error },
                )
                // Once the new attempt has started, a failure IS the retry failing and must be reported.
                away.inject(Outgoing(Msg.TeleportStart, WireWriter().u32(0).toByteArray(), true))
                away.inject(
                    Outgoing(
                        Msg.TeleportFailed,
                        WireWriter()
                            .uuid(away.agent)
                            .str1("Region is full")
                            .u8(0)
                            .toByteArray(),
                        true,
                    ),
                )
                val genuine = eventually { notices.filterIsInstance<ViewerNotice.Error>().firstOrNull() }
                assertTrue(genuine.text, genuine.text.contains("Region is full"))
                notices.clear()

                caps.queue("away").add(simEvent("TeleportFinish", "Info", home, caps.seed("home")))
                eventually { s.region.value?.takeIf { it.name == "Home" } }
                assertEquals(2, away.landmarkRequests.size)
                s.logout()
                scope.cancel()
            }
        }
    }

    @Test fun aSecondFailedArrivalIsReportedNotRetriedForever() = runBlocking {
        FakeSim("Away", 1000, 1001).use { away ->
            FakeSim("Home", 500, 501).use { home ->
                home.ignoreFirstClients = 2 // both arrivals are dropped
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s =
                    ViewerSession(
                        caps.http(),
                        scope,
                        handshakeTimeoutMs = 250,
                        eventQueueBaseBackoffMs = 20L,
                        endpointPolicy = app.linkpoint.core.net.EndpointPolicy.ALLOW_LOCAL,
                        eventQueueMinHeldPollMs = 0L,
                        arrivalGraceMs = 0L,
                        teleportRetryDelayMs = 50L,
                    )
                val notices = java.util.concurrent.CopyOnWriteArrayList<ViewerNotice>()
                scope.launch(start = CoroutineStart.UNDISPATCHED) { s.notices.collect { notices += it } }
                s.connect(login(away, caps.seed("away")))
                eventually { s.region.value?.takeIf { it.name == "Away" } }
                s.teleportHome()
                eventually(12_000) { away.landmarkRequests.firstOrNull() }
                caps.queue("away").add(simEvent("TeleportFinish", "Info", home, caps.seed("home")))
                eventually(12_000) { away.landmarkRequests.takeIf { it.size >= 2 } }
                caps.queue("away").add(simEvent("TeleportFinish", "Info", home, caps.seed("home")))
                val err = eventually(12_000) { notices.filterIsInstance<ViewerNotice.Error>().firstOrNull() }
                assertTrue(err.text, err.text.startsWith("Teleport failed:"))
                delay(200)
                assertEquals("no third request", 2, away.landmarkRequests.size)
                assertEquals("Away", s.region.value?.name)
                s.logout()
                scope.cancel()
            }
        }
    }

    private fun controlFlagsOf(agentUpdateBody: ByteArray): Long = ByteBuffer.wrap(agentUpdateBody).order(ByteOrder.LITTLE_ENDIAN).getInt(109).toLong() and 0xFFFFFFFFL

    private fun alwaysRunFlags(sim: FakeSim): List<Boolean> = sim.packets
        .filter { it.first == Msg.SetAlwaysRun }
        .map { (_, body) ->
            val r = WireReader(body)
            r.uuid() // agentId
            r.uuid() // sessionId
            r.bool()
        }

    @Test fun eventQueueAndUdpCrossedRegionPreserveFlightWhileClearingAutoPilotAndPendingSit() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s = ViewerSession(
                    caps.http(),
                    scope,
                    eventQueueBaseBackoffMs = 20L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    eventQueueMinHeldPollMs = 0L,
                )
                try {
                    s.connect(login(west, caps.seed("west")))
                    eventually { s.region.value?.takeIf { it.name == "West" } }

                    // Fly with active AutoPilot and a stand-up latch before EventQueue crossing.
                    s.setAgentPositionForTest(Vec3(250f, 128f, 60f))
                    assertTrue(s.standUp())
                    s.setFlying(true)
                    assertTrue(s.startAutoPilotTo(x = 255f, y = 128f, z = 65f, label = "Border"))
                    assertTrue(s.isFlying.value)
                    assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)

                    caps.queue("west").add(simEvent("CrossedRegion", "RegionData", east, caps.seed("east")))
                    eventually { s.region.value?.takeIf { it.name == "East" } }

                    assertTrue("EventQueue CrossedRegion must preserve isFlying", s.isFlying.value)
                    assertTrue("EventQueue CrossedRegion must preserve locomotion.isFlying", s.locomotion.value.isFlying)
                    assertEquals("CrossedRegion must cancel active AutoPilot", AutoPilotState.Idle, s.autoPilot.value)
                    val eastFlags = eventually {
                        east.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { f ->
                            (f and AgentControl.FLY) != 0L && (f and AgentControl.STAND_UP) == 0L
                        }
                    }
                    assertEquals(AgentControl.FLY, eastFlags)

                    // Cross back via UDP Incoming.CrossedRegion with a pending sit request and confirm flight stays active.
                    assertTrue(s.sitOn(UUID.randomUUID()))
                    val westHandle = (1000L * 256 shl 32) or (1001L * 256)
                    val udpCross = WireWriter()
                        .uuid(west.agent)
                        .uuid(UUID.randomUUID())
                        .u8(127).u8(0).u8(0).u8(1)
                        .u8((west.socket.localPort ushr 8) and 0xFF)
                        .u8(west.socket.localPort and 0xFF)
                        .u64(westHandle)
                        .str2(caps.seed("west"))
                        .vec3(250f, 128f, 60f)
                        .vec3(1f, 0f, 0f)
                    west.agentUpdates.clear()
                    east.inject(Outgoing(Msg.CrossedRegion, udpCross.toByteArray(), reliable = true))
                    eventually { s.region.value?.takeIf { it.name == "West" } }

                    assertTrue("UDP CrossedRegion must preserve isFlying", s.isFlying.value)
                    assertTrue("UDP CrossedRegion must preserve locomotion.isFlying", s.locomotion.value.isFlying)
                    val westFlags = eventually {
                        west.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { (it and AgentControl.FLY) != 0L }
                    }
                    assertTrue((westFlags and AgentControl.FLY) != 0L)
                } finally {
                    s.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test fun remoteTeleportClearsAutoPilotFlightSitStateCameraAndLatches() = runBlocking {
        FakeSim("Origin", 1000, 1001).use { origin ->
            FakeSim("Destination", 2000, 2001).use { dest ->
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s = ViewerSession(
                    caps.http(),
                    scope,
                    eventQueueBaseBackoffMs = 20L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    eventQueueMinHeldPollMs = 0L,
                )
                try {
                    s.connect(login(origin, caps.seed("origin")))
                    eventually { s.region.value?.takeIf { it.name == "Origin" } }
                    s.setAgentPositionForTest(Vec3(128f, 128f, 30f))

                    // Phase 1: Seated with custom sitCamera -> remote teleport clears seated state and sitCamera.
                    val seatId = UUID.randomUUID()
                    assertTrue(s.sitOn(seatId))
                    val sitResp = WireWriter()
                        .uuid(seatId)
                        .bool(false)
                        .vec3(0f, 0f, 0.5f)
                        .quat(0f, 0f, 0f)
                        .vec3(0f, -2f, 1f)
                        .vec3(0f, 0f, 0.5f)
                        .bool(false)
                    origin.inject(Outgoing(Msg.AvatarSitResponse, sitResp.toByteArray(), reliable = true))
                    eventually { s.sitCamera.value }
                    s.scene.putForTest(
                        SimObject(
                            localId = 42L,
                            fullId = origin.agent,
                            parentId = 99L,
                            pcode = PCode.AVATAR,
                            position = Vec3(128f, 128f, 30f),
                            scale = Vec3(0.5f, 0.5f, 1.8f),
                            rotation = Quat.IDENTITY,
                        ),
                    )
                    eventually { if (s.isSeated.value) true else null }

                    caps.queue("origin").add(simEvent("TeleportFinish", "Info", dest, caps.seed("dest")))
                    eventually { s.region.value?.takeIf { it.name == "Destination" } }

                    assertFalse(s.isSeated.value)
                    assertFalse(s.isGroundSitting.value)
                    assertFalse(s.locomotion.value.isSeated)
                    assertFalse(s.locomotion.value.isGroundSitting)
                    assertNull(s.sitCamera.value)

                    // Phase 2: Airborne AutoPilot + stand-up latch -> remote teleport clears AutoPilot, flight, and latches.
                    s.setAgentPositionForTest(Vec3(128f, 128f, 30f))
                    assertTrue(s.standUp())
                    s.setFlying(true)
                    assertTrue(s.startAutoPilotTo(x = 180f, y = 180f, z = 80f, label = "Sky Goal"))
                    assertTrue(s.autoPilot.value is AutoPilotState.WalkingTo)
                    assertTrue(s.isFlying.value)

                    origin.agentUpdates.clear()
                    caps.queue("dest").add(simEvent("TeleportFinish", "Info", origin, caps.seed("origin")))
                    eventually { s.region.value?.takeIf { it.name == "Origin" } }

                    assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                    assertFalse(s.isFlying.value)
                    assertFalse(s.locomotion.value.isFlying)

                    val originFlags = eventually {
                        origin.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { f ->
                            (f and AgentControl.FLY) == 0L &&
                                (f and AgentControl.AT_POS) == 0L &&
                                (f and AgentControl.STAND_UP) == 0L &&
                                (f and AgentControl.SIT_ON_GROUND) == 0L
                        }
                    }
                    assertEquals(0L, originFlags)
                } finally {
                    s.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test fun teleportFinishClearsManualMovementTransientSprintAndPrimaryFireWhilePreservingAlwaysRun() = runBlocking {
        FakeSim("Origin", 1000, 1001).use { origin ->
            FakeSim("Destination", 2000, 2001).use { dest ->
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s = ViewerSession(
                    caps.http(),
                    scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                try {
                    s.connect(login(origin, caps.seed("origin")))
                    eventually { s.region.value?.takeIf { it.name == "Origin" } }

                    // Phase 1: Manual flying movement with transient sprint and primary fire (AutoPilot stays Idle).
                    s.setFlying(true)
                    s.setMovement(
                        forward = 1,
                        strafe = -1,
                        up = 1,
                        turn = 1,
                        fly = true,
                        fast = true,
                        mouselook = false,
                        primaryFire = true,
                    )
                    assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                    assertFalse(s.alwaysRun.value)
                    assertTrue(s.locomotion.value.isRunning)
                    eventually { alwaysRunFlags(origin).takeIf { it == listOf(true) } }
                    eventually {
                        origin.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { f ->
                            (f and AgentControl.AT_POS) != 0L &&
                                (f and AgentControl.FLY) != 0L &&
                                (f and AgentControl.LBUTTON_DOWN) != 0L
                        }
                    }

                    dest.agentUpdates.clear()
                    dest.packets.clear()
                    caps.queue("origin").add(simEvent("TeleportFinish", "Info", dest, caps.seed("dest")))
                    eventually { s.region.value?.takeIf { it.name == "Destination" } }

                    assertFalse(s.isFlying.value)
                    assertFalse(s.locomotion.value.isFlying)
                    assertEquals(0, s.locomotion.value.forward)
                    assertEquals(0, s.locomotion.value.strafe)
                    assertEquals(0, s.locomotion.value.up)
                    assertEquals(0, s.locomotion.value.turn)
                    assertFalse(s.locomotion.value.isRunning)
                    assertFalse(s.alwaysRun.value)

                    val destFlags = eventually {
                        dest.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { it == 0L }
                    }
                    assertEquals(0L, destFlags)
                    eventually { alwaysRunFlags(dest).takeIf { it == listOf(false) } }

                    // A new transient sprint in the destination region must still emit SetAlwaysRun(true).
                    s.setMovement(forward = 1, strafe = 0, fast = true)
                    eventually { alwaysRunFlags(dest).takeIf { it == listOf(false, true) } }

                    // Phase 2: Persistent alwaysRun stays enabled across TeleportFinish without emitting SetAlwaysRun(false).
                    s.setAlwaysRun(true)
                    s.setMovement(forward = 1, strafe = 0, fast = true)
                    origin.agentUpdates.clear()
                    origin.packets.clear()
                    caps.queue("dest").add(simEvent("TeleportFinish", "Info", origin, caps.seed("origin")))
                    eventually { s.region.value?.takeIf { it.name == "Origin" } }

                    assertEquals(0, s.locomotion.value.forward)
                    assertFalse(s.locomotion.value.isRunning)
                    assertTrue("TeleportFinish must preserve persistent alwaysRun", s.alwaysRun.value)
                    val returnFlags = eventually {
                        origin.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { it == 0L }
                    }
                    assertEquals(0L, returnFlags)
                    delay(80)
                    assertEquals(emptyList<Boolean>(), alwaysRunFlags(origin))
                } finally {
                    s.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test fun crossedRegionWhileFlyingClearsManualMovementAndTransientSprintWhilePreservingFlight() = runBlocking {
        FakeSim("West", 1000, 1001).use { west ->
            FakeSim("East", 1001, 1001).use { east ->
                val caps = Caps()
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
                val s = ViewerSession(
                    caps.http(),
                    scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                try {
                    s.connect(login(west, caps.seed("west")))
                    eventually { s.region.value?.takeIf { it.name == "West" } }

                    s.setFlying(true)
                    s.setMovement(
                        forward = 1,
                        strafe = 1,
                        up = 1,
                        turn = -1,
                        fly = true,
                        fast = true,
                        primaryFire = true,
                    )
                    assertEquals(AutoPilotState.Idle, s.autoPilot.value)
                    eventually { alwaysRunFlags(west).takeIf { it == listOf(true) } }
                    eventually {
                        west.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { f ->
                            (f and AgentControl.FLY) != 0L &&
                                (f and AgentControl.AT_POS) != 0L &&
                                (f and AgentControl.LBUTTON_DOWN) != 0L
                        }
                    }

                    east.agentUpdates.clear()
                    east.packets.clear()
                    caps.queue("west").add(simEvent("CrossedRegion", "RegionData", east, caps.seed("east")))
                    eventually { s.region.value?.takeIf { it.name == "East" } }

                    assertTrue("CrossedRegion must preserve isFlying", s.isFlying.value)
                    assertTrue("CrossedRegion must preserve locomotion.isFlying", s.locomotion.value.isFlying)
                    assertEquals(0, s.locomotion.value.forward)
                    assertEquals(0, s.locomotion.value.strafe)
                    assertEquals(0, s.locomotion.value.up)
                    assertEquals(0, s.locomotion.value.turn)
                    assertFalse(s.locomotion.value.isRunning)
                    assertFalse(s.alwaysRun.value)

                    val eastFlags = eventually {
                        east.agentUpdates.lastOrNull()?.let(::controlFlagsOf)?.takeIf { it == AgentControl.FLY }
                    }
                    assertEquals(AgentControl.FLY, eastFlags)
                    val eastAlwaysRun = eventually { alwaysRunFlags(east).takeIf { it == listOf(false) } }
                    assertEquals(listOf(false), eastAlwaysRun)
                } finally {
                    s.logout()
                    scope.cancel()
                }
            }
        }
    }
}
