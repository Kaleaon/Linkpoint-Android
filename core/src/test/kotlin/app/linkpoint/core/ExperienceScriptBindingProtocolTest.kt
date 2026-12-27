package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.BulkScriptRecompileItemState
import app.linkpoint.core.model.BulkScriptRecompileSkipReason
import app.linkpoint.core.model.ObjectPermissionsLogic
import app.linkpoint.core.model.ScriptTarget
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.ExperienceProtocol
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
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

class ExperienceScriptBindingProtocolTest {

    @Test
    fun capsWantedIncludesGetCreatorExperiencesAndGetMetadataAndOpenSimExcludesThem() {
        assertTrue("Caps.WANTED must request GetCreatorExperiences", "GetCreatorExperiences" in Caps.WANTED)
        assertTrue("Caps.WANTED must request GetMetadata", "GetMetadata" in Caps.WANTED)

        val slWanted = Caps.wantedFor(GridPlatform.SECOND_LIFE)
        assertTrue("Second Life wanted caps must include GetCreatorExperiences", "GetCreatorExperiences" in slWanted)
        assertTrue("Second Life wanted caps must include GetMetadata", "GetMetadata" in slWanted)

        val openSimWanted = Caps.wantedFor(GridPlatform.OPENSIM)
        assertFalse("OpenSim wanted caps must exclude GetCreatorExperiences", "GetCreatorExperiences" in openSimWanted)
        assertFalse("OpenSim wanted caps must exclude GetMetadata", "GetMetadata" in openSimWanted)
    }

    @Test
    fun experienceProtocolParsesCreatorExperiencesAndTaskScriptMetadata() {
        val xp1 = UUID.fromString("11111111-1111-4111-8111-111111111111")
        val xp2 = UUID.fromString("22222222-2222-4222-8222-222222222222")
        val objectId = UUID.fromString("33333333-3333-4333-8333-333333333333")
        val itemId = UUID.fromString("44444444-4444-4444-8444-444444444444")

        val parsedIds = ExperienceProtocol.parseCreatorExperiences(
            mapOf(
                "experience_ids" to listOf(
                    xp1,
                    xp1.toString(),
                    Messages.NULL_UUID,
                    "not-a-uuid",
                    xp2.toString(),
                ),
            ),
        )
        assertEquals(listOf(xp1, xp2), parsedIds)
        assertNull(ExperienceProtocol.parseCreatorExperiences("invalid-non-map"))

        val encodedMetadataReq = ExperienceProtocol.encodeGetMetadataPayload(
            objectId = objectId,
            itemId = itemId,
        )
        val decodedReq = Llsd.parseXml(encodedMetadataReq).asLlsdMap()
        assertNotNull(decodedReq)
        assertEquals(objectId, decodedReq!!["object-id"])
        assertEquals(itemId, decodedReq["item-id"])
        assertEquals(listOf("experience"), decodedReq["fields"].asLlsdList())

        val boundMeta = ExperienceProtocol.parseTaskScriptMetadata(mapOf("experience" to xp1))
        assertEquals(xp1, boundMeta?.experienceId)

        val unboundMeta = ExperienceProtocol.parseTaskScriptMetadata(mapOf("experience" to Messages.NULL_UUID))
        assertNotNull(unboundMeta)
        assertNull(unboundMeta!!.experienceId)

        val emptyMeta = ExperienceProtocol.parseTaskScriptMetadata(emptyMap<String, Any?>())
        assertNotNull(emptyMeta)
        assertNull(emptyMeta!!.experienceId)

        assertNull(ExperienceProtocol.parseTaskScriptMetadata(listOf("malformed")))
    }

    @Test
    fun fetchCreatorExperiencesAndTaskScriptExperienceResolveNamesViaGetExperienceInfo() = runBlocking {
        val xpPortal = UUID.fromString("aaaaaaaa-1111-4111-8111-aaaaaaaaaaaa")
        val xpArena = UUID.fromString("bbbbbbbb-2222-4222-8222-bbbbbbbbbbbb")
        val taskId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val seedUrl = "https://sim.example.test/seed"
        val creatorCap = "https://sim.example.test/cap/get-creator-experiences"
        val metadataCap = "https://sim.example.test/cap/get-metadata"
        val infoCap = "https://sim.example.test/cap/get-experience-info"
        val metadataRequests = CopyOnWriteArrayList<Map<String, Any?>>()

        FakeSim().use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url == creatorCap -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("experience_ids" to listOf(xpPortal, xpArena))).toByteArray(),
                    )

                    url.startsWith(infoCap) -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "experience_keys" to listOf(
                                    mapOf(
                                        "public_id" to xpPortal,
                                        "name" to "Portal Grid",
                                        "description" to "Instant regional portals",
                                    ),
                                    mapOf(
                                        "public_id" to xpArena,
                                        "name" to "Arena Hub",
                                        "description" to "Combat arena controller",
                                    ),
                                ),
                            ),
                        ).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "GetCreatorExperiences" to creatorCap,
                                "GetMetadata" to metadataCap,
                                "GetExperienceInfo" to infoCap,
                            ),
                        ).toByteArray(),
                    )

                    metadataCap -> {
                        val req = Llsd.parseXml(body).asLlsdMap().orEmpty()
                        metadataRequests += req
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("experience" to xpPortal)).toByteArray(),
                        )
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                val _ = session.capabilities.awaitStateValue(what = "experience caps") { caps ->
                    if ("GetCreatorExperiences" in caps && "GetMetadata" in caps) caps else null
                }

                val creatorResult = session.fetchCreatorExperiences()
                assertTrue("fetchCreatorExperiences should succeed", creatorResult.isSuccess)
                val summaries = creatorResult.getOrThrow()
                assertEquals(listOf(xpPortal, xpArena), summaries.map { it.experienceId })
                assertEquals(listOf("Portal Grid", "Arena Hub"), summaries.map { it.name })

                val metaResult = session.fetchTaskScriptExperience(taskId, itemId)
                assertTrue("fetchTaskScriptExperience should succeed", metaResult.isSuccess)
                assertEquals(xpPortal, metaResult.getOrThrow())
                assertEquals(1, metadataRequests.size)
                assertEquals(taskId, metadataRequests[0]["object-id"])
                assertEquals(itemId, metadataRequests[0]["item-id"])
                assertEquals(listOf("experience"), metadataRequests[0]["fields"].asLlsdList())
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun fetchTaskScriptExperienceReturnsFailureOnHttpErrorAndMalformedResponse() = runBlocking {
        val taskId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val seedUrl = "https://sim.example.test/seed"
        val metadataCap = "https://sim.example.test/cap/get-metadata"
        val callCount = AtomicInteger(0)

        FakeSim().use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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
                    seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(mapOf("GetMetadata" to metadataCap)).toByteArray(),
                    )

                    metadataCap -> if (callCount.incrementAndGet() == 1) {
                        HttpResponse(503, ByteArray(0))
                    } else {
                        HttpResponse(200, "<llsd><array><string>not-a-map</string></array></llsd>".toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                val _ = session.capabilities.awaitStateValue(what = "GetMetadata cap") { caps ->
                    if ("GetMetadata" in caps) caps else null
                }

                val httpFailure = session.fetchTaskScriptExperience(taskId, itemId)
                assertTrue("HTTP 503 must return failure", httpFailure.isFailure)

                val malformedFailure = session.fetchTaskScriptExperience(taskId, itemId)
                assertTrue("Malformed LLSD must return failure", malformedFailure.isFailure)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun saveTaskScriptSerializesExperienceWhenProvidedAndSaveAgentScriptNeverIncludesExperience() = runBlocking {
        val taskId = UUID.randomUUID()
        val itemId = UUID.randomUUID()
        val xpId = UUID.fromString("cccccccc-3333-4333-8333-cccccccccccc")
        val seedUrl = "https://sim.example.test/seed"
        val updateTaskCap = "https://sim.example.test/cap/update-script-task"
        val updateAgentCap = "https://sim.example.test/cap/update-script-agent"
        val uploaderUrl = "https://sim.example.test/upload/script"

        val taskPayloads = CopyOnWriteArrayList<Map<String, Any?>>()
        val agentPayloads = CopyOnWriteArrayList<Map<String, Any?>>()

        FakeSim().use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO)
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
                    seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "UpdateScriptTask" to updateTaskCap,
                                "UpdateScriptAgent" to updateAgentCap,
                            ),
                        ).toByteArray(),
                    )

                    updateTaskCap -> {
                        taskPayloads += Llsd.parseXml(body).asLlsdMap().orEmpty()
                        HttpResponse(200, Llsd.toXml(mapOf("uploader" to uploaderUrl)).toByteArray())
                    }

                    updateAgentCap -> {
                        agentPayloads += Llsd.parseXml(body).asLlsdMap().orEmpty()
                        HttpResponse(200, Llsd.toXml(mapOf("uploader" to uploaderUrl)).toByteArray())
                    }

                    uploaderUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "compiled" to true,
                                "new_asset" to UUID.randomUUID(),
                            ),
                        ).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, seedCapability = seedUrl))
                val _ = session.capabilities.awaitStateValue(what = "script upload caps") { caps ->
                    if ("UpdateScriptTask" in caps && "UpdateScriptAgent" in caps) caps else null
                }

                val boundResult = session.saveTaskScript(
                    taskId = taskId,
                    itemId = itemId,
                    source = "default { state_entry() {} }",
                    target = ScriptTarget.MONO,
                    running = true,
                    experienceId = xpId,
                )
                assertTrue(boundResult.compiled)

                val unboundResult = session.saveTaskScript(
                    taskId = taskId,
                    itemId = itemId,
                    source = "default { state_entry() {} }",
                    target = ScriptTarget.MONO,
                    running = true,
                    experienceId = null,
                )
                assertTrue(unboundResult.compiled)

                val agentResult = session.saveAgentScript(
                    itemId = itemId,
                    source = "default { state_entry() {} }",
                    target = ScriptTarget.MONO,
                )
                assertTrue(agentResult.compiled)

                assertEquals(2, taskPayloads.size)
                assertEquals(xpId, taskPayloads[0]["experience"])
                assertFalse("Unbound task script must omit experience key", taskPayloads[1].containsKey("experience"))
                assertEquals(1, agentPayloads.size)
                assertFalse("UpdateScriptAgent must never include experience key", agentPayloads[0].containsKey("experience"))
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    @Test
    fun bulkScriptRecompilePreservesAuthorizedExperienceSkipsUnauthorizedAndFailsSafelyOnMetadataError() = runBlocking {
        val taskId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val authorizedXp = UUID.fromString("dddddddd-4444-4444-8444-dddddddddddd")
        val unauthorizedXp = UUID.fromString("eeeeeeee-5555-4555-8555-eeeeeeeeeeee")

        val authorizedScriptId = UUID.randomUUID()
        val unauthorizedScriptId = UUID.randomUUID()
        val plainScriptId = UUID.randomUUID()
        val metadataErrorScriptId = UUID.randomUUID()

        val scripts = listOf(
            TaskInventoryItem(
                itemId = authorizedScriptId,
                parentId = taskId,
                assetId = UUID.randomUUID(),
                name = "PortalGate.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            TaskInventoryItem(
                itemId = unauthorizedScriptId,
                parentId = taskId,
                assetId = UUID.randomUUID(),
                name = "OtherCreatorXp.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            TaskInventoryItem(
                itemId = plainScriptId,
                parentId = taskId,
                assetId = UUID.randomUUID(),
                name = "PlainDoor.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
            TaskInventoryItem(
                itemId = metadataErrorScriptId,
                parentId = taskId,
                assetId = UUID.randomUUID(),
                name = "MetadataBroken.lsl",
                description = "",
                assetType = 10,
                invType = 10,
                ownerId = ownerId,
                ownerMask = ObjectPermissionsLogic.PERM_ALL,
            ),
        )

        val seedUrl = "https://sim.example.test/seed"
        val viewerAssetCap = "https://sim.example.test/cap/viewer-asset"
        val updateTaskCap = "https://sim.example.test/cap/update-script-task"
        val creatorCap = "https://sim.example.test/cap/get-creator-experiences"
        val metadataCap = "https://sim.example.test/cap/get-metadata"

        val creatorFetchCount = AtomicInteger(0)
        val uploadedExperienceByItem = linkedMapOf<UUID, UUID?>()

        FakeSim().use { sim ->
            val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            val http = object : Http {
                override suspend fun get(
                    url: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url == creatorCap -> {
                        creatorFetchCount.incrementAndGet()
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("experience_ids" to listOf(authorizedXp))).toByteArray(),
                        )
                    }

                    url.startsWith(viewerAssetCap) -> HttpResponse(
                        200,
                        "default { state_entry() {} }".toByteArray(Charsets.UTF_8),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when {
                    url == seedUrl -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "ViewerAsset" to viewerAssetCap,
                                "UpdateScriptTask" to updateTaskCap,
                                "GetCreatorExperiences" to creatorCap,
                                "GetMetadata" to metadataCap,
                            ),
                        ).toByteArray(),
                    )

                    url == metadataCap -> {
                        val req = Llsd.parseXml(body).asLlsdMap().orEmpty()
                        when (req["item-id"] as? UUID) {
                            authorizedScriptId -> HttpResponse(
                                200,
                                Llsd.toXml(mapOf("experience" to authorizedXp)).toByteArray(),
                            )

                            unauthorizedScriptId -> HttpResponse(
                                200,
                                Llsd.toXml(mapOf("experience" to unauthorizedXp)).toByteArray(),
                            )

                            plainScriptId -> HttpResponse(
                                200,
                                Llsd.toXml(mapOf("experience" to Messages.NULL_UUID)).toByteArray(),
                            )

                            metadataErrorScriptId -> HttpResponse(500, ByteArray(0))

                            else -> HttpResponse(404, ByteArray(0))
                        }
                    }

                    url == updateTaskCap -> {
                        val req = Llsd.parseXml(body).asLlsdMap().orEmpty()
                        val itemId = req["item_id"] as UUID
                        uploadedExperienceByItem[itemId] = req["experience"] as? UUID
                        HttpResponse(
                            200,
                            Llsd.toXml(mapOf("uploader" to "https://sim.example.test/upload/$itemId")).toByteArray(),
                        )
                    }

                    url.startsWith("https://sim.example.test/upload/") -> HttpResponse(
                        200,
                        Llsd.toXml(
                            mapOf(
                                "state" to "complete",
                                "compiled" to true,
                                "new_asset" to UUID.randomUUID(),
                            ),
                        ).toByteArray(),
                    )

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val session = createTestViewerSession(http, sc)
            try {
                session.connect(loginResult(sim, agentId = ownerId, seedCapability = seedUrl))
                val _ = session.capabilities.awaitStateValue(what = "bulk recompile experience caps") { caps ->
                    if ("GetMetadata" in caps && "GetCreatorExperiences" in caps && "UpdateScriptTask" in caps) caps else null
                }
                sim.inject(
                    Outgoing(
                        Msg.ObjectProperties,
                        buildObjectPropertiesBody(
                            objectId = taskId,
                            ownerId = ownerId,
                            ownerMask = ObjectPermissionsLogic.PERM_ALL,
                            name = "Portal Device",
                        ),
                        true,
                    ),
                )
                val _ = session.objectProperties.awaitStateValue(what = "object properties") { it[taskId] }

                val finalProgress = session.recompileTaskScripts(
                    taskId = taskId,
                    scripts = scripts,
                    target = ScriptTarget.MONO,
                )

                assertFalse(finalProgress.cancelled)
                assertEquals("Creator experiences must be fetched once per bulk recompile", 1, creatorFetchCount.get())
                assertEquals(2, finalProgress.compiledCount)
                assertEquals(1, finalProgress.skippedCount)
                assertEquals(1, finalProgress.failedCount)

                assertEquals(BulkScriptRecompileItemState.COMPILED, finalProgress.results[0].state)
                assertEquals(BulkScriptRecompileItemState.SKIPPED, finalProgress.results[1].state)
                assertEquals(BulkScriptRecompileSkipReason.EXPERIENCE_UNAUTHORIZED, finalProgress.results[1].skipReason)
                assertEquals(BulkScriptRecompileItemState.COMPILED, finalProgress.results[2].state)
                assertEquals(BulkScriptRecompileItemState.FAILED, finalProgress.results[3].state)

                assertEquals(authorizedXp, uploadedExperienceByItem[authorizedScriptId])
                assertTrue("Plain script should compile without experience UUID", plainScriptId in uploadedExperienceByItem)
                assertNull(uploadedExperienceByItem[plainScriptId])
                assertFalse("Unauthorized script must never be uploaded", unauthorizedScriptId in uploadedExperienceByItem)
                assertFalse("Metadata-failed script must never be uploaded blindly", metadataErrorScriptId in uploadedExperienceByItem)
            } finally {
                session.logout()
                sc.cancel()
            }
        }
    }

    private fun loginResult(
        sim: FakeSim,
        agentId: UUID = sim.agent,
        seedCapability: String,
    ): LoginResult = LoginResult(
        agentId = agentId.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 12345,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = seedCapability,
        firstName = "Test",
        lastName = "Creator",
        regionX = 256000,
        regionY = 256000,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun buildObjectPropertiesBody(
        objectId: UUID,
        ownerId: UUID,
        ownerMask: Long,
        name: String,
    ): ByteArray = WireWriter()
        .u8(1)
        .uuid(objectId)
        .uuid(ownerId)
        .uuid(ownerId)
        .uuid(Messages.NULL_UUID)
        .u64(0L)
        .u32(ownerMask)
        .u32(ownerMask)
        .u32(0L)
        .u32(0L)
        .u32(0L)
        .s32(0)
        .u8(0)
        .s32(0)
        .u8(0)
        .u8(0)
        .u8(0)
        .u32(0L)
        .s16(0)
        .uuid(Messages.NULL_UUID)
        .uuid(Messages.NULL_UUID)
        .uuid(Messages.NULL_UUID)
        .uuid(Messages.NULL_UUID)
        .str1(name)
        .str1("")
        .str1("")
        .str1("")
        .bin1(ByteArray(0))
        .toByteArray()
}
