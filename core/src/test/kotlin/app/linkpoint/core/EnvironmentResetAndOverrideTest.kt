package app.linkpoint.core

import app.linkpoint.core.env.Env
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

class EnvironmentResetAndOverrideTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun regionInfoAllowEnvironmentOverrideReflects32BitAndExtendedFlags() {
        val baseOff = RegionInfo(
            name = "Harbor Cove",
            access = 13,
            handle = 0L,
            regionFlags = RegionFlags.BLOCK_TERRAFORM,
        )
        assertFalse(baseOff.allowEnvironmentOverride)

        val baseOn = baseOff.copy(
            regionFlags = RegionFlags.BLOCK_TERRAFORM or RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE,
        )
        assertTrue(baseOn.allowEnvironmentOverride)

        val extOff = baseOn.copy(
            regionFlagsExtended = RegionFlags.BLOCK_TERRAFORM,
        )
        assertFalse(extOff.allowEnvironmentOverride)

        val extOn = baseOff.copy(
            regionFlagsExtended = RegionFlags.BLOCK_TERRAFORM or RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE,
        )
        assertTrue(extOn.allowEnvironmentOverride)
    }

    @Test
    fun resetEnvironmentOnGridDeletesParcelAndRegionUrlsAndRefreshes() = runBlocking {
        val deleteUrls = CopyOnWriteArrayList<String>()
        val getUrls = CopyOnWriteArrayList<String>()
        val eqQueue = ScriptedEventQueue()
        val sim = FakeSim()
        val sessionId = UUID.randomUUID()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val regionPayload = EnvironmentSerializer.extEnvironmentPayload(
            dayCycle = EnvironmentSerializer.singleFrameDayCycle(Env.DEFAULT_SKY, Env.DEFAULT_WATER),
            dayLength = 14400.0,
        )
        val regionEnvXml = EnvironmentSerializer.toSettingsAssetXml(regionPayload).toByteArray(Charsets.UTF_8)
        val returnRegionEnvOnGet = AtomicBoolean(true)

        try {
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    getUrls.add(url)
                    return if (url == "https://cap.test/ext-env" && returnRegionEnvOnGet.get()) {
                        HttpResponse(200, regionEnvXml)
                    } else {
                        HttpResponse(200, Llsd.toXml(mapOf("is_default" to true)).toByteArray(Charsets.UTF_8))
                    }
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "https://cap.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            linkedMapOf(
                                "EventQueueGet" to "https://cap.test/eq",
                                "ExtEnvironment" to "https://cap.test/ext-env",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    "https://cap.test/eq" -> eqQueue.pollResponse()

                    else -> HttpResponse(404, ByteArray(0))
                }

                override suspend fun delete(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    deleteUrls.add(url)
                    return HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray(Charsets.UTF_8))
                }
            }

            val session = createTestViewerSession(
                scope = scope,
                http = http,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(testLoginResult(sim, sessionId, "https://cap.test/seed"))
            val _ = session.capabilities.awaitState(what = "ExtEnvironment cap") { "ExtEnvironment" in it }
            // Wait for connect-time background ExtEnvironment fetch to settle so it cannot race with step 2.
            val _ = session.environment.awaitState(what = "initial region environment") { !it.estimated }
            session._parcel.value = ParcelInfo(
                localId = 42,
                name = "Sunset Pier",
                description = "",
                areaSqm = 1024,
                ownerId = sim.agent,
                maxPrims = 351,
                totalPrims = 12,
                musicUrl = "",
                mediaUrl = "",
                parcelEnvironmentVersion = 3,
            )

            // 1. Parcel reset sends DELETE to <ExtEnvironment>?parcelid=42 and refreshes region environment.
            val parcelResetOk = session.resetEnvironmentOnGrid(parcelLocalId = 42)
            assertTrue(parcelResetOk)
            assertEquals(listOf("https://cap.test/ext-env?parcelid=42"), deleteUrls.toList())
            assertEquals(-1, session.parcel.value?.parcelEnvironmentVersion)
            assertFalse(session.environment.value.estimated)

            // 2. Region reset sends DELETE to <ExtEnvironment> and falls back to default when simulator returns stub.
            returnRegionEnvOnGet.set(false)
            val regionResetOk = session.resetEnvironmentOnGrid(parcelLocalId = null)
            assertTrue(regionResetOk)
            assertEquals(
                listOf("https://cap.test/ext-env?parcelid=42", "https://cap.test/ext-env"),
                deleteUrls.toList(),
            )
            assertTrue(session.environment.value.estimated)
            assertEquals(RegionEnvironment.FALLBACK, session.environment.value)

            session.logout()
        } finally {
            eqQueue.close()
            sim.close()
            scope.cancel()
            dispatcher.close()
        }
    }

    @Test
    fun resetEnvironmentOnGridEnforcesCleartextPolicyAndRlvaGating() = runBlocking {
        val deleteUrls = CopyOnWriteArrayList<String>()
        val eqQueue = ScriptedEventQueue()
        val sim = FakeSim()
        val sessionId = UUID.randomUUID()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)

        try {
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(200, Llsd.toXml(mapOf("is_default" to true)).toByteArray(Charsets.UTF_8))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "https://cap.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            linkedMapOf(
                                "EventQueueGet" to "https://cap.test/eq",
                                "ExtEnvironment" to "http://remote-sim.example.com:12043/cap/ext-env",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    "https://cap.test/eq" -> eqQueue.pollResponse()

                    else -> HttpResponse(404, ByteArray(0))
                }

                override suspend fun delete(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse {
                    deleteUrls.add(url)
                    return HttpResponse(200, ByteArray(0))
                }
            }

            val session = createTestViewerSession(
                scope = scope,
                http = http,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(testLoginResult(sim, sessionId, "https://cap.test/seed"))
            val _ = session.capabilities.awaitState(what = "ExtEnvironment cap") { "ExtEnvironment" in it }

            // 1. Cleartext remote ExtEnvironment URL is rejected before any HTTP DELETE is issued.
            try {
                session.resetEnvironmentOnGrid(parcelLocalId = 42)
                fail("Expected IllegalArgumentException or EndpointBlockedException for remote cleartext ExtEnvironment cap")
            } catch (_: IllegalArgumentException) {
                // Expected: requireHttpsOrLoopbackOrGridOptIn throws IllegalArgumentException for remote cleartext http://.
            } catch (_: EndpointBlockedException) {
                // Also acceptable if endpoint policy blocks host resolution.
            }
            assertTrue(deleteUrls.isEmpty())

            // 2. RLVa @setenv=n blocks reset cleanly and emits RlvaEnvironmentRestricted notice.
            val rlvaNotice = async(start = CoroutineStart.UNDISPATCHED) {
                session.notices.awaitFirst(
                    timeoutMs = 2_000L,
                    what = "RlvaEnvironmentRestricted notice",
                ) { (it as? ViewerNotice.Error)?.typedReason == SessionNoticeReason.RlvaEnvironmentRestricted }
            }
            session.rlva.enabled = true
            val _ = session.rlva.processCommand(UUID.randomUUID(), "Relay", "@setenv=n")
            val blocked = session.resetEnvironmentOnGrid(parcelLocalId = null)
            assertFalse(blocked)
            assertTrue(deleteUrls.isEmpty())
            val emitted = rlvaNotice.await()
            assertEquals(SessionNoticeReason.RlvaEnvironmentRestricted, (emitted as ViewerNotice.Error).typedReason)

            session.logout()
        } finally {
            eqQueue.close()
            sim.close()
            scope.cancel()
            dispatcher.close()
        }
    }

    @Test
    fun setRegionAllowEnvironmentOverrideUsesDispatchRegionInfoAndFallsBackToSetRegionInfo() = runBlocking {
        val postedBodies = CopyOnWriteArrayList<String>()
        val eqQueue = ScriptedEventQueue()
        val sim = FakeSim()
        val sessionId = UUID.randomUUID()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        var failDispatchCap = false

        try {
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "https://cap.test/seed" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            linkedMapOf(
                                "EventQueueGet" to "https://cap.test/eq",
                                Caps.CAP_DISPATCH_REGION_INFO to "https://cap.test/dispatch-region-info",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    "https://cap.test/eq" -> eqQueue.pollResponse()

                    "https://cap.test/dispatch-region-info" -> {
                        if (failDispatchCap) {
                            HttpResponse(500, ByteArray(0))
                        } else {
                            postedBodies.add(body.toString(Charsets.UTF_8))
                            HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray(Charsets.UTF_8))
                        }
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val session = createTestViewerSession(
                scope = scope,
                http = http,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(testLoginResult(sim, sessionId, "https://cap.test/seed"))
            val _ = session.capabilities.awaitState(what = "DispatchRegionInfo cap") {
                Caps.CAP_DISPATCH_REGION_INFO in it
            }
            val _ = session.region.awaitState(what = "initial region") { it != null }
            assertFalse(session.region.value?.allowEnvironmentOverride ?: true)

            // 1. Primary path: POST to DispatchRegionInfo updates allowEnvironmentOverride = true.
            assertTrue(session.setRegionAllowEnvironmentOverride(true))
            assertTrue(session.region.value?.allowEnvironmentOverride == true)
            assertEquals(1, postedBodies.size)
            val parsedPayload = Llsd.parseXml(postedBodies.first()).asLlsdMap()
            assertEquals(true, parsedPayload?.get("allow_environment_override"))

            // 2. Fallback path: when DispatchRegionInfo fails, falls back to EstateOwnerMessage("setregioninfo").
            failDispatchCap = true
            assertTrue(session.setRegionAllowEnvironmentOverride(false))
            assertFalse(session.region.value?.allowEnvironmentOverride ?: true)
            val (_, packetBody) = sim.awaitPacketMatching(what = "setregioninfo fallback") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "setregioninfo"
            }
            val msg = Messages.parse(Msg.EstateOwnerMessage, packetBody) as Incoming.EstateOwnerMessage
            assertEquals("setregioninfo", msg.method)
            assertEquals("N", msg.params.lastOrNull())

            session.logout()
        } finally {
            eqQueue.close()
            sim.close()
            scope.cancel()
            dispatcher.close()
        }
    }

    private fun testLoginResult(sim: FakeSim, sessionId: UUID, seedCap: String): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = sessionId.toString(),
        secureSessionId = "",
        circuitCode = 91,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedCap,
        firstName = "Env",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )
}
