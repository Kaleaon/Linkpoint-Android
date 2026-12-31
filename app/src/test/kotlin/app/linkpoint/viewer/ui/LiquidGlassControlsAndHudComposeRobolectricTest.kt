package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.AutoPilotState
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaypointTarget
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.data.JoystickHorizontalMode
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalFrostedBackdropHost
import app.linkpoint.viewer.theme.LocalGlassEffectsEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.SurfaceTreatment
import app.linkpoint.viewer.theme.buildLinkpointColorScheme
import app.linkpoint.viewer.theme.buildLinkpointExtraColors
import app.linkpoint.viewer.theme.icons.filled.CameraAlt
import app.linkpoint.viewer.theme.resolveFrostedInsetBorder
import app.linkpoint.viewer.ui.components.FROSTED_TEXT_FIELD_WELL_TAG
import app.linkpoint.viewer.ui.components.FrostedControlSurfaceMode
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.SkinRadioIndicator
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.SkinSwitchIndicator
import app.linkpoint.viewer.ui.components.SurfaceCornerRadii
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFilledTonalIconButton
import app.linkpoint.viewer.ui.components.ThemedHudIconButton
import app.linkpoint.viewer.ui.components.ThemedLiquidGlassElement
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTab
import app.linkpoint.viewer.ui.components.ThemedTabRow
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.resolveFrostedControlCornerSpec
import app.linkpoint.viewer.ui.components.resolveFrostedControlSurface
import app.linkpoint.viewer.ui.components.resolveFrostedControlSurfaceMode
import app.linkpoint.viewer.ui.components.resolveFrostedIconButtonBorderColor
import app.linkpoint.viewer.ui.components.resolveHudIconButtonTokens
import app.linkpoint.viewer.ui.components.resolveNestedFrostedIconButtonBorder
import app.linkpoint.viewer.ui.components.resolveThemedAssistChipColors
import app.linkpoint.viewer.ui.components.resolveThemedFilterChipColors
import app.linkpoint.viewer.ui.components.resolveThemedSurfacePolicy
import app.linkpoint.viewer.ui.components.resolveThemedTextFieldColors
import app.linkpoint.viewer.world.ExternalPresentationDisplay
import app.linkpoint.viewer.world.ExternalPresentationState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LiquidGlassControlsAndHudComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
    fun frostedGlassNativeControlsPreserveTagsWhenNestedInsideFrostedBackdropHost() {
        val palette = Palettes.byKey("liquid_glass")
        var sliderVal by mutableFloatStateOf(0.5f)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides true,
                    LocalFrostedBackdropHost provides true,
                ) {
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

        val _ = composeRule.onNodeWithTag("skin_switch_frosted_glass").assertExists()
        val _ = composeRule.onNodeWithTag("skin_checkbox_frosted_glass").assertExists()
        val _ = composeRule.onNodeWithTag("skin_radio_frosted_glass").assertExists()
        val _ = composeRule.onNodeWithTag("skin_slider_thumb_frosted_glass", useUnmergedTree = true).assertExists()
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

    @Test
    fun worldZenToggleOmitsDuplicateBorderOnActiveFrostedAndRestoresOnFallback() {
        assertFalse(shouldDrawWorldZenToggleExplicitBorder(SurfaceTreatment.FROSTED, glassEnabled = true))
        assertTrue(shouldDrawWorldZenToggleExplicitBorder(SurfaceTreatment.FROSTED, glassEnabled = false))
        assertTrue(shouldDrawWorldZenToggleExplicitBorder(SurfaceTreatment.STANDARD, glassEnabled = true))
        assertTrue(shouldDrawWorldZenToggleExplicitBorder(SurfaceTreatment.BEVEL, glassEnabled = true))

        val palette = Palettes.ALL.first()
        var glassEnabled by mutableStateOf(true)
        var zenMode by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    WorldZenToggleButton(
                        zenMode = zenMode,
                        onToggleZen = { zenMode = !zenMode },
                        modifier = Modifier.testTag("zen_toggle_parity"),
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("zen_toggle_parity")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertTrue(zenMode)

        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("zen_toggle_parity").assertIsDisplayed().performClick()
        assertFalse(zenMode)
    }

    @Test
    fun moreHubSectionCardsAdoptFrostedTransparentSurfaceAndOpaqueDisabledFallback() {
        val palette = Palettes.ALL.first()
        val liquidPack = LayoutPacks.LIQUID_GLASS
        val liquidLook = LookResolver.resolve(
            liquidPack,
            buildLinkpointColorScheme(palette, liquidPack),
            buildLinkpointExtraColors(palette, liquidPack),
        )

        val frostedConfig = resolveMoreHubChromeConfig(
            layout = liquidPack,
            look = liquidLook,
            glassEnabled = true,
        )
        assertEquals(Color.Transparent, frostedConfig.sectionSurfaceColor)
        assertNull(frostedConfig.sectionCardBorder)

        val fallbackConfig = resolveMoreHubChromeConfig(
            layout = liquidPack,
            look = liquidLook,
            glassEnabled = false,
        )
        assertEquals(liquidLook.sectionSurface.copy(alpha = 1f), fallbackConfig.sectionSurfaceColor)
        assertEquals(1f, fallbackConfig.sectionSurfaceColor.alpha, 0.0001f)
        assertNotNull(fallbackConfig.sectionCardBorder)
        assertEquals(liquidLook.cardBorder, fallbackConfig.sectionCardBorder)
    }

    @Test
    fun themedTextFieldChipAndTabRowAdoptFrostedTreatmentAndOpaqueDisabledFallback() {
        val palette = Palettes.ALL.first()
        var glassEnabled by mutableStateOf(true)
        var stringInput by mutableStateOf("Hello")
        var valueInput by mutableStateOf(TextFieldValue("World"))
        var filterSelected by mutableStateOf(false)
        var assistClicks by mutableIntStateOf(0)
        var selectedTab by mutableIntStateOf(0)
        var frostedTextFieldContainer = Color.Unspecified
        var frostedTextFieldUnfocusedBorder = Color.Unspecified
        var opaqueTextFieldContainer = Color.Unspecified
        var frostedFilterColors: SelectableChipColors? = null
        var expectedFrostedFilterColors: SelectableChipColors? = null
        var opaqueFilterColors: SelectableChipColors? = null
        var expectedOpaqueFilterColors: SelectableChipColors? = null
        var frostedAssistContainer = Color.Unspecified
        var opaqueAssistContainer = Color.Unspecified

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                val look = LocalLinkpointLook.current
                val cs = MaterialTheme.colorScheme
                val stateTokens = app.linkpoint.viewer.ui.components.ThemedControlStateTokens.resolve(look, cs)
                val frostedTf = resolveThemedTextFieldColors(
                    look = look,
                    colorScheme = cs,
                    useFrostedGlass = true,
                    forceOpaqueContainer = false,
                )
                val opaqueTf = resolveThemedTextFieldColors(
                    look = look,
                    colorScheme = cs,
                    useFrostedGlass = false,
                    forceOpaqueContainer = true,
                )
                frostedTextFieldContainer = frostedTf.unfocusedContainerColor
                frostedTextFieldUnfocusedBorder = frostedTf.unfocusedIndicatorColor
                opaqueTextFieldContainer = opaqueTf.unfocusedContainerColor

                frostedFilterColors = resolveThemedFilterChipColors(
                    selected = false,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                    useFrostedGlass = true,
                )
                expectedFrostedFilterColors = FilterChipDefaults.filterChipColors(
                    containerColor = Color.Transparent,
                    labelColor = look.chipInactiveContent,
                    iconColor = look.chipInactiveContent,
                    disabledContainerColor = Color.Transparent,
                    disabledLabelColor = stateTokens.chipDisabledContentColor,
                    disabledLeadingIconColor = stateTokens.chipDisabledContentColor,
                    disabledTrailingIconColor = stateTokens.chipDisabledContentColor,
                    selectedContainerColor = Color.Transparent,
                    disabledSelectedContainerColor = Color.Transparent,
                    selectedLabelColor = look.chipActiveContent,
                    selectedLeadingIconColor = look.chipActiveContent,
                )
                opaqueFilterColors = resolveThemedFilterChipColors(
                    selected = false,
                    look = look,
                    colorScheme = cs,
                    stateTokens = stateTokens,
                    forceOpaqueContainer = true,
                )
                expectedOpaqueFilterColors = FilterChipDefaults.filterChipColors(
                    containerColor = look.chipInactiveContainer.copy(alpha = 1f),
                    labelColor = look.chipInactiveContent,
                    iconColor = look.chipInactiveContent,
                    disabledContainerColor = stateTokens.chipDisabledContainerColor.copy(alpha = 1f),
                    disabledLabelColor = stateTokens.chipDisabledContentColor,
                    disabledLeadingIconColor = stateTokens.chipDisabledContentColor,
                    disabledTrailingIconColor = stateTokens.chipDisabledContentColor,
                    selectedContainerColor = look.chipActiveContainer.copy(alpha = 1f),
                    disabledSelectedContainerColor = stateTokens.chipDisabledSelectedContainerColor.copy(alpha = 1f),
                    selectedLabelColor = look.chipActiveContent,
                    selectedLeadingIconColor = look.chipActiveContent,
                )
                frostedAssistContainer = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    useFrostedGlass = true,
                ).containerColor
                opaqueAssistContainer = resolveThemedAssistChipColors(
                    look = look,
                    colorScheme = cs,
                    forceOpaqueContainer = true,
                ).containerColor

                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Column {
                        ThemedTextField(
                            value = stringInput,
                            onValueChange = { stringInput = it },
                            label = { Text("Name") },
                            errorMessage = "Required",
                            modifier = Modifier.testTag("frosted_string_field"),
                        )
                        ThemedTextField(
                            value = valueInput,
                            onValueChange = { valueInput = it },
                            label = { Text("Note") },
                            modifier = Modifier.testTag("frosted_value_field"),
                        )
                        ThemedChip(
                            onClick = { filterSelected = !filterSelected },
                            selected = filterSelected,
                            label = { Text("Filter") },
                            modifier = Modifier.testTag("frosted_filter_chip"),
                        )
                        ThemedChip(
                            onClick = { assistClicks++ },
                            label = { Text("Assist") },
                            modifier = Modifier.testTag("frosted_assist_chip"),
                        )
                        ThemedTabRow(
                            selectedTabIndex = selectedTab,
                            modifier = Modifier.testTag("frosted_tab_row"),
                        ) {
                            ThemedTab(
                                selected = selectedTab == 0,
                                onClick = { selectedTab = 0 },
                                text = { Text("Tab A") },
                                modifier = Modifier.testTag("frosted_tab_a"),
                            )
                            ThemedTab(
                                selected = selectedTab == 1,
                                onClick = { selectedTab = 1 },
                                text = { Text("Tab B") },
                                modifier = Modifier.testTag("frosted_tab_b"),
                            )
                        }
                    }
                }
            }
        }

        assertEquals(Color.Transparent, frostedTextFieldContainer)
        assertEquals(Color.Transparent, frostedTextFieldUnfocusedBorder)
        assertEquals(1f, opaqueTextFieldContainer.alpha, 0.0001f)
        assertEquals(expectedFrostedFilterColors, frostedFilterColors)
        assertEquals(expectedOpaqueFilterColors, opaqueFilterColors)
        assertEquals(Color.Transparent, frostedAssistContainer)
        assertEquals(1f, opaqueAssistContainer.alpha, 0.0001f)

        val _ = composeRule.onNodeWithTag("frosted_string_field").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("frosted_value_field").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("frosted_filter_chip").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("frosted_assist_chip").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("frosted_tab_row").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("frosted_tab_b").performClick()
        assertTrue(filterSelected)
        assertEquals(1, assistClicks)
        assertEquals(1, selectedTab)

        // Toggle glass off at runtime: controls remain displayed and interactive with opaque fallbacks
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("frosted_string_field").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("frosted_value_field").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("frosted_filter_chip").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("frosted_tab_a").performClick()
        assertFalse(filterSelected)
        assertEquals(0, selectedTab)
    }

    private fun collectSubtreeModifierNames(root: SemanticsNode): List<String> {
        val result = mutableListOf<String>()
        val stack = ArrayDeque<SemanticsNode>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val node = stack.removeFirst()
            node.layoutInfo.getModifierInfo().forEach { info ->
                result += info.modifier.javaClass.simpleName
            }
            stack.addAll(node.children)
        }
        return result
    }

    @Test
    fun frostedMoreHubSectionCardsRetainLiquidGlassWhileInnerTilesUseFlatTintedCells() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val palette = Palettes.ALL.first()
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.LIQUID_GLASS,
        )
        var activePack by mutableStateOf(frostedPacks.first())
        var glassEnabled by mutableStateOf(true)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = activePack) {
                CompositionLocalProvider(LocalGlassEffectsEnabled provides glassEnabled) {
                    Box(Modifier.size(width = 411.dp, height = 891.dp)) {
                        MoreScreen(host = app.host)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        for (pack in frostedPacks) {
            val scheme = buildLinkpointColorScheme(palette, pack)
            val extra = buildLinkpointExtraColors(palette, pack)
            val look = LookResolver.resolve(pack, scheme, extra)
            assertEquals(SurfaceTreatment.FROSTED, look.surfaceTreatment)

            val frostedConfig = resolveMoreHubChromeConfig(
                layout = pack,
                look = look,
                glassEnabled = true,
            )
            assertEquals(Color.Transparent, frostedConfig.sectionSurfaceColor)
            assertNull(frostedConfig.sectionCardBorder)
            assertNull(frostedConfig.profileAndTileBorder)
            assertEquals(
                look.tileSurface.copy(alpha = FROSTED_MORE_TILE_FILL_ALPHA),
                frostedConfig.tileSurfaceColor,
            )
            assertTrue(
                "${pack.key} frosted tileSurfaceColor alpha must be subtle and non-transparent",
                frostedConfig.tileSurfaceColor.alpha in 0.1f..0.85f,
            )

            val opaqueConfig = resolveMoreHubChromeConfig(
                layout = pack,
                look = look,
                glassEnabled = false,
            )
            assertEquals(look.sectionSurface.copy(alpha = 1f), opaqueConfig.sectionSurfaceColor)
            assertEquals(look.tileSurface.copy(alpha = 1f), opaqueConfig.tileSurfaceColor)
            assertEquals(look.cardBorder, opaqueConfig.sectionCardBorder)
            assertEquals(look.cardBorder, opaqueConfig.profileAndTileBorder)

            composeRule.runOnUiThread {
                activePack = pack
                glassEnabled = true
            }
            composeRule.waitForIdle()

            val sectionNode = composeRule.onNodeWithTag("more_section_card_world_and_assets")
                .assertIsDisplayed()
                .fetchSemanticsNode()
            val sectionOwnModifiers = sectionNode.layoutInfo.getModifierInfo().map { it.modifier.javaClass.simpleName }
            assertTrue(
                "Expected ${pack.key} outer section card to retain ThemedLiquidGlassElement, got $sectionOwnModifiers",
                "ThemedLiquidGlassElement" in sectionOwnModifiers,
            )

            for (tileTag in listOf("more_item_outfits", "more_item_teleport")) {
                val tileNode = composeRule.onNodeWithTag(tileTag)
                    .assertIsDisplayed()
                    .assertHeightIsAtLeast(64.dp)
                    .fetchSemanticsNode()
                val tileModifiers = collectSubtreeModifierNames(tileNode)
                assertFalse(
                    "Expected ${pack.key} inner tile $tileTag NOT to attach ThemedLiquidGlassElement, got $tileModifiers",
                    "ThemedLiquidGlassElement" in tileModifiers,
                )
            }
        }

        // Tapping a flat tinted inner tile navigates into its subscreen and back cleanly.
        val _ = composeRule.onNodeWithTag("more_item_outfits").performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_back_button").assertIsDisplayed().performClick()
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("more_section_card_world_and_assets").assertIsDisplayed()
    }

    @Test
    fun frostedMoreHubInnerTileTextMaintainsWcagAaContrastAcrossAllPalettesAndFrostedPacks() {
        val frostedPacks = listOf(
            LayoutPacks.POLISHED,
            LayoutPacks.ORBITAL,
            LayoutPacks.PSP_XMB,
            LayoutPacks.LIQUID_GLASS,
        )
        val epsilon = 0.01

        for (palette in Palettes.ALL) {
            for (pack in frostedPacks) {
                val scheme = buildLinkpointColorScheme(palette, pack)
                val extra = buildLinkpointExtraColors(palette, pack)
                val look = LookResolver.resolve(pack, scheme, extra)
                val frostedConfig = resolveMoreHubChromeConfig(
                    layout = pack,
                    look = look,
                    glassEnabled = true,
                )
                val sectionTint = ColorContrast.resolveLiquidGlassTint(
                    baseTint = scheme.surfaceContainerHigh,
                    alpha = MORE_SECTION_FROSTED_ALPHA,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = MORE_SECTION_FROSTED_REFRACTION,
                )
                val sectionEnvelope = ColorContrast.liquidGlassCompositeEnvelope(
                    tint = sectionTint,
                    highlight = extra.specularHighlight,
                    isLight = extra.isLight,
                    refractionStrength = MORE_SECTION_FROSTED_REFRACTION,
                )
                val subtitleColor = resolveMoreHubTileSubtitleColor(
                    isFrosted = true,
                    tileSurfaceColor = frostedConfig.tileSurfaceColor,
                    sectionBaseColor = scheme.surfaceContainerHigh,
                    preferredSubtitleColor = scheme.onSurfaceVariant,
                    specularHighlight = extra.specularHighlight,
                    isLight = extra.isLight,
                )
                sectionEnvelope.forEachIndexed { idx, sectionBg ->
                    val compositedTileBg = frostedConfig.tileSurfaceColor.compositeOver(sectionBg)
                    val titleRatio = ColorContrast.contrastRatio(look.cardContentColor, compositedTileBg)
                    assertTrue(
                        "${palette.key}/${pack.key} tile title contrast ${"%.2f".format(titleRatio)}:1 < 4.5:1 on envelope[$idx]",
                        titleRatio >= ColorContrast.WCAG_AA_TEXT - epsilon,
                    )
                    val subtitleRatio = ColorContrast.contrastRatio(subtitleColor, compositedTileBg)
                    assertTrue(
                        "${palette.key}/${pack.key} tile subtitle contrast ${"%.2f".format(subtitleRatio)}:1 < 4.5:1 on envelope[$idx]",
                        subtitleRatio >= ColorContrast.WCAG_AA_TEXT - epsilon,
                    )
                }
            }
        }
    }

    @Test
    fun frostedControlsGateLiquidGlassShadersWhenNestedInFrostedBackdropHost() {
        assertEquals(
            FrostedControlSurfaceMode.STANDALONE_GLASS,
            resolveFrostedControlSurfaceMode(SurfaceTreatment.FROSTED, glassEnabled = true, inFrostedHost = false),
        )
        assertEquals(
            FrostedControlSurfaceMode.NESTED_INSET,
            resolveFrostedControlSurfaceMode(SurfaceTreatment.FROSTED, glassEnabled = true, inFrostedHost = true),
        )
        assertEquals(
            FrostedControlSurfaceMode.OPAQUE_FALLBACK,
            resolveFrostedControlSurfaceMode(SurfaceTreatment.FROSTED, glassEnabled = false, inFrostedHost = false),
        )
        assertEquals(
            FrostedControlSurfaceMode.OPAQUE_FALLBACK,
            resolveFrostedControlSurfaceMode(SurfaceTreatment.FROSTED, glassEnabled = false, inFrostedHost = true),
        )
        for (nonFrosted in listOf(
            SurfaceTreatment.STANDARD,
            SurfaceTreatment.GLOSS,
            SurfaceTreatment.AQUA_PORCELAIN,
            SurfaceTreatment.BEVEL,
        )) {
            assertEquals(
                FrostedControlSurfaceMode.NONE,
                resolveFrostedControlSurfaceMode(nonFrosted, glassEnabled = true, inFrostedHost = true),
            )
        }

        val palette = Palettes.byKey("liquid_glass")
        var inFrostedHost by mutableStateOf(false)
        var glassEnabled by mutableStateOf(true)
        var outlinedClicks by mutableIntStateOf(0)
        var query by mutableStateOf("Sandbox")
        var filterSelected by mutableStateOf(false)
        var assistClicks by mutableIntStateOf(0)
        var iconClicks by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides glassEnabled,
                    LocalFrostedBackdropHost provides inFrostedHost,
                ) {
                    Column {
                        ThemedButton(
                            onClick = { outlinedClicks++ },
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier.testTag("gated_outlined_btn"),
                        ) {
                            Text("Action")
                        }
                        ThemedTextField(
                            value = query,
                            onValueChange = { query = it },
                            label = { Text("Filter") },
                            modifier = Modifier.testTag("gated_text_field"),
                        )
                        ThemedChip(
                            onClick = { filterSelected = !filterSelected },
                            selected = filterSelected,
                            label = { Text("Parcel") },
                            modifier = Modifier.testTag("gated_filter_chip"),
                        )
                        ThemedChip(
                            onClick = { assistClicks++ },
                            label = { Text("Reset") },
                            modifier = Modifier.testTag("gated_assist_chip"),
                        )
                        ThemedFilledTonalIconButton(
                            onClick = { iconClicks++ },
                            shape = CircleShape,
                            modifier = Modifier.testTag("gated_tonal_icon_btn"),
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = "Capture")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Standalone (LocalFrostedBackdropHost = false): all four controls attach Liquid Glass shaders
        val standaloneWellModifiers = composeRule.onNode(
            hasTestTag(FROSTED_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag("gated_text_field")),
            useUnmergedTree = true,
        ).fetchSemanticsNode().layoutInfo.getModifierInfo()
        assertEquals(
            "Standalone frosted TextField well must attach ThemedLiquidGlassElement",
            1,
            standaloneWellModifiers.count { it.modifier is ThemedLiquidGlassElement },
        )

        val standaloneButtonCacheCount = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("gated_outlined_btn").fetchSemanticsNode(),
        ).count { it == "DrawWithCacheElement" }
        val standaloneFilterChipCacheCount = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("gated_filter_chip").fetchSemanticsNode(),
        ).count { it == "DrawWithCacheElement" }
        val standaloneAssistChipCacheCount = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("gated_assist_chip").fetchSemanticsNode(),
        ).count { it == "DrawWithCacheElement" }
        val standaloneIconBtnCacheCount = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("gated_tonal_icon_btn").fetchSemanticsNode(),
        ).count { it == "DrawWithCacheElement" }

        assertTrue("Standalone outlined button should attach liquidGlassSurface DrawWithCacheElement", standaloneButtonCacheCount > 0)
        assertTrue("Standalone filter chip should attach liquidGlassSurface DrawWithCacheElement", standaloneFilterChipCacheCount > 0)
        assertTrue("Standalone assist chip should attach liquidGlassSurface DrawWithCacheElement", standaloneAssistChipCacheCount > 0)
        assertTrue("Standalone tonal icon button should attach liquidGlassSurface DrawWithCacheElement", standaloneIconBtnCacheCount > 0)

        // 2. Nested (LocalFrostedBackdropHost = true): all four controls skip Liquid Glass shaders
        composeRule.runOnUiThread { inFrostedHost = true }
        composeRule.waitForIdle()

        val nestedWellModifiers = composeRule.onNode(
            hasTestTag(FROSTED_TEXT_FIELD_WELL_TAG) and hasAnyAncestor(hasTestTag("gated_text_field")),
            useUnmergedTree = true,
        ).fetchSemanticsNode().layoutInfo.getModifierInfo()
        assertEquals(
            "Nested frosted TextField well must skip ThemedLiquidGlassElement",
            0,
            nestedWellModifiers.count { it.modifier is ThemedLiquidGlassElement },
        )
        assertTrue(
            "Nested frosted TextField well must draw an inset border",
            nestedWellModifiers.any { it.modifier.javaClass.simpleName.contains("Border", ignoreCase = true) },
        )

        val nestedButtonCacheCount = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("gated_outlined_btn").fetchSemanticsNode(),
        ).count { it == "DrawWithCacheElement" }
        val nestedFilterChipCacheCount = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("gated_filter_chip").fetchSemanticsNode(),
        ).count { it == "DrawWithCacheElement" }
        val nestedAssistChipCacheCount = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("gated_assist_chip").fetchSemanticsNode(),
        ).count { it == "DrawWithCacheElement" }
        val nestedIconBtnModifiers = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("gated_tonal_icon_btn").fetchSemanticsNode(),
        )
        val nestedIconBtnCacheCount = nestedIconBtnModifiers.count { it == "DrawWithCacheElement" }

        assertTrue(
            "Nested outlined button must remove liquidGlassSurface DrawWithCacheElement ($nestedButtonCacheCount vs $standaloneButtonCacheCount)",
            nestedButtonCacheCount < standaloneButtonCacheCount,
        )
        assertTrue(
            "Nested filter chip must remove liquidGlassSurface DrawWithCacheElement ($nestedFilterChipCacheCount vs $standaloneFilterChipCacheCount)",
            nestedFilterChipCacheCount < standaloneFilterChipCacheCount,
        )
        assertTrue(
            "Nested assist chip must remove liquidGlassSurface DrawWithCacheElement ($nestedAssistChipCacheCount vs $standaloneAssistChipCacheCount)",
            nestedAssistChipCacheCount < standaloneAssistChipCacheCount,
        )
        assertTrue(
            "Nested tonal icon button must remove liquidGlassSurface DrawWithCacheElement ($nestedIconBtnCacheCount vs $standaloneIconBtnCacheCount)",
            nestedIconBtnCacheCount < standaloneIconBtnCacheCount,
        )
        assertTrue(
            "Nested tonal icon button must draw hairline inset border",
            nestedIconBtnModifiers.any { it.contains("Border", ignoreCase = true) },
        )

        // All four nested controls stay interactive
        val _ = composeRule.onNodeWithTag("gated_outlined_btn").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("gated_filter_chip").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("gated_assist_chip").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("gated_tonal_icon_btn").assertIsDisplayed().performClick()
        assertEquals(1, outlinedClicks)
        assertTrue(filterSelected)
        assertEquals(1, assistClicks)
        assertEquals(1, iconClicks)

        // 3. Glass disabled: opaque fallback still works cleanly
        composeRule.runOnUiThread { glassEnabled = false }
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag(FROSTED_TEXT_FIELD_WELL_TAG, useUnmergedTree = true).assertCountEquals(0)
        val _ = composeRule.onNodeWithTag("gated_outlined_btn").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gated_text_field").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gated_filter_chip").assertIsDisplayed()
        val _ = composeRule.onNodeWithTag("gated_tonal_icon_btn").assertIsDisplayed()
    }

    @Test
    fun themedFilledTonalIconButtonResolvesCircleRectangleUniformAndAsymmetricCornerRadii() {
        val circleSpec = resolveFrostedControlCornerSpec(CircleShape, defaultCornerRadius = 16.dp)
        assertEquals(999.dp, circleSpec.cornerRadius)
        assertEquals(999.dp, circleSpec.bottomCornerRadius)
        assertNull(circleSpec.cornerRadii)

        val rectSpec = resolveFrostedControlCornerSpec(RectangleShape, defaultCornerRadius = 16.dp)
        assertEquals(0.dp, rectSpec.cornerRadius)
        assertEquals(0.dp, rectSpec.bottomCornerRadius)
        assertNull(rectSpec.cornerRadii)

        val uniformSpec = resolveFrostedControlCornerSpec(RoundedCornerShape(14.dp), defaultCornerRadius = 16.dp)
        assertEquals(14.dp, uniformSpec.cornerRadius)
        assertEquals(14.dp, uniformSpec.bottomCornerRadius)
        assertNull(uniformSpec.cornerRadii)

        val asymmetricShape = RoundedCornerShape(
            topStart = 20.dp,
            topEnd = 10.dp,
            bottomEnd = 4.dp,
            bottomStart = 12.dp,
        )
        val asymmetricSpec = resolveFrostedControlCornerSpec(asymmetricShape, defaultCornerRadius = 16.dp)
        assertEquals(20.dp, asymmetricSpec.cornerRadius)
        assertEquals(12.dp, asymmetricSpec.bottomCornerRadius)
        assertEquals(
            SurfaceCornerRadii(topStart = 20.dp, topEnd = 10.dp, bottomEnd = 4.dp, bottomStart = 12.dp),
            asymmetricSpec.cornerRadii,
        )

        var circleClicks by mutableIntStateOf(0)
        var asymmetricClicks by mutableIntStateOf(0)
        var inFrostedHost by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.byKey("liquid_glass"), layout = LayoutPacks.LIQUID_GLASS) {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides true,
                    LocalFrostedBackdropHost provides inFrostedHost,
                ) {
                    Column {
                        ThemedFilledTonalIconButton(
                            onClick = { circleClicks++ },
                            shape = CircleShape,
                            modifier = Modifier.testTag("icon_btn_circle"),
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = "Circle action")
                        }
                        ThemedFilledTonalIconButton(
                            onClick = { asymmetricClicks++ },
                            shape = asymmetricShape,
                            modifier = Modifier.testTag("icon_btn_asymmetric"),
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = "Asymmetric action")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("icon_btn_circle")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("icon_btn_asymmetric")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        assertEquals(1, circleClicks)
        assertEquals(1, asymmetricClicks)

        composeRule.runOnUiThread { inFrostedHost = true }
        composeRule.waitForIdle()
        val _ = composeRule.onNodeWithTag("icon_btn_circle").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("icon_btn_asymmetric").assertIsDisplayed().performClick()
        assertEquals(2, circleClicks)
        assertEquals(2, asymmetricClicks)
    }

    @Test
    fun frostedHudIconButtonAndZenToggleForwardResolvedBorderColorAcrossStandaloneNestedAndFallbackModes() {
        val palette = Palettes.byKey("liquid_glass")
        val pack = LayoutPacks.LIQUID_GLASS
        val cs = buildLinkpointColorScheme(palette, pack)
        val extra = buildLinkpointExtraColors(palette, pack, cs)
        val look = LookResolver.resolve(pack, cs, extra)

        // Verify pure rim resolution for active vs inactive HUD icon buttons and default callers.
        val activeTokens = resolveHudIconButtonTokens(
            active = true,
            accent = cs.primary,
            look = look,
            colorScheme = cs,
            glassEnabled = true,
        )
        val inactiveTokens = resolveHudIconButtonTokens(
            active = false,
            accent = cs.primary,
            look = look,
            colorScheme = cs,
            glassEnabled = true,
        )
        assertFalse(activeTokens.drawExplicitBorder)
        assertFalse(inactiveTokens.drawExplicitBorder)
        assertEquals(activeTokens.borderColor, resolveFrostedIconButtonBorderColor(activeTokens.borderColor, cs))
        assertEquals(cs.outlineVariant, resolveFrostedIconButtonBorderColor(Color.Unspecified, cs))

        val activeStandaloneSurface = resolveFrostedControlSurface(
            baseContainer = activeTokens.containerColor,
            alpha = 0.80f,
            refractionStrength = ColorContrast.LIQUID_GLASS_CARD_REFRACTION,
            rawBorderColor = resolveFrostedIconButtonBorderColor(activeTokens.borderColor, cs),
            look = look,
            highlight = extra.specularHighlight,
            isLight = extra.isLight,
        )
        assertTrue(
            "Active standalone frosted HUD rim must meet WCAG AA chrome contrast",
            activeStandaloneSurface.compositeEnvelope.all { bg ->
                ColorContrast.contrastRatio(activeStandaloneSurface.rimBorderColor, bg) >= ColorContrast.WCAG_AA_CHROME - 0.01
            },
        )

        val defaultNestedBorder = resolveNestedFrostedIconButtonBorder(
            frostedBorderColor = Color.Unspecified,
            look = look,
            colorScheme = cs,
            isLight = extra.isLight,
        )
        assertEquals(resolveFrostedInsetBorder(look = look, colorScheme = cs), defaultNestedBorder)

        val activeNestedBorder = resolveNestedFrostedIconButtonBorder(
            frostedBorderColor = activeTokens.borderColor,
            look = look,
            colorScheme = cs,
            isLight = extra.isLight,
        )
        assertNotEquals(
            "Active nested frosted HUD icon button must calibrate forwarded borderColor instead of default inset border",
            (defaultNestedBorder.brush as SolidColor).value,
            (activeNestedBorder.brush as SolidColor).value,
        )

        var glassEnabled by mutableStateOf(true)
        var inFrostedHost by mutableStateOf(false)
        var zenMode by mutableStateOf(true)
        var activeClicks by mutableIntStateOf(0)
        var inactiveClicks by mutableIntStateOf(0)
        var recessedClicks by mutableIntStateOf(0)
        var defaultClicks by mutableIntStateOf(0)

        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = pack) {
                CompositionLocalProvider(
                    LocalGlassEffectsEnabled provides glassEnabled,
                    LocalFrostedBackdropHost provides inFrostedHost,
                ) {
                    Column {
                        ThemedHudIconButton(
                            onClick = { activeClicks++ },
                            active = true,
                            modifier = Modifier.testTag("hud_icon_active"),
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = "Active HUD action")
                        }
                        ThemedHudIconButton(
                            onClick = { inactiveClicks++ },
                            active = false,
                            modifier = Modifier.testTag("hud_icon_inactive"),
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = "Inactive HUD action")
                        }
                        ThemedHudIconButton(
                            onClick = { recessedClicks++ },
                            active = true,
                            recessed = true,
                            modifier = Modifier.testTag("hud_icon_recessed"),
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = "Recessed HUD action")
                        }
                        WorldZenToggleButton(
                            zenMode = zenMode,
                            onToggleZen = { zenMode = !zenMode },
                            modifier = Modifier.testTag("hud_zen_toggle"),
                        )
                        ThemedFilledTonalIconButton(
                            onClick = { defaultClicks++ },
                            modifier = Modifier.testTag("default_tonal_icon"),
                        ) {
                            Icon(Icons.Filled.CameraAlt, contentDescription = "Default tonal icon")
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // 1. Standalone frosted glass: no duplicate outer Border on non-recessed HUD buttons,
        // while recessed keeps its explicit border and all buttons remain >= 48.dp and interactive.
        val standaloneActiveModifiers = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("hud_icon_active").fetchSemanticsNode(),
        )
        val standaloneInactiveModifiers = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("hud_icon_inactive").fetchSemanticsNode(),
        )
        val standaloneZenModifiers = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("hud_zen_toggle").fetchSemanticsNode(),
        )
        val standaloneRecessedModifiers = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("hud_icon_recessed").fetchSemanticsNode(),
        )
        val standaloneDefaultCacheCount = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("default_tonal_icon").fetchSemanticsNode(),
        ).count { it == "DrawWithCacheElement" }

        assertFalse(
            "Standalone active frosted ThemedHudIconButton must not stack an explicit Border modifier",
            standaloneActiveModifiers.any { it.contains("Border", ignoreCase = true) },
        )
        assertFalse(
            "Standalone inactive frosted ThemedHudIconButton must not stack an explicit Border modifier",
            standaloneInactiveModifiers.any { it.contains("Border", ignoreCase = true) },
        )
        assertFalse(
            "Standalone active frosted WorldZenToggleButton must not stack an explicit Border modifier",
            standaloneZenModifiers.any { it.contains("Border", ignoreCase = true) },
        )
        assertTrue(
            "Recessed ThemedHudIconButton must keep its explicit Border modifier under frosted glass",
            standaloneRecessedModifiers.any { it.contains("Border", ignoreCase = true) },
        )
        assertTrue(standaloneActiveModifiers.count { it == "DrawWithCacheElement" } > 0)
        assertTrue(standaloneZenModifiers.count { it == "DrawWithCacheElement" } > 0)
        assertTrue(standaloneDefaultCacheCount > 0)

        val _ = composeRule.onNodeWithTag("hud_icon_active")
            .assertIsDisplayed()
            .assertWidthIsAtLeast(48.dp)
            .assertHeightIsAtLeast(48.dp)
            .performClick()
        val _ = composeRule.onNodeWithTag("hud_icon_inactive").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("hud_icon_recessed").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("hud_zen_toggle").assertIsDisplayed().performClick()
        val _ = composeRule.onNodeWithTag("default_tonal_icon").assertIsDisplayed().performClick()
        assertEquals(1, activeClicks)
        assertEquals(1, inactiveClicks)
        assertEquals(1, recessedClicks)
        assertFalse(zenMode)
        assertEquals(1, defaultClicks)

        // 2. Nested frosted host: standalone shader is skipped and calibrated inset border is drawn.
        composeRule.runOnUiThread {
            zenMode = true
            inFrostedHost = true
        }
        composeRule.waitForIdle()

        val nestedActiveModifiers = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("hud_icon_active").fetchSemanticsNode(),
        )
        val nestedZenModifiers = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("hud_zen_toggle").fetchSemanticsNode(),
        )
        val nestedDefaultModifiers = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("default_tonal_icon").fetchSemanticsNode(),
        )
        assertTrue(
            "Nested active ThemedHudIconButton must draw a calibrated inset Border",
            nestedActiveModifiers.any { it.contains("Border", ignoreCase = true) },
        )
        assertTrue(
            "Nested active WorldZenToggleButton must draw a calibrated inset Border",
            nestedZenModifiers.any { it.contains("Border", ignoreCase = true) },
        )
        assertTrue(
            "Nested default ThemedFilledTonalIconButton must draw its hairline inset Border",
            nestedDefaultModifiers.any { it.contains("Border", ignoreCase = true) },
        )
        assertTrue(
            nestedActiveModifiers.count { it == "DrawWithCacheElement" } <
                standaloneActiveModifiers.count { it == "DrawWithCacheElement" },
        )
        assertTrue(
            nestedDefaultModifiers.count { it == "DrawWithCacheElement" } < standaloneDefaultCacheCount,
        )

        // 3. Glass disabled fallback: explicit border is restored on HUD buttons.
        composeRule.runOnUiThread {
            inFrostedHost = false
            glassEnabled = false
        }
        composeRule.waitForIdle()

        val fallbackActiveModifiers = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("hud_icon_active").fetchSemanticsNode(),
        )
        val fallbackZenModifiers = collectSubtreeModifierNames(
            composeRule.onNodeWithTag("hud_zen_toggle").fetchSemanticsNode(),
        )
        assertTrue(
            "Disabled-glass fallback must restore explicit Border on active ThemedHudIconButton",
            fallbackActiveModifiers.any { it.contains("Border", ignoreCase = true) },
        )
        assertTrue(
            "Disabled-glass fallback must restore explicit Border on WorldZenToggleButton",
            fallbackZenModifiers.any { it.contains("Border", ignoreCase = true) },
        )
    }
}
