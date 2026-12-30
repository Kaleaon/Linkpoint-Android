package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.login.GridHealthStatus
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class MultiGridHealthAndPassportEligibilityTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun hypergridPassportEligibilityExcludesSecondLifeAndOfflineWorlds() {
        val openSimGrid = Grid(
            key = "custom_osgrid",
            label = "OSGrid",
            loginUrl = "https://login.osgrid.org/",
        )
        val offlineWorld = Grid(
            key = "offline_world",
            label = "Offline World",
            loginUrl = "",
            kind = DestinationKind.LINKPOINT_WORLD,
        )

        assertFalse(isHypergridPassportEligible(Grid.AGNI, GridPlatform.SECOND_LIFE))
        assertFalse(isHypergridPassportEligible(Grid.ADITI, GridPlatform.OPENSIM))
        assertFalse(isHypergridPassportEligible(openSimGrid, GridPlatform.SECOND_LIFE))
        assertFalse(isHypergridPassportEligible(offlineWorld, GridPlatform.OPENSIM))
        assertTrue(isHypergridPassportEligible(openSimGrid, GridPlatform.OPENSIM))
        assertTrue(isHypergridPassportEligible(openSimGrid, GridPlatform.UNKNOWN))
    }

    @Test
    fun gridHealthBadgeToneMapsEachStatus() {
        assertEquals(StatusBadgeTone.POSITIVE, gridHealthBadgeTone(GridHealthStatus.ONLINE))
        assertEquals(StatusBadgeTone.WARNING, gridHealthBadgeTone(GridHealthStatus.DEGRADED))
        assertEquals(StatusBadgeTone.ERROR, gridHealthBadgeTone(GridHealthStatus.UNREACHABLE))
        assertEquals(StatusBadgeTone.NEUTRAL, gridHealthBadgeTone(GridHealthStatus.LOCAL))
        assertEquals(StatusBadgeTone.NEUTRAL, gridHealthBadgeTone(null))
    }
}
