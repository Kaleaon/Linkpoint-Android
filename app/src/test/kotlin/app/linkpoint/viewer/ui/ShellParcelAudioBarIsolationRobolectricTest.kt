package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ShellParcelAudioBarIsolationRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun worldFloatingParcelAudioBarSuppressesAndRestoresWithoutShiftingBaselineInsets() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/isolation-test.mp3")

            val baselineInsets = PaddingValues(start = 12.dp, top = 24.dp, end = 16.dp, bottom = 32.dp)
            val baselineTopLeading = ShellTopLeadingClearance.Zero
            val baselineTopCenter = ShellTopCenterClearance.Zero

            var suppressFloating by mutableStateOf(false)
            var observedInsets by mutableStateOf<PaddingValues?>(null)
            var observedTopLeading by mutableStateOf<ShellTopLeadingClearance?>(null)
            var observedTopCenter by mutableStateOf<ShellTopCenterClearance?>(null)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    CompositionLocalProvider(
                        LocalShellOverlayInsets provides baselineInsets,
                        LocalShellTopLeadingClearance provides baselineTopLeading,
                        LocalShellTopCenterClearance provides baselineTopCenter,
                    ) {
                        ShellBodyWithOverlayInsets(
                            host = app.host,
                            destination = NavDestination.WORLD,
                            shellHeight = 915.dp,
                            suppressWorldFloatingOverlays = suppressFloating,
                        ) {
                            observedInsets = LocalShellOverlayInsets.current
                            observedTopLeading = LocalShellTopLeadingClearance.current
                            observedTopCenter = LocalShellTopCenterClearance.current
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .testTag("world_isolation_probe"),
                            )
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
            val unsuppressedTopInset = checkNotNull(observedInsets).calculateTopPadding()
            assertTrue(
                "Visible floating ParcelAudioBar should shift top inset above baseline ($unsuppressedTopInset vs 24.dp)",
                unsuppressedTopInset > baselineInsets.calculateTopPadding(),
            )

            // Activate World isolation suppression.
            composeRule.runOnIdle { suppressFloating = true }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("parcel_audio_bar").assertDoesNotExist()
            val suppressedInsets = checkNotNull(observedInsets)
            assertEquals(baselineInsets.calculateStartPadding(LayoutDirection.Ltr), suppressedInsets.calculateStartPadding(LayoutDirection.Ltr))
            assertEquals(baselineInsets.calculateTopPadding(), suppressedInsets.calculateTopPadding())
            assertEquals(baselineInsets.calculateEndPadding(LayoutDirection.Ltr), suppressedInsets.calculateEndPadding(LayoutDirection.Ltr))
            assertEquals(baselineInsets.calculateBottomPadding(), suppressedInsets.calculateBottomPadding())
            assertEquals(baselineTopLeading, observedTopLeading)
            assertEquals(baselineTopCenter, observedTopCenter)

            // Exit World isolation suppression without switching tabs.
            composeRule.runOnIdle { suppressFloating = false }
            composeRule.waitForIdle()

            composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
            assertTrue(
                "Restored floating ParcelAudioBar should restore its top inset clearance",
                checkNotNull(observedInsets).calculateTopPadding() > baselineInsets.calculateTopPadding(),
            )
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun suppressingWorldParcelAudioBarLeavesTopLeadingAndTopCenterClearancesUnchanged() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/clearance-test.mp3")

            val baselineInsets = PaddingValues(start = 0.dp, top = 0.dp, end = 0.dp, bottom = 0.dp)
            val baselineTopLeading = ShellTopLeadingClearance(heightDp = 52.dp, occupiedWidthDp = 180.dp)
            val baselineTopCenter = ShellTopCenterClearance(
                heightDp = 48.dp,
                occupiedWidthDp = 240.dp,
                contentStartOffsetDp = 16.dp,
                includesTopSafeArea = true,
            )

            var suppressFloating by mutableStateOf(true)
            var observedTopLeading by mutableStateOf<ShellTopLeadingClearance?>(null)
            var observedTopCenter by mutableStateOf<ShellTopCenterClearance?>(null)
            var reportedTopLeading by mutableStateOf<ShellTopLeadingClearance?>(null)
            var reportedTopCenter by mutableStateOf<ShellTopCenterClearance?>(null)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    CompositionLocalProvider(
                        LocalShellOverlayInsets provides baselineInsets,
                        LocalShellTopLeadingClearance provides baselineTopLeading,
                        LocalShellTopCenterClearance provides baselineTopCenter,
                        LocalShellTopLeadingClearanceReporter provides { reportedTopLeading = it },
                        LocalShellTopCenterClearanceReporter provides { reportedTopCenter = it },
                    ) {
                        ShellBodyWithOverlayInsets(
                            host = app.host,
                            destination = NavDestination.WORLD,
                            shellHeight = 915.dp,
                            suppressWorldFloatingOverlays = suppressFloating,
                        ) {
                            observedTopLeading = LocalShellTopLeadingClearance.current
                            observedTopCenter = LocalShellTopCenterClearance.current
                            Box(Modifier.fillMaxSize())
                        }
                    }
                }
            }

            composeRule.waitForIdle()
            composeRule.onNodeWithTag("parcel_audio_bar").assertDoesNotExist()
            assertEquals(baselineTopLeading, observedTopLeading)
            assertEquals(baselineTopCenter, observedTopCenter)

            // Unsuppress then re-suppress to verify DisposableEffect reporters restore baseline clearances.
            composeRule.runOnIdle { suppressFloating = false }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()

            composeRule.runOnIdle { suppressFloating = true }
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("parcel_audio_bar").assertDoesNotExist()
            assertEquals(baselineTopLeading, observedTopLeading)
            assertEquals(baselineTopCenter, observedTopCenter)
            assertEquals(baselineTopLeading, reportedTopLeading)
            assertEquals(baselineTopCenter, reportedTopCenter)
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun nonWorldDestinationsStillRenderParcelAudioBarWhenWorldSuppressionIsTrue() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.onActivityStarted()
        try {
            app.host.parcelAudio.setCustomMusicUrl("https://stream.example.test/non-world-test.mp3")

            var destination by mutableStateOf(NavDestination.CHAT)

            composeRule.setContent {
                LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                    ShellBodyWithOverlayInsets(
                        host = app.host,
                        destination = destination,
                        shellHeight = 915.dp,
                        suppressWorldFloatingOverlays = true,
                    ) {
                        Box(Modifier.fillMaxSize())
                    }
                }
            }

            for (tab in listOf(NavDestination.CHAT, NavDestination.MAP, NavDestination.INVENTORY, NavDestination.MORE)) {
                composeRule.runOnIdle { destination = tab }
                composeRule.waitForIdle()
                composeRule.onNodeWithTag("parcel_audio_bar").assertIsDisplayed()
            }
        } finally {
            app.host.parcelAudio.setCustomMusicUrl("")
            app.host.onActivityStopped()
        }
    }

    @Test
    fun worldScreenReportsSuppressionOnIsolationAndResetsOnInactiveOrDispose() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val fakeEngine = FakeWorldRenderEngine()
        val backendStatus = RenderBackendStatus()
        var mountWorld by mutableStateOf(true)
        var isActive by mutableStateOf(true)
        var latestSuppressed by mutableStateOf<Boolean?>(null)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.LIQUID_GLASS) {
                if (mountWorld) {
                    WorldScreenHudTestHost(
                        host = app.host,
                        selection = fakeEngine to backendStatus,
                        isActive = isActive,
                        onSuppressWorldFloatingOverlaysChanged = { latestSuppressed = it },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        assertEquals(false, latestSuppressed)

        // Enter 2D HUD edit layout mode via host request -> suppresses floating shell overlays.
        composeRule.runOnIdle { app.host.pendingHud2dEditLayoutRequest.value = 1L }
        composeRule.waitForIdle()
        assertEquals(true, latestSuppressed)

        // Becoming inactive (e.g., switching to another tab while parked) resets suppression to false.
        composeRule.runOnIdle { isActive = false }
        composeRule.waitForIdle()
        assertEquals(false, latestSuppressed)

        // Returning active while still in 2D HUD edit layout mode re-reports true.
        composeRule.runOnIdle { isActive = true }
        composeRule.waitForIdle()
        assertEquals(true, latestSuppressed)

        // Leaving composition resets suppression to false via DisposableEffect.
        composeRule.runOnIdle { mountWorld = false }
        composeRule.waitForIdle()
        assertFalse(
            "Disposing WorldScreen must reset suppressWorldFloatingOverlays to false",
            latestSuppressed ?: true,
        )
    }
}
