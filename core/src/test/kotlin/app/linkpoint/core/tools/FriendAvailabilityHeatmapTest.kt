package app.linkpoint.core.tools

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

class FriendAvailabilityHeatmapTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val friendA = UUID.fromString("00000000-0000-0000-0000-000000000001")
    private val friendB = UUID.fromString("00000000-0000-0000-0000-000000000002")
    private val mutedFriend = UUID.fromString("00000000-0000-0000-0000-000000000003")

    @Test
    fun recordOnlineObservationAggregatesUtcBucketsAndAppliesWeeklyDecay() {
        val mondayEveningUtc = Instant.parse("2026-01-12T20:15:00Z") // Monday 20:00 UTC
        val initial = FriendAvailabilityHeatmap.recordOnlineObservation(
            existing = null,
            friendId = friendA,
            timestampMs = mondayEveningUtc.toEpochMilli(),
        )
        val mondayBucketIndex = ((DayOfWeek.MONDAY.value - 1) * 24) + 20
        assertEquals(1.0f, initial.utcBuckets[mondayBucketIndex], 0.001f)
        assertEquals(1, initial.sessionCount)
        assertEquals(mondayEveningUtc.toEpochMilli(), initial.lastSeenUtcMs)

        // Two weeks later (14 days): prior weight decays by 0.85^2 = 0.7225, then +1.0 is added.
        val twoWeeksLaterUtc = Instant.parse("2026-01-26T20:30:00Z")
        val decayed = FriendAvailabilityHeatmap.recordOnlineObservation(
            existing = initial,
            friendId = friendA,
            timestampMs = twoWeeksLaterUtc.toEpochMilli(),
        )
        assertEquals(1.7225f, decayed.utcBuckets[mondayBucketIndex], 0.01f)
        assertEquals(2, decayed.sessionCount)
        assertEquals(twoWeeksLaterUtc.toEpochMilli(), decayed.lastSeenUtcMs)
    }

    @Test
    fun computeOverlapRespectsDstSltMappingExcludesMutedAndFlagsLowConfidence() {
        // Winter (PST = UTC-8): 2026-01-15T18:00:00Z. Local zone America/New_York (EST = UTC-5).
        // 01:00 UTC = 20:00 EST (8 PM local) = 17:00 PST (5 PM SLT).
        val winterNow = Instant.parse("2026-01-15T18:00:00Z")
        val nyZone = ZoneId.of("America/New_York")

        var profileA: FriendPresenceProfile? = null
        // 4 sessions for friendA around 01:00 UTC on Fridays
        listOf(
            "2026-01-02T01:10:00Z",
            "2026-01-09T01:05:00Z",
            "2026-01-09T02:05:00Z",
            "2026-01-16T01:00:00Z",
        ).forEach { iso ->
            profileA = FriendAvailabilityHeatmap.recordOnlineObservation(
                existing = profileA,
                friendId = friendA,
                timestampMs = Instant.parse(iso).toEpochMilli(),
            )
        }

        // Only 1 session for friendB (< 3 sessions -> low confidence)
        val profileB = FriendAvailabilityHeatmap.recordOnlineObservation(
            existing = null,
            friendId = friendB,
            timestampMs = Instant.parse("2026-01-09T01:20:00Z").toEpochMilli(),
        )

        // Muted friend has heavy activity at 12:00 UTC (07:00 EST) and must be excluded.
        var mutedProfile: FriendPresenceProfile? = null
        repeat(5) { idx ->
            mutedProfile = FriendAvailabilityHeatmap.recordOnlineObservation(
                existing = mutedProfile,
                friendId = mutedFriend,
                timestampMs = Instant.parse("2026-01-0${idx + 1}T12:00:00Z").toEpochMilli(),
            )
        }

        val profiles = mapOf(
            friendA to requireNotNull(profileA),
            friendB to profileB,
            mutedFriend to requireNotNull(mutedProfile),
        )

        val winterSummary = FriendAvailabilityHeatmap.computeOverlap(
            friendIds = listOf(friendA, friendB, mutedFriend),
            profilesByFriendId = profiles,
            mutedIds = setOf(mutedFriend),
            dayFilter = AvailabilityDayFilter.ALL_DAYS,
            nowInstant = winterNow,
            localZone = nyZone,
        )

        assertEquals(24, winterSummary.hours.size)
        assertEquals(2, winterSummary.totalFriends)
        assertEquals(1, winterSummary.lowConfidenceFriendsCount)
        assertTrue(winterSummary.hasAnyHistory)
        // Peak should be at 20:00 EST (01:00 UTC), which is 17:00 PST (SLT) in January
        assertEquals(20, winterSummary.peakLocalHour)
        val peakSlot = winterSummary.hours[20]
        assertEquals(17, peakSlot.sltHour)
        // 07:00 EST (12:00 UTC) belonged only to mutedFriend -> 0 expected online
        assertEquals(0, winterSummary.hours[7].roundedOnlineCount)
        assertTrue(winterSummary.topWindows.isNotEmpty())
        assertEquals(AvailabilityConfidence.LOW, winterSummary.topWindows.first().confidence)

        // Verify DST shift in summer (America/Los_Angeles = PDT = UTC-7; Europe/London = BST = UTC+1)
        // 20:00 BST (19:00 UTC) -> 12:00 PDT (SLT)
        val summerNow = Instant.parse("2026-07-15T12:00:00Z")
        val londonZone = ZoneId.of("Europe/London")
        val summerSummary = FriendAvailabilityHeatmap.computeOverlap(
            friendIds = listOf(friendA),
            profilesByFriendId = mapOf(friendA to requireNotNull(profileA)),
            mutedIds = emptySet(),
            dayFilter = AvailabilityDayFilter.ALL_DAYS,
            nowInstant = summerNow,
            localZone = londonZone,
        )
        assertEquals(12, summerSummary.hours[20].sltHour)
    }

    @Test
    fun formatMeetupInviteMessageProducesExplicitSltTimestampParsedBySecondLifeTime() {
        val now = Instant.parse("2026-01-15T18:00:00Z")
        val localZone = ZoneId.of("America/New_York")
        val summary = FriendAvailabilityHeatmap.computeOverlap(
            friendIds = listOf(friendA),
            profilesByFriendId = emptyMap(),
            mutedIds = emptySet(),
            dayFilter = AvailabilityDayFilter.ALL_DAYS,
            nowInstant = now,
            localZone = localZone,
        )
        val window = FriendAvailabilityHeatmap.buildWindowForLocalHour(
            localStartHour = 21, // 21:00 EST = 18:00 PST = 6:00 PM SLT
            dayFilter = AvailabilityDayFilter.ALL_DAYS,
            summary = summary,
            nowInstant = now,
            localZone = localZone,
        )

        val message = FriendAvailabilityHeatmap.formatMeetupInviteMessage(
            title = "Rooftop Hangout",
            startInstant = window.startUtcInstant,
            endInstant = window.endUtcInstant,
            venueLabel = "Caledon",
            slurl = "http://maps.secondlife.com/secondlife/Caledon/128/128/25",
        )

        assertTrue("Expected SLT tag in invite: $message", message.contains("SLT"))
        val parsed = SecondLifeTime.extractTimeExpressions(
            text = message,
            clock = Clock.fixed(now, ZoneOffset.UTC),
            localZone = localZone,
        )
        assertTrue("Expected SecondLifeTime to parse SLT timestamp from: $message", parsed.isNotEmpty())
        val firstMatch = parsed.firstOrNull()
        assertNotNull(firstMatch)
        assertEquals("SLT", firstMatch?.sourceZoneToken)
        assertEquals(21, firstMatch?.localDateTime?.hour)
        assertFalse(message.isBlank())
    }
}
