package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AgentExperienceAction
import app.linkpoint.core.model.ExperiencePermissionDecision
import app.linkpoint.core.model.MuteEntry
import app.linkpoint.core.model.MuteType
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.ExperienceProtocol
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.SimEvent
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.AttachmentPoint
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class ExperiencePermissionTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class ExperienceTestHttp(
        private val reply: suspend (method: String, url: String, body: String) -> HttpResponse,
    ) : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = reply("GET", url, "")

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = reply("POST", url, body.toString(Charsets.UTF_8))

        override suspend fun put(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = reply("PUT", url, body.toString(Charsets.UTF_8))

        override suspend fun delete(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = reply("DELETE", url, "")
    }

    private fun testScope(): CoroutineScope = liveIoTestScope()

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

    private fun scriptQuestionBody(
        taskId: UUID,
        itemId: UUID,
        objectName: String,
        objectOwner: String,
        questions: Int,
        experienceId: UUID? = null,
    ): ByteArray {
        val w = WireWriter()
            .uuid(taskId)
            .uuid(itemId)
            .str1(objectName)
            .str1(objectOwner)
            .s32(questions)
        if (experienceId != null) {
            w.uuid(experienceId)
        }
        return w.toByteArray()
    }

    @Test
    fun capsNegotiatesExperienceEndpointsOnSecondLifeAndExcludesOnOpenSimAndLocal() {
        val slWanted = Caps.wantedFor(GridPlatform.SECOND_LIFE)
        val openSimWanted = Caps.wantedFor(GridPlatform.OPENSIM)
        val localWanted = Caps.wantedFor(GridPlatform.LOCAL)

        val experienceCaps = listOf("ExperiencePreferences", "GetExperiences", "GetExperienceInfo", "AgentExperiences")
        for (cap in experienceCaps) {
            assertTrue("Second Life must request $cap", cap in slWanted)
            assertFalse("OpenSim must exclude $cap", cap in openSimWanted)
            assertFalse("Local grid must omit $cap", cap in localWanted)
        }
        assertFalse("UpdateAgentExperiences must not be requested on Second Life", "UpdateAgentExperiences" in slWanted)
        assertFalse("UpdateAgentExperiences must not be requested on OpenSim", "UpdateAgentExperiences" in openSimWanted)
        assertFalse("UpdateAgentExperiences must not be requested on Local grid", "UpdateAgentExperiences" in localWanted)
    }

    @Test
    fun decodeScriptQuestionParsesOptionalTrailingExperienceBlock() {
        val taskId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
        val itemId = UUID.fromString("11111111-bbbb-cccc-dddd-eeeeeeeeeeee")
        val expId = UUID.fromString("11111111-2222-3333-4444-555555556666")

        val withExperience = Messages.parse(
            Msg.ScriptQuestion,
            scriptQuestionBody(
                taskId = taskId,
                itemId = itemId,
                objectName = "Portal Archway",
                objectOwner = "Linden Experience",
                questions = 0x1010,
                experienceId = expId,
            ),
        ) as Incoming.ScriptQuestion
        assertEquals(taskId, withExperience.taskId)
        assertEquals(itemId, withExperience.itemId)
        assertEquals("Portal Archway", withExperience.objectName)
        assertEquals("Linden Experience", withExperience.objectOwner)
        assertEquals(0x1010, withExperience.questions)
        assertEquals(expId, withExperience.experienceId)

        val withNilExperience = Messages.parse(
            Msg.ScriptQuestion,
            scriptQuestionBody(
                taskId = taskId,
                itemId = itemId,
                objectName = "Standard Prim",
                objectOwner = "Builder Resident",
                questions = 0x0010,
                experienceId = Messages.NULL_UUID,
            ),
        ) as Incoming.ScriptQuestion
        assertNull("Nil ExperienceID must decode as null", withNilExperience.experienceId)

        val withoutExperience = Messages.parse(
            Msg.ScriptQuestion,
            scriptQuestionBody(
                taskId = taskId,
                itemId = itemId,
                objectName = "Legacy Prim",
                objectOwner = "OpenSim Builder",
                questions = 0x0010,
                experienceId = null,
            ),
        ) as Incoming.ScriptQuestion
        assertNull("Omitted Experience block must decode as null", withoutExperience.experienceId)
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
    fun parseExperienceSummaryAndEncodeExperiencePreferencesPayload() {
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

        val allowBytes = ExperienceProtocol.encodeExperiencePreferencesPutPayload(expId, AgentExperienceAction.ALLOW)
        assertNotNull(allowBytes)
        val allowMap = Llsd.parseXml(allowBytes!!).asLlsdMap()
        assertEquals("Allow", allowMap?.get(expId.toString()).asLlsdMap()?.get("permission"))

        val blockBytes = ExperienceProtocol.encodeExperiencePreferencesPutPayload(expId, AgentExperienceAction.BLOCK)
        assertNotNull(blockBytes)
        val blockMap = Llsd.parseXml(blockBytes!!).asLlsdMap()
        assertEquals("Block", blockMap?.get(expId.toString()).asLlsdMap()?.get("permission"))

        assertNull(ExperienceProtocol.encodeExperiencePreferencesPutPayload(expId, AgentExperienceAction.FORGET))
        assertEquals(
            "https://sim.example/cap/exp-prefs?experience=$expId",
            ExperienceProtocol.buildExperiencePreferencesDeleteUrl("https://sim.example/cap/exp-prefs", expId),
        )
        assertEquals(
            "http://127.0.0.1:9000/cap/exp-prefs?tok=1&experience=$expId",
            ExperienceProtocol.buildExperiencePreferencesDeleteUrl("http://127.0.0.1:9000/cap/exp-prefs?tok=1", expId),
        )
    }

    @Test
    fun parseExperienceSummaryMasksBomSentinelLogoLikeNull() {
        val expId = UUID.fromString("33333333-4444-5555-6666-777777778888")
        val bomUpper = UUID.fromString("ae2de45c-d252-50b8-5c6e-19f39ce79317")
        val invisible = UUID.fromString("38b86f85-2575-52a9-a531-23108d8da837")

        fun summaryWithLogo(logo: UUID) = ExperienceProtocol.parseExperienceSummary(
            raw = mapOf(
                "public_id" to expId,
                "name" to "Logo Experience",
                "logo" to logo,
            ),
            requestedExperienceId = expId,
        )
        // BoM sentinel names no experience logo texture: masked like null. Blank/invisible stay real.
        assertNull(summaryWithLogo(bomUpper)!!.logoId)
        assertEquals(invisible, summaryWithLogo(invisible)!!.logoId)
    }

    @Test
    fun parseExperienceSummaryRejectsMismatchedUuidAndSupportsExperienceIdKey() {
        val requestedId = UUID.fromString("33333333-4444-5555-6666-777777778888")
        val otherId = UUID.fromString("99999999-8888-7777-6666-555555554444")

        val mismatchedList = ExperienceProtocol.parseExperienceSummary(
            raw = mapOf(
                "experience_keys" to listOf(
                    mapOf(
                        "public_id" to otherId,
                        "name" to "Wrong Experience",
                        "description" to "Should never be returned for requestedId.",
                        "owner_name" to "Wrong Owner",
                    ),
                ),
            ),
            requestedExperienceId = requestedId,
        )
        assertNull("Mismatched experience_keys list must return null", mismatchedList)

        val emptyList = ExperienceProtocol.parseExperienceSummary(
            raw = mapOf("experience_keys" to emptyList<Any>()),
            requestedExperienceId = requestedId,
        )
        assertNull("Empty experience_keys list must return null", emptyList)

        val matchedViaExperienceIdKey = ExperienceProtocol.parseExperienceSummary(
            raw = mapOf(
                "experience_keys" to listOf(
                    mapOf(
                        "public_id" to otherId,
                        "name" to "Wrong Experience",
                    ),
                    mapOf(
                        "ExperienceID" to requestedId.toString(),
                        "name" to "Correct Experience",
                        "description" to "Matched via ExperienceID.",
                    ),
                ),
            ),
            requestedExperienceId = requestedId,
        )
        assertNotNull(matchedViaExperienceIdKey)
        assertEquals(requestedId, matchedViaExperienceIdKey!!.experienceId)
        assertEquals("Correct Experience", matchedViaExperienceIdKey.name)

        val mismatchedFlat = ExperienceProtocol.parseExperienceSummary(
            raw = mapOf(
                "public_id" to otherId,
                "name" to "Wrong Flat Experience",
                "description" to "Mismatched flat map.",
            ),
            requestedExperienceId = requestedId,
        )
        assertNull("Flat map with mismatched UUID must return null", mismatchedFlat)

        val matchedFlat = ExperienceProtocol.parseExperienceSummary(
            raw = mapOf(
                "ExperienceID" to requestedId,
                "name" to "Flat Experience",
            ),
            requestedExperienceId = requestedId,
        )
        assertNotNull(matchedFlat)
        assertEquals(requestedId, matchedFlat!!.experienceId)
        assertEquals("Flat Experience", matchedFlat.name)
    }

    @Test
    fun sessionKeepsRawPromptOnMismatchedExperienceInfoAndBackfillsOwnerNames() = runBlocking {
        FakeSim().use { sim ->
            val sc = testScope()
            val eq = ScriptedEventQueue()
            val expMismatch = UUID.fromString("10000000-0000-0000-0000-000000000010")
            val expWrong = UUID.fromString("10000000-0000-0000-0000-000000000099")
            val expBackfill = UUID.fromString("10000000-0000-0000-0000-000000000011")
            val ownerId = UUID.fromString("20000000-0000-0000-0000-000000000011")

            val http = ExperienceTestHttp { _, url, _ ->
                when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "EventQueueGet" to "https://caps.test/eq",
                                "GetExperienceInfo" to "https://caps.test/exp-info",
                                "GetExperiences" to "https://caps.test/get-exp",
                                "ExperiencePreferences" to "https://caps.test/exp-prefs",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url.endsWith("/eq") -> eq.pollResponse()

                    url == "https://caps.test/exp-info/id/?page_size=1&public_id=$expMismatch" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "experience_keys" to listOf(
                                    mapOf(
                                        "public_id" to expWrong,
                                        "name" to "Spoofed Experience",
                                        "description" to "Wrong metadata",
                                        "owner_name" to "Spoof Owner",
                                    ),
                                ),
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url == "https://caps.test/exp-info/id/?page_size=1&public_id=$expBackfill" -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "experience_keys" to listOf(
                                    mapOf(
                                        "public_id" to expBackfill,
                                        "name" to "Skyrail Transit",
                                        "description" to "Automated skyrail experience.",
                                        "agent_id" to ownerId,
                                    ),
                                ),
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val s = createTestViewerSession(http = http, scope = sc)
            try {
                s.connect(testLogin(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                val _ = s.capabilitiesSettled.awaitState(what = "capabilities settled") { it }

                // 1. Mismatched GetExperienceInfo reply keeps raw prompt with original UUID and object name.
                sim.inject(
                    Outgoing(
                        Msg.ScriptQuestion,
                        scriptQuestionBody(
                            taskId = UUID.randomUUID(),
                            itemId = UUID.randomUUID(),
                            objectName = "Raw Portal Prim",
                            objectOwner = "",
                            questions = 0x1010,
                            experienceId = expMismatch,
                        ),
                        true,
                    ),
                )
                val rawPrompt = s.experiencePermissions.awaitStateValue(what = "raw experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expMismatch }
                }

                // 2. Prompt enriched with ownerId but blank ownerName starts with dash placeholder, then backfills.
                sim.inject(
                    Outgoing(
                        Msg.ScriptQuestion,
                        scriptQuestionBody(
                            taskId = UUID.randomUUID(),
                            itemId = UUID.randomUUID(),
                            objectName = "Skyrail Gate",
                            objectOwner = "",
                            questions = 0x1010,
                            experienceId = expBackfill,
                        ),
                        true,
                    ),
                )
                val enrichedBeforeName = s.experiencePermissions.awaitStateValue(what = "enriched experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expBackfill && it.summary != null }
                }
                assertEquals("Skyrail Transit", enrichedBeforeName.displayTitle)
                assertEquals(ownerId, enrichedBeforeName.ownerId)

                val mismatchAfter = s.experiencePermissions.value.first { it.experienceId == expMismatch }
                assertNull("Mismatched GetExperienceInfo must not attach wrong summary", mismatchAfter.summary)
                assertEquals("Raw Portal Prim", mismatchAfter.displayTitle)
                assertEquals(expMismatch, rawPrompt.experienceId)

                val notifBeforeName = s.notifications.awaitStateValue(what = "experience notification created") { list ->
                    list.firstOrNull {
                        it.kind == NotificationKind.EXPERIENCE_PERMISSION &&
                            it.referenceId == s.experiencePermissionRefId(enrichedBeforeName) &&
                            it.title == "Skyrail Transit"
                    }
                }

                val backfilledPrompt = s.experiencePermissions.awaitStateValue(what = "backfilled experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expBackfill && it.displayOwner != "—" }
                }
                assertEquals("Pal Friendly", backfilledPrompt.ownerName)
                assertEquals("Pal Friendly", backfilledPrompt.summary?.ownerName)
                assertEquals("Pal Friendly", backfilledPrompt.displayOwner)

                val backfilledNotif = s.notifications.awaitStateValue(what = "backfilled experience notification") { list ->
                    list.firstOrNull {
                        it.id == notifBeforeName.id && it.subtitle.contains("Owner: Pal Friendly")
                    }
                }
                assertFalse("Dash placeholder must be replaced", backfilledNotif.subtitle.contains("Owner: —"))
            } finally {
                s.logout()
                sc.cancel()
            }
        }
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

            val prefPuts = CopyOnWriteArrayList<Map<String, Any?>>()
            val nextPrefStatus = AtomicInteger(200)

            val http = ExperienceTestHttp { method, url, body ->
                when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "EventQueueGet" to "https://caps.test/eq",
                                "GetExperienceInfo" to "https://caps.test/exp-info",
                                "GetExperiences" to "https://caps.test/get-exp",
                                "ExperiencePreferences" to "https://caps.test/exp-prefs",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url.endsWith("/eq") -> eq.pollResponse()

                    url == "https://caps.test/exp-info/id/?page_size=1&public_id=$expAllow" -> HttpResponse(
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

                    url.startsWith("https://caps.test/exp-info/id/") -> HttpResponse(503, ByteArray(0))

                    method == "PUT" && url == "https://caps.test/exp-prefs" -> {
                        val status = nextPrefStatus.get()
                        if (status in 200..299 && body.isNotEmpty()) {
                            Llsd.parseXml(body).asLlsdMap()?.let { prefPuts.add(it) }
                        }
                        HttpResponse(status, Llsd.toXml(mapOf("ok" to (status in 200..299))).toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val s = createTestViewerSession(http = http, scope = sc)
            try {
                s.connect(testLogin(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                val _ = s.capabilitiesSettled.awaitState(what = "capabilities settled") { it }

                // 0. Standard ScriptQuestion without Experience block still routes to standard scriptPermissions.
                val stdTaskId = UUID.randomUUID()
                val stdItemId = UUID.randomUUID()
                sim.inject(
                    Outgoing(
                        Msg.ScriptQuestion,
                        scriptQuestionBody(
                            taskId = stdTaskId,
                            itemId = stdItemId,
                            objectName = "Dance Ball",
                            objectOwner = "DJ Resident",
                            questions = 0x0010,
                            experienceId = null,
                        ),
                        true,
                    ),
                )
                val stdPrompt = s.scriptPermissions.awaitStateValue(what = "standard script permission prompt") { queue ->
                    queue.firstOrNull { it.taskId == stdTaskId && it.itemId == stdItemId }
                }
                assertEquals("Dance Ball", stdPrompt.objectName)
                assertTrue("Standard ScriptQuestion must not queue experiencePermissions", s.experiencePermissions.value.isEmpty())

                // 1. Live UDP ScriptQuestion with ExperienceID enriched via GetExperienceInfo -> ALLOW sends UDP ScriptAnswerYes.
                val allowTaskId = UUID.randomUUID()
                val allowItemId = UUID.randomUUID()
                val allowQuestions = 0x1010
                sim.inject(
                    Outgoing(
                        Msg.ScriptQuestion,
                        scriptQuestionBody(
                            taskId = allowTaskId,
                            itemId = allowItemId,
                            objectName = "Welcome Teleporter",
                            objectOwner = "",
                            questions = allowQuestions,
                            experienceId = expAllow,
                        ),
                        true,
                    ),
                )
                val enriched = s.experiencePermissions.awaitStateValue(what = "enriched experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expAllow && it.summary != null }
                }
                assertEquals("Portal Hub Experience", enriched.displayTitle)
                assertEquals("Governor Linden", enriched.displayOwner)
                assertEquals("Teleports and temporary HUDs in Welcome Hub.", enriched.displayDescription)
                assertEquals(allowTaskId, enriched.taskId)
                assertEquals(allowItemId, enriched.itemId)
                assertEquals(allowQuestions, enriched.questions)

                val linkedNotif = s.notifications.awaitStateValue(what = "enriched experience notification") { list ->
                    list.firstOrNull {
                        it.kind == NotificationKind.EXPERIENCE_PERMISSION &&
                            it.referenceId == s.experiencePermissionRefId(enriched) &&
                            it.title == "Portal Hub Experience"
                    }
                }
                assertEquals(NotificationStatus.UNREAD, linkedNotif.status)

                val allowAnswerDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(5_000) {
                        sim.inboundPackets.first { it.first == Msg.ScriptAnswerYes }
                    }
                }
                val okAllow = s.answerExperiencePermission(enriched, ExperiencePermissionDecision.ALLOW)
                assertTrue(okAllow.isSuccess)
                val (_, allowAnswerBody) = allowAnswerDeferred.await()
                val allowReader = WireReader(allowAnswerBody)
                val _ = allowReader.uuid() // AgentID
                val _ = allowReader.uuid() // SessionID
                assertEquals(allowTaskId, allowReader.uuid())
                assertEquals(allowItemId, allowReader.uuid())
                assertEquals(allowQuestions, allowReader.s32())
                assertTrue("ALLOW on live prompt uses UDP ScriptAnswerYes without ExperiencePreferences PUT", prefPuts.isEmpty())
                assertFalse(s.experiencePermissions.value.any { it.experienceId == expAllow })
                assertTrue(
                    s.chat.value.any { it.text.contains("[Experience Permissions] Allowed Portal Hub Experience") },
                )
                val resolvedAllow = s.notifications.value.first { it.id == linkedNotif.id }
                assertEquals(NotificationStatus.RESOLVED, resolvedAllow.status)
                assertEquals("Allowed", resolvedAllow.resolutionSummary)

                // 2. Fallback when GetExperienceInfo fails (HTTP 503) -> BLOCK sends ExperiencePreferences PUT + UDP ScriptAnswerYes(0).
                val blockTaskId = UUID.randomUUID()
                val blockItemId = UUID.randomUUID()
                sim.inject(
                    Outgoing(
                        Msg.ScriptQuestion,
                        scriptQuestionBody(
                            taskId = blockTaskId,
                            itemId = blockItemId,
                            objectName = "Untrusted Trap",
                            objectOwner = "",
                            questions = 0x1010,
                            experienceId = expBlock,
                        ),
                        true,
                    ),
                )
                val fallbackPrompt = s.experiencePermissions.awaitStateValue(what = "fallback experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expBlock }
                }
                assertEquals("Untrusted Trap", fallbackPrompt.displayTitle)

                // HTTP 500 on ExperiencePreferences PUT keeps the prompt actionable and returns failure.
                nextPrefStatus.set(500)
                val failedBlock = s.answerExperiencePermission(fallbackPrompt, ExperiencePermissionDecision.BLOCK)
                assertTrue("HTTP 500 must fail answerExperiencePermission(BLOCK)", failedBlock.isFailure)
                assertTrue(
                    "Prompt must stay actionable after HTTP error",
                    s.experiencePermissions.value.any { it.experienceId == expBlock },
                )

                // HTTP 200 succeeds, sends ExperiencePreferences PUT + UDP ScriptAnswerYes(0), removes prompt.
                nextPrefStatus.set(200)
                val blockAnswerDeferred = async(start = CoroutineStart.UNDISPATCHED) {
                    withTimeout(5_000) {
                        sim.inboundPackets.first { it.first == Msg.ScriptAnswerYes }
                    }
                }
                val okBlock = s.answerExperiencePermission(fallbackPrompt, ExperiencePermissionDecision.BLOCK)
                assertTrue(okBlock.isSuccess)
                assertEquals("Block", prefPuts.last()[expBlock.toString()].asLlsdMap()?.get("permission"))
                val (_, blockAnswerBody) = blockAnswerDeferred.await()
                val blockReader = WireReader(blockAnswerBody)
                val _ = blockReader.uuid() // AgentID
                val _ = blockReader.uuid() // SessionID
                assertEquals(blockTaskId, blockReader.uuid())
                assertEquals(blockItemId, blockReader.uuid())
                assertEquals(0, blockReader.s32())
                assertFalse(s.experiencePermissions.value.any { it.experienceId == expBlock })

                // 3. IGNORE dismisses locally without sending ExperiencePreferences PUT or UDP ScriptAnswerYes.
                val putsBeforeIgnore = prefPuts.size
                val answersBeforeIgnore = sim.packets.count { it.first == Msg.ScriptAnswerYes }
                sim.inject(
                    Outgoing(
                        Msg.ScriptQuestion,
                        scriptQuestionBody(
                            taskId = UUID.randomUUID(),
                            itemId = UUID.randomUUID(),
                            objectName = "Temporary Greeter",
                            objectOwner = "",
                            questions = 0x1010,
                            experienceId = expIgnore,
                        ),
                        true,
                    ),
                )
                val ignorePrompt = s.experiencePermissions.awaitStateValue(what = "ignore experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expIgnore }
                }
                val okIgnore = s.answerExperiencePermission(ignorePrompt, ExperiencePermissionDecision.IGNORE)
                assertTrue(okIgnore.isSuccess)
                assertEquals(putsBeforeIgnore, prefPuts.size)
                assertEquals(answersBeforeIgnore, sim.packets.count { it.first == Msg.ScriptAnswerYes })
                assertFalse(s.experiencePermissions.value.any { it.experienceId == expIgnore })
                val dismissedIgnore = s.notifications.value.first {
                    it.referenceId == s.experiencePermissionRefId(ignorePrompt)
                }
                assertEquals(NotificationStatus.DISMISSED, dismissedIgnore.status)
                assertEquals("Ignored", dismissedIgnore.resolutionSummary)

                // 4. ExperienceMessage surfaces in nearby chat and simulator alerts.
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

    @Test
    fun parseAgentExperiencesAndEncodeExperiencePreferencesActions() {
        val expA = UUID.fromString("aaaaaaaa-1111-2222-3333-444444444444")
        val expB = UUID.fromString("bbbbbbbb-1111-2222-3333-444444444444")
        val expC = UUID.fromString("cccccccc-1111-2222-3333-444444444444")

        val canonical = ExperienceProtocol.parseAgentExperiences(
            mapOf(
                "experiences" to listOf(expA, expA.toString(), UUID(0L, 0L), "not-a-uuid", expB.toString()),
                "blocked" to listOf(expC, UUID(0L, 0L)),
            ),
        )
        assertNotNull(canonical)
        assertEquals(listOf(expA, expB), canonical!!.allowed)
        assertEquals(listOf(expC), canonical.blocked)

        val alias = ExperienceProtocol.parseAgentExperiences(
            mapOf(
                "allowed" to listOf(expA.toString()),
                "blocked_experiences" to listOf(expB.toString()),
            ),
        )
        assertNotNull(alias)
        assertEquals(listOf(expA), alias!!.allowed)
        assertEquals(listOf(expB), alias.blocked)

        assertNull(ExperienceProtocol.parseAgentExperiences("invalid"))

        assertNull(ExperienceProtocol.encodeExperiencePreferencesPutPayload(expA, AgentExperienceAction.FORGET))
        assertEquals(
            "https://sim.example/cap/exp-prefs?experience=$expA",
            ExperienceProtocol.buildExperiencePreferencesDeleteUrl("https://sim.example/cap/exp-prefs", expA),
        )

        val allowMap = Llsd.parseXml(
            ExperienceProtocol.encodeExperiencePreferencesPutPayload(expB, AgentExperienceAction.ALLOW)!!,
        ).asLlsdMap()
        assertEquals("Allow", allowMap?.get(expB.toString()).asLlsdMap()?.get("permission"))

        val blockMap = Llsd.parseXml(
            ExperienceProtocol.encodeExperiencePreferencesPutPayload(expC, AgentExperienceAction.BLOCK)!!,
        ).asLlsdMap()
        assertEquals("Block", blockMap?.get(expC.toString()).asLlsdMap()?.get("permission"))
    }

    @Test
    fun buildGetExperienceInfoBatchUrlAndParseExperienceSummaries() {
        val expA = UUID.fromString("11111111-aaaa-bbbb-cccc-000000000001")
        val expB = UUID.fromString("11111111-aaaa-bbbb-cccc-000000000002")
        val expSpoof = UUID.fromString("11111111-aaaa-bbbb-cccc-000000000099")

        val batchUrl = ExperienceProtocol.buildGetExperienceInfoBatchUrl(
            capUrl = "https://sim.example/cap/exp-info",
            experienceIds = listOf(expA, expA, UUID(0L, 0L), expB),
        )
        assertEquals(
            "https://sim.example/cap/exp-info/id/?page_size=2&public_id=$expA&public_id=$expB",
            batchUrl,
        )

        val batchUrlTrailingSlash = ExperienceProtocol.buildGetExperienceInfoBatchUrl(
            capUrl = "https://sim.example/cap/exp-info/",
            experienceIds = listOf(expA),
        )
        assertEquals(
            "https://sim.example/cap/exp-info/id/?page_size=1&public_id=$expA",
            batchUrlTrailingSlash,
        )

        val batchUrlWithExistingQuery = ExperienceProtocol.buildGetExperienceInfoBatchUrl(
            capUrl = "https://sim.example/cap/exp-info?foo=1",
            experienceIds = listOf(expA),
        )
        assertEquals(
            "https://sim.example/cap/exp-info/id/?foo=1&page_size=1&public_id=$expA",
            batchUrlWithExistingQuery,
        )

        val httpCapUrl = ExperienceProtocol.buildGetExperienceInfoBatchUrl(
            capUrl = "http://127.0.0.1:9000/cap/exp-info",
            experienceIds = listOf(expA),
        )
        assertEquals(
            "http://127.0.0.1:9000/cap/exp-info/id/?page_size=1&public_id=$expA",
            httpCapUrl,
        )

        val summaries = ExperienceProtocol.parseExperienceSummaries(
            raw = mapOf(
                "experience_keys" to listOf(
                    mapOf(
                        "public_id" to expA,
                        "name" to "General Adventure",
                        "description" to "PG quest",
                        "maturity" to 13,
                        "slurl" to "secondlife://Welcome%20Hub/128/128/25",
                    ),
                    mapOf(
                        "public_id" to expSpoof,
                        "name" to "Spoofed",
                        "description" to "Should be rejected",
                        "maturity" to 42,
                    ),
                    mapOf(
                        "ExperienceID" to expB.toString(),
                        "name" to "Moderate Venue",
                        "maturity" to 21,
                    ),
                ),
            ),
            requestedExperienceIds = listOf(expA, expB),
        )
        assertEquals(2, summaries.size)
        assertEquals(expA, summaries[0].experienceId)
        assertEquals("General", summaries[0].maturityLabel)
        assertEquals("secondlife://Welcome%20Hub/128/128/25", summaries[0].slurl)
        assertEquals(expB, summaries[1].experienceId)
        assertEquals("Moderate", summaries[1].maturityLabel)
    }

    @Test
    fun sessionLazySyncsAgentExperiencesCachesSummariesReusesOnPromptsAndClearsOnDisconnect() = runBlocking {
        FakeSim().use { sim ->
            val sc = testScope()
            val eq = ScriptedEventQueue()
            val expAllowed = UUID.fromString("30000000-0000-0000-0000-000000000001")
            val expBlocked = UUID.fromString("30000000-0000-0000-0000-000000000002")
            val expLiveNew = UUID.fromString("30000000-0000-0000-0000-000000000003")
            val ownerId = UUID.fromString("40000000-0000-0000-0000-000000000001")

            val getExpHits = AtomicInteger(0)
            val expInfoHits = AtomicInteger(0)
            val prefPuts = CopyOnWriteArrayList<Map<String, Any?>>()
            val prefDeletes = CopyOnWriteArrayList<String>()
            val nextUpdateStatus = AtomicInteger(200)

            val http = ExperienceTestHttp { method, url, body ->
                when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "EventQueueGet" to "https://caps.test/eq",
                                "GetExperiences" to "https://caps.test/get-exp",
                                "GetExperienceInfo" to "https://caps.test/exp-info",
                                "ExperiencePreferences" to "https://caps.test/exp-prefs",
                            ),
                        ).toByteArray(Charsets.UTF_8),
                    )

                    url.endsWith("/eq") -> eq.pollResponse()

                    method == "GET" && url == "https://caps.test/get-exp" -> {
                        val _ = getExpHits.incrementAndGet()
                        HttpResponse(
                            200,
                            Llsd.toXml(
                                mapOf(
                                    "experiences" to listOf(expAllowed),
                                    "blocked" to listOf(expBlocked),
                                ),
                            ).toByteArray(Charsets.UTF_8),
                        )
                    }

                    method == "GET" && url.startsWith("https://caps.test/exp-info/id/") -> {
                        val _ = expInfoHits.incrementAndGet()
                        val keys = buildList<Map<String, Any?>> {
                            if (url.contains("public_id=$expAllowed")) {
                                add(
                                    mapOf(
                                        "public_id" to expAllowed,
                                        "name" to "Skyrail Network",
                                        "description" to "Fast transit across regions.",
                                        "agent_id" to ownerId,
                                        "maturity" to 13,
                                        "slurl" to "secondlife://Skyrail/128/128/30",
                                    ),
                                )
                            }
                            if (url.contains("public_id=$expBlocked")) {
                                add(
                                    mapOf(
                                        "public_id" to expBlocked,
                                        "name" to "Noisy Club HUD",
                                        "description" to "Venue HUD.",
                                        "owner_name" to "Club Host",
                                        "maturity" to 21,
                                    ),
                                )
                            }
                            if (url.contains("public_id=$expLiveNew")) {
                                add(
                                    mapOf(
                                        "public_id" to expLiveNew,
                                        "name" to "Live Quest",
                                        "description" to "Interactive quest.",
                                        "owner_name" to "Quest Master",
                                        "maturity" to 13,
                                    ),
                                )
                            }
                        }
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("experience_keys" to keys)).toByteArray(Charsets.UTF_8),
                        )
                    }

                    method == "PUT" && url == "https://caps.test/exp-prefs" -> {
                        val status = nextUpdateStatus.get()
                        if (status in 200..299 && body.isNotEmpty()) {
                            Llsd.parseXml(body).asLlsdMap()?.let { prefPuts.add(it) }
                        }
                        HttpResponse(status, Llsd.toXml(mapOf("ok" to (status in 200..299))).toByteArray(Charsets.UTF_8))
                    }

                    method == "DELETE" && url.startsWith("https://caps.test/exp-prefs?experience=") -> {
                        val status = nextUpdateStatus.get()
                        if (status in 200..299) {
                            prefDeletes.add(url)
                        }
                        HttpResponse(status, Llsd.toXml(mapOf("ok" to (status in 200..299))).toByteArray(Charsets.UTF_8))
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val s = createTestViewerSession(http = http, scope = sc)
            try {
                s.connect(testLogin(sim.socket.localPort, sim.agent, "https://caps.test/seed"))

                // 1. Lazy sync: GetExperiences must NOT be fetched at login.
                val initial = s.agentExperiences.awaitStateValue(what = "experience caps available") {
                    it.takeIf { st -> st.capabilitiesAvailable && st.canManage }
                }
                assertFalse(initial.loaded)
                assertEquals(0, getExpHits.get())
                assertEquals(0, expInfoHits.get())

                // 2. First refresh fetches GetExperiences once and batch-fetches uncached summaries once.
                val refresh1 = s.refreshAgentExperiences(force = false)
                assertTrue(refresh1.isSuccess)
                assertEquals(1, getExpHits.get())
                assertEquals(1, expInfoHits.get())
                assertEquals(listOf(expAllowed), s.agentExperiences.value.allowedIds)
                assertEquals(listOf(expBlocked), s.agentExperiences.value.blockedIds)
                assertEquals("Skyrail Network", s.agentExperiences.value.summaries[expAllowed]?.name)
                assertEquals("Noisy Club HUD", s.agentExperiences.value.summaries[expBlocked]?.name)

                // Owner name backfill from FakeSim UUIDNameReply updates cached summary.
                val backfilledState = s.agentExperiences.awaitStateValue(what = "cached summary owner backfill") { st ->
                    st.takeIf { it.summaries[expAllowed]?.ownerName == "Pal Friendly" }
                }
                assertEquals("Pal Friendly", backfilledState.summaries[expAllowed]?.ownerName)

                // 3. Non-forced refresh reuses loaded lists and cached summaries with zero extra HTTP calls.
                val refresh2 = s.refreshAgentExperiences(force = false)
                assertTrue(refresh2.isSuccess)
                assertEquals(1, getExpHits.get())
                assertEquals(1, expInfoHits.get())

                // 4. Repeat permission prompt for an already-cached Experience hits cache (zero GetExperienceInfo calls).
                sim.inject(
                    Outgoing(
                        Msg.ScriptQuestion,
                        scriptQuestionBody(
                            taskId = UUID.randomUUID(),
                            itemId = UUID.randomUUID(),
                            objectName = "Skyrail Gate",
                            objectOwner = "",
                            questions = 0x1010,
                            experienceId = expAllowed,
                        ),
                        true,
                    ),
                )
                val cachedPrompt = s.experiencePermissions.awaitStateValue(what = "cached experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expAllowed }
                }
                assertNotNull(cachedPrompt.summary)
                assertEquals("Skyrail Network", cachedPrompt.displayTitle)
                assertEquals("Pal Friendly", cachedPrompt.displayOwner)
                assertEquals("Repeat prompt must reuse cached summary", 1, expInfoHits.get())

                // 5. Failed FORGET keeps entry in allowedIds.
                nextUpdateStatus.set(500)
                val failedForget = s.updateAgentExperience(expAllowed, AgentExperienceAction.FORGET)
                assertTrue(failedForget.isFailure)
                assertTrue(expAllowed in s.agentExperiences.value.allowedIds)

                // 6. Successful FORGET sends DELETE ?experience=<uuid>, removes entry, and logs audit line.
                nextUpdateStatus.set(200)
                val okForget = s.updateAgentExperience(expAllowed, AgentExperienceAction.FORGET)
                assertTrue(okForget.isSuccess)
                assertEquals("https://caps.test/exp-prefs?experience=$expAllowed", prefDeletes.last())
                assertFalse(expAllowed in s.agentExperiences.value.allowedIds)
                assertTrue(
                    s.chat.value.any { it.text.contains("[Experience Permissions] Forgot Skyrail Network") },
                )

                // 7. ALLOW on blocked entry sends PUT {"<uuid>": {"permission": "Allow"}}; BLOCK sends "Block".
                val okAllow = s.updateAgentExperience(expBlocked, AgentExperienceAction.ALLOW)
                assertTrue(okAllow.isSuccess)
                assertEquals("Allow", prefPuts.last()[expBlocked.toString()].asLlsdMap()?.get("permission"))
                assertTrue(expBlocked in s.agentExperiences.value.allowedIds)
                assertFalse(expBlocked in s.agentExperiences.value.blockedIds)

                val okBlock = s.updateAgentExperience(expBlocked, AgentExperienceAction.BLOCK)
                assertTrue(okBlock.isSuccess)
                assertEquals("Block", prefPuts.last()[expBlocked.toString()].asLlsdMap()?.get("permission"))
                assertFalse(expBlocked in s.agentExperiences.value.allowedIds)
                assertTrue(expBlocked in s.agentExperiences.value.blockedIds)

                // 8. Answering a live prompt updates cached Experience lists without manual reload.
                sim.inject(
                    Outgoing(
                        Msg.ScriptQuestion,
                        scriptQuestionBody(
                            taskId = UUID.randomUUID(),
                            itemId = UUID.randomUUID(),
                            objectName = "Quest Pedestal",
                            objectOwner = "",
                            questions = 0x1010,
                            experienceId = expLiveNew,
                        ),
                        true,
                    ),
                )
                val livePrompt = s.experiencePermissions.awaitStateValue(what = "live new experience prompt") { queue ->
                    queue.firstOrNull { it.experienceId == expLiveNew && it.summary != null }
                }
                assertEquals(2, expInfoHits.get())
                val liveAllow = s.answerExperiencePermission(livePrompt, ExperiencePermissionDecision.ALLOW)
                assertTrue(liveAllow.isSuccess)
                assertTrue(expLiveNew in s.agentExperiences.value.allowedIds)
                assertEquals("Live Quest", s.agentExperiences.value.summaries[expLiveNew]?.name)
                assertEquals(1, getExpHits.get())

                // 9. Logout clears Experience lists and metadata cache.
                s.logout()
                val cleared = s.agentExperiences.value
                assertTrue(cleared.allowedIds.isEmpty())
                assertTrue(cleared.blockedIds.isEmpty())
                assertTrue(cleared.summaries.isEmpty())
                assertFalse(cleared.loaded)
                assertFalse(cleared.capabilitiesAvailable)
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun sessionWithoutExperienceCapsReportsUnsupportedWithoutIssuingRequests() = runBlocking {
        FakeSim().use { sim ->
            val sc = testScope()
            val eq = ScriptedEventQueue()
            val unexpectedExpCalls = AtomicInteger(0)

            val http = ExperienceTestHttp { _, url, _ ->
                when {
                    url.endsWith("/seed") -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq")).toByteArray(Charsets.UTF_8),
                    )

                    url.endsWith("/eq") -> eq.pollResponse()

                    else -> {
                        val _ = unexpectedExpCalls.incrementAndGet()
                        HttpResponse(404, ByteArray(0))
                    }
                }
            }

            val s = createTestViewerSession(http = http, scope = sc)
            try {
                s.connect(testLogin(sim.socket.localPort, sim.agent, "https://caps.test/seed"))
                val refresh = s.refreshAgentExperiences(force = true)
                assertTrue(refresh.isSuccess)
                assertFalse(s.agentExperiences.value.capabilitiesAvailable)
                assertFalse(s.agentExperiences.value.canManage)
                assertEquals(0, unexpectedExpCalls.get())

                val writeResult = s.updateAgentExperience(
                    UUID.fromString("50000000-0000-0000-0000-000000000001"),
                    AgentExperienceAction.FORGET,
                )
                assertTrue(writeResult.isFailure)
                assertEquals(0, unexpectedExpCalls.get())
            } finally {
                s.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun teleportPrunesNonAttachedExperiencePermissionPromptsAndExpiresNotifications() = runBlocking {
        FakeSim("Origin", 1000, 1001).use { origin ->
            FakeSim("Destination", 2000, 2001).use { dest ->
                val sc = testScope()
                val eq = ScriptedEventQueue()
                val http = ExperienceTestHttp { _, url, _ ->
                    when {
                        url.endsWith("/seed") -> HttpResponse(
                            200,
                            Llsd.toXml(mapOf("EventQueueGet" to "https://caps.test/eq")).toByteArray(Charsets.UTF_8),
                        )

                        url.endsWith("/eq") -> eq.pollResponse()

                        else -> HttpResponse(404, ByteArray(0))
                    }
                }

                val s = createTestViewerSession(http = http, scope = sc)
                try {
                    s.connect(testLogin(origin.socket.localPort, origin.agent, "https://caps.test/seed"))
                    val _ = s.capabilitiesSettled.awaitState(what = "origin capabilities settled") { it }

                    val wornAttachId = UUID.fromString("60000000-0000-4000-8000-000000000001")
                    val worldObjId = UUID.fromString("60000000-0000-4000-8000-000000000002")
                    val unknownObjId = UUID.fromString("60000000-0000-4000-8000-000000000003")
                    val expWorld = UUID.fromString("60000000-0000-4000-8000-000000000011")
                    val expUnknownObj = UUID.fromString("60000000-0000-4000-8000-000000000012")
                    val expAttached = UUID.fromString("60000000-0000-4000-8000-000000000013")

                    s.scene.putForTest(
                        SimObject(
                            localId = 1L,
                            fullId = origin.agent,
                            parentId = 0L,
                            pcode = PCode.AVATAR,
                            attachmentPoint = 0,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 800L,
                            fullId = wornAttachId,
                            parentId = 1L,
                            pcode = PCode.PRIM,
                            attachmentPoint = AttachmentPoint.HUD_TOP_RIGHT,
                        ),
                    )
                    s.scene.putForTest(
                        SimObject(
                            localId = 801L,
                            fullId = worldObjId,
                            parentId = 0L,
                            pcode = PCode.PRIM,
                            attachmentPoint = 0,
                        ),
                    )

                    origin.inject(
                        Outgoing(
                            Msg.ScriptQuestion,
                            scriptQuestionBody(
                                taskId = worldObjId,
                                itemId = UUID.randomUUID(),
                                objectName = "Region Portal",
                                objectOwner = "Portal Owner",
                                questions = 0x1010,
                                experienceId = expWorld,
                            ),
                            true,
                        ),
                    )
                    origin.inject(
                        Outgoing(
                            Msg.ScriptQuestion,
                            scriptQuestionBody(
                                taskId = unknownObjId,
                                itemId = UUID.randomUUID(),
                                objectName = "Unknown Source",
                                objectOwner = "Unknown Owner",
                                questions = 0x1010,
                                experienceId = expUnknownObj,
                            ),
                            true,
                        ),
                    )
                    origin.inject(
                        Outgoing(
                            Msg.ScriptQuestion,
                            scriptQuestionBody(
                                taskId = wornAttachId,
                                itemId = UUID.randomUUID(),
                                objectName = "Worn Quest HUD",
                                objectOwner = "HUD Owner",
                                questions = 0x1010,
                                experienceId = expAttached,
                            ),
                            true,
                        ),
                    )

                    val queued = s.experiencePermissions.awaitState(what = "3 experience prompts queued") { it.size == 3 }
                    val _ = s.notifications.awaitState(what = "3 experience notifications recorded") { it.size == 3 }
                    val _ = s.unreadNotificationCount.awaitState(what = "3 unread experience notifications recorded") { it == 3 }
                    val worldRef = s.experiencePermissionRefId(queued.first { it.experienceId == expWorld })
                    val unknownObjRef = s.experiencePermissionRefId(queued.first { it.experienceId == expUnknownObj })
                    val attachedRef = s.experiencePermissionRefId(queued.first { it.experienceId == expAttached })

                    s.enterSimulator(
                        ip = "127.0.0.1",
                        port = dest.socket.localPort,
                        seedCapability = "",
                        isRegionCrossing = false,
                        startCapabilities = false,
                    )

                    assertEquals(listOf(expAttached), s.experiencePermissions.value.map { it.experienceId })
                    assertEquals(1, s.unreadNotificationCount.value)

                    val worldNotif = s.notifications.value.first { it.referenceId == worldRef }
                    assertEquals(NotificationKind.EXPERIENCE_PERMISSION, worldNotif.kind)
                    assertEquals(NotificationStatus.EXPIRED, worldNotif.status)
                    assertEquals("Expired (left region)", worldNotif.resolutionSummary)

                    val unknownObjNotif = s.notifications.value.first { it.referenceId == unknownObjRef }
                    assertEquals(NotificationKind.EXPERIENCE_PERMISSION, unknownObjNotif.kind)
                    assertEquals(NotificationStatus.EXPIRED, unknownObjNotif.status)
                    assertEquals("Expired (left region)", unknownObjNotif.resolutionSummary)

                    val attachedNotif = s.notifications.value.first { it.referenceId == attachedRef }
                    assertEquals(NotificationStatus.UNREAD, attachedNotif.status)
                } finally {
                    s.logout()
                    sc.cancel()
                }
            }
        }
    }

    @Test
    fun experienceMessageEnforcesObjectExperienceChildPrimAndNameMutes() = runBlocking {
        val sc = testScope()
        val noHttp = ExperienceTestHttp { _, _, _ -> HttpResponse(404, ByteArray(0)) }
        val s = createTestViewerSession(
            http = noHttp,
            scope = sc,
            clock = { 30_000L },
        )
        try {
            val mutedObjectId = UUID.randomUUID()
            val rootPrimId = UUID.randomUUID()
            val childPrimId = UUID.randomUUID()
            val mutedExperienceId = UUID.randomUUID()
            val unmutedExperienceId = UUID.randomUUID()
            val unmutedObjectId = UUID.randomUUID()

            s.scene.putForTest(
                SimObject(localId = 900L, fullId = rootPrimId, parentId = 0L, pcode = PCode.PRIM),
            )
            s.scene.putForTest(
                SimObject(localId = 901L, fullId = childPrimId, parentId = 900L, pcode = PCode.PRIM),
            )

            s.applyMuteEntries(
                listOf(
                    MuteEntry(type = MuteType.OBJECT, id = mutedObjectId, name = "Muted Portal"),
                    MuteEntry(type = MuteType.OBJECT, id = rootPrimId, name = "Muted Root"),
                    MuteEntry(type = MuteType.BY_NAME, id = Messages.NULL_UUID, name = "Noisy Object"),
                    MuteEntry(type = MuteType.AGENT, id = mutedExperienceId, name = "Muted Exp"),
                    MuteEntry(type = MuteType.BY_NAME, id = Messages.NULL_UUID, name = "Banned Experience"),
                ),
                persistToCache = false,
            )

            // 1. Muted objectId suppressed.
            s.onEvent(
                SimEvent(
                    "ExperienceMessage",
                    mapOf(
                        "Message" to "Blocked by objectId",
                        "experience_id" to unmutedExperienceId,
                        "experience_name" to "Quest Engine",
                        "object_id" to mutedObjectId,
                        "object_name" to "Muted Portal",
                    ),
                ),
            )
            // 2. Muted objectName (BY_NAME) suppressed even when experienceName is non-blank.
            s.onEvent(
                SimEvent(
                    "ExperienceMessage",
                    mapOf(
                        "Message" to "Blocked by objectName despite experienceName",
                        "experience_id" to unmutedExperienceId,
                        "experience_name" to "Quest Engine",
                        "object_id" to unmutedObjectId,
                        "object_name" to "Noisy Object",
                    ),
                ),
            )
            // 3. Child prim objectId whose linkset root is muted suppressed.
            s.onEvent(
                SimEvent(
                    "ExperienceMessage",
                    mapOf(
                        "Message" to "Blocked by child prim linkset root",
                        "experience_id" to unmutedExperienceId,
                        "experience_name" to "Quest Engine",
                        "object_id" to childPrimId,
                        "object_name" to "Child Prim",
                    ),
                ),
            )
            // 4. Muted experienceId suppressed.
            s.onEvent(
                SimEvent(
                    "ExperienceMessage",
                    mapOf(
                        "Message" to "Blocked by experienceId",
                        "experience_id" to mutedExperienceId,
                        "experience_name" to "Other Exp",
                        "object_id" to unmutedObjectId,
                        "object_name" to "Clean Object",
                    ),
                ),
            )
            // 5. Muted experienceName (BY_NAME) suppressed.
            s.onEvent(
                SimEvent(
                    "ExperienceMessage",
                    mapOf(
                        "Message" to "Blocked by experienceName",
                        "experience_id" to unmutedExperienceId,
                        "experience_name" to "Banned Experience",
                        "object_id" to unmutedObjectId,
                        "object_name" to "Clean Object",
                    ),
                ),
            )

            assertTrue("All muted ExperienceMessage alerts must be suppressed", s.notifications.value.isEmpty())

            // 6. Unmuted ExperienceMessage still surfaces normally.
            s.onEvent(
                SimEvent(
                    "ExperienceMessage",
                    mapOf(
                        "Message" to "Welcome to the quest!",
                        "experience_id" to unmutedExperienceId,
                        "experience_name" to "Quest Engine",
                        "object_id" to unmutedObjectId,
                        "object_name" to "Clean Object",
                        "Modal" to true,
                    ),
                ),
            )

            assertEquals(1, s.notifications.value.size)
            assertEquals("Welcome to the quest!", s.notifications.value.single().body)
            assertTrue(s.notifications.value.single().modal)
        } finally {
            sc.cancel()
        }
    }
}
