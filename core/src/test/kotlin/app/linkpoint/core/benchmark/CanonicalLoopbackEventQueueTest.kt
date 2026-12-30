package app.linkpoint.core.benchmark

import app.linkpoint.core.FakeHttp
import app.linkpoint.core.FakeSim
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.awaitState
import app.linkpoint.core.awaitStateValue
import app.linkpoint.core.followOwnAvatar
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class CanonicalLoopbackEventQueueTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val loopbackIp = byteArrayOf(127, 0, 0, 1)

    @Test
    fun queueDeliversEncodedEnableSimulatorAndCrossedRegionEventsInOrder() {
        val queue = CanonicalLoopbackEventQueue()
        val handle = (1001L * 256L shl 32) or (1000L * 256L)
        val enableEvent = CanonicalLoopbackEventQueue.enableSimulatorEvent(
            ipBytes = loopbackIp,
            port = 19001,
            regionHandle = handle,
            circuitCode = 99,
        )
        val crossedEvent = CanonicalLoopbackEventQueue.crossedRegionEvent(
            ipBytes = loopbackIp,
            port = 19001,
            seedCapability = "http://127.0.0.1:8080/seed?region=1",
        )
        queue.enqueue(0, enableEvent)
        queue.enqueue(0, crossedEvent)

        val drained = queue.pollEvents(regionIndex = 0, waitTimeoutMs = 100L)
        assertEquals(2, drained.size)
        val xmlBytes = CanonicalLoopbackEventQueue.encodeEventQueueResponse(pollId = 1, events = drained)
        val parsed = Llsd.parseXml(xmlBytes) as? Map<*, *>
        assertNotNull(parsed)
        val events = parsed!!["events"] as? List<*>
        assertEquals(2, events?.size)
        val first = events!![0] as Map<*, *>
        val second = events[1] as Map<*, *>
        assertEquals("EnableSimulator", first["message"])
        assertEquals("CrossedRegion", second["message"])
        val simInfo = ((first["body"] as Map<*, *>)["SimulatorInfo"] as List<*>)[0] as Map<*, *>
        assertArrayEquals(
            CanonicalLoopbackEventQueue.encodeRegionHandleBigEndian(handle),
            simInfo["Handle"] as ByteArray,
        )
        assertEquals(19001, simInfo["Port"])
        queue.close()
    }

    @Test
    fun enableSimulatorPrewarmsChildAndCrossedRegionPromotesWithoutSecondUseCircuitCode(): Unit = runBlocking {
        FakeSim("Region A", 1000, 1000).use { simA ->
            FakeSim("Region B", 1001, 1000).use { simB ->
                val queue = CanonicalLoopbackEventQueue()
                val baseUrl = "http://127.0.0.1:18080"
                val http = FakeHttp { url, _ ->
                    val regionIndex = url.substringAfter("region=", "0").toIntOrNull() ?: 0
                    when {
                        url.contains("/seed") -> {
                            val caps = mapOf(
                                "EventQueueGet" to "$baseUrl/eq?region=$regionIndex",
                                "GetTexture" to "$baseUrl/tex?region=$regionIndex",
                                "GetMesh2" to "$baseUrl/mesh?region=$regionIndex",
                            )
                            HttpResponse(200, Llsd.toXml(caps).toByteArray(Charsets.UTF_8))
                        }

                        url.contains("/eq") -> {
                            val events = queue.pollEvents(regionIndex = regionIndex, waitTimeoutMs = 150L)
                            val body = CanonicalLoopbackEventQueue.encodeEventQueueResponse(
                                pollId = regionIndex + 1,
                                events = events,
                            )
                            HttpResponse(200, body)
                        }

                        else -> {
                            HttpResponse(404, ByteArray(0))
                        }
                    }
                }

                val scope = liveIoTestScope()
                val session = ViewerSession(
                    http = http,
                    scope = scope,
                    eventQueueBaseBackoffMs = 20L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    eventQueueMinHeldPollMs = 0L,
                    arrivalGraceMs = 0L,
                )
                try {
                    val login = LoginResult(
                        agentId = simA.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = 99,
                        simIp = "127.0.0.1",
                        simPort = simA.socket.localPort,
                        seedCapability = "$baseUrl/seed?region=0",
                        firstName = "Crossing",
                        lastName = "Resident",
                        regionX = simA.gridX * 256,
                        regionY = simA.gridY * 256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    )
                    session.connect(login)
                    val _ = session.region.awaitStateValue(what = "Region A") { it?.takeIf { r -> r.name == "Region A" } }

                    // Enable flight and establish a seated linkset before border crossing.
                    session.setFlying(true)
                    assertTrue("Expected flight enabled before crossing", session.isFlying.value)

                    // 1. Deliver EnableSimulator on Region A's EventQueue to pre-warm Region B's child circuit.
                    val handleB = (simB.gridX.toLong() * 256L shl 32) or (simB.gridY.toLong() * 256L)
                    queue.enqueue(
                        regionIndex = 0,
                        event = CanonicalLoopbackEventQueue.enableSimulatorEvent(
                            ipBytes = loopbackIp,
                            port = simB.socket.localPort,
                            regionHandle = handleB,
                            circuitCode = 99,
                        ),
                    )

                    val prewarmDeadline = System.currentTimeMillis() + 5_000L
                    while (System.currentTimeMillis() < prewarmDeadline &&
                        simB.received.none { it == Msg.UseCircuitCode }
                    ) {
                        kotlinx.coroutines.delay(25L)
                    }
                    assertEquals(
                        "Expected EnableSimulator to pre-warm child circuit on Region B with exactly 1 UseCircuitCode",
                        1,
                        simB.received.count { it == Msg.UseCircuitCode },
                    )

                    // 2. Deliver CrossedRegion on Region A's EventQueue; child circuit must be promoted.
                    queue.enqueue(
                        regionIndex = 0,
                        event = CanonicalLoopbackEventQueue.crossedRegionEvent(
                            ipBytes = loopbackIp,
                            port = simB.socket.localPort,
                            seedCapability = "$baseUrl/seed?region=1",
                            position = Vec3(4f, 128f, 26f),
                        ),
                    )
                    val _ = session.region.awaitStateValue(what = "Region B") { it?.takeIf { r -> r.name == "Region B" } }
                    val caps = session.capabilities.awaitStateValue(what = "Region B capabilities") {
                        it.takeIf { map -> map["GetTexture"]?.contains("region=1") == true }
                    }
                    assertTrue(
                        "Expected capabilities to turn over to region=1",
                        caps["GetTexture"]?.contains("region=1") == true,
                    )

                    // Verify child-circuit promotion: no second UseCircuitCode on Region B, CompleteAgentMovement sent.
                    assertEquals(
                        "Promoted child circuit must not re-send UseCircuitCode",
                        1,
                        simB.received.count { it == Msg.UseCircuitCode },
                    )
                    assertTrue(
                        "Expected CompleteAgentMovement on promoted Region B circuit",
                        simB.received.any { it == Msg.CompleteAgentMovement },
                    )
                    assertTrue(
                        "Expected flight preserved across border crossing (clearFlight=false)",
                        session.isFlying.value,
                    )
                    assertEquals(
                        "Region crossing must keep session connected",
                        ConnectionState.CONNECTED,
                        session.state.value,
                    )

                    // 3. Seat avatar on a linkset in Region B and cross back to Region A; seated state must be retained.
                    val seatLocalId = 7001L
                    session.scene.putForTest(
                        SimObject(
                            localId = seatLocalId,
                            fullId = UUID.randomUUID(),
                            pcode = PCode.PRIM,
                            position = Vec3(6f, 128f, 26f),
                            scale = Vec3(1f, 1f, 1f),
                            rotation = Quat.IDENTITY,
                        ),
                    )
                    session.scene.putForTest(
                        SimObject(
                            localId = 7002L,
                            fullId = simA.agent,
                            parentId = seatLocalId,
                            pcode = PCode.AVATAR,
                            position = Vec3(6f, 128f, 26.5f),
                            scale = Vec3(0.5f, 0.5f, 1.8f),
                            rotation = Quat.IDENTITY,
                        ),
                    )
                    session.followOwnAvatar()
                    val _ = session.isSeated.awaitState(what = "isSeated before return crossing") { it }
                    assertTrue("Expected locomotion seated before return crossing", session.locomotion.value.isSeated)

                    queue.enqueue(
                        regionIndex = 1,
                        event = CanonicalLoopbackEventQueue.crossedRegionEvent(
                            ipBytes = loopbackIp,
                            port = simA.socket.localPort,
                            seedCapability = "$baseUrl/seed?region=0",
                            position = Vec3(250f, 128f, 26f),
                        ),
                    )
                    val _ = session.region.awaitStateValue(what = "Region A return") {
                        it?.takeIf { r -> r.name == "Region A" }
                    }
                    assertTrue(
                        "Expected seated linkset state retained across border crossing (isRegionCrossing=true)",
                        session.isSeated.value,
                    )
                } finally {
                    queue.close()
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }
}
