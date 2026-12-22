package app.linkpoint.core.tools

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.Friend
import app.linkpoint.core.model.LureReplyEvent
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import app.linkpoint.core.model.TeleportRallyMemberStatus
import app.linkpoint.core.net.Messages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

class TeleportRallyTrackerTest {

    private val selfId = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val aliceId = UUID.fromString("11111111-1111-1111-1111-111111111111")
    private val bobId = UUID.fromString("22222222-2222-2222-2222-222222222222")
    private val carolId = UUID.fromString("33333333-3333-3333-3333-333333333333")
    private val daveId = UUID.fromString("44444444-4444-4444-4444-444444444444")

    @Test
    fun `rally tracks queued, invited, accepted, declined, offline SLURL sent, and arrived transitions`() {
        val now = AtomicLong(10_000L)
        val tracker = TeleportRallyTracker(clock = { now.get() })

        val started = tracker.startRally(
            title = "Club Staff",
            hostRegionName = "Ahern",
            hostSlurl = "secondlife://Ahern/128/128/25",
            inviteMessage = "Join me",
            onlineTargets = listOf(aliceId to "Alice", bobId to "Bob"),
            offlineTargets = listOf(carolId to "Carol"),
            nearbyAvatarIds = emptySet(),
            selfId = selfId,
        )
        assertNotNull(started)
        assertEquals(2, started!!.onlineTotalCount)
        assertEquals(0, started.arrivedCount)
        assertEquals(TeleportRallyMemberStatus.QUEUED, started.members.first { it.agentId == aliceId }.status)
        assertEquals(TeleportRallyMemberStatus.QUEUED, started.members.first { it.agentId == carolId }.status)

        now.addAndGet(350L)
        tracker.markInvited(aliceId)
        tracker.markInvited(bobId)
        tracker.markOfflineSlurlSent(carolId)

        val afterSend = tracker.state.value!!
        assertEquals(TeleportRallyMemberStatus.INVITED, afterSend.members.first { it.agentId == aliceId }.status)
        assertEquals(TeleportRallyMemberStatus.INVITED, afterSend.members.first { it.agentId == bobId }.status)
        assertEquals(TeleportRallyMemberStatus.OFFLINE_SLURL_SENT, afterSend.members.first { it.agentId == carolId }.status)
        assertEquals(1, afterSend.offlineSlurlSentCount)

        // Alice accepts, Bob declines
        now.addAndGet(1_000L)
        tracker.onLureReply(
            LureReplyEvent(
                fromAgentId = aliceId,
                fromName = "Alice",
                accepted = true,
                message = null,
                sessionId = UUID.randomUUID(),
                timestampMs = now.get(),
            ),
        )
        tracker.onLureReply(
            LureReplyEvent(
                fromAgentId = bobId,
                fromName = "Bob",
                accepted = false,
                message = "Busy building",
                sessionId = UUID.randomUUID(),
                timestampMs = now.get(),
            ),
        )
        val afterReplies = tracker.state.value!!
        assertEquals(TeleportRallyMemberStatus.ACCEPTED, afterReplies.members.first { it.agentId == aliceId }.status)
        assertEquals(TeleportRallyMemberStatus.DECLINED, afterReplies.members.first { it.agentId == bobId }.status)
        assertEquals("Busy building", afterReplies.members.first { it.agentId == bobId }.replyMessage)
        assertEquals(listOf(bobId), afterReplies.pendingOrDeclinedOnlineIds)

        // Alice enters via radar presence event -> Arrived
        now.addAndGet(2_000L)
        tracker.onRadarPresenceEvent(
            RadarPresenceEvent(
                avatarId = aliceId,
                displayName = "Alice",
                zone = RadarPresenceZone.REGION,
                transition = RadarPresenceTransition.ENTER,
                distanceMeters = 15.0,
                timestampMs = now.get(),
            ),
        )
        val afterAliceArrived = tracker.state.value!!
        assertEquals(TeleportRallyMemberStatus.ARRIVED, afterAliceArrived.members.first { it.agentId == aliceId }.status)
        assertEquals(1, afterAliceArrived.arrivedCount)
        assertEquals(50, afterAliceArrived.progressPercent)

        // Arrived is sticky even if a late reply arrives
        tracker.onLureReply(
            LureReplyEvent(
                fromAgentId = aliceId,
                fromName = "Alice",
                accepted = false,
                message = "late",
                sessionId = UUID.randomUUID(),
                timestampMs = now.get(),
            ),
        )
        assertEquals(TeleportRallyMemberStatus.ARRIVED, tracker.state.value!!.members.first { it.agentId == aliceId }.status)

        // When Bob also arrives, all online invitees have arrived -> rally auto-clears
        now.addAndGet(2_000L)
        tracker.onNearbyAvatars(setOf(aliceId, bobId))
        assertNull("Rally should auto-clear once all online invitees arrive", tracker.state.value)
    }

    @Test
    fun `already nearby invitees start as arrived and region change or disconnect clears rally`() {
        val now = AtomicLong(50_000L)
        val tracker = TeleportRallyTracker(clock = { now.get() })

        val started = tracker.startRally(
            title = "Friends",
            hostRegionName = "Ahern",
            hostSlurl = "secondlife://Ahern/128/128/25",
            inviteMessage = "Join me",
            onlineTargets = listOf(aliceId to "Alice", bobId to "Bob"),
            nearbyAvatarIds = setOf(aliceId),
            selfId = selfId,
        )
        assertNotNull(started)
        assertEquals(TeleportRallyMemberStatus.ARRIVED, started!!.members.first { it.agentId == aliceId }.status)
        assertEquals(TeleportRallyMemberStatus.QUEUED, started.members.first { it.agentId == bobId }.status)
        assertEquals(1, started.arrivedCount)

        // Same region name (case-insensitive) does not clear
        tracker.onRegionChanged("ahern")
        assertNotNull(tracker.state.value)

        // Different region clears
        tracker.onRegionChanged("Morris")
        assertNull(tracker.state.value)

        // Restart and test disconnect clear
        val restarted = tracker.startRally(
            title = "Friends",
            hostRegionName = "Morris",
            hostSlurl = "secondlife://Morris/128/128/25",
            inviteMessage = "Join me",
            onlineTargets = listOf(bobId to "Bob"),
            selfId = selfId,
        )
        assertNotNull(restarted)
        tracker.onConnectionStateChanged(ConnectionState.DISCONNECTED)
        assertNull(tracker.state.value)
    }

    @Test
    fun `inactivity timeout clears rally after 15 minutes`() {
        val now = AtomicLong(100_000L)
        val tracker = TeleportRallyTracker(clock = { now.get() })

        val started = tracker.startRally(
            title = "Friends",
            hostRegionName = "Ahern",
            hostSlurl = "secondlife://Ahern/128/128/25",
            inviteMessage = "Join me",
            onlineTargets = listOf(aliceId to "Alice"),
            selfId = selfId,
        )
        assertNotNull(started)

        now.addAndGet(TeleportRallyTracker.INACTIVITY_TIMEOUT_MS - 1L)
        assertFalse(tracker.expireIfStale())
        assertNotNull(tracker.state.value)

        now.addAndGet(1L)
        assertTrue(tracker.expireIfStale())
        assertNull(tracker.state.value)
    }

    @Test
    fun `enforces 20 recipient cap across combined online and offline targets and filters self or null`() {
        val tracker = TeleportRallyTracker(clock = { 1_000L })
        val online = (1..15).map { idx -> UUID(0L, idx.toLong() + 10L) to "Online $idx" } +
            listOf(selfId to "Self", Messages.NULL_UUID to "Null")
        val offline = (1..10).map { idx -> UUID(0L, idx.toLong() + 100L) to "Offline $idx" }

        val started = tracker.startRally(
            title = "Big Group",
            hostRegionName = "Ahern",
            hostSlurl = "secondlife://Ahern/128/128/25",
            inviteMessage = "Join me",
            onlineTargets = online,
            offlineTargets = offline,
            selfId = selfId,
        )
        assertNotNull(started)
        assertEquals(ContactSets.MAX_BATCH_TELEPORT_RECIPIENTS, started!!.members.size)
        assertEquals(15, started.onlineTotalCount)
        assertEquals(5, started.offlineMembers.size)
        assertFalse(started.members.any { it.agentId == selfId || it.agentId == Messages.NULL_UUID })
    }

    @Test
    fun `ContactSets offlineBatchRecipients and partitionAdHocBatchRecipients partition accurately`() {
        val friends = listOf(
            Friend(id = aliceId, name = "Alice", rightsGiven = 0, rightsHas = 0, online = true),
            Friend(id = bobId, name = "Bob", rightsGiven = 0, rightsHas = 0, online = false),
            Friend(id = carolId, name = "Carol", rightsGiven = 0, rightsHas = 0, online = null),
            Friend(id = daveId, name = "Dave", rightsGiven = 0, rightsHas = 0, online = true),
            Friend(id = selfId, name = "Self", rightsGiven = 0, rightsHas = 0, online = true),
        )
        val set = ContactSet(
            id = "staff",
            name = "Staff",
            colorArgb = 0xFF1565C0L,
            memberIds = listOf(aliceId, bobId, carolId, selfId).map { it.toString() },
        )

        val offlineFromSet = ContactSets.offlineBatchRecipients(set, friends, selfId)
        assertEquals(listOf(bobId, carolId), offlineFromSet.map { it.id })

        val (adHocOnline, adHocOffline) = ContactSets.partitionAdHocBatchRecipients(
            selectedIds = listOf(aliceId, bobId, carolId, daveId, selfId),
            friends = friends,
            selfId = selfId,
            maxCount = 3,
        )
        assertEquals(listOf(aliceId, daveId), adHocOnline.map { it.id })
        assertEquals(listOf(bobId), adHocOffline.map { it.id })
    }
}
