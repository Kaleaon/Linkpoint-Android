package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.BlockKeypadDialog
import app.linkpoint.viewer.ui.components.BlockKeypadUnitPosition
import app.linkpoint.viewer.ui.components.formatBlockKeypadReadoutAnnouncement
import app.linkpoint.viewer.ui.components.shouldStackAxisButtons
import app.linkpoint.viewer.ui.components.shouldUseTwoByTwoPresetGrid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
class BlockKeypadAccessibilityComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private val activeKeypadState = KeypadModeState(
        hasNoTouchscreen = true,
        hasDpadNavigation = true,
        has12KeyKeyboard = true,
    )

    @Composable
    private fun WithFontScale(
        fontScale: Float,
        content: @Composable () -> Unit,
    ) {
        val base = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = base.density, fontScale = fontScale),
            content = content,
        )
    }

    private fun hasSelectableGroupAncestor(node: SemanticsNode): Boolean {
        var current = node.parent
        while (current != null) {
            if (current.config.contains(SemanticsProperties.SelectableGroup)) {
                return true
            }
            current = current.parent
        }
        return false
    }

    private fun assertNoVisualOverflow(
        nodeInteraction: SemanticsNodeInteraction,
        label: String,
    ) {
        val node = nodeInteraction.fetchSemanticsNode()
        val getTextLayout = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Expected GetTextLayoutResult action on $label", getTextLayout != null)
        val layoutResults = mutableListOf<TextLayoutResult>()
        val succeeded = getTextLayout?.invoke(layoutResults) == true
        assertTrue("Expected GetTextLayoutResult invocation to succeed on $label", succeeded)
        assertTrue("Expected at least one TextLayoutResult on $label", layoutResults.isNotEmpty())
        assertTrue(
            "Expected $label not to clamp maxLines to 1",
            layoutResults.all { it.layoutInput.maxLines == Int.MAX_VALUE },
        )
        assertTrue(
            "Expected $label not to use TextOverflow.Ellipsis",
            layoutResults.all { it.layoutInput.overflow != TextOverflow.Ellipsis },
        )
        assertFalse(
            "Expected $label not to truncate or overflow visually at 200% fontScale: " +
                layoutResults.joinToString { result ->
                    val maxLineWidth = (0 until result.lineCount).maxOfOrNull { line ->
                        result.getLineRight(line) - result.getLineLeft(line)
                    } ?: 0f
                    "text='${result.layoutInput.text}' size=${result.size} maxLineW=$maxLineWidth " +
                        "lines=${result.lineCount} overflowH=${result.didOverflowHeight} " +
                        "ellipsized=${(0 until result.lineCount).any { line -> result.isLineEllipsized(line) }}"
                },
            layoutResults.any { result ->
                result.didOverflowHeight ||
                    (0 until result.lineCount).any { line ->
                        result.isLineEllipsized(line) ||
                            (result.getLineRight(line) - result.getLineLeft(line)) > result.size.width + 1f
                    }
            },
        )
    }

    @Test
    fun pureHelpersFormatMergedReadoutAndEvaluateFontScaleBreakpoints() {
        assertEquals(
            "L$ 500",
            formatBlockKeypadReadoutAnnouncement("500", "L$", BlockKeypadUnitPosition.PREFIX),
        )
        assertEquals(
            "128 m",
            formatBlockKeypadReadoutAnnouncement("128", "m", BlockKeypadUnitPosition.SUFFIX),
        )
        assertEquals(
            "128",
            formatBlockKeypadReadoutAnnouncement("128", "", BlockKeypadUnitPosition.SUFFIX),
        )
        assertEquals(
            "L$ —",
            formatBlockKeypadReadoutAnnouncement("—", "L$", BlockKeypadUnitPosition.PREFIX),
        )

        assertFalse(
            shouldUseTwoByTwoPresetGrid(
                screenWidth = 411.dp,
                containerWidth = 360.dp,
                fontScale = 1.0f,
                presetCount = 4,
            ),
        )
        assertTrue(
            shouldUseTwoByTwoPresetGrid(
                screenWidth = 411.dp,
                containerWidth = 360.dp,
                fontScale = 1.3f,
                presetCount = 4,
            ),
        )
        assertFalse(
            shouldUseTwoByTwoPresetGrid(
                screenWidth = 320.dp,
                containerWidth = 280.dp,
                fontScale = 2.0f,
                presetCount = 3,
            ),
        )

        assertFalse(shouldStackAxisButtons(1.0f))
        assertFalse(shouldStackAxisButtons(1.49f))
        assertTrue(shouldStackAxisButtons(1.5f))
        assertTrue(shouldStackAxisButtons(2.0f))
    }

    @Test
    fun coordinateDialogExposesAxisTabSelectionGroupAndPresetSelectionGroup() {
        composeRule.setContent {
            CompositionLocalProvider(LocalKeypadMode provides KeypadModeState.INACTIVE) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BlockKeypadDialog(
                        currentSlurl = "secondlife://Ahern/128/64/25",
                        defaultRegion = "Ahern",
                        onConfirmSlurl = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val axisX = composeRule.onNodeWithTag("block_keypad_axis_x")
        val axisY = composeRule.onNodeWithTag("block_keypad_axis_y")
        val axisZ = composeRule.onNodeWithTag("block_keypad_axis_z")

        assertTrue(
            "Axis tabs must sit inside a selectableGroup container",
            hasSelectableGroupAncestor(axisX.fetchSemanticsNode()),
        )
        val _ = axisX
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsSelected()
        val _ = axisY
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsNotSelected()
        val _ = axisZ
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
            .assertIsNotSelected()

        // Preset 128 matches active X draft (128) and sits inside a selectableGroup
        val preset64 = composeRule.onNodeWithTag("block_keypad_preset_64")
        val preset128 = composeRule.onNodeWithTag("block_keypad_preset_128")
        assertTrue(
            "Preset buttons must sit inside a selectableGroup container",
            hasSelectableGroupAncestor(preset128.fetchSemanticsNode()),
        )
        val _ = preset128.assertIsSelected()
        val _ = preset64.assertIsNotSelected()

        // Switch to Y axis (draft 64) -> Y selected, X unselected, preset 64 selected
        val _ = axisY.performClick()
        composeRule.waitForIdle()
        val _ = axisX.assertIsNotSelected()
        val _ = axisY.assertIsSelected()
        val _ = preset64.assertIsSelected()
        val _ = preset128.assertIsNotSelected()

        // Switch to Z axis (draft 25) -> Z selected, neither preset selected
        val _ = axisZ.performClick()
        composeRule.waitForIdle()
        val _ = axisY.assertIsNotSelected()
        val _ = axisZ.assertIsSelected()
        val _ = preset64.assertIsNotSelected()
        val _ = preset128.assertIsNotSelected()
    }

    @Test
    fun numericDialogExposesPoliteMergedReadoutAssertiveBoundsErrorAndPresetSelection() {
        composeRule.setContent {
            CompositionLocalProvider(LocalKeypadMode provides KeypadModeState.INACTIVE) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BlockKeypadDialog(
                        title = "Send L$",
                        unit = "L$",
                        unitPosition = BlockKeypadUnitPosition.PREFIX,
                        minValue = 1,
                        maxValue = 300,
                        presets = listOf(50, 100, 250, 500),
                        presetPrefix = "+",
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        // Existing unit & display testTags remain queryable
        val _ = composeRule.onNodeWithTag("block_keypad_unit").assertTextContains("L$")
        val _ = composeRule.onNodeWithTag("block_keypad_display").assertTextContains("—")

        // Readout container exposes LiveRegionMode.Polite with merged unit + value
        val politeReadout = composeRule.onNode(
            SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
        )
        val _ = politeReadout.assert(
            SemanticsMatcher("contentDescription is L$ —") { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("L$ —")
            },
        )

        // Preset group exposes selectableGroup and selection updates on tap
        val preset250 = composeRule.onNodeWithTag("block_keypad_preset_250")
        val preset100 = composeRule.onNodeWithTag("block_keypad_preset_100")
        assertTrue(
            "Numeric presets must sit inside a selectableGroup container",
            hasSelectableGroupAncestor(preset250.fetchSemanticsNode()),
        )
        val _ = preset250.assertIsNotSelected().performClick()
        composeRule.waitForIdle()
        val _ = preset250.assertIsSelected()
        val _ = preset100.assertIsNotSelected()
        val _ = politeReadout.assert(
            SemanticsMatcher("contentDescription updates to L$ 250") { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("L$ 250")
            },
        )

        // Entering 500 exceeds maxValue=300 -> assertive bounds error appears while readout stays polite
        val _ = composeRule.onNodeWithTag("block_keypad_clear").performClick()
        val _ = composeRule.onNodeWithTag("block_keypad_digit_5").performClick()
        val _ = composeRule.onNodeWithTag("block_keypad_digit_0").performClick()
        val _ = composeRule.onNodeWithTag("block_keypad_digit_0").performClick()
        composeRule.waitForIdle()

        val _ = politeReadout.assert(
            SemanticsMatcher("contentDescription updates to L$ 500") { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("L$ 500")
            },
        )
        val _ = composeRule.onNodeWithTag("block_keypad_bounds_error")
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Assertive))
    }

    @Test
    fun hardwareInputToggleExposesLocalizedCollapsedAndExpandedStateDescriptions() {
        composeRule.setContent {
            CompositionLocalProvider(LocalKeypadMode provides activeKeypadState) {
                LinkpointTheme(palette = Palettes.ALL.first()) {
                    BlockKeypadDialog(
                        title = "Buy L$",
                        unit = "L$",
                        unitPosition = BlockKeypadUnitPosition.PREFIX,
                        presets = TransactionsLogic.LINDEX_BUY_PRESETS,
                        presetPrefix = "+",
                        onConfirm = {},
                        onDismiss = {},
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val toggle = composeRule.onNodeWithTag("block_keypad_toggle_matrix")
        val _ = toggle
            .assertIsDisplayed()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
            .performClick()
        composeRule.waitForIdle()

        val _ = toggle
            .performScrollTo()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Expanded"))
            .performClick()
        composeRule.waitForIdle()

        val _ = toggle
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Collapsed"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun coordinateKeypadAt200PercentFontScaleStacksAxesUses2x2PresetsAndNeverTruncates() {
        composeRule.setContent {
            WithFontScale(fontScale = 2.0f) {
                CompositionLocalProvider(LocalKeypadMode provides activeKeypadState) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        BlockKeypadDialog(
                            currentSlurl = "secondlife://Ahern/128/192/256",
                            defaultRegion = "Ahern",
                            onConfirmSlurl = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        // Axis buttons stack vertically at fontScale >= 1.5f
        val xBounds = composeRule.onNodeWithTag("block_keypad_axis_x").getUnclippedBoundsInRoot()
        val yBounds = composeRule.onNodeWithTag("block_keypad_axis_y").getUnclippedBoundsInRoot()
        val zBounds = composeRule.onNodeWithTag("block_keypad_axis_z").getUnclippedBoundsInRoot()
        assertTrue(
            "Expected Y axis (${yBounds.top}) to stack below X axis (${xBounds.bottom}) at 200% fontScale",
            yBounds.top >= xBounds.bottom,
        )
        assertTrue(
            "Expected Z axis (${zBounds.top}) to stack below Y axis (${yBounds.bottom}) at 200% fontScale",
            zBounds.top >= yBounds.bottom,
        )

        // Presets wrap to 2x2 grid at fontScale >= 1.3f even on default 411dp phone width
        val _ = composeRule.onNodeWithTag("block_keypad_preset_256").performScrollTo()
        composeRule.waitForIdle()
        val b64 = composeRule.onNodeWithTag("block_keypad_preset_64").getUnclippedBoundsInRoot()
        val b128 = composeRule.onNodeWithTag("block_keypad_preset_128").getUnclippedBoundsInRoot()
        val b192 = composeRule.onNodeWithTag("block_keypad_preset_192").getUnclippedBoundsInRoot()
        val b256 = composeRule.onNodeWithTag("block_keypad_preset_256").getUnclippedBoundsInRoot()
        assertEquals("Row 1 presets share top coordinate", b64.top.value, b128.top.value, 1f)
        assertEquals("Row 2 presets share top coordinate", b192.top.value, b256.top.value, 1f)
        assertTrue(
            "Row 2 presets (${b192.top}) must sit below Row 1 (${b64.bottom}) at 200% fontScale",
            b192.top >= b64.bottom,
        )

        // None of the four previously clamped text sites truncate with ellipsis at 200% fontScale
        assertNoVisualOverflow(
            composeRule.onNodeWithTag("block_keypad_axis_x").performScrollTo(),
            "block_keypad_axis_x",
        )
        assertNoVisualOverflow(
            composeRule.onNodeWithTag("block_keypad_axis_y").performScrollTo(),
            "block_keypad_axis_y",
        )
        assertNoVisualOverflow(
            composeRule.onNodeWithTag("block_keypad_axis_z").performScrollTo(),
            "block_keypad_axis_z",
        )
        assertNoVisualOverflow(
            composeRule.onNodeWithTag("block_keypad_preset_256").performScrollTo(),
            "block_keypad_preset_256",
        )
        assertNoVisualOverflow(
            composeRule.onNodeWithTag("block_keypad_hardware_hint").performScrollTo(),
            "block_keypad_hardware_hint",
        )
        assertNoVisualOverflow(
            composeRule.onNodeWithTag("block_keypad_toggle_matrix").performScrollTo(),
            "block_keypad_toggle_matrix",
        )
    }

    @Test
    fun numericKeypadUses2x2PresetGridAt130PercentFontScaleOnStandardWidth() {
        composeRule.setContent {
            WithFontScale(fontScale = 1.3f) {
                CompositionLocalProvider(LocalKeypadMode provides KeypadModeState.INACTIVE) {
                    LinkpointTheme(palette = Palettes.ALL.first()) {
                        BlockKeypadDialog(
                            title = "Buy L$",
                            unit = "L$",
                            unitPosition = BlockKeypadUnitPosition.PREFIX,
                            presets = TransactionsLogic.LINDEX_BUY_PRESETS,
                            presetPrefix = "+",
                            onConfirm = {},
                            onDismiss = {},
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()

        val b500 = composeRule.onNodeWithTag("block_keypad_preset_500").getUnclippedBoundsInRoot()
        val b1000 = composeRule.onNodeWithTag("block_keypad_preset_1000").getUnclippedBoundsInRoot()
        val b2500 = composeRule.onNodeWithTag("block_keypad_preset_2500").getUnclippedBoundsInRoot()
        val b5000 = composeRule.onNodeWithTag("block_keypad_preset_5000").getUnclippedBoundsInRoot()
        assertEquals("Row 1 presets share top coordinate", b500.top.value, b1000.top.value, 1f)
        assertEquals("Row 2 presets share top coordinate", b2500.top.value, b5000.top.value, 1f)
        assertTrue(
            "Row 2 presets (${b2500.top}) must sit below Row 1 (${b500.bottom}) at 130% fontScale",
            b2500.top >= b500.bottom,
        )
    }
}
