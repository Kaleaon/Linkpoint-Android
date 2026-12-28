package app.linkpoint.viewer.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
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
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.CheckboxControlStyle
import app.linkpoint.viewer.theme.ColorContrast
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.theme.RadioControlStyle
import app.linkpoint.viewer.theme.ResolvedLook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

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
