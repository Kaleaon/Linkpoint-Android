package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.tools.RlvaAuditOutcome
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaOwnerVerificationMode
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaTrustPreset
import app.linkpoint.core.tools.RlvaVisionSphereState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.Executors

class RlvaSafetyHubTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private fun ownerSayPacket(
        fromName: String,
        sourceId: UUID,
        ownerId: UUID,
        message: String,
    ): ByteArray = WireWriter().apply {
        str1(fromName)
        uuid(sourceId)
        uuid(ownerId)
        u8(2) // sourceType = object
        u8(8) // chatType = owner say
        u8(1) // audible
        f32(128f)
        f32(128f)
        f32(24f)
        str2(message)
    }.toByteArray()

    @Test
    fun classifyCommandMapsAllSixCategories() {
        assertEquals(RlvaCommandCategory.MOVEMENT_AND_SIT, RlvaEngine.classifyCommand("sit"))
        assertEquals(RlvaCommandCategory.MOVEMENT_AND_SIT, RlvaEngine.classifyCommand("unsit"))
        assertEquals(RlvaCommandCategory.MOVEMENT_AND_SIT, RlvaEngine.classifyCommand("fly"))
        assertEquals(RlvaCommandCategory.MOVEMENT_AND_SIT, RlvaEngine.classifyCommand("alwaysrun"))

        assertEquals(RlvaCommandCategory.TELEPORT_AND_MAP, RlvaEngine.classifyCommand("tpto"))
        assertEquals(RlvaCommandCategory.TELEPORT_AND_MAP, RlvaEngine.classifyCommand("tplure"))
        assertEquals(RlvaCommandCategory.TELEPORT_AND_MAP, RlvaEngine.classifyCommand("showworldmap"))

        assertEquals(RlvaCommandCategory.OUTFIT_AND_INVENTORY, RlvaEngine.classifyCommand("detach"))
        assertEquals(RlvaCommandCategory.OUTFIT_AND_INVENTORY, RlvaEngine.classifyCommand("remoutfit"))
        assertEquals(RlvaCommandCategory.OUTFIT_AND_INVENTORY, RlvaEngine.classifyCommand("showinv"))
        assertEquals(RlvaCommandCategory.OUTFIT_AND_INVENTORY, RlvaEngine.classifyCommand("viewtexture"))

        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("sendchat"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("sendim"))
        assertEquals(RlvaCommandCategory.CHAT_AND_IM, RlvaEngine.classifyCommand("shownames"))

        assertEquals(RlvaCommandCategory.CAMERA_AND_VISION, RlvaEngine.classifyCommand("camunlock"))
        assertEquals(RlvaCommandCategory.CAMERA_AND_VISION, RlvaEngine.classifyCommand("setsphere"))
        assertEquals(RlvaCommandCategory.CAMERA_AND_VISION, RlvaEngine.classifyCommand("camdistmax"))

        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, RlvaEngine.classifyCommand("setenv"))
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, RlvaEngine.classifyCommand("rez"))
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, RlvaEngine.classifyCommand("fartouch"))
    }

    @Test
    fun trustPolicyBlocksDisallowedCategoryWhileAllowingEnabledCategoryAndReleases() {
        val rlva = RlvaEngine(enabled = true)
        val chairId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        rlva.trustPolicy = RlvaTrustPolicy.forPreset(RlvaTrustPreset.FURNITURE_SAFE)

        // @unsit=n belongs to MOVEMENT_AND_SIT (allowed in Furniture Safe),
        // while @detach=force, @remoutfit=force, @showinv=n, and @viewtexture=n belong to OUTFIT_AND_INVENTORY (blocked).
        val effects = rlva.processCommand(
            objectId = chairId,
            objectName = "Velvet Chair",
            rawMessage = "@unsit=n,detach=force,remoutfit=force,showinv=n,viewtexture=n",
            ownerId = ownerId,
            timestampMs = 1_000L,
        )

        assertFalse("Expected @unsit=n to apply under Furniture Safe", rlva.canUnsit())
        assertTrue("Expected @showinv=n to be blocked under Furniture Safe", rlva.canOpenInventory())
        assertTrue("Expected @viewtexture=n to be blocked under Furniture Safe", rlva.canViewTexture())
        assertTrue("Expected @detach=force and @remoutfit=force effects to be blocked", effects.isEmpty())

        val log = rlva.auditLog()
        assertEquals(5, log.size)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, log[0].outcome)
        assertEquals("@viewtexture=n", log[0].rawCommand)
        assertEquals(RlvaCommandCategory.OUTFIT_AND_INVENTORY, log[0].category)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, log[1].outcome)
        assertEquals("@showinv=n", log[1].rawCommand)
        assertEquals(RlvaCommandCategory.OUTFIT_AND_INVENTORY, log[1].category)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, log[2].outcome)
        assertEquals("@remoutfit=force", log[2].rawCommand)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, log[3].outcome)
        assertEquals("@detach=force", log[3].rawCommand)
        assertEquals(RlvaAuditOutcome.APPLIED, log[4].outcome)
        assertEquals("@unsit=n", log[4].rawCommand)

        // Even if MOVEMENT_AND_SIT is later disabled, releasing with =y or @clear must still succeed.
        rlva.trustPolicy = rlva.trustPolicy.withCategoryAllowed(RlvaCommandCategory.MOVEMENT_AND_SIT, false)
        val _ = rlva.processCommand(chairId, "Velvet Chair", "@unsit=y", ownerId = ownerId, timestampMs = 2_000L)
        assertTrue("Expected @unsit=y release to bypass category block", rlva.canUnsit())

        // @version query must also stay allowed for furniture handshakes.
        val versionEffects = rlva.processCommand(chairId, "Velvet Chair", "@version=4444", ownerId = ownerId, timestampMs = 3_000L)
        assertEquals(1, versionEffects.size)
        assertTrue(versionEffects.first() is RlvaEffect.ReplyOnChannel)
    }

    @Test
    fun furnitureSafeToCustomClearsNonOwnerSafeCategories() {
        val updated = RlvaTrustPolicy.forPreset(RlvaTrustPreset.FURNITURE_SAFE)
            .withCategoryAllowed(RlvaCommandCategory.OUTFIT_AND_INVENTORY, true)

        assertEquals(RlvaTrustPreset.CUSTOM, updated.preset)
        assertFalse(updated.allowNonOwnerSafeCategories)
        assertTrue(updated.isCategoryAllowed(RlvaCommandCategory.MOVEMENT_AND_SIT))
        assertTrue(updated.isCategoryAllowed(RlvaCommandCategory.OUTFIT_AND_INVENTORY))
        assertFalse(updated.isCategoryAllowed(RlvaCommandCategory.MOVEMENT_AND_SIT, ownerAuthorized = false))
        assertFalse(updated.isCategoryAllowed(RlvaCommandCategory.OUTFIT_AND_INVENTORY, ownerAuthorized = false))
    }

    @Test
    fun nonOwnerProcessCommandClampsToFurnitureSafeCategoriesEvenWhenAllCategoriesEnabled() {
        val rlva = RlvaEngine(enabled = true)
        val chairId = UUID.randomUUID()
        val strangerOwnerId = UUID.randomUUID()

        rlva.trustPolicy = RlvaTrustPolicy(
            preset = RlvaTrustPreset.CUSTOM,
            allowedCategories = RlvaCommandCategory.entries.toSet(),
            allowNonOwnerSafeCategories = true,
        )

        val effects = rlva.processCommand(
            objectId = chairId,
            objectName = "Public Chair",
            rawMessage = "@unsit=n,tpto:100/200/30=force,detach=force,remoutfit=force,sendchat=n",
            ownerId = strangerOwnerId,
            timestampMs = 1_000L,
            ownerAuthorized = false,
        )

        assertTrue("Expected non-furniture effects to be blocked for non-owner", effects.isEmpty())
        assertFalse("Expected @unsit=n to apply for non-owner under safe category clamp", rlva.canUnsit())
        assertTrue("Expected @sendchat=n to be blocked for non-owner", rlva.canSendChat())

        val log = rlva.auditLog()
        assertEquals(5, log.size)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, log[0].outcome)
        assertEquals("@sendchat=n", log[0].rawCommand)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, log[1].outcome)
        assertEquals("@remoutfit=force", log[1].rawCommand)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, log[2].outcome)
        assertEquals("@detach=force", log[2].rawCommand)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, log[3].outcome)
        assertEquals("@tpto:100/200/30=force", log[3].rawCommand)
        assertEquals(RlvaAuditOutcome.APPLIED, log[4].outcome)
        assertEquals("@unsit=n", log[4].rawCommand)
    }

    @Test
    fun nonOwnerGetStatusAllIsBlockedWhileAuthorizedOwnerReceivesAllLocksAndGetStatusIsSelfScoped() {
        val rlva = RlvaEngine(enabled = true)
        val collarId = UUID.randomUUID()
        val chairId = UUID.randomUUID()
        val selfOwnerId = UUID.randomUUID()
        val strangerOwnerId = UUID.randomUUID()

        rlva.trustPolicy = RlvaTrustPolicy.forPreset(RlvaTrustPreset.STRICT_OWNER_ONLY)
        val _ = rlva.processCommand(
            objectId = collarId,
            objectName = "Owner Collar",
            rawMessage = "@tplure=n",
            ownerId = selfOwnerId,
            timestampMs = 1_000L,
            ownerAuthorized = true,
        )

        rlva.trustPolicy = RlvaTrustPolicy.forPreset(RlvaTrustPreset.FURNITURE_SAFE)
        val _ = rlva.processCommand(
            objectId = chairId,
            objectName = "Public Chair",
            rawMessage = "@unsit=n",
            ownerId = strangerOwnerId,
            timestampMs = 2_000L,
            ownerAuthorized = false,
        )

        val nonOwnerAllEffects = rlva.processCommand(
            objectId = chairId,
            objectName = "Public Chair",
            rawMessage = "@getstatusall=4444",
            ownerId = strangerOwnerId,
            timestampMs = 3_000L,
            ownerAuthorized = false,
        )
        assertTrue("Expected non-owner @getstatusall to return no reply effects", nonOwnerAllEffects.isEmpty())
        val blockedEntry = rlva.auditLog().first()
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, blockedEntry.outcome)
        assertEquals("@getstatusall=4444", blockedEntry.rawCommand)

        val nonOwnerSelfEffects = rlva.processCommand(
            objectId = chairId,
            objectName = "Public Chair",
            rawMessage = "@getstatus=4444",
            ownerId = strangerOwnerId,
            timestampMs = 4_000L,
            ownerAuthorized = false,
        )
        assertTrue("Expected non-owner @getstatus to return no reply effects under FURNITURE_SAFE", nonOwnerSelfEffects.isEmpty())
        val blockedStatusEntry = rlva.auditLog().first()
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, blockedStatusEntry.outcome)
        assertEquals("@getstatus=4444", blockedStatusEntry.rawCommand)

        val ownerSelfEffects = rlva.processCommand(
            objectId = collarId,
            objectName = "Owner Collar",
            rawMessage = "@getstatus=4444",
            ownerId = selfOwnerId,
            timestampMs = 4_500L,
            ownerAuthorized = true,
        )
        assertEquals(listOf(RlvaEffect.ReplyOnChannel(4444, "/tplure")), ownerSelfEffects)

        val ownerAllEffects = rlva.processCommand(
            objectId = collarId,
            objectName = "Owner Collar",
            rawMessage = "@getstatusall=4445",
            ownerId = selfOwnerId,
            timestampMs = 5_000L,
            ownerAuthorized = true,
        )
        assertEquals(listOf(RlvaEffect.ReplyOnChannel(4445, "/tplure/unsit")), ownerAllEffects)
    }

    @Test
    fun auditLogRingBufferEvictsOldestAt100EntriesAndClears() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        repeat(125) { idx ->
            val _ = rlva.processCommand(
                objectId = objId,
                objectName = "Relay $idx",
                rawMessage = "@fly=n",
                ownerId = ownerId,
                timestampMs = idx.toLong(),
            )
        }

        val log = rlva.auditLog()
        assertEquals(RlvaEngine.MAX_AUDIT_LOG_ENTRIES, log.size)
        assertEquals(124L, log.first().timestampMs)
        assertEquals(25L, log.last().timestampMs)

        rlva.clearAuditLog()
        assertTrue(rlva.auditLog().isEmpty())
    }

    @Test
    fun releaseRlvaObjectClearsOnlyTargetObjectAndRefreshesSessionStateFlows() = runTest {
        val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
        val session = createTestViewerSession(http, backgroundScope)
        session.setRlvaEnabled(true)

        val chairId = UUID.randomUUID()
        val collarId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        val _ = session.rlva.processCommand(chairId, "Velvet Chair", "@unsit=n,setsphere=n", ownerId = ownerId)
        val _ = session.rlva.processCommand(collarId, "Obsidian Collar", "@tplure=n", ownerId = ownerId)
        session.setRlvaEnabled(true)

        assertEquals(3, session.rlvaRestrictions.value.size)
        assertTrue(session.rlvaVisionSphere.value.active)

        session.releaseRlvaObject(chairId)

        assertEquals(1, session.rlvaRestrictions.value.size)
        assertEquals(collarId, session.rlvaRestrictions.value.single().objectId)
        assertEquals("tplure", session.rlvaRestrictions.value.single().behaviour)
        assertEquals(RlvaVisionSphereState.INACTIVE, session.rlvaVisionSphere.value)
        assertTrue(session.rlva.canUnsit())
        assertFalse(session.rlva.canAcceptTeleportLure())
    }

    @Test
    fun unauthorizedOwnerSayRecordsRejectedOwnerAuditEntryAndFurnitureSafeAppliesAllowedCategories() = runBlocking {
        FakeSim("SafetyHub", 1000, 1001).use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http, scope)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 43,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "",
                    firstName = "Test",
                    lastName = "Resident",
                    regionX = sim.gridX * 256,
                    regionY = sim.gridY * 256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                val _ = session.region.awaitState(what = "SafetyHub region") { it?.name == "SafetyHub" }

                val strangerOwnerId = UUID.randomUUID()
                val relayObjectId = UUID.randomUUID()

                session.setRlvaEnabled(true)
                session.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY)
                session.setRlvaTrustPolicy(RlvaTrustPolicy.forPreset(RlvaTrustPreset.STRICT_OWNER_ONLY))

                sim.inject(
                    Outgoing(
                        Msg.ChatFromSimulator,
                        ownerSayPacket("Club Relay", relayObjectId, strangerOwnerId, "@tpto:100/200/30=force"),
                        reliable = true,
                    ),
                )

                val rejectedLog = session.rlvaAuditLog.awaitState(what = "REJECTED_OWNER audit entry") { log ->
                    log.any { it.outcome == RlvaAuditOutcome.REJECTED_OWNER && it.objectId == relayObjectId }
                }
                val entry = rejectedLog.first()
                assertEquals(RlvaAuditOutcome.REJECTED_OWNER, entry.outcome)
                assertEquals(strangerOwnerId, entry.ownerId)
                assertEquals(relayObjectId, entry.objectId)
                assertEquals("Club Relay", entry.objectName)
                assertEquals("@tpto:100/200/30=force", entry.rawCommand)
                assertEquals(RlvaCommandCategory.TELEPORT_AND_MAP, entry.category)

                // Switching to Furniture Safe allows @unsit=n from non-owner while blocking @detach=n with BLOCKED_BY_POLICY.
                session.setRlvaTrustPolicy(RlvaTrustPolicy.forPreset(RlvaTrustPreset.FURNITURE_SAFE))
                sim.inject(
                    Outgoing(
                        Msg.ChatFromSimulator,
                        ownerSayPacket("Lounge Chair", relayObjectId, strangerOwnerId, "@unsit=n,detach=n"),
                        reliable = true,
                    ),
                )

                val _ = session.rlvaRestrictions.awaitState(what = "Furniture Safe @unsit=n restriction") { restrictions ->
                    restrictions.any { it.objectId == relayObjectId && it.behaviour == "unsit" }
                }
                val updatedLog = session.rlvaAuditLog.awaitState(what = "3 audit entries") { it.size >= 3 }
                assertFalse("Expected @unsit=n to apply under Furniture Safe", session.rlva.canUnsit())
                assertEquals(1, session.rlvaRestrictions.value.size)
                assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, updatedLog[0].outcome)
                assertEquals(RlvaAuditOutcome.APPLIED, updatedLog[1].outcome)
                assertEquals(RlvaAuditOutcome.REJECTED_OWNER, updatedLog[2].outcome)

                session.clearRlvaAuditLog()
                assertTrue(session.rlvaAuditLog.value.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun clearAllPreservesAuditLogByDefaultAndClearsAuditLogWhenRequested() {
        val rlva = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()

        val _ = rlva.processCommand(
            objectId = objId,
            objectName = "Grid A Relay",
            rawMessage = "@fly=n",
            ownerId = ownerId,
            timestampMs = 1_000L,
        )
        assertFalse(rlva.canFly())
        assertEquals(1, rlva.auditLog().size)

        // Default clearAll() preserves audit history for in-session inspection.
        rlva.clearAll()
        assertTrue(rlva.canFly())
        assertEquals(1, rlva.auditLog().size)

        val _ = rlva.processCommand(
            objectId = objId,
            objectName = "Grid A Relay",
            rawMessage = "@unsit=n",
            ownerId = ownerId,
            timestampMs = 2_000L,
        )
        assertFalse(rlva.canUnsit())
        assertEquals(2, rlva.auditLog().size)

        // clearAll(clearAuditLog = true) clears restrictions and the audit log buffer.
        rlva.clearAll(clearAuditLog = true)
        assertTrue(rlva.canUnsit())
        assertTrue(rlva.auditLog().isEmpty())
    }

    @Test
    fun logoutClearsRlvaAuditLogWhileInSessionClearAndDisablePreserveAuditLog() = runBlocking {
        FakeSim("AuditLogoutSim", 1002, 1003).use { sim ->
            val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
            val scope = CoroutineScope(SupervisorJob() + dispatcher)
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val session = createTestViewerSession(http, scope)
            try {
                val login = LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = UUID.randomUUID().toString(),
                    secureSessionId = "",
                    circuitCode = 44,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "",
                    firstName = "Test",
                    lastName = "Resident",
                    regionX = sim.gridX * 256,
                    regionY = sim.gridY * 256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                )
                session.connect(login)
                val _ = session.region.awaitState(what = "AuditLogoutSim region") { it?.name == "AuditLogoutSim" }

                val collarId = UUID.randomUUID()
                session.setRlvaEnabled(true)
                session.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY)
                session.setRlvaTrustPolicy(RlvaTrustPolicy.forPreset(RlvaTrustPreset.STRICT_OWNER_ONLY))

                sim.inject(
                    Outgoing(
                        Msg.ChatFromSimulator,
                        ownerSayPacket("GridA Collar", collarId, sim.agent, "@fly=n"),
                        reliable = true,
                    ),
                )
                val _ = session.rlvaAuditLog.awaitState(what = "GridA Collar audit entry") { log ->
                    log.any { it.objectId == collarId && it.rawCommand == "@fly=n" }
                }
                assertFalse(session.rlva.canFly())

                // Emergency clear and toggling RLVa off in-session keep audit history inspectable.
                session.clearRlvaRestrictions()
                assertTrue(session.rlva.canFly())
                assertEquals(1, session.rlvaAuditLog.value.size)
                assertEquals(1, session.rlva.auditLog().size)

                session.setRlvaEnabled(false)
                assertEquals(1, session.rlvaAuditLog.value.size)
                assertEquals(1, session.rlva.auditLog().size)

                // Session logout clears both the StateFlow and the engine audit buffer.
                session.logout()
                assertTrue("Expected rlvaAuditLog StateFlow to be empty after logout", session.rlvaAuditLog.value.isEmpty())
                assertTrue("Expected rlva.auditLog() buffer to be empty after logout", session.rlva.auditLog().isEmpty())
            } finally {
                session.logout()
                scope.cancel()
                dispatcher.close()
            }
        }
    }

    @Test
    fun reconnectingToSecondGridDoesNotResurfacePriorGridAuditEntries() = runBlocking {
        FakeSim("GridOneSim", 1010, 1011).use { simA ->
            FakeSim("GridTwoSim", 2010, 2011).use { simB ->
                val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
                val scope = CoroutineScope(SupervisorJob() + dispatcher)
                val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
                val session = createTestViewerSession(http, scope)
                try {
                    fun loginFor(sim: FakeSim, circuitCode: Int) = LoginResult(
                        agentId = sim.agent.toString(),
                        sessionId = UUID.randomUUID().toString(),
                        secureSessionId = "",
                        circuitCode = circuitCode,
                        simIp = "127.0.0.1",
                        simPort = sim.socket.localPort,
                        seedCapability = "",
                        firstName = "Test",
                        lastName = "Resident",
                        regionX = sim.gridX * 256,
                        regionY = sim.gridY * 256,
                        message = "",
                        buddies = emptyList(),
                        inventoryRootId = null,
                        mfaHash = null,
                        raw = emptyMap(),
                    )

                    session.setRlvaEnabled(true)
                    session.setRlvaOwnerVerificationMode(RlvaOwnerVerificationMode.OWNER_ONLY)
                    session.setRlvaTrustPolicy(RlvaTrustPolicy.forPreset(RlvaTrustPreset.STRICT_OWNER_ONLY))

                    // Connect to first grid and record both accepted and rejected RLVa commands.
                    session.connect(loginFor(simA, circuitCode = 51))
                    val _ = session.region.awaitState(what = "GridOneSim region") { it?.name == "GridOneSim" }

                    val gridAObjectId = UUID.randomUUID()
                    val gridAStrangerOwnerId = UUID.randomUUID()
                    simA.inject(
                        Outgoing(
                            Msg.ChatFromSimulator,
                            ownerSayPacket("GridOne Relay", gridAObjectId, simA.agent, "@fly=n"),
                            reliable = true,
                        ),
                    )
                    simA.inject(
                        Outgoing(
                            Msg.ChatFromSimulator,
                            ownerSayPacket("GridOne Stranger", gridAObjectId, gridAStrangerOwnerId, "@tplure=n"),
                            reliable = true,
                        ),
                    )
                    val _ = session.rlvaAuditLog.awaitState(what = "GridOne audit entries") { it.size >= 2 }

                    // Logout and reconnect to second grid.
                    session.logout()
                    assertTrue(session.rlvaAuditLog.value.isEmpty())
                    assertTrue(session.rlva.auditLog().isEmpty())

                    // Seed a stale engine entry before connect to also verify resetSharedSessionState clears it.
                    val staleObjectId = UUID.randomUUID()
                    val _ = session.rlva.processCommand(
                        objectId = staleObjectId,
                        objectName = "Stale PreConnect Relay",
                        rawMessage = "@fly=n",
                        ownerId = simA.agent,
                        timestampMs = 500L,
                    )
                    assertEquals(1, session.rlva.auditLog().size)

                    session.connect(loginFor(simB, circuitCode = 52))
                    val _ = session.region.awaitState(what = "GridTwoSim region") { it?.name == "GridTwoSim" }
                    assertTrue("Expected empty rlvaAuditLog on new grid connect", session.rlvaAuditLog.value.isEmpty())
                    assertTrue("Expected empty rlva.auditLog() on new grid connect", session.rlva.auditLog().isEmpty())

                    // New accepted and rejected commands on GridTwo must publish only GridTwo entries.
                    val gridBObjectId = UUID.randomUUID()
                    val gridBStrangerOwnerId = UUID.randomUUID()
                    simB.inject(
                        Outgoing(
                            Msg.ChatFromSimulator,
                            ownerSayPacket("GridTwo Stranger", gridBObjectId, gridBStrangerOwnerId, "@tpto:10/20/30=force"),
                            reliable = true,
                        ),
                    )
                    val rejectedOnly = session.rlvaAuditLog.awaitState(what = "GridTwo rejected audit entry") { log ->
                        log.any { it.objectId == gridBObjectId && it.outcome == RlvaAuditOutcome.REJECTED_OWNER }
                    }
                    assertEquals(1, rejectedOnly.size)
                    assertEquals("GridTwo Stranger", rejectedOnly.single().objectName)

                    simB.inject(
                        Outgoing(
                            Msg.ChatFromSimulator,
                            ownerSayPacket("GridTwo Cuff", gridBObjectId, simB.agent, "@unsit=n"),
                            reliable = true,
                        ),
                    )
                    val gridBLog = session.rlvaAuditLog.awaitState(what = "GridTwo accepted + rejected audit entries") { it.size >= 2 }
                    assertEquals(2, gridBLog.size)
                    assertTrue(
                        "Prior grid entries must not reappear after reconnecting to a second grid",
                        gridBLog.all { it.objectId == gridBObjectId },
                    )
                    assertEquals(gridBLog, session.rlva.auditLog())
                } finally {
                    session.logout()
                    scope.cancel()
                    dispatcher.close()
                }
            }
        }
    }
}
