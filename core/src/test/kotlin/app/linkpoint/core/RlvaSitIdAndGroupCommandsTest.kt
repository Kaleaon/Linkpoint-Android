package app.linkpoint.core

import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupTitle
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.RlvaAuditOutcome
import app.linkpoint.core.tools.RlvaCommandCategory
import app.linkpoint.core.tools.RlvaEffect
import app.linkpoint.core.tools.RlvaEngine
import app.linkpoint.core.tools.RlvaTrustPolicy
import app.linkpoint.core.tools.RlvaTrustPreset
import app.linkpoint.core.tools.classifyRlvaCommandBehaviour
import app.linkpoint.core.tools.parseSetGroupOption
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class RlvaSitIdAndGroupCommandsTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private data class SentChat(val channel: Int, val message: String)
    private data class TitleUpdateCall(val groupId: UUID, val roleId: UUID)

    private class FakeRlvaGroupSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
        val agent: UUID = UUID.randomUUID()
        val sentChats = CopyOnWriteArrayList<SentChat>()
        val activateGroupIds = CopyOnWriteArrayList<UUID>()
        val titleRequestCount = AtomicInteger(0)
        val titleUpdateCalls = CopyOnWriteArrayList<TitleUpdateCall>()
        val signal = TestSignal()

        @Volatile var onTitlesRequest: ((groupId: UUID, requestId: UUID) -> Unit)? = null

        @Volatile var running = true
        private var seq = 0
        private var client: java.net.SocketAddress? = null

        private val thread = Thread {
            val buf = ByteArray(4096)
            while (running) {
                val dp = DatagramPacket(buf, buf.size)
                try {
                    socket.receive(dp)
                } catch (_: java.net.SocketTimeoutException) {
                    continue
                } catch (_: Exception) {
                    return@Thread
                }
                client = dp.socketAddress
                val p = PacketCodec.decode(buf, dp.length)
                if (p.reliable) send(Messages.packetAck(listOf(p.sequence)))
                when (p.messageId) {
                    Msg.CompleteAgentMovement -> {
                        val handle = (256000L shl 32) or 256000L
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent).uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 25f).vec3(1f, 0f, 0f)
                                    .u64(handle)
                                    .u32(0).u16(0)
                                    .toByteArray(),
                                true,
                            ),
                            zero = true,
                        )
                    }

                    Msg.ChatFromViewer -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // agentId
                        val _ = r.uuid() // sessionId
                        val msg = r.str2()
                        val _ = r.u8() // chatType
                        val ch = r.s32()
                        val _ = sentChats.add(SentChat(ch, msg))
                        signal.signal()
                    }

                    Msg.ActivateGroup -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // agentId
                        val _ = r.uuid() // sessionId
                        val groupId = r.uuid()
                        val _ = activateGroupIds.add(groupId)
                        signal.signal()
                    }

                    Msg.GroupTitlesRequest -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // agentId
                        val _ = r.uuid() // sessionId
                        val groupId = r.uuid()
                        val requestId = r.uuid()
                        val _ = titleRequestCount.incrementAndGet()
                        onTitlesRequest?.invoke(groupId, requestId)
                        signal.signal()
                    }

                    Msg.GroupTitleUpdate -> {
                        val r = WireReader(p.body)
                        val _ = r.uuid() // agentId
                        val _ = r.uuid() // sessionId
                        val groupId = r.uuid()
                        val roleId = r.uuid()
                        val _ = titleUpdateCalls.add(TitleUpdateCall(groupId, roleId))
                        signal.signal()
                    }

                    Msg.LogoutRequest -> {
                        send(
                            Outgoing(
                                Msg.LogoutReply,
                                WireWriter().uuid(agent).uuid(agent).u8(1).uuid(UUID(0, 0)).toByteArray(),
                                true,
                            ),
                        )
                    }
                }
            }
        }.apply {
            isDaemon = true
            start()
        }

        fun send(o: Outgoing, zero: Boolean = false) {
            val c = client ?: return
            val s = ++seq
            val flags = if (o.reliable) PacketFlags.RELIABLE else 0
            val bytes = if (zero) {
                PacketCodec.encodeZeroCoded(s, flags, o.id, o.body)
            } else {
                PacketCodec.encode(s, flags, o.id, o.body)
            }
            socket.send(DatagramPacket(bytes, bytes.size, c))
        }

        fun sendOwnerSay(sourceId: UUID, fromName: String, message: String, ownerId: UUID = agent) {
            val body = WireWriter()
                .str1(fromName)
                .uuid(sourceId)
                .uuid(ownerId)
                .u8(2) // CHAT_SOURCE_OBJECT
                .u8(8) // CHAT_TYPE_OWNER
                .u8(1) // audible
                .vec3(128f, 128f, 25f)
                .str2(message)
                .toByteArray()
            send(Outgoing(Msg.ChatFromSimulator, body, true))
        }

        fun sendAgentGroups(groups: List<Pair<UUID, String>>) {
            val w = WireWriter()
                .uuid(agent)
                .u8(groups.size)
            for ((groupId, name) in groups) {
                w.uuid(groupId)
                    .u64(0L)
                    .bool(true)
                    .uuid(UUID(0L, 0L))
                    .s32(0)
                    .str1(name)
            }
            send(Outgoing(Msg.AgentGroupDataUpdate, w.toByteArray(), true))
        }

        fun sendGroupTitlesReply(groupId: UUID, requestId: UUID, titles: List<GroupTitle>) {
            val w = WireWriter()
                .uuid(agent)
                .uuid(groupId)
                .uuid(requestId)
                .u8(titles.size)
            for (t in titles) {
                w.str1(t.title)
                    .uuid(t.roleId)
                    .bool(t.selected)
            }
            send(Outgoing(Msg.GroupTitlesReply, w.toByteArray(), true))
        }

        fun loginResult(): LoginResult = LoginResult(
            agentId = agent.toString(),
            sessionId = UUID.randomUUID().toString(),
            secureSessionId = UUID.randomUUID().toString(),
            circuitCode = 45678,
            simIp = "127.0.0.1",
            simPort = socket.localPort,
            seedCapability = "",
            firstName = "Test",
            lastName = "Resident",
            regionX = 256000,
            regionY = 256000,
            message = "",
            buddies = emptyList(),
            inventoryRootId = null,
            mfaHash = null,
            raw = emptyMap(),
        )

        override fun close() {
            running = false
            socket.close()
            thread.join(1_000)
        }
    }

    @Test
    fun registryClassifiesGetSitIdGetGroupAndSetGroup() {
        assertEquals(RlvaCommandCategory.MOVEMENT_AND_SIT, classifyRlvaCommandBehaviour("getsitid"))
        assertEquals(RlvaCommandCategory.MOVEMENT_AND_SIT, RlvaEngine.classifyCommand("GETSITID"))
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, classifyRlvaCommandBehaviour("getgroup"))
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, RlvaEngine.classifyCommand("GETGROUP"))
        assertEquals(RlvaCommandCategory.WORLD_AND_ENVIRONMENT, classifyRlvaCommandBehaviour("setgroup"))
    }

    @Test
    fun parseSetGroupOptionSplitsGroupAndOptionalRole() {
        assertEquals("Builders Brewery" to null, parseSetGroupOption("Builders Brewery"))
        assertEquals("Builders Brewery" to "Officer", parseSetGroupOption("Builders Brewery;Officer"))
        assertEquals("Builders Brewery" to "Lead Builder", parseSetGroupOption(" Builders Brewery ; Lead Builder "))
        assertEquals("Builders Brewery" to null, parseSetGroupOption("Builders Brewery;"))
        assertEquals("Builders Brewery" to null, parseSetGroupOption("Builders Brewery;   "))
        assertNull(parseSetGroupOption(""))
        assertNull(parseSetGroupOption("   "))
        assertNull(parseSetGroupOption(";Officer"))
    }

    @Test
    fun engineParsesGetSitIdGetGroupAndSetGroupAndRecordsAuditOutcomes() {
        val engine = RlvaEngine(enabled = true)
        val relayId = UUID.randomUUID()

        val validEffects = engine.processCommand(
            relayId,
            "Relay",
            "@getsitid=42,getgroup=43,setgroup:Builders Brewery=force,setgroup:Builders Brewery;Officer=force,setgroup:none=force",
        )
        assertEquals(
            listOf(
                RlvaEffect.QuerySitId(channel = 42),
                RlvaEffect.QueryActiveGroup(channel = 43),
                RlvaEffect.ForceSetGroup(groupSpecifier = "Builders Brewery", roleTitle = null, sourceObjectId = relayId),
                RlvaEffect.ForceSetGroup(groupSpecifier = "Builders Brewery", roleTitle = "Officer", sourceObjectId = relayId),
                RlvaEffect.ForceSetGroup(groupSpecifier = "none", roleTitle = null, sourceObjectId = relayId),
            ),
            validEffects,
        )
        assertEquals(5, engine.auditLog().size)
        assertTrue(engine.auditLog().all { it.outcome == RlvaAuditOutcome.APPLIED })

        engine.clearAuditLog()
        val invalidEffects = engine.processCommand(
            relayId,
            "Relay",
            "@getsitid=0,getsitid=-5,getsitid=abc,getgroup=0,getgroup=-1,getgroup=xyz,setgroup=force,setgroup:;Officer=force,setgroup=bogus",
        )
        assertTrue("Invalid channels and malformed setgroup commands must emit zero effects", invalidEffects.isEmpty())
        assertEquals(9, engine.auditLog().size)
        assertTrue(engine.auditLog().all { it.outcome == RlvaAuditOutcome.UNSUPPORTED })
    }

    @Test
    fun enginePreservesSetGroupRestrictionLocksAndEnforcesOwnership() {
        val engine = RlvaEngine(enabled = true)
        val collarA = UUID.randomUUID()
        val collarB = UUID.randomUUID()
        val intruder = UUID.randomUUID()

        assertTrue(engine.canSetGroup())
        assertTrue(engine.canForceSetGroupBy(intruder))
        assertTrue(engine.canForceSetGroupBy(null))

        val _ = engine.processCommand(collarA, "CollarA", "@setgroup=n")
        assertFalse(engine.canSetGroup())
        assertTrue("Sole holder of @setgroup=n may override with @setgroup=force", engine.canForceSetGroupBy(collarA))
        assertFalse("Other object must be blocked by CollarA's @setgroup=n", engine.canForceSetGroupBy(intruder))
        assertFalse("Null issuer must be blocked while locked", engine.canForceSetGroupBy(null))

        val _ = engine.processCommand(collarB, "CollarB", "@setgroup=add")
        assertFalse("Neither holder may override when two objects hold @setgroup=n", engine.canForceSetGroupBy(collarA))
        assertFalse(engine.canForceSetGroupBy(collarB))

        val _ = engine.processCommand(collarB, "CollarB", "@setgroup=rem")
        assertTrue(engine.canForceSetGroupBy(collarA))
        assertFalse(engine.canForceSetGroupBy(collarB))

        val _ = engine.processCommand(collarA, "CollarA", "@setgroup=y")
        assertTrue(engine.canSetGroup())
        assertTrue(engine.canForceSetGroupBy(intruder))

        val _ = engine.processCommand(collarA, "CollarA", "@setgroup=n")
        engine.enabled = false
        assertTrue(engine.canForceSetGroupBy(intruder))
        assertTrue(engine.canForceSetGroupBy(null))
    }

    @Test
    fun trustPolicyBlocksGetSitIdGetGroupAndSetGroupWhenCategoryDisallowed() {
        val engine = RlvaEngine(enabled = true)
        val objId = UUID.randomUUID()

        // FURNITURE_SAFE allows only MOVEMENT_AND_SIT; WORLD_AND_ENVIRONMENT is blocked.
        engine.trustPolicy = RlvaTrustPolicy.forPreset(RlvaTrustPreset.FURNITURE_SAFE)
        val effects = engine.processCommand(
            objId,
            "Furniture",
            "@getsitid=100,getgroup=101,setgroup:Builders Brewery=force",
            ownerAuthorized = false,
        )
        assertEquals(listOf(RlvaEffect.QuerySitId(channel = 100)), effects)
        val log = engine.auditLog()
        assertEquals(3, log.size)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, log[0].outcome)
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, log[1].outcome)
        assertEquals(RlvaAuditOutcome.APPLIED, log[2].outcome)

        // Disabling MOVEMENT_AND_SIT blocks @getsitid.
        engine.clearAuditLog()
        engine.trustPolicy = RlvaTrustPolicy.forPreset(RlvaTrustPreset.STRICT_OWNER_ONLY)
            .withCategoryAllowed(RlvaCommandCategory.MOVEMENT_AND_SIT, false)
        assertTrue(engine.processCommand(objId, "Relay", "@getsitid=102").isEmpty())
        assertEquals(RlvaAuditOutcome.BLOCKED_BY_POLICY, engine.auditLog().single().outcome)
    }

    @Test
    fun sessionGetSitIdReturnsNullUuidWhenStandingOrGroundSittingAndRootUuidWhenSeated() = runBlocking {
        FakeRlvaGroupSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val relayId = UUID.randomUUID()
                val avatarLocalId = 40L
                val rootPrimLocalId = 100L
                val childPrimLocalId = 101L
                val rootPrimUuid = UUID.randomUUID()
                val childPrimUuid = UUID.randomUUID()

                // 1. Avatar standing (parentId = 0)
                session.scene.putForTest(
                    SimObject(
                        localId = avatarLocalId,
                        fullId = sim.agent,
                        pcode = 47,
                        position = Vec3(128f, 128f, 25f),
                        parentId = 0L,
                    ),
                )
                sim.sendOwnerSay(relayId, "Relay", "@getsitid=501")
                val standingReply = sim.signal.awaitValue(2_000L, "getsitid standing reply") {
                    sim.sentChats.firstOrNull { it.channel == 501 }
                }
                assertEquals(RlvaEngine.NULL_UUID.toString(), standingReply.message)

                // 2. Avatar seated on root prim
                session.scene.putForTest(
                    SimObject(
                        localId = rootPrimLocalId,
                        fullId = rootPrimUuid,
                        pcode = 9,
                        position = Vec3(130f, 128f, 25f),
                        parentId = 0L,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = avatarLocalId,
                        fullId = sim.agent,
                        pcode = 47,
                        position = Vec3(0f, 0f, 0.5f),
                        parentId = rootPrimLocalId,
                    ),
                )
                sim.sendOwnerSay(relayId, "Relay", "@getsitid=502")
                val rootReply = sim.signal.awaitValue(2_000L, "getsitid root prim reply") {
                    sim.sentChats.firstOrNull { it.channel == 502 }
                }
                assertEquals(rootPrimUuid.toString(), rootReply.message)

                // 3. Avatar seated on child prim of linkset -> must reply with linkset ROOT UUID
                session.scene.putForTest(
                    SimObject(
                        localId = childPrimLocalId,
                        fullId = childPrimUuid,
                        pcode = 9,
                        position = Vec3(0.5f, 0f, 0f),
                        parentId = rootPrimLocalId,
                    ),
                )
                session.scene.putForTest(
                    SimObject(
                        localId = avatarLocalId,
                        fullId = sim.agent,
                        pcode = 47,
                        position = Vec3(0f, 0f, 0.5f),
                        parentId = childPrimLocalId,
                    ),
                )
                sim.sendOwnerSay(relayId, "Relay", "@getsitid=503")
                val childReply = sim.signal.awaitValue(2_000L, "getsitid child prim reply") {
                    sim.sentChats.firstOrNull { it.channel == 503 }
                }
                assertEquals(rootPrimUuid.toString(), childReply.message)

                // 4. Avatar ground-sitting (parentId = 0) -> must reply with NULL_UUID
                session.scene.putForTest(
                    SimObject(
                        localId = avatarLocalId,
                        fullId = sim.agent,
                        pcode = 47,
                        position = Vec3(128f, 128f, 25f),
                        parentId = 0L,
                    ),
                )
                sim.sendOwnerSay(relayId, "Relay", "@getsitid=504")
                val groundReply = sim.signal.awaitValue(2_000L, "getsitid ground sit reply") {
                    sim.sentChats.firstOrNull { it.channel == 504 }
                }
                assertEquals(RlvaEngine.NULL_UUID.toString(), groundReply.message)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun sessionGetGroupAndSetGroupForceByNameUuidNoneAndUnknown() = runBlocking {
        FakeRlvaGroupSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val groupA = UUID.randomUUID()
                val groupB = UUID.randomUUID()
                val relayId = UUID.randomUUID()

                sim.sendAgentGroups(listOf(groupA to "Builders Brewery", groupB to "Roleplay Guild"))
                val _ = session.groups.awaitStateValue(2_000L, "groups synced") { list ->
                    list.takeIf { it.size == 2 }
                }

                // 1. No active group -> @getgroup replies "none"
                sim.sendOwnerSay(relayId, "Relay", "@getgroup=601")
                val noneReply = sim.signal.awaitValue(2_000L, "getgroup none") {
                    sim.sentChats.firstOrNull { it.channel == 601 }
                }
                assertEquals("none", noneReply.message)

                // 2. @setgroup by case-insensitive name activates groupA
                sim.sendOwnerSay(relayId, "Relay", "@setgroup:builders brewery=force")
                sim.signal.awaitCondition(2_000L, "ActivateGroup for groupA") {
                    sim.activateGroupIds.contains(groupA)
                }
                assertEquals(groupA, session.activeGroupId.value)

                // 3. @getgroup now returns active group name
                sim.sendOwnerSay(relayId, "Relay", "@getgroup=602")
                val activeReply = sim.signal.awaitValue(2_000L, "getgroup active") {
                    sim.sentChats.firstOrNull { it.channel == 602 }
                }
                assertEquals("Builders Brewery", activeReply.message)

                // 4. @setgroup by exact UUID activates groupB
                sim.sendOwnerSay(relayId, "Relay", "@setgroup:$groupB=force")
                sim.signal.awaitCondition(2_000L, "ActivateGroup for groupB") {
                    sim.activateGroupIds.contains(groupB)
                }
                val _ = session.activeGroupId.awaitState(2_000L, "activeGroupId updated to groupB") {
                    it == groupB
                }

                // 5. Unknown group is ignored without sending ActivateGroup
                val countBeforeUnknown = sim.activateGroupIds.size
                sim.sendOwnerSay(relayId, "Relay", "@setgroup:Not A Real Group=force")
                sim.sendOwnerSay(relayId, "Relay", "@getgroup=603")
                val afterUnknownReply = sim.signal.awaitValue(2_000L, "getgroup after unknown") {
                    sim.sentChats.firstOrNull { it.channel == 603 }
                }
                assertEquals("Roleplay Guild", afterUnknownReply.message)
                assertEquals(countBeforeUnknown, sim.activateGroupIds.size)

                // 6. @setgroup:none=force deactivates active group
                sim.sendOwnerSay(relayId, "Relay", "@setgroup:none=force")
                sim.signal.awaitCondition(2_000L, "ActivateGroup NULL_UUID") {
                    sim.activateGroupIds.contains(Messages.NULL_UUID)
                }
                val _ = session.activeGroupId.awaitState(2_000L, "activeGroupId cleared to null") {
                    it == null
                }

                sim.sendOwnerSay(relayId, "Relay", "@getgroup=604")
                val deactivatedReply = sim.signal.awaitValue(2_000L, "getgroup after none") {
                    sim.sentChats.firstOrNull { it.channel == 604 }
                }
                assertEquals("none", deactivatedReply.message)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun sessionSetGroupForceWithRoleFetchesUncachedTitlesUsesCacheAndSurvivesTimeout() = runBlocking {
        FakeRlvaGroupSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)
                session.rlvaGroupTitlesTimeoutMs = 250L

                val groupA = UUID.randomUUID()
                val groupB = UUID.randomUUID()
                val everyoneRole = Messages.NULL_UUID
                val officerRole = UUID.randomUUID()
                val mentorRole = UUID.randomUUID()
                val collarId = UUID.randomUUID()

                sim.sendAgentGroups(listOf(groupA to "Builders Brewery", groupB to "Stalled Group"))
                val _ = session.groups.awaitStateValue(2_000L, "groups synced") { list ->
                    list.takeIf { it.size == 2 }
                }

                // 1. Uncached titles: @setgroup:<group>;<role>=force sends GroupTitlesRequest, awaits reply, sends GroupTitleUpdate
                sim.onTitlesRequest = { gid, reqId ->
                    if (gid == groupA) {
                        sim.sendGroupTitlesReply(
                            gid,
                            reqId,
                            listOf(
                                GroupTitle(roleId = everyoneRole, title = "Everyone", selected = true),
                                GroupTitle(roleId = officerRole, title = "Officer", selected = false),
                                GroupTitle(roleId = mentorRole, title = "Mentor", selected = false),
                            ),
                        )
                    }
                }
                sim.sendOwnerSay(collarId, "Collar", "@setgroup:Builders Brewery;officer=force")
                val firstUpdate = sim.signal.awaitValue(2_000L, "GroupTitleUpdate for Officer") {
                    sim.titleUpdateCalls.firstOrNull { it.groupId == groupA && it.roleId == officerRole }
                }
                assertEquals(officerRole, firstUpdate.roleId)
                assertEquals(groupA, session.activeGroupId.value)
                assertEquals(1, sim.titleRequestCount.get())
                val _ = session.groupTitles.awaitState(2_000L, "Officer title selected in cache") { map ->
                    map[groupA]?.firstOrNull { it.roleId == officerRole }?.selected == true
                }

                // 2. Cached titles: switching to another role uses cache without another GroupTitlesRequest
                sim.sendOwnerSay(collarId, "Collar", "@setgroup:Builders Brewery;MENTOR=force")
                val secondUpdate = sim.signal.awaitValue(2_000L, "GroupTitleUpdate for Mentor") {
                    sim.titleUpdateCalls.firstOrNull { it.groupId == groupA && it.roleId == mentorRole }
                }
                assertEquals(mentorRole, secondUpdate.roleId)
                assertEquals("Cached titles must not send another GroupTitlesRequest", 1, sim.titleRequestCount.get())

                // 3. Stalled GroupTitlesReply times out cleanly without wedging subsequent RLVa commands
                sim.onTitlesRequest = null
                sim.sendOwnerSay(collarId, "Collar", "@setgroup:Stalled Group;MissingRole=force")
                sim.signal.awaitCondition(2_000L, "ActivateGroup for Stalled Group") {
                    sim.activateGroupIds.contains(groupB)
                }
                // Follow-up command on the async worker must still execute after timeout elapses.
                sim.sendOwnerSay(collarId, "Collar", "@setgroup:Builders Brewery=force")
                val _ = session.activeGroupId.awaitState(2_000L, "Subsequent @setgroup=force after timeout") {
                    it == groupA
                }
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun sessionSetGroupForceEnforcesLockOwnershipAcrossObjects() = runBlocking {
        FakeRlvaGroupSim().use { sim ->
            val http = FakeHttp { _, _ -> HttpResponse(404, ByteArray(0)) }
            val scope = liveIoTestScope()
            val session = createTestViewerSession(http, scope)
            try {
                session.connect(sim.loginResult())
                val _ = session.state.first { it == ConnectionState.CONNECTED }
                session.setRlvaEnabled(true)

                val groupA = UUID.randomUUID()
                val groupB = UUID.randomUUID()
                val collarId = UUID.randomUUID()
                val intruderId = UUID.randomUUID()

                sim.sendAgentGroups(listOf(groupA to "Collar Group", groupB to "Other Group"))
                val _ = session.groups.awaitStateValue(2_000L, "groups synced") { list ->
                    list.takeIf { it.size == 2 }
                }

                // Collar locks @setgroup=n
                sim.sendOwnerSay(collarId, "Collar", "@setgroup=n")
                val _ = session.rlvaRestrictions.awaitState(2_000L, "setgroup lock active") {
                    !session.rlva.canSetGroup()
                }

                // Intruder tries to force group switch -> blocked
                sim.sendOwnerSay(intruderId, "Intruder", "@setgroup:Other Group=force")
                sim.sendOwnerSay(intruderId, "Intruder", "@getgroup=701")
                val blockedReply = sim.signal.awaitValue(2_000L, "getgroup after blocked force") {
                    sim.sentChats.firstOrNull { it.channel == 701 }
                }
                assertEquals("none", blockedReply.message)
                assertTrue("Unauthorized object must not send ActivateGroup", sim.activateGroupIds.isEmpty())

                // Sole lock holder (collar) CAN force group switch
                sim.sendOwnerSay(collarId, "Collar", "@setgroup:Collar Group=force")
                sim.signal.awaitCondition(2_000L, "Collar self-override ActivateGroup") {
                    sim.activateGroupIds.contains(groupA)
                }
                assertEquals(groupA, session.activeGroupId.value)

                // Sole lock holder (collar) can also clear active group and publish null before ActivateGroup is sent
                sim.sendOwnerSay(collarId, "Collar", "@setgroup:none=force")
                sim.signal.awaitCondition(2_000L, "Collar self-override ActivateGroup NULL_UUID") {
                    sim.activateGroupIds.contains(Messages.NULL_UUID)
                }
                assertNull(session.activeGroupId.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
