package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

class HoverHeightHandoffSyncTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun testLogin(sim: FakeSim, seedCapability: String): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 91,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedCapability,
        firstName = "Hover",
        lastName = "Handoff",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        inventorySkeleton = emptyList(),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun decodeAgentSetAppearance(body: ByteArray): Triple<ByteArray, ByteArray, Float> {
        val r = WireReader(body)
        r.uuid() // AgentID
        r.uuid() // SessionID
        r.u32() // SerialNum
        r.vec3() // Size
        val wearableCount = r.u8()
        repeat(wearableCount) {
            r.uuid()
            r.u8()
        }
        val teBytes = r.bin2()
        val vpCount = r.u8()
        val vp = ByteArray(vpCount) { r.u8().toByte() }
        val hover = r.vec3()
        return Triple(teBytes, vp, hover[2])
    }

    private fun buildTeleportFinishPacket(agentId: UUID, targetPort: Int, regionX: Long, regionY: Long, seedCap: String): Outgoing {
        val loopback = byteArrayOf(127, 0, 0, 1)
        val body = WireWriter()
            .uuid(agentId)
            .u32(0)
            .bytes(loopback)
            .u8((targetPort ushr 8) and 0xFF)
            .u8(targetPort and 0xFF)
            .u64((regionX * 256L shl 32) or (regionY * 256L))
            .str2(seedCap)
            .u8(13)
            .u32(0)
            .toByteArray()
        return Outgoing(Msg.TeleportFinish, body, true)
    }

    @Test
    fun setLocalHoverHeightAwaitsSettledCapabilitiesAndPostsVerbatimAgentPreferencesWithoutLegacyFallback() = runBlocking {
        val sim = FakeSim()
        val releaseSeedCaps = CompletableDeferred<Unit>()
        val seedRequested = CompletableDeferred<Unit>()
        val postSignal = TestSignal()
        val postedCalls = CopyOnWriteArrayList<Pair<String, String>>()
        // Deliberately use http:// to verify server-issued capability URLs are preserved verbatim.
        val agentPrefsUrl = "http://opensim.test:9000/caps/agent_prefs_region_a"
        val http = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val text = body.toString(Charsets.UTF_8)
                if (url == "http://opensim.test:9000/seed") {
                    val _ = seedRequested.complete(Unit)
                    releaseSeedCaps.await()
                    return HttpResponse(200, Llsd.toXml(mapOf("AgentPreferences" to agentPrefsUrl)).toByteArray())
                }
                postedCalls += url to text
                postSignal.signal()
                return HttpResponse(200, Llsd.toXml(mapOf("hover_height" to 0.42)).toByteArray())
            }

            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(200, ByteArray(0))
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val openSimPolicy = EndpointPolicy.forGrid(
            allowsLocal = true,
            allowCleartextCaps = true,
        )
        val session = createTestViewerSession(http, scope, endpointPolicy = openSimPolicy)
        try {
            session.connect(testLogin(sim, seedCapability = "http://opensim.test:9000/seed"))
            seedRequested.await()
            assertFalse("Capabilities must still be unsettled before seed response", session.capabilitiesSettled.value)

            // Adjust hover height while capabilities are still resolving.
            session.setLocalHoverHeight(0.42f, syncToGrid = true)
            assertEquals(
                "Local preview hover height must update synchronously",
                0.42f,
                session.scene.avatarAppearance(sim.agent)!!.hoverHeight.z,
                1e-4f,
            )

            val hoverJob = session.hoverPreferencesJob
            assertNotNull("Expected hoverPreferencesJob awaiting settled capabilities", hoverJob)
            yield()
            assertTrue("Hover job must stay suspended until capabilities settle", hoverJob!!.isActive)
            assertTrue(
                "Hover sync must not send legacy AgentSetAppearance while capabilities are unsettled",
                sim.packets.none { it.first == Msg.AgentSetAppearance },
            )
            assertTrue("No AgentPreferences POST should happen before seed caps resolve", postedCalls.isEmpty())

            // Release seed capabilities; hover sync should resume and POST verbatim to AgentPreferences.
            val _ = releaseSeedCaps.complete(Unit)
            postSignal.awaitCondition(timeoutMs = 5_000L, what = "AgentPreferences POST after caps settle") {
                postedCalls.any { it.first == agentPrefsUrl }
            }
            hoverJob.join()
            val prefCall = postedCalls.lastOrNull { it.first == agentPrefsUrl }
            assertNotNull("Expected verbatim POST to $agentPrefsUrl", prefCall)
            val parsed = Llsd.parseXml(prefCall!!.second).asLlsdMap()
            assertEquals(0.42, (parsed!!["hover_height"] as Number).toDouble(), 1e-4)
            assertTrue(
                "SSA grid hover sync must never send AgentSetAppearance",
                sim.packets.none { it.first == Msg.AgentSetAppearance },
            )
        } finally {
            session.logout()
            sim.close()
            scope.cancel()
        }
    }

    @Test
    fun enterSimulatorCancelsInFlightHoverPreferencesJobAndNeverPostsToDepartedRegion() = runBlocking {
        val sim1 = FakeSim(regionName = "DepartedRegion", gridX = 1000, gridY = 1001)
        val sim2 = FakeSim(regionName = "ArrivalRegion", gridX = 2000, gridY = 2001, agent = sim1.agent)
        val regionAPrefStarted = CompletableDeferred<Unit>()
        val regionAPrefCancelled = AtomicBoolean(false)
        val regionAPrefCompleted = AtomicBoolean(false)
        val releaseRegionAPref = CompletableDeferred<Unit>()
        val postedAfterHandoff = CopyOnWriteArrayList<String>()

        val http = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                "https://sim1.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("AgentPreferences" to "https://sim1.test/agent_prefs")).toByteArray(),
                )

                "https://sim2.test/seed" -> HttpResponse(
                    200,
                    Llsd.toXml(mapOf("AgentPreferences" to "https://sim2.test/agent_prefs")).toByteArray(),
                )

                "https://sim1.test/agent_prefs" -> {
                    val _ = regionAPrefStarted.complete(Unit)
                    try {
                        releaseRegionAPref.await()
                        regionAPrefCompleted.set(true)
                        HttpResponse(200, ByteArray(0))
                    } catch (e: CancellationException) {
                        regionAPrefCancelled.set(true)
                        throw e
                    }
                }

                else -> {
                    postedAfterHandoff += url
                    HttpResponse(200, ByteArray(0))
                }
            }

            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(200, ByteArray(0))
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            session.connect(testLogin(sim1, seedCapability = "https://sim1.test/seed"))
            val _ = session.capabilities.awaitState(timeoutMs = 5_000L, what = "Region A AgentPreferences cap") {
                it["AgentPreferences"] == "https://sim1.test/agent_prefs"
            }

            val genBefore = session.hoverSyncRegionGeneration.value
            session.setLocalHoverHeight(0.65f, syncToGrid = true)
            regionAPrefStarted.await()
            val inFlightJob = session.hoverPreferencesJob
            assertNotNull("Expected active hoverPreferencesJob before handoff", inFlightJob)

            // Trigger region handoff via TeleportFinish -> enterSimulator while Region A POST is in flight.
            sim1.inject(
                buildTeleportFinishPacket(
                    agentId = sim1.agent,
                    targetPort = sim2.socket.localPort,
                    regionX = 2000L,
                    regionY = 2001L,
                    seedCap = "https://sim2.test/seed",
                ),
            )

            val _ = session.hoverSyncRegionGeneration.awaitState(timeoutMs = 5_000L, what = "hoverSyncRegionGeneration increment") {
                it > genBefore
            }
            val _ = session.capabilities.awaitState(timeoutMs = 5_000L, what = "Region B AgentPreferences cap") {
                it["AgentPreferences"] == "https://sim2.test/agent_prefs"
            }

            // Release the departed request gate in case cancellation failed and join the job deterministically.
            val _ = releaseRegionAPref.complete(Unit)
            inFlightJob!!.join()

            assertTrue("enterSimulator must cancel in-flight hoverPreferencesJob", regionAPrefCancelled.get())
            assertFalse("Departed-region AgentPreferences POST must not complete", regionAPrefCompleted.get())
            assertNull("hoverPreferencesJob must be cleared after region handoff", session.hoverPreferencesJob)
            assertTrue("No stale hover POST should be sent to Region B", postedAfterHandoff.isEmpty())
            assertTrue("No AgentSetAppearance should be sent to Region A", sim1.packets.none { it.first == Msg.AgentSetAppearance })
            assertTrue("No AgentSetAppearance should be sent to Region B", sim2.packets.none { it.first == Msg.AgentSetAppearance })
        } finally {
            val _ = releaseRegionAPref.complete(Unit)
            session.logout()
            sim1.close()
            sim2.close()
            scope.cancel()
        }
    }

    @Test
    fun nonSsaHoverSyncDefersUntilSelfAppearancePopulatedWithoutSendingDefaults() = runBlocking {
        val sim = FakeSim()
        val http = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = when (url) {
                // Non-SSA region: no AgentPreferences capability.
                "https://legacy.test/seed" -> HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())

                else -> HttpResponse(200, ByteArray(0))
            }

            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(200, ByteArray(0))
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            session.connect(testLogin(sim, seedCapability = "https://legacy.test/seed"))
            val _ = session.capabilitiesSettled.awaitState(timeoutMs = 5_000L, what = "legacy caps settled") { it }
            assertNull(session.capabilities.value["AgentPreferences"])
            assertNull("Self appearance must initially be absent", session.scene.avatarAppearance(sim.agent))

            // Adjust hover height while self appearance has not arrived yet.
            session.setLocalHoverHeight(0.35f, syncToGrid = true)
            assertEquals(
                "Local hover preview must update immediately even when legacy sync is deferred",
                0.35f,
                session.scene.avatarAppearance(sim.agent)!!.hoverHeight.z,
                1e-4f,
            )

            // Must NOT transmit AgentSetAppearance with VisualParams.defaultParams() / IMG_DEFAULT_AVATAR.
            val deferredJob = session.hoverPreferencesJob
            assertNotNull("Expected deferred legacy hover job while self appearance is absent", deferredJob)
            yield()
            assertTrue("Legacy hover job must remain suspended awaiting self appearance", deferredJob!!.isActive)
            assertTrue(
                "Legacy hover sync must wait for populated self appearance instead of sending defaults",
                sim.packets.none { it.first == Msg.AgentSetAppearance },
            )

            // Now deliver real self AvatarAppearance with custom shape and texture.
            val customTexId = UUID.randomUUID()
            val customTeBytes = TextureEntry(
                FaceAppearance(customTexId, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                emptyMap(),
            ).serialize()
            val customParams = VisualParams.defaultParams().also {
                it[VisualParams.IDX_HEIGHT] = 213.toByte()
            }
            val _ = session.scene.applyAvatarAppearance(
                avatarId = sim.agent,
                textureEntryBytes = customTeBytes,
                visualParams = customParams,
                appearanceVersion = 2,
                cofVersion = 2,
                hoverHeight = Vec3(0f, 0f, 0.35f),
            )

            sim.awaitCondition(timeoutMs = 5_000L, what = "deferred legacy AgentSetAppearance") { s ->
                s.packets.any { it.first == Msg.AgentSetAppearance }
            }
            deferredJob.join()
            val pkt = sim.packets.last { it.first == Msg.AgentSetAppearance }
            val (sentTeBytes, sentVp, sentHoverZ) = decodeAgentSetAppearance(pkt.second)
            assertEquals("Deferred AgentSetAppearance must preserve real shape height", 213, sentVp[VisualParams.IDX_HEIGHT].toInt() and 0xFF)
            assertEquals("Deferred AgentSetAppearance must preserve real texture", customTexId, TextureEntry.parse(sentTeBytes)!!.default.textureId)
            assertEquals("Deferred AgentSetAppearance must carry requested hover height", 0.35f, sentHoverZ, 1e-4f)
        } finally {
            session.logout()
            sim.close()
            scope.cancel()
        }
    }

    @Test
    fun nonSsaDeferredHoverSyncAbortsWhenRegionTransitionsBeforeAppearanceArrives() = runBlocking {
        val sim1 = FakeSim(regionName = "LegacyA", gridX = 1000, gridY = 1001)
        val sim2 = FakeSim(regionName = "LegacyB", gridX = 2000, gridY = 2001, agent = sim1.agent)
        val http = object : Http {
            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())

            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(200, ByteArray(0))
        }

        val scope = CoroutineScope(coroutineContext + SupervisorJob())
        val session = createTestViewerSession(http, scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
        try {
            session.connect(testLogin(sim1, seedCapability = "https://legacy1.test/seed"))
            val _ = session.capabilitiesSettled.awaitState(timeoutMs = 5_000L, what = "LegacyA caps settled") { it }

            // Start a deferred legacy hover sync on LegacyA (no self appearance yet).
            val genBefore = session.hoverSyncRegionGeneration.value
            session.setLocalHoverHeight(0.75f, syncToGrid = true)
            val deferredJob = session.hoverPreferencesJob
            assertNotNull("Expected deferred legacy hover job on LegacyA", deferredJob)
            yield()
            assertTrue(deferredJob!!.isActive)
            assertTrue(sim1.packets.none { it.first == Msg.AgentSetAppearance })

            // Transition to LegacyB before self appearance ever arrives on LegacyA.
            sim1.inject(
                buildTeleportFinishPacket(
                    agentId = sim1.agent,
                    targetPort = sim2.socket.localPort,
                    regionX = 2000L,
                    regionY = 2001L,
                    seedCap = "https://legacy2.test/seed",
                ),
            )
            val _ = session.hoverSyncRegionGeneration.awaitState(timeoutMs = 5_000L, what = "region generation advanced") {
                it > genBefore
            }
            val _ = session.region.awaitState(timeoutMs = 5_000L, what = "arrived in LegacyB") {
                it?.name == "LegacyB"
            }
            deferredJob.join()
            assertTrue("Deferred legacy hover job must be cancelled on region transition", deferredJob.isCancelled)

            // Now self appearance arrives in LegacyB; the superseded LegacyA hover job must NOT send AgentSetAppearance.
            val _ = session.scene.applyAvatarAppearance(
                avatarId = sim1.agent,
                textureEntryBytes = ByteArray(0),
                visualParams = VisualParams.defaultParams(),
                appearanceVersion = 1,
                cofVersion = 1,
                hoverHeight = Vec3.ZERO,
            )
            yield()
            assertTrue("Superseded LegacyA hover job must not send to LegacyA", sim1.packets.none { it.first == Msg.AgentSetAppearance })
            assertTrue("Superseded LegacyA hover job must not send to LegacyB", sim2.packets.none { it.first == Msg.AgentSetAppearance })
        } finally {
            session.logout()
            sim1.close()
            sim2.close()
            scope.cancel()
        }
    }
}
