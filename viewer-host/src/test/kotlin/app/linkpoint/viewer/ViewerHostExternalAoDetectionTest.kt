@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package app.linkpoint.viewer

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.TestSignal
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.awaitFirst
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
import app.linkpoint.core.scene.AvatarAnimations
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.AoAnimEntry
import app.linkpoint.core.tools.AoLocomotionState
import app.linkpoint.core.tools.AoProfile
import app.linkpoint.core.tools.AoRuntimeState
import app.linkpoint.core.tools.AoSet
import app.linkpoint.core.tools.AoSitOverrideMode
import app.linkpoint.core.tools.AoSlot
import app.linkpoint.core.tools.ExternalAoConflictKind
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SecretStore
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.LooperMode
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.KeyGenerator
import kotlin.concurrent.thread

@RunWith(RobolectricTestRunner::class)
@LooperMode(LooperMode.Mode.INSTRUMENTATION_TEST)
class ViewerHostExternalAoDetectionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val createdHosts = mutableListOf<ViewerHost>()
    private val createdScopes = mutableListOf<CoroutineScope>()

    @After
    fun tearDown() {
        for (scope in createdScopes) {
            scope.cancel()
        }
        createdScopes.clear()
        for (host in createdHosts) {
            host.close()
        }
        createdHosts.clear()
    }

    private class CapturingUdpSim : AutoCloseable {
        private val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply {
            soTimeout = 50
        }
        private val running = AtomicBoolean(true)
        val agentAnimations = CopyOnWriteArrayList<List<Pair<UUID, Boolean>>>()
        val packetSignal = TestSignal()
        val port: Int get() = socket.localPort

        private val readerThread = thread(isDaemon = true, name = "ext-ao-udp-capture") {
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
                    val _ = r.uuid()
                    val _ = r.uuid()
                    val count = r.u8()
                    val updates = List(count) {
                        val animId = r.uuid()
                        val start = r.u8() != 0
                        animId to start
                    }
                    val _ = agentAnimations.add(updates)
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

    private fun createHost(name: String): ViewerHost {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val sp = app.getSharedPreferences("ext_ao_${name}_${UUID.randomUUID()}", Context.MODE_PRIVATE)
        val _ = sp.edit().clear().commit()
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val secrets = SecretStore(sp, alias = "test_ext_ao_$name") { key }
        return ViewerHost(
            app,
            Prefs(sp = sp, deviceTierDefaults = DeviceTierDefaults.STANDARD, secrets = secrets),
        ).also { createdHosts += it }
    }

    @Suppress("UNCHECKED_CAST")
    private fun attachConnectedSession(
        host: ViewerHost,
        sim: CapturingUdpSim,
        scope: CoroutineScope,
    ): Pair<Circuit, UUID> {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val circuit = Circuit(
            scope = scope,
            remote = InetSocketAddress("127.0.0.1", sim.port),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        circuit.start()
        val session = host.session
        session.javaClass.getDeclaredField("agentIdBacking").apply { isAccessible = true }.set(session, agentId)
        session.javaClass.getDeclaredField("sessionIdBacking").apply { isAccessible = true }.set(session, sessionId)
        session.javaClass.getDeclaredField("circuit").apply { isAccessible = true }.set(session, circuit)
        val regionFlow = session.javaClass.getDeclaredField("_region").apply { isAccessible = true }
            .get(session) as MutableStateFlow<RegionInfo?>
        regionFlow.value = RegionInfo(name = "TestRegion", access = 13, handle = 0x1234_0000L)
        val stateFlow = session.javaClass.getDeclaredField("_state").apply { isAccessible = true }
            .get(session) as MutableStateFlow<ConnectionState>
        stateFlow.value = ConnectionState.CONNECTED
        session.scene.putObject(SimObject(localId = 1L, fullId = agentId, pcode = PCode.AVATAR))
        return circuit to agentId
    }

    private fun deliverAvatarAnimation(
        host: ViewerHost,
        avatarId: UUID,
        animations: List<UUID>,
        sources: List<UUID>,
    ) {
        val writer = WireWriter().uuid(avatarId).u8(animations.size)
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
        val _ = onMessage.invoke(
            host.session,
            Received(Msg.AvatarAnimation, writer.toByteArray()),
            true,
        )
    }

    private suspend fun awaitCondition(
        host: ViewerHost,
        sim: CapturingUdpSim,
        description: () -> String,
        condition: () -> Boolean,
    ) {
        if (condition()) return
        try {
            val _ = merge(host.aoRuntime, sim.packetSignal.version).awaitFirst(
                timeoutMs = 5_000L,
                what = description(),
            ) {
                condition()
            }
        } catch (e: Throwable) {
            throw AssertionError("Timed out waiting for: ${description()}", e)
        }
    }

    private fun buildV01AnimBytes(vararg jointNames: String): ByteArray {
        val out = ByteArrayOutputStream()
        fun putU16(v: Int) {
            out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array())
        }
        fun putS32(v: Int) {
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array())
        }
        fun putF32(v: Float) {
            out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(v).array())
        }
        fun putCString(s: String) {
            out.write(s.toByteArray(Charsets.UTF_8))
            out.write(0)
        }
        putU16(0) // version 0
        putU16(1) // subVersion 1
        putS32(4) // basePriority
        putF32(1.0f) // duration
        putCString("") // emoteName
        putF32(0.0f) // loopInPoint
        putF32(1.0f) // loopOutPoint
        putS32(1) // loop
        putF32(0.1f) // easeInDuration
        putF32(0.1f) // easeOutDuration
        putS32(0) // handPose
        putS32(jointNames.size)
        for (joint in jointNames) {
            putCString(joint)
            putS32(4) // priority
            putS32(1) // 1 rotation key
            putF32(0.0f)
            putF32(0.0f)
            putF32(0.0f)
            putF32(0.0f)
            putS32(0) // 0 position keys
        }
        putS32(0) // 0 constraints
        return out.toByteArray()
    }

    @Test
    fun serverSideOverrideYieldsClientAoAfterDecodeAndIgnoresBentoAndLocalAnims() = runBlocking {
        val host = createHost("server_override_and_local")
        val standId = UUID.randomUUID()
        val serverOverrideAnimId = UUID.randomUUID()
        val nullSourceBentoAnimId = UUID.randomUUID()
        val manualInventoryAnimId = UUID.randomUUID()
        val animPayloads = mapOf(
            serverOverrideAnimId.toString() to buildV01AnimBytes("mPelvis", "mTorso"),
            nullSourceBentoAnimId.toString() to buildV01AnimBytes("mHandIndex1Left", "mFaceSmileLeft"),
            manualInventoryAnimId.toString() to buildV01AnimBytes("mPelvis"),
        )
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val animId = url.substringAfter("animation_id=").substringBefore('&')
                val bytes = animPayloads[animId] ?: return HttpResponse(404, ByteArray(0), emptyMap())
                return HttpResponse(200, bytes, emptyMap())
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
        val testScope = liveIoTestScope().also { createdScopes += it }
        host.session.animFetcher = AnimFetcher(
            http = fakeHttp,
            scope = testScope,
            capability = { "https://sim.example.test/cap/anim" },
        )

        val set = AoSet(
            id = "main",
            name = "Main AO",
            slots = mapOf(AoSlot.STAND to listOf(AoAnimEntry(UUID.randomUUID(), standId, "Stand 1"))),
            yieldToHudAo = true,
        )
        host.updateAoProfile { AoProfile(enabled = true, activeSetId = "main", sets = listOf(set)) }

        CapturingUdpSim().use { sim ->
            val (circuit, agentId) = attachConnectedSession(host, sim, testScope)
            try {
                awaitCondition(host, sim, { "initial AO stand starts (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations})" }) {
                    host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.any { it == listOf(standId to true) }
                }

                // Manual inventory playback started locally by Linkpoint must NOT trigger a server-side override conflict.
                host.session.sendAnimations(listOf(manualInventoryAnimId to true))
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(AvatarAnimations.STAND_ID, standId, manualInventoryAnimId),
                    sources = listOf(Messages.NULL_UUID, agentId, Messages.NULL_UUID),
                )
                host.evaluateAoNowInternal(allowManualStopRestart = false)
                assertFalse(host.aoRuntime.value.yieldedToHudAo)
                assertNull(host.aoRuntime.value.externalAoConflictKind)
                assertEquals(standId, host.aoRuntime.value.playingAssetId)

                // Non-built-in null-source Bento animation must NOT trigger SERVER_OVERRIDE even after decode.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(AvatarAnimations.STAND_ID, standId, nullSourceBentoAnimId),
                    sources = emptyList(),
                )
                host.evaluateAoNowInternal(allowManualStopRestart = false)
                val bentoDecodeResult = host.session.animFetcher!!.request(nullSourceBentoAnimId)!!.await()
                assertEquals(true, bentoDecodeResult.isSuccess)
                host.evaluateAoNowInternal(allowManualStopRestart = false)
                assertFalse(host.aoRuntime.value.yieldedToHudAo)
                assertNull(host.aoRuntime.value.externalAoConflictKind)
                assertEquals(standId, host.aoRuntime.value.playingAssetId)

                // Now simulator reports a non-built-in server-side llSetAnimationOverride with core posture tracks.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(AvatarAnimations.STAND_ID, serverOverrideAnimId),
                    sources = listOf(Messages.NULL_UUID, Messages.NULL_UUID),
                )
                awaitCondition(host, sim, { "Client AO yields to server-side override after decode (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations})" }) {
                    host.aoRuntime.value.yieldedToHudAo &&
                        host.aoRuntime.value.externalAoConflictKind == ExternalAoConflictKind.SERVER_OVERRIDE &&
                        host.aoRuntime.value.playingAssetId == null &&
                        sim.agentAnimations.any { it == listOf(standId to false) }
                }

                // Clearing server-side override resumes Client AO automatically.
                val startsBeforeClear = sim.agentAnimations.count { it == listOf(standId to true) }
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(AvatarAnimations.STAND_ID),
                    sources = listOf(Messages.NULL_UUID),
                )
                awaitCondition(host, sim, { "Client AO resumes after server-side override stops (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations})" }) {
                    !host.aoRuntime.value.yieldedToHudAo &&
                        host.aoRuntime.value.externalAoConflictKind == null &&
                        host.aoRuntime.value.playingAssetId == standId &&
                        sim.agentAnimations.count { it == listOf(standId to true) } == startsBeforeClear + 1
                }
            } finally {
                circuit.close()
            }
        }
    }

    @Test
    fun uncachedBodyAttachmentAnimReEvaluatesAfterDecodeForPostureAndIgnoresBento() = runBlocking {
        val host = createHost("body_attachment_decode")
        val standId = UUID.randomUUID()
        val postureAnimId = UUID.randomUUID()
        val bentoAnimId = UUID.randomUUID()
        val collarObjId = UUID.randomUUID()
        val bentoHandObjId = UUID.randomUUID()

        val releaseDecodeGate = CompletableDeferred<Unit>()
        val animPayloads = mapOf(
            postureAnimId.toString() to buildV01AnimBytes("mPelvis", "mTorso"),
            bentoAnimId.toString() to buildV01AnimBytes("mHandIndex1Right", "mFaceSmileLeft"),
        )
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                releaseDecodeGate.await()
                val animId = url.substringAfter("animation_id=").substringBefore('&')
                val bytes = animPayloads[animId] ?: return HttpResponse(404, ByteArray(0), emptyMap())
                return HttpResponse(200, bytes, emptyMap())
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

        val testScope = liveIoTestScope().also { createdScopes += it }
        val testFetcher = AnimFetcher(
            http = fakeHttp,
            scope = testScope,
            capability = { "https://sim.example.test/cap/anim" },
        )
        host.session.animFetcher = testFetcher

        val set = AoSet(
            id = "main",
            name = "Main AO",
            slots = mapOf(AoSlot.STAND to listOf(AoAnimEntry(UUID.randomUUID(), standId, "Stand 1"))),
            yieldToHudAo = true,
        )
        host.updateAoProfile { AoProfile(enabled = true, activeSetId = "main", sets = listOf(set)) }

        CapturingUdpSim().use { sim ->
            val (circuit, agentId) = attachConnectedSession(host, sim, testScope)
            try {
                host.session.scene.putObject(
                    SimObject(
                        localId = 30L,
                        fullId = collarObjId,
                        parentId = 1L,
                        attachmentPoint = 1, // Chest
                    ),
                )
                host.session.scene.putObject(
                    SimObject(
                        localId = 31L,
                        fullId = bentoHandObjId,
                        parentId = 1L,
                        attachmentPoint = 6, // Right Hand
                    ),
                )

                awaitCondition(host, sim, { "initial AO stand starts (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations})" }) {
                    host.aoRuntime.value.playingAssetId == standId
                }

                // Deliver Bento hand animation while uncached -> must not yield before or after decode.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(bentoAnimId),
                    sources = listOf(bentoHandObjId),
                )
                host.evaluateAoNowInternal(allowManualStopRestart = false)
                assertFalse(host.aoRuntime.value.yieldedToHudAo)

                // Deliver body-attachment posture animation while uncached -> initially not yielded,
                // then automatically re-evaluates and yields once async decode completes.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(bentoAnimId, postureAnimId),
                    sources = listOf(bentoHandObjId, collarObjId),
                )
                host.evaluateAoNowInternal(allowManualStopRestart = false)
                assertFalse("Uncached body anim must not block or prematurely yield", host.aoRuntime.value.yieldedToHudAo)

                val _ = releaseDecodeGate.complete(Unit)
                awaitCondition(host, sim, { "Body-attachment AO yields after async decode finishes (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations}, peek=${testFetcher.peek(postureAnimId)}, failure=${testFetcher.failure(postureAnimId)})" }) {
                    host.aoRuntime.value.yieldedToHudAo &&
                        host.aoRuntime.value.externalAoConflictKind == ExternalAoConflictKind.BODY_ATTACHMENT &&
                        host.aoRuntime.value.playingAssetId == null &&
                        sim.agentAnimations.any { it == listOf(standId to false) }
                }

                // Removing the collar AO while keeping Bento hands resumes Client AO.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(bentoAnimId),
                    sources = listOf(bentoHandObjId),
                )
                awaitCondition(host, sim, { "Bento-only animation does not suppress Client AO after collar stops (runtime=${host.aoRuntime.value}, packets=${sim.agentAnimations})" }) {
                    !host.aoRuntime.value.yieldedToHudAo &&
                        host.aoRuntime.value.externalAoConflictKind == null &&
                        host.aoRuntime.value.playingAssetId == standId
                }
            } finally {
                circuit.close()
            }
        }
    }

    @Test
    fun uncachedHudAnimReEvaluatesAfterDecodeForPostureAndIgnoresBento() = runBlocking {
        val host = createHost("hud_decode")
        val standId = UUID.randomUUID()
        val hudPostureAnimId = UUID.randomUUID()
        val hudBentoAnimId = UUID.randomUUID()
        val bentoHudObjId = UUID.randomUUID()
        val aoHudObjId = UUID.randomUUID()

        val releaseDecodeGate = CompletableDeferred<Unit>()
        val animPayloads = mapOf(
            hudPostureAnimId.toString() to buildV01AnimBytes("mPelvis", "mTorso"),
            hudBentoAnimId.toString() to buildV01AnimBytes("mFaceLipUpperCenter", "mHandIndex1Left"),
        )
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                releaseDecodeGate.await()
                val animId = url.substringAfter("animation_id=").substringBefore('&')
                val bytes = animPayloads[animId] ?: return HttpResponse(404, ByteArray(0), emptyMap())
                return HttpResponse(200, bytes, emptyMap())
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

        val testScope = liveIoTestScope().also { createdScopes += it }
        val testFetcher = AnimFetcher(
            http = fakeHttp,
            scope = testScope,
            capability = { "https://sim.example.test/cap/anim" },
        )
        host.session.animFetcher = testFetcher

        val set = AoSet(
            id = "main",
            name = "Main AO",
            slots = mapOf(AoSlot.STAND to listOf(AoAnimEntry(UUID.randomUUID(), standId, "Stand 1"))),
            yieldToHudAo = true,
        )
        host.updateAoProfile { AoProfile(enabled = true, activeSetId = "main", sets = listOf(set)) }

        CapturingUdpSim().use { sim ->
            val (circuit, agentId) = attachConnectedSession(host, sim, testScope)
            try {
                host.session.scene.putObject(
                    SimObject(
                        localId = 40L,
                        fullId = bentoHudObjId,
                        parentId = 1L,
                        attachmentPoint = app.linkpoint.core.scene.AttachmentPoint.HUD_TOP_RIGHT,
                    ),
                )
                host.session.scene.putObject(
                    SimObject(
                        localId = 41L,
                        fullId = aoHudObjId,
                        parentId = 1L,
                        attachmentPoint = app.linkpoint.core.scene.AttachmentPoint.HUD_BOTTOM_RIGHT,
                    ),
                )

                awaitCondition(host, sim, { "initial AO stand starts (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId
                }

                // Deliver HUD Bento animation while uncached -> must not yield before or after decode.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(AvatarAnimations.STAND_ID, standId, hudBentoAnimId),
                    sources = listOf(bentoHudObjId),
                )
                host.evaluateAoNowInternal(allowManualStopRestart = false)
                assertFalse(host.aoRuntime.value.yieldedToHudAo)

                // Deliver HUD posture animation while uncached -> initially not yielded,
                // then automatically re-evaluates and yields HUD once async decode completes.
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(AvatarAnimations.STAND_ID, hudBentoAnimId, hudPostureAnimId),
                    sources = listOf(bentoHudObjId, aoHudObjId),
                )
                host.evaluateAoNowInternal(allowManualStopRestart = false)
                assertFalse("Uncached HUD anim must not block or prematurely yield", host.aoRuntime.value.yieldedToHudAo)

                val _ = releaseDecodeGate.complete(Unit)
                awaitCondition(host, sim, { "HUD AO yields after async decode finishes (runtime=${host.aoRuntime.value}, peek=${testFetcher.peek(hudPostureAnimId)})" }) {
                    host.aoRuntime.value.yieldedToHudAo &&
                        host.aoRuntime.value.externalAoConflictKind == ExternalAoConflictKind.HUD &&
                        host.aoRuntime.value.playingAssetId == null &&
                        sim.agentAnimations.any { it == listOf(standId to false) }
                }
            } finally {
                circuit.close()
            }
        }
    }

    @Test
    fun slotCycleSchedulerStaysPausedWhenYieldedToServerOrBodyAo() = runTest {
        val stateFlow = MutableStateFlow(ConnectionState.CONNECTED)
        val powerFlow = MutableStateFlow(BackgroundPowerProfile.FOREGROUND)
        val set = AoSet(
            id = "main",
            name = "Main AO",
            slots = mapOf(
                AoSlot.STAND to listOf(
                    AoAnimEntry(UUID.randomUUID(), UUID.randomUUID(), "Stand 1"),
                    AoAnimEntry(UUID.randomUUID(), UUID.randomUUID(), "Stand 2"),
                ),
            ),
            standCycleSeconds = 10,
            yieldToHudAo = true,
        )
        val profileFlow = MutableStateFlow(AoProfile(enabled = true, activeSetId = "main", sets = listOf(set)))
        val locoFlow = MutableStateFlow(AoLocomotionState())
        val runtimeFlow = MutableStateFlow(
            AoRuntimeState(
                enabled = true,
                hudAoConflictDetected = true,
                yieldedToHudAo = true,
                externalAoConflictKind = ExternalAoConflictKind.SERVER_OVERRIDE,
            ),
        )

        var cycleCount = 0
        val job = launch {
            runAoSlotCycleScheduler(
                connectionState = stateFlow,
                powerProfile = powerFlow,
                aoProfile = profileFlow,
                locomotion = locoFlow,
                aoRuntime = runtimeFlow,
                remainingDelayMs = { _, _ -> 10L },
                onCycle = { cycleCount++ },
            )
        }
        try {
            advanceTimeBy(80L)
            runCurrent()
            assertEquals("Scheduler must stay paused when yielded to SERVER_OVERRIDE", 0, cycleCount)

            runtimeFlow.value = runtimeFlow.value.copy(
                externalAoConflictKind = ExternalAoConflictKind.BODY_ATTACHMENT,
            )
            advanceTimeBy(80L)
            runCurrent()
            assertEquals("Scheduler must stay paused when yielded to BODY_ATTACHMENT", 0, cycleCount)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun bentoHudOnScriptedFurnitureWithAlwaysSitOverridePlaysClientSitWithoutConflictBanner() = runBlocking {
        val host = createHost("bento_furniture_always_sit")
        val standId = UUID.randomUUID()
        val sitId = UUID.randomUUID()
        val bentoFaceAnimId = UUID.randomUUID()
        val chairSitAnimId = UUID.randomUUID()
        val bentoHudObjId = UUID.randomUUID()
        val chairObjId = UUID.randomUUID()

        val animPayloads = mapOf(
            bentoFaceAnimId.toString() to buildV01AnimBytes("mFaceLipUpperCenter", "mHandIndex1Left"),
            chairSitAnimId.toString() to buildV01AnimBytes("mPelvis", "mTorso"),
        )
        val fakeHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val animId = url.substringAfter("animation_id=").substringBefore('&')
                val bytes = animPayloads[animId] ?: return HttpResponse(404, ByteArray(0), emptyMap())
                return HttpResponse(200, bytes, emptyMap())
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

        val testScope = liveIoTestScope().also { createdScopes += it }
        val testFetcher = AnimFetcher(
            http = fakeHttp,
            scope = testScope,
            capability = { "https://sim.example.test/cap/anim" },
        )
        host.session.animFetcher = testFetcher

        val set = AoSet(
            id = "main",
            name = "Main AO",
            slots = mapOf(
                AoSlot.STAND to listOf(AoAnimEntry(UUID.randomUUID(), standId, "Stand 1")),
                AoSlot.SIT to listOf(AoAnimEntry(UUID.randomUUID(), sitId, "Sit 1")),
            ),
            yieldToHudAo = true,
            sitOverrideMode = AoSitOverrideMode.ALWAYS,
        )
        host.updateAoProfile { AoProfile(enabled = true, activeSetId = "main", sets = listOf(set)) }

        CapturingUdpSim().use { sim ->
            val (circuit, agentId) = attachConnectedSession(host, sim, testScope)
            try {
                host.session.scene.putObject(
                    SimObject(
                        localId = 40L,
                        fullId = bentoHudObjId,
                        parentId = 1L,
                        attachmentPoint = app.linkpoint.core.scene.AttachmentPoint.HUD_TOP_LEFT,
                    ),
                )
                host.session.scene.putObject(
                    SimObject(
                        localId = 50L,
                        fullId = chairObjId,
                        parentId = 0L,
                    ),
                )

                awaitCondition(host, sim, { "initial AO stand starts (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == standId
                }

                // Pre-decode animations and start Bento HUD facial animation.
                val _ = testFetcher.request(bentoFaceAnimId)!!.await()
                val _ = testFetcher.request(chairSitAnimId)!!.await()
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(AvatarAnimations.STAND_ID, standId, bentoFaceAnimId),
                    sources = listOf(bentoHudObjId),
                )
                host.evaluateAoNowInternal(allowManualStopRestart = false)
                assertFalse(host.aoRuntime.value.externalAoConflictDetected)

                // Sit on scripted chair: parent avatar to chair and deliver chair sit posture animation.
                host.session.scene.putObject(
                    SimObject(
                        localId = 1L,
                        fullId = agentId,
                        parentId = 50L,
                        pcode = PCode.AVATAR,
                    ),
                )
                deliverAvatarAnimation(
                    host = host,
                    avatarId = agentId,
                    animations = listOf(AvatarAnimations.STAND_ID, bentoFaceAnimId, chairSitAnimId),
                    sources = listOf(bentoHudObjId, chairObjId),
                )

                awaitCondition(host, sim, { "Client AO plays SIT clip without Bento conflict banner (runtime=${host.aoRuntime.value})" }) {
                    host.aoRuntime.value.playingAssetId == sitId &&
                        !host.aoRuntime.value.yieldedToHudAo &&
                        !host.aoRuntime.value.externalAoConflictDetected &&
                        host.aoRuntime.value.externalAoConflictKind == null &&
                        sim.agentAnimations.any { updates -> updates.any { it == (sitId to true) } }
                }
            } finally {
                circuit.close()
            }
        }
    }
}
