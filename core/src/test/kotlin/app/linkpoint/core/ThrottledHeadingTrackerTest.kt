package app.linkpoint.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ThrottledHeadingTrackerTest {

    @Test
    fun bodyYawRadiansToCompassDegreesMapsCardinalsAndNonFinite() {
        assertEquals(90, bodyYawRadiansToCompassDegrees(0f))
        assertEquals(0, bodyYawRadiansToCompassDegrees((Math.PI / 2.0).toFloat()))
        assertEquals(270, bodyYawRadiansToCompassDegrees(Math.PI.toFloat()))
        assertEquals(180, bodyYawRadiansToCompassDegrees((-Math.PI / 2.0).toFloat()))
        assertEquals(0, bodyYawRadiansToCompassDegrees(Math.toRadians(90.4).toFloat()))
        assertNull(bodyYawRadiansToCompassDegrees(Float.NaN))
        assertNull(bodyYawRadiansToCompassDegrees(Float.POSITIVE_INFINITY))
        assertNull(bodyYawRadiansToCompassDegrees(Float.NEGATIVE_INFINITY))
    }

    @Test
    fun throttledHeadingTrackerDeduplicatesSubDegreeChangesAndRespects100MsInterval() {
        var nowMs = 1_000L
        val tracker = ThrottledHeadingTracker(
            initialYawRadians = 0f,
            minIntervalMs = 100L,
            monotonicClock = { nowMs },
        )
        assertEquals(90, tracker.headingDegrees.value)

        // Sub-degree change that rounds to the same 90 degrees must not emit.
        assertFalse(tracker.update(Math.toRadians(0.2).toFloat()))
        assertEquals(90, tracker.headingDegrees.value)

        // First real degree change emits immediately (east -> north = 0 deg).
        assertTrue(tracker.update((Math.PI / 2.0).toFloat()))
        assertEquals(0, tracker.headingDegrees.value)

        // Rapid turn 40ms later is throttled even though rounded degree changed.
        nowMs += 40L
        assertFalse(tracker.update(Math.PI.toFloat()))
        assertEquals(0, tracker.headingDegrees.value)

        // Still throttled at 99ms elapsed.
        nowMs += 59L
        assertFalse(tracker.update(Math.PI.toFloat()))
        assertEquals(0, tracker.headingDegrees.value)

        // Once 100ms has elapsed, the new rounded degree emits.
        nowMs += 1L
        assertTrue(tracker.update(Math.PI.toFloat()))
        assertEquals(270, tracker.headingDegrees.value)

        // Forced update bypasses throttle window when degree changed.
        nowMs += 10L
        assertTrue(tracker.update((-Math.PI / 2.0).toFloat(), force = true))
        assertEquals(180, tracker.headingDegrees.value)

        // Forced update with unchanged degree still avoids redundant emission.
        assertFalse(tracker.update((-Math.PI / 2.0).toFloat(), force = true))
    }
}
