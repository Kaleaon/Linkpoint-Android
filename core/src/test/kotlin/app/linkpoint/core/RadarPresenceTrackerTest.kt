package app.linkpoint.core

import app.linkpoint.core.model.NearbyAvatar
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class RadarPresenceTrackerTest {

    private fun avatar(
        id: UUID,
        name: String? = "Resident",
        distance: Double?,
    ) = NearbyAvatar(
        id = id,
        name = name,
        x = 128,
        y = 128,
        z = 24,
        distance = distance,
    )

    @Test
    fun firstSnapshotSilentlySeedsWithZeroAlerts() {
        val tracker = RadarPresenceTracker()
        val alice = UUID.randomUUID()
        val bob = UUID.randomUUID()

        val initial = tracker.update(
            nearby = listOf(
                avatar(alice, "Alice", 8.0),
                avatar(bob, "Bob", 50.0),
            ),
            drawDistanceMeters = 64.0,
            timestampMs = 1_000L,
        )

        assertTrue("Initial snapshot must suppress all arrival events", initial.isEmpty())
    }

    @Test
    fun chatRangeEnterAndExitWithHysteresisPreventsJitter() {
        val tracker = RadarPresenceTracker()
        val alice = UUID.randomUUID()

        // Seed Alice outside 20m chat range (at 30m)
        assertTrue(tracker.update(listOf(avatar(alice, "Alice", 30.0)), 64.0, 1_000L).isEmpty())

        // Alice walks into 20m chat range
        val enterEvents = tracker.update(listOf(avatar(alice, "Alice", 19.5)), 64.0, 2_000L)
        assertEquals(1, enterEvents.size)
        assertEquals(RadarPresenceZone.CHAT_RANGE, enterEvents[0].zone)
        assertEquals(RadarPresenceTransition.ENTER, enterEvents[0].transition)
        assertEquals("Alice", enterEvents[0].displayName)

        // Alice hovers at 21.5m and 23.0m (within 3m hysteresis band): no exit
        assertTrue(tracker.update(listOf(avatar(alice, "Alice", 21.5)), 64.0, 3_000L).isEmpty())
        assertTrue(tracker.update(listOf(avatar(alice, "Alice", 23.0)), 64.0, 4_000L).isEmpty())

        // Alice steps back to 19.0m: no duplicate enter
        assertTrue(tracker.update(listOf(avatar(alice, "Alice", 19.0)), 64.0, 5_000L).isEmpty())

        // Alice leaves beyond 20m + 3m = 23m
        val leaveEvents = tracker.update(listOf(avatar(alice, "Alice", 23.5)), 64.0, 6_000L)
        assertEquals(1, leaveEvents.size)
        assertEquals(RadarPresenceZone.CHAT_RANGE, leaveEvents[0].zone)
        assertEquals(RadarPresenceTransition.LEAVE, leaveEvents[0].transition)
    }

    @Test
    fun drawDistanceEnterAndExitWithFourMeterHysteresis() {
        val tracker = RadarPresenceTracker()
        val bob = UUID.randomUUID()

        // Seed Bob outside 64m draw distance
        assertTrue(tracker.update(listOf(avatar(bob, "Bob", 90.0)), 64.0, 1_000L).isEmpty())

        // Bob crosses inside 64m draw distance
        val enter = tracker.update(listOf(avatar(bob, "Bob", 60.0)), 64.0, 2_000L)
        assertEquals(1, enter.size)
        assertEquals(RadarPresenceZone.DRAW_DISTANCE, enter[0].zone)
        assertEquals(RadarPresenceTransition.ENTER, enter[0].transition)

        // Bob hovers at 66m and 68m (within 4m exit hysteresis): no exit
        assertTrue(tracker.update(listOf(avatar(bob, "Bob", 66.0)), 64.0, 3_000L).isEmpty())
        assertTrue(tracker.update(listOf(avatar(bob, "Bob", 68.0)), 64.0, 4_000L).isEmpty())

        // Bob moves beyond 64m + 4m = 68m
        val leave = tracker.update(listOf(avatar(bob, "Bob", 69.0)), 64.0, 5_000L)
        assertEquals(1, leave.size)
        assertEquals(RadarPresenceZone.DRAW_DISTANCE, leave[0].zone)
        assertEquals(RadarPresenceTransition.LEAVE, leave[0].transition)
    }

    @Test
    fun regionArrivalAndTwoPacketDepartureGracePeriod() {
        val tracker = RadarPresenceTracker()
        val carol = UUID.randomUUID()

        // Seed empty region
        assertTrue(tracker.update(emptyList(), 64.0, 1_000L).isEmpty())

        // Carol arrives at 120m (region only, outside draw distance and chat range)
        val arrive = tracker.update(listOf(avatar(carol, "Carol", 120.0)), 64.0, 2_000L)
        assertEquals(1, arrive.size)
        assertEquals(RadarPresenceZone.REGION, arrive[0].zone)
        assertEquals(RadarPresenceTransition.ENTER, arrive[0].transition)

        // Missing for 1 packet: grace period suppresses false departure
        assertTrue(tracker.update(emptyList(), 64.0, 3_000L).isEmpty())

        // Reappears on next packet: grace counter resets, no duplicate arrival
        assertTrue(tracker.update(listOf(avatar(carol, "Carol", 120.0)), 64.0, 4_000L).isEmpty())

        // Missing for 2 consecutive packets: departure emitted on packet 2
        assertTrue(tracker.update(emptyList(), 64.0, 5_000L).isEmpty())
        val depart = tracker.update(emptyList(), 64.0, 6_000L)
        assertEquals(1, depart.size)
        assertEquals(RadarPresenceZone.REGION, depart[0].zone)
        assertEquals(RadarPresenceTransition.LEAVE, depart[0].transition)
        assertEquals("Carol", depart[0].displayName)
    }

    @Test
    fun resetSuppressesArrivalAlertsAfterRegionChangeOrReconnect() {
        val tracker = RadarPresenceTracker()
        val alice = UUID.randomUUID()
        val dave = UUID.randomUUID()

        assertTrue(tracker.update(listOf(avatar(alice, "Alice", 10.0)), 64.0, 1_000L).isEmpty())

        // Teleport / region crossing resets tracker
        tracker.reset()

        // First packet in new region has Dave right next to us: zero arrival alerts
        val postTeleport = tracker.update(listOf(avatar(dave, "Dave", 5.0)), 64.0, 2_000L)
        assertTrue("First packet after reset must emit zero events", postTeleport.isEmpty())
    }

    @Test
    fun updateKnownNamesUpdatesDepartureLabelWithoutEmittingDuplicates() {
        val tracker = RadarPresenceTracker()
        val eve = UUID.randomUUID()

        assertTrue(tracker.update(emptyList(), 64.0, 1_000L).isEmpty())
        val arrive = tracker.update(listOf(avatar(eve, null, 15.0)), 64.0, 2_000L)
        assertEquals(3, arrive.size) // REGION, DRAW_DISTANCE, CHAT_RANGE

        // Delayed name resolution updates cache without emitting events
        tracker.updateKnownNames { if (it == eve) "Eve Resident" else null }

        // Eve leaves the region after 2 missing packets
        assertTrue(tracker.update(emptyList(), 64.0, 3_000L).isEmpty())
        val depart = tracker.update(emptyList(), 64.0, 4_000L)
        assertEquals(3, depart.size)
        assertTrue(depart.all { it.displayName == "Eve Resident" })
        assertTrue(depart.all { it.transition == RadarPresenceTransition.LEAVE })
    }

    @Test
    fun firstSeenAtMsPreservesAcrossSweepsAndResetsOnTeleportOrDeparture() {
        val tracker = RadarPresenceTracker()
        val alice = UUID.randomUUID()

        assertTrue(tracker.update(listOf(avatar(alice, "Alice", 12.0)), 64.0, 10_000L).isEmpty())
        assertEquals(10_000L, tracker.firstSeenAtMs(alice))

        // Subsequent sweeps preserve original firstSeenAtMs
        assertTrue(tracker.update(listOf(avatar(alice, "Alice", 14.0)), 64.0, 25_000L).isEmpty())
        assertEquals(10_000L, tracker.firstSeenAtMs(alice))

        // Teleport / region crossing clears firstSeenAtMs
        tracker.reset()
        assertEquals(null, tracker.firstSeenAtMs(alice))

        assertTrue(tracker.update(listOf(avatar(alice, "Alice", 14.0)), 64.0, 90_000L).isEmpty())
        assertEquals(90_000L, tracker.firstSeenAtMs(alice))

        // Departure removes tracked entry
        assertTrue(tracker.update(emptyList(), 64.0, 91_000L).isEmpty())
        assertEquals(3, tracker.update(emptyList(), 64.0, 92_000L).size)
        assertEquals(null, tracker.firstSeenAtMs(alice))
    }

    @Test
    fun seenDurationFormattingAndBornOnAgeParsing() {
        assertEquals(null, RadarPresenceTracker.formatSeenDuration(null, 50_000L))
        assertEquals("45s", RadarPresenceTracker.formatSeenDuration(10_000L, 55_000L))
        assertEquals("3m", RadarPresenceTracker.formatSeenDuration(10_000L, 190_000L))
        assertEquals("2h", RadarPresenceTracker.formatSeenDuration(0L, 7_200_000L))
        assertEquals("1h 20m", RadarPresenceTracker.formatSeenDuration(0L, 4_800_000L))

        val refMs = java.time.LocalDate.of(2026, 12, 31)
            .atStartOfDay(java.time.ZoneOffset.UTC)
            .toInstant()
            .toEpochMilli()
        assertEquals(10, RadarPresenceTracker.parseBornOnAgeDays("2026-12-21", refMs))
        assertEquals(10, RadarPresenceTracker.parseBornOnAgeDays("2026-12-21T15:00:00Z", refMs))
        assertEquals(10, RadarPresenceTracker.parseBornOnAgeDays("12/21/2026", refMs))
        assertEquals(null, RadarPresenceTracker.parseBornOnAgeDays("", refMs))
        assertTrue(RadarPresenceTracker.isYoungAvatar(10, thresholdDays = 30))
        assertTrue(!RadarPresenceTracker.isYoungAvatar(30, thresholdDays = 30))
    }

    @Test
    fun youngAvatarAlertFiresOncePerVisitAndRearmsAfterReset() {
        val tracker = RadarPresenceTracker()
        val newbie = UUID.randomUUID()
        val veteran = UUID.randomUUID()

        assertTrue(
            tracker.update(
                listOf(avatar(newbie, "Newbie", 15.0), avatar(veteran, "Veteran", 15.0)),
                64.0,
                1_000L,
            ).isEmpty(),
        )

        // Veteran (100d) does not trigger alert
        assertEquals(
            null,
            tracker.evaluateYoungAvatarAlert(veteran, "Veteran", ageDays = 100, thresholdDays = 30, timestampMs = 2_000L),
        )

        // Young avatar (5d < 30d) triggers once
        val firstAlert = tracker.evaluateYoungAvatarAlert(newbie, "Newbie", ageDays = 5, thresholdDays = 30, timestampMs = 2_000L)
        assertEquals(newbie, firstAlert?.avatarId)
        assertEquals(5, firstAlert?.ageDays)
        assertEquals(30, firstAlert?.thresholdDays)

        // Repeated evaluation in same visit is suppressed
        assertEquals(
            null,
            tracker.evaluateYoungAvatarAlert(newbie, "Newbie", ageDays = 5, thresholdDays = 30, timestampMs = 3_000L),
        )

        // After reset + re-seed, alert re-arms
        tracker.reset()
        assertTrue(tracker.update(listOf(avatar(newbie, "Newbie", 15.0)), 64.0, 4_000L).isEmpty())
        val secondAlert = tracker.evaluateYoungAvatarAlert(newbie, "Newbie", ageDays = 5, thresholdDays = 30, timestampMs = 5_000L)
        assertEquals(newbie, secondAlert?.avatarId)
    }
}
