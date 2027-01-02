package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.unit.dp
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.RegionEnvironment
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EepTrackSelectorStripFocusScrollComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun eepTrackSelectorStripScrollsRightmostTrackInto320dpViewportOnFocusInDefaultLayout() {
        assertEepTrackSelectorAutoScrolls(LayoutPacks.DEFAULT)
    }

    @Test
    fun eepTrackSelectorStripScrollsRightmostTrackInto320dpViewportOnFocusInRuleRailLayout() {
        assertEepTrackSelectorAutoScrolls(LayoutPacks.RULE_RAIL)
    }

    @Test
    fun eepTrackSelectorStripScrollsRightmostTrackInto320dpViewportOnFocusInMetroLayout() {
        assertEepTrackSelectorAutoScrolls(LayoutPacks.METRO)
    }

    @Test
    fun eepTrackSelectorStripRendersMetroPivotLowercaseTabsWithTouchHeight() {
        val draft = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0)
        var selectedTrack = draft.selectedTrack

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.METRO,
            ) {
                Box(modifier = Modifier.width(320.dp)) {
                    EepTrackSelectorStrip(
                        draft = draft,
                        onSelectTrack = { selectedTrack = it },
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val expectedLabels = listOf(
            "water",
            "ground",
            "sky 2 · 1000m",
            "sky 3 · 2000m",
            "sky 4 · 3000m",
        )
        expectedLabels.forEachIndexed { idx, expectedLabel ->
            val node = composeRule.onNodeWithTag("eep_track_$idx")
            val _ = node
                .assertTextEquals(expectedLabel)
                .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))
                .assertHeightIsAtLeast(48.dp)
        }
        val _ = composeRule.onNodeWithTag("eep_track_${draft.selectedTrack}").assertIsSelected()
        val _ = composeRule.onNodeWithTag("eep_track_0").performClick()
        assertEquals(0, selectedTrack)
    }

    private fun assertEepTrackSelectorAutoScrolls(layout: LayoutPack) {
        val draft = EepDraftState.fromEnvironment(RegionEnvironment.FALLBACK, nowSeconds = 0.0)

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
                    EepTrackSelectorStrip(
                        draft = draft,
                        onSelectTrack = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stripBounds = composeRule.onNodeWithTag("eep_track_selector").getUnclippedBoundsInRoot()
        val lastChip = composeRule.onNodeWithTag("eep_track_4")
        val initialBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected rightmost EEP track chip (${initialBounds.right}) to overflow 320dp strip (${stripBounds.right})",
            initialBounds.right > stripBounds.right,
        )

        val _ = lastChip.requestFocus()
        composeRule.waitForIdle()

        val _ = lastChip.assertIsFocused()
        val focusedBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected focused EEP track chip left edge (${focusedBounds.left}) within strip left edge (${stripBounds.left})",
            focusedBounds.left >= stripBounds.left - 1.dp,
        )
        assertTrue(
            "Expected focused EEP track chip right edge (${focusedBounds.right}) within strip right edge (${stripBounds.right})",
            focusedBounds.right <= stripBounds.right + 1.dp,
        )
    }
}
