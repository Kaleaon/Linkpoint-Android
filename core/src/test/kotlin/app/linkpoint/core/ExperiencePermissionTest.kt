package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ExperiencePermissionDecision
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.ExperienceProtocol
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.HttpResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class ExperiencePermissionTest {

    private fun testScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun testLogin(port: Int, agentId: UUID, seedCap: String): LoginResult = LoginResult(
        agentId = agentId.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 123456,
        simIp = "127.0.0.1",
        simPort = port,
        seedCapability = seedCap,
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
    fun capsNegotiatesExperienceEndpointsOnSecondLifeAndExcludesOnOpenSimAndLocal() {
        val slWanted = Caps.wantedFor(GridPlatform.SECOND_LIFE)
        val openSimWanted = Caps.wantedFor(GridPlatform.OPENSIM)
        val localWanted = Caps.wantedFor(GridPlatform.LOCAL)

        val experienceCaps = listOf("UpdateAgentExperiences", "GetExperienceInfo", "AgentExperiences")
        for (cap in experienceCaps) {
            assertTrue("Second Life must request $cap", cap in slWanted)
            assertFalse("OpenSim must exclude $cap", cap in openSimWanted)
            assertFalse("Local grid must omit $cap", cap in localWanted)
        }
    }

    @Test
    fun parseExperiencePermissionRequestSupportsSnakeCasePascalCaseAndRejectsNullUuid() {
        val expId = UUID.fromString("11111111-2222-3333-4444-555555556666")
        val objId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val ownerId = UUID.fromString("99999999-8888-7777-6666-555555554444")

        val snakePrompt = ExperienceProtocol.parseExperiencePermissionRequest(
            body = mapOf(
                "experience_id" to expId,
                "object_id" to objId,
                "object_name" to "Portal Archway",
                "owner_id" to ownerId,
                "owner_name" to "Linden Experience",
                "experience_name" to "Welcome Hub Portal",
            ),
            receivedAtMs = 1_000L,
        )
        assertNotNull(snakePrompt)
        assertEquals(expId, snakePrompt!!.experienceId)
        assertEquals(objId, snakePrompt.objectId)
        assertEquals("Portal Archway", snakePrompt.objectName)
        assertEquals(ownerId, snakePrompt.ownerId)
        assertEquals("Linden Experience", snakePrompt.ownerName)
        assertEquals("Welcome Hub Portal", snakePrompt.displayTitle)
        assertEquals(1_000L, snakePrompt.receivedAt)

        val pascalPrompt = ExperienceProtocol.parseExperiencePermissionRequest(
            body = mapOf(
                "Data" to listOf(
                    mapOf(
                        "ExperienceID" to expId.toString(),
                        "ObjectName" to "HUD Dispenser",
                    ),
                ),
            ),
            receivedAtMs = 2_000L,
        )
        assertNotNull(pascalPrompt)
        assertEquals(expId, pascalPrompt!!.experienceId)
        assertEquals("HUD Dispenser", pascalPrompt.displayTitle)
        assertEquals("—", pascalPrompt.displayOwner)

        val missingUuid = ExperienceProtocol.parseExperiencePermissionRequest(
            body = mapOf("object_name" to "Broken Prim"),
            receivedAtMs = 3_000L,
        )
        assertNull(missingUuid)

        val nilUuid = ExperienceProtocol.parseExperiencePermissionRequest(
            body = mapOf("experience_id" to UUID(0L, 0L)),
            receivedAtMs = 4_000L,
        )
        assertNull(nilUuid)
    }

    @Test
    fun parseExperienceMessageHandlesTopLevelAndNestedAlertData() {
        val expId = UUID.fromString("22222222-3333-4444-5555-666666667777")
        val topLevel = ExperienceProtocol.parseExperienceMessage(
            body = mapOf(
                "Message" to "Experience permission denied by resident.",
                "experience_id" to expId,
                "experience_name" to "Quest Engine",
                "Modal" to false,
            ),
        )
        assertNotNull(topLevel)
        assertEquals("Experience permission denied by resident.", topLevel!!.message)
        assertEquals(expId, topLevel.experienceId)
        assertEquals("Quest Engine", topLevel.experienceName)
        assertFalse(topLevel.modal)

        val nested = ExperienceProtocol.parseExperienceMessage(
            body = mapOf(
                "AlertData" to listOf(
                    mapOf(
                        "message" to "Experience temporarily disabled.",
                        "modal" to 1,
                    ),
                ),
            ),
        )
        assertNotNull(nested)
        assertEquals("Experience temporarily disabled.", nested!!.message)
        assertTrue(nested.modal)

        assertNull(ExperienceProtocol.parseExperienceMessage(mapOf("Message" to "   ")))
    }

    @Test
    fun parseExperienceSummaryAndEncodeUpdateAgentExperiencesPayload() {
        val expId = UUID.fromString("33333333-4444-5555-6666-777777778888")
        val ownerId = UUID.fromString("44444444-5555-6666-7777-888888889999")

        val summary = ExperienceProtocol.parseExperienceSummary(
            raw = mapOf(
                "experience_keys" to listOf(
                    mapOf(
                        "public_id" to expId,
                        "name" to "Welcome Hub Experience",
                        "description" to "Enables automated teleports and welcome HUD.",
                        "agent_id" to ownerId,
                        "owner_name" to "Governor Linden",
                        "maturity" to 13,
                    ),
                ),
            ),
            requestedExperienceId = expId,
        )
        assertNotNull(summary)
        assertEquals(expId, summary!!.experienceId)
        assertEquals("Welcome Hub Experience", summary.name)
        assertEquals("Enables automated teleports and welcome HUD.", summary.description)
        assertEquals(ownerId, summary.ownerId)
        assertEquals("Governor Linden", summary.ownerName)

        val allowBytes = ExperienceProtocol.encodeUpdateAgentExperiencesPayload(expId, ExperiencePermissionDecision.ALLOW)
        assertNotNull(allowBytes)
        val allowMap = Llsd.parseXml(allowBytes!!).asLlsdMap()
        assertEquals(listOf(expId), allowMap?.get("allowed").asLlsdList())
        assertNull(allowMap?.get("blocked"))

        val blockBytes = ExperienceProtocol.encodeUpdateAgentExperiencesPayload(expId, ExperiencePermissionDecision.BLOCK)
        assertNotNull(blockBytes)
        val blockMap = Llsd.parseXml(blockBytes!!).asLlsdMap()
        assertEquals(listOf(expId), blockMap?.get("blocked").asLlsdList())
        assertNull(blockMap?.get("allowed"))

        assertNull(ExperienceProtocol.encodeUpdateAgentExperiencesPayload(expId, ExperiencePermissionDecision.IGNORE))
    }

    @Test
    fun sessionEnrichesExperiencePromptAndHandlesAllowBlockIgnoreErrorAndExperienceMessage() = runBlocking {
        FakeSim().use { sim ->
            val sc = testScope()
            val eq = ScriptedEventQueue()
            val expAllow = UUID.fromString("10000000-0000-0000-0000-000000000001")
            val expBlock = UUID.fromString("10000000-0000-0000-0000-000000000002")
            val expIgnore = UUID.fromString("10000000-0000-0000-0000-000000000003")
            val ownerId = UUID.fromString("20000000-0000-0000-0000-000000000001")

            val updatePosts = CopyOnWriteArrayList<Map<String, Any?>>()
            val nextUpdateStatus = AtomicInteger(200)

            val http = FakeHttp { url, body ->
                when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "EventQueueGet" to "http://caps.test/eq",
                                "GetExperienceInfo" to "http://caps.test/exp-info",
                                "UpdateAgentExperiences" to "http://caps.test/exp-update",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url.endsWith("/eq") -> eq.pollResponse()

                    url.startsWith("http://caps.test/exp-info") && url.contains(expAllow.toString()) -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "experience_keys" to listOf(
                                    mapOf(
                                        "public_id" to expAllow,
                                        "name" to "Portal Hub Experience",
                                        "description" to "Teleports and temporary HUDs in Welcome Hub.",
                                        "agent_id" to ownerId,
                                        "owner_name" to "Governor Linden",
                                    ),
                                ),
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url.startsWith("http://caps.test/exp-info") -> HttpResponse(503, ByteArray(0))

                    url == "http://caps.test/exp-update" -> {
                        val status = nextUpdateStatus.get()
                        if (status in 200..299 && body.isNotEmpty()) {
                            Llsd.parseXml(body).asLlsdMap()?.let { updatePosts.add(it) }
                        }
                        HttpResponse(status, Llsd.toXml(mapOf("ok" to (status in 200..299))).toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val s = createTestViewerSession(http = http, scope = sc)
            try {
                s.connect(testLogin(sim.socket.localPort, sim.agent, "http://caps.test/seed"))

                // 1. ExperiencePermissionRequest enriched via GetExperienceInfo -> ALLOW
                eq.enqueue(
                    mapOf(
                        "message" to "ExperiencePermissionRequest",
                        "body" to mapOf(
                            "experience_id" to expAllow,
                            "object_name" to "Welcome Teleporter",
                        ),
                    ),
                )
                val enriched = s.experiencePermissions.awaitStateValue(what = "enriched experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expAllow && it.summary != null }
                }
                assertEquals("Portal Hub Experience", enriched.displayTitle)
                assertEquals("Governor Linden", enriched.displayOwner)
                assertEquals("Teleports and temporary HUDs in Welcome Hub.", enriched.displayDescription)

                val linkedNotif = s.notifications.awaitStateValue(what = "enriched experience notification") { list ->
                    list.firstOrNull {
                        it.kind == NotificationKind.EXPERIENCE_PERMISSION &&
                            it.referenceId == s.experiencePermissionRefId(enriched) &&
                            it.title == "Portal Hub Experience"
                    }
                }
                assertEquals(NotificationStatus.UNREAD, linkedNotif.status)

                // HTTP 500 keeps the prompt actionable and returns failure
                nextUpdateStatus.set(500)
                val failedAllow = s.answerExperiencePermission(enriched, ExperiencePermissionDecision.ALLOW)
                assertTrue("HTTP 500 must fail answerExperiencePermission", failedAllow.isFailure)
                assertTrue(
                    "Prompt must stay actionable after HTTP error",
                    s.experiencePermissions.value.any { it.experienceId == expAllow },
                )

                // HTTP 200 succeeds, removes prompt, resolves notification, and logs nearby chat
                nextUpdateStatus.set(200)
                val okAllow = s.answerExperiencePermission(enriched, ExperiencePermissionDecision.ALLOW)
                assertTrue(okAllow.isSuccess)
                assertFalse(s.experiencePermissions.value.any { it.experienceId == expAllow })
                assertEquals(listOf(expAllow), updatePosts.last()["allowed"].asLlsdList())
                assertTrue(
                    s.chat.value.any { it.text.contains("[Experience Permissions] Allowed Portal Hub Experience") },
                )
                val resolvedAllow = s.notifications.value.first { it.id == linkedNotif.id }
                assertEquals(NotificationStatus.RESOLVED, resolvedAllow.status)
                assertEquals("Allowed", resolvedAllow.resolutionSummary)

                // 2. Fallback when GetExperienceInfo fails (HTTP 503) -> BLOCK
                eq.enqueue(
                    mapOf(
                        "message" to "ExperiencePermissionRequest",
                        "body" to mapOf(
                            "experience_id" to expBlock,
                            "object_name" to "Untrusted Trap",
                        ),
                    ),
                )
                val fallbackPrompt = s.experiencePermissions.awaitStateValue(what = "fallback experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expBlock }
                }
                assertEquals("Untrusted Trap", fallbackPrompt.displayTitle)
                val okBlock = s.answerExperiencePermission(fallbackPrompt, ExperiencePermissionDecision.BLOCK)
                assertTrue(okBlock.isSuccess)
                assertEquals(listOf(expBlock), updatePosts.last()["blocked"].asLlsdList())
                assertFalse(s.experiencePermissions.value.any { it.experienceId == expBlock })

                // 3. IGNORE dismisses locally without posting to UpdateAgentExperiences
                val postsBeforeIgnore = updatePosts.size
                eq.enqueue(
                    mapOf(
                        "message" to "ExperiencePermissionRequest",
                        "body" to mapOf(
                            "experience_id" to expIgnore,
                            "object_name" to "Temporary Greeter",
                        ),
                    ),
                )
                val ignorePrompt = s.experiencePermissions.awaitStateValue(what = "ignore experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expIgnore }
                }
                val okIgnore = s.answerExperiencePermission(ignorePrompt, ExperiencePermissionDecision.IGNORE)
                assertTrue(okIgnore.isSuccess)
                assertEquals(postsBeforeIgnore, updatePosts.size)
                assertFalse(s.experiencePermissions.value.any { it.experienceId == expIgnore })
                val dismissedIgnore = s.notifications.value.first {
                    it.referenceId == s.experiencePermissionRefId(ignorePrompt)
                }
                assertEquals(NotificationStatus.DISMISSED, dismissedIgnore.status)
                assertEquals("Ignored", dismissedIgnore.resolutionSummary)

                // 4. ExperienceMessage surfaces in nearby chat and simulator alerts
                eq.enqueue(
                    mapOf(
                        "message" to "ExperienceMessage",
                        "body" to mapOf(
                            "Message" to "Experience portal is currently paused.",
                            "experience_name" to "Portal Hub Experience",
                        ),
                    ),
                )
                val expAlert = s.notifications.awaitStateValue(what = "ExperienceMessage alert") { list ->
                    list.firstOrNull {
                        it.kind == NotificationKind.SIMULATOR_ALERT &&
                            it.body == "Experience portal is currently paused."
                    }
                }
                assertEquals("Portal Hub Experience", expAlert.subtitle)
                assertTrue(s.chat.value.any { it.text.contains("Experience portal is currently paused.") })
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }
}
