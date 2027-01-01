package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BodyShapePresetChipsRowFocusScrollComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun bodyShapePresetChipsRowScrollsRightmostChipInto320dpViewportOnFocusInDefaultLayout() {
        assertBodyShapePresetRowAutoScrolls(LayoutPacks.DEFAULT)
    }

    @Test
    fun bodyShapePresetChipsRowScrollsRightmostChipInto320dpViewportOnFocusInRuleRailLayout() {
        assertBodyShapePresetRowAutoScrolls(LayoutPacks.RULE_RAIL)
    }

    private fun assertBodyShapePresetRowAutoScrolls(layout: LayoutPack) {
        val firstPreset = BodyShapeEditorLogic.proportionalPresets.first()
        val lastPreset = BodyShapeEditorLogic.proportionalPresets.last()

        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            LaunchedEffect(inputModeManager) {
                val _ = inputModeManager.requestInputMode(InputMode.Keyboard)
            }
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layout,
            ) {
                Box(modifier = Modifier.width(320.dp)) {
                    BodyShapePresetChipsRow(
                        selectedPresetId = firstPreset.id,
                        enabled = true,
                        onSelectPreset = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stripBounds = composeRule.onNodeWithTag("shape_preset_row").getUnclippedBoundsInRoot()
        val lastChip = composeRule.onNodeWithTag("shape_preset_${lastPreset.id.testTagSuffix}")
        val initialBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected rightmost body shape preset chip (${initialBounds.right}) to overflow 320dp strip (${stripBounds.right})",
            initialBounds.right > stripBounds.right,
        )

        val _ = lastChip.requestFocus()
        composeRule.waitForIdle()

        val _ = lastChip.assertIsFocused()
        val focusedBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected focused body shape preset chip left edge (${focusedBounds.left}) within strip left edge (${stripBounds.left})",
            focusedBounds.left >= stripBounds.left - 1.dp,
        )
        assertTrue(
            "Expected focused body shape preset chip right edge (${focusedBounds.right}) within strip right edge (${stripBounds.right})",
            focusedBounds.right <= stripBounds.right + 1.dp,
        )
    }
}
