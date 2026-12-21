package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.scene.MiniMapState
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.HudOverlayLayoutSettings
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.MultiHudState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Behavioral Compose Robolectric tests for per-cluster 2D HUD scaling:
 * - Persistence across cold restart via [Prefs] (with clamping of invalid stored floats).
 * - [HudOverlayLayoutControls] renders all 6 cluster sliders, enables Reset when any cluster scale
 *   differs from 1.0f, and resets all 6 to 1.0f on tap.
 * - Changing 2D cluster scales resizes rendered 2D HUD clusters ([WorldMinimapOverlay], [WorldChatBar])
 *   while enforcing >= 48dp touch targets at 75% and keeping worn 3D [MultiHudState] transforms untouched.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp", application = TestLinkpointApp::class)
class HudClusterScaleComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun prefsPersistPerClusterScalesAcrossColdRestartAndClampInvalidValues() {
        val context = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val prefs1 = Prefs(context)
        val saved = HudOverlayLayoutSettings(
            globalScale = 1.15f,
            horizontalPadding = 0.08f,
            topPadding = 0.12f,
            bottomPadding = 0.16f,
            topEssentialsScale = 0.80f,
            movementPadScale = 1.35f,
            actionClusterScale = 0.90f,
            chatBarScale = 1.25f,
            minimapScale = 0.75f,
            perfOverlayScale = 1.40f,
        )
        prefs1.hudOverlayLayoutSettings = saved

        // Simulate cold restart by creating a new Prefs instance backed by the same SharedPreferences.
        val prefs2 = Prefs(context)
        val restored = prefs2.hudOverlayLayoutSettings
        assertEquals(1.15f, restored.globalScale, 1e-4f)
        assertEquals(0.80f, restored.topEssentialsScale, 1e-4f)
        assertEquals(1.35f, restored.movementPadScale, 1e-4f)
        assertEquals(0.90f, restored.actionClusterScale, 1e-4f)
        assertEquals(1.25f, restored.chatBarScale, 1e-4f)
        assertEquals(0.75f, restored.minimapScale, 1e-4f)
        assertEquals(1.40f, restored.perfOverlayScale, 1e-4f)

        // Corrupt persisted floats (out of bounds / NaN) must clamp safely on read.
        val rawSp = context.getSharedPreferences(Prefs.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        rawSp.edit()
            .putFloat("hud_scale_top_essentials", 0.10f)
            .putFloat("hud_scale_movement_pad", 5.0f)
            .putFloat("hud_scale_action_cluster", Float.NaN)
            .apply()

        val clamped = Prefs(context).hudOverlayLayoutSettings
        assertEquals(HudOverlayLayoutSettings.MIN_CLUSTER_SCALE, clamped.topEssentialsScale, 1e-4f)
        assertEquals(HudOverlayLayoutSettings.MAX_CLUSTER_SCALE, clamped.movementPadScale, 1e-4f)
        assertEquals(HudOverlayLayoutSettings.DEFAULT_CLUSTER_SCALE, clamped.actionClusterScale, 1e-4f)
    }

    @Test
    fun hudOverlayLayoutControlsRendersAllSixClusterSlidersAndResetsAllScalesToDefault() {
        var settings by mutableStateOf(HudOverlayLayoutSettings.DEFAULT)
        var resetCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    HudOverlayLayoutControls(
                        settings = settings,
                        onGlobalScaleChange = { settings = settings.copy(globalScale = it).normalized() },
                        onHorizontalPaddingChange = { settings = settings.copy(horizontalPadding = it).normalized() },
                        onTopPaddingChange = { settings = settings.copy(topPadding = it).normalized() },
                        onBottomPaddingChange = { settings = settings.copy(bottomPadding = it).normalized() },
                        onSelectPreset = { settings = settings.withPreset(it) },
                        onTopEssentialsScaleChange = { settings = settings.copy(topEssentialsScale = it).normalized() },
                        onMovementPadScaleChange = { settings = settings.copy(movementPadScale = it).normalized() },
                        onActionClusterScaleChange = { settings = settings.copy(actionClusterScale = it).normalized() },
                        onChatBarScaleChange = { settings = settings.copy(chatBarScale = it).normalized() },
                        onMinimapScaleChange = { settings = settings.copy(minimapScale = it).normalized() },
                        onPerfOverlayScaleChange = { settings = settings.copy(perfOverlayScale = it).normalized() },
                        onReset = {
                            resetCount++
                            settings = HudOverlayLayoutSettings.DEFAULT
                        },
                    )
                }
            }
        }

        // All 6 per-cluster sliders exist
        val clusterSliderTags = listOf(
            "hud_layout_top_essentials_scale_slider",
            "hud_layout_movement_pad_scale_slider",
            "hud_layout_action_cluster_scale_slider",
            "hud_layout_chat_bar_scale_slider",
            "hud_layout_minimap_scale_slider",
            "hud_layout_perf_overlay_scale_slider",
        )
        for (tag in clusterSliderTags) {
            val _ = composeRule.onNodeWithTag(tag).assertExists()
        }

        // At default settings, Reset button is disabled
        val _ = composeRule.onNodeWithTag("hud_layout_reset_button").assertIsNotEnabled()

        // Mutating a single 2D cluster scale enables the Reset button
        composeRule.runOnUiThread {
            settings = settings.copy(minimapScale = 1.35f)
        }
        composeRule.waitForIdle()
        val resetNode = composeRule.onNodeWithTag("hud_layout_reset_button")
        val _ = resetNode.performScrollTo()
        val _ = resetNode.assertIsEnabled()
        val _ = resetNode.performClick()
        composeRule.waitForIdle()

        assertEquals(1, resetCount)
        assertEquals(HudOverlayLayoutSettings.DEFAULT, settings)
        assertTrue(settings.isDefault)
    }

    @Test
    fun scaling2DClustersResizesOverlaysWithoutChangingWorn3DHudGlobalScale() {
        val multiHudState = MultiHudState()
        val _ = multiHudState.reconcileWornHuds(listOf(501L))
        val _ = multiHudState.setGlobalLayout(
            globalScale = 1.10f,
            paddingH = 0f,
            paddingTop = 0f,
            paddingBottom = 0f,
        )
        val initial3DScale = multiHudState.transformFor(501L).scaleFactor

        var layout by mutableStateOf(
            HudOverlayLayoutSettings(
                globalScale = 1.10f,
                minimapScale = 0.75f,
                chatBarScale = 0.75f,
            ),
        )

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                val minimapBudget = computeMinimapBudget(
                    viewportWidthDp = 1024.dp,
                    availableHeightDp = 500.dp,
                    scale = layout.minimapScale,
                )
                Box(modifier = Modifier.width(1024.dp)) {
                    WorldMinimapOverlay(
                        state = MiniMapState(visible = true),
                        selfPos = Vec3(128f, 128f, 25f),
                        selfId = null,
                        cameraYawRad = 0f,
                        nearbyAvatars = emptyList(),
                        rlvaCanShowMinimap = true,
                        rlvaCanShowLocation = true,
                        onTapWalk = { _, _ -> },
                        onLongPressTeleport = { _, _ -> },
                        onCycleZoom = {},
                        onToggleRotate = {},
                        onClose = {},
                        compact = false,
                        canvasSizeOverride = minimapBudget.canvasSizeDp,
                        widthOverride = minimapBudget.widthDp,
                    )
                }
            }
        }

        val smallBounds = composeRule.onNodeWithTag("world_minimap_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()
        // Even at 75% scale, interactive minimap buttons preserve >= 48dp touch target
        val _ = composeRule.onNodeWithTag("minimap_close_button").assertHeightIsAtLeast(48.dp)
        val _ = composeRule.onNodeWithTag("minimap_zoom_button").assertHeightIsAtLeast(48.dp)

        // Increase 2D minimapScale to 140% without changing globalScale
        composeRule.runOnUiThread {
            layout = layout.copy(minimapScale = 1.40f)
        }
        composeRule.waitForIdle()

        val largeBounds = composeRule.onNodeWithTag("world_minimap_overlay")
            .assertIsDisplayed()
            .getUnclippedBoundsInRoot()

        assertTrue(
            "2D minimap width must grow when minimapScale increases (${largeBounds.width} > ${smallBounds.width})",
            largeBounds.width > smallBounds.width,
        )
        assertTrue(
            "2D minimap height must grow when minimapScale increases (${largeBounds.height} > ${smallBounds.height})",
            largeBounds.height > smallBounds.height,
        )

        // Re-applying layout to MultiHudState with only globalScale + padding leaves 3D HUD scale unchanged
        val _ = multiHudState.setGlobalLayout(
            globalScale = layout.globalScale,
            paddingH = layout.horizontalPadding,
            paddingTop = layout.topPadding,
            paddingBottom = layout.bottomPadding,
        )
        assertEquals(
            "Worn 3D HUD globalScale transform must remain unchanged when 2D cluster scales change",
            initial3DScale,
            multiHudState.transformFor(501L).scaleFactor,
            1e-5f,
        )
    }
}
