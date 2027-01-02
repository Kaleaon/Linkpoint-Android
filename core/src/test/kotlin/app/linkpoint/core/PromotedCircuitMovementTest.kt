package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Regression tests for promoted neighbor child circuits during teleport / crossing handoffs.
 */
class PromotedCircuitMovementTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val loopback = byteArrayOf(127, 0, 0, 1)

    private class Caps {
        private val queues = ScriptedEventQueues()

        fun queue(sim: String): ScriptedEventQueue = queues.queue(sim)

        fun seed(sim: String) = "https://caps.test/$sim/seed"

        fun eq(sim: String) = "https://caps.test/$sim/eq"

        fun http() = FakeHttp { url, _ ->
            val sim = url.removePrefix("https://caps.test/").substringBefore('/')
            when {
                url.endsWith("/seed") -> {
                    HttpResponse(200, Llsd.toXml(mapOf("EventQueueGet" to eq(sim))).toByteArray())
                }

                url.endsWith("/eq") -> {
                    queue(sim).pollResponse()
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

    private fun enableSimulator(sim: FakeSim) = mapOf(
        "message" to "EnableSimulator",
        "body" to
            mapOf(
                "SimulatorInfo" to
                    listOf(
                        mapOf(
                            "IP" to loopback,
                            "Port" to sim.socket.localPort,
                            "Handle" to ((sim.gridX.toLong() * 256 shl 32) or (sim.gridY.toLong() * 256)),
                        ),
                    ),
            ),
    )

    private fun teleportFinish(
        sim: FakeSim,
        seed: String,
    ) = mapOf(
        "message" to "TeleportFinish",
        "body" to
            mapOf(
                "Info" to
                    listOf(
                        mapOf(
                            "SimIP" to loopback,
                            "SimPort" to sim.socket.localPort,
                            "SeedCapability" to seed,
                        ),
                    ),
            ),
    )

    @Test
    fun promotedNeighbourReceivingRegionHandshakeBeforeMovementCompleteSendsCompleteAgentMovementOnce() = runBlocking {
        FakeSim("Test Isle", 1000, 1000).use { regionA ->
            FakeSim("Neighbour Isle", 1001, 1000, agent = regionA.agent).use { regionB ->
                regionB.greetsOnUseCircuitCode = true
                regionB.sendRegionHandshakeBeforeMovementComplete = true
                val caps = Caps()
                val scope = CoroutineScope(coroutineContext + SupervisorJob())
                val s = createTestViewerSession(
                    caps.http(),
                    scope,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                try {
                    s.connect(login(regionA, caps.seed("a")))
                    val _ = s.region.awaitStateValue(what = "Test Isle") { it?.takeIf { r -> r.name == "Test Isle" } }

                    // Establish Neighbour Isle as an adjacent child circuit before teleporting there.
                    caps.queue("a").add(enableSimulator(regionB))
                    regionB.awaitCondition(timeoutMs = 3_000, what = "Neighbour Isle child circuit ready") {
                        it.circuitCodeCount == 1 && s.hasChildCircuit("127.0.0.1", regionB.socket.localPort)
                    }

                    // Teleport to Neighbour Isle: promotes the child circuit and receives RegionHandshake
                    // before AgentMovementComplete (OpenSim's packet order). Must not send a duplicate
                    // CompleteAgentMovement that would block OpenSim's Incoming Packets thread for 10s.
                    caps.queue("a").add(teleportFinish(regionB, caps.seed("b")))
                    val _ = s.region.awaitStateValue(timeoutMs = 5_000, what = "Neighbour Isle after teleport") {
                        it?.takeIf { r -> r.name == "Neighbour Isle" }
                    }
                    val _ = s.capabilities.awaitStateValue(timeoutMs = 5_000, what = "Neighbour Isle EventQueueGet") {
                        it["EventQueueGet"]?.takeIf { url -> url == caps.eq("b") }
                    }
                    assertEquals("Promoted neighbour must not receive duplicate UseCircuitCode", 1, regionB.circuitCodeCount)
                    assertEquals(
                        "Promoted neighbour must receive CompleteAgentMovement exactly once when RegionHandshake precedes AgentMovementComplete",
                        1,
                        regionB.received.count { it == Msg.CompleteAgentMovement },
                    )
                    assertTrue("Viewer must reply to RegionHandshake", Msg.RegionHandshakeReply in regionB.received)
                    assertEquals(ConnectionState.CONNECTED, s.state.value)

                    // Chat must be delivered immediately on the promoted simulator.
                    s.sendChat("post-teleport hello")
                    val _ = regionB.awaitChat { it == "post-teleport hello" }
                } finally {
                    s.logout()
                    scope.cancel()
                }
            }
        }
    }
}
