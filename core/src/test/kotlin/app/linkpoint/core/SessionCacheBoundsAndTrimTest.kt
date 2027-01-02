package app.linkpoint.core

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.AvatarName
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupPowers
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.PacketCodec
import app.linkpoint.core.net.PacketFlags
import app.linkpoint.core.net.Received
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import app.linkpoint.core.scene.MediaVersion
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.tools.ParsedLandmarkAsset
import app.linkpoint.core.tools.ResolvedLandmark
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketAddress
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicLong

/**
 * Behavioral tests verifying tier-scaled LRU bounds, [ViewerSession.trimNavigationCaches],
 * and [ViewerSession.applyDeviceTier] across live group chat rosters, group land/accounting,
 * static group rosters/admin, and all six auxiliary session maps.
 */
class SessionCacheBoundsAndTrimTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class MinimalSessionSim : AutoCloseable {
        val socket = DatagramSocket(0, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 150 }
        val agent: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val avatarPropertiesRequests = CopyOnWriteArrayList<UUID>()
        val avatarPropertiesSignal = TestSignal()

        @Volatile private var running = true

        @Volatile private var client: SocketAddress? = null
        private var seq = 0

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
                val pkt = PacketCodec.decode(buf, dp.length)
                if (pkt.reliable) send(Messages.packetAck(listOf(pkt.sequence)))
                when (pkt.messageId) {
                    Msg.CompleteAgentMovement -> {
                        send(
                            Outgoing(
                                Msg.AgentMovementComplete,
                                WireWriter()
                                    .uuid(agent)
                                    .uuid(UUID.randomUUID())
                                    .vec3(128f, 128f, 30f)
                                    .vec3(1f, 0f, 0f)
                                    .u64((1000L * 256 shl 32) or (1001L * 256))
                                    .u32(0)
                                    .u16(0)
                                    .toByteArray(),
                                true,
                            ),
                        )
                        send(
                            Outgoing(
                                Msg.RegionHandshake,
                                WireWriter()
                                    .u32(0)
                                    .u8(11)
                                    .str1("Cache Region")
                                    .uuid(UUID.randomUUID())
                                    .bool(false)
                                    .f32(20f)
                                    .toByteArray(),
                                true,
                            ),
                        )
                    }

                    Msg.AvatarPropertiesRequest -> {
                        val reader = WireReader(pkt.body)
                        val _ = reader.uuid()
                        val _ = reader.uuid()
                        val _ = avatarPropertiesRequests.add(reader.uuid())
                        avatarPropertiesSignal.signal()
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

        fun send(msg: Outgoing) {
            val dest = client ?: return
            val encoded = PacketCodec.encode(++seq, if (msg.reliable) PacketFlags.RELIABLE else 0, msg.id, msg.body)
            val _ = runCatching { socket.send(DatagramPacket(encoded, encoded.size, dest)) }
        }

        override fun close() {
            running = false
            val _ = runCatching { socket.close() }
        }
    }

    private class FakeSessionHttp(
        private val allowedExperiences: List<UUID> = emptyList(),
    ) : Http {
        val eqEvents = ScriptedEventQueue()

        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = when {
            url.endsWith("/get-experiences") -> {
                val payload = mapOf("experiences" to allowedExperiences, "blocked" to emptyList<UUID>())
                HttpResponse(200, Llsd.toXml(payload).toByteArray())
            }

            url.contains("/experience-info") -> {
                val requested = url.substringAfter("?", "")
                    .split("&")
                    .mapNotNull { param ->
                        if (param.startsWith("public_id=")) {
                            runCatching { UUID.fromString(param.removePrefix("public_id=")) }.getOrNull()
                        } else {
                            null
                        }
                    }
                val summaries = requested.map { id ->
                    mapOf(
                        "public_id" to id,
                        "name" to "Exp $id",
                        "description" to "Test experience",
                    )
                }
                HttpResponse(200, Llsd.toXml(mapOf("experience_keys" to summaries)).toByteArray())
            }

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
            url.endsWith("/seed") -> {
                val caps = mapOf(
                    "EventQueueGet" to "https://caps.test/eq",
                    "ChatSessionRequest" to "https://caps.test/chat-session",
                    "GetExperiences" to "https://caps.test/get-experiences",
                    "ExperiencePreferences" to "https://caps.test/experience-preferences",
                    "GetExperienceInfo" to "https://caps.test/experience-info",
                )
                HttpResponse(200, Llsd.toXml(caps).toByteArray())
            }

            url.endsWith("/eq") -> eqEvents.pollResponse()

            url.endsWith("/chat-session") -> HttpResponse(200, Llsd.toXml(mapOf("success" to true)).toByteArray())

            else -> HttpResponse(404, ByteArray(0))
        }
    }

    private fun login(sim: MinimalSessionSim) = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = "",
        circuitCode = 881,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "https://caps.test/seed",
        firstName = "Cache",
        lastName = "Tester",
        regionX = 256000,
        regionY = 256256,
        message = "",
        buddies = emptyList(),
        inventoryRootId = null,
        inventorySkeleton = emptyList(),
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun rx(msgId: Int, body: ByteArray): Received = Received(msgId, body)

    private fun encodeAvatarGroupsReply(agentId: UUID, avatarId: UUID, groupId: UUID, name: String): Received = rx(
        Msg.AvatarGroupsReply,
        WireWriter()
            .uuid(agentId)
            .uuid(avatarId)
            .u8(1)
            .u64(0L)
            .bool(true)
            .str1("Member")
            .uuid(groupId)
            .str1(name)
            .uuid(Messages.NULL_UUID)
            .toByteArray(),
    )

    private fun encodeGroupProfileReply(agentId: UUID, groupId: UUID, name: String): Received = rx(
        Msg.GroupProfileReply,
        WireWriter()
            .uuid(agentId)
            .uuid(groupId)
            .str1(name)
            .str2("Charter for $name")
            .bool(true)
            .str1("Member")
            .u64(GroupPowers.GP_ACCOUNTING_ACCOUNTABLE)
            .uuid(Messages.NULL_UUID)
            .uuid(agentId)
            .s32(10)
            .bool(false)
            .s32(100)
            .s32(10)
            .s32(2)
            .bool(true)
            .bool(false)
            .uuid(Messages.NULL_UUID)
            .toByteArray(),
    )

    private fun encodeGroupTitlesReply(agentId: UUID, groupId: UUID, title: String): Received = rx(
        Msg.GroupTitlesReply,
        WireWriter()
            .uuid(agentId)
            .uuid(groupId)
            .uuid(UUID.randomUUID())
            .u8(1)
            .str1(title)
            .uuid(UUID.randomUUID())
            .bool(true)
            .toByteArray(),
    )

    private fun encodeGroupNoticesListReply(agentId: UUID, groupId: UUID, subject: String): Received = rx(
        Msg.GroupNoticesListReply,
        WireWriter()
            .uuid(agentId)
            .uuid(groupId)
            .u8(1)
            .uuid(UUID.randomUUID())
            .u32(1_700_000_000L)
            .str2("Sender")
            .str2(subject)
            .bool(false)
            .u8(0)
            .toByteArray(),
    )

    private fun encodeScriptRunningReply(objectId: UUID, itemId: UUID, running: Boolean = true): Received = rx(
        Msg.ScriptRunningReply,
        WireWriter()
            .uuid(objectId)
            .uuid(itemId)
            .bool(running)
            .bool(true)
            .toByteArray(),
    )

    private fun encodeGroupRoleMembersReply(agentId: UUID, groupId: UUID, roleId: UUID, memberId: UUID): Received = rx(
        Msg.GroupRoleMembersReply,
        WireWriter()
            .uuid(agentId)
            .uuid(groupId)
            .uuid(UUID.randomUUID())
            .u32(1L)
            .u8(1)
            .uuid(roleId)
            .uuid(memberId)
            .toByteArray(),
    )

    private fun encodePlacesReply(agentId: UUID, groupId: UUID, transactionId: UUID): Received = rx(
        Msg.PlacesReply,
        WireWriter()
            .uuid(agentId)
            .uuid(groupId)
            .uuid(transactionId)
            .u8(1)
            .uuid(groupId)
            .str1("Parcel $groupId")
            .str1("Desc")
            .s32(512)
            .s32(512)
            .u8(0)
            .f32(0f)
            .f32(0f)
            .f32(0f)
            .str1("Cache Region")
            .uuid(Messages.NULL_UUID)
            .f32(0f)
            .s32(0)
            .toByteArray(),
    )

    private fun encodeGroupAccountSummaryReply(agentId: UUID, groupId: UUID, requestId: UUID): Received = rx(
        Msg.GroupAccountSummaryReply,
        WireWriter()
            .uuid(agentId)
            .uuid(groupId)
            .uuid(requestId)
            .s32(7)
            .s32(0)
            .str1("2026-12-08")
            .s32(500) // balance
            .s32(100) // totalCredits
            .s32(50) // totalDebits
            .s32(0) // objectTaxCurrent
            .s32(0) // lightTaxCurrent
            .s32(0) // landTaxCurrent
            .s32(0) // groupTaxCurrent
            .s32(0) // parcelDirFeeCurrent
            .s32(0) // objectTaxEstimate
            .s32(0) // lightTaxEstimate
            .s32(0) // landTaxEstimate
            .s32(0) // groupTaxEstimate
            .s32(0) // parcelDirFeeEstimate
            .s32(1) // nonExemptMembers
            .str1("2026-12-01") // lastTaxDate
            .str1("2026-12-15") // taxDate
            .toByteArray(),
    )

    @Test
    fun trimNavigationCachesEvictsLiveRostersLandAccountingAndSixAuxiliaryMapsAcrossAllTiers() = runBlocking {
        val experienceIds = List(40) { UUID(0xE000L, it.toLong() + 1L) }
        MinimalSessionSim().use { sim ->
            val http = FakeSessionHttp(allowedExperiences = experienceIds)
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                deviceTier = DeviceTier.STANDARD,
            )
            try {
                session.connect(login(sim))
                val standard = DeviceTierDefaults.STANDARD

                // Populate active group session + active group id + idle groups across all caches.
                val activeSessionGroup = UUID(0xA000L, 1L)
                val idleSessionGroups = List(standard.groupSessionRosterGroupsCap - 1) { UUID(0xA000L, it.toLong() + 2L) }
                for (gid in listOf(activeSessionGroup) + idleSessionGroups) {
                    session.startGroupSession(gid)
                    http.eqEvents.add(
                        mapOf(
                            "message" to "ChatterBoxSessionAgentListUpdates",
                            "body" to mapOf(
                                "session_id" to gid,
                                "agent_updates" to mapOf(
                                    UUID(0xB000L, gid.leastSignificantBits).toString() to mapOf(
                                        "transition" to "ENTER",
                                        "name" to "Participant",
                                    ),
                                ),
                            ),
                        ),
                    )
                }
                val _ = session.groupSessionRosters.awaitState(what = "all live group rosters populated") {
                    it.size == standard.groupSessionRosterGroupsCap
                }
                // Remove idleSessionGroups from activeGroupSessions via leaveGroupSession would clear their rosters;
                // instead verify activeSessionGroup protection under MODERATE & NORMAL and full clear under AGGRESSIVE.
                // Seed group profiles, titles, notices, land/accounting (activeSessionGroup + idle groups).
                val allGroups = List(standard.groupProfilesCacheCap) { i ->
                    if (i == 0) activeSessionGroup else UUID(0xC000L, i.toLong())
                }
                for ((idx, gid) in allGroups.withIndex()) {
                    session.dispatchMessageForTest(encodeGroupProfileReply(sim.agent, gid, "Group $idx"))
                    session.dispatchMessageForTest(encodeGroupTitlesReply(sim.agent, gid, "Title $idx"))
                    if (idx < standard.groupNoticeSummariesCacheCap) {
                        session.dispatchMessageForTest(encodeGroupNoticesListReply(sim.agent, gid, "Notice $idx"))
                    }
                }
                for (gid in allGroups.take(standard.groupLandAccountingCacheGroupsCap)) {
                    val tx = session.requestGroupParcels(gid)
                    session.dispatchMessageForTest(encodePlacesReply(sim.agent, gid, tx))
                    val req = session.requestGroupAccountSummary(gid)!!
                    session.dispatchMessageForTest(encodeGroupAccountSummaryReply(sim.agent, gid, req))
                }
                for (i in 1..standard.avatarGroupsCacheCap) {
                    session.dispatchMessageForTest(
                        encodeAvatarGroupsReply(sim.agent, UUID(0xD000L, i.toLong()), activeSessionGroup, "Group 0"),
                    )
                }
                for (i in 1..standard.scriptRunningStatesCacheCap) {
                    session.dispatchMessageForTest(
                        encodeScriptRunningReply(UUID(0xF000L, i.toLong()), UUID(0xF100L, i.toLong())),
                    )
                }
                val _ = session.capabilities.awaitState(what = "experience capabilities loaded") {
                    "GetExperiences" in it && "GetExperienceInfo" in it
                }
                val _ = session.refreshAgentExperiences()

                assertEquals(standard.groupSessionRosterGroupsCap, session.groupSessionRosters.value.size)
                assertEquals(standard.groupLandAccountingCacheGroupsCap, session.groupParcels.value.size)
                assertEquals(standard.groupLandAccountingCacheGroupsCap, session.groupAccounting.value.size)
                assertEquals(standard.avatarGroupsCacheCap, session.avatarGroups.value.size)
                assertEquals(experienceIds.size, session.agentExperiences.value.summaries.size)
                assertEquals(standard.groupProfilesCacheCap, session.groupProfiles.value.size)
                assertEquals(standard.groupTitlesCacheCap, session.groupTitles.value.size)
                assertEquals(standard.groupNoticeSummariesCacheCap, session.groupNoticeSummaries.value.size)
                assertEquals(standard.scriptRunningStatesCacheCap, session.scriptRunningStates.value.size)

                // 1. MODERATE halves capacities while keeping protected activeSessionGroup.
                session.trimNavigationCaches(MemoryTrimTier.MODERATE)
                assertTrue(activeSessionGroup in session.groupSessionRosters.value)
                assertTrue(activeSessionGroup in session.groupParcels.value)
                assertTrue(activeSessionGroup in session.groupAccounting.value)
                assertTrue(activeSessionGroup in session.groupProfiles.value)
                assertTrue(activeSessionGroup in session.groupTitles.value)
                assertTrue(activeSessionGroup in session.groupNoticeSummaries.value)
                assertEquals(standard.avatarGroupsCacheCap / 2, session.avatarGroups.value.size)
                assertEquals(standard.experienceSummaryCacheCap / 2, session.agentExperiences.value.summaries.size)
                assertEquals(standard.groupProfilesCacheCap / 2, session.groupProfiles.value.size)
                assertEquals(standard.groupTitlesCacheCap / 2, session.groupTitles.value.size)
                assertEquals(standard.groupNoticeSummariesCacheCap / 2, session.groupNoticeSummaries.value.size)
                assertEquals(standard.scriptRunningStatesCacheCap / 2, session.scriptRunningStates.value.size)

                // 2. NORMAL evicts unprotected idle entries while preserving activeSessionGroup.
                session.trimNavigationCaches(MemoryTrimTier.NORMAL)
                assertTrue(activeSessionGroup in session.groupSessionRosters.value)
                assertEquals(setOf(activeSessionGroup), session.groupParcels.value.keys)
                assertEquals(setOf(activeSessionGroup), session.groupAccounting.value.keys)
                assertEquals(setOf(activeSessionGroup), session.groupProfiles.value.keys)
                assertEquals(setOf(activeSessionGroup), session.groupTitles.value.keys)
                assertEquals(setOf(activeSessionGroup), session.groupNoticeSummaries.value.keys)
                assertTrue(session.avatarGroups.value.isEmpty())
                assertTrue(session.agentExperiences.value.summaries.isEmpty())
                assertTrue(session.scriptRunningStates.value.isEmpty())

                // 3. AGGRESSIVE clears all non-in-flight entries including activeSessionGroup.
                session.trimNavigationCaches(MemoryTrimTier.AGGRESSIVE)
                assertTrue(session.groupSessionRosters.value.isEmpty())
                assertTrue(session.groupParcels.value.isEmpty())
                assertTrue(session.groupAccounting.value.isEmpty())
                assertTrue(session.groupProfiles.value.isEmpty())
                assertTrue(session.groupTitles.value.isEmpty())
                assertTrue(session.groupNoticeSummaries.value.isEmpty())
                assertTrue(session.avatarGroups.value.isEmpty())
                assertTrue(session.agentExperiences.value.summaries.isEmpty())
                assertTrue(session.scriptRunningStates.value.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun applyDeviceTierShrinksAllSessionCachesAndPropagatesLimitsToGroupControllers() = runBlocking {
        val standard = DeviceTierDefaults.STANDARD
        val constrained = DeviceTierDefaults.CONSTRAINED
        val experienceIds = List(standard.experienceSummaryCacheCap) { UUID(0xE200L, it.toLong() + 1L) }

        MinimalSessionSim().use { sim ->
            val http = FakeSessionHttp(allowedExperiences = experienceIds)
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = http,
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                deviceTier = DeviceTier.STANDARD,
            )
            try {
                session.connect(login(sim))

                // Populate live group rosters up to STANDARD group cap (8) and > CONSTRAINED participant cap (250).
                val liveGroups = List(standard.groupSessionRosterGroupsCap) { UUID(0x1100L, it.toLong() + 1L) }
                for (gid in liveGroups) {
                    session.startGroupSession(gid)
                    http.eqEvents.add(
                        mapOf(
                            "message" to "ChatterBoxSessionAgentListUpdates",
                            "body" to mapOf(
                                "session_id" to gid,
                                "agent_updates" to mapOf(
                                    UUID(0x1200L, gid.leastSignificantBits).toString() to mapOf(
                                        "transition" to "ENTER",
                                        "name" to "Member",
                                    ),
                                ),
                            ),
                        ),
                    )
                }
                val bigLiveGroup = liveGroups.last()
                val manyParticipants = LinkedHashMap<String, Any>(constrained.groupSessionRosterMaxParticipantsPerGroup + 25)
                for (i in 1..(constrained.groupSessionRosterMaxParticipantsPerGroup + 25)) {
                    manyParticipants[UUID(0x1300L, i.toLong()).toString()] = mapOf(
                        "transition" to "ENTER",
                        "name" to "Resident $i",
                    )
                }
                http.eqEvents.add(
                    mapOf(
                        "message" to "ChatterBoxSessionAgentListUpdates",
                        "body" to mapOf(
                            "session_id" to bigLiveGroup,
                            "agent_updates" to manyParticipants,
                        ),
                    ),
                )
                val _ = session.groupSessionRosters.awaitState(what = "big live roster populated under STANDARD") {
                    it.size == standard.groupSessionRosterGroupsCap &&
                        (it[bigLiveGroup]?.size ?: 0) > constrained.groupSessionRosterMaxParticipantsPerGroup
                }

                // Populate groupProfiles, groupTitles, groupNoticeSummaries, land/accounting, static rosters, and groupAdmin.
                val groups = List(standard.groupProfilesCacheCap) { UUID(0x2100L, it.toLong() + 1L) }
                for ((idx, gid) in groups.withIndex()) {
                    session.dispatchMessageForTest(encodeGroupProfileReply(sim.agent, gid, "G$idx"))
                    session.dispatchMessageForTest(encodeGroupTitlesReply(sim.agent, gid, "T$idx"))
                    if (idx < standard.groupNoticeSummariesCacheCap) {
                        session.dispatchMessageForTest(encodeGroupNoticesListReply(sim.agent, gid, "N$idx"))
                    }
                    if (idx < standard.groupLandAccountingCacheGroupsCap) {
                        val tx = session.requestGroupParcels(gid)
                        session.dispatchMessageForTest(encodePlacesReply(sim.agent, gid, tx))
                        val req = session.requestGroupAccountSummary(gid)!!
                        session.dispatchMessageForTest(encodeGroupAccountSummaryReply(sim.agent, gid, req))
                    }
                    if (idx < standard.groupRosterCacheGroupsCap) {
                        session.handleGroupMembersReply(
                            Incoming.GroupMembersReply(
                                groupId = gid,
                                requestId = UUID.randomUUID(),
                                totalMemberCount = 1,
                                members = listOf(GroupMember(UUID(0x3100L, idx.toLong()), 0, "Online", 0L, "Member", false)),
                            ),
                        )
                        session.handleGroupRoleDataReply(
                            Incoming.GroupRoleDataReply(
                                groupId = gid,
                                requestId = UUID.randomUUID(),
                                totalRoleCount = 1,
                                roles = listOf(GroupRoleData(UUID(0x3200L, idx.toLong()), "Role", "Role", "", 0L, 1)),
                            ),
                        )
                        session.dispatchMessageForTest(
                            encodeGroupRoleMembersReply(sim.agent, gid, UUID(0x3200L, idx.toLong()), UUID(0x3100L, idx.toLong())),
                        )
                    }
                }
                for (i in 1..standard.avatarGroupsCacheCap) {
                    session.dispatchMessageForTest(
                        encodeAvatarGroupsReply(sim.agent, UUID(0x4100L, i.toLong()), groups.first(), "G0"),
                    )
                }
                for (i in 1..standard.scriptRunningStatesCacheCap) {
                    session.dispatchMessageForTest(
                        encodeScriptRunningReply(UUID(0x5100L, i.toLong()), UUID(0x5200L, i.toLong())),
                    )
                }
                val _ = session.capabilities.awaitState(what = "experience capabilities loaded") {
                    "GetExperiences" in it && "GetExperienceInfo" in it
                }
                val _ = session.refreshAgentExperiences()

                // Downgrade to CONSTRAINED in place.
                session.applyDeviceTier(DeviceTier.CONSTRAINED)

                assertEquals(constrained.groupSessionRosterGroupsCap, session.currentGroupSessionRosterGroupsCap)
                assertEquals(
                    constrained.groupSessionRosterMaxParticipantsPerGroup,
                    session.currentGroupSessionRosterMaxParticipantsPerGroup,
                )
                assertEquals(constrained.groupLandAccountingCacheGroupsCap, session.currentGroupLandAccountingCacheCap)
                assertEquals(constrained.groupRosterCacheGroupsCap, session.currentGroupRosterCacheCap)
                assertEquals(constrained.groupRosterCacheGroupsCap, session.currentGroupRolesCacheCap)
                assertEquals(constrained.groupRosterCacheGroupsCap, session.currentGroupAdminCacheCap)
                assertEquals(constrained.avatarGroupsCacheCap, session.currentAvatarGroupsCacheCap)
                assertEquals(constrained.experienceSummaryCacheCap, session.currentExperienceSummaryCacheCap)
                assertEquals(constrained.groupProfilesCacheCap, session.currentGroupProfilesCacheCap)
                assertEquals(constrained.groupTitlesCacheCap, session.currentGroupTitlesCacheCap)
                assertEquals(constrained.groupNoticeSummariesCacheCap, session.currentGroupNoticeSummariesCacheCap)
                assertEquals(constrained.scriptRunningStatesCacheCap, session.currentScriptRunningStatesCacheCap)

                // Verify live snapshots were shrunk in place to CONSTRAINED caps.
                assertEquals(constrained.groupSessionRosterGroupsCap, session.groupSessionRosters.value.size)
                assertFalse("Oldest live group roster must be evicted", liveGroups.first() in session.groupSessionRosters.value)
                assertEquals(
                    constrained.groupSessionRosterMaxParticipantsPerGroup,
                    session.groupSessionRosters.value[bigLiveGroup]?.size,
                )
                assertEquals(constrained.groupLandAccountingCacheGroupsCap, session.groupParcels.value.size)
                assertEquals(constrained.groupLandAccountingCacheGroupsCap, session.groupAccounting.value.size)
                assertEquals(constrained.groupRosterCacheGroupsCap, session.groupMembers.value.size)
                assertEquals(constrained.groupRosterCacheGroupsCap, session.groupRoles.value.size)
                assertEquals(constrained.groupRosterCacheGroupsCap, session.groupRoleMembers.value.size)
                assertEquals(constrained.avatarGroupsCacheCap, session.avatarGroups.value.size)
                assertEquals(constrained.experienceSummaryCacheCap, session.agentExperiences.value.summaries.size)
                assertEquals(constrained.groupProfilesCacheCap, session.groupProfiles.value.size)
                assertEquals(constrained.groupTitlesCacheCap, session.groupTitles.value.size)
                assertEquals(constrained.groupNoticeSummariesCacheCap, session.groupNoticeSummaries.value.size)
                assertEquals(constrained.scriptRunningStatesCacheCap, session.scriptRunningStates.value.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    private fun encodePayPriceReply(objectId: UUID, defaultPayPrice: Int = 10): Received = rx(
        Msg.PayPriceReply,
        WireWriter()
            .uuid(objectId)
            .s32(defaultPayPrice)
            .u8(4)
            .s32(5)
            .s32(10)
            .s32(25)
            .s32(50)
            .toByteArray(),
    )

    private fun encodeObjectPropertiesFamily(
        objectId: UUID,
        ownerId: UUID,
        groupId: UUID = Messages.NULL_UUID,
        name: String = "Obj",
    ): Received = rx(
        Msg.ObjectPropertiesFamily,
        WireWriter()
            .u32(0L)
            .uuid(objectId)
            .uuid(ownerId)
            .uuid(groupId)
            .also { w -> repeat(5) { w.u32(0x7FFFFFFFL) } }
            .s32(0)
            .u8(0)
            .s32(0)
            .u32(0)
            .uuid(ownerId)
            .str1(name)
            .str1("desc")
            .toByteArray(),
    )

    @Test
    fun `applyDeviceTier CONSTRAINED resizes all nine metadata caches, DisplayNameCache, and bounded session collections`() = runBlocking {
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)

        MinimalSessionSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = FakeSessionHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                deviceTier = DeviceTier.STANDARD,
            )
            try {
                session.connect(login(sim))

                assertEquals(standard.objectPropertiesCacheCap, session.currentObjectPropertiesCacheCap)
                assertEquals(standard.objectOwnersCacheCap, session.currentObjectOwnersCacheCap)
                assertEquals(standard.groupOwnedObjectsCacheCap, session.currentGroupOwnedObjectsCacheCap)
                assertEquals(standard.requestedObjectPropsCacheCap, session.currentRequestedObjectPropsCacheCap)
                assertEquals(standard.landmarkAssetCacheCap, session.currentLandmarkAssetCacheCap)
                assertEquals(standard.resolvedLandmarksCacheCap, session.currentResolvedLandmarksCacheCap)
                assertEquals(standard.knownNamesCacheCap, session.currentKnownNamesCacheCap)
                assertEquals(standard.requestedNamesCacheCap, session.currentRequestedNamesCacheCap)
                assertEquals(standard.groupNamesCacheCap, session.currentGroupNamesCacheCap)
                assertEquals(standard.requestedGroupNamesCacheCap, session.currentRequestedGroupNamesCacheCap)
                assertEquals(standard.displayNameCacheCap, session.currentDisplayNameCacheCap)
                assertEquals(standard.payPricesCacheCap, session.currentPayPricesCacheCap)
                assertEquals(standard.seenOfflineImKeysCap, session.currentSeenOfflineImKeysCap)
                assertEquals(
                    standard.confirmedMissingInventoryItemIdsCap,
                    session.currentConfirmedMissingInventoryItemIdsCap,
                )

                // Populate beyond CONSTRAINED caps so shrinking verifies immediate eviction.
                val nowMs = System.currentTimeMillis()
                for (i in 1..(constrained.objectPropertiesCacheCap + 20)) {
                    val objId = UUID(0x6100L, i.toLong())
                    val grpId = UUID(0x6200L, i.toLong())
                    session.dispatchMessageForTest(
                        encodeObjectPropertiesFamily(
                            objectId = objId,
                            ownerId = Messages.NULL_UUID,
                            groupId = grpId,
                            name = "Obj $i",
                        ),
                    )
                }
                session.flushPendingObjectMetadata()

                for (i in 1..(constrained.landmarkAssetCacheCap + 15)) {
                    session.putLandmarkAssetForTest(
                        UUID(0x6300L, i.toLong()),
                        ParsedLandmarkAsset(null, 128, 128, 30, 1000L),
                    )
                }
                for (i in 1..(constrained.displayNameCacheCap + 25)) {
                    val uid = UUID(0x6400L, i.toLong())
                    session.seedDisplayNameForTest(
                        AvatarName(uid, "user.$i", "User $i", "User", "$i", false, 0L, nowMs + 600_000L + i),
                    )
                }
                for (i in 1..(constrained.groupNamesCacheCap + 10)) {
                    session.groupNames[UUID(0x6500L, i.toLong())] = "Group $i"
                }
                for (i in 1..(constrained.payPricesCacheCap + 15)) {
                    session.dispatchMessageForTest(encodePayPriceReply(UUID(0x6600L, i.toLong()), defaultPayPrice = i))
                }
                for (i in 1..(constrained.resolvedLandmarksCacheCap + 15)) {
                    val id = UUID(0x6700L, i.toLong())
                    session.putResolvedLandmarkForTest(
                        id,
                        ResolvedLandmark(
                            itemId = id,
                            assetId = id,
                            name = "LM $i",
                            description = "",
                            isFavorite = false,
                            status = ResolvedLandmark.Status.RESOLVED,
                        ),
                    )
                }
                for (i in 1..(constrained.seenOfflineImKeysCap + 25)) {
                    val _ = session.recordOfflineImKeyForTest("offline-im-$i")
                }
                for (i in 1..(constrained.confirmedMissingInventoryItemIdsCap + 25)) {
                    val _ = session.confirmedMissingInventoryItemIds.add(UUID(0x6800L, i.toLong()))
                }

                // Downgrade live session to CONSTRAINED.
                session.applyDeviceTier(DeviceTier.CONSTRAINED)

                assertEquals(constrained.objectPropertiesCacheCap, session.currentObjectPropertiesCacheCap)
                assertEquals(constrained.objectOwnersCacheCap, session.currentObjectOwnersCacheCap)
                assertEquals(constrained.groupOwnedObjectsCacheCap, session.currentGroupOwnedObjectsCacheCap)
                assertEquals(constrained.requestedObjectPropsCacheCap, session.currentRequestedObjectPropsCacheCap)
                assertEquals(constrained.landmarkAssetCacheCap, session.currentLandmarkAssetCacheCap)
                assertEquals(constrained.resolvedLandmarksCacheCap, session.currentResolvedLandmarksCacheCap)
                assertEquals(constrained.knownNamesCacheCap, session.currentKnownNamesCacheCap)
                assertEquals(constrained.requestedNamesCacheCap, session.currentRequestedNamesCacheCap)
                assertEquals(constrained.groupNamesCacheCap, session.currentGroupNamesCacheCap)
                assertEquals(constrained.requestedGroupNamesCacheCap, session.currentRequestedGroupNamesCacheCap)
                assertEquals(constrained.displayNameCacheCap, session.currentDisplayNameCacheCap)
                assertEquals(constrained.payPricesCacheCap, session.currentPayPricesCacheCap)
                assertEquals(constrained.seenOfflineImKeysCap, session.currentSeenOfflineImKeysCap)
                assertEquals(
                    constrained.confirmedMissingInventoryItemIdsCap,
                    session.currentConfirmedMissingInventoryItemIdsCap,
                )

                assertEquals(constrained.objectPropertiesCacheCap, session.objectProperties.value.size)
                assertEquals(constrained.objectOwnersCacheCap, session.objectOwners.value.size)
                assertEquals(constrained.groupOwnedObjectsCacheCap, session.groupOwnedObjects.value.size)
                assertEquals(constrained.landmarkAssetCacheCap, session.landmarkAssetCacheSizeForTest())
                assertEquals(constrained.displayNameCacheCap, session.displayNameCacheSizeForTest())
                assertEquals(constrained.displayNameCacheCap, session.avatarNames.value.size)
                assertEquals(constrained.groupNamesCacheCap, session.knownGroupNames.value.size)
                assertEquals(constrained.payPricesCacheCap, session.payPrices.value.size)
                assertEquals(constrained.resolvedLandmarksCacheCap, session.resolvedLandmarks.value.size)
                assertEquals(constrained.seenOfflineImKeysCap, session.seenOfflineImKeysSizeForTest())
                assertEquals(
                    constrained.confirmedMissingInventoryItemIdsCap,
                    session.confirmedMissingInventoryItemIds.size,
                )
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `bounded session collections enforce configured caps and payPrices clears on region teleport`() = runBlocking {
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)

        MinimalSessionSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = FakeSessionHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            try {
                session.connect(login(sim))

                // 1. _payPrices never exceeds CONSTRAINED cap.
                for (i in 1..(constrained.payPricesCacheCap + 40)) {
                    session.dispatchMessageForTest(encodePayPriceReply(UUID(0x7100L, i.toLong()), defaultPayPrice = i))
                }
                assertEquals(constrained.payPricesCacheCap, session.payPrices.value.size)
                assertFalse("Oldest pay price must be evicted", UUID(0x7100L, 1L) in session.payPrices.value)
                assertTrue(
                    "Newest pay price must be retained",
                    UUID(0x7100L, (constrained.payPricesCacheCap + 40).toLong()) in session.payPrices.value,
                )

                // 2. _resolvedLandmarks never exceeds CONSTRAINED cap and preserves favorites over non-favorites.
                val favId = UUID(0x7200L, 1L)
                session.putResolvedLandmarkForTest(
                    favId,
                    ResolvedLandmark(
                        itemId = favId,
                        assetId = favId,
                        name = "Favorite Home",
                        description = "",
                        isFavorite = true,
                        status = ResolvedLandmark.Status.RESOLVED,
                    ),
                )
                for (i in 2..(constrained.resolvedLandmarksCacheCap + 30)) {
                    val id = UUID(0x7200L, i.toLong())
                    session.putResolvedLandmarkForTest(
                        id,
                        ResolvedLandmark(
                            itemId = id,
                            assetId = id,
                            name = "Landmark $i",
                            description = "",
                            isFavorite = false,
                            status = ResolvedLandmark.Status.RESOLVED,
                        ),
                    )
                }
                assertEquals(constrained.resolvedLandmarksCacheCap, session.resolvedLandmarks.value.size)
                assertTrue("Favorite landmark must be preserved over cold non-favorites", favId in session.resolvedLandmarks.value)

                // 3. seenOfflineImKeys never exceeds CONSTRAINED cap.
                for (i in 1..(constrained.seenOfflineImKeysCap + 50)) {
                    val _ = session.recordOfflineImKeyForTest("key-$i")
                }
                assertEquals(constrained.seenOfflineImKeysCap, session.seenOfflineImKeysSizeForTest())

                // 4. confirmedMissingInventoryItemIds never exceeds CONSTRAINED cap.
                for (i in 1..(constrained.confirmedMissingInventoryItemIdsCap + 50)) {
                    val _ = session.confirmedMissingInventoryItemIds.add(UUID(0x7300L, i.toLong()))
                }
                assertEquals(
                    constrained.confirmedMissingInventoryItemIdsCap,
                    session.confirmedMissingInventoryItemIds.size,
                )

                // 5. Region reset (teleport) clears per-region _payPrices.
                session.resetRegionStateForTeleportTest()
                assertTrue("Region teleport reset must clear _payPrices", session.payPrices.value.isEmpty())
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `trimNavigationCaches evicts cold metadata, landmarks, and names while preserving active self and nearby residents`() = runBlocking {
        MinimalSessionSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = FakeSessionHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                deviceTier = DeviceTier.STANDARD,
            )
            try {
                session.connect(login(sim))

                val selfId = sim.agent
                val nearbyId = UUID(0x8100L, 1L)
                val coldResidentId = UUID(0x8100L, 2L)
                val activeGroupId = UUID(0x8200L, 1L)
                val coldGroupId = UUID(0x8200L, 2L)
                val coldObjectId = UUID(0x8300L, 1L)
                val coldLandmarkAssetId = UUID(0x8400L, 1L)
                val nowMs = System.currentTimeMillis()

                session._nearby.value = listOf(NearbyAvatar(nearbyId, "Nearby Friend", 128, 128, 30, 5.0))
                session.setActiveGroupIdForTest(activeGroupId)

                session.seedDisplayNameForTest(
                    AvatarName(selfId, "self.tester", "Self Tester", "Self", "Tester", false, 0L, nowMs + 600_000L),
                )
                session.seedDisplayNameForTest(
                    AvatarName(nearbyId, "nearby.friend", "Nearby Friend", "Nearby", "Friend", false, 0L, nowMs + 600_000L),
                )
                session.seedDisplayNameForTest(
                    AvatarName(coldResidentId, "cold.stranger", "Cold Stranger", "Cold", "Stranger", false, 0L, nowMs + 600_000L),
                )
                session.applyGroupNames(mapOf(activeGroupId to "Active Group", coldGroupId to "Cold Group"))
                session.dispatchMessageForTest(
                    encodeObjectPropertiesFamily(
                        objectId = coldObjectId,
                        ownerId = Messages.NULL_UUID,
                        groupId = coldGroupId,
                        name = "Cold Prim",
                    ),
                )
                session.dispatchMessageForTest(encodePayPriceReply(coldObjectId, defaultPayPrice = 20))
                session.flushPendingObjectMetadata()
                session.putLandmarkAssetForTest(
                    coldLandmarkAssetId,
                    ParsedLandmarkAsset(null, 64, 64, 25, 2000L),
                )

                assertTrue(coldObjectId in session.objectProperties.value)
                assertTrue(coldObjectId in session.objectOwners.value)
                assertTrue(coldObjectId in session.groupOwnedObjects.value)
                assertTrue(coldObjectId in session.payPrices.value)
                assertTrue(coldResidentId in session.knownNames.value)
                assertTrue(coldResidentId in session.avatarNames.value)
                assertTrue(coldGroupId in session.knownGroupNames.value)
                assertEquals(1, session.landmarkAssetCacheSizeForTest())

                // NORMAL trim evicts cold entries while preserving active self, nearby, and active group.
                session.trimNavigationCaches(MemoryTrimTier.NORMAL)

                assertFalse("Cold object properties must be evicted on NORMAL trim", coldObjectId in session.objectProperties.value)
                assertFalse("Cold object owners must be evicted on NORMAL trim", coldObjectId in session.objectOwners.value)
                assertFalse("Cold group-owned objects must be evicted on NORMAL trim", coldObjectId in session.groupOwnedObjects.value)
                assertFalse("Cold pay prices must be evicted on NORMAL trim", coldObjectId in session.payPrices.value)
                assertEquals("Cold landmark assets must be evicted on NORMAL trim", 0, session.landmarkAssetCacheSizeForTest())

                assertFalse("Cold resident legacy name must be evicted on NORMAL trim", coldResidentId in session.knownNames.value)
                assertFalse("Cold resident display name must be evicted on NORMAL trim", coldResidentId in session.avatarNames.value)
                assertTrue("Self legacy name must survive NORMAL trim", selfId in session.knownNames.value)
                assertTrue("Nearby legacy name must survive NORMAL trim", nearbyId in session.knownNames.value)
                assertTrue("Self display name must survive NORMAL trim", selfId in session.avatarNames.value)
                assertTrue("Nearby display name must survive NORMAL trim", nearbyId in session.avatarNames.value)

                assertFalse("Cold group name must be evicted on NORMAL trim", coldGroupId in session.knownGroupNames.value)
                assertTrue("Active group name must survive NORMAL trim", activeGroupId in session.knownGroupNames.value)

                // Re-add cold resident and verify AGGRESSIVE trim also evicts cold entries while keeping live self and nearby.
                session.seedDisplayNameForTest(
                    AvatarName(coldResidentId, "cold.stranger", "Cold Stranger", "Cold", "Stranger", false, 0L, nowMs + 600_000L),
                )
                session.flushPendingObjectMetadata()
                assertTrue(coldResidentId in session.avatarNames.value)

                session.trimNavigationCaches(MemoryTrimTier.AGGRESSIVE)

                assertFalse("Cold resident display name must be evicted on AGGRESSIVE trim", coldResidentId in session.avatarNames.value)
                assertFalse("Cold resident legacy name must be evicted on AGGRESSIVE trim", coldResidentId in session.knownNames.value)
                assertTrue("Live self display name must survive AGGRESSIVE trim", selfId in session.avatarNames.value)
                assertTrue("Live nearby display name must survive AGGRESSIVE trim", nearbyId in session.avatarNames.value)
                assertTrue("Live self legacy name must survive AGGRESSIVE trim", selfId in session.knownNames.value)
                assertTrue("Live nearby legacy name must survive AGGRESSIVE trim", nearbyId in session.knownNames.value)
                assertTrue("Active group name must survive AGGRESSIVE trim", activeGroupId in session.knownGroupNames.value)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `radar age, collision cooldown, and object media maps enforce LRU caps and shrink on applyDeviceTier downgrade`() = runBlocking {
        val standard = DeviceTierDefaults.forTier(DeviceTier.STANDARD)
        val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)

        MinimalSessionSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = FakeSessionHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                deviceTier = DeviceTier.STANDARD,
            )
            try {
                session.connect(login(sim))

                assertEquals(standard.avatarAgeDaysCacheCap, session.currentAvatarAgeDaysCacheCap)
                assertEquals(standard.avatarAgeRequestedIdsCap, session.currentAvatarAgeRequestedIdsCap)
                assertEquals(standard.meanCollisionCooldownsCap, session.currentMeanCollisionCooldownsCap)
                assertEquals(standard.lastFetchedMediaVersionCap, session.currentLastFetchedMediaVersionCap)
                assertEquals(standard.mediaFetchCooldownUntilCap, session.currentMediaFetchCooldownUntilCap)

                for (i in 1..(constrained.avatarAgeDaysCacheCap + 40)) {
                    session.avatarAgeDaysCache[UUID(0x9100L, i.toLong())] = i
                }
                synchronized(session.avatarAgeRequestLock) {
                    for (i in 1..(constrained.avatarAgeRequestedIdsCap + 40)) {
                        val id = UUID(0x9200L, i.toLong())
                        val _ = session.avatarAgeRequestedIds.add(id)
                        session.avatarAgePendingQueue.addLast(id)
                    }
                }
                for (i in 1..(constrained.meanCollisionCooldownsCap + 40)) {
                    session.meanCollisionCooldowns[UUID(0x9300L, i.toLong()) to 1] = 10_000L + i
                }
                for (i in 1..(constrained.lastFetchedMediaVersionCap + 40)) {
                    session.lastFetchedMediaVersion[UUID(0x9400L, i.toLong())] = MediaVersion(i.toLong(), sim.agent)
                }
                for (i in 1..(constrained.mediaFetchCooldownUntilCap + 40)) {
                    session.mediaFetchCooldownUntil[UUID(0x9500L, i.toLong())] = 50_000L + i
                }

                // Downgrade live session to CONSTRAINED -> all 5 collections and pending queue shrink immediately.
                session.applyDeviceTier(DeviceTier.CONSTRAINED)

                assertEquals(constrained.avatarAgeDaysCacheCap, session.currentAvatarAgeDaysCacheCap)
                assertEquals(constrained.avatarAgeRequestedIdsCap, session.currentAvatarAgeRequestedIdsCap)
                assertEquals(constrained.meanCollisionCooldownsCap, session.currentMeanCollisionCooldownsCap)
                assertEquals(constrained.lastFetchedMediaVersionCap, session.currentLastFetchedMediaVersionCap)
                assertEquals(constrained.mediaFetchCooldownUntilCap, session.currentMediaFetchCooldownUntilCap)

                assertEquals(constrained.avatarAgeDaysCacheCap, session.avatarAgeDaysCache.size)
                assertEquals(constrained.avatarAgeRequestedIdsCap, session.avatarAgeRequestedIds.size)
                assertEquals(
                    constrained.avatarAgeRequestedIdsCap,
                    synchronized(session.avatarAgeRequestLock) { session.avatarAgePendingQueue.size },
                )
                assertEquals(constrained.meanCollisionCooldownsCap, session.meanCollisionCooldowns.size)
                assertEquals(constrained.lastFetchedMediaVersionCap, session.lastFetchedMediaVersion.size)
                assertEquals(constrained.mediaFetchCooldownUntilCap, session.mediaFetchCooldownUntil.size)

                // Inserting past CONSTRAINED cap evicts oldest (LRU) entry automatically.
                val extraAgeId = UUID(0x9100L, 999_999L)
                session.avatarAgeDaysCache[extraAgeId] = 42
                assertEquals(constrained.avatarAgeDaysCacheCap, session.avatarAgeDaysCache.size)
                assertTrue(session.avatarAgeDaysCache.containsKey(extraAgeId))

                val extraReqId = UUID(0x9200L, 999_999L)
                val _ = session.avatarAgeRequestedIds.add(extraReqId)
                assertEquals(constrained.avatarAgeRequestedIdsCap, session.avatarAgeRequestedIds.size)
                assertTrue(extraReqId in session.avatarAgeRequestedIds)

                val extraCollId = UUID(0x9300L, 999_999L)
                session.meanCollisionCooldowns[extraCollId to 1] = 99_999L
                assertEquals(constrained.meanCollisionCooldownsCap, session.meanCollisionCooldowns.size)
                assertTrue(session.meanCollisionCooldowns.containsKey(extraCollId to 1))

                val extraMediaId = UUID(0x9400L, 999_999L)
                session.lastFetchedMediaVersion[extraMediaId] = MediaVersion(999L, sim.agent)
                assertEquals(constrained.lastFetchedMediaVersionCap, session.lastFetchedMediaVersion.size)
                assertTrue(session.lastFetchedMediaVersion.containsKey(extraMediaId))

                val extraCooldownId = UUID(0x9500L, 999_999L)
                session.mediaFetchCooldownUntil[extraCooldownId] = 99_999L
                assertEquals(constrained.mediaFetchCooldownUntilCap, session.mediaFetchCooldownUntil.size)
                assertTrue(session.mediaFetchCooldownUntil.containsKey(extraCooldownId))
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `drainRadarAvatarAgeLookupQueue skips departed avatars and allows re-request on return`() = runBlocking {
        MinimalSessionSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = FakeSessionHttp(),
                scope = scope,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            try {
                session.connect(login(sim))
                val departedId = UUID(0x9600L, 1L)
                val activeId = UUID(0x9600L, 2L)

                // Only activeId is in _nearby; departedId is absent.
                session._nearby.value = listOf(NearbyAvatar(activeId, "Active", 128, 128, 30, 5.0))
                session.enqueueRadarAvatarAgeLookups(listOf(departedId, activeId))

                // Wait for activeId to be requested via UDP.
                sim.avatarPropertiesSignal.awaitCondition(
                    timeoutMs = 5_000L,
                    what = "Active avatar AvatarPropertiesRequest",
                ) {
                    activeId in sim.avatarPropertiesRequests
                }
                assertTrue("Active avatar must be requested", activeId in sim.avatarPropertiesRequests)
                assertFalse("Departed avatar must NOT be requested via UDP", departedId in sim.avatarPropertiesRequests)
                assertFalse(
                    "Departed avatar must be removed from avatarAgeRequestedIds so it can be re-requested",
                    departedId in session.avatarAgeRequestedIds,
                )

                // When departedId returns to _nearby, it is re-requested.
                session._nearby.value = listOf(
                    NearbyAvatar(activeId, "Active", 128, 128, 30, 5.0),
                    NearbyAvatar(departedId, "Returned", 130, 128, 30, 7.0),
                )
                session.enqueueRadarAvatarAgeLookups(listOf(departedId))
                sim.avatarPropertiesSignal.awaitCondition(
                    timeoutMs = 5_000L,
                    what = "Returned avatar AvatarPropertiesRequest",
                ) {
                    departedId in sim.avatarPropertiesRequests
                }
                assertTrue("Returned avatar must be re-requested", departedId in sim.avatarPropertiesRequests)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }

    @Test
    fun `enterSimulator cancels departed radar lookups on teleport while preserving seamless crossing lookups`() = runBlocking {
        val fakeClock = AtomicLong(100_000L)
        MinimalSessionSim().use { simA ->
            MinimalSessionSim().use { simB ->
                val scope = liveIoTestScope()
                val session = createTestViewerSession(
                    http = FakeSessionHttp(),
                    scope = scope,
                    clock = fakeClock::get,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                    deviceTier = DeviceTier.CONSTRAINED,
                )
                try {
                    session.connect(login(simA))

                    val departedId = UUID(0x9700L, 1L)
                    val crossingSurvivorId = UUID(0x9700L, 2L)
                    val expiredPerp = UUID(0x9700L, 3L)
                    val activePerp = UUID(0x9700L, 4L)

                    session._nearby.value = listOf(NearbyAvatar(departedId, "Departed", 128, 128, 30, 5.0))
                    synchronized(session.avatarAgeRequestLock) {
                        val _ = session.avatarAgeRequestedIds.add(departedId)
                        session.avatarAgePendingQueue.addLast(departedId)
                    }
                    session.meanCollisionCooldowns[expiredPerp to 1] =
                        fakeClock.get() - session.meanCollisionCooldownMs - 1_000L
                    session.meanCollisionCooldowns[activePerp to 1] = fakeClock.get() - 100L

                    // Teleport (clearFlight = true, no promotedWorldEntry): cancels and clears radar lookups, prunes expired cooldowns.
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = simB.socket.localPort,
                        seedCapability = "https://caps.test/seed",
                        clearFlight = true,
                        isRegionCrossing = false,
                        startCapabilities = false,
                    )
                    assertEquals(0, session.avatarAgeRequestedIds.size)
                    assertEquals(0, synchronized(session.avatarAgeRequestLock) { session.avatarAgePendingQueue.size })
                    assertFalse("Expired collision cooldown must be pruned on enterSimulator", session.meanCollisionCooldowns.containsKey(expiredPerp to 1))
                    assertTrue("Active collision cooldown must survive enterSimulator", session.meanCollisionCooldowns.containsKey(activePerp to 1))

                    // Seamless crossing with promotedWorldEntry: preserves lookups for avatars in the promoted region, drops departed ones.
                    val neighborHandle = (1002L * 256 shl 32) or (1001L * 256)
                    val promotedEntry = session.worldRegions.getOrCreate(
                        handle = neighborHandle,
                        regionSizeX = 256f,
                        regionSizeY = 256f,
                        simIp = "127.0.0.1",
                        simPort = simA.socket.localPort,
                    )
                    promotedEntry.coarseLocations = Incoming.CoarseLocations(
                        locations = listOf(intArrayOf(128, 128, 8)),
                        youIndex = -1,
                        ids = listOf(crossingSurvivorId),
                    )
                    synchronized(session.avatarAgeRequestLock) {
                        val _ = session.avatarAgeRequestedIds.add(departedId)
                        session.avatarAgePendingQueue.addLast(departedId)
                    }
                    session.enterSimulator(
                        ip = "127.0.0.1",
                        port = simA.socket.localPort,
                        seedCapability = "https://caps.test/seed",
                        clearFlight = false,
                        isRegionCrossing = true,
                        startCapabilities = false,
                    )
                    assertFalse("Departed avatar must be pruned on crossing", departedId in session.avatarAgeRequestedIds)
                    assertTrue(
                        "Avatar in promoted neighbor region must remain tracked on crossing",
                        crossingSurvivorId in session.avatarAgeRequestedIds ||
                            crossingSurvivorId in simA.avatarPropertiesRequests,
                    )
                } finally {
                    session.logout()
                    scope.cancel()
                }
            }
        }
    }

    @Test
    fun `trimNavigationCaches trims radar age, collision cooldown, and object media caches across MODERATE, NORMAL, and AGGRESSIVE`() = runBlocking {
        val fakeClock = AtomicLong(100_000L)
        val monoClock = AtomicLong(50_000L)
        MinimalSessionSim().use { sim ->
            val scope = liveIoTestScope()
            val session = createTestViewerSession(
                http = FakeSessionHttp(),
                scope = scope,
                clock = fakeClock::get,
                monotonicClock = monoClock::get,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            try {
                session.connect(login(sim))
                val constrained = DeviceTierDefaults.forTier(DeviceTier.CONSTRAINED)

                val nearbyId = UUID(0x9800L, 1L)
                val coldResidentId = UUID(0x9800L, 2L)
                val liveObjectId = UUID(0x9800L, 3L)
                val coldObjectId = UUID(0x9800L, 4L)

                session._nearby.value = listOf(NearbyAvatar(nearbyId, "Nearby", 128, 128, 30, 5.0))
                session.scene.putForTest(SimObject(localId = 501, fullId = liveObjectId))

                // Populate beyond half-capacity for MODERATE trim verification.
                session.avatarAgeDaysCache[nearbyId] = 100
                for (i in 1..(constrained.avatarAgeDaysCacheCap / 2 + 20)) {
                    session.avatarAgeDaysCache[UUID(0x9810L, i.toLong())] = i
                }
                session.avatarAgeDaysCache[coldResidentId] = 50

                synchronized(session.avatarAgeRequestLock) {
                    val _ = session.avatarAgeRequestedIds.add(nearbyId)
                    session.avatarAgePendingQueue.addLast(nearbyId)
                    val _ = session.avatarAgeRequestedIds.add(coldResidentId)
                    session.avatarAgePendingQueue.addLast(coldResidentId)
                    for (i in 1..(constrained.avatarAgeRequestedIdsCap / 2 + 20)) {
                        val _ = session.avatarAgeRequestedIds.add(UUID(0x9820L, i.toLong()))
                    }
                }

                session.meanCollisionCooldowns[nearbyId to 1] = fakeClock.get() - 100L
                session.meanCollisionCooldowns[coldResidentId to 1] = fakeClock.get() - 100L
                session.meanCollisionCooldowns[UUID(0x9830L, 999L) to 1] =
                    fakeClock.get() - session.meanCollisionCooldownMs - 1_000L // expired
                for (i in 1..(constrained.meanCollisionCooldownsCap / 2 + 20)) {
                    session.meanCollisionCooldowns[UUID(0x9830L, i.toLong()) to 1] = fakeClock.get() - 100L
                }

                session.lastFetchedMediaVersion[liveObjectId] = MediaVersion(2L, sim.agent)
                session.lastFetchedMediaVersion[coldObjectId] = MediaVersion(1L, sim.agent)
                for (i in 1..(constrained.lastFetchedMediaVersionCap / 2 + 20)) {
                    session.lastFetchedMediaVersion[UUID(0x9840L, i.toLong())] = MediaVersion(1L, sim.agent)
                }

                session.mediaFetchCooldownUntil[liveObjectId] = monoClock.get() + 30_000L
                session.mediaFetchCooldownUntil[coldObjectId] = monoClock.get() + 30_000L
                session.mediaFetchCooldownUntil[UUID(0x9850L, 999L)] = monoClock.get() - 1L // expired
                for (i in 1..(constrained.mediaFetchCooldownUntilCap / 2 + 20)) {
                    session.mediaFetchCooldownUntil[UUID(0x9850L, i.toLong())] = monoClock.get() + 30_000L
                }

                // 1. MODERATE trim shrinks to half-cap and drops non-protected queue entries + expired cooldowns.
                session.trimNavigationCaches(MemoryTrimTier.MODERATE)

                assertTrue("Nearby resident age must survive MODERATE", session.avatarAgeDaysCache.containsKey(nearbyId))
                assertTrue(session.avatarAgeDaysCache.size <= constrained.avatarAgeDaysCacheCap / 2)
                assertEquals(
                    listOf(nearbyId),
                    synchronized(session.avatarAgeRequestLock) { session.avatarAgePendingQueue.toList() },
                )
                assertTrue("Nearby requested ID must survive MODERATE", nearbyId in session.avatarAgeRequestedIds)
                assertTrue(session.avatarAgeRequestedIds.size <= constrained.avatarAgeRequestedIdsCap / 2)
                assertFalse(
                    "Expired collision cooldown must be pruned on MODERATE",
                    session.meanCollisionCooldowns.containsKey(UUID(0x9830L, 999L) to 1),
                )
                assertTrue("Nearby collision cooldown must survive MODERATE", session.meanCollisionCooldowns.containsKey(nearbyId to 1))
                assertTrue(session.meanCollisionCooldowns.size <= constrained.meanCollisionCooldownsCap / 2)
                assertTrue("Live object media version must survive MODERATE", session.lastFetchedMediaVersion.containsKey(liveObjectId))
                assertTrue(session.lastFetchedMediaVersion.size <= constrained.lastFetchedMediaVersionCap / 2)
                assertFalse(
                    "Expired media cooldown must be pruned on MODERATE",
                    session.mediaFetchCooldownUntil.containsKey(UUID(0x9850L, 999L)),
                )
                assertTrue("Live object media cooldown must survive MODERATE", session.mediaFetchCooldownUntil.containsKey(liveObjectId))
                assertTrue(session.mediaFetchCooldownUntil.size <= constrained.mediaFetchCooldownUntilCap / 2)

                // 2. NORMAL trim evicts all non-protected entries while keeping protected residents and live scene objects.
                session.avatarAgeDaysCache[coldResidentId] = 50
                synchronized(session.avatarAgeRequestLock) {
                    val _ = session.avatarAgeRequestedIds.add(coldResidentId)
                    session.avatarAgePendingQueue.addLast(coldResidentId)
                }
                session.meanCollisionCooldowns[coldResidentId to 1] = fakeClock.get() - 100L
                session.lastFetchedMediaVersion[coldObjectId] = MediaVersion(1L, sim.agent)
                session.mediaFetchCooldownUntil[coldObjectId] = monoClock.get() + 30_000L

                session.trimNavigationCaches(MemoryTrimTier.NORMAL)

                assertTrue("Nearby age must survive NORMAL", session.avatarAgeDaysCache.containsKey(nearbyId))
                assertFalse("Cold age must be evicted on NORMAL", session.avatarAgeDaysCache.containsKey(coldResidentId))
                assertEquals(
                    listOf(nearbyId),
                    synchronized(session.avatarAgeRequestLock) { session.avatarAgePendingQueue.toList() },
                )
                assertTrue("Nearby requested ID must survive NORMAL", nearbyId in session.avatarAgeRequestedIds)
                assertFalse("Cold requested ID must be evicted on NORMAL", coldResidentId in session.avatarAgeRequestedIds)
                assertTrue("Nearby collision cooldown must survive NORMAL", session.meanCollisionCooldowns.containsKey(nearbyId to 1))
                assertFalse("Cold collision cooldown must be evicted on NORMAL", session.meanCollisionCooldowns.containsKey(coldResidentId to 1))
                assertTrue("Live object media version must survive NORMAL", session.lastFetchedMediaVersion.containsKey(liveObjectId))
                assertFalse("Cold object media version must be evicted on NORMAL", session.lastFetchedMediaVersion.containsKey(coldObjectId))
                assertTrue("Live object media cooldown must survive NORMAL", session.mediaFetchCooldownUntil.containsKey(liveObjectId))
                assertFalse("Cold object media cooldown must be evicted on NORMAL", session.mediaFetchCooldownUntil.containsKey(coldObjectId))

                // 3. AGGRESSIVE trim clears all six structures.
                session.trimNavigationCaches(MemoryTrimTier.AGGRESSIVE)

                assertEquals(0, session.avatarAgeDaysCache.size)
                assertEquals(0, session.avatarAgeRequestedIds.size)
                assertEquals(0, synchronized(session.avatarAgeRequestLock) { session.avatarAgePendingQueue.size })
                assertEquals(0, session.meanCollisionCooldowns.size)
                assertEquals(0, session.lastFetchedMediaVersion.size)
                assertEquals(0, session.mediaFetchCooldownUntil.size)
            } finally {
                session.logout()
                scope.cancel()
            }
        }
    }
}
