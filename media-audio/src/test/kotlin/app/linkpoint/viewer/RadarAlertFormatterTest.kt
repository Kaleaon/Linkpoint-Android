package app.linkpoint.viewer

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.RadarPresenceEvent
import app.linkpoint.core.model.RadarPresenceTransition
import app.linkpoint.core.model.RadarPresenceZone
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

class RadarAlertFormatterTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun shouldSuppressReturnsTrueForAllZonesAndTransitionsWhenCanShowNearbyIsFalse() {
        val avatarId = UUID.randomUUID()
        for (zone in RadarPresenceZone.entries) {
            for (transition in RadarPresenceTransition.entries) {
                val event = RadarPresenceEvent(
                    avatarId = avatarId,
                    displayName = "Alice",
                    zone = zone,
                    transition = transition,
                    distanceMeters = 12.0,
                    timestampMs = 1_000L,
                    ageDays = 3,
                )
                assertTrue(
                    "Expected $zone/$transition to be suppressed when canShowNearby=false",
                    RadarAlertFormatter.shouldSuppress(
                        event = event,
                        mutedIds = emptySet(),
                        chatRangeEnabled = true,
                        drawDistanceEnabled = true,
                        regionEnabled = true,
                        youngAvatarEnabled = true,
                        canShowNames = true,
                        canShowNearby = false,
                    ),
                )
            }
        }
    }

    @Test
    fun shouldSuppressDefaultsCanShowNearbyToTrueAndAllowsEnabledZones() {
        val avatarId = UUID.randomUUID()
        for (zone in RadarPresenceZone.entries) {
            for (transition in RadarPresenceTransition.entries) {
                val event = RadarPresenceEvent(
                    avatarId = avatarId,
                    displayName = "Alice",
                    zone = zone,
                    transition = transition,
                    distanceMeters = 12.0,
                    timestampMs = 1_000L,
                    ageDays = 3,
                )
                assertFalse(
                    "Expected $zone/$transition to be allowed by default when zone is enabled",
                    RadarAlertFormatter.shouldSuppress(
                        event = event,
                        mutedIds = emptySet(),
                        chatRangeEnabled = true,
                        drawDistanceEnabled = true,
                        regionEnabled = true,
                        youngAvatarEnabled = true,
                        canShowNames = true,
                    ),
                )
            }
        }
    }
}
