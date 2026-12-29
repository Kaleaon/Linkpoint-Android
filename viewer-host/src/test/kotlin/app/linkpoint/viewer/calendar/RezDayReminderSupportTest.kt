package app.linkpoint.viewer.calendar

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.UUID

class RezDayReminderSupportTest {

    private val residentId = UUID.fromString("20000000-0000-4000-8000-000000000002")
    private val otherResidentId = UUID.fromString("30000000-0000-4000-8000-000000000003")

    @Test
    fun parseBornOnSupportsUsIsoAndTrailingTimestamps() {
        assertEquals(RezDayDate(month = 3, dayOfMonth = 15, birthYear = 2019), RezDayReminderSupport.parseBornOn("03/15/2019"))
        assertEquals(RezDayDate(month = 1, dayOfMonth = 5, birthYear = 2020), RezDayReminderSupport.parseBornOn("1/5/2020"))
        assertEquals(RezDayDate(month = 11, dayOfMonth = 24, birthYear = 2012), RezDayReminderSupport.parseBornOn("2012-11-24"))
        assertEquals(RezDayDate(month = 2, dayOfMonth = 29, birthYear = 2016), RezDayReminderSupport.parseBornOn("02/29/2016"))
        assertEquals(RezDayDate(month = 2, dayOfMonth = 29, birthYear = 2016), RezDayReminderSupport.parseBornOn("2016-02-29"))
        assertEquals(RezDayDate(month = 7, dayOfMonth = 4, birthYear = 2018), RezDayReminderSupport.parseBornOn("2018-07-04 12:30:00"))
        assertEquals(RezDayDate(month = 7, dayOfMonth = 4, birthYear = 2018), RezDayReminderSupport.parseBornOn("2018-07-04T12:30:00Z"))
    }

    @Test
    fun parseBornOnRejectsBlankAndInvalidDates() {
        assertNull(RezDayReminderSupport.parseBornOn(null))
        assertNull(RezDayReminderSupport.parseBornOn(""))
        assertNull(RezDayReminderSupport.parseBornOn("   "))
        assertNull(RezDayReminderSupport.parseBornOn("—"))
        assertNull(RezDayReminderSupport.parseBornOn("not-a-date"))
        assertNull(RezDayReminderSupport.parseBornOn("02/29/2015"))
        assertNull(RezDayReminderSupport.parseBornOn("02/30/2020"))
        assertNull(RezDayReminderSupport.parseBornOn("13/01/2020"))
        assertNull(RezDayReminderSupport.parseBornOn("2020-00-10"))
    }

    @Test
    fun leapDayMapsToFeb28OnNonLeapYearsAndFeb29OnLeapYears() {
        val leapRezDay = requireNotNull(RezDayReminderSupport.parseBornOn("02/29/2016"))

        // Non-leap year 2026: maps to Feb 28
        assertEquals(LocalDate.of(2026, 2, 28), leapRezDay.dateInYear(2026))
        assertEquals(0, leapRezDay.daysUntilNextRezDay(LocalDate.of(2026, 2, 28)))
        assertEquals(LocalDate.of(2027, 2, 28), leapRezDay.nextAnniversaryDate(LocalDate.of(2026, 3, 1)))

        // Leap year 2028: maps back to Feb 29
        assertEquals(LocalDate.of(2028, 2, 29), leapRezDay.dateInYear(2028))
        assertEquals(LocalDate.of(2028, 2, 29), leapRezDay.nextAnniversaryDate(LocalDate.of(2027, 3, 1)))
        assertEquals(1, leapRezDay.daysUntilNextRezDay(LocalDate.of(2028, 2, 28)))
        assertEquals(0, leapRezDay.daysUntilNextRezDay(LocalDate.of(2028, 2, 29)))
    }

    @Test
    fun annualRolloverPreservesLeapDayAcrossYearsWithoutSkipping() {
        val leapRezDay = requireNotNull(RezDayReminderSupport.parseBornOn("2016-02-29"))
        val zone = ZoneOffset.UTC
        val feb10NonLeap2027 = LocalDate.of(2027, 2, 10).atStartOfDay(zone).toInstant().toEpochMilli()

        val initial = RezDayReminderSupport.buildRezDayReminder(
            residentId = residentId,
            rezDay = leapRezDay,
            gridScope = "agni.secondlife.com",
            title = "Alex’s Rez Day",
            description = "Wish Alex a happy rez day.",
            nowMs = feb10NonLeap2027,
            zoneId = zone,
        )

        assertTrue(RezDayReminderSupport.isRezDayReminder(initial))
        assertEquals("secondlife:///app/agent/$residentId/im", initial.slurl)
        assertEquals(residentId, RezDayReminderSupport.extractResidentId(initial))
        assertEquals(
            LocalDate.of(2027, 2, 28),
            Instant.ofEpochMilli(initial.startTimeUtcMs).atZone(zone).toLocalDate(),
        )

        // Roll forward past 2027-02-28 -> lands on 2028-02-29 (leap year)
        val march1Year2027 = LocalDate.of(2027, 3, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val rolled2028 = initial.rolledOverPast(march1Year2027, zone)
        assertEquals(
            LocalDate.of(2028, 2, 29),
            Instant.ofEpochMilli(rolled2028.startTimeUtcMs).atZone(zone).toLocalDate(),
        )
        assertEquals(0L, rolled2028.deliveredAtUtcMs)

        // Roll forward past 2028-02-29 -> lands on 2029-02-28 (non-leap year)
        val march1Year2028 = LocalDate.of(2028, 3, 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val rolled2029 = rolled2028.rolledOverPast(march1Year2028, zone)
        assertEquals(
            LocalDate.of(2029, 2, 28),
            Instant.ofEpochMilli(rolled2029.startTimeUtcMs).atZone(zone).toLocalDate(),
        )
    }

    @Test
    fun gridScopedIdsAreIsolatedAcrossGrids() {
        val idAgni = RezDayReminderSupport.reminderId(residentId, "agni.secondlife.com")
        val idOsgrid = RezDayReminderSupport.reminderId(residentId, "osgrid.org")
        assertNotEquals(idAgni, idOsgrid)
        assertTrue(idAgni.startsWith(RezDayReminderSupport.REMINDER_ID_PREFIX))
        assertTrue(idOsgrid.startsWith(RezDayReminderSupport.REMINDER_ID_PREFIX))
    }

    @Test
    fun upcomingRezDayDaysByResidentIdFiltersToSevenDayWindow() {
        val zone = ZoneOffset.UTC
        val nowMs = LocalDate.of(2026, 6, 10).atTime(10, 0).atZone(zone).toInstant().toEpochMilli()

        val inThreeDays = RezDayReminderSupport.buildRezDayReminder(
            residentId = residentId,
            rezDay = RezDayDate(month = 6, dayOfMonth = 13, birthYear = 2020),
            gridScope = "agni",
            title = "Alex’s Rez Day",
            nowMs = nowMs,
            zoneId = zone,
        )
        val inTenDays = RezDayReminderSupport.buildRezDayReminder(
            residentId = otherResidentId,
            rezDay = RezDayDate(month = 6, dayOfMonth = 20, birthYear = 2020),
            gridScope = "agni",
            title = "Sam’s Rez Day",
            nowMs = nowMs,
            zoneId = zone,
        )
        val regularEvent = ScheduledEventReminder(
            id = "event_123",
            title = "Live Jazz",
            regionName = "Jazz Bay",
            localX = 128,
            localY = 128,
            localZ = 25,
            slurl = "secondlife://Jazz%20Bay/128/128/25",
            startTimeUtcMs = nowMs + 3_600_000L,
            endTimeUtcMs = nowMs + 7_200_000L,
            leadTimeMinutes = 15,
            triggerAtUtcMs = nowMs + 2_700_000L,
            gridScope = "agni",
        )

        val upcoming = RezDayReminderSupport.upcomingRezDayDaysByResidentId(
            reminders = listOf(inThreeDays, inTenDays, regularEvent),
            nowMs = nowMs,
            maxDaysAhead = 7,
            zoneId = zone,
        )

        assertEquals(mapOf(residentId to 3), upcoming)
        assertFalse(otherResidentId in upcoming)
        assertNotNull(upcoming[residentId])
    }
}
