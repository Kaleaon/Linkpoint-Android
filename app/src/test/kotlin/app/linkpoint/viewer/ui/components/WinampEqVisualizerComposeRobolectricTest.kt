package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.LoginBrandHeader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WinampEqVisualizerComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun advancingAnimationClockDoesNotRecomposeWinampEqVisualizerHost() {
        composeRule.mainClock.autoAdvance = false
        var compositionCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides true) {
                    SideEffect { compositionCount++ }
                    WinampEqVisualizer(
                        modifier = Modifier
                            .width(160.dp)
                            .height(20.dp),
                        active = true,
                        bars = 14,
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val initialCompositions = compositionCount
        assertEquals(1, initialCompositions)

        // Advance across a full 2.4s loop and wraparound; draw-phase State<Float> read must not recompose.
        repeat(60) {
            composeRule.mainClock.advanceTimeBy(50L)
        }

        assertEquals(
            "WinampEqVisualizer must read animation phase in Canvas draw phase without recomposing",
            initialCompositions,
            compositionCount,
        )
        val _ = composeRule.onNodeWithTag("winamp_eq_visualizer").assertIsDisplayed()
    }

    @Test
    fun winampEqVisualizerRendersLiveLevelsAndStaticReducedMotionMode() {
        val liveLevels = floatArrayOf(0.9f, 0.5f, Float.NaN, 1.5f, -0.2f, 0.25f)

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    WinampEqVisualizer(
                        modifier = Modifier
                            .width(140.dp)
                            .height(16.dp),
                        active = true,
                        bars = 14,
                        levels = liveLevels,
                    )
                }
            }
        }

        val _ = composeRule.onNodeWithTag("winamp_eq_visualizer").assertIsDisplayed()
    }

    @Test
    fun advancingAnimationClockWithLiveLevelsDoesNotRecomposeWinampEqVisualizerHost() {
        composeRule.mainClock.autoAdvance = false
        val liveLevels = floatArrayOf(0.9f, 0.75f, 0.6f, 0.0f, 0.85f, 0.5f, 0.4f, 0.7f)
        var compositionCount = 0

        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first()) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides true) {
                    SideEffect { compositionCount++ }
                    WinampEqVisualizer(
                        modifier = Modifier
                            .width(160.dp)
                            .height(20.dp),
                        active = true,
                        bars = liveLevels.size,
                        levels = liveLevels,
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val initialCompositions = compositionCount
        assertEquals(1, initialCompositions)

        // Advance across a full 2.4s loop and wraparound with live telemetry; draw-phase modulation must not recompose.
        repeat(60) {
            composeRule.mainClock.advanceTimeBy(50L)
        }

        assertEquals(
            "WinampEqVisualizer must modulate live levels in Canvas draw phase without recomposing",
            initialCompositions,
            compositionCount,
        )
        val _ = composeRule.onNodeWithTag("winamp_eq_visualizer").assertIsDisplayed()
    }

    @Test
    fun winampLoginDeckRendersBeveledTitlebarSunkenWellAnd26DpVisualizerOnWinampClassic() {
        assertWinampLoginDeckChrome(Palettes.byKey("winamp_classic"))
    }

    @Test
    fun winampLoginDeckRendersBeveledTitlebarSunkenWellAnd26DpVisualizerOnLightPalette() {
        assertWinampLoginDeckChrome(Palettes.ALL.first { it.light })
    }

    private fun assertWinampLoginDeckChrome(palette: PaletteDef) {
        composeRule.setContent {
            LinkpointTheme(palette = palette, layout = LayoutPacks.WINAMP) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        LoginBrandHeader(brandHeader = "Linkpoint")
                    }
                }
            }
        }

        val _ = composeRule.onNodeWithTag("login_header_winamp").assertIsDisplayed()
        val titlebarNode = composeRule.onNodeWithTag("login_header_winamp_titlebar").assertIsDisplayed()
        val eqWellNode = composeRule.onNodeWithTag("login_header_winamp_eq_well").assertIsDisplayed()
        val eqVisualizerNode = composeRule.onNodeWithTag("winamp_eq_visualizer").assertIsDisplayed()

        val titlebarBounds = titlebarNode.getUnclippedBoundsInRoot()
        val wellBounds = eqWellNode.getUnclippedBoundsInRoot()
        val eqBounds = eqVisualizerNode.getUnclippedBoundsInRoot()

        assertTrue("Expected positive titlebar height for ${palette.key}", titlebarBounds.height > 0.dp)
        assertTrue(
            "Expected sunken LED well below beveled titlebar for ${palette.key}",
            wellBounds.top >= titlebarBounds.bottom,
        )
        assertEquals(
            "Expected Winamp login EQ visualizer height to match 26.dp for ${palette.key}",
            26f,
            eqBounds.height.value,
            0.5f,
        )
        assertTrue(
            "Expected sunken LED well to inset EQ visualizer vertically for ${palette.key}",
            wellBounds.top < eqBounds.top && wellBounds.bottom > eqBounds.bottom,
        )
        assertTrue(
            "Expected sunken LED well to inset EQ visualizer horizontally for ${palette.key}",
            wellBounds.left < eqBounds.left && wellBounds.right > eqBounds.right,
        )
    }
}
