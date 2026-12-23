package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.viewer.data.Hud2dClusterId
import app.linkpoint.viewer.data.Hud2dClusterPosition
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.OneHandedHudMode
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.ThumbstickPlacement
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Behavioral Robolectric Compose UI and persistence tests for One-Handed Thumb-Arc HUD mode:
 * - [HudOverlayLayoutControls] exposes 48dp+ one-tap chips for Off / Left Thumb / Right Thumb.
 * - [Prefs.hudOverlayLayoutSettings] persists [OneHandedHudMode] without disturbing saved
 *   [HudOverlayLayoutSettings.clusterPositions] or [Prefs.thumbstickPlacement].
 */
@RunWith(RobolectricTestRunner::class)
class OneHandedHudComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun hudOverlayLayoutControlsExposesReachableOneHandedChipsAndUpdatesSelection() {
        var currentSettings by mutableStateOf(HudOverlayLayoutSettings.DEFAULT)
        var lastSelectedMode: OneHandedHudMode? = null

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(390.dp, 844.dp)) {
                    Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                        HudOverlayLayoutControls(
                            settings = currentSettings,
                            onGlobalScaleChange = {},
                            onHorizontalPaddingChange = {},
                            onTopPaddingChange = {},
                            onBottomPaddingChange = {},
                            onSelectPreset = {},
                            onOneHandedModeChange = { mode ->
                                lastSelectedMode = mode
                                currentSettings = currentSettings.withOneHandedMode(mode)
                            },
                            onReset = {},
                        )
                    }
                }
            }
        }

        for (mode in OneHandedHudMode.entries) {
            val tag = "hud_layout_one_handed_${mode.key}"
            val node = composeRule.onNodeWithTag(tag)
            val _ = node.performScrollTo()
            val _ = node.assertIsDisplayed()
            val _ = node.assertWidthIsAtLeast(48.dp)
            val _ = node.assertHeightIsAtLeast(48.dp)
        }

        val _ = composeRule.onNodeWithTag("hud_layout_one_handed_right_thumb").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(OneHandedHudMode.RIGHT_THUMB, lastSelectedMode)
        assertEquals(OneHandedHudMode.RIGHT_THUMB, currentSettings.oneHandedMode)

        val _ = composeRule.onNodeWithTag("hud_layout_one_handed_left_thumb").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(OneHandedHudMode.LEFT_THUMB, lastSelectedMode)
        assertEquals(OneHandedHudMode.LEFT_THUMB, currentSettings.oneHandedMode)

        val _ = composeRule.onNodeWithTag("hud_layout_one_handed_off").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(OneHandedHudMode.OFF, lastSelectedMode)
        assertEquals(OneHandedHudMode.OFF, currentSettings.oneHandedMode)
    }

    @Test
    fun prefsPersistsOneHandedModeAndPreservesClusterPositionsAndThumbstickPlacement() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val prefs = Prefs(context)
        val savedClusters = mapOf(
            Hud2dClusterId.MOVEMENT_PAD to Hud2dClusterPosition(0.20f, 0.78f),
            Hud2dClusterId.ACTION_CLUSTER to Hud2dClusterPosition(0.82f, 0.76f),
        )
        prefs.thumbstickPlacement = ThumbstickPlacement.RIGHT
        prefs.hudOverlayLayoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(
            clusterPositions = savedClusters,
            oneHandedMode = OneHandedHudMode.LEFT_THUMB,
        )

        val reloaded = Prefs(context)
        assertEquals(OneHandedHudMode.LEFT_THUMB, reloaded.hudOverlayLayoutSettings.oneHandedMode)
        assertEquals(savedClusters, reloaded.hudOverlayLayoutSettings.clusterPositions)
        assertEquals(ThumbstickPlacement.RIGHT, reloaded.thumbstickPlacement)

        reloaded.hudOverlayLayoutSettings = reloaded.hudOverlayLayoutSettings.withSwappedOneHandedHand()
        assertEquals(OneHandedHudMode.RIGHT_THUMB, Prefs(context).hudOverlayLayoutSettings.oneHandedMode)
        assertEquals(savedClusters, Prefs(context).hudOverlayLayoutSettings.clusterPositions)
        assertEquals(ThumbstickPlacement.RIGHT, Prefs(context).thumbstickPlacement)

        reloaded.hudOverlayLayoutSettings = reloaded.hudOverlayLayoutSettings.withOneHandedMode(OneHandedHudMode.OFF)
        assertEquals(OneHandedHudMode.OFF, Prefs(context).hudOverlayLayoutSettings.oneHandedMode)
        assertEquals(savedClusters, Prefs(context).hudOverlayLayoutSettings.clusterPositions)
        assertEquals(ThumbstickPlacement.RIGHT, Prefs(context).thumbstickPlacement)
    }

    @Test
    fun hud2dClusterSlotBoxSuspendsCustomPositionsInOneHandedModeAndRestoresWhenOff() {
        val customPositions = mapOf(
            Hud2dClusterId.CHAT_BAR to Hud2dClusterPosition(0.05f, 0.05f),
            Hud2dClusterId.MINIMAP to Hud2dClusterPosition(0.05f, 0.85f),
            Hud2dClusterId.PERF_LAG to Hud2dClusterPosition(0.85f, 0.85f),
        )
        val layoutSettings = HudOverlayLayoutSettings.DEFAULT.copy(clusterPositions = customPositions)
        var suspendCustom by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Box(modifier = Modifier.size(360.dp, 800.dp)) {
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.CHAT_BAR,
                        editMode = false,
                        viewportWidthDp = 360.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = layoutSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.BottomCenter,
                        suspendCustomPositions = suspendCustom,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(200.dp, 48.dp))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.MINIMAP,
                        editMode = false,
                        viewportWidthDp = 360.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = layoutSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopEnd,
                        suspendCustomPositions = suspendCustom,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(120.dp, 120.dp))
                    }
                    Hud2dClusterSlotBox(
                        clusterId = Hud2dClusterId.PERF_LAG,
                        editMode = false,
                        viewportWidthDp = 360.dp,
                        viewportHeightDp = 800.dp,
                        layoutSettings = layoutSettings,
                        thumbstickPlacement = ThumbstickPlacement.LEFT,
                        protectedTopEndBounds = null,
                        defaultAlignment = Alignment.TopStart,
                        suspendCustomPositions = suspendCustom,
                        onCommitPosition = { _, _ -> },
                        onResetClusterPosition = {},
                        onDragGuideChange = {},
                    ) {
                        Box(modifier = Modifier.size(120.dp, 64.dp))
                    }
                }
            }
        }

        composeRule.waitForIdle()
        // While suspended (one-handed active), clusters use their defaultAlignment slots.
        val chatSuspended = composeRule.onNodeWithTag("world_hud_2d_cluster_chat_bar").getUnclippedBoundsInRoot()
        val minimapSuspended = composeRule.onNodeWithTag("world_hud_2d_cluster_minimap").getUnclippedBoundsInRoot()
        val perfSuspended = composeRule.onNodeWithTag("world_hud_2d_cluster_perf_lag").getUnclippedBoundsInRoot()
        assertTrue("CHAT_BAR must anchor at bottom when suspended, got top=${chatSuspended.top}", chatSuspended.top >= 700.dp)
        assertTrue("MINIMAP must anchor at top-end when suspended, got top=${minimapSuspended.top}, left=${minimapSuspended.left}", minimapSuspended.top <= 20.dp && minimapSuspended.left >= 200.dp)
        assertTrue("PERF_LAG must anchor at top-start when suspended, got top=${perfSuspended.top}, left=${perfSuspended.left}", perfSuspended.top <= 20.dp && perfSuspended.left <= 20.dp)

        // Turning off one-handed mode restores saved custom 2D positions immediately without data loss.
        suspendCustom = false
        composeRule.waitForIdle()
        val chatRestored = composeRule.onNodeWithTag("world_hud_2d_cluster_chat_bar").getUnclippedBoundsInRoot()
        val minimapRestored = composeRule.onNodeWithTag("world_hud_2d_cluster_minimap").getUnclippedBoundsInRoot()
        val perfRestored = composeRule.onNodeWithTag("world_hud_2d_cluster_perf_lag").getUnclippedBoundsInRoot()
        assertTrue("CHAT_BAR must restore custom top-left position, got top=${chatRestored.top}", chatRestored.top < 200.dp)
        assertTrue("MINIMAP must restore custom bottom-left position, got top=${minimapRestored.top}, left=${minimapRestored.left}", minimapRestored.top > 500.dp && minimapRestored.left < 120.dp)
        assertTrue("PERF_LAG must restore custom bottom-right position, got top=${perfRestored.top}, left=${perfRestored.left}", perfRestored.top > 500.dp && perfRestored.left > 180.dp)
        assertEquals(customPositions, layoutSettings.clusterPositions)
    }
}
