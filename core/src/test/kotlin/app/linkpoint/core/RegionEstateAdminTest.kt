package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.EstateAccessDeltaFlags
import app.linkpoint.core.model.EstateAccessListFlags
import app.linkpoint.core.model.EstateOwnerReply
import app.linkpoint.core.model.RegionFlags
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.SessionNoticeReason
import app.linkpoint.core.model.SimWideDeletesFlags
import app.linkpoint.core.model.ViewerNotice
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.TextureTransform
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors

class RegionEstateAdminTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun regionAndEstateFlagBitsMatchOfficialAssignments() {
        // RegionFlags (llregionflags.h): every bit pinned, including the
        // high bits that overflow a signed 32-bit int on the wire.
        assertEquals(1L shl 0, RegionFlags.ALLOW_DAMAGE)
        assertEquals(1L shl 1, RegionFlags.ALLOW_LANDMARK)
        assertEquals(1L shl 2, RegionFlags.ALLOW_SET_HOME)
        assertEquals(1L shl 3, RegionFlags.RESET_HOME_ON_TELEPORT)
        assertEquals(1L shl 4, RegionFlags.SUN_FIXED)
        assertEquals(1L shl 5, RegionFlags.ALLOW_ACCESS_OVERRIDE)
        assertEquals(1L shl 6, RegionFlags.BLOCK_TERRAFORM)
        assertEquals(1L shl 7, RegionFlags.BLOCK_LAND_RESELL)
        assertEquals(1L shl 8, RegionFlags.SANDBOX)
        assertEquals(1L shl 9, RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE)
        assertEquals(1L shl 12, RegionFlags.DISABLE_COLLISIONS)
        assertEquals(1L shl 13, RegionFlags.DISABLE_SCRIPTS)
        assertEquals(1L shl 14, RegionFlags.DISABLE_PHYSICS)
        assertEquals(1L shl 15, RegionFlags.EXTERNALLY_VISIBLE)
        assertEquals(1L shl 16, RegionFlags.MAINLAND_VISIBLE)
        assertEquals(1L shl 17, RegionFlags.PUBLIC_ALLOWED)
        assertEquals(1L shl 18, RegionFlags.BLOCK_DWELL)
        assertEquals(1L shl 19, RegionFlags.NO_FLY)
        assertEquals(1L shl 20, RegionFlags.ALLOW_DIRECT_TELEPORT)
        assertEquals(1L shl 21, RegionFlags.ESTATE_SKIP_SCRIPTS)
        assertEquals(1L shl 22, RegionFlags.RESTRICT_PUSHOBJECT)
        assertEquals(1L shl 23, RegionFlags.DENY_ANONYMOUS)
        assertEquals(1L shl 26, RegionFlags.ALLOW_PARCEL_CHANGES)
        assertEquals(1L shl 27, RegionFlags.BLOCK_FLYOVER)
        assertEquals(1L shl 28, RegionFlags.ALLOW_VOICE)
        assertEquals(1L shl 29, RegionFlags.BLOCK_PARCEL_SEARCH)
        assertEquals(1L shl 30, RegionFlags.DENY_AGEUNVERIFIED)
        assertEquals(1L shl 31, RegionFlags.DENY_BOTS)
        assertEquals(2147483648L, RegionFlags.DENY_BOTS)
        val regionBits = listOf(
            RegionFlags.ALLOW_DAMAGE,
            RegionFlags.ALLOW_LANDMARK,
            RegionFlags.ALLOW_SET_HOME,
            RegionFlags.RESET_HOME_ON_TELEPORT,
            RegionFlags.SUN_FIXED,
            RegionFlags.ALLOW_ACCESS_OVERRIDE,
            RegionFlags.BLOCK_TERRAFORM,
            RegionFlags.BLOCK_LAND_RESELL,
            RegionFlags.SANDBOX,
            RegionFlags.ALLOW_ENVIRONMENT_OVERRIDE,
            RegionFlags.DISABLE_COLLISIONS,
            RegionFlags.DISABLE_SCRIPTS,
            RegionFlags.DISABLE_PHYSICS,
            RegionFlags.EXTERNALLY_VISIBLE,
            RegionFlags.MAINLAND_VISIBLE,
            RegionFlags.PUBLIC_ALLOWED,
            RegionFlags.BLOCK_DWELL,
            RegionFlags.NO_FLY,
            RegionFlags.ALLOW_DIRECT_TELEPORT,
            RegionFlags.ESTATE_SKIP_SCRIPTS,
            RegionFlags.RESTRICT_PUSHOBJECT,
            RegionFlags.DENY_ANONYMOUS,
            RegionFlags.ALLOW_PARCEL_CHANGES,
            RegionFlags.BLOCK_FLYOVER,
            RegionFlags.ALLOW_VOICE,
            RegionFlags.BLOCK_PARCEL_SEARCH,
            RegionFlags.DENY_AGEUNVERIFIED,
            RegionFlags.DENY_BOTS,
        )
        assertEquals(regionBits.size, regionBits.toSet().size)
        assertTrue(regionBits.all { it.countOneBits() == 1 })
        // Bits 10, 11, 24, 25 carry no named region flag.
        val combined = regionBits.fold(0L) { acc, bit -> acc or bit }
        assertEquals(0L, combined and ((1L shl 10) or (1L shl 11) or (1L shl 24) or (1L shl 25)))

        // EstateAccessDeltaFlags (estateaccessdelta command bits).
        assertEquals(1, EstateAccessDeltaFlags.APPLY_TO_ALL_ESTATES)
        assertEquals(2, EstateAccessDeltaFlags.APPLY_TO_MANAGED_ESTATES)
        assertEquals(4, EstateAccessDeltaFlags.ALLOWED_AGENT_ADD)
        assertEquals(8, EstateAccessDeltaFlags.ALLOWED_AGENT_REMOVE)
        assertEquals(16, EstateAccessDeltaFlags.ALLOWED_GROUP_ADD)
        assertEquals(32, EstateAccessDeltaFlags.ALLOWED_GROUP_REMOVE)
        assertEquals(64, EstateAccessDeltaFlags.BANNED_AGENT_ADD)
        assertEquals(128, EstateAccessDeltaFlags.BANNED_AGENT_REMOVE)
        assertEquals(256, EstateAccessDeltaFlags.MANAGER_ADD)
        assertEquals(512, EstateAccessDeltaFlags.MANAGER_REMOVE)
        assertEquals(1024, EstateAccessDeltaFlags.NO_REPLY)
        val deltaBits = listOf(
            EstateAccessDeltaFlags.APPLY_TO_ALL_ESTATES,
            EstateAccessDeltaFlags.APPLY_TO_MANAGED_ESTATES,
            EstateAccessDeltaFlags.ALLOWED_AGENT_ADD,
            EstateAccessDeltaFlags.ALLOWED_AGENT_REMOVE,
            EstateAccessDeltaFlags.ALLOWED_GROUP_ADD,
            EstateAccessDeltaFlags.ALLOWED_GROUP_REMOVE,
            EstateAccessDeltaFlags.BANNED_AGENT_ADD,
            EstateAccessDeltaFlags.BANNED_AGENT_REMOVE,
            EstateAccessDeltaFlags.MANAGER_ADD,
            EstateAccessDeltaFlags.MANAGER_REMOVE,
            EstateAccessDeltaFlags.NO_REPLY,
        )
        assertEquals(deltaBits.size, deltaBits.toSet().size)
        assertEquals(2047, deltaBits.fold(0) { acc: Int, bit -> acc or bit })

        // EstateAccessListFlags (setaccess reply bits).
        assertEquals(1, EstateAccessListFlags.ALLOWED_AGENTS)
        assertEquals(2, EstateAccessListFlags.ALLOWED_GROUPS)
        assertEquals(4, EstateAccessListFlags.BANNED_AGENTS)
        assertEquals(8, EstateAccessListFlags.MANAGERS)
        assertEquals(
            15,
            EstateAccessListFlags.ALLOWED_AGENTS or
                EstateAccessListFlags.ALLOWED_GROUPS or
                EstateAccessListFlags.BANNED_AGENTS or
                EstateAccessListFlags.MANAGERS,
        )
    }

    @Test
    fun capsWantedIncludesEstateChangeInfo() {
        assertTrue("EstateChangeInfo" in Caps.WANTED)
        assertTrue("ModifyRegion" in Caps.WANTED)
    }

    @Test
    fun initiateDownloadMessageDecodesFilenames() {
        val agentId = UUID.randomUUID()
        val body = WireWriter()
            .uuid(agentId)
            .str1("sim_terrain_01.raw")
            .str1("viewer_terrain_01.raw")
            .toByteArray()
        val parsed = Messages.parse(Msg.InitiateDownload, body) as Incoming.InitiateDownload
        assertEquals(403, Msg.InitiateDownload and 0xFFFF)
        assertEquals(agentId, parsed.agentId)
        assertEquals("sim_terrain_01.raw", parsed.simFilename)
        assertEquals("viewer_terrain_01.raw", parsed.viewerFilename)
    }

    @Test
    fun requestRegionInfoEncodesLow141WithAgentData() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val packet = Messages.requestRegionInfo(agentId, sessionId)

        assertEquals(Msg.RequestRegionInfo, packet.id)
        assertEquals(141, Msg.RequestRegionInfo and 0xFFFF)
        assertTrue(packet.reliable)

        val r = WireReader(packet.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(0, r.remaining)
    }

    @Test
    fun simWideDeletesEncodesLow129WithFlagsAndTarget() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val targetId = UUID.randomUUID()
        val flags = SimWideDeletesFlags.ALWAYS_RETURN_OBJECTS or
            SimWideDeletesFlags.SCRIPTED_ONLY or
            SimWideDeletesFlags.OTHERS_LAND_ONLY

        assertEquals(1, SimWideDeletesFlags.OTHERS_LAND_ONLY)
        assertEquals(2, SimWideDeletesFlags.ALWAYS_RETURN_OBJECTS)
        assertEquals(4, SimWideDeletesFlags.SCRIPTED_ONLY)
        assertEquals(7, flags)

        val packet = Messages.simWideDeletes(agentId, sessionId, targetId, flags)
        assertEquals(Msg.SimWideDeletes, packet.id)
        assertEquals(129, Msg.SimWideDeletes and 0xFFFF)
        assertTrue(packet.reliable)

        val r = WireReader(packet.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(targetId, r.uuid())
        assertEquals(flags.toLong(), r.u32())
        assertEquals(0, r.remaining)
    }

    @Test
    fun regionInfoDecodesFullAndMinimalPayloads() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val flags = RegionFlags.BLOCK_TERRAFORM or RegionFlags.NO_FLY or RegionFlags.DISABLE_SCRIPTS
        val extFlags = flags or RegionFlags.BLOCK_FLYOVER

        val fullBody = WireWriter()
            .uuid(agentId)
            .uuid(sessionId)
            .str1("Aurelia Private Estate")
            .u32(42L) // EstateID
            .u32(10L) // ParentEstateID
            .u32(flags) // RegionFlags
            .u8(21) // SimAccess (Moderate)
            .u8(40) // MaxAgents
            .f32(1.0f) // BillableFactor
            .f32(1.5f) // ObjectBonusFactor
            .f32(20.0f) // WaterHeight
            .f32(4.0f) // TerrainRaiseLimit
            .f32(-4.0f) // TerrainLowerLimit
            .s32(2) // PricePerMeter
            .s32(0) // RedirectGridX
            .s32(0) // RedirectGridY
            .bool(true) // UseEstateSun
            .f32(12.5f) // SunHour
            // RegionInfo2
            .str1("023")
            .str1("Full Region")
            .u32(60L) // MaxAgents32
            .u32(100L) // HardMaxAgents
            .u32(20_000L) // HardMaxObjects
            // RegionInfo3 (variable count = 1)
            .u8(1)
            .u64(extFlags)
            .toByteArray()

        val full = Messages.parse(Msg.RegionInfo, fullBody) as Incoming.RegionInfo
        assertEquals(142, Msg.RegionInfo and 0xFFFF)
        assertEquals("Aurelia Private Estate", full.simName)
        assertEquals(42L, full.estateId)
        assertEquals(10L, full.parentEstateId)
        assertEquals(flags, full.regionFlags)
        assertEquals(extFlags, full.regionFlagsExtended)
        assertEquals(21, full.simAccess)
        assertEquals(40, full.maxAgents)
        assertEquals(60, full.maxAgents32)
        assertEquals(60, full.effectiveMaxAgents)
        assertEquals(1.5f, full.objectBonusFactor, 1e-5f)
        assertEquals(20.0f, full.waterHeight, 1e-5f)
        assertEquals("Full Region", full.productName)
        assertEquals(100, full.hardMaxAgents)
        assertEquals(20_000, full.hardMaxObjects)

        // Minimal OpenSim-style payload without RegionInfo2/RegionInfo3
        val minimalBody = WireWriter()
            .uuid(agentId)
            .uuid(sessionId)
            .str1("OpenSim Sandbox")
            .u32(100L)
            .u32(100L)
            .u32(RegionFlags.ALLOW_DAMAGE)
            .u8(13)
            .u8(25)
            .f32(1.0f)
            .f32(2.0f)
            .f32(20.0f)
            .f32(4.0f)
            .f32(-4.0f)
            .s32(0)
            .s32(0)
            .s32(0)
            .bool(false)
            .f32(6.0f)
            .toByteArray()

        val minimal = Messages.parse(Msg.RegionInfo, minimalBody) as Incoming.RegionInfo
        assertEquals("OpenSim Sandbox", minimal.simName)
        assertEquals(100L, minimal.estateId)
        assertEquals(25, minimal.effectiveMaxAgents)
        assertEquals(2.0f, minimal.objectBonusFactor, 1e-5f)
        assertEquals(0L, minimal.regionFlagsExtended)
    }

    @Test
    fun estateOwnerMessageDecodesAllFiveReplyMethods() {
        val agentId = UUID.randomUUID()
        val sessionId = UUID.randomUUID()
        val ownerId = UUID.randomUUID()
        val covenantId = UUID.randomUUID()
        val u1 = UUID.randomUUID()
        val u2 = UUID.randomUUID()
        val g1 = UUID.randomUUID()
        val b1 = UUID.randomUUID()
        val m1 = UUID.randomUUID()

        fun decode(method: String, params: List<String>): Incoming.EstateOwnerMessage {
            val out = Messages.estateOwnerMessage(agentId, sessionId, method, params)
            return Messages.parse(Msg.EstateOwnerMessage, out.body) as Incoming.EstateOwnerMessage
        }

        // 1. estateupdateinfo
        val estateFlags = RegionFlags.EXTERNALLY_VISIBLE or RegionFlags.ALLOW_DIRECT_TELEPORT or RegionFlags.ALLOW_VOICE
        val updateMsg = decode(
            "estateupdateinfo",
            listOf(
                "Aurelia Private Estate",
                ownerId.toString(),
                "42",
                estateFlags.toString(),
                "12288", // 12.0 * 1024
                "10",
                covenantId.toString(),
                "1700000000",
                "0",
                "abuse@aurelia.test",
            ),
        )
        val updateReply = updateMsg.reply as EstateOwnerReply.EstateUpdateInfo
        assertEquals("Aurelia Private Estate", updateReply.estateName)
        assertEquals(ownerId, updateReply.estateOwnerId)
        assertEquals(42L, updateReply.estateId)
        assertEquals(estateFlags, updateReply.estateFlags)
        assertEquals(12.0f, updateReply.sunHour, 1e-4f)
        assertEquals(10L, updateReply.parentEstateId)
        assertEquals(covenantId, updateReply.covenantId)
        assertEquals(1700000000L, updateReply.covenantTimestamp)
        assertEquals("abuse@aurelia.test", updateReply.abuseEmail)

        // 2. setaccess (SL 6-int header + combined flags)
        val combinedFlags = EstateAccessListFlags.ALLOWED_AGENTS or
            EstateAccessListFlags.ALLOWED_GROUPS or
            EstateAccessListFlags.BANNED_AGENTS or
            EstateAccessListFlags.MANAGERS
        val accessMsg = decode(
            "setaccess",
            listOf("42", combinedFlags.toString(), "2", "1", "1", "1", u1.toString(), u2.toString(), g1.toString(), b1.toString(), m1.toString()),
        )
        val accessReply = accessMsg.reply as EstateOwnerReply.SetAccess
        assertEquals(42L, accessReply.estateId)
        assertEquals(listOf(u1, u2), accessReply.allowedAgents)
        assertEquals(listOf(g1), accessReply.allowedGroups)
        assertEquals(listOf(b1), accessReply.bannedAgents)
        assertEquals(listOf(m1), accessReply.managers)

        // 3. setmanagers
        val managersMsg = decode("setmanagers", listOf("42", m1.toString()))
        val managersReply = managersMsg.reply as EstateOwnerReply.SetManagers
        assertEquals(42L, managersReply.estateId)
        assertEquals(listOf(m1), managersReply.managers)

        // 4. setallowedgroups
        val groupsMsg = decode("setallowedgroups", listOf("42", g1.toString()))
        val groupsReply = groupsMsg.reply as EstateOwnerReply.SetAllowedGroups
        assertEquals(42L, groupsReply.estateId)
        assertEquals(listOf(g1), groupsReply.allowedGroups)

        // 5. setbanned
        val bannedMsg = decode("setbanned", listOf("42", b1.toString()))
        val bannedReply = bannedMsg.reply as EstateOwnerReply.SetBanned
        assertEquals(42L, bannedReply.estateId)
        assertEquals(listOf(b1), bannedReply.bannedAgents)
    }

    @Test
    fun sessionRetainsRegionFlagsUpdatesEstateStateAndFallsBackWhenCapMissing(): Unit = runBlocking {
        val postedCapBodies = CopyOnWriteArrayList<Pair<String, String>>()
        val eqQueue = ScriptedEventQueue()
        val sim = FakeSim()
        val sessionId = UUID.randomUUID()
        val scope = liveIoTestScope()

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
                    "https://cap.test/seed" -> {
                        val caps = linkedMapOf(
                            "EventQueueGet" to "https://cap.test/eq",
                            "EstateChangeInfo" to "https://cap.test/estate-change-info",
                        )
                        HttpResponse(200, Llsd.toXml(caps).toByteArray())
                    }

                    "https://cap.test/eq" -> eqQueue.pollResponse()

                    "https://cap.test/estate-change-info" -> {
                        postedCapBodies += url to body.toString(Charsets.UTF_8)
                        HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val session = createTestViewerSession(http = http, scope = scope, endpointPolicy = EndpointPolicy.ALLOW_LOCAL)
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = "",
                    circuitCode = 202,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://cap.test/seed",
                    firstName = "Estate",
                    lastName = "Manager",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            // Wait for the background seed capability fetch to complete so it cannot overwrite
            // setCapabilitiesForTest(emptyMap()) later in the fallback check.
            val _ = session.capabilities.awaitState(what = "EstateChangeInfo cap") { "EstateChangeInfo" in it }
            // Wait for FakeSim's initial RegionHandshake so it cannot arrive asynchronously
            // after the synthetic RegionHandshake below and overwrite regionFlags / isEstateManager.
            val _ = session.region.awaitState(what = "initial FakeSim RegionHandshake") { it?.name == sim.regionName }

            // 1. Dispatch RegionHandshake with regionFlags and verify retention + manager permission
            val handshakeFlags = RegionFlags.BLOCK_TERRAFORM or RegionFlags.NO_FLY
            val handshakeBody = WireWriter()
                .u32(handshakeFlags)
                .u8(21)
                .str1("Aurelia Private Estate")
                .uuid(UUID.randomUUID()) // SimOwner (someone else)
                .bool(true) // IsEstateManager = true
                .f32(20f)
                .toByteArray()
            session.dispatchMessageForTest(Received(Msg.RegionHandshake, handshakeBody))

            val afterHandshake = session.region.value!!
            assertEquals(handshakeFlags, afterHandshake.regionFlags)
            assertTrue(afterHandshake.blockTerraform)
            assertTrue(afterHandshake.blockFly)
            assertTrue(session.canManageEstate())

            // Verify RequestRegionInfo and EstateOwnerMessage("getinfo") were sent on RegionHandshake
            val _ = sim.awaitPacket(Msg.RequestRegionInfo)
            val _ = sim.awaitPacketMatching(what = "EstateOwnerMessage getinfo") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "getinfo"
            }

            // 2. Dispatch RegionInfo and verify metadata updates
            val infoFlags = RegionFlags.DISABLE_SCRIPTS or RegionFlags.RESTRICT_PUSHOBJECT
            val infoBody = WireWriter()
                .uuid(sim.agent)
                .uuid(sessionId)
                .str1("Aurelia Private Estate")
                .u32(42L)
                .u32(10L)
                .u32(infoFlags)
                .u8(21)
                .u8(45)
                .f32(1.0f)
                .f32(2.0f)
                .f32(20.0f)
                .f32(4.0f)
                .f32(-4.0f)
                .s32(1)
                .s32(0)
                .s32(0)
                .bool(true)
                .f32(12.0f)
                .toByteArray()
            session.dispatchMessageForTest(Received(Msg.RegionInfo, infoBody))
            val afterInfo = session.region.value!!
            assertEquals(42L, afterInfo.estateId)
            assertEquals(45, afterInfo.maxAgents)
            assertEquals(2.0f, afterInfo.objectBonusFactor, 1e-5f)
            assertEquals(infoFlags, afterInfo.regionFlags)
            assertTrue(afterInfo.disableScripts)
            assertTrue(afterInfo.restrictPushObject)

            // 3. Dispatch incoming EstateOwnerMessage replies and verify reactive StateFlows
            val bannedId = UUID.randomUUID()
            val managerId = UUID.randomUUID()
            val groupId = UUID.randomUUID()
            val allowedId = UUID.randomUUID()

            session.dispatchMessageForTest(
                Received(
                    Msg.EstateOwnerMessage,
                    Messages.estateOwnerMessage(
                        sim.agent,
                        sessionId,
                        "estateupdateinfo",
                        listOf("Aurelia Private Estate", sim.agent.toString(), "42", RegionFlags.EXTERNALLY_VISIBLE.toString()),
                    ).body,
                ),
            )
            assertEquals("Aurelia Private Estate", session.estateSettings.value.estateName)
            assertTrue(session.estateSettings.value.publicAccess)

            session.dispatchMessageForTest(
                Received(
                    Msg.EstateOwnerMessage,
                    Messages.estateOwnerMessage(sim.agent, sessionId, "setbanned", listOf("42", bannedId.toString())).body,
                ),
            )
            session.dispatchMessageForTest(
                Received(
                    Msg.EstateOwnerMessage,
                    Messages.estateOwnerMessage(sim.agent, sessionId, "setmanagers", listOf("42", managerId.toString())).body,
                ),
            )
            session.dispatchMessageForTest(
                Received(
                    Msg.EstateOwnerMessage,
                    Messages.estateOwnerMessage(sim.agent, sessionId, "setallowedgroups", listOf("42", groupId.toString())).body,
                ),
            )
            session.dispatchMessageForTest(
                Received(
                    Msg.EstateOwnerMessage,
                    Messages.estateOwnerMessage(
                        sim.agent,
                        sessionId,
                        "setaccess",
                        listOf("42", EstateAccessListFlags.ALLOWED_AGENTS.toString(), "1", "0", "0", "0", allowedId.toString()),
                    ).body,
                ),
            )
            val access = session.estateAccess.value
            assertTrue(access.loaded)
            assertEquals(listOf(bannedId), access.bannedAgents)
            assertEquals(listOf(managerId), access.managers)
            assertEquals(listOf(groupId), access.allowedGroups)
            assertEquals(listOf(allowedId), access.allowedAgents)

            // 4. Outgoing estateaccessdelta
            sim.packets.clear()
            session.updateEstateAccess(EstateAccessDeltaFlags.BANNED_AGENT_ADD, bannedId)
            val (_, deltaBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage estateaccessdelta") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "estateaccessdelta"
            }
            val deltaMsg = Messages.parse(Msg.EstateOwnerMessage, deltaBody) as Incoming.EstateOwnerMessage
            assertEquals("estateaccessdelta", deltaMsg.method)
            assertEquals(listOf(sim.agent.toString(), EstateAccessDeltaFlags.BANNED_AGENT_ADD.toString(), bannedId.toString()), deltaMsg.params)

            // 5. updateEstateInfo uses EstateChangeInfo capability when present (including block_bots and override_public_access)
            session.setCapabilitiesForTest(mapOf("EstateChangeInfo" to "https://cap.test/estate-change-info"))
            val capFlags = RegionFlags.EXTERNALLY_VISIBLE or
                RegionFlags.ALLOW_VOICE or
                RegionFlags.ALLOW_ACCESS_OVERRIDE or
                RegionFlags.DENY_BOTS
            assertTrue(session.updateEstateInfo("Aurelia Private Estate", capFlags))
            assertEquals(1, postedCapBodies.size)
            val capMap = Llsd.parseXml(postedCapBodies.first().second.toByteArray()).asLlsdMap()!!
            assertEquals("Aurelia Private Estate", capMap["estate_name"])
            assertEquals(true, capMap["is_externally_visible"])
            assertEquals(true, capMap["allow_voice_chat"])
            assertEquals(true, capMap["override_public_access"])
            assertEquals(true, capMap["block_bots"])
            assertTrue(session.estateSettings.value.allowAccessOverride)
            assertTrue(session.estateSettings.value.denyBots)

            // 6. updateEstateInfo falls back to UDP estatechangeinfo when capability is missing
            sim.packets.clear()
            session.setCapabilitiesForTest(emptyMap())
            val fallbackFlags = RegionFlags.ALLOW_DIRECT_TELEPORT or RegionFlags.DENY_BOTS
            assertTrue(session.updateEstateInfo("OpenSim Estate", fallbackFlags, sunHour = 12f))
            val (_, fallbackBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage estatechangeinfo") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "estatechangeinfo"
            }
            val fallbackMsg = Messages.parse(Msg.EstateOwnerMessage, fallbackBody) as Incoming.EstateOwnerMessage
            assertEquals("estatechangeinfo", fallbackMsg.method)
            assertEquals(listOf("OpenSim Estate", fallbackFlags.toString(), "12288"), fallbackMsg.params)

            // 6a. changeEstateCovenant sends estatechangecovenantid and requests covenant refresh (assign + reset)
            val covenantAssetId = UUID.randomUUID()
            sim.packets.clear()
            session.changeEstateCovenant(covenantAssetId)
            val (_, assignCovBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage estatechangecovenantid assign") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "estatechangecovenantid"
            }
            val assignCovMsg = Messages.parse(Msg.EstateOwnerMessage, assignCovBody) as Incoming.EstateOwnerMessage
            assertEquals(listOf(covenantAssetId.toString()), assignCovMsg.params)
            val _ = sim.awaitPacket(Msg.EstateCovenantRequest)

            sim.packets.clear()
            session.changeEstateCovenant(Messages.NULL_UUID)
            val (_, resetCovBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage estatechangecovenantid reset") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "estatechangecovenantid"
            }
            val resetCovMsg = Messages.parse(Msg.EstateOwnerMessage, resetCovBody) as Incoming.EstateOwnerMessage
            assertEquals(listOf(Messages.NULL_UUID.toString()), resetCovMsg.params)
            val _ = sim.awaitPacket(Msg.EstateCovenantRequest)

            // 6aa. sendEstateMessage sends estate-wide EstateOwnerMessage("instantmessage", [sender, message])
            sim.packets.clear()
            session.sendEstateMessage("Aria Vance", "Scheduled restart in 10 minutes")
            val (_, estateImBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage instantmessage") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "instantmessage"
            }
            val estateImMsg = Messages.parse(Msg.EstateOwnerMessage, estateImBody) as Incoming.EstateOwnerMessage
            assertEquals(listOf("Aria Vance", "Scheduled restart in 10 minutes"), estateImMsg.params)

            // 6b. returnEstateObjects dispatches SimWideDeletes for current region and estateobjectreturn for all estate regions
            val returnTargetId = UUID.randomUUID()
            sim.packets.clear()
            session.returnEstateObjects(
                targetId = returnTargetId,
                scriptedOnly = true,
                othersLandOnly = false,
                allEstateRegions = false,
            )
            val simWideBody = sim.awaitPacket(Msg.SimWideDeletes)
            val simWideReader = WireReader(simWideBody)
            assertEquals(sim.agent, simWideReader.uuid())
            assertEquals(sessionId, simWideReader.uuid())
            assertEquals(returnTargetId, simWideReader.uuid())
            assertEquals(
                (SimWideDeletesFlags.ALWAYS_RETURN_OBJECTS or SimWideDeletesFlags.SCRIPTED_ONLY).toLong(),
                simWideReader.u32(),
            )
            assertEquals(0, simWideReader.remaining)

            sim.packets.clear()
            session.returnEstateObjects(
                targetId = returnTargetId,
                scriptedOnly = true,
                othersLandOnly = true,
                allEstateRegions = true,
            )
            val (_, estateReturnBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage estateobjectreturn") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "estateobjectreturn"
            }
            val estateReturnMsg = Messages.parse(Msg.EstateOwnerMessage, estateReturnBody) as Incoming.EstateOwnerMessage
            assertEquals("estateobjectreturn", estateReturnMsg.method)
            val expectedAllFlags = SimWideDeletesFlags.ALWAYS_RETURN_OBJECTS or
                SimWideDeletesFlags.SCRIPTED_ONLY or
                SimWideDeletesFlags.OTHERS_LAND_ONLY
            assertEquals(listOf(expectedAllFlags.toString(), returnTargetId.toString()), estateReturnMsg.params)

            // 7. canManageEstate is false for regular resident (neither manager nor simOwner)
            session.setRegionForTest(
                RegionInfo(
                    name = "Other Region",
                    access = 13,
                    handle = 1L,
                    simOwner = UUID.randomUUID(),
                    isEstateManager = false,
                ),
            )
            assertFalse(session.canManageEstate())
            // And true when simOwner == selfId even if isEstateManager is false
            session.setRegionForTest(
                RegionInfo(
                    name = "Owned Region",
                    access = 13,
                    handle = 1L,
                    simOwner = sim.agent,
                    isEstateManager = false,
                ),
            )
            assertTrue(session.canManageEstate())

            session.logout()
        } finally {
            eqQueue.close()
            sim.close()
            scope.cancel()
        }
    }

    @Test
    fun terrainEstateCommandsSerializeDetailHeightsCommitRegionTerrainBakeAndModifyRegion(): Unit = runBlocking {
        val postedCapBodies = CopyOnWriteArrayList<Pair<String, String>>()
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
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "https://cap.test/seed" -> {
                        val caps = linkedMapOf(
                            "EventQueueGet" to "https://cap.test/eq",
                            "ModifyRegion" to "https://cap.test/modify-region",
                        )
                        HttpResponse(200, Llsd.toXml(caps).toByteArray())
                    }

                    "https://cap.test/eq" -> eqQueue.pollResponse()

                    "https://cap.test/modify-region" -> {
                        postedCapBodies.add(url to String(body, Charsets.UTF_8))
                        HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())
                    }

                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val session = createTestViewerSession(
                scope = scope,
                http = http,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = "",
                    circuitCode = 88,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://cap.test/seed",
                    firstName = "Estate",
                    lastName = "Terrain",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            val _ = session.capabilities.awaitState(what = "ModifyRegion cap") { "ModifyRegion" in it }
            val _ = session.region.awaitState(what = "initial FakeSim RegionHandshake") { it?.name == sim.regionName }

            // Seed region and estate sun settings so setregionterrain preserves them.
            session.setRegionForTest(
                RegionInfo(
                    name = "Terrain Test Region",
                    access = 21,
                    handle = 1L,
                    waterHeight = 20f,
                    terrainRaiseLimit = 4f,
                    terrainLowerLimit = -4f,
                    useEstateSun = false,
                    sunHour = 14.5f,
                    regionFlags = RegionFlags.SUN_FIXED,
                    simOwner = sim.agent,
                    isEstateManager = true,
                ),
            )
            val estateUpdateBody = Messages.estateOwnerMessage(
                sim.agent,
                sessionId,
                "estateupdateinfo",
                listOf(
                    "Terrain Estate",
                    sim.agent.toString(),
                    "99",
                    RegionFlags.SUN_FIXED.toString(),
                    "10240", // 10.0 * 1024
                    "99",
                    Messages.NULL_UUID.toString(),
                    "0",
                    "0",
                    "",
                ),
            ).body
            session.dispatchMessageForTest(Received(Msg.EstateOwnerMessage, estateUpdateBody))

            // 1. texturedetail, textureheights (with negative clamp), and texturecommit
            sim.packets.clear()
            val texIds = List(4) { UUID.randomUUID() }
            session.setTerrainDetailTextures(texIds)
            session.setTerrainElevationRanges(
                startHeights = floatArrayOf(-5f, 12.25f, 15f, 20f),
                heightRanges = floatArrayOf(35f, -10f, 45.5f, 60f),
            )
            session.commitTerrainTextures()

            val (_, detailBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage texturedetail") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "texturedetail"
            }
            val detailMsg = Messages.parse(Msg.EstateOwnerMessage, detailBody) as Incoming.EstateOwnerMessage
            assertEquals(
                listOf("0 ${texIds[0]}", "1 ${texIds[1]}", "2 ${texIds[2]}", "3 ${texIds[3]}"),
                detailMsg.params,
            )

            val (_, heightsBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage textureheights") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "textureheights"
            }
            val heightsMsg = Messages.parse(Msg.EstateOwnerMessage, heightsBody) as Incoming.EstateOwnerMessage
            assertEquals(
                listOf("0 0.0000 35.0000", "1 12.2500 0.0000", "2 15.0000 45.5000", "3 20.0000 60.0000"),
                heightsMsg.params,
            )

            val (_, commitBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage texturecommit") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "texturecommit"
            }
            val commitMsg = Messages.parse(Msg.EstateOwnerMessage, commitBody) as Incoming.EstateOwnerMessage
            assertTrue(commitMsg.params.isEmpty())

            // 2. 9-parameter setregionterrain clamps values and preserves sun settings
            sim.packets.clear()
            session.setRegionTerrain(
                waterHeight = 150f, // clamped to 100
                terrainRaiseLimit = 250f, // clamped to 100
                terrainLowerLimit = -250f, // clamped to -100
            )
            val (_, terrainBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage setregionterrain") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "setregionterrain"
            }
            val terrainMsg = Messages.parse(Msg.EstateOwnerMessage, terrainBody) as Incoming.EstateOwnerMessage
            assertEquals(9, terrainMsg.params.size)
            assertEquals(
                listOf("100.00", "100.00", "-100.00", "N", "Y", "14.50", "N", "Y", "10.00"),
                terrainMsg.params,
            )

            // 3. bakeTerrain sends EstateOwnerMessage("terrain", ["bake"])
            sim.packets.clear()
            session.bakeTerrain()
            val (_, bakeBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage terrain bake") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "terrain"
            }
            val bakeMsg = Messages.parse(Msg.EstateOwnerMessage, bakeBody) as Incoming.EstateOwnerMessage
            assertEquals(listOf("bake"), bakeMsg.params)

            // 4. ModifyRegion capability sends PBR terrain material IDs and transforms LLSD payload
            session.setCapabilitiesForTest(mapOf("ModifyRegion" to "https://cap.test/modify-region"))
            assertTrue(session.hasModifyRegionCapability)
            val matIds = listOf(UUID.randomUUID(), null, UUID.randomUUID(), UUID.randomUUID())
            val transforms = listOf(
                TextureTransform(offsetU = 0.25f, offsetV = -0.5f, scaleU = 2f, scaleV = 3f, rotation = 1.5f),
                TextureTransform(),
                TextureTransform(scaleU = 0.5f, scaleV = 0.5f),
                TextureTransform(rotation = 0.75f),
            )
            assertTrue(session.setRegionTerrainMaterials(matIds, transforms))
            assertEquals(1, postedCapBodies.size)
            val parsedCap = Llsd.parseXml(postedCapBodies.first().second.toByteArray()).asLlsdMap()!!
            val sentIds = parsedCap["terrain_material_ids"].asLlsdList()!!
            assertEquals(4, sentIds.size)
            assertEquals(matIds[0], sentIds[0])
            assertEquals(Messages.NULL_UUID, sentIds[1])
            val sentTransforms = parsedCap["terrain_material_transforms"].asLlsdList()!!
            assertEquals(4, sentTransforms.size)
            val firstXf = sentTransforms[0].asLlsdMap()!!
            assertEquals(listOf(2.0, 3.0), firstXf["scale"].asLlsdList())
            assertEquals(listOf(0.25, -0.5), firstXf["offset"].asLlsdList())
            assertEquals(1.5, firstXf["rotation"] as Double, 1e-6)

            // 5. Missing ModifyRegion capability falls back cleanly without throwing
            session.setCapabilitiesForTest(emptyMap())
            assertFalse(session.hasModifyRegionCapability)
            assertFalse(session.setRegionTerrainMaterials(matIds, transforms))

            session.logout()
        } finally {
            eqQueue.close()
            sim.close()
            scope.cancel()
            dispatcher.close()
        }
    }

    @Test
    fun terrainRawDownloadAndUploadTransferOverXferAndValidateSize(): Unit = runBlocking {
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
                ): HttpResponse = HttpResponse(404, ByteArray(0))

                override suspend fun post(
                    url: String,
                    body: ByteArray,
                    contentType: String,
                    headers: Map<String, String>,
                    timeoutMs: Int,
                    maxResponseBytes: Int,
                ): HttpResponse = when (url) {
                    "https://cap.test/seed" -> HttpResponse(200, Llsd.toXml(mapOf("EventQueueGet" to "https://cap.test/eq")).toByteArray())
                    "https://cap.test/eq" -> eqQueue.pollResponse()
                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val session = createTestViewerSession(
                scope = scope,
                http = http,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            session.terrainRawXferTimeoutMs = 20_000L
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = "",
                    circuitCode = 89,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://cap.test/seed",
                    firstName = "Raw",
                    lastName = "Tester",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            val _ = session.region.awaitState(what = "initial FakeSim RegionHandshake") { it?.name == sim.regionName }

            // 1. Download RAW terrain over InitiateDownload -> RequestXfer -> SendXferPacket
            sim.packets.clear()
            val expectedDownload = ByteArray(2500) { (it % 251).toByte() }
            val downloadProgress = CopyOnWriteArrayList<Pair<Int, Int?>>()
            val downloadDeferred = async(dispatcher) {
                session.downloadTerrainRaw("region_backup.raw") { received, total ->
                    downloadProgress.add(received to total)
                }
            }

            val (_, dlCmdBody) = sim.awaitPacketMatching(what = "EstateOwnerMessage terrain download") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.let {
                        it.method == "terrain" && it.params == listOf("download filename", "region_backup.raw")
                    } == true
            }
            val dlCmd = Messages.parse(Msg.EstateOwnerMessage, dlCmdBody) as Incoming.EstateOwnerMessage
            assertEquals(listOf("download filename", "region_backup.raw"), dlCmd.params)

            val initDownloadBody = WireWriter()
                .uuid(sim.agent)
                .str1("sim_region_backup.raw")
                .str1("region_backup.raw")
                .toByteArray()
            session.dispatchMessageForTest(Received(Msg.InitiateDownload, initDownloadBody))

            val (_, reqXferBody) = sim.awaitPacketMatching(what = "RequestXfer for RAW download") { (id, _) ->
                id == Msg.RequestXfer
            }
            val reqXfer = Messages.parse(Msg.RequestXfer, reqXferBody) as Incoming.RequestXfer
            assertEquals("sim_region_backup.raw", reqXfer.filename)
            assertEquals(Messages.XFER_FILE_PATH_NONE, reqXfer.filePath)

            // Stream 3 chunks (1000 + 1000 + 500)
            val pkt0 = Messages.sendXferPacket(reqXfer.xferId, 0, expectedDownload.copyOfRange(0, 1000), isLast = false, totalSizePrefix = expectedDownload.size)
            val pkt1 = Messages.sendXferPacket(reqXfer.xferId, 1, expectedDownload.copyOfRange(1000, 2000), isLast = false, totalSizePrefix = null)
            val pkt2 = Messages.sendXferPacket(reqXfer.xferId, 2, expectedDownload.copyOfRange(2000, 2500), isLast = true, totalSizePrefix = null)
            session.dispatchMessageForTest(Received(Msg.SendXferPacket, pkt0.body))
            session.dispatchMessageForTest(Received(Msg.SendXferPacket, pkt1.body))
            session.dispatchMessageForTest(Received(Msg.SendXferPacket, pkt2.body))

            val downloaded = downloadDeferred.await()
            assertArrayEquals(expectedDownload, downloaded)
            assertTrue(downloadProgress.any { it.first == expectedDownload.size && it.second == expectedDownload.size })
            val _ = sim.awaitState(what = "ConfirmXferPacket for final download chunk") { f ->
                f.packets.count { it.first == Msg.ConfirmXferPacket } >= 3
            }

            // 2. Upload RAW terrain rejects wrong file size before sending any upload traffic.
            // A connected viewer can still send AgentUpdate/ping/ACK packets and replay
            // reliable download traffic asynchronously; none is an attempted upload.
            fun terrainUploadCommands() = sim.packets.mapNotNull { (id, body) ->
                if (id != Msg.EstateOwnerMessage) {
                    null
                } else {
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.takeIf {
                        it.method == "terrain" && it.params.firstOrNull() == "upload filename"
                    }
                }
            }
            sim.packets.clear()
            var rejectedBadSize = false
            try {
                session.uploadTerrainRaw(ByteArray(1234), "bad.raw")
            } catch (_: IllegalArgumentException) {
                rejectedBadSize = true
            }
            assertTrue("Expected invalid RAW size to be rejected", rejectedBadSize)
            assertTrue("No terrain upload command should be sent for invalid RAW size", terrainUploadCommands().isEmpty())
            assertFalse("No upload Xfer data should be sent for invalid RAW size", sim.packets.any { it.first == Msg.SendXferPacket })

            // 3. Upload valid 851,968-byte RAW terrain over RequestXfer -> SendXferPacket / ConfirmXferPacket
            val validRaw = ByteArray(ViewerSession.TERRAIN_RAW_SIZE_BYTES) { ((it * 7) and 0xFF).toByte() }
            val uploadProgress = CopyOnWriteArrayList<Pair<Int, Int>>()
            val uploadDeferred = async(dispatcher) {
                session.uploadTerrainRaw(validRaw, "upload_region.raw") { sent, total ->
                    uploadProgress.add(sent to total)
                }
            }

            val _ = sim.awaitPacketMatching(what = "EstateOwnerMessage terrain upload") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.let {
                        it.method == "terrain" && it.params == listOf("upload filename", "upload_region.raw")
                    } == true
            }

            // Extend the observation through receipt of the valid command, so the
            // assertion also catches any earlier invalid command arriving late.
            assertTrue(terrainUploadCommands().all { it.params == listOf("upload filename", "upload_region.raw") })
            assertFalse("No Xfer data should precede the valid upload request", sim.packets.any { it.first == Msg.SendXferPacket })

            val uploadXferId = 77_001L
            val simReqXfer = Messages.requestXfer(
                xferId = uploadXferId,
                filename = "upload_region.raw",
                filePath = Messages.XFER_FILE_PATH_NONE,
                deleteOnCompletion = true,
                useBigPackets = false,
            )
            val assembledUpload = java.io.ByteArrayOutputStream()
            var expectedPkt = 0
            sim.packets.clear()
            session.dispatchMessageForTest(Received(Msg.RequestXfer, simReqXfer.body))

            while (true) {
                val (_, chunkBody) = sim.awaitPacketMatching(what = "SendXferPacket #$expectedPkt") { (id, body) ->
                    id == Msg.SendXferPacket &&
                        (Messages.parse(Msg.SendXferPacket, body) as? Incoming.SendXferPacket)?.let {
                            it.xferId == uploadXferId && it.packetNum == expectedPkt
                        } == true
                }
                sim.packets.clear()
                val chunkMsg = Messages.parse(Msg.SendXferPacket, chunkBody) as Incoming.SendXferPacket
                if (expectedPkt == 0) {
                    val declared = WireReader(chunkMsg.data).s32()
                    assertEquals(validRaw.size, declared)
                    assembledUpload.write(chunkMsg.data, 4, chunkMsg.data.size - 4)
                } else {
                    assembledUpload.write(chunkMsg.data)
                }
                val confirm = Messages.confirmXferPacket(uploadXferId, expectedPkt.toLong())
                session.dispatchMessageForTest(Received(Msg.ConfirmXferPacket, confirm.body))
                if (chunkMsg.isLastPacket) break
                expectedPkt++
            }

            uploadDeferred.await()
            assertArrayEquals(validRaw, assembledUpload.toByteArray())
            assertTrue(uploadProgress.any { it.first == validRaw.size && it.second == validRaw.size })

            session.logout()
        } finally {
            eqQueue.close()
            sim.close()
            scope.cancel()
            dispatcher.close()
        }
    }

    @Test
    fun estateObjectReturnAndTerrainHandlersEnforceRlvaGateWhileAllowingReadOnlyAndUnrelatedCommands(): Unit = runBlocking {
        val eqQueue = ScriptedEventQueue()
        val sim = FakeSim()
        val sessionId = UUID.randomUUID()
        val dispatcher = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val noticeScope = CoroutineScope(coroutineContext + SupervisorJob(coroutineContext[Job]))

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
                    "https://cap.test/seed" -> HttpResponse(200, Llsd.toXml(mapOf("EventQueueGet" to "https://cap.test/eq")).toByteArray())
                    "https://cap.test/eq" -> eqQueue.pollResponse()
                    else -> HttpResponse(404, ByteArray(0))
                }
            }

            val session = createTestViewerSession(
                scope = scope,
                http = http,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )
            val notices = session.notices.recordIn(noticeScope)
            session.connect(
                LoginResult(
                    agentId = sim.agent.toString(),
                    sessionId = sessionId.toString(),
                    secureSessionId = "",
                    circuitCode = 90,
                    simIp = "127.0.0.1",
                    simPort = sim.socket.localPort,
                    seedCapability = "https://cap.test/seed",
                    firstName = "Estate",
                    lastName = "Guard",
                    regionX = 256000,
                    regionY = 256256,
                    message = "",
                    buddies = emptyList(),
                    inventoryRootId = null,
                    mfaHash = null,
                    raw = emptyMap(),
                ),
            )
            val _ = session.region.awaitState(what = "initial FakeSim RegionHandshake") { it?.name == sim.regionName }

            val controllerId = UUID.randomUUID()
            val targetId = UUID.randomUUID()
            val texIds = List(4) { UUID.randomUUID() }
            val starts = floatArrayOf(10f, 12f, 15f, 20f)
            val ranges = floatArrayOf(35f, 40f, 45f, 50f)
            val validRaw = ByteArray(ViewerSession.TERRAIN_RAW_SIZE_BYTES)

            session.setRlvaEnabled(true)
            for ((command, expectedReason) in listOf(
                "@edit=n" to SessionNoticeReason.RlvaEditRestricted,
                "@interact=n" to SessionNoticeReason.RlvaInteractRestricted,
            )) {
                val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
                val _ = session.rlva.processCommand(controllerId, "Collar", command)
                sim.packets.clear()
                val noticesBefore = notices.value.size

                session.returnEstateObjects(targetId, scriptedOnly = true, othersLandOnly = false, allEstateRegions = false)
                session.returnEstateObjects(targetId, scriptedOnly = true, othersLandOnly = true, allEstateRegions = true)
                session.setTerrainDetailTextures(texIds)
                session.setTerrainElevationRanges(starts, ranges)
                session.commitTerrainTextures()
                session.bakeTerrain()
                session.uploadTerrainRaw(validRaw, "blocked.raw")
                session.sendEstateOwnerMessage("estateobjectreturn", listOf("2", targetId.toString()))

                val _ = notices.awaitState(what = "8 blocked RLVa notices under $command") {
                    it.size >= noticesBefore + 8
                }
                yield()
                assertTrue(
                    "Expected zero SimWideDeletes or EstateOwnerMessage packets under $command",
                    sim.packets.none { (id, _) -> id == Msg.SimWideDeletes || id == Msg.EstateOwnerMessage },
                )
                val emittedReasons = notices.value.drop(noticesBefore)
                    .filterIsInstance<ViewerNotice.Error>()
                    .mapNotNull { it.typedReason }
                assertEquals(List(8) { expectedReason }, emittedReasons)
            }

            // Read-only downloadTerrainRaw and unrelated estate commands remain allowed under @edit=n.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@clear,edit=n")
            sim.packets.clear()
            session.sendEstateMessage("Estate Guard", "Maintenance notice")
            val _ = sim.awaitPacketMatching(what = "unrelated estate instantmessage under @edit=n") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "instantmessage"
            }

            sim.packets.clear()
            val dlJob = async(dispatcher) {
                runCatching { session.downloadTerrainRaw("allowed_backup.raw") }
            }
            val _ = sim.awaitPacketMatching(what = "downloadTerrainRaw under @edit=n") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.let {
                        it.method == "terrain" && it.params == listOf("download filename", "allowed_backup.raw")
                    } == true
            }
            dlJob.cancel()

            // Clearing RLVa restrictions restores both sim-wide and estate-wide returns plus terrain bake.
            val _ = session.rlva.processCommand(controllerId, "Collar", "@clear")
            sim.packets.clear()
            session.returnEstateObjects(targetId, scriptedOnly = false, othersLandOnly = false, allEstateRegions = false)
            session.returnEstateObjects(targetId, scriptedOnly = false, othersLandOnly = false, allEstateRegions = true)
            session.bakeTerrain()
            val _ = sim.awaitPacket(Msg.SimWideDeletes)
            val _ = sim.awaitPacketMatching(what = "estateobjectreturn after @clear") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.method == "estateobjectreturn"
            }
            val _ = sim.awaitPacketMatching(what = "terrain bake after @clear") { (id, body) ->
                id == Msg.EstateOwnerMessage &&
                    (Messages.parse(Msg.EstateOwnerMessage, body) as? Incoming.EstateOwnerMessage)?.let {
                        it.method == "terrain" && it.params == listOf("bake")
                    } == true
            }

            session.logout()
        } finally {
            eqQueue.close()
            sim.close()
            noticeScope.cancel()
            scope.cancel()
            dispatcher.close()
        }
    }
}
