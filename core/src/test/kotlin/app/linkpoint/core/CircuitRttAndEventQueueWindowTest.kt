package app.linkpoint.core

import app.linkpoint.core.diagnostics.LagCause
import app.linkpoint.core.diagnostics.LagMeterEvaluator
import app.linkpoint.core.diagnostics.LagSeverity
import app.linkpoint.core.diagnostics.NetworkTelemetry
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.EventQueue
import app.linkpoint.core.net.EventQueueExit
import app.linkpoint.core.net.EventQueueTelemetryTracker
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Packet
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.WireReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Behavioral regression tests for decoupled UDP RTT probing in [Circuit] and
 * held-poll classification + bounded sliding-window latency in [EventQueue] /
 * [EventQueueTelemetryTracker].
 */
class CircuitRttAndEventQueueWindowTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun receiveMatching(peer: DatagramSocket, messageId: Int, timeoutMs: Long = 2_000L): Packet {
        val deadline = System.currentTimeMillis() + timeoutMs
        val buf = ByteArray(2048)
        while (System.currentTimeMillis() < deadline) {
            peer.soTimeout = (deadline - System.currentTimeMillis()).coerceIn(50L, 500L).toInt()
            val dp = DatagramPacket(buf, buf.size)
            val received = try {
                peer.receive(dp)
                true
            } catch (_: java.net.SocketTimeoutException) {
                false
            }
            if (!received) continue
            val pkt = PacketCodec.decode(dp.data, dp.length)
            if (pkt.messageId == messageId) return pkt
        }
        throw AssertionError("Did not receive messageId=$messageId within ${timeoutMs}ms")
    }

    private fun assertNoPacket(peer: DatagramSocket, waitMs: Long = 150L) {
        peer.soTimeout = waitMs.toInt()
        val dp = DatagramPacket(ByteArray(2048), 2048)
        try {
            peer.receive(dp)
            val pkt = PacketCodec.decode(dp.data, dp.length)
            fail("Expected no packet, but received messageId=${pkt.messageId}")
        } catch (_: java.net.SocketTimeoutException) {
            // Expected silence.
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun activeTrafficForegroundProbesRttInterleavesNonPongAndUpdatesLagMeter(): Unit = runBlocking {
        val peer = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val scheduler = TestCoroutineScheduler()
        val fakeMono = AtomicLong(1_000L)
        val sc = CoroutineScope(coroutineContext + SupervisorJob())
        val circuit = Circuit(
            scope = sc,
            remote = InetSocketAddress("127.0.0.1", peer.localPort),
            resendIntervalMs = 60_000L,
            ackIntervalMs = 200L,
            monotonicClock = fakeMono::get,
            pingIntervalMs = 5_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maintenanceDispatcher = StandardTestDispatcher(scheduler),
        )
        val dest = InetAddress.getByName("127.0.0.1")
        try {
            circuit.start()
            scheduler.runCurrent()

            // Before any CompletePingCheck, LagMeterEvaluator reports NETWORK_NO_PING.
            val liveSim = SimTelemetry(
                simFps = 45f,
                timeDilation = 1.0f,
                updatedAtMs = 11_000L,
            )
            assertNull(circuit.telemetrySnapshot(1_000L).pingRttMs)
            val prePingEval = LagMeterEvaluator.evaluate(
                clientFps = 60,
                simTelemetry = liveSim,
                nowMs = 11_000L,
                circuitPingRttMs = circuit.telemetrySnapshot(1_000L).pingRttMs,
            )
            assertEquals(LagCause.NETWORK_NO_PING, prePingEval.network.cause)

            // Steady inbound UDP traffic every 2s keeps pingSilenceAnchorAt fresh (< 10s silence).
            var seq = 1
            for (step in 1..4) {
                val t = 1_000L + step * 2_000L
                fakeMono.set(t)
                val pkt = PacketCodec.encode(seq++, 0, Msg.ChatFromSimulator, byteArrayOf(step.toByte()))
                peer.send(DatagramPacket(pkt, pkt.size, dest, circuit.localPort))
                val _ = circuit.inboundPacketCountFlow.awaitState(what = "inbound step $step") { it >= step.toLong() }
            }
            assertEquals(9_000L, circuit.lastReceivedAt)
            assertEquals(0, circuit.unansweredPingCount)

            // At +10s from start (only 2s since last inbound packet), foreground RTT probe still fires.
            fakeMono.set(11_000L)
            circuit.wakeMaintenance()
            scheduler.runCurrent()
            val ping1 = receiveMatching(peer, Msg.StartPingCheck)
            val pingId1 = WireReader(ping1.body).u8()
            assertEquals("Active-traffic RTT probe must not increment liveness unansweredPings", 0, circuit.unansweredPingCount)

            // Interleave a regular inbound non-pong packet AND a non-matching CompletePingCheck before the real reply.
            fakeMono.set(11_020L)
            val interleaved = PacketCodec.encode(seq++, 0, Msg.ChatFromSimulator, byteArrayOf(99))
            peer.send(DatagramPacket(interleaved, interleaved.size, dest, circuit.localPort))
            val _ = circuit.inboundPacketCountFlow.awaitState(what = "interleaved packet") { it >= 5L }

            fakeMono.set(11_030L)
            val wrongPongId = (pingId1 + 1) and 0xFF
            val wrongPong = PacketCodec.encode(seq++, 0, Msg.CompletePingCheck, byteArrayOf(wrongPongId.toByte()))
            peer.send(DatagramPacket(wrongPong, wrongPong.size, dest, circuit.localPort))
            val _ = circuit.inboundPacketCountFlow.awaitState(what = "non-matching pong") { it >= 6L }
            assertEquals("Non-matching CompletePingCheck must not record RTT", -1L, circuit.lastPingRttMs)

            // Now send the matching CompletePingCheck at +45ms from probe send -> RTT must match cleanly.
            fakeMono.set(11_045L)
            val pong1 = PacketCodec.encode(seq++, 0, Msg.CompletePingCheck, byteArrayOf(pingId1.toByte()))
            peer.send(DatagramPacket(pong1, pong1.size, dest, circuit.localPort))
            val _ = circuit.inboundPacketCountFlow.awaitState(what = "matching pong") { it >= 7L }

            assertEquals(45L, circuit.lastPingRttMs)
            assertEquals(11_045L, circuit.lastPongAt)
            val snapshot = circuit.telemetrySnapshot(11_045L)
            assertEquals(45L, snapshot.pingRttMs)

            // LagMeterEvaluator exits NETWORK_NO_PING and reports NORMAL once pingRttMs is populated.
            val postPingEval = LagMeterEvaluator.evaluate(
                clientFps = 60,
                simTelemetry = liveSim.copy(updatedAtMs = 11_045L),
                nowMs = 11_045L,
                circuitPingRttMs = snapshot.pingRttMs,
            )
            assertEquals(LagSeverity.NORMAL, postPingEval.network.severity)
            assertEquals(LagCause.NONE, postPingEval.network.cause)
            assertEquals(45L, postPingEval.effectivePingRttMs)
        } finally {
            circuit.close()
            peer.close()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun timedOutRttProbeClearsStateAndAllowsSubsequentProbe(): Unit = runBlocking {
        val peer = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val scheduler = TestCoroutineScheduler()
        val fakeMono = AtomicLong(1_000L)
        val sc = CoroutineScope(coroutineContext + SupervisorJob())
        val circuit = Circuit(
            scope = sc,
            remote = InetSocketAddress("127.0.0.1", peer.localPort),
            resendIntervalMs = 60_000L,
            ackIntervalMs = 200L,
            monotonicClock = fakeMono::get,
            pingIntervalMs = 5_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maintenanceDispatcher = StandardTestDispatcher(scheduler),
        )
        val dest = InetAddress.getByName("127.0.0.1")
        try {
            circuit.start()
            scheduler.runCurrent()

            // Keep traffic active so liveness does not trigger.
            fakeMono.set(9_000L)
            val keepAliveTraffic = PacketCodec.encode(1, 0, Msg.ChatFromSimulator, byteArrayOf(1))
            peer.send(DatagramPacket(keepAliveTraffic, keepAliveTraffic.size, dest, circuit.localPort))
            val _ = circuit.inboundPacketCountFlow.awaitState(what = "initial traffic") { it >= 1L }

            // At t=11_000L, RTT probe #1 is sent and intentionally dropped (no CompletePingCheck).
            fakeMono.set(11_000L)
            circuit.wakeMaintenance()
            scheduler.runCurrent()
            val ping1 = receiveMatching(peer, Msg.StartPingCheck)
            val pingId1 = WireReader(ping1.body).u8()

            // At t=16_500L (> pingTimeoutMs=5_000L), a late pong for probe #1 must not record a stale 5500ms RTT.
            fakeMono.set(16_500L)
            val latePong1 = PacketCodec.encode(2, 0, Msg.CompletePingCheck, byteArrayOf(pingId1.toByte()))
            peer.send(DatagramPacket(latePong1, latePong1.size, dest, circuit.localPort))
            val _ = circuit.inboundPacketCountFlow.awaitState(what = "late pong") { it >= 2L }
            assertEquals("Expired RTT probe must not record stale RTT", -1L, circuit.lastPingRttMs)

            // Next scheduled RTT probe fires at t=21_000L even with fresh traffic at t=20_000L.
            fakeMono.set(20_000L)
            val traffic2 = PacketCodec.encode(3, 0, Msg.ChatFromSimulator, byteArrayOf(2))
            peer.send(DatagramPacket(traffic2, traffic2.size, dest, circuit.localPort))
            val _ = circuit.inboundPacketCountFlow.awaitState(what = "traffic2") { it >= 3L }

            fakeMono.set(21_000L)
            circuit.wakeMaintenance()
            scheduler.runCurrent()
            val ping2 = receiveMatching(peer, Msg.StartPingCheck)
            val pingId2 = WireReader(ping2.body).u8()
            assertNotEquals(pingId1, pingId2)

            fakeMono.set(21_032L)
            val pong2 = PacketCodec.encode(4, 0, Msg.CompletePingCheck, byteArrayOf(pingId2.toByte()))
            peer.send(DatagramPacket(pong2, pong2.size, dest, circuit.localPort))
            val _ = circuit.inboundPacketCountFlow.awaitState(what = "pong2") { it >= 4L }
            assertEquals(32L, circuit.lastPingRttMs)
        } finally {
            circuit.close()
            peer.close()
            sc.cancel()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun backgroundPauseSuspendsActiveTrafficRttProbingAndForegroundResumeRestoresIt(): Unit = runBlocking {
        val peer = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val scheduler = TestCoroutineScheduler()
        val fakeMono = AtomicLong(1_000L)
        val sc = CoroutineScope(coroutineContext + SupervisorJob())
        val circuit = Circuit(
            scope = sc,
            remote = InetSocketAddress("127.0.0.1", peer.localPort),
            resendIntervalMs = 60_000L,
            ackIntervalMs = 200L,
            monotonicClock = fakeMono::get,
            pingIntervalMs = 5_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            maintenanceDispatcher = StandardTestDispatcher(scheduler),
        )
        val dest = InetAddress.getByName("127.0.0.1")
        try {
            circuit.start()
            scheduler.runCurrent()

            // Enter background pause.
            circuit.setPingSilenceMs(BackgroundPowerProfile.BACKGROUND_CIRCUIT_PING_SILENCE_MS)

            // Steady inbound traffic at +5s, +10s, +15s: Circuit must NOT emit active-traffic RTT probes while paused.
            var seq = 1
            for (step in 1..3) {
                val t = 1_000L + step * 5_000L
                fakeMono.set(t)
                val pkt = PacketCodec.encode(seq++, 0, Msg.ChatFromSimulator, byteArrayOf(step.toByte()))
                peer.send(DatagramPacket(pkt, pkt.size, dest, circuit.localPort))
                val _ = circuit.inboundPacketCountFlow.awaitState(what = "paused traffic $step") { it >= step.toLong() }
                circuit.wakeMaintenance()
                scheduler.runCurrent()
                assertNoPacket(peer, 120L)
            }
            assertEquals(
                circuit.lastReceivedAt + BackgroundPowerProfile.BACKGROUND_CIRCUIT_PING_SILENCE_MS,
                circuit.nextMaintenanceDeadlineAt(),
            )

            // Return to foreground while traffic is still recent (1s ago): active-traffic RTT probing resumes immediately.
            fakeMono.set(17_000L)
            val wakesBefore = circuit.maintenanceWakeCount
            circuit.setPingSilenceMs(null)
            scheduler.runCurrent()
            val probe = receiveMatching(peer, Msg.StartPingCheck)
            val probeId = WireReader(probe.body).u8()
            assertTrue(circuit.maintenanceWakeCount > wakesBefore)
            assertFalse(circuit.isTimedOut)

            fakeMono.set(17_028L)
            val pong = PacketCodec.encode(seq++, 0, Msg.CompletePingCheck, byteArrayOf(probeId.toByte()))
            peer.send(DatagramPacket(pong, pong.size, dest, circuit.localPort))
            val _ = circuit.inboundPacketCountFlow.awaitState(what = "foreground resume pong") { it >= 4L }
            assertEquals(28L, circuit.lastPingRttMs)
        } finally {
            circuit.close()
            peer.close()
            sc.cancel()
        }
    }

    @Test
    fun heldNonEmptyHttp200EventQueueResponseIsClassifiedAsIdleHoldAndExcludedFromLatency(): Unit = runBlocking {
        val nowMs = AtomicLong(1_000L)
        val calls = AtomicInteger(0)
        val receivedEvents = CopyOnWriteArrayList<String>()
        val http = FakeHttp { _, _ ->
            when (calls.incrementAndGet()) {
                1 -> {
                    nowMs.addAndGet(90L)
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "id" to 1,
                                "events" to listOf(
                                    mapOf("message" to "FastEvent1", "body" to emptyMap<String, Any>()),
                                ),
                            ),
                        ).toByteArray(),
                    )
                }

                2 -> {
                    // Held 22 seconds by server before delivering a non-empty event batch.
                    nowMs.addAndGet(22_000L)
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "id" to 2,
                                "events" to listOf(
                                    mapOf("message" to "HeldNonEmptyEvent", "body" to emptyMap<String, Any>()),
                                ),
                            ),
                        ).toByteArray(),
                    )
                }

                3 -> {
                    // Held 28 seconds by server with empty events.
                    nowMs.addAndGet(28_000L)
                    HttpResponse(
                        200,
                        Llsd.toXml(mapOf("id" to 3, "events" to emptyList<Any>())).toByteArray(),
                    )
                }

                4 -> {
                    nowMs.addAndGet(110L)
                    HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "id" to 4,
                                "events" to listOf(
                                    mapOf("message" to "FastEvent2", "body" to emptyMap<String, Any>()),
                                ),
                            ),
                        ).toByteArray(),
                    )
                }

                else -> HttpResponse(404, ByteArray(0))
            }
        }
        val sc = CoroutineScope(coroutineContext + SupervisorJob())
        val tracker = EventQueueTelemetryTracker()
        val recordedElapsed = CopyOnWriteArrayList<Long>()
        val recordedHolds = CopyOnWriteArrayList<Pair<Long, Int>>()
        try {
            val eq = EventQueue(
                http = http,
                url = "https://caps.test/eq",
                baseBackoffMs = 5L,
                clock = nowMs::get,
                minHeldPollMs = 5_000L,
            )
            val exit = withTimeout(5_000L) {
                eq.run(
                    scope = sc,
                    onEvent = { ev ->
                        val _ = receivedEvents.add(ev.message)
                    },
                    onPollElapsed = { elapsed, _ ->
                        val _ = recordedElapsed.add(elapsed)
                        tracker.recordPollElapsed(elapsed)
                    },
                    onIdleTimeout = { elapsed, status ->
                        val _ = recordedHolds.add(elapsed to status)
                        tracker.recordIdleTimeout()
                    },
                    onErrorPoll = { _, _ ->
                        tracker.recordErrorPoll()
                    },
                )
            }
            assertEquals(EventQueueExit.GONE_404, exit)
            assertEquals(listOf("FastEvent1", "HeldNonEmptyEvent", "FastEvent2"), receivedEvents.toList())
            assertEquals(listOf(90L, 110L), recordedElapsed.toList())
            assertEquals(listOf(22_000L to 200, 28_000L to 200), recordedHolds.toList())

            val snap = eq.pollLatencySnapshot()
            assertEquals(2L, snap.pollCount)
            assertEquals(110L, snap.lastPollMs)
            assertEquals(100f, snap.avgPollMs ?: -1f, 0.01f)
            assertEquals(110L, snap.maxPollMs)
            assertEquals(2L, snap.idleTimeoutCount)
            assertEquals(2L, snap.idleHoldCount)
            assertEquals(1L, snap.errorPollCount)

            val overlaid = tracker.overlayOnto(NetworkTelemetry())
            assertNotNull(overlaid)
            assertEquals(2L, overlaid!!.eventQueuePollCount)
            assertEquals(110L, overlaid.eventQueueLastPollMs)
            assertEquals(100f, overlaid.eventQueueAvgPollMs ?: -1f, 0.01f)
            assertEquals(110L, overlaid.eventQueueMaxPollMs)
            assertEquals(2L, overlaid.eventQueueIdleTimeouts)
            assertEquals(110L, tracker.lastLatencyMs)
        } finally {
            sc.cancel()
        }
    }

    @Test
    fun eventQueueAndTrackerSlidingWindowDecaysEarlyLatencySpike(): Unit = runBlocking {
        val windowSize = 4
        val nowMs = AtomicLong(1_000L)
        val durations = listOf(3_200L, 80L, 100L, 120L, 100L)
        val calls = AtomicInteger(0)
        val http = FakeHttp { _, _ ->
            val idx = calls.getAndIncrement()
            if (idx < durations.size) {
                nowMs.addAndGet(durations[idx])
                HttpResponse(
                    200,
                    Llsd.toXml(mapOf("id" to (idx + 1), "events" to emptyList<Any>())).toByteArray(),
                )
            } else {
                HttpResponse(404, ByteArray(0))
            }
        }
        val sc = CoroutineScope(coroutineContext + SupervisorJob())
        val tracker = EventQueueTelemetryTracker(latencyWindowSize = windowSize)
        try {
            val eq = EventQueue(
                http = http,
                url = "https://caps.test/eq",
                baseBackoffMs = 5L,
                clock = nowMs::get,
                minHeldPollMs = 5_000L,
                latencyWindowSize = windowSize,
            )
            val exit = withTimeout(5_000L) {
                eq.run(
                    scope = sc,
                    onEvent = {},
                    onPollElapsed = { elapsed, _ ->
                        tracker.recordPollElapsed(elapsed)
                    },
                )
            }
            assertEquals(EventQueueExit.GONE_404, exit)

            // After 5 polls into a 4-sample window, the initial 3_200ms spike has aged out;
            // remaining window is [80, 100, 120, 100] -> avg = 100ms, max = 120ms.
            val snap = eq.pollLatencySnapshot()
            assertEquals(5L, snap.pollCount)
            assertEquals(100L, snap.lastPollMs)
            assertEquals(100f, snap.avgPollMs ?: -1f, 0.01f)
            assertEquals(120L, snap.maxPollMs)

            val overlaid = tracker.overlayOnto(NetworkTelemetry())!!
            assertEquals(5L, overlaid.eventQueuePollCount)
            assertEquals(100L, overlaid.eventQueueLastPollMs)
            assertEquals(100f, overlaid.eventQueueAvgPollMs ?: -1f, 0.01f)
            assertEquals(120L, overlaid.eventQueueMaxPollMs)
        } finally {
            sc.cancel()
        }
    }
}
