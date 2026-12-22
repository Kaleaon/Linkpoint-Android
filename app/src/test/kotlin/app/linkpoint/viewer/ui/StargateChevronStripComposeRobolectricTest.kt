package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.CanonicalLayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.theme.MotionProfile
import app.linkpoint.viewer.theme.MotionResolver
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class StargateChevronStripComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun stargateCommandShell_exposesChevronStripTagSemanticsAndReadoutAcrossDestinations() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var selectedDestination by mutableStateOf(NavDestination.CHAT)
        var isWide by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                Box(Modifier.width(if (isWide) 960.dp else 390.dp).height(760.dp)) {
                    StargateCommandShell(
                        state = ShellChromeState(
                            title = "Stargate",
                            subtitle = "P3X-888",
                            balance = "L$ 0",
                            isWide = isWide,
                            snack = remember { SnackbarHostState() },
                            host = app.host,
                            onOpenBalance = {},
                            onOpenMyProfile = {},
                            onOpenAppearance = {},
                            onLogout = {},
                            selectedDestination = selectedDestination,
                            onSelectDestination = { selectedDestination = it },
                        ),
                    ) {
                        Text("Content")
                    }
                }
            }
        }

        val destinationsToVerify = listOf(
            NavDestination.CHAT,
            NavDestination.WORLD,
            NavDestination.PARCEL,
            NavDestination.OBJECTS,
            NavDestination.TRANSACTIONS,
            NavDestination.MUTE_LIST,
            NavDestination.MORE,
        )

        for (wide in listOf(false, true)) {
            composeRule.runOnUiThread { isWide = wide }
            for (destination in destinationsToVerify) {
                composeRule.runOnUiThread { selectedDestination = destination }
                composeRule.waitForIdle()

                val sector = StargateChevronSector.forDestination(destination)
                val sectorLabel = app.getString(sector.labelRes)
                val destLabel = app.getString(destination.railLabelRes)
                val expectedStateDescription = app.getString(
                    R.string.shell_stargate_chevron_strip_state,
                    sector.chevronNumber,
                    StargateChevronSector.CHEVRON_COUNT,
                    sectorLabel,
                    destLabel,
                )
                val expectedReadout = app.getString(
                    R.string.shell_design_pack_chv_0_locked,
                    sector.chevronNumber,
                    sectorLabel.uppercase(Locale.getDefault()),
                )

                val stripNode = composeRule.onNodeWithTag("stargate_chevron_strip")
                stripNode.assertIsDisplayed()
                val semanticsConfig = stripNode.fetchSemanticsNode().config
                assertEquals(
                    expectedStateDescription,
                    semanticsConfig.getOrNull(SemanticsProperties.StateDescription),
                )
                assertNull(
                    "StargateChevronStrip must remain non-interactive telemetry indicator",
                    semanticsConfig.getOrNull(SemanticsActions.OnClick),
                )

                composeRule.onNodeWithTag("stargate_chevron_readout")
                    .assertIsDisplayed()
                    .assertTextEquals(expectedReadout)
            }
        }
    }

    @Test
    fun stargateChevronStrip_animatesUnderExpressiveMotionAndSnapsImmediatelyWhenCollapsed() {
        val expressiveMotion = MotionResolver.resolve(
            motionProfile = MotionProfile.EXPRESSIVE,
            reducedMotion = false,
            powerOrThermalSuspended = false,
            expressiveAllowed = true,
        )
        assertTrue(expressiveMotion.isExpressiveActive)
        assertFalse(expressiveMotion.isMotionCollapsed)

        val collapsedMotion = MotionResolver.collapsedFor(MotionProfile.EXPRESSIVE)
        assertTrue(collapsedMotion.isMotionCollapsed)

        var activeMotion by mutableStateOf(expressiveMotion)
        var activeSector by mutableStateOf(StargateChevronSector.COMMS)
        var latestProgress by mutableStateOf<List<Float>>(emptyList())

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = CanonicalLayoutPacks.STARGATE) {
                CompositionLocalProvider(LocalLinkpointMotion provides activeMotion) {
                    StargateChevronStrip(
                        activeSector = activeSector,
                        destinationLabel = "More",
                        modifier = Modifier
                            .width(240.dp)
                            .height(10.dp),
                        onEngagementSnapshot = { latestProgress = it },
                    )
                }
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertEquals(7, latestProgress.size)
        assertEquals(1f, latestProgress[0], 0.001f)
        assertEquals(0f, latestProgress[6], 0.001f)

        // Under EXPRESSIVE motion, switching to COMMAND animates smoothly rather than snapping at t=0.
        composeRule.runOnUiThread { activeSector = StargateChevronSector.COMMAND }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(48L)
        composeRule.waitForIdle()
        assertTrue(
            "Expected expressive spring animation to be in flight at 48ms (was ${latestProgress[6]})",
            latestProgress[6] in 0.001f..0.99f,
        )

        composeRule.mainClock.advanceTimeBy(1_000L)
        composeRule.waitForIdle()
        assertEquals(1f, latestProgress[6], 0.01f)
        assertEquals(0.65f, latestProgress[0], 0.01f)

        // Under collapsed motion (reduced-motion / power saver / thermal throttle), target state snaps immediately.
        composeRule.runOnUiThread {
            activeMotion = collapsedMotion
            activeSector = StargateChevronSector.CARTOGRAPHY
        }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.waitForIdle()
        assertEquals(1f, latestProgress[2], 0.001f)
        assertEquals(0.65f, latestProgress[0], 0.001f)
        assertEquals(0.65f, latestProgress[1], 0.001f)
        assertEquals(0f, latestProgress[6], 0.001f)
    }
}
