package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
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
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPack
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w412dp-h915dp-port")
class PoserSymmetryStripFocusScrollComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun poserSymmetryStripScrollsRightmostChipInto320dpViewportOnFocusInDefaultLayout() {
        assertPoserSymmetryStripAutoScrolls(LayoutPacks.DEFAULT)
    }

    @Test
    fun poserSymmetryStripScrollsRightmostChipInto320dpViewportOnFocusInRuleRailLayout() {
        assertPoserSymmetryStripAutoScrolls(LayoutPacks.RULE_RAIL)
    }

    private fun assertPoserSymmetryStripAutoScrolls(layout: LayoutPack) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        host.avatarPoser.resetAvatarPose()

        composeRule.setContent {
            val inputModeManager = LocalInputModeManager.current
            LaunchedEffect(inputModeManager) {
                val _ = inputModeManager.requestInputMode(InputMode.Keyboard)
            }
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = layout,
            ) {
                Box(modifier = Modifier.size(320.dp, 900.dp)) {
                    PoserDrawer(
                        host = host,
                        onClose = {},
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val stripBounds = composeRule.onNodeWithTag("poser_symmetry_strip").getUnclippedBoundsInRoot()
        val lastChip = composeRule.onNodeWithTag("poser_symmetrize_rl_chip")
        val initialBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected rightmost poser symmetry chip (${initialBounds.right}) to overflow 320dp strip (${stripBounds.right})",
            initialBounds.right > stripBounds.right,
        )

        val _ = lastChip.requestFocus()
        composeRule.waitForIdle()

        val _ = lastChip.assertIsFocused()
        val focusedBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected focused poser symmetry chip left edge (${focusedBounds.left}) within strip left edge (${stripBounds.left})",
            focusedBounds.left >= stripBounds.left - 1.dp,
        )
        assertTrue(
            "Expected focused poser symmetry chip right edge (${focusedBounds.right}) within strip right edge (${stripBounds.right})",
            focusedBounds.right <= stripBounds.right + 1.dp,
        )
    }
}
