package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.AutoReconnectController
import app.linkpoint.core.net.AutoReconnectState
import app.linkpoint.core.net.BasicNetworkMonitor
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.ReconnectAttemptResult
import app.linkpoint.core.net.SimEvent
import app.linkpoint.core.voice.IceServerConfig
import app.linkpoint.core.voice.SlData
import app.linkpoint.core.voice.VoiceAvailability
import app.linkpoint.core.voice.VoiceChannelSession
import app.linkpoint.core.voice.VoiceChannelSpec
import app.linkpoint.core.voice.VoiceDataChannel
import app.linkpoint.core.voice.VoiceDataChannelListener
import app.linkpoint.core.voice.VoiceEngine
import app.linkpoint.core.voice.VoicePeerConnection
import app.linkpoint.core.voice.VoicePeerListener
import app.linkpoint.core.voice.VoiceSignaling
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class EventDrivenIdleAndDozeRecoveryTest {
    private val noHttp = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }

    private fun scope() = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private fun login(port: Int, agent: UUID, seed: String = "") = LoginResult(
        agentId = agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 99,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = seed,
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    @Test
    fun circuitSocketsHaveZeroSoTimeoutAndMaintenanceLoopSleepsUntilDeadlineAndWakesOnEvents(): Unit = runBlocking {
        val peer = DatagramSocket(0, InetAddress.getByName("127.0.0.1"))
        val sc = scope()
        val circuit = Circuit(
            scope = sc,
            remote = InetSocketAddress("127.0.0.1", peer.localPort),
            resendIntervalMs = 2_000L,
            ackIntervalMs = 100L,
            pingIntervalMs = 5_000L,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            assertEquals(0, circuit.currentSocketTimeoutMs)
            circuit.start()

            // Idle for 350ms (> 3x ackIntervalMs): zero fixed polling wakeups when no packets/deadlines are due.
            delay(350L)
            assertEquals(0L, circuit.maintenanceWakeCount)

            // Queueing a reliable packet wakes maintenanceLoop immediately.
            circuit.send(Messages.agentPause(UUID.randomUUID(), UUID.randomUUID(), 1))
            val wokeAfterSend = withTimeout(1_000L) {
                while (circuit.maintenanceWakeCount < 1L) {
                    delay(10L)
                }
                circuit.maintenanceWakeCount
            }
            assertTrue("Expected reliable send to wake maintenanceLoop", wokeAfterSend >= 1L)

            // Rebinding creates a new socket with soTimeout == 0 and wakes maintenanceLoop immediately.
            val beforeRebind = circuit.maintenanceWakeCount
            assertTrue(circuit.rebind())
            assertEquals(0, circuit.currentSocketTimeoutMs)
            val wokeAfterRebind = withTimeout(1_000L) {
                while (circuit.maintenanceWakeCount <= beforeRebind) {
                    delay(10L)
                }
                circuit.maintenanceWakeCount
            }
            assertTrue("Expected rebind() to wake maintenanceLoop", wokeAfterRebind > beforeRebind)
        } finally {
            circuit.close()
            peer.close()
            sc.cancel()
        }
    }

    @Test
    fun viewerSessionDisableSimulatorClosesAndRemovesNeighborCircuit(): Unit = runBlocking {
        val rootSim = FakeSim("RootSim")
        val neighborSim = FakeSim("NeighborSim")
        val sc = scope()
        val childCircuits = CopyOnWriteArrayList<Circuit>()
        val session = ViewerSession(
            http = noHttp,
            scope = sc,
            circuitFactory = { s, h, p ->
                Circuit(
                    scope = s,
                    remote = InetSocketAddress(InetAddress.getByName(h), p),
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                ).also { c ->
                    if (p == neighborSim.socket.localPort) {
                        childCircuits += c
                    }
                }
            },
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        try {
            session.connect(login(rootSim.socket.localPort, rootSim.agent))
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            val neighborHandle = (256_256L shl 32) or 256_000L
            session.enableChild("127.0.0.1", neighborSim.socket.localPort, circuitCode = 99, handle = neighborHandle)
            assertTrue(session.hasChildCircuit("127.0.0.1", neighborSim.socket.localPort))
            assertEquals(1, session.childCircuitCount)
            val childCircuit = childCircuits.single()
            assertFalse(childCircuit.isClosed)

            // Deliver DisableSimulator via IP+Port: child circuit must close and be removed while root stays connected.
            session.onEvent(
                SimEvent(
                    message = "DisableSimulator",
                    body = mapOf(
                        "SimulatorInfo" to listOf(
                            mapOf(
                                "IP" to byteArrayOf(127, 0, 0, 1),
                                "Port" to neighborSim.socket.localPort,
                            ),
                        ),
                    ),
                ),
            )
            assertFalse(session.hasChildCircuit("127.0.0.1", neighborSim.socket.localPort))
            assertEquals(0, session.childCircuitCount)
            assertTrue(childCircuit.isClosed)
            assertTrue(childCircuit.isSocketClosed)
            assertEquals(ConnectionState.CONNECTED, session.state.value)

            // Also verify DisableSimulator by region Handle closes and removes the matching child circuit.
            session.enableChild("127.0.0.1", neighborSim.socket.localPort, circuitCode = 99, handle = neighborHandle)
            assertTrue(session.hasChildCircuit("127.0.0.1", neighborSim.socket.localPort))
            val secondChildCircuit = childCircuits.last()
            session.onEvent(
                SimEvent(
                    message = "DisableSimulator",
                    body = mapOf("Handle" to neighborHandle),
                ),
            )
            assertFalse(session.hasChildCircuit("127.0.0.1", neighborSim.socket.localPort))
            assertTrue(secondChildCircuit.isClosed)
            assertTrue(secondChildCircuit.isSocketClosed)
            assertEquals(ConnectionState.CONNECTED, session.state.value)
        } finally {
            rootSim.close()
            neighborSim.close()
            sc.cancel()
        }
    }

    @Test
    fun voiceChannelSessionSuspendsSpatialLoopWhenUnchangedAndThrottlesTo500msWhenBackgroundPaused(): Unit = runBlocking {
        val powerProfile = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)
        val sc = scope()
        val channel = FakeVoiceDataChannel()
        val engine = FakeVoiceEngine(channel)
        val http = FakeHttp { url, _ ->
            when (url) {
                "https://sim/provision" -> HttpResponse(
                    200,
                    """<llsd><map><key>viewer_session</key><string>sess-1</string><key>jsep</key><map><key>type</key><string>answer</string><key>sdp</key><string>v=0
s=test
</string></map></map></llsd>""".toByteArray(),
                )

                else -> HttpResponse(200, "<llsd><map/></llsd>".toByteArray())
            }
        }
        val session = VoiceChannelSession(
            signaling = VoiceSignaling(http),
            caps = { mapOf("ProvisionVoiceAccountRequest" to "https://sim/provision") },
            engine = engine,
            parentScope = sc,
            gridKey = { "agni" },
            spatialIntervalMs = 40L,
            powerProfile = powerProfile,
        )
        try {
            session.join(VoiceChannelSpec.Local(), primary = true, availability = VoiceAvailability.WebRtc)
            channel.open()

            // No spatial updates offered: ticker suspends with zero wakeups.
            delay(200L)
            assertEquals(0L, session.spatialTickerWakeCount)

            val handle = (256_000L shl 32) or 256_000L
            val pos1 = SlData.GlobalPos.fromRegionHandle(handle, 128f, 128f, 25f)
            val heading = SlData.Heading(1, 0, 0, 0)
            session.updateSpatial(pos1, heading, pos1, heading)
            channel.firstSpatialSent.await()
            assertEquals(1L, session.spatialTickerWakeCount)

            // Leaving pendingSpatial unchanged must not wake the spatial loop.
            delay(200L)
            assertEquals(1L, session.spatialTickerWakeCount)

            // Switch to BACKGROUND_PAUSED (500ms interval) and offer a new position immediately after a fresh send.
            val pos2 = SlData.GlobalPos.fromRegionHandle(handle, 129f, 128f, 25f)
            session.updateSpatial(pos2, heading, pos2, heading)
            channel.secondSpatialSent.await()
            val sentAtBgStart = System.nanoTime() / 1_000_000L

            powerProfile.value = BackgroundPowerProfile.BACKGROUND_PAUSED
            val pos3 = SlData.GlobalPos.fromRegionHandle(handle, 130f, 128f, 25f)
            session.updateSpatial(pos3, heading, pos3, heading)

            // Must still be throttled well before BACKGROUND_VOICE_SPATIAL_TICK_MS (500ms).
            delay(220L)
            assertFalse("Expected spatial frame to be throttled during background pause", channel.thirdSpatialSent.isCompleted)

            // Must fire once the 500ms background-paused interval elapses.
            withTimeout(1_000L) { channel.thirdSpatialSent.await() }
            val elapsedMs = (System.nanoTime() / 1_000_000L) - sentAtBgStart
            assertTrue(
                "Expected background-paused spatial update to wait ~${BackgroundPowerProfile.BACKGROUND_VOICE_SPATIAL_TICK_MS}ms (actual=${elapsedMs}ms)",
                elapsedMs >= 420L,
            )
        } finally {
            session.leave()
            sc.cancel()
        }
    }

    @Test
    fun autoReconnectControllerWakesScheduledBackoffImmediatelyOnDozeExit(): Unit = runBlocking {
        val sc = scope()
        val monitor = BasicNetworkMonitor(initialOnline = true)
        val controller = AutoReconnectController(
            scope = sc,
            networkMonitor = monitor,
            maxAttempts = 3,
            baseDelayMs = 60_000L,
            maxDelayMs = 60_000L,
        )
        val attempted = CompletableDeferred<Int>()
        val attempts = AtomicInteger(0)
        try {
            assertTrue(
                controller.start(
                    shouldContinue = { true },
                    attemptReconnect = { attempt ->
                        attempts.incrementAndGet()
                        attempted.complete(attempt)
                        ReconnectAttemptResult.CONNECTED
                    },
                ),
            )
            val _ = controller.state.awaitState(what = "Scheduled state") { it is AutoReconnectState.Scheduled }
            assertEquals(0, attempts.get())

            // Simulating Doze exit must wake the 60s scheduled delay immediately.
            controller.wakeScheduledBackoff()
            val attemptNumber = withTimeout(1_000L) { attempted.await() }
            assertEquals(1, attemptNumber)
            val _ = controller.state.awaitState(what = "Idle after CONNECTED") { it == AutoReconnectState.Idle }
        } finally {
            controller.cancel()
            sc.cancel()
        }
    }

    private class FakeVoiceDataChannel : VoiceDataChannel {
        override var listener: VoiceDataChannelListener? = null
        override var isOpen: Boolean = false
        val sent = CopyOnWriteArrayList<String>()
        val firstSpatialSent = CompletableDeferred<Unit>()
        val secondSpatialSent = CompletableDeferred<Unit>()
        val thirdSpatialSent = CompletableDeferred<Unit>()

        fun open() {
            isOpen = true
            listener?.onOpen()
        }

        override fun send(text: String): Boolean {
            if (!isOpen) return false
            sent += text
            if (text.startsWith("{\"sp\":")) {
                when (sent.count { it.startsWith("{\"sp\":") }) {
                    1 -> firstSpatialSent.complete(Unit)
                    2 -> secondSpatialSent.complete(Unit)
                    3 -> thirdSpatialSent.complete(Unit)
                }
            }
            return true
        }

        override fun close() {
            isOpen = false
        }
    }

    private class FakeVoiceEngine(private val channel: FakeVoiceDataChannel) : VoiceEngine {
        override fun createPeerConnection(iceServers: List<IceServerConfig>): VoicePeerConnection = object : VoicePeerConnection {
            override var listener: VoicePeerListener? = null
            override fun createDataChannel(label: String): VoiceDataChannel = channel
            override fun addMicrophoneTrack(): Boolean = true
            override fun setMicrophoneEnabled(enabled: Boolean) = Unit
            override suspend fun createOffer(iceRestart: Boolean): String = "v=0\r\ns=offer\r\n"
            override suspend fun setLocalDescription(sdp: String) = Unit
            override suspend fun setRemoteDescription(sdp: String) = Unit
            override fun close() = Unit
        }
    }
}
