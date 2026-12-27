package app.linkpoint.core

import app.linkpoint.core.env.Env
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AbuseReportCategory
import app.linkpoint.core.model.AbuseReportRequest
import app.linkpoint.core.model.AssetUploadQuote
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.DisconnectReason
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointBlockedException
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.ServerDmHistoryClient
import app.linkpoint.core.tools.GestureAsset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class CapabilityHttpsEnforcementTest {

    private val agentId = UUID.fromString("11111111-1111-4111-8111-111111111111")
    private val peerId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val msgId1 = "10000000-0000-11f1-8000-000000000001"

    private fun publicPolicy(): EndpointPolicy = EndpointPolicy.withResolver(allowsLocal = false) { host ->
        when (host.lowercase()) {
            "sim.example.org", "cdn.example.org", "upload.example.org", "asset-cdn.glb.agni.lindenlab.com" ->
                listOf(InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))

            else -> listOf(InetAddress.getByAddress(host, byteArrayOf(127, 0, 0, 1)))
        }
    }

    private fun setConnectedSessionCaps(session: ViewerSession, capsMap: Map<String, String>, scope: CoroutineScope) {
        session.seedActiveUploadCircuitForTest(scope)
        session.agentIdBacking = agentId
        val sessionIdField = ViewerSession::class.java.getDeclaredField("sessionIdBacking")
        sessionIdField.isAccessible = true
        sessionIdField.set(session, UUID.randomUUID())

        val stateField = ViewerSession::class.java.getDeclaredField("_state")
        stateField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (stateField.get(session) as MutableStateFlow<ConnectionState>).value = ConnectionState.CONNECTED

        val capsField = ViewerSession::class.java.getDeclaredField("_capabilities")
        capsField.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        (capsField.get(session) as MutableStateFlow<Map<String, String>>).value = capsMap

        session.circuit = app.linkpoint.core.net.Circuit(
            scope = session.scope,
            remote = java.net.InetSocketAddress("127.0.0.1", 9),
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
    }

    private fun testInventoryItem(assetType: Int, invType: Int, name: String): InventoryItem = InventoryItem(
        id = UUID.randomUUID(),
        parentId = UUID.randomUUID(),
        name = name,
        assetType = assetType,
        invType = invType,
        description = "",
        assetId = null,
        baseMask = 0x7FFFFFFFL,
        ownerMask = 0x7FFFFFFFL,
        nextOwnerMask = 0x7FFFFFFFL,
    )

    // ---- Caps.fetchWithFeatures ----------------------------------------------------------------

    @Test
    fun capsFetchWithFeaturesAcceptsHttpsAndLoopbackAndRejectsRemoteCleartext() = runBlocking {
        val postedUrls = CopyOnWriteArrayList<String>()
        val seedReply = Llsd.toXml(
            mapOf(
                "EventQueueGet" to "https://sim.example.org:12043/cap/eq-https",
                "GetTexture" to "http://sim.example.org:9000/cap/secret-cleartext-token",
                "ExtEnvironment" to "http://cdn.example.org/cap/secret-env-token",
                "ViewerAsset" to "https://cdn.example.org/cap/asset-https",
            ),
        ).toByteArray(Charsets.UTF_8)
        val fakeHttp = FakeHttp { url, _ ->
            postedUrls += url
            HttpResponse(200, seedReply)
        }

        // 1. Remote cleartext seed URL is rejected under both PUBLIC_ONLY and ALLOW_LOCAL without HTTP call
        val secretSeed = "http://remote.opensim.example:9000/CAPS/secret-seed-bearer-token"
        for (policy in listOf(publicPolicy(), EndpointPolicy.ALLOW_LOCAL)) {
            val ex = assertThrows(IllegalArgumentException::class.java) {
                runBlocking { Caps.fetchWithFeatures(fakeHttp, secretSeed, endpointPolicy = policy) }
            }
            val msg = ex.message.orEmpty()
            assertTrue("Error should explain HTTPS is required: $msg", msg.contains("HTTPS", ignoreCase = true))
            assertFalse("Error must not expose capability path/token: $msg", msg.contains("secret-seed-bearer-token"))
            assertFalse("Error must not expose /CAPS/: $msg", msg.contains("/CAPS/"))
        }
        assertTrue("No HTTP requests should be sent for rejected cleartext seed", postedUrls.isEmpty())

        // 2. HTTPS seed succeeds and keeps seed-granted HTTPS and public HTTP capability URLs verbatim
        // (capability URLs are opaque and never dropped/rewritten for being http://; SSRF/private-IP
        // targets are still blocked by EndpointPolicy).
        val result = Caps.fetchWithFeatures(
            http = fakeHttp,
            seedUrl = "https://sim.example.org:12043/cap/seed",
            endpointPolicy = publicPolicy(),
        )
        assertEquals("https://sim.example.org:12043/cap/eq-https", result.caps["EventQueueGet"])
        assertEquals("https://cdn.example.org/cap/asset-https", result.caps["ViewerAsset"])
        assertEquals("http://sim.example.org:9000/cap/secret-cleartext-token", result.caps["GetTexture"])
        assertEquals("http://cdn.example.org/cap/secret-env-token", result.caps["ExtEnvironment"])
        assertEquals(0, result.droppedCleartextCount)

        // 3. Loopback HTTP seed and returned HTTP caps succeed verbatim under ALLOW_LOCAL
        val loopbackReply = Llsd.toXml(
            mapOf(
                "EventQueueGet" to "http://127.0.0.1:9000/cap/eq",
                "ExtEnvironment" to "http://localhost:9000/cap/env",
                "RemoteCleartext" to "http://remote.opensim.example:9000/cap/ok",
            ),
        ).toByteArray(Charsets.UTF_8)
        val localHttp = FakeHttp { _, _ -> HttpResponse(200, loopbackReply) }
        val localResult = Caps.fetchWithFeatures(
            http = localHttp,
            seedUrl = "http://127.0.0.1:9000/cap/seed",
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        )
        assertEquals("http://127.0.0.1:9000/cap/eq", localResult.caps["EventQueueGet"])
        assertEquals("http://localhost:9000/cap/env", localResult.caps["ExtEnvironment"])
        assertEquals("http://remote.opensim.example:9000/cap/ok", localResult.caps["RemoteCleartext"])
        assertEquals(0, localResult.droppedCleartextCount)
    }

    @Test
    fun capsFetchHonoursPerGridCleartextOptInAndOfficialViewerAssetCdn() = runBlocking {
        val reply = Llsd.toXml(
            mapOf(
                "EventQueueGet" to "http://sim.example.org:9000/CAPS/eq",
                "ViewerAsset" to "http://asset-cdn.glb.agni.lindenlab.com/cap/asset",
                "GetTexture" to "http://sim.example.org:9000/CAPS/tex",
            ),
        ).toByteArray(Charsets.UTF_8)
        val fakeHttp = FakeHttp { _, _ -> HttpResponse(200, reply) }

        // Strict (Agni-like): seed-granted public http:// capability URLs survive verbatim
        // (including ViewerAsset, GetTexture, EventQueueGet), never dropped or rewritten.
        val strict = Caps.fetchWithFeatures(
            http = fakeHttp,
            seedUrl = "https://sim.example.org:12043/cap/seed",
            endpointPolicy = publicPolicy(),
        )
        assertEquals(
            "http://asset-cdn.glb.agni.lindenlab.com/cap/asset",
            strict.caps["ViewerAsset"],
        )
        assertEquals("http://sim.example.org:9000/CAPS/eq", strict.caps["EventQueueGet"])
        assertEquals("http://sim.example.org:9000/CAPS/tex", strict.caps["GetTexture"])
        assertTrue(strict.droppedCleartextCaps.isEmpty())
        assertEquals(0, strict.droppedCleartextCount)

        // Per-grid cleartext opt-in (OpenSim): http seed and http caps verbatim.
        val optInPolicy = EndpointPolicy.withResolver(
            allowsLocal = false,
            allowCleartextCaps = true,
        ) { host ->
            listOf(InetAddress.getByAddress(host, byteArrayOf(93, 184.toByte(), 216.toByte(), 34)))
        }
        val optedIn = Caps.fetchWithFeatures(
            http = fakeHttp,
            seedUrl = "http://sim.example.org:9000/CAPS/seed",
            endpointPolicy = optInPolicy,
        )
        assertEquals("http://sim.example.org:9000/CAPS/eq", optedIn.caps["EventQueueGet"])
        assertEquals("http://sim.example.org:9000/CAPS/tex", optedIn.caps["GetTexture"])
        assertEquals(0, optedIn.droppedCleartextCount)
        assertTrue(optedIn.droppedCleartextCaps.isEmpty())
    }

    // ---- ViewerSession user-facing error notices ------------------------------------------------

    @Test
    fun viewerSessionSurfacesClearSecretFreeErrorOnCleartextSeedAndReturnedCaps() = runBlocking {
        // Case A: remote cleartext seed URL
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val httpCalls = AtomicInteger(0)
            val session = createTestViewerSession(
                http = FakeHttp { _, _ ->
                    httpCalls.incrementAndGet()
                    HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray())
                },
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                // Subscribe before connect: disconnect may arrive before connect returns.
                val notices = session.notices.recordIn(scope)
                val login = LoginResult(
                    agentId = agentId.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = UUID.randomUUID().toString(),
                    circuitCode = 12345,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "http://remote.opensim.example:9000/CAPS/super-secret-seed-token",
                    firstName = "Test",
                    lastName = "Resident",
                    regionX = 1000,
                    regionY = 1000,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                val notice = notices.awaitStateValue(timeoutMs = 5_000, what = "cleartext seed disconnect") { recorded ->
                    recorded.filterIsInstance<ViewerNotice.Disconnected>().firstOrNull()
                }

                assertEquals(0, httpCalls.get())
                assertTrue(notice.typedReason is DisconnectReason.CapabilitiesUnreachable)
                val detail = (notice.typedReason as DisconnectReason.CapabilitiesUnreachable).detail.orEmpty()
                assertTrue("Expected HTTPS requirement message, got: $detail", detail.contains("HTTPS", ignoreCase = true))
                assertFalse("Must not expose seed token: $detail", detail.contains("super-secret-seed-token"))
                assertFalse("Must not expose seed path: $detail", detail.contains("/CAPS/"))
            } finally {
                session.logout()
                scope.cancel()
            }
        }

        // Case B: HTTPS seed returns cleartext public capability URLs -> preserved verbatim without error
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val session = createTestViewerSession(
                http = FakeHttp { url, _ ->
                    if (url == "https://sim.example.org/cap/seed") {
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "GetTexture" to "http://remote.opensim.example:9000/CAPS/secret-cap-token",
                                    "ViewerAsset" to "https://sim.example.org/cap/asset",
                                ),
                            ).toByteArray(Charsets.UTF_8),
                        )
                    } else {
                        HttpResponse(404, ByteArray(0))
                    }
                },
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            try {
                val login = LoginResult(
                    agentId = agentId.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = UUID.randomUUID().toString(),
                    circuitCode = 12346,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://sim.example.org/cap/seed",
                    firstName = "Test",
                    lastName = "Resident",
                    regionX = 1000,
                    regionY = 1000,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                withTimeout(5_000) {
                    session.capabilities.first { "GetTexture" in it && "ViewerAsset" in it }
                }
                assertEquals(
                    "http://remote.opensim.example:9000/CAPS/secret-cap-token",
                    session.capabilities.value["GetTexture"],
                )
                assertEquals("https://sim.example.org/cap/asset", session.capabilities.value["ViewerAsset"])
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    // ---- ServerDmHistoryClient ------------------------------------------------------------------

    @Test
    fun serverDmHistoryClientEnforcesHttpsOrLoopback() = runBlocking {
        val convId = ServerDmHistoryClient.directConversationId(agentId, peerId)
        val convListXml = Llsd.toXml(
            listOf(
                mapOf(
                    "conversation_type" to "direct",
                    "conversation_id" to convId,
                    "other_participant_id" to peerId.toString(),
                    "last_msg_id" to msgId1,
                ),
            ),
        ).toByteArray(Charsets.UTF_8)
        val historyPageXml = Llsd.toXml(
            mapOf(
                "conversation_id" to convId,
                "limit" to ServerDmHistoryClient.DEFAULT_PAGE_LIMIT,
                "messages" to emptyList<Any>(),
            ),
        ).toByteArray(Charsets.UTF_8)

        val requests = CopyOnWriteArrayList<String>()
        val http = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                requests += "GET $url"
                return HttpResponse(200, convListXml)
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                requests += "POST $url"
                return HttpResponse(200, historyPageXml)
            }
        }

        // Non-loopback HTTP rejected under both PUBLIC_ONLY and ALLOW_LOCAL without HTTP requests
        for (policy in listOf(publicPolicy(), EndpointPolicy.ALLOW_LOCAL)) {
            assertNull(
                ServerDmHistoryClient.fetchConversationSummaries(
                    http = http,
                    conversationsUrl = "http://sim.example.org/cap/dm-conversations",
                    agentId = agentId,
                    endpointPolicy = policy,
                ),
            )
            assertNull(
                ServerDmHistoryClient.fetchHistoryPage(
                    http = http,
                    historyUrl = "http://sim.example.org/cap/dm-history",
                    agentId = agentId,
                    residentId = peerId,
                    endpointPolicy = policy,
                ),
            )
        }
        assertTrue("Expected zero HTTP requests for remote cleartext DM history URLs", requests.isEmpty())

        // HTTPS accepted under PUBLIC_ONLY
        assertNotNull(
            ServerDmHistoryClient.fetchConversationSummaries(
                http = http,
                conversationsUrl = "https://sim.example.org/cap/dm-conversations",
                agentId = agentId,
                endpointPolicy = publicPolicy(),
            ),
        )
        assertNotNull(
            ServerDmHistoryClient.fetchHistoryPage(
                http = http,
                historyUrl = "https://sim.example.org/cap/dm-history",
                agentId = agentId,
                residentId = peerId,
                endpointPolicy = publicPolicy(),
            ),
        )

        // Loopback HTTP accepted under ALLOW_LOCAL
        assertNotNull(
            ServerDmHistoryClient.fetchConversationSummaries(
                http = http,
                conversationsUrl = "http://127.0.0.1:9000/cap/dm-conversations",
                agentId = agentId,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ),
        )
        assertNotNull(
            ServerDmHistoryClient.fetchHistoryPage(
                http = http,
                historyUrl = "http://127.0.0.1:9000/cap/dm-history",
                agentId = agentId,
                residentId = peerId,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            ),
        )
        assertEquals(4, requests.size)
    }

    // ---- All 7 Two-Step Uploaders ---------------------------------------------------------------

    @Test
    fun allSevenTwoStepUploadersValidateUploaderUrlWithHttpsOrLoopbackAndEndpointPolicy() = runBlocking {
        val newAssetId = UUID.randomUUID()
        val newItemId = UUID.randomUUID()
        val taskId = UUID.randomUUID()
        val scriptItemId = UUID.randomUUID()

        suspend fun runUploaderScenario(
            uploaderUrl: String,
            policy: EndpointPolicy,
            expectStep2: Boolean,
        ) {
            val step2Calls = CopyOnWriteArrayList<String>()
            val http = object : Http {
                override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url.endsWith("/step1") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("state" to "upload", "uploader" to uploaderUrl)).toByteArray(Charsets.UTF_8),
                    )

                    url == uploaderUrl -> {
                        step2Calls += url
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "state" to "complete",
                                    "compiled" to true,
                                    "new_asset" to newAssetId,
                                    "new_inventory_item" to newItemId,
                                ),
                            ).toByteArray(Charsets.UTF_8),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = createTestViewerSession(http = http, scope = scope, endpointPolicy = policy)
                setConnectedSessionCaps(
                    session,
                    mapOf(
                        "UpdateNotecardAgentInventory" to "https://sim.example.org/notecard/step1",
                        "UploadBakedTexture" to "https://sim.example.org/baked/step1",
                        "NewFileAgentInventory" to "https://sim.example.org/newfile/step1",
                        "UpdateScriptTask" to "https://sim.example.org/script-task/step1",
                        "UpdateScriptAgent" to "https://sim.example.org/script-agent/step1",
                        "SendUserReportWithScreenshot" to "https://sim.example.org/abuse/step1",
                        "UpdateGestureAgentInventory" to "https://sim.example.org/gesture/step1",
                    ),
                    scope,
                )

                val notecardItem = testInventoryItem(assetType = 7, invType = 7, name = "Note")
                val gestureItem = testInventoryItem(assetType = 21, invType = 21, name = "Wave")
                val gestureAsset = GestureAsset(trigger = "/wave", replaceWith = "", steps = emptyList())
                val uploadBakedMethod = ViewerSession::class.java.getDeclaredMethod(
                    "uploadLegacyBakedTexture",
                    ByteArray::class.java,
                    Semaphore::class.java,
                    kotlin.coroutines.Continuation::class.java,
                ).apply { isAccessible = true }
                val abuseRequest = AbuseReportRequest(
                    category = AbuseReportCategory.DISTURBING_PEACE_OBJECT_LITTERING,
                    summary = "Test report",
                    details = "Details",
                    screenshotJ2kBytes = byteArrayOf(1, 2, 3, 4),
                )
                val directQuote = AssetUploadQuote(
                    assetType = "texture",
                    inventoryType = "texture",
                    uploaderUrl = uploaderUrl,
                    uploadPrice = 0,
                    folderId = UUID.randomUUID(),
                    name = "TestAsset",
                    description = "",
                    assetTypeCode = 0,
                    invTypeCode = 0,
                    nextOwnerMask = 581632,
                )

                if (expectStep2) {
                    // 1. UpdateNotecardAgentInventory
                    assertNotNull(session.saveNotecardText(notecardItem, "Hello", preserveExistingEmbeddedItems = false))
                    // 2. UploadBakedTexture
                    val bakedId = kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<UUID?> { cont ->
                        uploadBakedMethod.invoke(session, byteArrayOf(1, 2, 3), Semaphore(1), cont)
                    }
                    assertEquals(newAssetId, bakedId)
                    // 3. NewFileAgentInventory (step 1 + step 2)
                    val quote = session.requestAssetUploadQuote("texture", "texture", 0, 0, 0, "Tex")
                    assertEquals(uploaderUrl, quote.uploaderUrl)
                    assertEquals(newAssetId, session.confirmAssetUpload(quote, byteArrayOf(1, 2, 3)).assetId)
                    // 4. UpdateScriptTask
                    assertTrue(session.saveTaskScript(taskId, scriptItemId, "default { state_entry() {} }").success)
                    // 5. UpdateScriptAgent
                    assertTrue(session.saveAgentScript(scriptItemId, "default { state_entry() {} }").success)
                    // 6. SendUserReportWithScreenshot
                    assertTrue(session.submitAbuseReport(abuseRequest).screenshotUploaded)
                    // 7. UpdateGestureAgentInventory
                    assertEquals(newAssetId, session.saveGestureAsset(gestureItem, gestureAsset))

                    assertEquals(7, step2Calls.size)
                } else {
                    val expectedException = if (uploaderUrl.startsWith("http://127.0.0.1")) {
                        EndpointBlockedException::class.java
                    } else {
                        IllegalArgumentException::class.java
                    }

                    // 1. UpdateNotecardAgentInventory
                    assertThrows(expectedException) {
                        runBlocking { session.saveNotecardText(notecardItem, "Hello", preserveExistingEmbeddedItems = false) }
                    }
                    // 2. UploadBakedTexture (swallows exceptions and returns null without sending step 2)
                    val bakedId = kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<UUID?> { cont ->
                        uploadBakedMethod.invoke(session, byteArrayOf(1, 2, 3), Semaphore(1), cont)
                    }
                    assertNull(bakedId)
                    // 3a. NewFileAgentInventory step 1
                    assertThrows(expectedException) {
                        runBlocking { session.requestAssetUploadQuote("texture", "texture", 0, 0, 0, "Tex") }
                    }
                    // 3b. NewFileAgentInventory step 2 (direct confirmAssetUpload)
                    assertThrows(expectedException) {
                        runBlocking { session.confirmAssetUpload(directQuote, byteArrayOf(1, 2, 3)) }
                    }
                    // 4. UpdateScriptTask
                    assertThrows(expectedException) {
                        runBlocking { session.saveTaskScript(taskId, scriptItemId, "default { state_entry() {} }") }
                    }
                    // 5. UpdateScriptAgent
                    assertThrows(expectedException) {
                        runBlocking { session.saveAgentScript(scriptItemId, "default { state_entry() {} }") }
                    }
                    // 6. SendUserReportWithScreenshot
                    assertThrows(expectedException) {
                        runBlocking { session.submitAbuseReport(abuseRequest) }
                    }
                    // 7. UpdateGestureAgentInventory
                    assertThrows(expectedException) {
                        runBlocking { session.saveGestureAsset(gestureItem, gestureAsset) }
                    }

                    assertTrue("Zero step-2 POST requests may be sent for rejected uploader $uploaderUrl", step2Calls.isEmpty())
                }
            } finally {
                scope.cancel()
            }
        }

        // HTTPS accepted under PUBLIC_ONLY
        runUploaderScenario("https://upload.example.org/cap/upload", publicPolicy(), expectStep2 = true)
        // Loopback HTTP accepted under ALLOW_LOCAL
        runUploaderScenario("http://127.0.0.1:9000/cap/upload", EndpointPolicy.ALLOW_LOCAL, expectStep2 = true)
        // Non-loopback HTTP rejected under PUBLIC_ONLY and ALLOW_LOCAL
        runUploaderScenario("http://upload.example.org/cap/upload", publicPolicy(), expectStep2 = false)
        runUploaderScenario("http://upload.example.org/cap/upload", EndpointPolicy.ALLOW_LOCAL, expectStep2 = false)
        // Loopback HTTP rejected under PUBLIC_ONLY by endpointPolicy.validateUrl
        runUploaderScenario("http://127.0.0.1:9000/cap/upload", publicPolicy(), expectStep2 = false)
    }

    // ---- ExtEnvironment GET and PUT -------------------------------------------------------------

    @Test
    fun extEnvironmentGetAndPutBothEnforceHttpsOrLoopback() = runBlocking {
        val getUrls = CopyOnWriteArrayList<String>()
        val putUrls = CopyOnWriteArrayList<String>()
        val fakeHttp = object : Http {
            override suspend fun get(url: String, headers: Map<String, String>, timeoutMs: Int, maxResponseBytes: Int): HttpResponse {
                getUrls += url
                return HttpResponse(200, Llsd.toXml(emptyMap<String, Any>()).toByteArray(Charsets.UTF_8))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun put(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                putUrls += url
                return HttpResponse(200, ByteArray(0))
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val session = createTestViewerSession(http = fakeHttp, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            setConnectedSessionCaps(session, emptyMap(), scope)

            val fetchEnvMethod = ViewerSession::class.java.getDeclaredMethod(
                "fetchEnvironmentOnce",
                String::class.java,
                Int::class.javaObjectType,
                Int::class.javaPrimitiveType,
                kotlin.coroutines.Continuation::class.java,
            ).apply { isAccessible = true }

            suspend fun invokeFetchEnvironmentOnce(base: String) {
                try {
                    kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Unit> { cont ->
                        fetchEnvMethod.invoke(session, base, null, 0, cont)
                    }
                } catch (e: java.lang.reflect.InvocationTargetException) {
                    throw e.targetException
                }
            }

            // 1. Remote cleartext rejected for both GET and PUT without HTTP requests
            setConnectedSessionCaps(session, mapOf("ExtEnvironment" to "http://sim.example.org/cap/ext-env"), scope)
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { invokeFetchEnvironmentOnce("http://sim.example.org/cap/ext-env") }
            }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { session.applyEnvironmentToGrid(sky = Env.DEFAULT_SKY, water = Env.DEFAULT_WATER) }
            }
            assertTrue(getUrls.isEmpty())
            assertTrue(putUrls.isEmpty())

            // 2. HTTPS accepted for both GET and PUT
            setConnectedSessionCaps(session, mapOf("ExtEnvironment" to "https://sim.example.org/cap/ext-env"), scope)
            invokeFetchEnvironmentOnce("https://sim.example.org/cap/ext-env")
            session.applyEnvironmentToGrid(sky = Env.DEFAULT_SKY, water = Env.DEFAULT_WATER)
            assertEquals(listOf("https://sim.example.org/cap/ext-env"), getUrls)
            assertEquals(listOf("https://sim.example.org/cap/ext-env"), putUrls)

            // 3. Loopback HTTP accepted for both GET and PUT
            setConnectedSessionCaps(session, mapOf("ExtEnvironment" to "http://127.0.0.1:9000/cap/ext-env"), scope)
            invokeFetchEnvironmentOnce("http://127.0.0.1:9000/cap/ext-env")
            session.applyEnvironmentToGrid(sky = Env.DEFAULT_SKY, water = Env.DEFAULT_WATER)
            assertEquals(2, getUrls.size)
            assertEquals(2, putUrls.size)
        } finally {
            scope.cancel()
        }
    }
}
