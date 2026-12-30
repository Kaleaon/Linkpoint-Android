package app.linkpoint.viewer.ui

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.diagnostics.RenderMetadataOverlayGroup
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests for the Render Metadata overlay suite across
 * [QuickPrefsDrawer] and [DeveloperSettingsScreen].
 */
@RunWith(RobolectricTestRunner::class)
class RenderMetadataOverlayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun quickPrefsDrawerTogglesRenderMetadataOverlaysShowsRangeSliderAndClearsOverlays() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        val previousDevMode = host.developerModeEnabled.value
        host.clearDiagnosticOverlays()
        host.setDeveloperModeEnabled(true)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    QuickPrefsDrawer(
                        host = host,
                        onClose = {},
                    )
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("quick_prefs_accordion_beacons").performScrollTo().performClick()
            composeRule.waitForIdle()

            // Range slider is hidden while no Render Metadata overlay is active.
            composeRule.onNodeWithTag("quick_prefs_render_metadata_range_slider").assertDoesNotExist()

            // Toggle Bounding Boxes chip on and verify >= 48dp touch target.
            val bboxChip = composeRule.onNodeWithTag("quick_prefs_render_metadata_bounding_boxes")
            val _ = bboxChip.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = bboxChip.performClick()
            composeRule.waitForIdle()
            assertTrue(host.renderDebugFilter.value.isRenderMetadataEnabled(RenderMetadataOverlay.BOUNDING_BOXES))

            // Toggle LOD Info chip on as well.
            val lodChip = composeRule.onNodeWithTag("quick_prefs_render_metadata_lod_info")
            val _ = lodChip.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = lodChip.performClick()
            composeRule.waitForIdle()
            assertTrue(host.renderDebugFilter.value.isRenderMetadataEnabled(RenderMetadataOverlay.LOD_INFO))

            // Metadata Range slider appears once at least one Render Metadata flag is active.
            val _ = composeRule.onNodeWithTag("quick_prefs_render_metadata_range_slider")
                .performScrollTo()
                .assertIsDisplayed()

            // Clear Overlays resets all active Render Metadata flags.
            val clearChip = composeRule.onNodeWithTag("quick_prefs_clear_overlays")
            val _ = clearChip.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = clearChip.performClick()
            composeRule.waitForIdle()

            assertFalse(host.renderDebugFilter.value.hasActiveRenderMetadataOverlays)
            assertFalse(host.renderDebugFilter.value.hasActiveDiagnosticOverlays)
            composeRule.onNodeWithTag("quick_prefs_render_metadata_range_slider").assertDoesNotExist()

            // Turning Developer Mode off hides the Render Metadata section.
            host.setDeveloperModeEnabled(false)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("quick_prefs_render_metadata_bounding_boxes").assertDoesNotExist()
        } finally {
            host.clearDiagnosticOverlays()
            host.setDeveloperModeEnabled(previousDevMode)
        }
    }

    @Test
    fun developerSettingsExposesGroupedRenderMetadataTogglesAndRangeSlider() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.clearDiagnosticOverlays()
        host.setRenderMetadataRangeMeters(RenderDebugFilter.DEFAULT_RENDER_METADATA_RANGE_METERS)
        try {
            composeRule.setContent {
                LinkpointTheme(palette = Palettes.byKey("ink")) {
                    DeveloperSettingsScreen(host = host)
                }
            }
            composeRule.waitForIdle()

            val _ = composeRule.onNode(hasScrollToKeyAction())
                .performScrollToKey("dev_settings_render_metadata_panel")
            composeRule.waitForIdle()

            val _ = composeRule.onNodeWithTag("dev_settings_render_metadata_panel").assertIsDisplayed()
            for (group in RenderMetadataOverlayGroup.entries) {
                val _ = composeRule.onNodeWithTag("dev_settings_render_metadata_group_${group.name.lowercase()}")
                    .assertExists()
            }

            val probeToggle = composeRule.onNodeWithTag("dev_settings_render_metadata_reflection_probes_toggle")
            val _ = probeToggle.performClick()
            composeRule.waitForIdle()
            assertTrue(host.renderDebugFilter.value.isRenderMetadataEnabled(RenderMetadataOverlay.REFLECTION_PROBES))
            assertTrue(host.renderDebugFilter.value.showReflectionProbes)

            val _ = composeRule.onNodeWithTag("dev_settings_render_metadata_range_slider").assertExists()
            val _ = composeRule.onNodeWithTag("dev_settings_render_metadata_clear_button").performClick()
            composeRule.waitForIdle()
            assertFalse(host.renderDebugFilter.value.hasActiveRenderMetadataOverlays)
            assertFalse(host.renderDebugFilter.value.showReflectionProbes)
        } finally {
            host.clearDiagnosticOverlays()
        }
    }
}
