package app.linkpoint.core.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class DanceDeckAndSyncTest {

    @Test
    fun danceDeckAdvancesQueuedDancesOnConfiguredBarBoundaryAndSupportsPauseResume() {
        val deck = DanceDeckController()
        val dance1 = DanceQueueItem(UUID.randomUUID(), UUID.randomUUID(), "Club Groove 04")
        val dance2 = DanceQueueItem(UUID.randomUUID(), UUID.randomUUID(), "Neon Bounce 02")
        val dance3 = DanceQueueItem(UUID.randomUUID(), UUID.randomUUID(), "Velvet Step 01")

        val _ = deck.addDance(dance1)
        val _ = deck.addDance(dance2)
        val _ = deck.addDance(dance3)
        val _ = deck.setBarInterval(DanceBarInterval.BEATS_4)

        val started = deck.start()
        assertEquals(dance1.assetId, started.state.activePlayingAssetId)
        assertEquals(listOf(dance1.assetId to true), started.animationUpdates)

        // First 3 beats stay on dance1.
        repeat(3) {
            val tick = deck.onBeatTick()
            assertFalse(tick.switchedDance)
            assertEquals(dance1.assetId, tick.state.activePlayingAssetId)
        }

        // 4th beat switches to dance2.
        val fourthBeat = deck.onBeatTick()
        assertTrue(fourthBeat.switchedDance)
        assertEquals(dance2.assetId, fourthBeat.state.activePlayingAssetId)
        assertEquals(
            listOf(dance1.assetId to false, dance2.assetId to true),
            fourthBeat.animationUpdates,
        )

        // Pausing prevents advancement on beats.
        val _ = deck.pause()
        repeat(8) {
            val tick = deck.onBeatTick()
            assertFalse(tick.switchedDance)
            assertEquals(dance2.assetId, tick.state.activePlayingAssetId)
        }

        // Resuming advances again after 4 beats.
        val _ = deck.resume()
        repeat(3) { val _ = deck.onBeatTick() }
        val afterResume = deck.onBeatTick()
        assertTrue(afterResume.switchedDance)
        assertEquals(dance3.assetId, afterResume.state.activePlayingAssetId)
    }

    @Test
    fun twoClientsCanStartInviteOptInSyncAndLeaveSyncedGroupDance() {
        var nowMs = 10_000L
        val hostId = UUID.randomUUID()
        val memberId = UUID.randomUUID()
        val parcelId = "club-parcel-42"

        val hostSync = SyncedGroupDanceCoordinator(clockMs = { nowMs })
        val memberSync = SyncedGroupDanceCoordinator(clockMs = { nowMs })
        val memberDeck = DanceDeckController()
        val danceA = DanceQueueItem(UUID.randomUUID(), UUID.randomUUID(), "Club Groove 04")
        val danceB = DanceQueueItem(UUID.randomUUID(), UUID.randomUUID(), "Neon Bounce 02")
        val _ = memberDeck.addDance(danceA)
        val _ = memberDeck.addDance(danceB)

        // 1. Host starts session and invites member.
        val hostStart = hostSync.startHosting(
            selfId = hostId,
            selfName = "Maya",
            parcelId = parcelId,
            bpm = 128f,
            interval = DanceBarInterval.BEATS_8,
            nowMs = nowMs,
        )
        assertEquals(DanceSyncRole.HOST, hostStart.state.role)
        assertEquals(1, hostStart.state.participants.size)

        val inviteEffect = hostSync.invitePeer(
            peerId = memberId,
            peerName = "Kai",
            selfId = hostId,
            currentDanceIndex = 0,
            currentDanceAssetId = danceA.assetId,
            currentDanceName = danceA.name,
            nowMs = nowMs,
        )
        assertEquals(1, inviteEffect.outboundMessages.size)

        // 2. Member receives invite — strictly opt-in (pending, not auto-joined).
        val memberReceive = memberSync.onIncomingMessage(
            fromAgentId = hostId,
            fromName = "Maya",
            messageText = inviteEffect.outboundMessages.first().payload,
            currentParcelId = parcelId,
            selfId = memberId,
            nowMs = nowMs,
        )
        assertNotNull(memberReceive)
        assertEquals(DanceSyncRole.IDLE, memberReceive!!.state.role)
        assertNotNull(memberReceive.state.pendingInvite)

        // 3. Member explicitly accepts invite and sends JOIN to host.
        val acceptEffect = memberSync.acceptPendingInvite(selfId = memberId, selfName = "Kai", nowMs = nowMs)
        assertEquals(DanceSyncRole.MEMBER, acceptEffect.state.role)
        assertNull(acceptEffect.state.pendingInvite)
        assertEquals(1, acceptEffect.outboundMessages.size)

        val hostJoin = hostSync.onIncomingMessage(
            fromAgentId = memberId,
            fromName = "Kai",
            messageText = acceptEffect.outboundMessages.first().payload,
            currentParcelId = parcelId,
            selfId = hostId,
            nowMs = nowMs,
        )
        assertNotNull(hostJoin)
        assertEquals(2, hostJoin!!.state.participants.size)

        // 4. Host broadcasts a bar-aligned transition to danceB.
        nowMs += 2_000L
        val syncBroadcast = hostSync.broadcastBarTransition(
            selfId = hostId,
            bpm = 128f,
            interval = DanceBarInterval.BEATS_8,
            danceIndex = 1,
            danceAssetId = danceB.assetId,
            danceName = danceB.name,
            nowMs = nowMs,
        )
        assertEquals(1, syncBroadcast.outboundMessages.size)

        val memberSyncEffect = memberSync.onIncomingMessage(
            fromAgentId = hostId,
            fromName = "Maya",
            messageText = syncBroadcast.outboundMessages.first().payload,
            currentParcelId = parcelId,
            selfId = memberId,
            nowMs = nowMs,
        )
        assertNotNull(memberSyncEffect)
        assertEquals(danceB.assetId, memberSyncEffect!!.applySyncedDanceAssetId)
        val deckTransition = memberDeck.applySyncedTransition(
            targetAssetId = memberSyncEffect.applySyncedDanceAssetId,
            targetIndex = memberSyncEffect.applySyncedDanceIndex ?: 0,
            interval = memberSyncEffect.applySyncedInterval ?: DanceBarInterval.BEATS_8,
        )
        assertEquals(danceB.assetId, deckTransition.state.activePlayingAssetId)

        // 5. Host leaves -> member gracefully falls back to solo dancing.
        nowMs += 2_000L
        val hostLeave = hostSync.leaveSession(selfId = hostId, nowMs = nowMs)
        assertEquals(DanceSyncRole.IDLE, hostLeave.state.role)
        assertEquals(1, hostLeave.outboundMessages.size)

        val memberFallback = memberSync.onIncomingMessage(
            fromAgentId = hostId,
            fromName = "Maya",
            messageText = hostLeave.outboundMessages.first().payload,
            currentParcelId = parcelId,
            selfId = memberId,
            nowMs = nowMs,
        )
        assertNotNull(memberFallback)
        assertEquals(DanceSyncRole.IDLE, memberFallback!!.state.role)
        assertTrue(memberFallback.state.fallbackToSoloNotice)
    }

    @Test
    fun rateLimitsRepeatedInvitesAndSyncBroadcasts() {
        var nowMs = 50_000L
        val hostId = UUID.randomUUID()
        val peerId = UUID.randomUUID()
        val coordinator = SyncedGroupDanceCoordinator(clockMs = { nowMs })
        val _ = coordinator.startHosting(hostId, "Maya", "parcel-1", 124f, DanceBarInterval.BEATS_8, nowMs)

        val firstInvite = coordinator.invitePeer(peerId, "Aria", hostId, 0, null, "Groove", nowMs)
        assertEquals(1, firstInvite.outboundMessages.size)

        // Second invite within cooldown is rate-limited.
        nowMs += 500L
        val secondInvite = coordinator.invitePeer(peerId, "Aria", hostId, 0, null, "Groove", nowMs)
        assertTrue(secondInvite.outboundMessages.isEmpty())
    }

    @Test
    fun danceDeckResetClearsQueueFlagsIntervalBeatsAndEmitsStopDeltaWhenPlaying() {
        val deck = DanceDeckController()
        val dance1 = DanceQueueItem(UUID.randomUUID(), UUID.randomUUID(), "Grid A Groove")
        val dance2 = DanceQueueItem(UUID.randomUUID(), UUID.randomUUID(), "Grid A Bounce")

        val _ = deck.addDance(dance1)
        val _ = deck.addDance(dance2)
        val _ = deck.setBarInterval(DanceBarInterval.BEATS_16)
        val _ = deck.start()
        val _ = deck.onBeatTick()
        val _ = deck.onBeatTick()
        val _ = deck.pause()

        val resetWhileActive = deck.reset()
        assertTrue(resetWhileActive.switchedDance)
        assertEquals(listOf(dance1.assetId to false), resetWhileActive.animationUpdates)
        assertEquals(DanceDeckState(), resetWhileActive.state)
        assertEquals(DanceDeckState(), deck.currentState())
        assertTrue(resetWhileActive.state.queue.isEmpty())
        assertEquals(-1, resetWhileActive.state.activeIndex)
        assertFalse(resetWhileActive.state.isPlaying)
        assertFalse(resetWhileActive.state.isPaused)
        assertEquals(DanceBarInterval.BEATS_8, resetWhileActive.state.barInterval)
        assertEquals(0, resetWhileActive.state.beatsElapsedInCycle)
        assertNull(resetWhileActive.state.activePlayingAssetId)
        assertNull(resetWhileActive.state.activePlayingName)

        // Resetting an idle deck with queued items clears the queue with no stop delta.
        val _ = deck.addDance(dance2)
        val _ = deck.setBarInterval(DanceBarInterval.BEATS_32)
        val resetWhileIdle = deck.reset()
        assertFalse(resetWhileIdle.switchedDance)
        assertTrue(resetWhileIdle.animationUpdates.isEmpty())
        assertEquals(DanceDeckState(), resetWhileIdle.state)
    }
}
