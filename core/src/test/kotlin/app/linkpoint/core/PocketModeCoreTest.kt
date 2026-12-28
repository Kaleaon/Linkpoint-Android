package app.linkpoint.core

import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TextureMemoryTier
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.scene.MeshFetcher
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

class PocketModeCoreTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun solidJ2k(size: Int): ByteArray {
        val rgb = ByteArray(size * size * 3) { 0x55 }
        return J2kEncoder.encodeCodestream(rgb, size, size, components = 3)
    }

    private fun loginResult(sim: FakeSim, seedCap: String = "") = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 107,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedCap,
        firstName = "Pocket",
        lastName = "Commuter",
        regionX = sim.gridX * 256,
        regionY = sim.gridY * 256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun decodeThrottleBps(body: ByteArray): List<Float> {
        val r = WireReader(body)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val _ = r.u32() // CircuitCode
        val _ = r.u32() // GenCounter
        val raw = r.bin1()
        val tr = WireReader(raw)
        return List(7) { tr.f32() }
    }

    private fun decodeAgentUpdateFarMeters(body: ByteArray): Float {
        val r = WireReader(body)
        val _ = r.uuid() // AgentID
        val _ = r.uuid() // SessionID
        val _ = r.vec3() // BodyRotation
        val _ = r.vec3() // HeadRotation
        val _ = r.u8() // State
        val _ = r.vec3() // CameraCenter
        val _ = r.vec3() // CameraAtAxis
        val _ = r.vec3() // CameraLeftAxis
        val _ = r.vec3() // CameraUpAxis
        return r.f32() // Far
    }

    @Test
    fun backgroundPowerProfileForStateResolvesForegroundPocketAndBackgroundPrecedence() {
        assertEquals(BackgroundPowerProfile.FOREGROUND, BackgroundPowerProfile.forState(agentPaused = false, pocketModeEnabled = false))
        assertEquals(BackgroundPowerProfile.POCKET_MODE, BackgroundPowerProfile.forState(agentPaused = false, pocketModeEnabled = true))
        assertEquals(BackgroundPowerProfile.BACKGROUND_PAUSED, BackgroundPowerProfile.forState(agentPaused = true, pocketModeEnabled = false))
        assertEquals(BackgroundPowerProfile.BACKGROUND_PAUSED, BackgroundPowerProfile.forState(agentPaused = true, pocketModeEnabled = true))

        val pocket = BackgroundPowerProfile.POCKET_MODE
        assertFalse("Pocket mode in foreground must not mark agent as background-paused", pocket.isBackgroundPaused)
        assertEquals(Messages.BACKGROUND_THROTTLE, pocket.throttleBps)
        assertEquals(BackgroundPowerProfile.BACKGROUND_MAX_FAR_METERS, pocket.maxFarMeters)
        assertFalse(pocket.avatarPrefetchEnabled)
        assertFalse(pocket.aoStandCycleEnabled)
        assertTrue("Pocket mode must keep spatial audio / voice ticking active", pocket.spatialAudioTickEnabled)
        assertEquals(BackgroundPowerProfile.POCKET_IDLE_AGENT_UPDATE_INTERVAL_MS, pocket.idleAgentUpdateIntervalMs)
        assertEquals(BackgroundPowerProfile.BACKGROUND_MAX_FAR_METERS, pocket.clampFarMeters(256f), 0.001f)
    }

    @Test
    fun viewerSessionPocketModeThrottlesClampsFarClearsCameraPoseAndSurvivesBackgroundRoundTrip(): Unit = runBlocking {
        FakeSim("PocketModeSim", 1000, 1002).use { sim ->
            val fakeMono = FakeMonotonicClock(5_000L)
            val queues = ScriptedEventQueues()
            val seedUrl = "https://caps.test/pocket/seed"
            val eqUrl = "https://caps.test/pocket/eq"
            val http = FakeHttp { url, _ ->
                when (url) {
                    seedUrl -> HttpResponse(200, Llsd.toXml(mapOf("EventQueueGet" to eqUrl)).toByteArray())
                    eqUrl -> queues.queue("pocket").pollResponse()
                    else -> HttpResponse(404, ByteArray(0))
                }
            }
            val executor = Executors.newCachedThreadPool()
            val dispatcher = executor.asCoroutineDispatcher()
            val sc = CoroutineScope(SupervisorJob() + dispatcher)
            val session = ViewerSession(
                http = http,
                scope = sc,
                monotonicClock = fakeMono::get,
                backgroundPauseDelayMs = 10_000L,
                backgroundPauseDelay = fakeMono::awaitDelay,
                foregroundIdleUpdateIntervalMs = 1_000L,
                backgroundIdleUpdateIntervalMs = 2_000L,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                logoutTimeoutMs = DEFAULT_TEST_LOGOUT_TIMEOUT_MS,
            )
            try {
                session.connect(loginResult(sim, seedUrl))
                assertEquals(ConnectionState.CONNECTED, session.state.value)
                assertFalse(session.pocketModeEnabled.value)
                assertEquals(BackgroundPowerProfile.FOREGROUND, session.powerProfile.value)

                session.updateDrawDistance(256f)
                session.updateCameraPose(
                    eye = Vec3(128f, 124f, 30f),
                    center = Vec3(128f, 128f, 30f),
                    up = Vec3(0f, 0f, 1f),
                )

                sim.packets.clear()
                sim.agentUpdates.clear()

                // 1. Enable Pocket Mode while in foreground -> POCKET_MODE profile, lowered throttle, clamped Far.
                session.setPocketModeEnabled(true)
                assertTrue(session.pocketModeEnabled.value)
                assertFalse(session.agentPaused.value)
                assertEquals(BackgroundPowerProfile.POCKET_MODE, session.powerProfile.value)
                assertEquals(256f, session.configuredDrawDistanceMeters, 0.01f)

                val pocketThrottle = sim.awaitState(what = "pocket mode BACKGROUND_THROTTLE") { s ->
                    s.packets
                        .filter { it.first == Msg.AgentThrottle }
                        .map { decodeThrottleBps(it.second) }
                        .lastOrNull { it == Messages.BACKGROUND_THROTTLE }
                }
                assertEquals(Messages.BACKGROUND_THROTTLE, pocketThrottle)

                val pocketFar = sim.awaitState(what = "pocket mode clamped Far") { s ->
                    s.agentUpdates
                        .map(::decodeAgentUpdateFarMeters)
                        .lastOrNull { abs(it - BackgroundPowerProfile.BACKGROUND_MAX_FAR_METERS) < 0.1f }
                }
                assertEquals(BackgroundPowerProfile.BACKGROUND_MAX_FAR_METERS, pocketFar, 0.1f)

                // 2. OS background pause -> BACKGROUND_PAUSED while preserving pocketModeEnabled = true.
                session.setForeground(false)
                fakeMono.awaitWaiter()
                fakeMono.advanceBy(10_000L)
                val _ = session.powerProfile.awaitState(what = "background paused profile") { it.isBackgroundPaused }
                assertTrue("Pocket mode flag must persist through OS background pause", session.pocketModeEnabled.value)
                assertEquals(BackgroundPowerProfile.BACKGROUND_PAUSED, session.powerProfile.value)

                // 3. Return to OS foreground -> stays in POCKET_MODE instead of restoring FOREGROUND.
                sim.packets.clear()
                sim.agentUpdates.clear()
                session.setForeground(true)
                val _ = session.powerProfile.awaitState(what = "foreground pocket profile") { !it.isBackgroundPaused }
                assertTrue(session.pocketModeEnabled.value)
                assertEquals(BackgroundPowerProfile.POCKET_MODE, session.powerProfile.value)

                // 4. Disable Pocket Mode -> restores FOREGROUND profile, DEFAULT_THROTTLE, and 256m draw distance.
                sim.packets.clear()
                sim.agentUpdates.clear()
                session.setPocketModeEnabled(false)
                assertFalse(session.pocketModeEnabled.value)
                assertEquals(BackgroundPowerProfile.FOREGROUND, session.powerProfile.value)

                val resumedThrottle = sim.awaitState(what = "foreground DEFAULT_THROTTLE on pocket exit") { s ->
                    s.packets
                        .filter { it.first == Msg.AgentThrottle }
                        .map { decodeThrottleBps(it.second) }
                        .lastOrNull { it == Messages.DEFAULT_THROTTLE }
                }
                assertEquals(Messages.DEFAULT_THROTTLE, resumedThrottle)

                val resumedFar = sim.awaitState(what = "foreground 256m Far on pocket exit") { s ->
                    s.agentUpdates
                        .map(::decodeAgentUpdateFarMeters)
                        .lastOrNull { abs(it - 256f) < 0.1f }
                }
                assertEquals(256f, resumedFar, 0.1f)
            } finally {
                session.logout()
                sc.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun textureFetcherSceneFetchPauseBlocksDownloadsPreservesVerbatimHttpUrlAndResumesCleanly(): Unit = runBlocking {
        val executor = Executors.newCachedThreadPool()
        val dispatcher = executor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val j2k32 = solidJ2k(32)
            val requestedUrls = CopyOnWriteArrayList<String>()
            val httpCalls = AtomicInteger(0)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    httpCalls.incrementAndGet()
                    requestedUrls.add(url)
                    return HttpResponse(200, j2k32)
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }

            // Use an http:// capability URL (e.g. OpenSim) to verify verbatim preservation without https:// rewrite.
            val httpCapUrl = "http://sim.opensim.test:9000/CAPS/GetTexture"
            val fetcher = TextureFetcher.forMemoryTier(
                tier = TextureMemoryTier.STANDARD,
                http = http,
                scope = scope,
                capability = { httpCapUrl },
                generateCpuMipChain = false,
            )

            val texId = UUID.randomUUID()
            fetcher.setSceneFetchPaused(true)
            assertTrue(fetcher.sceneFetchPaused)
            assertFalse("request() must decline new fetches while scene fetch is paused", fetcher.request(texId))
            assertFalse("requestMip() must decline new mip fetches while scene fetch is paused", fetcher.requestMip(texId, 32))
            scope.awaitIdle(timeoutMs = 2_000L, what = "paused texture fetcher")
            assertEquals("Paused texture fetcher must issue zero HTTP requests", 0, httpCalls.get())
            assertNull(fetcher.peek(texId))

            // Unpause: same asset ID must not be poisoned by a failure tombstone and must fetch via verbatim http:// URL.
            fetcher.setSceneFetchPaused(false)
            assertFalse(fetcher.sceneFetchPaused)
            assertTrue("request() must succeed after unpausing", fetcher.request(texId))
            scope.awaitIdle(timeoutMs = 5_000L, what = "resumed texture fetch")
            assertNotNull("Texture must be cached after unpausing", fetcher.peek(texId))
            assertEquals(1, httpCalls.get())
            assertEquals(
                "Capability URL must be used verbatim without http->https rewriting",
                "$httpCapUrl?texture_id=$texId",
                requestedUrls.single(),
            )
        } finally {
            scope.cancel()
            dispatcher.close()
        }
    }

    @Test
    fun meshFetcherSceneFetchPauseBlocksDownloadsPreservesVerbatimHttpUrlAndResumesCleanly(): Unit = runBlocking {
        val executor = Executors.newCachedThreadPool()
        val dispatcher = executor.asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        try {
            val requestedUrls = CopyOnWriteArrayList<String>()
            val httpCalls = AtomicInteger(0)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    httpCalls.incrementAndGet()
                    requestedUrls.add(url)
                    // Return 404 after unpause just to confirm the HTTP request was actually dispatched verbatim.
                    return HttpResponse(404, ByteArray(0))
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))
            }

            val httpCapUrl = "http://sim.opensim.test:9000/CAPS/GetMesh2"
            val fetcher = MeshFetcher(
                http = http,
                scope = scope,
                capability = { httpCapUrl },
            )

            val meshId = UUID.randomUUID()
            fetcher.setSceneFetchPaused(true)
            assertTrue(fetcher.sceneFetchPaused)
            val _ = fetcher.request(meshId)
            scope.awaitIdle(timeoutMs = 2_000L, what = "paused mesh fetcher")
            assertEquals("Paused mesh fetcher must issue zero HTTP requests", 0, httpCalls.get())

            // Unpause: the previously paused meshId must not have a failure tombstone blocking its download.
            fetcher.setSceneFetchPaused(false)
            assertFalse(fetcher.sceneFetchPaused)
            val _ = fetcher.request(meshId)
            scope.awaitIdle(timeoutMs = 5_000L, what = "resumed mesh fetch")
            assertEquals("Resumed mesh fetcher must dispatch HTTP download once", 1, httpCalls.get())
            assertEquals(
                "Mesh capability URL must be used verbatim without http->https rewriting",
                "$httpCapUrl?mesh_id=$meshId",
                requestedUrls.single(),
            )
        } finally {
            scope.cancel()
            dispatcher.close()
        }
    }
}
