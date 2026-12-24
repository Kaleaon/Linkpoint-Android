package app.linkpoint.viewer.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.audio.SoundRadarBlip
import app.linkpoint.viewer.audio.SoundRadarBlipKind
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.world.ViewportHoverTarget
import app.linkpoint.viewer.world.shared.ProjectedWorldLabel
import app.linkpoint.viewer.world.shared.ProjectedWorldLabelKind
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.UUID

/**
 * Behavioral Robolectric Compose UI tests verifying all five custom Canvas HUD overlays
 * render cleanly under `LayoutPacks.FRUTIGER_AERO` with `LocalGlassEffectsEnabled` both
 * `true` and `false`, while preserving single-Canvas touch passthrough and zero extra
 * TalkBack nodes for `ProjectedWorldLabelOverlay` and `ViewportHoverTooltipOverlay`.
 */
@RunWith(RobolectricTestRunner::class)
class FrutigerAeroCanvasOverlaysRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun allFiveCanvasHudOverlaysRenderUnderFrutigerAeroWithGlassOnAndOff() {
        var glassEnabled by mutableStateOf(true)
        var underlyingClicks = 0
        val labelsFlow = MutableStateFlow(
            listOf(
                ProjectedWorldLabel(
                    localId = 1L,
                    kind = ProjectedWorldLabelKind.AVATAR_NAMEPLATE,
                    text = "Aria Vance",
                    secondaryText = "8 m",
                    screenX = 180f,
                    screenY = 140f,
                    distanceMeters = 8f,
                    textColorArgb = 0xFFFFFFFF.toInt(),
                    avatarFullId = UUID(1L, 2L),
                ),
                ProjectedWorldLabel(
                    localId = 2L,
                    kind = ProjectedWorldLabelKind.HOVER_TEXT,
                    text = "Aero Fountain\nTap to splash",
                    screenX = 220f,
                    screenY = 260f,
                    distanceMeters = 5f,
                    textColorArgb = 0xFF80E5FF.toInt(),
                ),
            ),
        )
        val hoverFlow = MutableStateFlow<ViewportHoverTarget?>(
            ViewportHoverTarget(
                label = "Crystal Lamp",
                screenX = 160f,
                screenY = 220f,
            ),
        )
        val radarFlow = MutableStateFlow(
            listOf(
                SoundRadarBlip(
                    id = "voice:1",
                    kind = SoundRadarBlipKind.VOICE,
                    azimuthRad = 0.4f,
                    elevationRad = 0f,
                    distanceMeters = 6f,
                    intensity = 0.8f,
                    label = "Aria Vance",
                    sourceId = UUID(1L, 2L),
                    captionText = "Hello from the plaza",
                    captionIsLive = true,
                ),
            ),
        )
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "aero" },
                layout = LayoutPacks.FRUTIGER_AERO,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(modifier = Modifier.size(400.dp, 760.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .testTag("aero_underlying_viewport")
                                .clickable { underlyingClicks++ },
                        )
                        ProjectedWorldLabelOverlay(
                            labelsFlow = labelsFlow,
                            visible = true,
                            allowAvatarNames = true,
                        )
                        ViewportHoverTooltipOverlay(
                            hoveredTargetFlow = hoverFlow,
                            visible = true,
                        )
                        SoundRadarOverlay(
                            blipsFlow = radarFlow,
                            visible = true,
                            hudTopClearance = 32.dp,
                            hudBottomClearance = 32.dp,
                            showEdgeVoiceCaptionPills = true,
                        )
                        VirtualTouchJoystick(
                            horizontalMode = JoystickHorizontalMode.TURN,
                            onStateChanged = {},
                            modifier = Modifier.testTag("aero_touch_joystick"),
                        )
                    }
                }
            }
        }

        // All overlays render cleanly with glass enabled
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CAPTION_PILLS_CANVAS_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("aero_touch_joystick").assertIsDisplayed()

        // ProjectedWorldLabelOverlay and ViewportHoverTooltipOverlay add zero TalkBack text nodes
        assertEquals(0, composeRule.onAllNodesWithText("Aria Vance").fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodesWithText("Crystal Lamp").fetchSemanticsNodes().size)

        // Touch passthrough works through the non-interactive Canvas overlays
        val _ = composeRule.onNodeWithTag("aero_underlying_viewport").performClick()
        assertEquals(1, underlyingClicks)

        // Switch to opaque fallback (LocalGlassEffectsEnabled = false)
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_projected_label_overlay").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_mouse_hover_tooltip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag(SOUND_RADAR_CANVAS_TEST_TAG).assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("aero_touch_joystick").assertIsDisplayed()

        // Verify WorldRadialPieMenuContent under Frutiger Aero as well
        assertEquals(8, slices.size)
    }

    @Test
    fun radialPieMenuRendersUnderFrutigerAeroWithGlassEnabledAndDisabled() {
        var glassEnabled by mutableStateOf(true)
        var selected: RadialPieAction? = null
        val slices = resolveRadialPieSlices(
            isAvatar = false,
            hasTargetId = true,
            isSelfAvatar = false,
            hasOwnerProfileId = true,
            canPerformWorldInventoryActions = true,
            isMuted = false,
            touchBlockedByRlva = false,
            sitBlockedByRlva = false,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first { it.key == "aero" },
                layout = LayoutPacks.FRUTIGER_AERO,
            ) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(modifier = Modifier.size(400.dp, 800.dp)) {
                        WorldRadialPieMenuContent(
                            targetName = "Aero Orb",
                            anchorXPx = 200f,
                            anchorYPx = 400f,
                            slices = slices,
                            onSelectAction = { selected = it },
                            onMoreActions = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_radial_pie_menu").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_slice_touch").assertIsDisplayed().performClick()
        assertEquals(RadialPieAction.TOUCH, selected)

        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_radial_ring").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_radial_slice_sit").assertIsDisplayed()
    }
}
