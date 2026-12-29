package app.linkpoint.core

import app.linkpoint.core.group.GroupAdminController
import app.linkpoint.core.group.GroupMemberInactivity
import app.linkpoint.core.group.GroupMemberInactivityFilter
import app.linkpoint.core.group.GroupMemberOnlineStatus
import app.linkpoint.core.group.GroupMemberSortMode
import app.linkpoint.core.model.GroupMember
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.Messages
import app.linkpoint.core.net.Msg
import app.linkpoint.core.net.Outgoing
import app.linkpoint.core.net.WireReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

class GroupMemberInactivityAndBatchTest {
    private val agentId = UUID.fromString("11111111-2222-3333-4444-555555555555")
    private val sessionId = UUID.fromString("66666666-7777-8888-9999-aaaaaaaaaaaa")
    private val groupId = UUID.fromString("aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee")
    private val ownerRoleId = UUID.fromString("99999999-8888-7777-6666-555555555555")

    private val noopHttp = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(200, ByteArray(0))
    }

    @Test
    fun parsesOnlineDatesAndUnknownStatusesAccurately() {
        val today = LocalDate.of(2026, 3, 20)
        assertEquals(GroupMemberOnlineStatus.Online, GroupMemberInactivity.parseOnlineStatus("Online", today))
        assertEquals(GroupMemberOnlineStatus.Online, GroupMemberInactivity.parseOnlineStatus(" online ", today))
        assertEquals(
            GroupMemberOnlineStatus.LastOnline(LocalDate.of(2026, 3, 15), 5L),
            GroupMemberInactivity.parseOnlineStatus("03/15/2026", today),
        )
        assertEquals(
            GroupMemberOnlineStatus.LastOnline(LocalDate.of(2026, 3, 15), 5L),
            GroupMemberInactivity.parseOnlineStatus("2026-03-15", today),
        )
        assertEquals(GroupMemberOnlineStatus.Unknown, GroupMemberInactivity.parseOnlineStatus("unknown", today))
        assertEquals(GroupMemberOnlineStatus.Unknown, GroupMemberInactivity.parseOnlineStatus("", today))
        assertEquals(GroupMemberOnlineStatus.Unknown, GroupMemberInactivity.parseOnlineStatus("n/a", today))
    }

    @Test
    fun filtersByInactivityThresholdsAndSortsByLastLogin() {
        val today = LocalDate.of(2026, 12, 28)
        val onlineMember = GroupMember(
            agentId = UUID.fromString("00000001-0000-0000-0000-000000000001"),
            contribution = 0,
            onlineStatus = "Online",
            agentPowers = 0L,
            title = "Owner",
            isOwner = true,
        )
        val recentMember = GroupMember(
            agentId = UUID.fromString("00000002-0000-0000-0000-000000000002"),
            contribution = 0,
            onlineStatus = "12/20/2026", // 8 days ago
            agentPowers = 0L,
            title = "Member",
            isOwner = false,
        )
        val stale45dMember = GroupMember(
            agentId = UUID.fromString("00000003-0000-0000-0000-000000000003"),
            contribution = 0,
            onlineStatus = "11/10/2026", // 48 days ago
            agentPowers = 0L,
            title = "Member",
            isOwner = false,
        )
        val stale120dMember = GroupMember(
            agentId = UUID.fromString("00000004-0000-0000-0000-000000000004"),
            contribution = 0,
            onlineStatus = "08/25/2026", // 125 days ago
            agentPowers = 0L,
            title = "Member",
            isOwner = false,
        )
        val unknownMember = GroupMember(
            agentId = UUID.fromString("00000005-0000-0000-0000-000000000005"),
            contribution = 0,
            onlineStatus = "unknown",
            agentPowers = 0L,
            title = "Member",
            isOwner = false,
        )
        val all = listOf(onlineMember, recentMember, stale45dMember, stale120dMember, unknownMember)
        val names = mapOf(
            onlineMember.agentId to "Elena",
            recentMember.agentId to "Charlie",
            stale45dMember.agentId to "Alex",
            stale120dMember.agentId to "Marcus",
            unknownMember.agentId to "Sora",
        )

        val over30 = GroupMemberInactivity.filterAndSort(
            members = all,
            knownNames = names,
            query = "",
            selectedRoleFilter = null,
            inactivityFilter = GroupMemberInactivityFilter.OVER_30_DAYS,
            today = today,
        )
        assertEquals(listOf(stale45dMember.agentId, stale120dMember.agentId), over30.map { it.agentId })

        val over90 = GroupMemberInactivity.filterAndSort(
            members = all,
            knownNames = names,
            query = "",
            selectedRoleFilter = null,
            inactivityFilter = GroupMemberInactivityFilter.OVER_90_DAYS,
            today = today,
        )
        assertEquals(listOf(stale120dMember.agentId), over90.map { it.agentId })

        val unknownOnly = GroupMemberInactivity.filterAndSort(
            members = all,
            knownNames = names,
            query = "",
            selectedRoleFilter = null,
            inactivityFilter = GroupMemberInactivityFilter.UNKNOWN,
            today = today,
        )
        assertEquals(listOf(unknownMember.agentId), unknownOnly.map { it.agentId })

        val oldestFirst = GroupMemberInactivity.filterAndSort(
            members = all,
            knownNames = names,
            query = "",
            selectedRoleFilter = null,
            sortMode = GroupMemberSortMode.LAST_LOGIN_OLDEST,
            today = today,
        )
        assertEquals(
            listOf(
                stale120dMember.agentId,
                stale45dMember.agentId,
                recentMember.agentId,
                unknownMember.agentId,
                onlineMember.agentId,
            ),
            oldestFirst.map { it.agentId },
        )
    }

    @Test
    fun updateMembersRolesChunksAt255AndProtectsOwnerRoleRemoval() {
        val sentPackets = mutableListOf<Outgoing>()
        val controller = GroupAdminController(
            http = noopHttp,
            endpointPolicy = EndpointPolicy.ALLOW_LOCAL,
            banListCapUrl = { null },
            requireConnected = {},
            agentId = { agentId },
            sessionId = { sessionId },
            sendPacket = { sentPackets += it },
            requestNames = {},
            requestGroupProfile = {},
            requestGroupRoles = {},
            requestAgentDataUpdate = {},
            onMembersBanned = { _, _ -> },
            onSystemMessage = {},
            onErrorNotice = {},
        )

        val roleA = UUID.randomUUID()
        val ownerMember = UUID.randomUUID()
        val regularMembers = List(300) { UUID.randomUUID() }

        // 300 regular members + 1 owner; adding roleA -> 301 entries -> 2 packets (255 + 46).
        val addResult = controller.updateMembersRoles(
            groupId = groupId,
            memberIds = regularMembers + ownerMember,
            addRoleIds = setOf(roleA),
            removeRoleIds = emptySet(),
            ownerRoleId = ownerRoleId,
            protectedOwnerIds = setOf(ownerMember),
        )
        assertEquals(301, addResult.appliedMemberCount)
        assertEquals(2, addResult.packetCount)
        assertTrue(addResult.applied)
        val roleChangePackets = sentPackets.filter { it.id == Msg.GroupRoleChanges }
        assertEquals(2, roleChangePackets.size)
        val counts = roleChangePackets.map { pkt ->
            val r = WireReader(pkt.body)
            val _ = r.uuid() // agentId
            val _ = r.uuid() // sessionId
            val _ = r.uuid() // groupId
            r.u8()
        }
        assertEquals(listOf(255, 46), counts)

        // Attempting to remove ownerRoleId from an owner is blocked and reported in skippedOwnerRoleProtectionCount.
        sentPackets.clear()
        val removeOwnerResult = controller.updateMembersRoles(
            groupId = groupId,
            memberIds = listOf(ownerMember),
            addRoleIds = emptySet(),
            removeRoleIds = setOf(ownerRoleId),
            ownerRoleId = ownerRoleId,
            protectedOwnerIds = setOf(ownerMember),
        )
        assertEquals(0, removeOwnerResult.appliedMemberCount)
        assertEquals(1, removeOwnerResult.skippedOwnerRoleProtectionCount)
        assertTrue(sentPackets.isEmpty())
    }

    @Test
    fun ejectGroupMemberRequestEncodesBatchUpTo255Entries() {
        val targets = List(255) { UUID.randomUUID() }
        val outgoing = Messages.ejectGroupMemberRequest(
            agentId = agentId,
            sessionId = sessionId,
            groupId = groupId,
            ejecteeIds = targets,
        )
        assertEquals(Msg.EjectGroupMemberRequest, outgoing.id)
        val r = WireReader(outgoing.body)
        assertEquals(agentId, r.uuid())
        assertEquals(sessionId, r.uuid())
        assertEquals(groupId, r.uuid())
        val count = r.u8()
        assertEquals(255, count)
        val decoded = List(count) { r.uuid() }
        assertEquals(targets, decoded)
    }
}
