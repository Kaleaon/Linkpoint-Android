package app.linkpoint.core

import app.linkpoint.core.group.GroupAdminController
import app.linkpoint.core.login.LoginResult
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.model.GroupRoleData
import app.linkpoint.core.model.GroupRoleMemberPair
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.UrlConnectionHttp
import app.linkpoint.core.net.WireReader
import app.linkpoint.core.net.WireWriter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Verifies timed-window coalescing with immediate completion flush for `GroupMembersReply`,
 * `GroupRoleDataReply`, and `GroupRoleMembersReply`, cached immutable `Set<UUID>` reuse,
 * batched member name lookups, clean cancellation on supersede/eject/leave/logout, emission-count
 * regression bounds, and 10,000-member / 667-packet JVM throughput and allocation bounds.
 */
class GroupRosterCoalescingTest {

    private val noopHttp = UrlConnectionHttp(EndpointPolicy.ALLOW_LOCAL)

    private fun fakeLogin(sim: FakeSim): LoginResult = LoginResult(
        agentId = sim.agent.toString(),
        sessionId = UUID.randomUUID().toString(),
        secureSessionId = UUID.randomUUID().toString(),
        circuitCode = 42,
        simIp = "127.0.0.1",
        simPort = sim.socket.localPort,
        seedCapability = "",
        firstName = "Test",
        lastName = "Resident",
        regionX = 256000,
        regionY = 256256,
        message = "",
        inventoryRootId = null,
        inventorySkeleton = emptyList(),
        buddies = emptyList(),
        activeGestures = emptyList(),
        mapServerUrl = null,
        mfaHash = null,
        raw = emptyMap(),
    )

    private fun member(index: Int, title: String = "Member", isOwner: Boolean = false): GroupMember = GroupMember(
        agentId = UUID(0x1000L, index.toLong()),
        contribution = 0,
        onlineStatus = "Online",
        agentPowers = 0L,
        title = title,
        isOwner = isOwner,
    )

    private fun role(index: Int, name: String = "Role #$index"): GroupRoleData = GroupRoleData(
        roleId = UUID(0x2000L, index.toLong()),
        name = name,
        title = name,
        description = "Description #$index",
        powers = 0L,
        memberCount = 1,
    )

    private fun newAdminController(
        scope: CoroutineScope,
        flushWindowMs: Long = 5_000L,
        sentPackets: MutableList<Outgoing> = mutableListOf(),
    ): GroupAdminController = GroupAdminController(
        http = noopHttp,
        endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
        banListCapUrl = { null },
        requireConnected = {},
        agentId = { UUID(0x9000L, 1L) },
        sessionId = { UUID(0x9000L, 2L) },
        sendPacket = { packet -> sentPackets.add(packet) },
        requestNames = {},
        requestGroupProfile = {},
        requestGroupRoles = {},
        requestAgentDataUpdate = {},
        onMembersBanned = { _, _ -> },
        onSystemMessage = {},
        onErrorNotice = {},
        scope = scope,
        roleMembersFlushWindowMs = flushWindowMs,
    )

    private fun extractRequestId(packet: Outgoing): UUID {
        val r = WireReader(packet.body)
        val _ = r.uuid()
        val _ = r.uuid()
        val _ = r.uuid()
        return r.uuid()
    }

    @Test
    fun intermediateMembersAndRolesCoalesceUntilFlushAndBatchNameRequests() = runBlocking<Unit> {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(
                    http = noopHttp,
                    scope = scope,
                    groupRosterFlushWindowMs = 5_000L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(fakeLogin(sim))
                assertEquals(ConnectionState.CONNECTED, session.state.value)

                val groupId = UUID.randomUUID()
                val baselineNameReqs = sim.received.count { it == Msg.UUIDNameRequest }

                session.requestGroupMembers(groupId)
                val memberReqPacket = sim.awaitState(what = "GroupMembersRequest") { f ->
                    f.packets.lastOrNull { it.first == Msg.GroupMembersRequest }
                }
                val memberReqId = extractRequestId(Outgoing(memberReqPacket.first, memberReqPacket.second, true))

                session.requestGroupRoles(groupId)
                val roleReqPacket = sim.awaitState(what = "GroupRoleDataRequest") { f ->
                    f.packets.lastOrNull { it.first == Msg.GroupRoleDataRequest }
                }
                val roleReqId = extractRequestId(Outgoing(roleReqPacket.first, roleReqPacket.second, true))

                // Feed 3 intermediate member packets (45 of 60 members).
                for (batch in 0 until 3) {
                    val slice = (1..15).map { member(batch * 15 + it) }
                    session.handleGroupMembersReply(
                        Incoming.GroupMembersReply(
                            groupId = groupId,
                            requestId = memberReqId,
                            totalMemberCount = 60,
                            members = slice,
                        ),
                    )
                }

                // Feed 2 intermediate role packets (2 of 3 roles).
                for (i in 1..2) {
                    session.handleGroupRoleDataReply(
                        Incoming.GroupRoleDataReply(
                            groupId = groupId,
                            requestId = roleReqId,
                            totalRoleCount = 3,
                            roles = listOf(role(i)),
                        ),
                    )
                }

                // Intermediate packets must not publish per-packet snapshots or per-packet UUIDNameRequests.
                val preFlushMembers = session.groupMembers.value[groupId]!!
                assertTrue("Intermediate member packets should stay coalesced before flush", preFlushMembers.members.isEmpty())
                assertTrue(preFlushMembers.loading)
                assertFalse(preFlushMembers.complete)
                assertNull("Intermediate role packets should stay coalesced before flush", session.groupRoles.value[groupId])
                assertEquals(
                    "UUIDNameRequest packets should be batched until flush",
                    baselineNameReqs,
                    sim.received.count { it == Msg.UUIDNameRequest },
                )

                // Deterministic flush publishes progressive state and dispatches 1 batched UUIDNameRequest (45 <= 50).
                session.flushPendingGroupRosters()

                val progressive = session.groupMembers.value[groupId]!!
                assertEquals(45, progressive.members.size)
                assertEquals(60, progressive.totalCount)
                assertTrue(progressive.loading)
                assertFalse(progressive.complete)
                assertEquals(2, session.groupRoles.value[groupId]?.size)

                val batchedNamePackets = sim.awaitState(what = "batched UUIDNameRequest for 45 members") { f ->
                    val count = f.received.count { it == Msg.UUIDNameRequest } - baselineNameReqs
                    if (count >= 1) count else null
                }
                assertEquals("45 members should batch into a single UUIDNameRequest", 1, batchedNamePackets)

                // Terminal packets flush immediately without waiting for the 5 s timer or manual flush.
                session.handleGroupMembersReply(
                    Incoming.GroupMembersReply(
                        groupId = groupId,
                        requestId = memberReqId,
                        totalMemberCount = 60,
                        members = (46..60).map { member(it) },
                    ),
                )
                session.handleGroupRoleDataReply(
                    Incoming.GroupRoleDataReply(
                        groupId = groupId,
                        requestId = roleReqId,
                        totalRoleCount = 3,
                        roles = listOf(role(3)),
                    ),
                )

                val completed = session.groupMembers.value[groupId]!!
                assertEquals(60, completed.members.size)
                assertEquals(60, completed.totalCount)
                assertFalse(completed.loading)
                assertTrue(completed.complete)
                assertEquals(3, session.groupRoles.value[groupId]?.size)

                session.logout()
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun timedWindowPublishesProgressiveRosterAndSinglePacketFlushesImmediately() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val session = ViewerSession(
                http = noopHttp,
                scope = scope,
                groupRosterFlushWindowMs = 60L,
                endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            )

            // 1. Single-packet small group flushes synchronously with zero timer delay.
            val smallGroup = UUID.randomUUID()
            val smallReqId = UUID.randomUUID()
            session.handleGroupMembersReply(
                Incoming.GroupMembersReply(
                    groupId = smallGroup,
                    requestId = smallReqId,
                    totalMemberCount = 2,
                    members = listOf(member(1, isOwner = true), member(2)),
                ),
            )
            val smallState = session.groupMembers.value[smallGroup]!!
            assertEquals(2, smallState.members.size)
            assertTrue(smallState.complete)
            assertFalse(smallState.loading)

            // 2. Multi-packet group emits progressive snapshot when the timed window fires, then completes immediately.
            val largeGroup = UUID.randomUUID()
            val largeReqId = UUID.randomUUID()
            session.handleGroupMembersReply(
                Incoming.GroupMembersReply(
                    groupId = largeGroup,
                    requestId = largeReqId,
                    totalMemberCount = 4,
                    members = listOf(member(10), member(11)),
                ),
            )
            assertNull("First intermediate packet should not synchronously publish", session.groupMembers.value[largeGroup])

            val timedSnapshot = session.groupMembers.awaitStateValue(what = "timed progressive roster flush") { map ->
                map[largeGroup]?.takeIf { it.members.size == 2 }
            }
            assertTrue(timedSnapshot.loading)
            assertFalse(timedSnapshot.complete)

            session.handleGroupMembersReply(
                Incoming.GroupMembersReply(
                    groupId = largeGroup,
                    requestId = largeReqId,
                    totalMemberCount = 4,
                    members = listOf(member(12), member(13)),
                ),
            )
            val finalState = session.groupMembers.value[largeGroup]!!
            assertEquals(4, finalState.members.size)
            assertTrue(finalState.complete)
            assertFalse(finalState.loading)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun groupRoleMembersCoalescesReusesImmutableSetsAndFlushesOnCompletion() = runBlocking<Unit> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            val sent = mutableListOf<Outgoing>()
            val controller = newAdminController(scope = scope, flushWindowMs = 5_000L, sentPackets = sent)
            val groupId = UUID.randomUUID()
            val role1 = UUID.randomUUID()
            val role2 = UUID.randomUUID()
            val memberA = UUID.randomUUID()
            val memberB = UUID.randomUUID()
            val memberC = UUID.randomUUID()

            controller.requestGroupRoleMembers(groupId)
            val reqId = extractRequestId(sent.last { it.id == Msg.GroupRoleMembersRequest })

            // Packet 1 (intermediate: 2 of 4 pairs).
            controller.onGroupRoleMembersReply(
                Incoming.GroupRoleMembersReply(
                    groupId = groupId,
                    requestId = reqId,
                    totalPairs = 4,
                    pairs = listOf(
                        GroupRoleMemberPair(roleId = role1, memberId = memberA),
                        GroupRoleMemberPair(roleId = role1, memberId = memberB),
                    ),
                ),
            )
            assertNull("Intermediate role-member packet should not publish immediately", controller.groupRoleMembers.value[groupId])

            // Intermediate flush #1.
            controller.flushPendingRoleMembers()
            val snap1 = controller.groupRoleMembers.value[groupId]!!
            val memberASet1 = snap1[memberA]!!
            assertEquals(setOf(role1), memberASet1)
            assertEquals(setOf(role1), snap1[memberB])

            // Packet 2 (intermediate: 3 of 4 pairs, only memberB changes).
            controller.onGroupRoleMembersReply(
                Incoming.GroupRoleMembersReply(
                    groupId = groupId,
                    requestId = reqId,
                    totalPairs = 4,
                    pairs = listOf(GroupRoleMemberPair(roleId = role2, memberId = memberB)),
                ),
            )
            controller.flushPendingRoleMembers()
            val snap2 = controller.groupRoleMembers.value[groupId]!!
            assertSame("Unchanged memberA role Set must be reused across flushes", memberASet1, snap2[memberA])
            val memberBSet2 = snap2[memberB]!!
            assertEquals(setOf(role1, role2), memberBSet2)

            // Packet 3 (terminal: 4 of 4 pairs) flushes immediately and reuses both cached Sets.
            controller.onGroupRoleMembersReply(
                Incoming.GroupRoleMembersReply(
                    groupId = groupId,
                    requestId = reqId,
                    totalPairs = 4,
                    pairs = listOf(GroupRoleMemberPair(roleId = role2, memberId = memberC)),
                ),
            )
            val snap3 = controller.groupRoleMembers.value[groupId]!!
            assertSame("Unchanged memberA role Set must be reused on terminal flush", memberASet1, snap3[memberA])
            assertSame("Unchanged memberB role Set must be reused on terminal flush", memberBSet2, snap3[memberB])
            assertEquals(setOf(role2), snap3[memberC])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun supersedeEjectUpdateRolesLeaveAndClearPreventStaleFlushes() = runBlocking<Unit> {
        FakeSim().use { sim ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            try {
                val session = ViewerSession(
                    http = noopHttp,
                    scope = scope,
                    groupRosterFlushWindowMs = 80L,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                session.connect(fakeLogin(sim))
                val groupId = UUID.randomUUID()

                // 1. Supersede requestGroupMembers cancels stale pending flush.
                session.requestGroupMembers(groupId)
                val req1Packet = sim.awaitState(what = "first GroupMembersRequest") { f ->
                    f.packets.lastOrNull { it.first == Msg.GroupMembersRequest }
                }
                val req1Id = extractRequestId(Outgoing(req1Packet.first, req1Packet.second, true))
                session.handleGroupMembersReply(
                    Incoming.GroupMembersReply(
                        groupId = groupId,
                        requestId = req1Id,
                        totalMemberCount = 5,
                        members = listOf(member(1)),
                    ),
                )
                // Immediately supersede with request #2 before the 80 ms flush fires.
                session.requestGroupMembers(groupId)
                val req2Packet = sim.awaitState(what = "second GroupMembersRequest") { f ->
                    f.packets.filter { it.first == Msg.GroupMembersRequest }.getOrNull(1)
                }
                val req2Id = extractRequestId(Outgoing(req2Packet.first, req2Packet.second, true))

                // Wait past the 80 ms window and confirm stale req1 member did not publish.
                delay(140L)
                assertTrue(
                    "Stale requestId flush must not publish after supersede",
                    session.groupMembers.value[groupId]?.members.orEmpty().isEmpty(),
                )

                // 2. Ejecting a member mid-load keeps buffered state consistent so scheduled flush cannot reintroduce it.
                val m1 = member(101)
                val m2 = member(102)
                session.handleGroupMembersReply(
                    Incoming.GroupMembersReply(
                        groupId = groupId,
                        requestId = req2Id,
                        totalMemberCount = 5,
                        members = listOf(m1, m2),
                    ),
                )
                session.flushPendingGroupRosters()
                assertEquals(listOf(m1.agentId, m2.agentId), session.groupMembers.value[groupId]!!.members.map { it.agentId })

                // Buffer another intermediate packet so a flush is pending, then eject m1.
                val m3 = member(103)
                session.handleGroupMembersReply(
                    Incoming.GroupMembersReply(
                        groupId = groupId,
                        requestId = req2Id,
                        totalMemberCount = 5,
                        members = listOf(m3),
                    ),
                )
                val ejectDeferred = async { session.ejectGroupMember(groupId, m1.agentId) }
                val _ = sim.awaitState(what = "EjectGroupMemberRequest") { f ->
                    f.packets.lastOrNull { it.first == Msg.EjectGroupMemberRequest }
                }
                sim.inject(
                    Outgoing(
                        Msg.EjectGroupMemberReply,
                        WireWriter().uuid(sim.agent).uuid(groupId).bool(true).toByteArray(),
                        true,
                    ),
                )
                assertTrue(ejectDeferred.await())
                session.flushPendingGroupRosters()
                val afterEjectAndFlush = session.groupMembers.value[groupId]!!.members.map { it.agentId }
                assertFalse("Flushed roster must not reintroduce ejected member", m1.agentId in afterEjectAndFlush)
                assertTrue(m2.agentId in afterEjectAndFlush)
                assertTrue(m3.agentId in afterEjectAndFlush)

                // 3. updateMemberRoles optimistic update is not overwritten by a stale scheduled flush.
                val sent = mutableListOf<Outgoing>()
                val controller = newAdminController(scope = scope, flushWindowMs = 80L, sentPackets = sent)
                val modRole = UUID.randomUUID()
                val targetMember = UUID.randomUUID()
                controller.requestGroupRoleMembers(groupId)
                val oldRoleReqId = extractRequestId(sent.last { it.id == Msg.GroupRoleMembersRequest })
                controller.onGroupRoleMembersReply(
                    Incoming.GroupRoleMembersReply(
                        groupId = groupId,
                        requestId = oldRoleReqId,
                        totalPairs = 5,
                        pairs = listOf(GroupRoleMemberPair(roleId = Messages.NULL_UUID, memberId = targetMember)),
                    ),
                )
                // Optimistically add modRole before the old 80 ms flush fires.
                assertTrue(
                    controller.updateMemberRoles(
                        groupId = groupId,
                        memberId = targetMember,
                        addRoleIds = setOf(modRole),
                        removeRoleIds = emptySet(),
                    ),
                )
                delay(140L)
                assertTrue(
                    "Optimistic role update must not be overwritten by stale scheduled flush",
                    modRole in controller.groupRoleMembers.value[groupId]?.get(targetMember).orEmpty(),
                )

                // 4. controller.clear() cancels pending flush without leaking stale data.
                val clearReqId = extractRequestId(sent.last { it.id == Msg.GroupRoleMembersRequest })
                controller.onGroupRoleMembersReply(
                    Incoming.GroupRoleMembersReply(
                        groupId = groupId,
                        requestId = clearReqId,
                        totalPairs = 5,
                        pairs = listOf(GroupRoleMemberPair(roleId = modRole, memberId = targetMember)),
                    ),
                )
                controller.clear()
                delay(140L)
                assertTrue("Stale flush must not publish after clear()", controller.groupRoleMembers.value.isEmpty())

                // 5. LeaveGroupReply cancels pending member & role flushes for that group.
                val leaveGroupId = UUID.randomUUID()
                session.handleGroupMembersReply(
                    Incoming.GroupMembersReply(
                        groupId = leaveGroupId,
                        requestId = UUID.randomUUID(),
                        totalMemberCount = 10,
                        members = listOf(member(199)),
                    ),
                )
                session.handleGroupRoleDataReply(
                    Incoming.GroupRoleDataReply(
                        groupId = leaveGroupId,
                        requestId = UUID.randomUUID(),
                        totalRoleCount = 3,
                        roles = listOf(role(1)),
                    ),
                )
                sim.inject(
                    Outgoing(
                        Msg.LeaveGroupReply,
                        WireWriter().uuid(sim.agent).uuid(leaveGroupId).bool(true).toByteArray(),
                        true,
                    ),
                )
                delay(140L)
                assertNull("Stale member flush must not publish after LeaveGroupReply", session.groupMembers.value[leaveGroupId])
                assertNull("Stale role flush must not publish after LeaveGroupReply", session.groupRoles.value[leaveGroupId])

                // 6. logout() cancels pending member & role flushes without leaking stale data.
                session.handleGroupMembersReply(
                    Incoming.GroupMembersReply(
                        groupId = groupId,
                        requestId = req2Id,
                        totalMemberCount = 10,
                        members = listOf(member(200)),
                    ),
                )
                session.logout()
                delay(140L)
                assertTrue("Stale member flush must not publish after logout()", session.groupMembers.value.isEmpty())
                assertTrue("Stale role flush must not publish after logout()", session.groupRoles.value.isEmpty())
            } finally {
                scope.cancel()
            }
        }
    }

    @Test
    fun benchmark10000Members667PacketsEliminatesQuadraticAllocationsAndThrottlesEmissions() = runBlocking<Unit> {
        val totalMembers = 10_000
        val packetSize = 15
        val groupId = UUID.randomUUID()
        val roleId = UUID.randomUUID()
        val reqMembersId = UUID.randomUUID()
        val reqRolesId = UUID.randomUUID()

        val allMembers = List(totalMembers) { i -> member(i + 1) }
        val memberPackets = allMembers.chunked(packetSize).map { chunk ->
            Incoming.GroupMembersReply(
                groupId = groupId,
                requestId = reqMembersId,
                totalMemberCount = totalMembers,
                members = chunk,
            )
        }
        val roleMemberPackets = allMembers.chunked(packetSize).map { chunk ->
            Incoming.GroupRoleMembersReply(
                groupId = groupId,
                requestId = reqRolesId,
                totalPairs = totalMembers,
                pairs = chunk.map { m -> GroupRoleMemberPair(roleId = roleId, memberId = m.agentId) },
            )
        }
        assertEquals(667, memberPackets.size)
        assertEquals(667, roleMemberPackets.size)

        val threadBean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean

        data class BenchSample(
            val elapsedMs: Double,
            val allocatedBytes: Long,
            val memberEmissions: Int,
            val roleMemberEmissions: Int,
        )

        fun runSinglePass(): BenchSample {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val memberUpdates = AtomicInteger(0)
            val roleMemberUpdates = AtomicInteger(0)
            try {
                val session = ViewerSession(
                    http = noopHttp,
                    scope = scope,
                    groupRosterFlushWindowMs = OBJECT_METADATA_FLUSH_WINDOW_MS,
                    endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
                )
                val controller = newAdminController(
                    scope = scope,
                    flushWindowMs = OBJECT_METADATA_FLUSH_WINDOW_MS,
                )

                val memberCollector = scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                    var first = true
                    session.groupMembers.collect {
                        if (first) {
                            first = false
                        } else {
                            memberUpdates.incrementAndGet()
                        }
                    }
                }
                val roleCollector = scope.launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                    var first = true
                    controller.groupRoleMembers.collect {
                        if (first) {
                            first = false
                        } else {
                            roleMemberUpdates.incrementAndGet()
                        }
                    }
                }

                val allocBefore = threadBean?.getCurrentThreadAllocatedBytes() ?: 0L
                val startNs = System.nanoTime()

                for (packet in memberPackets) {
                    session.handleGroupMembersReply(packet)
                }
                for (packet in roleMemberPackets) {
                    controller.onGroupRoleMembersReply(packet)
                }

                val elapsedMs = (System.nanoTime() - startNs) / 1_000_000.0
                val allocAfter = threadBean?.getCurrentThreadAllocatedBytes() ?: 0L

                memberCollector.cancel()
                roleCollector.cancel()

                val finalMembers = session.groupMembers.value[groupId]!!
                assertEquals(totalMembers, finalMembers.members.size)
                assertTrue(finalMembers.complete)
                assertEquals(totalMembers, controller.groupRoleMembers.value[groupId]?.size)

                return BenchSample(
                    elapsedMs = elapsedMs,
                    allocatedBytes = (allocAfter - allocBefore).coerceAtLeast(0L),
                    memberEmissions = memberUpdates.get(),
                    roleMemberEmissions = roleMemberUpdates.get(),
                )
            } finally {
                scope.cancel()
            }
        }

        // Warmup JIT
        repeat(3) { runSinglePass() }

        val samples = List(9) { runSinglePass() }
        val medianMs = samples.map { it.elapsedMs }.sorted()[samples.size / 2]
        val medianAllocMiB = samples.map { it.allocatedBytes }.sorted()[samples.size / 2] / (1024.0 * 1024.0)
        val maxMemberEmissions = samples.maxOf { it.memberEmissions }
        val maxRoleMemberEmissions = samples.maxOf { it.roleMemberEmissions }
        val maxCombinedEmissions = samples.maxOf { it.memberEmissions + it.roleMemberEmissions }

        println(
            (
                "GroupRoster 10,000-member (667+667 packets) benchmark: " +
                    "median=%.3f ms, medianAlloc=%.2f MiB, " +
                    "maxEmissions=(members=%d, roleMembers=%d, combined=%d)"
                ).format(
                medianMs,
                medianAllocMiB,
                maxMemberEmissions,
                maxRoleMemberEmissions,
                maxCombinedEmissions,
            ),
        )

        assertTrue(
            "Expected combined StateFlow emissions < 30 for 667+667 packets, was $maxCombinedEmissions " +
                "(members=$maxMemberEmissions, roleMembers=$maxRoleMemberEmissions)",
            maxCombinedEmissions < 30,
        )
        assertTrue(
            "Expected combined median time < 25.0 ms for 10,000 members, was %.3f ms".format(medianMs),
            medianMs < 25.0,
        )
        if (threadBean != null && threadBean.isThreadAllocatedMemorySupported) {
            assertTrue(
                "Expected combined allocations < 15.0 MiB for 10,000 members, was %.2f MiB".format(medianAllocMiB),
                medianAllocMiB < 15.0,
            )
        }
    }
}
