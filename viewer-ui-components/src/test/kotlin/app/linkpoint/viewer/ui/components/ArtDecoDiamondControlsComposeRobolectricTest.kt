package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.HoverInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CheckboxControlStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LookResolver
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadioControlStyle
import app.linkpoint.viewer.theme.ResolvedLook
import app.linkpoint.viewer.theme.SliderThumbStyle
import app.linkpoint.viewer.theme.SwitchControlStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Behavioral Compose Robolectric tests for [CheckboxControlStyle.ART_DECO_DIAMOND] and
 * [RadioControlStyle.ART_DECO_DIAMOND] in [SkinNativeControls].
 *
 * Verifies WCAG 2.2 SC 1.4.1 (non-color checked glyph) and SC 1.4.11 (`resolved.controlBorder`
 * unchecked/unselected stroke), disabled state attenuation, semantic roles, and >= 48dp touch
 * targets.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArtDecoDiamondControlsComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val artDecoPack by lazy { LayoutPacks.RULE_RAIL }

    @Test
    fun artDecoDiamondCheckboxRendersCheckIconAndPreservesToggleSemantics() {
        var checked by mutableStateOf(true)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = artDecoPack,
            ) {
                capturedLook = LocalLinkpointLook.current

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemedCheckbox(
                        checked = checked,
                        onCheckedChange = { checked = it },
                        modifier = Modifier.testTag("artdeco_standalone_checkbox"),
                    )
                    ThemedCheckboxRow(
                        title = "Enable Deco Guides",
                        checked = checked,
                        onCheckedChange = { checked = it },
                        modifier = Modifier.testTag("artdeco_checkbox_row"),
                    )
                }
            }
        }

        val look = requireNotNull(capturedLook)
        assertEquals(CheckboxControlStyle.ART_DECO_DIAMOND, look.controlProfile.checkboxStyle)
        assertEquals(RadioControlStyle.ART_DECO_DIAMOND, look.controlProfile.radioStyle)

        val contrast = ColorContrast.contrastRatio(look.controlThumbOn, look.controlTrackOn)
        assertTrue(
            "Checked Art Deco checkmark tint (controlThumbOn) must meet WCAG AA contrast against controlTrackOn (got $contrast)",
            contrast >= ColorContrast.WCAG_AA_TEXT,
        )

        val standalone = composeRule.onNodeWithTag("artdeco_standalone_checkbox")
        val _ = standalone.assertIsDisplayed()
        val _ = standalone.assertIsEnabled()
        val _ = standalone.assertIsOn()
        val _ = standalone.assertWidthIsAtLeast(48.dp)
        val _ = standalone.assertHeightIsAtLeast(48.dp)
        assertEquals(
            Role.Checkbox,
            standalone.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
        )
        assertEquals(
            ToggleableState.On,
            standalone.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState),
        )

        val row = composeRule.onNodeWithTag("artdeco_checkbox_row")
        val _ = row.assertIsDisplayed()
        val _ = row.assertIsOn()
        val _ = row.assertHeightIsAtLeast(48.dp)

        // Check icon node must be rendered when checked
        val checkNodes = composeRule.onAllNodes(
            androidx.compose.ui.test.hasTestTag("skin_checkbox_artdeco_check"),
            useUnmergedTree = true,
        )
        assertEquals(2, checkNodes.fetchSemanticsNodes().size)

        // Toggle off via click and verify semantics and icon removal
        val _ = standalone.performClick()
        composeRule.waitForIdle()

        val _ = standalone.assertIsOff()
        val _ = row.assertIsOff()
        assertEquals(
            ToggleableState.Off,
            standalone.fetchSemanticsNode().config.getOrNull(SemanticsProperties.ToggleableState),
        )
        assertEquals(
            0,
            composeRule.onAllNodes(
                androidx.compose.ui.test.hasTestTag("skin_checkbox_artdeco_check"),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().size,
        )
    }

    @Test
    fun artDecoDiamondPixelsRenderCheckmarkAndResolvedControlBorder() {
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedSurface by mutableStateOf(Color.Unspecified)
        var capturedView by mutableStateOf<View?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("paper"),
                layout = artDecoPack,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedSurface = MaterialTheme.colorScheme.surface
                capturedView = LocalView.current

                Row(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Box(modifier = Modifier.testTag("checked_cb_capture")) {
                        SkinCheckboxIndicator(checked = true, enabled = true)
                    }
                    Box(modifier = Modifier.testTag("unchecked_cb_capture")) {
                        SkinCheckboxIndicator(checked = false, enabled = true)
                    }
                    Box(modifier = Modifier.testTag("unselected_radio_capture")) {
                        SkinRadioIndicator(selected = false, enabled = true)
                    }
                    Box(modifier = Modifier.testTag("selected_radio_capture")) {
                        SkinRadioIndicator(selected = true, enabled = true)
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val look = requireNotNull(capturedLook)
        assertEquals(
            look.controlBorder,
            artDecoDiamondBorderColor(active = false, resolved = look),
        )
        assertEquals(
            look.controlTrackOn,
            artDecoDiamondBorderColor(active = true, resolved = look),
        )

        val checkedColors = resolveArtDecoCheckboxColors(look, checked = true)
        assertEquals(look.controlTrackOn, checkedColors.boxFill)
        assertEquals(look.controlTrackOn, checkedColors.border)
        assertEquals(look.controlThumbOn, checkedColors.checkTint)

        val uncheckedColors = resolveArtDecoCheckboxColors(look, checked = false)
        assertEquals(Color.Transparent, uncheckedColors.boxFill)
        assertEquals(look.controlBorder, uncheckedColors.border)

        val selectedRadioColors = resolveArtDecoRadioColors(look, selected = true)
        assertEquals(look.controlTrackOn, selectedRadioColors.border)
        assertEquals(look.controlTrackOn, selectedRadioColors.innerFill)

        val unselectedRadioColors = resolveArtDecoRadioColors(look, selected = false)
        assertEquals(look.controlBorder, unselectedRadioColors.border)

        val rootView = requireNotNull(capturedView)
        val bitmap = Bitmap.createBitmap(
            rootView.width.coerceAtLeast(1),
            rootView.height.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        try {
            composeRule.runOnUiThread {
                rootView.draw(Canvas(bitmap))
            }

            // Checked diamond checkbox must contain both controlTrackOn fill pixels and controlThumbOn checkmark pixels
            val checkedBounds = composeRule.onNodeWithTag("checked_cb_capture").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Checked Art Deco diamond checkbox must render filled controlTrackOn pixels",
                bitmap.hasColorNearInBounds(checkedBounds, look.controlTrackOn),
            )
            assertTrue(
                "Checked Art Deco diamond checkbox must render controlThumbOn checkmark pixels",
                bitmap.hasColorNearInBounds(checkedBounds, look.controlThumbOn),
            )

            // Unchecked diamond checkbox must stroke with resolved.controlBorder
            val uncheckedCbBounds = composeRule.onNodeWithTag("unchecked_cb_capture").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Unchecked Art Deco diamond checkbox border must match resolved.controlBorder",
                bitmap.hasColorNearInBounds(uncheckedCbBounds, compositeOver(look.controlBorder, capturedSurface)),
            )

            // Unselected diamond radio must stroke with resolved.controlBorder
            val unselectedRadioBounds = composeRule.onNodeWithTag("unselected_radio_capture").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Unselected Art Deco diamond radio border must match resolved.controlBorder",
                bitmap.hasColorNearInBounds(unselectedRadioBounds, compositeOver(look.controlBorder, capturedSurface)),
            )

            // Selected diamond radio must render controlTrackOn border and inner diamond fill pixels
            val selectedRadioBounds = composeRule.onNodeWithTag("selected_radio_capture").fetchSemanticsNode().boundsInRoot
            assertTrue(
                "Selected Art Deco diamond radio must render controlTrackOn fill/border pixels",
                bitmap.hasColorNearInBounds(selectedRadioBounds, look.controlTrackOn),
            )
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun artDecoDiamondDisabledAndRadioStatesPreserveTouchTargetsAndSemantics() {
        var disabledClicks = 0
        var radioSelected by mutableStateOf(false)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("noir"),
                layout = artDecoPack,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    ThemedCheckbox(
                        checked = true,
                        enabled = false,
                        onCheckedChange = { disabledClicks++ },
                        modifier = Modifier.testTag("artdeco_disabled_checked"),
                    )
                    ThemedCheckbox(
                        checked = false,
                        enabled = false,
                        onCheckedChange = { disabledClicks++ },
                        modifier = Modifier.testTag("artdeco_disabled_unchecked"),
                    )
                    ThemedRadioRow(
                        title = "Art Deco Radio Option",
                        selected = radioSelected,
                        onClick = { radioSelected = true },
                        modifier = Modifier.testTag("artdeco_radio_row"),
                    )
                }
            }
        }

        val disabledChecked = composeRule.onNodeWithTag("artdeco_disabled_checked")
        val _ = disabledChecked.assertIsNotEnabled()
        val _ = disabledChecked.assertIsOn()
        val _ = disabledChecked.assertWidthIsAtLeast(48.dp)
        val _ = disabledChecked.assertHeightIsAtLeast(48.dp)
        val _ = disabledChecked.performClick()

        val disabledUnchecked = composeRule.onNodeWithTag("artdeco_disabled_unchecked")
        val _ = disabledUnchecked.assertIsNotEnabled()
        val _ = disabledUnchecked.assertIsOff()
        val _ = disabledUnchecked.assertWidthIsAtLeast(48.dp)
        val _ = disabledUnchecked.assertHeightIsAtLeast(48.dp)
        val _ = disabledUnchecked.performClick()

        assertEquals(0, disabledClicks)
        // Disabled checked checkbox still renders its upright check icon (dimmed by parent alpha)
        val _ = composeRule.onNodeWithTag("skin_checkbox_artdeco_check", useUnmergedTree = true).assertExists()

        val radioRow = composeRule.onNodeWithTag("artdeco_radio_row")
        val _ = radioRow.assertIsDisplayed()
        val _ = radioRow.assertIsNotSelected()
        val _ = radioRow.assertHeightIsAtLeast(48.dp)
        val _ = radioRow.performClick()
        composeRule.waitForIdle()
        val _ = radioRow.assertIsSelected()
    }

    @Test
    fun artDecoDiamondSwitchGeometryClearsStandardAndHighContrastBorders() {
        val standardBorder = 1.dp
        val highContrastBorder = 2.dp
        val cases = listOf(
            standardBorder to 25f,
            highContrastBorder to 23f,
        )

        for ((borderWidth, expectedTravelDp) in cases) {
            val geometry = resolveArtDecoDiamondSwitchGeometry(borderWidth)
            assertEquals(48.dp, geometry.trackWidth)
            assertEquals(24.dp, geometry.trackHeight)
            assertEquals(12.dp, geometry.thumbSide)
            assertEquals(17.dp, geometry.thumbRotatedBounds)
            assertEquals(borderWidth + 2.dp, geometry.horizontalInset)

            val rotatedDiagonalDp = geometry.thumbSide.value * sqrt(2f)
            assertTrue(
                "Rotated bounding box (${geometry.thumbRotatedBounds}) must enclose rotated diagonal (${rotatedDiagonalDp}dp)",
                geometry.thumbRotatedBounds.value >= rotatedDiagonalDp,
            )

            val halfDiagonalDp = rotatedDiagonalDp / 2f
            val uncheckedCenterX = geometry.horizontalInset.value + geometry.thumbRotatedBounds.value / 2f
            val checkedCenterX = geometry.trackWidth.value - geometry.horizontalInset.value - geometry.thumbRotatedBounds.value / 2f
            val leftTipClearance = (uncheckedCenterX - halfDiagonalDp) - borderWidth.value
            val rightTipClearance = (geometry.trackWidth.value - borderWidth.value) - (checkedCenterX + halfDiagonalDp)
            val verticalCenterY = geometry.trackHeight.value / 2f
            val topTipClearance = (verticalCenterY - halfDiagonalDp) - borderWidth.value
            val bottomTipClearance = (geometry.trackHeight.value - borderWidth.value) - (verticalCenterY + halfDiagonalDp)
            val thumbTravelDp = checkedCenterX - uncheckedCenterX

            assertTrue(
                "Left tip must clear $borderWidth border by >= 2.0dp (got ${leftTipClearance}dp)",
                leftTipClearance >= 2.0f,
            )
            assertTrue(
                "Right tip must clear $borderWidth border by >= 2.0dp (got ${rightTipClearance}dp)",
                rightTipClearance >= 2.0f,
            )
            assertTrue(
                "Top tip must clear $borderWidth border by >= 1.5dp (got ${topTipClearance}dp)",
                topTipClearance >= 1.5f,
            )
            assertTrue(
                "Bottom tip must clear $borderWidth border by >= 1.5dp (got ${bottomTipClearance}dp)",
                bottomTipClearance >= 1.5f,
            )
            assertEquals(expectedTravelDp, thumbTravelDp, 0.01f)
        }
    }

    @Test
    fun artDecoDiamondSwitchClearsBordersAndPreservesTravelAndTouchTarget() {
        var checked by mutableStateOf(false)
        var highContrast by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedDensity by mutableStateOf<Density?>(null)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = artDecoPack,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                capturedDensity = LocalDensity.current

                Column(
                    modifier = Modifier
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemedSwitch(
                        checked = checked,
                        onCheckedChange = { checked = it },
                        modifier = Modifier.testTag("artdeco_standalone_switch"),
                    )
                    Box(modifier = Modifier.testTag("artdeco_indicator_host")) {
                        SkinSwitchIndicator(checked = checked, enabled = true)
                    }
                }
            }
        }

        fun verifyMode(expectedHighContrast: Boolean, expectedBorderDp: Float, expectedTravelDp: Float) {
            highContrast = expectedHighContrast
            checked = false
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            val density = requireNotNull(capturedDensity)
            assertEquals(SwitchControlStyle.ART_DECO_DIAMOND, look.controlProfile.switchStyle)
            assertEquals(expectedBorderDp, look.controlBorderWidth.value, 0.01f)

            val switchNode = composeRule.onNodeWithTag("artdeco_standalone_switch")
            val _ = switchNode.assertIsDisplayed()
            val _ = switchNode.assertIsEnabled()
            val _ = switchNode.assertIsOff()
            val _ = switchNode.assertWidthIsAtLeast(48.dp)
            val _ = switchNode.assertHeightIsAtLeast(48.dp)
            assertEquals(
                Role.Switch,
                switchNode.fetchSemanticsNode().config.getOrNull(SemanticsProperties.Role),
            )

            val trackBoundsOff = composeRule
                .onNodeWithTag("artdeco_indicator_host", useUnmergedTree = true)
                .fetchSemanticsNode()
                .boundsInRoot
            val thumbBoundsOff = composeRule
                .onAllNodes(
                    androidx.compose.ui.test.hasTestTag("skin_switch_artdeco_thumb"),
                    useUnmergedTree = true,
                )
                .fetchSemanticsNodes()
                .last()
                .boundsInRoot

            val trackWidthDp = with(density) { trackBoundsOff.width.toDp().value }
            val trackHeightDp = with(density) { trackBoundsOff.height.toDp().value }
            assertEquals(48f, trackWidthDp, 0.5f)
            assertEquals(24f, trackHeightDp, 0.5f)

            val pixelSnapToleranceDp = 0.5f / density.density
            val halfDiagonalDp = 12f * sqrt(2f) / 2f
            val offCenterXDp = with(density) { (thumbBoundsOff.center.x - trackBoundsOff.left).toDp().value }
            val offCenterYDp = with(density) { (thumbBoundsOff.center.y - trackBoundsOff.top).toDp().value }
            val leftClearanceDp = (offCenterXDp - halfDiagonalDp) - expectedBorderDp
            val topClearanceDp = (offCenterYDp - halfDiagonalDp) - expectedBorderDp
            val bottomClearanceDp = (trackHeightDp - expectedBorderDp) - (offCenterYDp + halfDiagonalDp)

            assertTrue(
                "Unchecked left tip must clear ${expectedBorderDp}dp border by >= 2.0dp within pixel rounding (got ${leftClearanceDp}dp)",
                leftClearanceDp + pixelSnapToleranceDp >= 2.0f && leftClearanceDp >= 1.5f,
            )
            assertTrue(
                "Unchecked top tip must clear ${expectedBorderDp}dp border by >= 1.5dp within pixel rounding (got ${topClearanceDp}dp)",
                topClearanceDp + pixelSnapToleranceDp >= 1.5f && topClearanceDp >= 1.0f,
            )
            assertTrue(
                "Unchecked bottom tip must clear ${expectedBorderDp}dp border by >= 1.5dp within pixel rounding (got ${bottomClearanceDp}dp)",
                bottomClearanceDp + pixelSnapToleranceDp >= 1.5f && bottomClearanceDp >= 1.0f,
            )

            val _ = switchNode.performClick()
            composeRule.waitForIdle()
            val _ = switchNode.assertIsOn()

            val trackBoundsOn = composeRule
                .onNodeWithTag("artdeco_indicator_host", useUnmergedTree = true)
                .fetchSemanticsNode()
                .boundsInRoot
            val thumbBoundsOn = composeRule
                .onAllNodes(
                    androidx.compose.ui.test.hasTestTag("skin_switch_artdeco_thumb"),
                    useUnmergedTree = true,
                )
                .fetchSemanticsNodes()
                .last()
                .boundsInRoot

            val onCenterXDp = with(density) { (thumbBoundsOn.center.x - trackBoundsOn.left).toDp().value }
            val rightClearanceDp = (trackWidthDp - expectedBorderDp) - (onCenterXDp + halfDiagonalDp)
            val travelDp = onCenterXDp - offCenterXDp

            assertTrue(
                "Checked right tip must clear ${expectedBorderDp}dp border by >= 2.0dp within pixel rounding (got ${rightClearanceDp}dp)",
                rightClearanceDp + pixelSnapToleranceDp >= 2.0f && rightClearanceDp >= 1.5f,
            )
            assertEquals(expectedTravelDp, travelDp, 0.75f)
        }

        verifyMode(expectedHighContrast = false, expectedBorderDp = 1f, expectedTravelDp = 25f)
        verifyMode(expectedHighContrast = true, expectedBorderDp = 2f, expectedTravelDp = 23f)
    }

    @Test
    fun artDecoDiamondSliderThumbGeometryEnclosesRotatedDiagonal() {
        val geometry = resolveArtDecoDiamondSliderThumbGeometry()
        assertEquals(16.dp, geometry.thumbSide)
        assertEquals(23.dp, geometry.thumbRotatedBounds)

        val rotatedDiagonalDp = geometry.thumbSide.value * sqrt(2f)
        assertTrue(
            "Slider thumb rotated bounds (${geometry.thumbRotatedBounds}) must enclose 16dp rotated diagonal (${rotatedDiagonalDp}dp)",
            geometry.thumbRotatedBounds.value >= rotatedDiagonalDp,
        )
    }

    @Test
    fun artDecoRuleRailResolvesDiamondControlShapesWithoutAffectingOtherPacks() {
        val expectedDiamond = CutCornerShape(50)
        assertEquals(expectedDiamond, LookResolver.controlThumbShapeFor(LayoutPacks.RULE_RAIL))
        assertEquals(expectedDiamond, LookResolver.checkboxShapeFor(LayoutPacks.RULE_RAIL))
        assertEquals(expectedDiamond, LookResolver.radioShapeFor(LayoutPacks.RULE_RAIL))

        // Neighboring sharp packs keep RectangleShape
        assertEquals(RectangleShape, LookResolver.controlThumbShapeFor(LayoutPacks.SWISS))
        assertEquals(RectangleShape, LookResolver.checkboxShapeFor(LayoutPacks.SWISS))
        assertEquals(RectangleShape, LookResolver.radioShapeFor(LayoutPacks.SWISS))
    }

    @Test
    fun artDecoDiamondSliderThumbStaysWithinTrackBoundsAtEndpointsInLtrAndRtl() {
        var sliderValue by mutableFloatStateOf(0f)
        var layoutDirection by mutableStateOf(LayoutDirection.Ltr)
        var highContrast by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        var capturedDensity by mutableStateOf<Density?>(null)

        composeRule.setContent {
            CompositionLocalProvider(LocalLayoutDirection provides layoutDirection) {
                LinkpointTheme(
                    palette = Palettes.byKey("deco"),
                    layout = artDecoPack,
                    highContrastOverride = highContrast,
                ) {
                    capturedLook = LocalLinkpointLook.current
                    capturedDensity = LocalDensity.current

                    Box(
                        modifier = Modifier
                            .width(280.dp)
                            .background(MaterialTheme.colorScheme.surface)
                            .padding(16.dp),
                    ) {
                        SkinSlider(
                            value = sliderValue,
                            onValueChange = { sliderValue = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("artdeco_endpoint_slider"),
                        )
                    }
                }
            }
        }

        val geometry = resolveArtDecoDiamondSliderThumbGeometry()
        val halfDiagonalDp = geometry.thumbSide.value * sqrt(2f) / 2f

        for (direction in listOf(LayoutDirection.Ltr, LayoutDirection.Rtl)) {
            for (hc in listOf(false, true)) {
                for (endpoint in listOf(0f, 1f)) {
                    layoutDirection = direction
                    highContrast = hc
                    sliderValue = endpoint
                    composeRule.waitForIdle()

                    val look = requireNotNull(capturedLook)
                    val density = requireNotNull(capturedDensity)
                    assertEquals(SliderThumbStyle.ART_DECO_DIAMOND, look.controlProfile.sliderThumbStyle)

                    val sliderBounds = composeRule
                        .onNodeWithTag("artdeco_endpoint_slider", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .boundsInRoot
                    val trackBounds = composeRule
                        .onNodeWithTag("skin_slider_track", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .boundsInRoot
                    val thumbOverlayBounds = composeRule
                        .onNodeWithTag("skin_slider_thumb_overlay", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .boundsInRoot
                    val thumbBounds = composeRule
                        .onNodeWithTag("skin_slider_thumb_artdeco", useUnmergedTree = true)
                        .fetchSemanticsNode()
                        .boundsInRoot

                    val pixelSnapToleranceDp = 1.0f / density.density
                    val overlayWidthDp = with(density) { thumbOverlayBounds.width.toDp().value }
                    val overlayHeightDp = with(density) { thumbOverlayBounds.height.toDp().value }
                    val thumbWidthDp = with(density) { thumbBounds.width.toDp().value }
                    val thumbHeightDp = with(density) { thumbBounds.height.toDp().value }
                    assertEquals(geometry.thumbRotatedBounds.value, overlayWidthDp, 0.75f)
                    assertEquals(geometry.thumbRotatedBounds.value, overlayHeightDp, 0.75f)
                    assertEquals(geometry.thumbRotatedBounds.value, thumbWidthDp, 0.75f)
                    assertEquals(geometry.thumbRotatedBounds.value, thumbHeightDp, 0.75f)

                    val sliderInnerLeftDp = with(density) { sliderBounds.left.toDp().value } + 10f
                    val sliderInnerRightDp = with(density) { sliderBounds.right.toDp().value } - 10f
                    val trackLeftDp = with(density) { trackBounds.left.toDp().value }
                    val trackRightDp = with(density) { trackBounds.right.toDp().value }
                    val overlayLeftDp = with(density) { thumbOverlayBounds.left.toDp().value }
                    val overlayRightDp = with(density) { thumbOverlayBounds.right.toDp().value }
                    val thumbCenterXDp = with(density) { thumbBounds.center.x.toDp().value }
                    val diamondLeftTipDp = thumbCenterXDp - halfDiagonalDp
                    val diamondRightTipDp = thumbCenterXDp + halfDiagonalDp

                    val ctx = "dir=$direction hc=$hc value=$endpoint"
                    assertTrue(
                        "$ctx: diamond left tip ($diamondLeftTipDp) must stay >= thumb overlay left ($overlayLeftDp)",
                        diamondLeftTipDp + pixelSnapToleranceDp >= overlayLeftDp,
                    )
                    assertTrue(
                        "$ctx: diamond right tip ($diamondRightTipDp) must stay <= thumb overlay right ($overlayRightDp)",
                        diamondRightTipDp - pixelSnapToleranceDp <= overlayRightDp,
                    )
                    assertTrue(
                        "$ctx: diamond left tip ($diamondLeftTipDp) must stay >= slider inner left ($sliderInnerLeftDp)",
                        diamondLeftTipDp + pixelSnapToleranceDp >= sliderInnerLeftDp,
                    )
                    assertTrue(
                        "$ctx: diamond right tip ($diamondRightTipDp) must stay <= slider inner right ($sliderInnerRightDp)",
                        diamondRightTipDp - pixelSnapToleranceDp <= sliderInnerRightDp,
                    )

                    val expectAtLeftEdge = (direction == LayoutDirection.Ltr && endpoint == 0f) ||
                        (direction == LayoutDirection.Rtl && endpoint == 1f)
                    if (expectAtLeftEdge) {
                        assertEquals(
                            "$ctx: thumb center should align with track left end tick",
                            trackLeftDp,
                            thumbCenterXDp,
                            1.0f,
                        )
                    } else {
                        assertEquals(
                            "$ctx: thumb center should align with track right end tick",
                            trackRightDp,
                            thumbCenterXDp,
                            1.0f,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun artDecoDiamondControlsUseCutCornerDiamondOverlaysForHoverPressAndDrag() {
        val expectedDiamond = CutCornerShape(50)
        var highContrast by mutableStateOf(false)
        var checkboxHovered by mutableStateOf(false)
        var checkboxPressed by mutableStateOf(false)
        var radioHovered by mutableStateOf(false)
        var radioPressed by mutableStateOf(false)
        var capturedLook by mutableStateOf<ResolvedLook?>(null)
        val sliderInteraction = MutableInteractionSource()

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.byKey("deco"),
                layout = artDecoPack,
                highContrastOverride = highContrast,
            ) {
                capturedLook = LocalLinkpointLook.current
                Column(
                    modifier = Modifier
                        .width(280.dp)
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SkinSlider(
                        value = 0.5f,
                        onValueChange = {},
                        interactionSource = sliderInteraction,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    SkinCheckboxIndicator(
                        checked = true,
                        enabled = true,
                        hovered = checkboxHovered,
                        pressed = checkboxPressed,
                    )
                    SkinRadioIndicator(
                        selected = true,
                        enabled = true,
                        hovered = radioHovered,
                        pressed = radioPressed,
                    )
                }
            }
        }

        for (hc in listOf(false, true)) {
            highContrast = hc
            checkboxHovered = false
            checkboxPressed = false
            radioHovered = false
            radioPressed = false
            composeRule.waitForIdle()

            val look = requireNotNull(capturedLook)
            assertEquals(expectedDiamond, look.controlThumbShape)
            assertEquals(expectedDiamond, look.checkboxShape)
            assertEquals(expectedDiamond, look.radioShape)
            assertTrue(look.shouldDrawInteractiveBorder())

            // Resting state: no interactive overlays attached
            assertTrue(collectInteractiveOverlayDraws("skin_slider_thumb_overlay").isEmpty())
            assertTrue(collectInteractiveOverlayDraws("skin_checkbox_artdeco").isEmpty())
            assertTrue(collectInteractiveOverlayDraws("skin_radio_artdeco").isEmpty())

            // Hover state on slider, checkbox, and radio
            val hoverEnter = HoverInteraction.Enter()
            assertTrue(sliderInteraction.tryEmit(hoverEnter))
            checkboxHovered = true
            radioHovered = true
            composeRule.waitForIdle()

            for (tag in listOf("skin_slider_thumb_overlay", "skin_checkbox_artdeco", "skin_radio_artdeco")) {
                val draws = collectInteractiveOverlayDraws(tag)
                assertEquals("hc=$hc hover on $tag must attach one overlay", 1, draws.size)
                assertEquals("hc=$hc hover on $tag must use CutCornerShape(50)", expectedDiamond, draws.single().shape)
                assertEquals("hc=$hc hover on $tag must draw interactive border", true, draws.single().drawBorder)
            }
            assertTrue(sliderInteraction.tryEmit(HoverInteraction.Exit(hoverEnter)))
            checkboxHovered = false
            radioHovered = false
            composeRule.waitForIdle()

            // Press state on slider, checkbox, and radio
            val press = PressInteraction.Press(Offset.Zero)
            assertTrue(sliderInteraction.tryEmit(press))
            checkboxPressed = true
            radioPressed = true
            composeRule.waitForIdle()

            for (tag in listOf("skin_slider_thumb_overlay", "skin_checkbox_artdeco", "skin_radio_artdeco")) {
                val draws = collectInteractiveOverlayDraws(tag)
                assertEquals("hc=$hc press on $tag must attach one overlay", 1, draws.size)
                assertEquals("hc=$hc press on $tag must use CutCornerShape(50)", expectedDiamond, draws.single().shape)
                assertEquals("hc=$hc press on $tag must draw interactive border", true, draws.single().drawBorder)
            }
            assertTrue(sliderInteraction.tryEmit(PressInteraction.Release(press)))
            checkboxPressed = false
            radioPressed = false
            composeRule.waitForIdle()

            // Drag state on slider
            val dragStart = DragInteraction.Start()
            assertTrue(sliderInteraction.tryEmit(dragStart))
            composeRule.waitForIdle()

            val dragDraws = collectInteractiveOverlayDraws("skin_slider_thumb_overlay")
            assertEquals("hc=$hc drag on slider thumb must attach one overlay", 1, dragDraws.size)
            assertEquals("hc=$hc drag on slider thumb must use CutCornerShape(50)", expectedDiamond, dragDraws.single().shape)
            assertEquals("hc=$hc drag on slider thumb must draw interactive border", true, dragDraws.single().drawBorder)

            assertTrue(sliderInteraction.tryEmit(DragInteraction.Stop(dragStart)))
            composeRule.waitForIdle()
            assertTrue(collectInteractiveOverlayDraws("skin_slider_thumb_overlay").isEmpty())
        }
    }

    private data class CapturedInteractiveOverlayDraw(
        val shape: Shape?,
        val drawBorder: Boolean?,
    )

    private fun collectInteractiveOverlayDraws(tag: String): List<CapturedInteractiveOverlayDraw> {
        val node = composeRule.onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()
        return node.layoutInfo.getModifierInfo().mapNotNull { info ->
            val mod = info.modifier
            if (mod.javaClass.simpleName != "DrawWithContentElement") return@mapNotNull null
            val onDrawField = mod.javaClass.declaredFields.firstOrNull { it.name == "onDraw" } ?: return@mapNotNull null
            onDrawField.isAccessible = true
            val lambda = onDrawField.get(mod) ?: return@mapNotNull null
            var capturedShape: Shape? = null
            var capturedDrawBorder: Boolean? = null
            var hasVisuals = false
            lambda.javaClass.declaredFields.forEach { field ->
                field.isAccessible = true
                val value = field.get(lambda)
                when {
                    value is Shape -> capturedShape = value

                    value is Boolean && (field.name.contains("drawBorder") || field.type == java.lang.Boolean.TYPE) ->
                        capturedDrawBorder = value

                    value?.javaClass?.simpleName == "InteractiveStateVisuals" -> hasVisuals = true
                }
            }
            if (hasVisuals) {
                CapturedInteractiveOverlayDraw(shape = capturedShape, drawBorder = capturedDrawBorder)
            } else {
                null
            }
        }
    }

    private fun compositeOver(fg: Color, bg: Color): Color {
        val a = fg.alpha
        val inv = 1f - a
        return Color(
            red = fg.red * a + bg.red * inv,
            green = fg.green * a + bg.green * inv,
            blue = fg.blue * a + bg.blue * inv,
            alpha = 1f,
        )
    }

    private fun Bitmap.hasColorNearInBounds(
        bounds: Rect,
        expected: Color,
        tolerance: Float = 0.08f,
    ): Boolean {
        val left = bounds.left.toInt().coerceIn(0, width - 1)
        val top = bounds.top.toInt().coerceIn(0, height - 1)
        val right = bounds.right.toInt().coerceIn(left, width - 1)
        val bottom = bounds.bottom.toInt().coerceIn(top, height - 1)
        for (y in top..bottom) {
            for (x in left..right) {
                val pixel = Color(getPixel(x, y))
                if (
                    abs(pixel.red - expected.red) <= tolerance &&
                    abs(pixel.green - expected.green) <= tolerance &&
                    abs(pixel.blue - expected.blue) <= tolerance
                ) {
                    return true
                }
            }
        }
        return false
    }
}
