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
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.ParticlePreset
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.BaseTestViewerHostApp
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
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BuildStudioParticlesPresetStripFocusScrollComposeRobolectricTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun particlesPresetStripScrollsRightmostChipInto320dpViewportOnFocusInDefaultLayout() {
        assertParticlesPresetStripAutoScrolls(LayoutPacks.DEFAULT)
    }

    @Test
    fun particlesPresetStripScrollsRightmostChipInto320dpViewportOnFocusInRuleRailLayout() {
        assertParticlesPresetStripAutoScrolls(LayoutPacks.RULE_RAIL)
    }

    private fun assertParticlesPresetStripAutoScrolls(layout: LayoutPack) {
        val app = ApplicationProvider.getApplicationContext<BaseTestViewerHostApp>()
        val selected = SimObject(
            localId = 42L,
            fullId = UUID.fromString("aaaaaaaa-aaaa-aaaa-aaaa-aaaaaaaaaaaa"),
            parentId = 0L,
        )
        val backend = LiveSessionBuildBackend(app.host.session, "Disconnected")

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
                    BuildStudioParticlesTab(
                        backend = backend,
                        selectedObject = selected,
                        inspectInfo = null,
                    )
                }
            }
        }

        composeRule.waitForIdle()
        val lastPreset = ParticlePreset.entries.last()
        val stripBounds = composeRule.onNodeWithTag("particles_preset_strip").getUnclippedBoundsInRoot()
        val lastChip = composeRule.onNodeWithTag("particles_preset_${lastPreset.id}")
        val initialBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected rightmost particle preset chip (${initialBounds.right}) to overflow 320dp strip (${stripBounds.right})",
            initialBounds.right > stripBounds.right,
        )

        val _ = lastChip.requestFocus()
        composeRule.waitForIdle()

        val _ = lastChip.assertIsFocused()
        val focusedBounds = lastChip.getUnclippedBoundsInRoot()
        assertTrue(
            "Expected focused particle preset chip left edge (${focusedBounds.left}) within strip left edge (${stripBounds.left})",
            focusedBounds.left >= stripBounds.left - 1.dp,
        )
        assertTrue(
            "Expected focused particle preset chip right edge (${focusedBounds.right}) within strip right edge (${stripBounds.right})",
            focusedBounds.right <= stripBounds.right + 1.dp,
        )
    }
}
