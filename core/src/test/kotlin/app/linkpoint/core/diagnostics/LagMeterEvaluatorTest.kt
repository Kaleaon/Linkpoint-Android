package app.linkpoint.core.diagnostics

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.SimStatsFreshness
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class LagMeterEvaluatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun healthyLiveTelemetry(nowMs: Long = 10_000L): SimTelemetry = SimTelemetry(
        simFps = 45.0f,
        timeDilation = 1.0f,
        physicsFps = 45.0f,
        pingRttMs = 68L,
        packetLossRatio = 0.002f,
        activeAgents = 10,
        activeScripts = 200,
        updatedAtMs = nowMs - 500L,
        frameTimeMs = 22.0f,
        netTimeMs = 1.2f,
        physicsTimeMs = 1.5f,
        scriptsTimeMs = 2.5f,
        agentTimeMs = 1.1f,
        imageTimeMs = 0.7f,
    )

    @Test
    fun `all healthy live metrics classify as NORMAL with no lag cause`() {
        val nowMs = 10_000L
        val assessment = LagMeterEvaluator.evaluate(
            clientFps = 58,
            simTelemetry = healthyLiveTelemetry(nowMs),
            nowMs = nowMs,
            regionName = "Bay City - Rollers",
        )
        assertEquals(SimStatsFreshness.LIVE, assessment.freshness)
        assertEquals(LagSeverity.NORMAL, assessment.client.severity)
        assertEquals(LagSeverity.NORMAL, assessment.network.severity)
        assertEquals(LagSeverity.NORMAL, assessment.server.severity)
        assertEquals(LagSeverity.NORMAL, assessment.overallSeverity)
        assertNull(assessment.primaryCause)
    }

    @Test
    fun `client lag classifies WARNING and CRITICAL with asset, VRAM, and FPS causes`() {
        val nowMs = 10_000L
        val loadingAssets = LagMeterEvaluator.evaluate(
            clientFps = 15,
            simTelemetry = healthyLiveTelemetry(nowMs),
            nowMs = nowMs,
            texturesPending = 24,
        )
        assertEquals(LagSeverity.WARNING, loadingAssets.client.severity)
        assertEquals(LagCause.CLIENT_LOADING_ASSETS, loadingAssets.client.cause)
        assertEquals(LagSeverity.WARNING, loadingAssets.overallSeverity)

        val highVram = LagMeterEvaluator.evaluate(
            clientFps = 8,
            simTelemetry = healthyLiveTelemetry(nowMs),
            nowMs = nowMs,
            vramUsedMb = 480,
            vramBudgetMb = 512,
        )
        assertEquals(LagSeverity.CRITICAL, highVram.client.severity)
        assertEquals(LagCause.CLIENT_HIGH_VRAM, highVram.client.cause)
        assertEquals(LagSeverity.CRITICAL, highVram.overallSeverity)

        val genericLowFps = LagMeterEvaluator.determineClient(clientFps = 14)
        assertEquals(LagSeverity.WARNING, genericLowFps.severity)
        assertEquals(LagCause.CLIENT_LOW_FPS, genericLowFps.cause)

        val unmeasured = LagMeterEvaluator.determineClient(clientFps = 0)
        assertEquals(LagSeverity.UNKNOWN, unmeasured.severity)
        assertEquals(LagCause.CLIENT_UNMEASURED, unmeasured.cause)
    }

    @Test
    fun `network lag classifies high ping and packet loss across WARNING and CRITICAL`() {
        val nowMs = 10_000L
        val highPing = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = healthyLiveTelemetry(nowMs).copy(pingRttMs = 380L),
            nowMs = nowMs,
        )
        assertEquals(LagSeverity.WARNING, highPing.network.severity)
        assertEquals(LagCause.NETWORK_HIGH_PING, highPing.network.cause)

        val criticalPing = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = healthyLiveTelemetry(nowMs).copy(pingRttMs = 720L),
            nowMs = nowMs,
        )
        assertEquals(LagSeverity.CRITICAL, criticalPing.network.severity)
        assertEquals(LagCause.NETWORK_HIGH_PING, criticalPing.network.cause)

        val warningLoss = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = healthyLiveTelemetry(nowMs).copy(packetLossRatio = 0.035f),
            nowMs = nowMs,
        )
        assertEquals(LagSeverity.WARNING, warningLoss.network.severity)
        assertEquals(LagCause.NETWORK_PACKET_LOSS, warningLoss.network.cause)

        val criticalLoss = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = healthyLiveTelemetry(nowMs).copy(packetLossRatio = 0.06f),
            nowMs = nowMs,
        )
        assertEquals(LagSeverity.CRITICAL, criticalLoss.network.severity)
        assertEquals(LagCause.NETWORK_PACKET_LOSS, criticalLoss.network.cause)
    }

    @Test
    fun `server lag attributes dominant per-subsystem server time`() {
        val nowMs = 10_000L
        val scriptLag = LagMeterEvaluator.evaluate(
            clientFps = 58,
            simTelemetry = healthyLiveTelemetry(nowMs).copy(
                simFps = 34.2f,
                timeDilation = 0.84f,
                scriptsTimeMs = 16.4f,
                physicsTimeMs = 2.1f,
                agentTimeMs = 1.8f,
                netTimeMs = 1.4f,
                imageTimeMs = 0.9f,
            ),
            nowMs = nowMs,
            regionName = "Bay City - Rollers",
        )
        assertEquals(LagSeverity.NORMAL, scriptLag.client.severity)
        assertEquals(LagSeverity.NORMAL, scriptLag.network.severity)
        assertEquals(LagSeverity.WARNING, scriptLag.server.severity)
        assertEquals(LagCause.SERVER_SCRIPTS, scriptLag.server.cause)
        assertEquals(ServerSubsystem.SCRIPTS, scriptLag.server.dominantSubsystem)
        assertTrue(scriptLag.server.message.contains("Bay City - Rollers"))
        assertEquals(LagSeverity.WARNING, scriptLag.overallSeverity)

        val physicsLag = LagMeterEvaluator.determineServer(
            simTelemetry = healthyLiveTelemetry(nowMs).copy(
                simFps = 18.0f,
                timeDilation = 0.60f,
                physicsTimeMs = 19.2f,
                scriptsTimeMs = 3.0f,
            ),
            freshness = SimStatsFreshness.LIVE,
        )
        assertEquals(LagSeverity.CRITICAL, physicsLag.severity)
        assertEquals(LagCause.SERVER_PHYSICS, physicsLag.cause)
        assertEquals(ServerSubsystem.PHYSICS, physicsLag.dominantSubsystem)

        val agentLag = LagMeterEvaluator.determineServer(
            simTelemetry = healthyLiveTelemetry(nowMs).copy(simFps = 28.0f, agentTimeMs = 12.0f),
            freshness = SimStatsFreshness.LIVE,
        )
        assertEquals(LagCause.SERVER_AGENTS, agentLag.cause)
        assertEquals(ServerSubsystem.AGENT, agentLag.dominantSubsystem)

        val netLag = LagMeterEvaluator.determineServer(
            simTelemetry = healthyLiveTelemetry(nowMs).copy(simFps = 28.0f, netTimeMs = 11.0f),
            freshness = SimStatsFreshness.LIVE,
        )
        assertEquals(LagCause.SERVER_NET, netLag.cause)
        assertEquals(ServerSubsystem.NET, netLag.dominantSubsystem)

        val imageLag = LagMeterEvaluator.determineServer(
            simTelemetry = healthyLiveTelemetry(nowMs).copy(simFps = 28.0f, imageTimeMs = 9.5f),
            freshness = SimStatsFreshness.LIVE,
        )
        assertEquals(LagCause.SERVER_IMAGES, imageLag.cause)
        assertEquals(ServerSubsystem.IMAGE, imageLag.dominantSubsystem)
    }

    @Test
    fun `stale or missing telemetry never classifies Network, Server, or overall as NORMAL`() {
        val nowMs = 20_000L
        val staleTelemetry = healthyLiveTelemetry(nowMs = 10_000L) // updatedAtMs = 9_500L -> > 2.5s old
        val staleAssessment = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = staleTelemetry,
            nowMs = nowMs,
        )
        assertEquals(SimStatsFreshness.STALE, staleAssessment.freshness)
        assertEquals(LagSeverity.NORMAL, staleAssessment.client.severity)
        assertEquals(LagSeverity.UNKNOWN, staleAssessment.network.severity)
        assertEquals(LagCause.TELEMETRY_STALE, staleAssessment.network.cause)
        assertEquals(LagSeverity.UNKNOWN, staleAssessment.server.severity)
        assertEquals(LagCause.TELEMETRY_STALE, staleAssessment.server.cause)
        assertEquals(LagSeverity.UNKNOWN, staleAssessment.overallSeverity)

        val noSampleAssessment = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = SimTelemetry(),
            nowMs = nowMs,
        )
        assertEquals(SimStatsFreshness.NO_SAMPLE, noSampleAssessment.freshness)
        assertEquals(LagSeverity.UNKNOWN, noSampleAssessment.network.severity)
        assertEquals(LagCause.TELEMETRY_NO_SAMPLE, noSampleAssessment.network.cause)
        assertEquals(LagSeverity.UNKNOWN, noSampleAssessment.server.severity)
        assertEquals(LagCause.TELEMETRY_NO_SAMPLE, noSampleAssessment.server.cause)
        assertEquals(LagSeverity.UNKNOWN, noSampleAssessment.overallSeverity)
        assertNull(noSampleAssessment.effectivePingRttMs)
        assertNull(noSampleAssessment.effectivePacketLossRatio)
    }

    @Test
    fun `effective network metrics reflect live simulator values, UDP circuit fallbacks, and missing samples`() {
        val nowMs = 10_000L

        // Live simulator sample with both ping and packet loss, no circuit override.
        val liveSim = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = healthyLiveTelemetry(nowMs),
            nowMs = nowMs,
        )
        assertEquals(68L, liveSim.effectivePingRttMs)
        assertEquals(0.002f, liveSim.effectivePacketLossRatio ?: -1f, 1e-5f)

        // Sim ping takes precedence over circuit ping, while circuit packet loss takes precedence over sim loss.
        val mixedPrecedence = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = healthyLiveTelemetry(nowMs).copy(
                pingRttMs = 74L,
                packetLossRatio = 0.001f,
            ),
            nowMs = nowMs,
            circuitPingRttMs = 420L,
            circuitPacketLossRatio = 0.045f,
        )
        assertEquals(74L, mixedPrecedence.effectivePingRttMs)
        assertEquals(0.045f, mixedPrecedence.effectivePacketLossRatio ?: -1f, 1e-5f)
        assertEquals(LagSeverity.WARNING, mixedPrecedence.network.severity)
        assertEquals(LagCause.NETWORK_PACKET_LOSS, mixedPrecedence.network.cause)

        // Absent or negative simulator ping falls back to UDP circuit ping and circuit packet loss.
        val circuitFallback = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = healthyLiveTelemetry(nowMs).copy(
                pingRttMs = null,
                packetLossRatio = 0f,
            ),
            nowMs = nowMs,
            circuitPingRttMs = 450L,
            circuitPacketLossRatio = 0.08f,
        )
        assertEquals(450L, circuitFallback.effectivePingRttMs)
        assertEquals(0.08f, circuitFallback.effectivePacketLossRatio ?: -1f, 1e-5f)
        assertEquals(LagSeverity.CRITICAL, circuitFallback.network.severity)
        assertEquals(LagCause.NETWORK_PACKET_LOSS, circuitFallback.network.cause)

        // Missing simulator sample with circuit metrics still surfaces circuit values while freshness remains NO_SAMPLE.
        val noSimWithCircuit = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = SimTelemetry(),
            nowMs = nowMs,
            circuitPingRttMs = 115L,
            circuitPacketLossRatio = 0.01f,
        )
        assertEquals(SimStatsFreshness.NO_SAMPLE, noSimWithCircuit.freshness)
        assertEquals(115L, noSimWithCircuit.effectivePingRttMs)
        assertEquals(0.01f, noSimWithCircuit.effectivePacketLossRatio ?: -1f, 1e-5f)

        // Missing simulator sample and absent circuit metrics resolve both to null.
        val missingAll = LagMeterEvaluator.evaluate(
            clientFps = 60,
            simTelemetry = SimTelemetry(),
            nowMs = nowMs,
            circuitPingRttMs = -1L,
            circuitPacketLossRatio = null,
        )
        assertNull(missingAll.effectivePingRttMs)
        assertNull(missingAll.effectivePacketLossRatio)
    }

    @Test
    fun `sliding window circuit packet loss spike recovers to NORMAL after 10s window clears and idle circuit falls back to sim loss`(): Unit = runBlocking {
        val peer = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 2_000
        }
        val fakeMono = AtomicLong(10_000L)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", peer.localPort),
            resendIntervalMs = 100L,
            maxResends = 2,
            ackIntervalMs = 20L,
            monotonicClock = fakeMono::get,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuit.start()
        try {
            // Before any UDP activity, hasUdpActivity is false -> provider yields null and falls back to sim loss.
            val idleSnap = circuit.telemetrySnapshot(fakeMono.get())
            assertFalse("Idle circuit must report hasUdpActivity == false", idleSnap.hasUdpActivity)
            val idleCircuitLoss = idleSnap.takeIf { it.hasUdpActivity }?.windowPacketLossRatio
            assertNull("Idle circuit must not mask live sim loss with 0f", idleCircuitLoss)

            val simWarningTelemetry = healthyLiveTelemetry(nowMs = fakeMono.get()).copy(
                packetLossRatio = 0.04f,
            )
            val idleFallbackAssessment = LagMeterEvaluator.evaluate(
                clientFps = 60,
                simTelemetry = simWarningTelemetry,
                nowMs = fakeMono.get(),
                circuitPacketLossRatio = idleCircuitLoss,
            )
            assertEquals(LagSeverity.WARNING, idleFallbackAssessment.network.severity)
            assertEquals(LagCause.NETWORK_PACKET_LOSS, idleFallbackAssessment.network.cause)
            assertEquals(0.04f, idleFallbackAssessment.effectivePacketLossRatio ?: -1f, 1e-5f)

            // Drive a reliable packet through 2 resends and terminal expiry without peer ACK.
            circuit.send(Messages.agentPause(UUID.randomUUID(), UUID.randomUUID(), 1))
            val recvBuf = ByteArray(2048)
            peer.receive(DatagramPacket(recvBuf, recvBuf.size))

            fakeMono.addAndGet(150L)
            circuit.wakeMaintenance()
            peer.receive(DatagramPacket(recvBuf, recvBuf.size))

            fakeMono.addAndGet(150L)
            circuit.wakeMaintenance()
            peer.receive(DatagramPacket(recvBuf, recvBuf.size))

            fakeMono.addAndGet(150L)
            circuit.wakeMaintenance()
            withTimeout(2_000L) {
                while (circuit.packetsLost == 0L) {
                    yield()
                }
            }

            // During the spike, sliding-window loss drives Network severity to CRITICAL.
            val spikeSnap = circuit.telemetrySnapshot(fakeMono.get())
            assertTrue("Active circuit must report hasUdpActivity == true", spikeSnap.hasUdpActivity)
            assertTrue(
                "Expected critical window loss during spike, got ${spikeSnap.windowPacketLossRatio}",
                spikeSnap.windowPacketLossRatio >= 0.05f,
            )
            val spikeAssessment = LagMeterEvaluator.evaluate(
                clientFps = 60,
                simTelemetry = healthyLiveTelemetry(nowMs = fakeMono.get()).copy(packetLossRatio = 0f),
                nowMs = fakeMono.get(),
                circuitPacketLossRatio = spikeSnap.takeIf { it.hasUdpActivity }?.windowPacketLossRatio,
            )
            assertEquals(LagSeverity.CRITICAL, spikeAssessment.network.severity)
            assertEquals(LagCause.NETWORK_PACKET_LOSS, spikeAssessment.network.cause)

            // Advance past the 10-second sliding window: lifetime loss stays high, but window loss clears.
            fakeMono.addAndGet(12_000L)
            val recoveredSnap = circuit.telemetrySnapshot(fakeMono.get())
            assertTrue("Lifetime circuit.packetLossRatio must remain high", circuit.packetLossRatio >= 0.05f)
            assertEquals(0f, recoveredSnap.windowPacketLossRatio, 1e-5f)

            val recoveredAssessment = LagMeterEvaluator.evaluate(
                clientFps = 60,
                simTelemetry = healthyLiveTelemetry(nowMs = fakeMono.get()).copy(packetLossRatio = 0f),
                nowMs = fakeMono.get(),
                circuitPacketLossRatio = recoveredSnap.takeIf { it.hasUdpActivity }?.windowPacketLossRatio,
            )
            assertEquals(LagSeverity.NORMAL, recoveredAssessment.network.severity)
            assertEquals(LagCause.NONE, recoveredAssessment.network.cause)
            assertEquals(0f, recoveredAssessment.effectivePacketLossRatio ?: -1f, 1e-5f)
        } finally {
            circuit.close()
            peer.close()
            scope.cancel()
        }
    }
}
