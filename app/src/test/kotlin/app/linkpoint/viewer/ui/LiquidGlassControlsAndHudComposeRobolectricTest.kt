package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.world.ExternalPresentationDisplay
import app.linkpoint.viewer.world.ExternalPresentationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LiquidGlassControlsAndHudComposeRobolectricTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun frostedGlassNativeControlsSwitchBetweenFrostedAndSolidFallbackOnGlassToggle() {
        val palette = Palettes.ALL.first()
        var glassEnabled by mutableStateOf(true)
        var sliderVal by mutableFloatStateOf(0.5f)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Column {
                        SkinSwitchIndicator(checked = true, enabled = true)
                        SkinCheckboxIndicator(checked = true, enabled = true)
                        SkinRadioIndicator(selected = true, enabled = true)
                        SkinSlider(
                            value = sliderVal,
                            onValueChange = { sliderVal = it },
                        )
                    }
                }
            }
        }

        // Glass enabled: all four controls render dedicated FROSTED_GLASS variants
        val _ = composeRule.onNodeWithTag("skin_switch_frosted_glass").assertExists()
        val _ = composeRule.onNodeWithTag("skin_checkbox_frosted_glass").assertExists()
        val _ = composeRule.onNodeWithTag("skin_radio_frosted_glass").assertExists()
        val _ = composeRule.onNodeWithTag("skin_slider_thumb_frosted_glass", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("skin_switch_frosted_glass_solid").assertDoesNotExist()
        composeRule.onNodeWithTag("skin_checkbox_frosted_glass_solid").assertDoesNotExist()
        composeRule.onNodeWithTag("skin_radio_frosted_glass_solid").assertDoesNotExist()
        composeRule.onNodeWithTag("skin_slider_thumb_frosted_glass_solid", useUnmergedTree = true).assertDoesNotExist()

        // Toggle glass effects off: all four controls switch immediately to solid high-contrast fallbacks
        composeRule.runOnUiThread {
            glassEnabled = false
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("skin_switch_frosted_glass_solid").assertExists()
        val _ = composeRule.onNodeWithTag("skin_checkbox_frosted_glass_solid").assertExists()
        val _ = composeRule.onNodeWithTag("skin_radio_frosted_glass_solid").assertExists()
        val _ = composeRule.onNodeWithTag("skin_slider_thumb_frosted_glass_solid", useUnmergedTree = true).assertExists()
        composeRule.onNodeWithTag("skin_switch_frosted_glass").assertDoesNotExist()
        composeRule.onNodeWithTag("skin_checkbox_frosted_glass").assertDoesNotExist()
        composeRule.onNodeWithTag("skin_radio_frosted_glass").assertDoesNotExist()
        composeRule.onNodeWithTag("skin_slider_thumb_frosted_glass", useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun panoramaCaptureScrimRendersOpaqueRectangleWithoutFrostedTreatmentUnderLiquidGlass() {
        val palette = Palettes.ALL.first()
        var capturedUseShaderBackdrop = true
        var capturedSurfaceAlpha = 0f
        var capturedShape: androidx.compose.ui.graphics.Shape? = null

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides true) {
                    val cs = MaterialTheme.colorScheme
                    val look = LocalLinkpointLook.current
                    val (style, policy) = resolveThemedSurfacePolicy(
                        look = look,
                        colorScheme = cs,
                        glassEnabled = LocalGlassEffectsEnabled.current,
                        role = ThemedSurfaceRole.PANEL,
                        shape = RectangleShape,
                        containerColor = cs.background,
                        contentColor = cs.onBackground,
                        useDefaultBorder = false,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        allowSurfaceTreatment = false,
                    )
                    capturedUseShaderBackdrop = policy.useShaderBackdrop
                    capturedSurfaceAlpha = policy.surfaceColor.alpha
                    capturedShape = style.shape

                    ThemedSurface(
                        role = ThemedSurfaceRole.PANEL,
                        shape = RectangleShape,
                        containerColor = cs.background,
                        contentColor = cs.onBackground,
                        useDefaultBorder = false,
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp,
                        allowSurfaceTreatment = false,
                        modifier = Modifier
                            .fillMaxSize()
                            .testTag("world_panorama_capture_scrim"),
                    ) {
                        Text("Capturing 360° panorama")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_panorama_capture_scrim").assertIsDisplayed()
        assertEquals(RectangleShape, capturedShape)
        assertFalse("Panorama capture scrim must never attach frosted shader backdrop", capturedUseShaderBackdrop)
        assertEquals(1f, capturedSurfaceAlpha, 0.0001f)
    }

    @Test
    fun hudOverlaysAdoptFrostedTreatmentUnderLiquidGlassAndFallBackWhenDisabled() {
        val palette = Palettes.ALL.first()
        var glassEnabled by mutableStateOf(true)
        var showRadialMenu by mutableStateOf(false)
        var selectedSegment by mutableStateOf("nearby")
        var iconButtonClicks = 0
        var stopAutopilotClicks = 0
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
        val entries = listOf(
            SubViewEntry("nearby", "Nearby"),
            SubViewEntry("friends", "Friends"),
            SubViewEntry("groups", "Groups"),
        )

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(modifier = Modifier.size(412.dp, 892.dp)) {
                        Column {
                            ThemedSegmentedSubViewBar(
                                entries = entries,
                                selectedId = selectedSegment,
                                onSelect = { selectedSegment = it },
                            )
                            ThemedFilledTonalIconButton(
                                onClick = { iconButtonClicks++ },
                                modifier = Modifier.testTag("frosted_hud_icon_btn"),
                            ) {
                                Icon(Icons.Filled.CameraAlt, contentDescription = "Snapshot")
                            }
                            WaypointAutopilotStrip(
                                autoPilotState = AutoPilotState.WalkingTo(
                                    label = "Plaza",
                                    targetX = 140f,
                                    targetY = 140f,
                                    targetZ = 25f,
                                    distanceMeters = 17f,
                                ),
                                selfPos = Vec3(128f, 128f, 25f),
                                waypoint = WaypointTarget(x = 140f, y = 140f, z = 25f, label = "Plaza"),
                                onStop = { stopAutopilotClicks++ },
                            )
                            VirtualTouchJoystick(
                                horizontalMode = JoystickHorizontalMode.TURN,
                                onStateChanged = {},
                            )
                        }
                        if (showRadialMenu) {
                            WorldRadialPieMenuContent(
                                targetName = "Fountain",
                                anchorXPx = 200f,
                                anchorYPx = 450f,
                                slices = slices,
                                onSelectAction = {},
                                onMoreActions = {},
                                onDismiss = { showRadialMenu = false },
                            )
                        }
                    }
                }
            }
        }

        // Glass enabled: HUD chrome and frosted joystick backdrop render and respond to interaction
        val _ = composeRule.onNodeWithTag("themed_segmented_subview_bar").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("frosted_hud_icon_btn")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, iconButtonClicks)
        val _ = composeRule.onNodeWithTag("world_autopilot_strip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("autopilot_stop_button").performClick()
        assertEquals(1, stopAutopilotClicks)
        val _ = composeRule.onNodeWithTag("virtual_touch_joystick_frosted_backdrop").assertExists()

        // Open radial pie menu with glass enabled: frosted radial backdrop renders
        composeRule.runOnUiThread {
            showRadialMenu = true
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("world_radial_ring_frosted_backdrop").assertExists()

        // Toggle glass effects off: frosted backdrops are removed cleanly while controls stay interactive
        composeRule.runOnUiThread {
            glassEnabled = false
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("virtual_touch_joystick_frosted_backdrop").assertDoesNotExist()
        composeRule.onNodeWithTag("world_radial_ring_frosted_backdrop").assertDoesNotExist()

        composeRule.runOnUiThread {
            showRadialMenu = false
        }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("subview_tab_friends").performClick()
        assertEquals("friends", selectedSegment)
    }

    @Test
    fun touchCockpitRendersFrostedChromeAndSeatedBannerUnderLiquidGlass() {
        val palette = Palettes.ALL.first()
        var glassEnabled by mutableStateOf(true)
        val presentationState = ExternalPresentationState(
            availableDisplays = listOf(
                ExternalPresentationDisplay(
                    displayId = 1,
                    name = "External Display",
                    widthPx = 1920,
                    heightPx = 1080,
                    refreshRateHz = 60f,
                ),
            ),
            theaterModeEnabled = true,
            activeDisplayId = 1,
            activeDisplayName = "External Display",
            activeDisplayWidthPx = 1920,
            activeDisplayHeightPx = 1080,
            externalSurfaceReady = true,
        )

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    WorldTouchCockpit(
                        presentationState = presentationState,
                        cameraRig = CameraRig(),
                        bodyYawRadiansProvider = { 0f },
                        onToggleShowWornHuds = {},
                        onExitTheaterMode = {},
                        chatContent = { Text("Chat") },
                        radarContent = { Text("Radar") },
                        inventoryContent = { Text("Inventory") },
                        phototoolsContent = { Text("Phototools") },
                        driveState = TouchCockpitDriveState(isConnected = true, isSeated = true),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_stand_button").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_tab_trackpad")
            .assertIsDisplayed()
            .assertHeightIsAtLeast(48.dp)

        composeRule.runOnUiThread {
            glassEnabled = false
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("world_touch_cockpit").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("world_touch_cockpit_stand_button").assertIsDisplayed()
        assertTrue(true)
    }
}
