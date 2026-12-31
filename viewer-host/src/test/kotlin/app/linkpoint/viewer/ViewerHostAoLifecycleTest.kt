package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestSignal
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.liveIoTestScope
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.net.Circuit
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.AoAnimEntry
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.AoSitOverrideMode
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.ClientAoController
import app.linkpoint.viewer.data.Prefs
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
class ViewerHostAoLifecycleTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class CapturingUdpSim : AutoCloseable {
        private val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 50
        }
        private val running = AtomicBoolean(true)
        val agentAnimations = CopyOnWriteArrayList<List<Pair<UUID, Boolean>>>()
        val packetSignal = TestSignal()
        val pingMarkers = CopyOnWriteArrayList<Int>()
        val port: Int get() = socket.localPort

        private val readerThread = thread(isDaemon = true, name = "ao-lifecycle-udp-capture") {
            val buf = ByteArray(4096)
            while (running.get()) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    break
                }
                val packet = runCatching { PacketCodec.decode(dp.data, dp.length) }.getOrNull() ?: continue
                if (packet.messageId == Msg.AgentAnimation) {
                    val r = WireReader(packet.body)
                    val _ = r.uuid() // AgentID
                    val _ = r.uuid() // SessionID
                    val count = r.u8()
                    val updates = List(count) {
                        val animId = r.uuid()
                        val start = r.u8() != 0
                        animId to start
                    }
                    val _ = agentAnimations.add(updates)
                    packetSignal.signal()
                } else if (packet.messageId == Msg.CompletePingCheck && packet.body.size == 1) {
                    val _ = pingMarkers.add(packet.body[0].toInt() and 0xFF)
                    packetSignal.signal()
                }
            }
        }

        override fun close() {
            running.set(false)
            socket.close()
            readerThread.join(500)
        }
    }

    private fun createHost(name: String, scopeDispatcher: CoroutineDispatcher? = null): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("ao_lifecycle_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val prefs = Prefs(sp, DeviceTierDefaults.STANDARD)
        return if (scopeDispatcher == null) ViewerHost(app, prefs) else ViewerHost(app, prefs, scopeDispatcher = scopeDispatcher)
    }

    @Suppress("UNCHECKED_CAST")
    private fun sessionStateFlow(host: ViewerHost): MutableStateFlow<ConnectionState> {
        val field = host.session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
        return field.get(host.session) as MutableStateFlow<ConnectionState>
    }

    @Suppress("UNCHECKED_CAST")
    private fun sessionRegionFlow(host: ViewerHost): MutableStateFlow<RegionInfo?> {
        val field = host.session.javaClass.getDeclaredField("_region").apply { isAccessible = true }
        return field.get(host.session) as MutableStateFlow<RegionInfo?>
    }

    private fun deliverAvatarAnimation(
        host: ViewerHost,
        avatarId: UUID,
        animations: List<UUID>,
        sources: List<UUID>,
    ) {
        val writer = WireWriter()
            .uuid(avatarId)
            .u8(animations.size)
        animations.forEachIndexed { index, animId ->
            val _ = writer.uuid(animId).s32(index + 1)
        }
        val _ = writer.u8(sources.size)
        for (sourceId in sources) {
            val _ = writer.uuid(sourceId)
        }
        val onMessage = host.session.javaClass.getDeclaredMethod(
            "onMessage",
            Received::class.java,
            Boolean::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        val _ = onMessage.invoke(host.session, Received(Msg.AvatarAnimation, writer.toByteArray()), true)
    }

    private fun aoController(host: ViewerHost): ClientAoController {
        val field = host.javaClass.getDeclaredField("aoController").apply { isAccessible = true }
        return field.get(host) as ClientAoController
    }

    private fun invokeEvaluateAoNow(host: ViewerHost) {
        // evaluateAoNow is an internal ViewerHost extension: it compiles to a
        // static method with a mangled name on the file class.
        val method = Class.forName(
            "app.linkpoint.viewer.ViewerHostAnimationOverriderExtensionsKt",
        ).declaredMethods.first {
            it.name.startsWith("evaluateAoNow") &&
                it.parameterTypes.contentEquals(
                    arrayOf(ViewerHost::class.java, Boolean::class.javaPrimitiveType),
                )
        }.apply { isAccessible = true }
        val _ = method.invoke(null, host, false)
    }

    private suspend fun attachConnectedCircuit(
        host: ViewerHost,
        sim: CapturingUdpSim,
        scope: CoroutineScope,
        regionHandle: Long = 0x1000_0000_0000_0001L,
        agentId: UUID = UUID.randomUUID(),
        sessionId: UUID = UUID.randomUUID(),
    ): Pair<Circuit, UUID> {
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", sim.port),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuit.start()
        host.session.javaClass.getDeclaredField("agentIdBacking").apply {
            isAccessible = true
            set(host.session, agentId)
        }
        host.session.javaClass.getDeclaredField("sessionIdBacking").apply {
            isAccessible = true
            set(host.session, sessionId)
        }
        host.session.javaClass.getDeclaredField("circuit").apply {
            isAccessible = true
            set(host.session, circuit)
        }
        sessionRegionFlow(host).value = RegionInfo(name = "AoTestSim", access = 13, handle = regionHandle)
        sessionStateFlow(host).value = ConnectionState.CONNECTED
        withTimeout(10_000L) {
            val _ = host.bugReporter.breadcrumbRevision.first {
                host.bugReporter.recentBreadcrumbs().lastOrNull { crumb ->
                    crumb.category == "session"
                }?.message == "Connection state -> CONNECTED"
            }
        }
        return circuit to agentId
    }

    private fun configureStandAo(host: ViewerHost, standAssetId: UUID, standName: String = "Hero Stand") {
        val stand = AoAnimEntry(itemId = UUID.randomUUID(), assetId = standAssetId, name = standName)
        val set = AoSet(
            id = "main",
            name = "Main AO",
            slots = mapOf(AoSlot.STAND to listOf(stand)),
            standCycleSeconds = 60,
        )
        host.aoProfile.value = AoProfile(enabled = false, activeSetId = "main", sets = listOf(set))
        host.setAoEnabled(true)
    }

    /**
     * Event-driven await: re-evaluates [predicate] on every AO runtime/profile,
     * connection-state, simulator-epoch, or captured-packet emission instead of
     * wall-clock polling (NoWallClockPollingGuardrailTest).
     */
    private suspend fun awaitCondition(
        host: ViewerHost,
        sim: CapturingUdpSim,
        what: () -> String,
        timeoutMs: Long = 10_000L,
        predicate: () -> Boolean,
    ) {
        try {
            withTimeout(timeoutMs) {
                merge(
                    host.aoRuntime,
                    host.aoProfile,
                    host.session.state,
                    host.session.selfActiveAnimations,
                    host.session.simulatorAnimationEpoch,
                    host.session.scene.selfAttachmentRevision,
                    sim.packetSignal.version,
                ).first { predicate() }
            }
        } catch (_: TimeoutCancellationException) {
            assertTrue("Timed out after ${timeoutMs}ms waiting for ${what()}", predicate())
        }
    }

    @Test
    fun disconnectAndReconnectInvalidatesAoAndEmitsFreshStartPacketForSameAndNewRegion() = runBlocking {
        val host = createHost("disconnect_reconnect")
        val standId = UUID.randomUUID()
        val circuitScope = newCircuitScope()
        configureStandAo(host, standId, "Reconnect Stand")
        CapturingUdpSim().use { sim ->
            val (circuit, _) = attachConnectedCircuit(host, sim, circuitScope, regionHandle = 0x1111_0000L)
            try {
                awaitCondition(host, sim, { "initial AO start (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.any { it == listOf(standId to true) }
                }
                val startCountBeforeDrop = sim.agentAnimations.count { it == listOf(standId to true) }
                assertTrue(startCountBeforeDrop >= 1)

                // Transition to RECONNECTING: local AO tracking and telemetry clear without stop packets.
                sessionStateFlow(host).value = ConnectionState.RECONNECTING
                awaitCondition(host, sim, { "RECONNECTING invalidation (playing=${aoController(host).currentPlayingAssetId()}, runtime=${host.aoRuntime.value})" }) {
                    aoController(host).currentPlayingAssetId() == null &&
                        host.aoRuntime.value.playingAssetId == null &&
                        host.aoRuntime.value.playingName == null
                }
                assertFalse(
                    "Leaving CONNECTED must not emit AgentAnimation stop packets",
                    sim.agentAnimations.any { updates -> updates.any { !it.second } },
                )

                // Reconnect to the SAME region handle -> fresh AgentAnimation start packet is emitted.
                sessionStateFlow(host).value = ConnectionState.CONNECTED
                awaitCondition(host, sim, { "same-region reconnect start (starts=${sim.agentAnimations.count { it == listOf(standId to true) }}, before=$startCountBeforeDrop, runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.count { it == listOf(standId to true) } > startCountBeforeDrop
                }
                val startCountAfterSameRegionReconnect = sim.agentAnimations.count { it == listOf(standId to true) }

                // Transition to DISCONNECTED -> clears local state and telemetry without stop packets.
                sessionStateFlow(host).value = ConnectionState.DISCONNECTED
                awaitCondition(host, sim, { "DISCONNECTED invalidation (playing=${aoController(host).currentPlayingAssetId()}, runtime=${host.aoRuntime.value})" }) {
                    aoController(host).currentPlayingAssetId() == null &&
                        host.aoRuntime.value.playingAssetId == null &&
                        host.aoRuntime.value.playingName == null
                }
                assertFalse(
                    "DISCONNECTED must not emit AgentAnimation stop packets",
                    sim.agentAnimations.any { updates -> updates.any { !it.second } },
                )

                // Reconnect to a NEW region handle -> fresh AgentAnimation start packet is emitted.
                sessionRegionFlow(host).value = RegionInfo(name = "AoTestSim2", access = 13, handle = 0x2222_0000L)
                sessionStateFlow(host).value = ConnectionState.CONNECTED
                awaitCondition(host, sim, { "new-region reconnect start (starts=${sim.agentAnimations.count { it == listOf(standId to true) }}, before=$startCountAfterSameRegionReconnect, runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.count { it == listOf(standId to true) } > startCountAfterSameRegionReconnect
                }
            } finally {
                host.scope.cancel()
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    @Test
    fun teleportLocalWithUnchangedRegionHandleIncrementsEpochAndReappliesActiveAo() = runBlocking {
        val host = createHost("teleport_local")
        val standId = UUID.randomUUID()
        val regionHandle = 0x3333_0000L
        val circuitScope = newCircuitScope()
        configureStandAo(host, standId, "Skybox Stand")
        CapturingUdpSim().use { sim ->
            val (circuit, agentId) = attachConnectedCircuit(host, sim, circuitScope, regionHandle = regionHandle)
            try {
                awaitCondition(host, sim, { "initial AO start before TeleportLocal (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.any { it == listOf(standId to true) }
                }
                val epochBefore = host.session.simulatorAnimationEpoch.value
                val startsBefore = sim.agentAnimations.count { it == listOf(standId to true) }

                // Deliver a real Incoming.TeleportLocal packet with unchanged region.handle.
                val tpBody = WireWriter()
                    .uuid(agentId)
                    .u32(0) // locationId
                    .vec3(128f, 128f, 500f)
                    .vec3(1f, 0f, 0f)
                    .u32(0) // teleportFlags
                    .toByteArray()
                val onMessage = host.session.javaClass.getDeclaredMethod(
                    "onMessage",
                    Received::class.java,
                    Boolean::class.javaPrimitiveType,
                ).apply { isAccessible = true }
                val _ = onMessage.invoke(host.session, Received(Msg.TeleportLocal, tpBody), true)

                assertEquals(regionHandle, host.session.region.value?.handle)
                assertEquals(epochBefore + 1L, host.session.simulatorAnimationEpoch.value)
                awaitCondition(host, sim, { "AO re-applied after TeleportLocal (starts=${sim.agentAnimations.count { it == listOf(standId to true) }}, before=$startsBefore)" }) {
                    sim.agentAnimations.count { it == listOf(standId to true) } > startsBefore &&
                        host.aoRuntime.value.playingAssetId == standId
                }
            } finally {
                host.scope.cancel()
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun connectedAnimationExplorerSingleStopClearsMatchingAoWithoutDisablingOrImmediateRestart() = runBlocking {
        val hostDispatcher = UnconfinedTestDispatcher()
        val host = createHost("explorer_single_stop", scopeDispatcher = hostDispatcher)
        val standId = UUID.randomUUID()
        val unrelatedAnimId = UUID.randomUUID()
        val sourceObjectId = UUID.randomUUID()
        val circuitScope = CoroutineScope(coroutineContext + SupervisorJob())
        configureStandAo(host, standId, "Explorer Stand")
        CapturingUdpSim().use { sim ->
            val (circuit, _) = attachConnectedCircuit(host, sim, circuitScope, regionHandle = 0x4444_0000L)
            try {
                awaitCondition(host, sim, { "initial AO start before Explorer stop (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.any { it == listOf(standId to true) }
                }

                // 1. Stopping an unrelated animation leaves AO tracking and profile intact.
                val unrelatedRes = host.stopSingleAnimationForExplorer(unrelatedAnimId)
                assertTrue(unrelatedRes.success)
                assertEquals(standId, aoController(host).currentPlayingAssetId())
                assertEquals(standId, host.aoRuntime.value.playingAssetId)
                assertEquals("Explorer Stand", host.aoRuntime.value.playingName)
                assertTrue(host.aoProfile.value.enabled)

                // 2. Stopping the active AO clip clears matching tracking/telemetry without disabling AO
                //    and without immediately re-emitting a start packet.
                val startsBeforeStop = sim.agentAnimations.count { it == listOf(standId to true) }
                val stopRes = host.stopSingleAnimationForExplorer(standId)
                assertTrue(stopRes.success)
                assertNull(aoController(host).currentPlayingAssetId())
                assertNull(host.aoRuntime.value.playingAssetId)
                assertNull(host.aoRuntime.value.playingName)
                assertTrue("Stopping a single animation must preserve aoProfile.enabled", host.aoProfile.value.enabled)
                awaitCondition(host, sim, { "stop packet emitted for Explorer stop (packets=${sim.agentAnimations})" }) {
                    sim.agentAnimations.any { it == listOf(standId to false) }
                }
                awaitAoOutputFence(host, sim, circuit, hostDispatcher, 0x78)
                assertEquals(
                    "Explorer stop must not immediately restart the stopped AO clip",
                    startsBeforeStop,
                    sim.agentAnimations.count { it == listOf(standId to true) },
                )

                // 3. Next evaluateAoNow() resumes AO playback cleanly.
                invokeEvaluateAoNow(host)
                awaitCondition(host, sim, { "AO resumed after evaluateAoNow (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.count { it == listOf(standId to true) } == startsBeforeStop + 1
                }

                // 4. stopAndRevokeAnimationSourceForExplorer behaves identically for matching AO clip.
                val startsBeforeRevoke = sim.agentAnimations.count { it == listOf(standId to true) }
                val revokeRes = host.stopAndRevokeAnimationSourceForExplorer(standId, sourceObjectId)
                assertTrue(revokeRes.success)
                assertNull(aoController(host).currentPlayingAssetId())
                assertNull(host.aoRuntime.value.playingAssetId)
                assertNull(host.aoRuntime.value.playingName)
                assertTrue(host.aoProfile.value.enabled)
                awaitAoOutputFence(host, sim, circuit, hostDispatcher, 0x79)
                assertEquals(
                    startsBeforeRevoke,
                    sim.agentAnimations.count { it == listOf(standId to true) },
                )

                invokeEvaluateAoNow(host)
                awaitCondition(host, sim, { "AO resumed after stopAndRevoke (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.count { it == listOf(standId to true) } == startsBeforeRevoke + 1
                }
            } finally {
                host.scope.cancel()
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    @Test
    fun staleEvaluateAoNowWhileReconnectingOrDisconnectedDoesNotRepopulateAoState() = runBlocking {
        val host = createHost("stale_evaluate_while_disconnected")
        val standId = UUID.randomUUID()
        val circuitScope = newCircuitScope()
        configureStandAo(host, standId, "Stale Eval Stand")
        CapturingUdpSim().use { sim ->
            val (circuit, _) = attachConnectedCircuit(host, sim, circuitScope, regionHandle = 0x5555_0000L)
            try {
                awaitCondition(host, sim, { "initial AO start (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.any { it == listOf(standId to true) }
                }

                // Transition to RECONNECTING and wait for invalidation.
                sessionStateFlow(host).value = ConnectionState.RECONNECTING
                awaitCondition(host, sim, { "RECONNECTING invalidation (playing=${aoController(host).currentPlayingAssetId()}, runtime=${host.aoRuntime.value})" }) {
                    aoController(host).currentPlayingAssetId() == null &&
                        host.aoRuntime.value.playingAssetId == null &&
                        host.aoRuntime.value.playingName == null
                }
                val packetsAfterReconnecting = sim.agentAnimations.size

                // A lagging evaluateAoNow() call during RECONNECTING must be a no-op.
                invokeEvaluateAoNow(host)
                assertNull(aoController(host).currentPlayingAssetId())
                assertNull(host.aoRuntime.value.playingAssetId)
                assertNull(host.aoRuntime.value.playingName)
                assertEquals(packetsAfterReconnecting, sim.agentAnimations.size)

                // Same guarantee when DISCONNECTED.
                sessionStateFlow(host).value = ConnectionState.DISCONNECTED
                awaitCondition(host, sim, { "DISCONNECTED state observed" }) {
                    host.session.state.value == ConnectionState.DISCONNECTED
                }
                invokeEvaluateAoNow(host)
                assertNull(aoController(host).currentPlayingAssetId())
                assertNull(host.aoRuntime.value.playingAssetId)
                assertNull(host.aoRuntime.value.playingName)
                assertEquals(packetsAfterReconnecting, sim.agentAnimations.size)
            } finally {
                host.scope.cancel()
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    @Test
    fun selectAoSlotAnimationForTypingSlotEmitsSelectedAnimationOnLocalChatTyping() = runBlocking {
        val host = createHost("typing_slot_selection")
        val firstAnimId = UUID.randomUUID()
        val secondAnimId = UUID.randomUUID()
        val firstEntry = AoAnimEntry(itemId = UUID.randomUUID(), assetId = firstAnimId, name = "Typing One")
        val secondEntry = AoAnimEntry(itemId = UUID.randomUUID(), assetId = secondAnimId, name = "Typing Two")
        val set = AoSet(
            id = "main",
            name = "Main AO",
            slots = mapOf(AoSlot.TYPING to listOf(firstEntry, secondEntry)),
            standCycleSeconds = 60,
        )
        host.aoProfile.value = AoProfile(enabled = false, activeSetId = "main", sets = listOf(set))
        host.setAoEnabled(true)

        val circuitScope = newCircuitScope()
        CapturingUdpSim().use { sim ->
            val (circuit, _) = attachConnectedCircuit(host, sim, circuitScope, regionHandle = 0x6666_0000L)
            try {
                assertEquals(firstAnimId, host.session.typingAnimationOverrideProvider?.invoke())

                host.selectAoSlotAnimation(AoSlot.TYPING, secondAnimId)
                assertEquals(1, host.selectedAoIndexForSlot(AoSlot.TYPING))
                assertEquals(secondAnimId, host.session.typingAnimationOverrideProvider?.invoke())

                host.session.setLocalChatTyping(true)
                awaitCondition(host, sim, { "selected typing animation start (packets=${sim.agentAnimations})" }) {
                    sim.agentAnimations.any { it == listOf(secondAnimId to true) }
                }

                host.session.setLocalChatTyping(false)
                awaitCondition(host, sim, { "selected typing animation stop (packets=${sim.agentAnimations})" }) {
                    sim.agentAnimations.any { it == listOf(secondAnimId to false) }
                }

                // Removing the selected animation leaves index 1 out of range; provider falls back to firstOrNull().
                host.removeAnimationFromAo(AoSlot.TYPING, secondAnimId)
                assertEquals(firstAnimId, host.session.typingAnimationOverrideProvider?.invoke())

                host.session.setLocalChatTyping(true)
                awaitCondition(host, sim, { "fallback typing animation start (packets=${sim.agentAnimations})" }) {
                    sim.agentAnimations.any { it == listOf(firstAnimId to true) }
                }
            } finally {
                host.scope.cancel()
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    @Test
    fun lateHudObjectUpdateTriggersAoYieldAndDetachResumesOverride() = runBlocking {
        val host = createHost("late_hud_conflict")
        val standId = UUID.randomUUID()
        val hudAnimId = UUID.randomUUID()
        val hudObjectId = UUID.randomUUID()
        val stand = AoAnimEntry(itemId = UUID.randomUUID(), assetId = standId, name = "Late HUD Stand")
        val set = AoSet(
            id = "main",
            name = "Main AO",
            slots = mapOf(AoSlot.STAND to listOf(stand)),
            standCycleSeconds = 60,
            yieldToHudAo = true,
        )
        host.aoProfile.value = AoProfile(enabled = false, activeSetId = "main", sets = listOf(set))
        host.setAoEnabled(true)
        val circuitScope = CoroutineScope(coroutineContext + SupervisorJob())
        val postureAnimBytes = java.io.ByteArrayOutputStream().apply {
            fun putU16(v: Int) = write(java.nio.ByteBuffer.allocate(2).order(java.nio.ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array())
            fun putS32(v: Int) = write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(v).array())
            fun putF32(v: Float) = write(java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putFloat(v).array())
            fun putCString(s: String) {
                write(s.toByteArray(Charsets.UTF_8))
                write(0)
            }
            putU16(0)
            putU16(1)
            putS32(4)
            putF32(1.0f)
            putCString("")
            putF32(0.0f)
            putF32(1.0f)
            putS32(1)
            putF32(0.1f)
            putF32(0.1f)
            putS32(0)
            putS32(1)
            putCString("mPelvis")
            putS32(4)
            putS32(1)
            putF32(0.0f)
            putF32(0.0f)
            putF32(0.0f)
            putF32(0.0f)
            putS32(0)
            putS32(0)
        }.toByteArray()
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val animId = url.substringAfter("animation_id=").substringBefore('&')
                return if (animId == hudAnimId.toString()) {
                    HttpResponse(200, postureAnimBytes, emptyMap())
                } else {
                    HttpResponse(404, ByteArray(0), emptyMap())
                }
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0), emptyMap())
        }
        host.session.animFetcher = AnimFetcher(
            http = fakeHttp,
            scope = circuitScope,
            capability = { "https://sim.example.test/cap/anim" },
        )
        CapturingUdpSim().use { sim ->
            val (circuit, agentId) = attachConnectedCircuit(host, sim, circuitScope, regionHandle = 0x7777_0000L)
            try {
                awaitCondition(host, sim, { "initial AO stand start (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.any { it == listOf(standId to true) }
                }

                // Deliver AvatarAnimation citing a worn HUD source BEFORE the local avatar and HUD
                // ObjectUpdates arrive in SceneStore.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(hudAnimId),
                    sources = listOf(hudObjectId),
                )
                awaitCondition(host, sim, { "selfAnimationSources updated with late HUD UUID" }) {
                    host.session.selfAnimationSources.value == listOf(hudObjectId)
                }
                assertFalse(
                    "HUD conflict cannot be detected before the HUD object arrives in SceneStore",
                    host.aoRuntime.value.yieldedToHudAo,
                )
                assertEquals(standId, host.aoRuntime.value.playingAssetId)

                // Now cache the local avatar and the worn HUD object in SceneStore.
                // selfAttachmentRevision increments and must re-evaluate Client AO immediately.
                host.session.scene.putObject(
                    SimObject(
                        localId = 10L,
                        fullId = agentId,
                        pcode = PCode.AVATAR,
                    ),
                )
                host.session.scene.putObject(
                    SimObject(
                        localId = 100L,
                        fullId = hudObjectId,
                        parentId = 10L,
                        attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                        attachItemId = UUID.randomUUID(),
                    ),
                )

                awaitCondition(host, sim, { "Client AO yielded to late HUD (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations})" }) {
                    host.aoRuntime.value.yieldedToHudAo &&
                        host.aoRuntime.value.hudAoConflictDetected &&
                        host.aoRuntime.value.playingAssetId == null &&
                        sim.agentAnimations.any { it == listOf(standId to false) }
                }

                // Detaching the HUD object increments selfAttachmentRevision and resumes Client AO cleanly.
                val startsBeforeDetach = sim.agentAnimations.count { it == listOf(standId to true) }
                assertTrue(host.session.scene.removeObjectLocal(100L))
                awaitCondition(host, sim, { "Client AO resumed after HUD detach (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations})" }) {
                    !host.aoRuntime.value.yieldedToHudAo &&
                        !host.aoRuntime.value.hudAoConflictDetected &&
                        host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.count { it == listOf(standId to true) } == startsBeforeDetach + 1
                }
            } finally {
                host.scope.cancel()
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    @Test
    fun lateBentoAttachmentArrivalClearsFalseFurnitureSitSuppressionAndStartsSitAo() = runBlocking {
        val host = createHost("late_bento_smart_sit")
        val sitId = UUID.randomUUID()
        val bentoAnimId = UUID.randomUUID()
        val bentoObjectId = UUID.randomUUID()
        val sitEntry = AoAnimEntry(itemId = UUID.randomUUID(), assetId = sitId, name = "Smart Sit")
        val set = AoSet(
            id = "main",
            name = "Main AO",
            slots = mapOf(AoSlot.SIT to listOf(sitEntry)),
            sitOverrideMode = AoSitOverrideMode.SMART,
            standCycleSeconds = 60,
        )
        host.aoProfile.value = AoProfile(enabled = false, activeSetId = "main", sets = listOf(set))
        host.setAoEnabled(true)

        val circuitScope = CoroutineScope(coroutineContext + SupervisorJob())
        CapturingUdpSim().use { sim ->
            val (circuit, agentId) = attachConnectedCircuit(host, sim, circuitScope, regionHandle = 0x8888_0000L)
            try {
                // Cache the unscripted chair and seated local avatar so followOwnAvatar tracks
                // isSeated=true, while AvatarAnimation cites a worn Bento attachment whose
                // ObjectUpdate has not arrived in SceneStore yet.
                host.session.scene.putObject(
                    SimObject(
                        localId = 15L,
                        fullId = UUID.randomUUID(),
                        position = Vec3(128f, 128f, 25f),
                    ),
                )
                host.session.scene.putObject(
                    SimObject(
                        localId = 20L,
                        fullId = agentId,
                        parentId = 15L,
                        pcode = PCode.AVATAR,
                    ),
                )
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(bentoAnimId),
                    sources = listOf(bentoObjectId),
                )

                awaitCondition(host, sim, { "Smart Sit initially suppressed by uncached source (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.detectedSlot == AoSlot.SIT &&
                        host.aoRuntime.value.yieldedToFurnitureSit &&
                        host.aoRuntime.value.playingAssetId == null
                }
                assertFalse(
                    "Smart Sit must not start before the uncached source is resolved as a worn attachment",
                    sim.agentAnimations.any { it == listOf(sitId to true) },
                )

                // Now cache the late worn Bento body attachment in SceneStore.
                host.session.scene.putObject(
                    SimObject(
                        localId = 200L,
                        fullId = bentoObjectId,
                        parentId = 20L,
                        attachmentPoint = 1, // Chest (non-HUD body attachment)
                        attachItemId = UUID.randomUUID(),
                    ),
                )

                awaitCondition(host, sim, { "Smart Sit cleared suppression and started AO sit (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations})" }) {
                    !host.aoRuntime.value.yieldedToFurnitureSit &&
                        host.aoRuntime.value.playingAssetId == sitId &&
                        sim.agentAnimations.any { it == listOf(sitId to true) }
                }
            } finally {
                host.scope.cancel()
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    @Test
    fun unrelatedRegionObjectUpdatesDoNotTriggerAoReevaluationOrDuplicatePackets() = runBlocking {
        val host = createHost("unrelated_region_objects")
        val standId = UUID.randomUUID()
        val circuitScope = CoroutineScope(coroutineContext + SupervisorJob())
        configureStandAo(host, standId, "Steady Stand")
        CapturingUdpSim().use { sim ->
            val (circuit, agentId) = attachConnectedCircuit(host, sim, circuitScope, regionHandle = 0x9999_0000L)
            try {
                host.session.scene.putObject(
                    SimObject(
                        localId = 30L,
                        fullId = agentId,
                        pcode = PCode.AVATAR,
                    ),
                )
                awaitCondition(host, sim, { "initial AO stand start (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.any { it == listOf(standId to true) }
                }

                val selfRevBefore = host.session.scene.selfAttachmentRevision.value
                val structRevBefore = host.session.scene.structuralRevision.value
                val packetCountBefore = sim.agentAnimations.size

                // Unrelated region prims and another avatar's attachment must NOT increment
                // selfAttachmentRevision or emit any AgentAnimation packets.
                host.session.scene.putObject(
                    SimObject(
                        localId = 40L,
                        fullId = UUID.randomUUID(),
                        pcode = PCode.AVATAR,
                    ),
                )
                host.session.scene.putObject(
                    SimObject(
                        localId = 41L,
                        fullId = UUID.randomUUID(),
                        parentId = 40L,
                        attachmentPoint = 1,
                        attachItemId = UUID.randomUUID(),
                    ),
                )
                host.session.scene.putObject(
                    SimObject(
                        localId = 50L,
                        fullId = UUID.randomUUID(),
                        position = Vec3(20f, 30f, 25f),
                    ),
                )
                host.session.scene.updateObjectLocal(50L) { it.copy(scale = Vec3(2f, 2f, 2f)) }
                assertTrue(host.session.scene.removeObjectLocal(50L))

                assertTrue(host.session.scene.structuralRevision.value > structRevBefore)
                assertEquals(selfRevBefore, host.session.scene.selfAttachmentRevision.value)
                assertEquals(
                    "Unrelated region object churn must not emit redundant AgentAnimation packets",
                    packetCountBefore,
                    sim.agentAnimations.size,
                )

                // A non-animating self attachment increments selfAttachmentRevision, but
                // ClientAoController.evaluate must stay idempotent and emit zero duplicate packets.
                host.session.scene.putObject(
                    SimObject(
                        localId = 300L,
                        fullId = UUID.randomUUID(),
                        parentId = 30L,
                        attachmentPoint = 2, // Skull
                        attachItemId = UUID.randomUUID(),
                    ),
                )
                awaitCondition(host, sim, { "selfAttachmentRevision incremented for non-animating attachment" }) {
                    host.session.scene.selfAttachmentRevision.value == selfRevBefore + 1L
                }
                invokeEvaluateAoNow(host)
                assertEquals(standId, host.aoRuntime.value.playingAssetId)
                assertEquals(
                    "Non-animating self attachment must not emit duplicate AgentAnimation start packets",
                    packetCountBefore,
                    sim.agentAnimations.size,
                )
            } finally {
                host.scope.cancel()
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    @Test
    fun externalAvatarAnimationOmittingConfirmedStandTriggersSingleRestartAndSyncsRuntime() = runBlocking {
        val host = createHost("external_stop_recovery")
        val standId = UUID.randomUUID()
        val defaultStandId = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
        val circuitScope = CoroutineScope(coroutineContext + SupervisorJob())
        configureStandAo(host, standId, "Reconciled Stand")
        CapturingUdpSim().use { sim ->
            val (circuit, agentId) = attachConnectedCircuit(host, sim, circuitScope, regionHandle = 0xAAAA_0000L)
            try {
                // 1. Initial AO start packet is emitted.
                awaitCondition(host, sim, { "initial AO stand start (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.any { it == listOf(standId to true) }
                }
                val startsAfterInitial = sim.agentAnimations.count { it == listOf(standId to true) }

                // 2. Simulator confirms standId is active in AvatarAnimation -> zero duplicate start packets.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(defaultStandId, standId),
                    sources = listOf(agentId, agentId),
                )
                awaitCondition(host, sim, { "selfActiveAnimations confirmed standId" }) {
                    standId in host.session.selfActiveAnimations.value
                }
                // Synchronously process confirmation so StateFlow conflation cannot skip the confirmed state.
                invokeEvaluateAoNow(host)
                assertEquals(startsAfterInitial, sim.agentAnimations.count { it == listOf(standId to true) })
                assertEquals(standId, host.aoRuntime.value.playingAssetId)

                // 3. External script calls llStopAnimation(standId): simulator sends AvatarAnimation without standId.
                //    ClientAoController must emit a single restart packet and keep aoRuntime synchronized.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(defaultStandId),
                    sources = listOf(agentId),
                )
                awaitCondition(host, sim, { "single restart packet after external stop (packets=${sim.agentAnimations}, runtime=${host.aoRuntime.value})" }) {
                    sim.agentAnimations.count { it == listOf(standId to true) } == startsAfterInitial + 1 &&
                        host.aoRuntime.value.playingAssetId == standId &&
                        host.aoRuntime.value.playingName == "Reconciled Stand"
                }
                assertFalse(
                    "External stop recovery must not emit redundant stop packets",
                    sim.agentAnimations.any { it == listOf(standId to false) },
                )
            } finally {
                host.scope.cancel()
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun animationExplorerSingleStopEchoFromSimulatorDoesNotRestartAoUntilExplicitEvaluate() = runBlocking {
        val hostDispatcher = UnconfinedTestDispatcher()
        val host = createHost("explorer_stop_sim_echo", scopeDispatcher = hostDispatcher)
        val standId = UUID.randomUUID()
        val defaultStandId = UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f")
        val circuitScope = CoroutineScope(coroutineContext + SupervisorJob())
        configureStandAo(host, standId, "Explorer Echo Stand")
        CapturingUdpSim().use { sim ->
            val (circuit, agentId) = attachConnectedCircuit(host, sim, circuitScope, regionHandle = 0xBBBB_0000L)
            try {
                awaitCondition(host, sim, { "initial AO stand start (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.any { it == listOf(standId to true) }
                }

                // Confirm clip active in simulator.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(defaultStandId, standId),
                    sources = listOf(agentId, agentId),
                )
                awaitCondition(host, sim, { "selfActiveAnimations confirmed standId" }) {
                    standId in host.session.selfActiveAnimations.value
                }

                val startsBeforeExplorerStop = sim.agentAnimations.count { it == listOf(standId to true) }
                assertTrue(host.stopSingleAnimationForExplorer(standId).success)
                assertNull(host.aoRuntime.value.playingAssetId)

                // Simulator echoes the stop in AvatarAnimation -> AO must stay quiet.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(defaultStandId),
                    sources = listOf(agentId),
                )
                awaitCondition(host, sim, { "selfActiveAnimations echoed standId removal" }) {
                    standId !in host.session.selfActiveAnimations.value
                }
                awaitAoOutputFence(host, sim, circuit, hostDispatcher, 0x7A)
                assertNull(host.aoRuntime.value.playingAssetId)
                assertEquals(
                    "Simulator echo of Animation Explorer single-stop must not restart AO clip",
                    startsBeforeExplorerStop,
                    sim.agentAnimations.count { it == listOf(standId to true) },
                )

                // Explicit evaluateAoNow() resumes AO playback cleanly.
                invokeEvaluateAoNow(host)
                awaitCondition(host, sim, { "AO resumed after explicit evaluateAoNow" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.count { it == listOf(standId to true) } == startsBeforeExplorerStop + 1
                }
            } finally {
                host.scope.cancel()
                circuit.close()
                circuitScope.cancel()
            }
        }
    }

    /** Live-UDP circuit scope for the capturing sim; single counted real-dispatcher site. */
    private fun newCircuitScope(): CoroutineScope = liveIoTestScope()

    /** Drain ready AO collector work, then observe the ordered marker on the real UDP peer. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun awaitAoOutputFence(
        host: ViewerHost,
        sim: CapturingUdpSim,
        circuit: Circuit,
        hostDispatcher: TestDispatcher,
        markerId: Int,
    ) {
        hostDispatcher.scheduler.runCurrent()
        circuit.send(Messages.completePingCheck(markerId))
        awaitCondition(host, sim, { "automatic AO work drained and UDP marker received" }) {
            markerId in sim.pingMarkers
        }
    }
}
