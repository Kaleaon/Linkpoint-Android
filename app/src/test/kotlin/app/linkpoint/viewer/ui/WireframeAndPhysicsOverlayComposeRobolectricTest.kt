package app.linkpoint.viewer.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.ObjectUpdatesCompactLegendPill
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Compose Robolectric tests for Wireframe Mode and Physics Shapes overlay controls
 * across [QuickPrefsDrawer] and [DeveloperSettingsScreen].
 */
@RunWith(RobolectricTestRunner::class)
class WireframeAndPhysicsOverlayComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun quickPrefsDrawerTogglesWireframeAndPhysicsShapesShowsLegendAndClearsOverlays() {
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

            // Legend and Physics Range slider are hidden while Physics Shapes is off.
            composeRule.onNodeWithTag("quick_prefs_physics_legend").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_physics_range_slider").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_object_updates_legend").assertDoesNotExist()

            // Toggle Wireframe Mode on and verify >= 48dp touch target.
            val wireframeNode = composeRule.onNodeWithTag("quick_prefs_wireframe_mode")
            val _ = wireframeNode.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = wireframeNode.performClick()
            composeRule.waitForIdle()
            assertTrue(host.renderDebugFilter.value.showWireframe)

            // Toggle Physics Shapes on and verify legend + Physics Range slider appear.
            val physicsNode = composeRule.onNodeWithTag("quick_prefs_physics_shapes")
            val _ = physicsNode.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = physicsNode.performClick()
            composeRule.waitForIdle()
            assertTrue(host.renderDebugFilter.value.showPhysicsShapes)

            val _ = composeRule.onNodeWithTag("quick_prefs_physics_legend").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("physics_legend_prim").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("physics_legend_convex_hull").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("physics_legend_none").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("quick_prefs_physics_range_slider").performScrollTo().assertIsDisplayed()

            // Toggle Show Object Updates on and verify inline 4-swatch legend appears.
            val objectUpdatesNode = composeRule.onNodeWithTag("quick_prefs_show_object_updates")
            val _ = objectUpdatesNode.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = objectUpdatesNode.performClick()
            composeRule.waitForIdle()
            assertTrue(host.renderDebugFilter.value.showObjectUpdates)

            val _ = composeRule.onNodeWithTag("quick_prefs_object_updates_legend").performScrollTo().assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("object_updates_legend_terse").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("object_updates_legend_full").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("object_updates_legend_kill").assertIsDisplayed()
            val _ = composeRule.onNodeWithTag("object_updates_legend_material").assertIsDisplayed()

            // Clear Overlays resets Wireframe Mode, Physics Shapes, and Show Object Updates.
            val clearNode = composeRule.onNodeWithTag("quick_prefs_clear_overlays")
            val _ = clearNode.performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
            val _ = clearNode.performClick()
            composeRule.waitForIdle()

            assertFalse(host.renderDebugFilter.value.showWireframe)
            assertFalse(host.renderDebugFilter.value.showPhysicsShapes)
            assertFalse(host.renderDebugFilter.value.showObjectUpdates)
            assertFalse(host.renderDebugFilter.value.hasActiveDiagnosticOverlays)
            composeRule.onNodeWithTag("quick_prefs_physics_legend").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_object_updates_legend").assertDoesNotExist()

            // Turning Developer Mode off hides Wireframe, Physics, and Object Updates controls.
            host.setDeveloperModeEnabled(false)
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("quick_prefs_accordion_beacons").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_wireframe_mode").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_physics_shapes").assertDoesNotExist()
            composeRule.onNodeWithTag("quick_prefs_show_object_updates").assertDoesNotExist()
        } finally {
            host.clearDiagnosticOverlays()
            host.setDeveloperModeEnabled(previousDevMode)
        }
    }

    @Test
    fun developerSettingsExposesWireframePhysicsTogglesLegendAndRangeOpacityControls() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.clearDiagnosticOverlays()
        host.setPhysicsOverlayRangeMeters(RenderDebugFilter.DEFAULT_PHYSICS_OVERLAY_RANGE_METERS)
        host.setPhysicsOverlayOpacity(RenderDebugFilter.DEFAULT_PHYSICS_OVERLAY_OPACITY)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                DeveloperSettingsScreen(host = host)
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNode(hasScrollToKeyAction())
            .performScrollToKey("dev_settings_beacons_panel")
        composeRule.waitForIdle()

        val wireframeNode = composeRule.onNodeWithTag("dev_settings_wireframe_mode_toggle")
        val _ = wireframeNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = wireframeNode.performClick()
        composeRule.waitForIdle()
        assertTrue(host.renderDebugFilter.value.showWireframe)

        val physicsNode = composeRule.onNodeWithTag("dev_settings_physics_shapes_toggle")
        val _ = physicsNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = physicsNode.performClick()
        composeRule.waitForIdle()
        assertTrue(host.renderDebugFilter.value.showPhysicsShapes)

        val _ = composeRule.onNodeWithTag("dev_settings_physics_legend").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("dev_settings_physics_range_slider").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("dev_settings_physics_opacity_slider").assertIsDisplayed()

        // Show Object Updates toggle and inline legend.
        composeRule.onNodeWithTag("dev_settings_object_updates_legend").assertDoesNotExist()
        val objectUpdatesNode = composeRule.onNodeWithTag("dev_settings_show_object_updates_toggle")
        val _ = objectUpdatesNode.assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        val _ = objectUpdatesNode.performClick()
        composeRule.waitForIdle()
        assertTrue(host.renderDebugFilter.value.showObjectUpdates)
        val _ = composeRule.onNodeWithTag("dev_settings_object_updates_legend").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_updates_legend_terse").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_updates_legend_full").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_updates_legend_kill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("object_updates_legend_material").assertIsDisplayed()

        // Host range & opacity clamping behavior.
        host.setPhysicsOverlayRangeMeters(999f)
        assertEquals(RenderDebugFilter.MAX_PHYSICS_OVERLAY_RANGE_METERS, host.renderDebugFilter.value.physicsOverlayRangeMeters, 0.001f)
        host.setPhysicsOverlayOpacity(0.01f)
        assertEquals(RenderDebugFilter.MIN_PHYSICS_OVERLAY_OPACITY, host.renderDebugFilter.value.physicsOverlayOpacity, 0.001f)

        val clearButton = composeRule.onNodeWithTag("dev_settings_clear_overlays_button")
        val _ = clearButton.assertHeightIsAtLeast(48.dp)
        val _ = clearButton.performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()

        assertFalse(host.renderDebugFilter.value.showWireframe)
        assertFalse(host.renderDebugFilter.value.showPhysicsShapes)
        assertFalse(host.renderDebugFilter.value.showObjectUpdates)
        assertFalse(host.renderDebugFilter.value.hasActiveDiagnosticOverlays)
        composeRule.onNodeWithTag("dev_settings_object_updates_legend").assertDoesNotExist()
    }

    @Test
    fun compactHudObjectUpdatesLegendPillDisplaysAllFourSwatches() {
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("ink")) {
                ObjectUpdatesCompactLegendPill(
                    modifier = Modifier.testTag("world_object_updates_legend_pill"),
                )
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_object_updates_legend_pill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_object_updates_pill_terse").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_object_updates_pill_full").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_object_updates_pill_kill").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_object_updates_pill_material").assertIsDisplayed()
    }
}
