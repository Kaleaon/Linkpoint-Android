package app.linkpoint.core

import app.linkpoint.core.ViewerSession.ChatSessionRequestResult
import app.linkpoint.core.ViewerSession.Companion.TOUCH_GRAB_UPDATE_MIN_INTERVAL_MS
import app.linkpoint.core.ViewerSession.RlvaTouchReach
import app.linkpoint.core.chat.ChatOutboundPipeline
import app.linkpoint.core.model.*
import app.linkpoint.core.net.*
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.tools.MapTiles
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.json.put
import java.util.UUID

internal fun ViewerSession.handleGroupMembersReply(m: Incoming.GroupMembersReply) {
    val expectedReq = activeMemberRequests[m.groupId]
    if (expectedReq != null && expectedReq != m.requestId) return
    val buf = memberBuffers.computeIfAbsent(m.requestId) {
        MemberRosterBuffer(groupId = m.groupId, requestId = m.requestId)
    }
    val maxMembersPerGroup = tierDefaults.groupRosterMaxMembersPerGroup.coerceAtLeast(1)
    val initialNameLookupCap = tierDefaults.groupRosterInitialNameLookupCap.coerceAtLeast(0)
    val isComplete = synchronized(buf) {
        for (member in m.members) {
            val existing = buf.entries[member.agentId]
            if (existing != null) {
                buf.totalContribution += (member.contribution - existing.contribution)
                buf.entries[member.agentId] = member
            } else {
                buf.receivedCount++
                buf.totalContribution += member.contribution
                if (buf.entries.size < maxMembersPerGroup) {
                    buf.entries[member.agentId] = member
                    if (buf.queuedNameRequestCount < initialNameLookupCap && buf.pendingNameRequests.add(member.agentId)) {
                        buf.queuedNameRequestCount++
                    }
                } else {
                    buf.truncated = true
                }
            }
        }
        val total = maxOf(buf.totalCount, m.totalMemberCount, buf.receivedCount)
        buf.totalCount = total
        m.members.isEmpty() || buf.receivedCount >= total
    }
    if (isComplete) {
        var nameBatch: List<UUID> = emptyList()
        synchronized(memberRosterPublishLock) {
            val currentExpected = activeMemberRequests[m.groupId]
            if (currentExpected != null && currentExpected != m.requestId) return
            val _ = dirtyMemberGroups.remove(m.groupId, m.requestId)
            val _ = memberBuffers.remove(m.requestId)
            val (snapshot, total, totalContribution, truncated, drainedNames) = synchronized(buf) {
                val membersSnapshot = ArrayList(buf.entries.values)
                val finalTotal = maxOf(buf.totalCount, buf.receivedCount, membersSnapshot.size)
                val names = if (buf.pendingNameRequests.isNotEmpty()) {
                    ArrayList(buf.pendingNameRequests).also { buf.pendingNameRequests.clear() }
                } else {
                    emptyList()
                }
                GroupRosterSnapshot(
                    members = membersSnapshot,
                    totalCount = finalTotal,
                    totalContribution = buf.totalContribution,
                    truncated = buf.truncated,
                    pendingNames = names,
                )
            }
            nameBatch = drainedNames
            groupMembersBacking[m.groupId] = GroupMembersState(
                groupId = m.groupId,
                totalCount = total,
                members = snapshot,
                loading = false,
                complete = true,
                truncated = truncated,
                totalContribution = totalContribution,
            )
            _groupMembers.value = groupMembersBacking.toMap()
        }
        if (nameBatch.isNotEmpty()) requestNames(nameBatch)
        cancelGroupMembersFlushIfIdle()
    } else {
        val currentExpected = activeMemberRequests[m.groupId]
        if (currentExpected == null || currentExpected == m.requestId) {
            dirtyMemberGroups[m.groupId] = m.requestId
            scheduleGroupMembersFlush()
        }
    }
}

internal fun ViewerSession.handleGroupRoleDataReply(m: Incoming.GroupRoleDataReply) {
    val expectedReq = activeRoleRequests[m.groupId]
    if (expectedReq != null && expectedReq != m.requestId) return
    val buf = roleBuffers.computeIfAbsent(m.requestId) {
        RoleRosterBuffer(groupId = m.groupId, requestId = m.requestId)
    }
    val isComplete = synchronized(buf) {
        for (role in m.roles) {
            buf.entries[role.roleId] = role
        }
        buf.totalCount = maxOf(buf.totalCount, m.totalRoleCount)
        m.roles.isEmpty() || buf.entries.size >= m.totalRoleCount
    }
    if (isComplete) {
        synchronized(roleRosterPublishLock) {
            val currentExpected = activeRoleRequests[m.groupId]
            if (currentExpected != null && currentExpected != m.requestId) return
            val _ = dirtyRoleGroups.remove(m.groupId, m.requestId)
            val _ = roleBuffers.remove(m.requestId)
            val snapshot = synchronized(buf) { ArrayList(buf.entries.values) }
            groupRolesBacking[m.groupId] = snapshot
            _groupRoles.value = groupRolesBacking.toMap()
        }
        cancelGroupRolesFlushIfIdle()
    } else {
        val currentExpected = activeRoleRequests[m.groupId]
        if (currentExpected == null || currentExpected == m.requestId) {
            dirtyRoleGroups[m.groupId] = m.requestId
            scheduleGroupRolesFlush()
        }
    }
}

private fun ViewerSession.scheduleGroupMembersFlush() {
    if (!memberRosterFlushScheduled.compareAndSet(false, true)) return
    synchronized(memberRosterFlushLock) {
        if (!memberRosterFlushScheduled.get()) return
        memberRosterFlushJob?.cancel()
        memberRosterFlushJob = scope.launch {
            delay(groupRosterFlushWindowMs)
            flushPendingGroupMembers(fromScheduledJob = true)
        }
    }
}

internal fun ViewerSession.cancelGroupMembersFlushIfIdle() {
    if (dirtyMemberGroups.isNotEmpty()) return
    synchronized(memberRosterFlushLock) {
        if (dirtyMemberGroups.isEmpty()) {
            memberRosterFlushScheduled.set(false)
            memberRosterFlushJob?.cancel()
            memberRosterFlushJob = null
        }
    }
}

private fun ViewerSession.flushPendingGroupMembers(fromScheduledJob: Boolean) {
    synchronized(memberRosterFlushLock) {
        if (fromScheduledJob && !memberRosterFlushScheduled.get()) return
        memberRosterFlushScheduled.set(false)
        if (!fromScheduledJob) {
            memberRosterFlushJob?.cancel()
        }
        memberRosterFlushJob = null
    }
    if (dirtyMemberGroups.isEmpty()) return
    val pending = dirtyMemberGroups.entries.map { it.key to it.value }
    val pendingNames = ArrayList<UUID>()
    for ((groupId, reqId) in pending) {
        synchronized(memberRosterPublishLock) {
            if (!dirtyMemberGroups.remove(groupId, reqId)) return@synchronized
            val expected = activeMemberRequests[groupId]
            if (expected != null && expected != reqId) return@synchronized
            val buf = memberBuffers[reqId] ?: return@synchronized
            val (snapshot, total, totalContribution, truncated) = synchronized(buf) {
                val membersSnapshot = ArrayList(buf.entries.values)
                val currentTotal = maxOf(buf.totalCount, buf.receivedCount, membersSnapshot.size)
                if (buf.pendingNameRequests.isNotEmpty()) {
                    val _ = pendingNames.addAll(buf.pendingNameRequests)
                    buf.pendingNameRequests.clear()
                }
                GroupRosterSnapshot(
                    members = membersSnapshot,
                    totalCount = currentTotal,
                    totalContribution = buf.totalContribution,
                    truncated = buf.truncated,
                    pendingNames = emptyList(),
                )
            }
            groupMembersBacking[groupId] = GroupMembersState(
                groupId = groupId,
                totalCount = total,
                members = snapshot,
                loading = true,
                complete = false,
                truncated = truncated,
                totalContribution = totalContribution,
            )
            _groupMembers.value = groupMembersBacking.toMap()
        }
    }
    if (pendingNames.isNotEmpty()) {
        requestNames(pendingNames)
    }
}

private fun ViewerSession.scheduleGroupRolesFlush() {
    if (!roleRosterFlushScheduled.compareAndSet(false, true)) return
    synchronized(roleRosterFlushLock) {
        if (!roleRosterFlushScheduled.get()) return
        roleRosterFlushJob?.cancel()
        roleRosterFlushJob = scope.launch {
            delay(groupRosterFlushWindowMs)
            flushPendingGroupRoles(fromScheduledJob = true)
        }
    }
}

internal fun ViewerSession.cancelGroupRolesFlushIfIdle() {
    if (dirtyRoleGroups.isNotEmpty()) return
    synchronized(roleRosterFlushLock) {
        if (dirtyRoleGroups.isEmpty()) {
            roleRosterFlushScheduled.set(false)
            roleRosterFlushJob?.cancel()
            roleRosterFlushJob = null
        }
    }
}

private fun ViewerSession.flushPendingGroupRoles(fromScheduledJob: Boolean) {
    synchronized(roleRosterFlushLock) {
        if (fromScheduledJob && !roleRosterFlushScheduled.get()) return
        roleRosterFlushScheduled.set(false)
        if (!fromScheduledJob) {
            roleRosterFlushJob?.cancel()
        }
        roleRosterFlushJob = null
    }
    if (dirtyRoleGroups.isEmpty()) return
    val pending = dirtyRoleGroups.entries.map { it.key to it.value }
    for ((groupId, reqId) in pending) {
        synchronized(roleRosterPublishLock) {
            if (!dirtyRoleGroups.remove(groupId, reqId)) return@synchronized
            val expected = activeRoleRequests[groupId]
            if (expected != null && expected != reqId) return@synchronized
            val buf = roleBuffers[reqId] ?: return@synchronized
            val snapshot = synchronized(buf) { ArrayList(buf.entries.values) }
            groupRolesBacking[groupId] = snapshot
            _groupRoles.value = groupRolesBacking.toMap()
        }
    }
}

/**
 * Immediately publish any coalesced group member, group role, and group role-member snapshots
 * and dispatch batched member name lookups. Invoked automatically on the coalescing window;
 * also callable from deterministic unit tests.
 */
internal fun ViewerSession.flushPendingGroupRostersImpl() {
    flushPendingGroupMembers(fromScheduledJob = false)
    flushPendingGroupRoles(fromScheduledJob = false)
    groupAdmin.flushPendingRoleMembers()
}

internal fun ViewerSession.resetGroupRosterCoalescingState() {
    synchronized(memberRosterFlushLock) {
        memberRosterFlushScheduled.set(false)
        memberRosterFlushJob?.cancel()
        memberRosterFlushJob = null
    }
    synchronized(roleRosterFlushLock) {
        roleRosterFlushScheduled.set(false)
        roleRosterFlushJob?.cancel()
        roleRosterFlushJob = null
    }
    synchronized(memberRosterPublishLock) {
        dirtyMemberGroups.clear()
        activeMemberRequests.clear()
        memberBuffers.clear()
        groupMembersBacking.clear()
        _groupMembers.value = emptyMap()
    }
    synchronized(roleRosterPublishLock) {
        dirtyRoleGroups.clear()
        activeRoleRequests.clear()
        roleBuffers.clear()
        groupRolesBacking.clear()
        _groupRoles.value = emptyMap()
    }
}
