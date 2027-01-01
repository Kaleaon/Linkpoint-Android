package app.linkpoint.viewer.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointLook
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

    @Test
    fun winampLoginTitlebarKeepsHorizontalGapAndSingleLineBitrateAt2xFontScaleAndNarrowWidth() {
        var expectedGap: Dp = 0.dp
        composeRule.setContent {
            val baseDensity = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = baseDensity.density, fontScale = 2.0f),
                LocalDecorativeMotionAllowed provides false,
            ) {
                LinkpointTheme(palette = Palettes.byKey("winamp_classic"), layout = LayoutPacks.WINAMP) {
                    expectedGap = LocalLinkpointLook.current.densityTokens.listSpacing
                    Column(modifier = Modifier.width(260.dp)) {
                        LoginBrandHeader(brandHeader = "Linkpoint")
                    }
                }
            }
        }

        val titleNode = composeRule.onNodeWithText("WINAMP // LINKPOINT DECK").assertIsDisplayed()
        val bitrateNode = composeRule.onNodeWithText("128KBPS").assertIsDisplayed()

        val titleBounds = titleNode.getUnclippedBoundsInRoot()
        val bitrateBounds = bitrateNode.getUnclippedBoundsInRoot()
        val actualGap = bitrateBounds.left - titleBounds.right

        assertTrue(
            "Expected positive listSpacing token for Winamp login titlebar",
            expectedGap > 0.dp,
        )
        assertTrue(
            "Expected horizontal gap >= $expectedGap between title (${titleBounds.right}) and 128KBPS (${bitrateBounds.left}), got $actualGap",
            actualGap >= expectedGap - 0.5.dp,
        )

        val bitrateLayouts = mutableListOf<TextLayoutResult>()
        val getLayoutAction = bitrateNode.fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action
        assertTrue("Expected GetTextLayoutResult action on 128KBPS label", getLayoutAction?.invoke(bitrateLayouts) == true)
        assertTrue("Expected at least one TextLayoutResult for 128KBPS", bitrateLayouts.isNotEmpty())
        assertEquals(
            "Expected 128KBPS bitrate label to remain single-line at 2.0x font scale and narrow width",
            1,
            bitrateLayouts.first().lineCount,
        )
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

    @Test
    fun winampEqVisualizerHighContrastDark_rendersLiveTelemetryWithoutRecomposing() {
        assertWinampEqVisualizerHighContrastLiveTelemetry(Palettes.byKey("winamp_classic"))
    }

    @Test
    fun winampEqVisualizerHighContrastLight_rendersLiveTelemetryWithoutRecomposing() {
        assertWinampEqVisualizerHighContrastLiveTelemetry(Palettes.ALL.first { it.light })
    }

    @Test
    fun winampEqVisualizerHighContrastReducedMotionDark_rendersStaticLiveLevels() {
        assertWinampEqVisualizerHighContrastReducedMotion(Palettes.byKey("winamp_classic"))
    }

    @Test
    fun winampEqVisualizerHighContrastReducedMotionLight_rendersStaticLiveLevels() {
        assertWinampEqVisualizerHighContrastReducedMotion(Palettes.ALL.first { it.light })
    }

    private fun assertWinampEqVisualizerHighContrastLiveTelemetry(palette: PaletteDef) {
        val liveTelemetry = WinampEqMath.fromLiveTelemetry(
            musicGain = WinampEqMath.PLAYING_STREAM_GAIN,
            mediaGain = 0f,
            connectionState = ConnectionState.CONNECTED,
            fps = 60,
            bars = 8,
        )
        assertTrue("Connected playing audio telemetry must be active", liveTelemetry.active)
        assertTrue("Connected playing audio telemetry must produce non-zero bar levels", liveTelemetry.levels.any { it > 0f })

        composeRule.mainClock.autoAdvance = false
        var compositionCount = 0
        var capturedHighContrastLocal = false
        var capturedLookHighContrast = false

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.WINAMP,
                highContrastOverride = true,
            ) {
                capturedHighContrastLocal = LocalHighContrastEnabled.current
                capturedLookHighContrast = LocalLinkpointLook.current.highContrast
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides true) {
                    SideEffect { compositionCount++ }
                    WinampEqVisualizer(
                        modifier = Modifier
                            .width(52.dp)
                            .height(26.dp),
                        active = liveTelemetry.active,
                        bars = 8,
                        levels = liveTelemetry.levels,
                    )
                }
            }
        }

        composeRule.mainClock.advanceTimeByFrame()
        val initialCompositions = compositionCount
        assertEquals("Expected single initial composition for ${palette.key}", 1, initialCompositions)
        assertTrue("Expected LocalHighContrastEnabled=true for ${palette.key}", capturedHighContrastLocal)
        assertTrue("Expected look.highContrast=true for ${palette.key}", capturedLookHighContrast)

        repeat(60) {
            composeRule.mainClock.advanceTimeBy(50L)
        }
        assertEquals(
            "High Contrast WinampEqVisualizer must animate in Canvas draw phase without recomposing for ${palette.key}",
            initialCompositions,
            compositionCount,
        )
        val _ = composeRule.onNodeWithTag("winamp_eq_visualizer").assertIsDisplayed()
    }

    private fun assertWinampEqVisualizerHighContrastReducedMotion(palette: PaletteDef) {
        val liveTelemetry = WinampEqMath.fromLiveTelemetry(
            musicGain = WinampEqMath.PLAYING_STREAM_GAIN,
            mediaGain = 0f,
            connectionState = ConnectionState.CONNECTED,
            fps = 60,
            bars = 4,
        )
        assertTrue("Connected playing audio telemetry must be active", liveTelemetry.active)

        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = LayoutPacks.WINAMP,
                highContrastOverride = true,
            ) {
                CompositionLocalProvider(LocalDecorativeMotionAllowed provides false) {
                    WinampEqVisualizer(
                        modifier = Modifier
                            .width(24.dp)
                            .height(26.dp),
                        active = liveTelemetry.active,
                        bars = 4,
                        levels = liveTelemetry.levels,
                    )
                }
            }
        }
        val _ = composeRule.onNodeWithTag("winamp_eq_visualizer").assertIsDisplayed()
    }
}
